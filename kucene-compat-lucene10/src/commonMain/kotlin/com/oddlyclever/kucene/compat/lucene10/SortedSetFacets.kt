package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.DocValuesField

/** One child of a facet dimension and how many matching documents carry it. */
public data class LabelAndValue(public val label: String, public val value: Int)

/**
 * Category path for sorted-set doc-values faceting, matching Apache Lucene's
 * `org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField`.
 */
public data class SortedSetDocValuesFacetField(
    public val dim: String,
    public val path: List<String>,
) {
    /** Convenience constructor accepting vararg [path] components. */
    public constructor(dim: String, vararg path: String) : this(dim, path.toList())

    init {
        FacetField.verifyLabel(dim)
        require(path.isNotEmpty()) { "path must have at least one component" }
        for (p in path) {
            FacetField.verifyLabel(p)
        }
    }

    override fun toString(): String = "SortedSetDocValuesFacetField(dim=$dim path=$path)"
}

/**
 * The children of one facet dimension (or ancestor [path]), as Lucene's `FacetResult` reports them.
 *
 * @property dim the facet dimension name.
 * @property value matching documents in the dimension or [path]: the directly indexed count for a
 * hierarchical dimension or a multi-valued dimension with indexed dimension counts, the sum of the
 * children's counts for a single-valued flat dimension, or -1 for a multi-valued flat dimension
 * without indexed dimension counts.
 * @property childCount how many distinct immediate children have at least one matching document.
 * @property labelValues the children, highest count first with ordinal tie-breaking (or ordinal order
 * from [SortedSetFacetCounts.allChildren]).
 * @property path ancestor path components beneath [dim], empty when querying the dimension root.
 */
public data class FacetResult(
    public val dim: String,
    public val value: Int,
    public val childCount: Int,
    public val labelValues: List<LabelAndValue>,
    public val path: List<String> = emptyList(),
)

/**
 * Facet counting over sorted-set doc values, compatible with Lucene's `SortedSetDocValuesFacetCounts`
 * and `SortedSetDocValuesFacetField`: each document stores `\u001F`-separated paths in [field]
 * (Lucene's `$facets` by default), and counting tallies, for the matching documents, how many
 * carry each path.
 *
 * Flat and hierarchical dimensions are supported. Dimensions listed in [hierarchicalDims] may be
 * drilled into along any ancestor path via [topChildren], [allChildren], and [specificValue] when
 * indexed with all ancestor prefixes (as [facetFields] with `hierarchical = true` emits). Flat
 * dimensions listed in [multiValuedDims] report `-1` unless a bare dimension ordinal was indexed
 * (`requireDimCount`).
 *
 * @param matchingDocs the index-wide ids of the documents to count, such as a query's hits; null counts
 * every live document.
 * @param field the doc-values field carrying facet paths.
 * @param multiValuedDims flat dimensions whose dimension count may differ from the sum of children.
 * @param hierarchicalDims dimensions indexed with every ancestor prefix for hierarchical drill-down.
 */
public class SortedSetFacetCounts(
    reader: Lucene10IndexReader,
    matchingDocs: Collection<Int>? = null,
    private val field: String = DEFAULT_FIELD,
    private val multiValuedDims: Set<String> = emptySet(),
    private val hierarchicalDims: Set<String> = emptySet(),
) {
    private val indexedPaths = HashSet<List<String>>()
    private val indexedDims = HashSet<String>()
    private val pathCounts = HashMap<List<String>, Int>()
    private val childrenByParent = HashMap<List<String>, MutableMap<String, Int>>()
    private var hasAnyCounts: Boolean = false

    init {
        val wanted = matchingDocs?.toHashSet()
        var base = 0
        for (seg in reader.segments) {
            when (val dv = seg.docValues(field)) {
                is DocValuesField.SortedSet -> {
                    for (docValues in dv.values) {
                        for (path in docValues) recordIndexed(path.decodeToString())
                    }
                    for ((i, doc) in dv.docs.withIndex()) {
                        if (seg.liveDocs?.isLive(doc) == false) continue
                        if (wanted != null && (base + doc) !in wanted) continue
                        for (path in dv.values[i]) tally(path.decodeToString())
                    }
                }
                is DocValuesField.Sorted -> {
                    for (value in dv.values) recordIndexed(value.decodeToString())
                    for ((i, doc) in dv.docs.withIndex()) {
                        if (seg.liveDocs?.isLive(doc) == false) continue
                        if (wanted != null && (base + doc) !in wanted) continue
                        tally(dv.values[i].decodeToString())
                    }
                }
                else -> Unit
            }
            base += seg.maxDoc
        }
    }

    private fun recordIndexed(raw: String) {
        val parts = stringToPath(raw)
        if (parts.isEmpty()) return
        indexedPaths.add(parts)
        indexedDims.add(parts[0])
    }

    private fun tally(raw: String) {
        val parts = stringToPath(raw)
        if (parts.isEmpty()) return
        hasAnyCounts = true
        pathCounts[parts] = (pathCounts[parts] ?: 0) + 1
        if (parts.size >= 2) {
            val parent = parts.subList(0, parts.size - 1)
            val child = parts[parts.size - 1]
            val children = childrenByParent.getOrPut(parent) { HashMap() }
            children[child] = (children[child] ?: 0) + 1
        }
    }

    private fun validateHierarchy(dim: String, path: Array<out String>) {
        if (dim !in hierarchicalDims && path.isNotEmpty()) {
            throw IllegalArgumentException("Field is not configured as hierarchical, path should be 0 length")
        }
    }

    private fun computePathCount(dim: String, parent: List<String>, childSum: Int): Int = when {
        dim in hierarchicalDims -> pathCounts[parent] ?: 0
        dim in multiValuedDims -> if (listOf(dim) in indexedPaths) pathCounts[listOf(dim)] ?: 0 else -1
        else -> childSum
    }

    /**
     * The [topN] immediate children of [dim] (and optional [path]) by count, with ordinal
     * tie-breaking, or null if no matching document carries a child beneath that path.
     *
     * @throws IllegalArgumentException if [topN] <= 0, or if any matching document exists and
     * [path] is non-empty for a dimension not in [hierarchicalDims].
     */
    public fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult? {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        if (!hasAnyCounts) return null
        validateHierarchy(dim, path)
        val parent = buildList(1 + path.size) {
            add(dim)
            addAll(path)
        }
        val children = childrenByParent[parent] ?: return null
        if (children.isEmpty()) return null
        val sorted = children.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }
                .thenComparator { a, b -> compareEncodedComponent(a.key, b.key) },
        )
        val dimCount = computePathCount(dim, parent, children.values.sum())
        return FacetResult(
            dim = dim,
            value = dimCount,
            childCount = children.size,
            labelValues = sorted.take(topN).map { LabelAndValue(it.key, it.value) },
            path = path.toList(),
        )
    }

    /**
     * Every immediate child of [dim] (and optional [path]) with a positive count in ordinal order,
     * or null if the path was never indexed or no matching documents exist.
     *
     * @throws IllegalArgumentException if [path] is non-empty for a dimension not in [hierarchicalDims].
     */
    public fun allChildren(dim: String, vararg path: String): FacetResult? {
        validateHierarchy(dim, path)
        val parent = buildList(1 + path.size) {
            add(dim)
            addAll(path)
        }
        val indexed = if (dim in hierarchicalDims) parent in indexedPaths else dim in indexedDims
        if (!indexed || !hasAnyCounts) return null
        val children = childrenByParent[parent]
        val labelValues = children?.entries
            ?.sortedWith { a, b -> compareEncodedComponent(a.key, b.key) }
            ?.map { LabelAndValue(it.key, it.value) }
            ?: emptyList()
        val dimCount = computePathCount(dim, parent, children?.values?.sum() ?: 0)
        return FacetResult(
            dim = dim,
            value = dimCount,
            childCount = labelValues.size,
            labelValues = labelValues,
            path = path.toList(),
        )
    }

    /**
     * Count for an exact facet [dim] and [path], returning `0` if the path exists in the reader with
     * zero matching hits or `-1` if the path was never indexed.
     *
     * @throws IllegalArgumentException if [dim] is not in [hierarchicalDims] and [path] length != 1.
     */
    public fun specificValue(dim: String, vararg path: String): Int {
        if (dim !in hierarchicalDims && path.size != 1) {
            throw IllegalArgumentException("$dim is not configured as hierarchical, path must be length=1")
        }
        val fullPath = buildList(1 + path.size) {
            add(dim)
            addAll(path)
        }
        if (fullPath !in indexedPaths) return -1
        return if (!hasAnyCounts) 0 else (pathCounts[fullPath] ?: 0)
    }

    /**
     * Every dimension with matching documents, each with its [topN] root children; dimensions ordered
     * by highest count first, ties in dimension name order.
     *
     * @throws IllegalArgumentException if [topN] <= 0.
     */
    public fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        if (!hasAnyCounts) return emptyList()
        return indexedDims
            .mapNotNull { topChildren(topN, it) }
            .sortedWith(compareByDescending<FacetResult> { it.value }.thenBy { it.dim })
    }

    public companion object {
        /** Lucene's `FacetsConfig.DEFAULT_INDEX_FIELD_NAME`. */
        public const val DEFAULT_FIELD: String = "\$facets"

        private const val DELIM = '\u001F'
        private const val ESCAPE = '\u001E'

        /**
         * The fields Lucene's `FacetsConfig.build` adds for a `SortedSetDocValuesFacetField(dim, value)`:
         * the sorted-set doc value that is counted and the drill-down term that filters by it.
         */
        public fun facetFields(dim: String, value: String, field: String = DEFAULT_FIELD): List<IndexableField> =
            facetFields(dim, listOf(value), field = field, hierarchical = false, requireDimCount = false)

        /**
         * The fields Lucene's `FacetsConfig.build` adds for a `SortedSetDocValuesFacetField(dim, *path)`:
         * when [hierarchical] is true, emits a sorted-set doc value and drill-down term for [dim]
         * and every ancestor prefix down to the full [path]; otherwise requires a single component and
         * optionally emits the bare dimension ordinal when [requireDimCount] is true.
         *
         * @throws IllegalArgumentException if [path] is empty or has more than one component when
         * [hierarchical] is false.
         */
        public fun facetFields(
            dim: String,
            path: List<String>,
            field: String = DEFAULT_FIELD,
            hierarchical: Boolean = path.size > 1,
            requireDimCount: Boolean = false,
        ): List<IndexableField> {
            require(path.isNotEmpty()) { "facet path must have at least one component" }
            val full = buildList(1 + path.size) {
                add(dim)
                addAll(path)
            }
            if (!hierarchical) {
                require(path.size == 1) {
                    "dimension \"$dim\" is not hierarchical yet has ${path.size} components"
                }
            }
            return buildList {
                if (hierarchical) {
                    for (len in 1..full.size) {
                        val encoded = pathToString(full.subList(0, len))
                        add(IndexableField.DocValue.sortedSet(field, encoded.encodeToByteArray()))
                        add(IndexableField.Indexed.keyword(field, encoded))
                    }
                } else {
                    if (requireDimCount) {
                        val dimEncoded = pathToString(listOf(dim))
                        add(IndexableField.DocValue.sortedSet(field, dimEncoded.encodeToByteArray()))
                        add(IndexableField.Indexed.keyword(field, dimEncoded))
                    }
                    val encoded = pathToString(full)
                    add(IndexableField.DocValue.sortedSet(field, encoded.encodeToByteArray()))
                    add(IndexableField.Indexed.keyword(field, encoded))
                }
            }
        }

        /** Lucene's `FacetsConfig.pathToString`: components escaped and joined with `\u001F`. */
        public fun pathToString(path: List<String>): String = buildString {
            for ((i, s) in path.withIndex()) {
                require(s.isNotEmpty()) { "each path component must have length > 0 (got: \"\")" }
                if (i > 0) append(DELIM)
                for (ch in s) {
                    if (ch == DELIM || ch == ESCAPE) append(ESCAPE)
                    append(ch)
                }
            }
        }

        /** Returns the encoded `SortedSetDocValues` fields and drill-down terms for a [SortedSetDocValuesFacetField]. */
        public fun facetFields(
            facet: SortedSetDocValuesFacetField,
            field: String = DEFAULT_FIELD,
            hierarchical: Boolean = facet.path.size > 1,
            requireDimCount: Boolean = false,
        ): List<IndexableField> = facetFields(facet.dim, facet.path, field, hierarchical, requireDimCount)

        /** Lucene's `FacetsConfig.stringToPath`. */
        public fun stringToPath(s: String): List<String> {
            if (s.isEmpty()) return emptyList()
            val parts = ArrayList<String>()
            val buffer = StringBuilder()
            var escape = false
            for (ch in s) {
                when {
                    escape -> {
                        buffer.append(ch)
                        escape = false
                    }
                    ch == ESCAPE -> escape = true
                    ch == DELIM -> {
                        parts += buffer.toString()
                        buffer.clear()
                    }
                    else -> buffer.append(ch)
                }
            }
            parts += buffer.toString()
            return parts
        }

        private fun compareEncodedComponent(a: String, b: String): Int =
            compareUtf8(pathToString(listOf(a)), pathToString(listOf(b)))

        private fun compareUtf8(a: String, b: String): Int =
            com.oddlyclever.kucene.compat.lucene.TrieWriter.compareUnsigned(a.encodeToByteArray(), b.encodeToByteArray())
    }
}
