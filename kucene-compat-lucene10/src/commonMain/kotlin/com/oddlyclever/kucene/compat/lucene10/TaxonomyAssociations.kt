package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.store.index.TaxonomyWriter
import kotlin.math.max

/**
 * Aggregation function used by [TaxonomyFacetIntAssociations] and
 * [TaxonomyFacetFloatAssociations], matching Apache Lucene's `AssociationAggregationFunction`.
 */
public enum class AssociationAggregationFunction {
    /** Sums associated values per ordinal. */
    SUM,

    /** Keeps the maximum associated value per ordinal. */
    MAX,
    ;

    /** Combines [existingVal] and [newVal] for integer associations. */
    public fun aggregate(existingVal: Int, newVal: Int): Int = when (this) {
        SUM -> existingVal + newVal
        MAX -> max(existingVal, newVal)
    }

    /** Combines [existingVal] and [newVal] for float associations. */
    public fun aggregate(existingVal: Float, newVal: Float): Float = when (this) {
        SUM -> existingVal + newVal
        MAX -> max(existingVal, newVal)
    }
}

/**
 * Category path with a 32-bit integer association value for indexing into a taxonomy document,
 * matching Apache Lucene's `IntAssociationFacetField`.
 */
public data class IntAssociationFacetFieldSpec(
    public val assoc: Int,
    public val dim: String,
    public val path: List<String>,
) {
    /** Convenience constructor accepting vararg [path] components. */
    public constructor(assoc: Int, dim: String, vararg path: String) : this(assoc, dim, path.toList())

    init {
        require(dim.isNotEmpty()) { "dim must not be empty" }
        require(path.isNotEmpty()) { "path must have at least one component" }
        for (p in path) {
            require(p.isNotEmpty()) { "path component must not be empty" }
        }
    }
}

/**
 * Category path with a 32-bit IEEE-754 float association value for indexing into a taxonomy
 * document, matching Apache Lucene's `FloatAssociationFacetField`.
 */
public data class FloatAssociationFacetFieldSpec(
    public val assoc: Float,
    public val dim: String,
    public val path: List<String>,
) {
    /** Convenience constructor accepting vararg [path] components. */
    public constructor(assoc: Float, dim: String, vararg path: String) : this(assoc, dim, path.toList())

    init {
        require(dim.isNotEmpty()) { "dim must not be empty" }
        require(path.isNotEmpty()) { "path must have at least one component" }
        for (p in path) {
            require(p.isNotEmpty()) { "path component must not be empty" }
        }
    }
}

/**
 * Category path paired with an arbitrary byte-array association payload for indexing into a
 * taxonomy document, matching Apache Lucene's `org.apache.lucene.facet.taxonomy.AssociationFacetField`.
 */
public open class AssociationFacetField(
    assoc: ByteArray,
    /** Facet dimension name. */
    public val dim: String,
    /** Category path components within [dim]. */
    public val path: List<String>,
) {
    /** Copy of the arbitrary association payload bytes attached to this facet entry. */
    public val assoc: ByteArray = assoc.copyOf()

    /** Convenience constructor accepting vararg [path] components. */
    public constructor(assoc: ByteArray, dim: String, vararg path: String) : this(assoc, dim, path.toList())

    init {
        require(dim.isNotEmpty()) { "dim must not be empty" }
        require(path.isNotEmpty()) { "path must have at least one element" }
        for (p in path) {
            require(p.isNotEmpty()) { "path component must not be empty" }
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is AssociationFacetField) return false
        return dim == other.dim && path == other.path && assoc.contentEquals(other.assoc)
    }

    override fun hashCode(): Int {
        var result = dim.hashCode()
        result = 31 * result + path.hashCode()
        result = 31 * result + assoc.contentHashCode()
        return result
    }

    override fun toString(): String =
        "AssociationFacetField(dim=$dim path=$path bytes=${assoc.size}B)"
}

/**
 * Category path with a 32-bit big-endian integer association payload, matching Apache Lucene's
 * `org.apache.lucene.facet.taxonomy.IntAssociationFacetField`.
 */
public class IntAssociationFacetField(
    assoc: Int,
    dim: String,
    path: List<String>,
) : AssociationFacetField(intToBytesRef(assoc), dim, path) {
    /** Convenience constructor accepting vararg [path] components. */
    public constructor(assoc: Int, dim: String, vararg path: String) : this(assoc, dim, path.toList())

    /** Decoded 32-bit integer association value. */
    public val intValue: Int
        get() = bytesRefToInt(assoc)

    override fun toString(): String =
        "IntAssociationFacetField(dim=$dim path=$path value=$intValue)"

    public companion object {
        /** Encodes [v] as 4 big-endian bytes, matching Lucene's `IntAssociationFacetField.intToBytesRef`. */
        public fun intToBytesRef(v: Int): ByteArray = ByteArray(4).also { putBigEndianInt(it, 0, v) }

        /** Decodes a 4-byte big-endian integer at [offset] in [b], matching `IntAssociationFacetField.bytesRefToInt`. */
        public fun bytesRefToInt(b: ByteArray, offset: Int = 0): Int {
            require(offset >= 0 && offset + 4 <= b.size) { "need 4 bytes from offset $offset in ${b.size}B array" }
            return readBigEndianInt(b, offset)
        }
    }
}

/**
 * Category path with a 32-bit IEEE-754 float association payload, matching Apache Lucene's
 * `org.apache.lucene.facet.taxonomy.FloatAssociationFacetField`.
 */
public class FloatAssociationFacetField(
    assoc: Float,
    dim: String,
    path: List<String>,
) : AssociationFacetField(floatToBytesRef(assoc), dim, path) {
    /** Convenience constructor accepting vararg [path] components. */
    public constructor(assoc: Float, dim: String, vararg path: String) : this(assoc, dim, path.toList())

    /** Decoded 32-bit float association value. */
    public val floatValue: Float
        get() = bytesRefToFloat(assoc)

    override fun toString(): String =
        "FloatAssociationFacetField(dim=$dim path=$path value=$floatValue)"

    public companion object {
        /** Encodes [v] as 4 big-endian IEEE-754 bits bytes, matching `FloatAssociationFacetField.floatToBytesRef`. */
        public fun floatToBytesRef(v: Float): ByteArray = IntAssociationFacetField.intToBytesRef(v.toBits())

        /** Decodes a 4-byte big-endian float at [offset] in [b], matching `FloatAssociationFacetField.bytesRefToFloat`. */
        public fun bytesRefToFloat(b: ByteArray, offset: Int = 0): Float =
            Float.fromBits(IntAssociationFacetField.bytesRefToInt(b, offset))
    }
}

/**
 * Encodes [AssociationFacetField], [IntAssociationFacetFieldSpec], and
 * [FloatAssociationFacetFieldSpec] entries into binary doc-values and drill-down keyword fields
 * compatible with Apache Lucene's `FacetsConfig`.
 */
public object TaxonomyAssociationFields {
    /**
     * Registers each category path in [taxoWriter] and builds the packed `BinaryDocValuesField`
     * (`[BE int ordinal][assoc bytes]`) plus drill-down keyword fields for [fields].
     */
    public fun buildAssociationFields(
        taxoWriter: TaxonomyWriter,
        config: TaxonomyFacetsConfig,
        vararg fields: AssociationFacetField,
    ): List<IndexableField> = buildAssociationFields(taxoWriter, config, fields.toList())

    /**
     * Registers each category path in [taxoWriter] and builds the packed `BinaryDocValuesField`
     * (`[BE int ordinal][assoc bytes]`) plus drill-down keyword fields for [fields].
     */
    public fun buildAssociationFields(
        taxoWriter: TaxonomyWriter,
        config: TaxonomyFacetsConfig,
        fields: List<AssociationFacetField>,
    ): List<IndexableField> {
        if (fields.isEmpty()) return emptyList()
        val byField = LinkedHashMap<String, MutableList<AssociationFacetField>>()
        for (entry in fields) {
            val fieldName = config.getIndexFieldName(entry.dim)
            byField.getOrPut(fieldName) { ArrayList() }.add(entry)
        }

        val out = ArrayList<IndexableField>()
        for ((indexFieldName, fieldEntries) in byField) {
            val totalBytes = fieldEntries.sumOf { 4 + it.assoc.size }
            val bytes = ByteArray(totalBytes)
            var offset = 0
            for (entry in fieldEntries) {
                val fullPath = buildList(1 + entry.path.size) {
                    add(entry.dim)
                    addAll(entry.path)
                }
                val ordinal = taxoWriter.addCategory(fullPath)
                putBigEndianInt(bytes, offset, ordinal)
                offset += 4
                entry.assoc.copyInto(bytes, destinationOffset = offset)
                offset += entry.assoc.size

                for (len in 1..fullPath.size) {
                    val encoded = SortedSetFacetCounts.pathToString(fullPath.subList(0, len))
                    out.add(IndexableField.Indexed.keyword(indexFieldName, encoded))
                }
            }
            out.add(IndexableField.DocValue.binary(indexFieldName, bytes))
        }
        return out
    }

    /**
     * Registers each category path in [taxoWriter] and builds the packed `BinaryDocValuesField`
     * (`[BE int ordinal][BE int assoc]`) plus drill-down keyword fields for [specs].
     */
    public fun buildIntAssociationFields(
        taxoWriter: TaxonomyWriter,
        config: TaxonomyFacetsConfig,
        vararg specs: IntAssociationFacetFieldSpec,
    ): List<IndexableField> = buildIntAssociationFields(taxoWriter, config, specs.toList())

    /**
     * Registers each category path in [taxoWriter] and builds the packed `BinaryDocValuesField`
     * (`[BE int ordinal][BE int assoc]`) plus drill-down keyword fields for [specs].
     */
    public fun buildIntAssociationFields(
        taxoWriter: TaxonomyWriter,
        config: TaxonomyFacetsConfig,
        specs: List<IntAssociationFacetFieldSpec>,
    ): List<IndexableField> =
        buildNumericAssociationFields(
            taxoWriter = taxoWriter,
            config = config,
            entries = specs.map { Triple(it.dim, it.path, it.assoc) },
        )

    /**
     * Registers each category path in [taxoWriter] and builds the packed `BinaryDocValuesField`
     * (`[BE int ordinal][BE float bits]`) plus drill-down keyword fields for [specs].
     */
    public fun buildFloatAssociationFields(
        taxoWriter: TaxonomyWriter,
        config: TaxonomyFacetsConfig,
        vararg specs: FloatAssociationFacetFieldSpec,
    ): List<IndexableField> = buildFloatAssociationFields(taxoWriter, config, specs.toList())

    /**
     * Registers each category path in [taxoWriter] and builds the packed `BinaryDocValuesField`
     * (`[BE int ordinal][BE float bits]`) plus drill-down keyword fields for [specs].
     */
    public fun buildFloatAssociationFields(
        taxoWriter: TaxonomyWriter,
        config: TaxonomyFacetsConfig,
        specs: List<FloatAssociationFacetFieldSpec>,
    ): List<IndexableField> =
        buildNumericAssociationFields(
            taxoWriter = taxoWriter,
            config = config,
            entries = specs.map { Triple(it.dim, it.path, it.assoc.toRawBits()) },
        )

    private fun buildNumericAssociationFields(
        taxoWriter: TaxonomyWriter,
        config: TaxonomyFacetsConfig,
        entries: List<Triple<String, List<String>, Int>>,
    ): List<IndexableField> {
        if (entries.isEmpty()) return emptyList()
        val byField = LinkedHashMap<String, MutableList<Triple<String, List<String>, Int>>>()
        for (entry in entries) {
            val fieldName = config.getIndexFieldName(entry.first)
            byField.getOrPut(fieldName) { ArrayList() }.add(entry)
        }

        val out = ArrayList<IndexableField>()
        for ((indexFieldName, fieldEntries) in byField) {
            val bytes = ByteArray(fieldEntries.size * 8)
            var offset = 0
            for ((dim, path, assocBits) in fieldEntries) {
                val fullPath = buildList(1 + path.size) {
                    add(dim)
                    addAll(path)
                }
                val ordinal = taxoWriter.addCategory(fullPath)
                putBigEndianInt(bytes, offset, ordinal)
                putBigEndianInt(bytes, offset + 4, assocBits)
                offset += 8

                for (len in 1..fullPath.size) {
                    val encoded = SortedSetFacetCounts.pathToString(fullPath.subList(0, len))
                    out.add(IndexableField.Indexed.keyword(indexFieldName, encoded))
                }
            }
            out.add(IndexableField.DocValue.binary(indexFieldName, bytes))
        }
        return out
    }
}

/**
 * Single child label and its aggregated 32-bit float value in a [FloatFacetResult].
 */
public data class FloatLabelAndValue(
    public val label: String,
    public val value: Float,
)

/**
 * Floating-point facet aggregation result returned by [TaxonomyFacetFloatAssociations].
 */
public data class FloatFacetResult(
    public val dim: String,
    public val value: Float,
    public val childCount: Int,
    public val labelValues: List<FloatLabelAndValue>,
    public val path: List<String> = emptyList(),
)

/**
 * Aggregates integer values indexed via `IntAssociationFacetField` /
 * [TaxonomyAssociationFields.buildIntAssociationFields], matching Apache Lucene's
 * `TaxonomyFacetIntAssociations`.
 */
public class TaxonomyFacetIntAssociations(
    reader: Lucene10IndexReader,
    private val taxoReader: DirectoryTaxonomyReader,
    private val config: TaxonomyFacetsConfig = TaxonomyFacetsConfig(),
    private val aggregationFunction: AssociationAggregationFunction = AssociationAggregationFunction.SUM,
    matchingDocs: Collection<Int>? = null,
    private val indexFieldName: String = SortedSetFacetCounts.DEFAULT_FIELD,
) {
    private val values = IntArray(taxoReader.size)
    private val counts = IntArray(taxoReader.size)
    private val children = taxoReader.children()
    private val siblings = taxoReader.siblings()
    private var initialized: Boolean = false

    init {
        val wanted = matchingDocs?.toHashSet()
        var base = 0
        for (seg in reader.segments) {
            val dv = seg.docValues(indexFieldName) as? DocValuesField.Binary
            if (dv != null) {
                for ((i, doc) in dv.docs.withIndex()) {
                    if (seg.liveDocs?.isLive(doc) == false) continue
                    if (wanted != null && (base + doc) !in wanted) continue
                    initialized = true
                    val bytes = dv.values[i]
                    var offset = 0
                    while (offset + 8 <= bytes.size) {
                        val ord = readBigEndianInt(bytes, offset)
                        val assoc = readBigEndianInt(bytes, offset + 4)
                        offset += 8
                        if (ord in values.indices) {
                            values[ord] = if (counts[ord] == 0) {
                                assoc
                            } else {
                                aggregationFunction.aggregate(values[ord], assoc)
                            }
                            counts[ord]++
                        }
                    }
                }
            }
            base += seg.maxDoc
        }
    }

    private fun verifyDim(dim: String): TaxonomyFacetsConfig.DimConfig {
        val dimCfg = config.getDimConfig(dim)
        if (config.isDimConfigured(dim) && dimCfg.indexFieldName != indexFieldName) {
            throw IllegalArgumentException(
                "dimension \"$dim\" cannot be found in field \"$indexFieldName\", since it was " +
                    "configured to be indexed into field \"${dimCfg.indexFieldName}\"",
            )
        }
        return dimCfg
    }

    /**
     * Returns up to [topN] highest-value children of [dim] (and optional [path]), with ties broken
     * by smallest category ordinal, or `null` if no associations were counted.
     */
    public fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult? {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        val dimConfig = verifyDim(dim)
        val dimOrd = taxoReader.getOrdinal(dim, *path)
        if (dimOrd == TaxonomyConstants.INVALID_ORDINAL || !initialized) return null

        val childList = ArrayList<Pair<Int, Int>>()
        var aggregated = 0
        var hasAggregated = false
        var ord = children[dimOrd]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            if (counts[ord] > 0) {
                val v = values[ord]
                aggregated = if (!hasAggregated) {
                    hasAggregated = true
                    v
                } else {
                    aggregationFunction.aggregate(aggregated, v)
                }
                childList.add(ord to v)
            }
            ord = siblings[ord]
        }
        if (childList.isEmpty()) return null

        val dimValue = if (dimConfig.multiValued) {
            if (dimConfig.requireDimCount) values[dimOrd] else -1
        } else {
            aggregated
        }
        childList.sortWith(compareByDescending<Pair<Int, Int>> { it.second }.thenBy { it.first })
        val top = childList.take(topN)
        val childCompIdx = path.size + 1
        val labelValues = top.map { (childOrd, v) ->
            LabelAndValue(taxoReader.getPath(childOrd)!![childCompIdx], v)
        }
        return FacetResult(dim, dimValue, childList.size, labelValues, path.toList())
    }

    /** Returns all counted children of [dim] (and optional [path]) in taxonomy sibling order, or `null`. */
    public fun allChildren(dim: String, vararg path: String): FacetResult? {
        val dimConfig = verifyDim(dim)
        val dimOrd = taxoReader.getOrdinal(dim, *path)
        if (dimOrd == TaxonomyConstants.INVALID_ORDINAL || !initialized) return null

        val labelValues = ArrayList<LabelAndValue>()
        var aggregated = 0
        var hasAggregated = false
        val childCompIdx = path.size + 1
        var ord = children[dimOrd]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            if (counts[ord] > 0) {
                val v = values[ord]
                aggregated = if (!hasAggregated) {
                    hasAggregated = true
                    v
                } else {
                    aggregationFunction.aggregate(aggregated, v)
                }
                labelValues.add(LabelAndValue(taxoReader.getPath(ord)!![childCompIdx], v))
            }
            ord = siblings[ord]
        }
        if (labelValues.isEmpty()) return null

        val dimValue = if (dimConfig.multiValued) {
            if (dimConfig.requireDimCount) values[dimOrd] else -1
        } else {
            aggregated
        }
        return FacetResult(dim, dimValue, labelValues.size, labelValues, path.toList())
    }

    /** Returns the aggregated value for `(dim, *path)`, `-1` if unknown, or `0` if uninitialized. */
    public fun specificValue(dim: String, vararg path: String): Int {
        val dimConfig = verifyDim(dim)
        if (path.isEmpty()) {
            if (!(dimConfig.hierarchical && !dimConfig.multiValued) &&
                !(dimConfig.requireDimCount && dimConfig.multiValued)
            ) {
                throw IllegalArgumentException(
                    "cannot return dimension-level value alone; use topChildren instead",
                )
            }
        }
        val ord = taxoReader.getOrdinal(dim, *path)
        if (ord < 0) return -1
        return if (initialized) values[ord] else 0
    }

    /** Returns [topChildren] for every dimension associated with this field that has matches. */
    public fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        if (!initialized || children.isEmpty()) return emptyList()
        val results = ArrayList<FacetResult>()
        var ord = children[TaxonomyConstants.ROOT_ORDINAL]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            val dim = taxoReader.getPath(ord)?.firstOrNull()
            if (dim != null && config.getDimConfig(dim).indexFieldName == indexFieldName) {
                topChildren(topN, dim)?.let { results.add(it) }
            }
            ord = siblings[ord]
        }
        results.sortWith(compareByDescending<FacetResult> { it.value }.thenBy { it.dim })
        return results
    }

    /**
     * Returns the top [topNDims] dimensions ranked by aggregated value, each with up to
     * [topNChildren] children, matching Apache Lucene's `TaxonomyFacets.getTopDims`.
     */
    public fun getTopDims(topNDims: Int, topNChildren: Int): List<FacetResult> {
        require(topNDims > 0 && topNChildren > 0) { "topN must be > 0" }
        return allDims(topNChildren).take(topNDims)
    }

    /** Returns `true` when the taxonomy `children` parallel array has been loaded. */
    public fun childrenLoaded(): Boolean = children.isNotEmpty() || taxoReader.size == 0

    /** Returns `true` when the taxonomy `siblings` parallel array has been loaded. */
    public fun siblingsLoaded(): Boolean = siblings.isNotEmpty() || taxoReader.size == 0
}

/**
 * Aggregates float values associated with taxonomy ordinals either from indexed binary doc values
 * (`FloatAssociationFacetField`) or from a dynamic per-document [valueForDoc] function (matching
 * Apache Lucene's `TaxonomyFacetFloatAssociations`).
 */
public class TaxonomyFacetFloatAssociations private constructor(
    private val taxoReader: DirectoryTaxonomyReader,
    private val config: TaxonomyFacetsConfig,
    private val aggregationFunction: AssociationAggregationFunction,
    private val indexFieldName: String,
    private val state: FloatState,
) {
    /**
     * Reads pre-indexed float associations from `BinaryDocValues` in [indexFieldName].
     */
    public constructor(
        reader: Lucene10IndexReader,
        taxoReader: DirectoryTaxonomyReader,
        config: TaxonomyFacetsConfig = TaxonomyFacetsConfig(),
        aggregationFunction: AssociationAggregationFunction = AssociationAggregationFunction.SUM,
        matchingDocs: Collection<Int>? = null,
        indexFieldName: String = SortedSetFacetCounts.DEFAULT_FIELD,
    ) : this(
        taxoReader = taxoReader,
        config = config,
        aggregationFunction = aggregationFunction,
        indexFieldName = indexFieldName,
        state = aggregateBinaryState(reader, indexFieldName, matchingDocs, aggregationFunction, taxoReader),
    )

    private class FloatState(
        val values: FloatArray,
        val counts: IntArray,
        val initialized: Boolean,
    )

    private val values: FloatArray get() = state.values
    private val counts: IntArray get() = state.counts
    private val initialized: Boolean get() = state.initialized
    private val children = taxoReader.children()
    private val siblings = taxoReader.siblings()

    private fun verifyDim(dim: String): TaxonomyFacetsConfig.DimConfig {
        val dimCfg = config.getDimConfig(dim)
        if (config.isDimConfigured(dim) && dimCfg.indexFieldName != indexFieldName) {
            throw IllegalArgumentException(
                "dimension \"$dim\" cannot be found in field \"$indexFieldName\", since it was " +
                    "configured to be indexed into field \"${dimCfg.indexFieldName}\"",
            )
        }
        return dimCfg
    }

    /** Returns up to [topN] highest-value children of [dim] (and optional [path]), or `null`. */
    public fun topChildren(topN: Int, dim: String, vararg path: String): FloatFacetResult? {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        val dimConfig = verifyDim(dim)
        val dimOrd = taxoReader.getOrdinal(dim, *path)
        if (dimOrd == TaxonomyConstants.INVALID_ORDINAL || !initialized) return null

        val childList = ArrayList<Pair<Int, Float>>()
        var aggregated = 0f
        var hasAggregated = false
        var ord = children[dimOrd]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            if (counts[ord] > 0) {
                val v = values[ord]
                aggregated = if (!hasAggregated) {
                    hasAggregated = true
                    v
                } else {
                    aggregationFunction.aggregate(aggregated, v)
                }
                childList.add(ord to v)
            }
            ord = siblings[ord]
        }
        if (childList.isEmpty()) return null

        val dimValue = if (dimConfig.multiValued) {
            if (dimConfig.requireDimCount) values[dimOrd] else -1f
        } else {
            aggregated
        }
        childList.sortWith(
            Comparator { a, b ->
                val cmp = b.second.compareTo(a.second)
                if (cmp != 0) cmp else a.first.compareTo(b.first)
            },
        )
        val top = childList.take(topN)
        val childCompIdx = path.size + 1
        val labelValues = top.map { (childOrd, v) ->
            FloatLabelAndValue(taxoReader.getPath(childOrd)!![childCompIdx], v)
        }
        return FloatFacetResult(dim, dimValue, childList.size, labelValues, path.toList())
    }

    /** Returns all counted children of [dim] (and optional [path]) in taxonomy sibling order, or `null`. */
    public fun allChildren(dim: String, vararg path: String): FloatFacetResult? {
        val dimConfig = verifyDim(dim)
        val dimOrd = taxoReader.getOrdinal(dim, *path)
        if (dimOrd == TaxonomyConstants.INVALID_ORDINAL || !initialized) return null

        val labelValues = ArrayList<FloatLabelAndValue>()
        var aggregated = 0f
        var hasAggregated = false
        val childCompIdx = path.size + 1
        var ord = children[dimOrd]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            if (counts[ord] > 0) {
                val v = values[ord]
                aggregated = if (!hasAggregated) {
                    hasAggregated = true
                    v
                } else {
                    aggregationFunction.aggregate(aggregated, v)
                }
                labelValues.add(FloatLabelAndValue(taxoReader.getPath(ord)!![childCompIdx], v))
            }
            ord = siblings[ord]
        }
        if (labelValues.isEmpty()) return null

        val dimValue = if (dimConfig.multiValued) {
            if (dimConfig.requireDimCount) values[dimOrd] else -1f
        } else {
            aggregated
        }
        return FloatFacetResult(dim, dimValue, labelValues.size, labelValues, path.toList())
    }

    /** Returns the aggregated float value for `(dim, *path)`, `-1f` if unknown, or `0f` if uninitialized. */
    public fun specificValue(dim: String, vararg path: String): Float {
        val dimConfig = verifyDim(dim)
        if (path.isEmpty()) {
            if (!(dimConfig.hierarchical && !dimConfig.multiValued) &&
                !(dimConfig.requireDimCount && dimConfig.multiValued)
            ) {
                throw IllegalArgumentException(
                    "cannot return dimension-level value alone; use topChildren instead",
                )
            }
        }
        val ord = taxoReader.getOrdinal(dim, *path)
        if (ord < 0) return -1f
        return if (initialized) values[ord] else 0f
    }

    /** Returns [topChildren] for every dimension associated with this field that has matches. */
    public fun allDims(topN: Int): List<FloatFacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        if (!initialized || children.isEmpty()) return emptyList()
        val results = ArrayList<FloatFacetResult>()
        var ord = children[TaxonomyConstants.ROOT_ORDINAL]
        while (ord != TaxonomyConstants.INVALID_ORDINAL) {
            val dim = taxoReader.getPath(ord)?.firstOrNull()
            if (dim != null && config.getDimConfig(dim).indexFieldName == indexFieldName) {
                topChildren(topN, dim)?.let { results.add(it) }
            }
            ord = siblings[ord]
        }
        results.sortWith(
            Comparator { a, b ->
                val cmp = b.value.compareTo(a.value)
                if (cmp != 0) cmp else a.dim.compareTo(b.dim)
            },
        )
        return results
    }

    /**
     * Returns the top [topNDims] dimensions ranked by aggregated float value, each with up to
     * [topNChildren] children, matching Apache Lucene's `TaxonomyFacets.getTopDims`.
     */
    public fun getTopDims(topNDims: Int, topNChildren: Int): List<FloatFacetResult> {
        require(topNDims > 0 && topNChildren > 0) { "topN must be > 0" }
        return allDims(topNChildren).take(topNDims)
    }

    /** Returns `true` when the taxonomy `children` parallel array has been loaded. */
    public fun childrenLoaded(): Boolean = children.isNotEmpty() || taxoReader.size == 0

    /** Returns `true` when the taxonomy `siblings` parallel array has been loaded. */
    public fun siblingsLoaded(): Boolean = siblings.isNotEmpty() || taxoReader.size == 0

    public companion object {
        /**
         * Reads pre-indexed float associations from `BinaryDocValues` in [indexFieldName],
         * matching `new TaxonomyFacetFloatAssociations(indexFieldName, taxoReader, config, fc, aggregationFunction)`.
         */
        public fun fromBinaryAssociations(
            reader: Lucene10IndexReader,
            taxoReader: DirectoryTaxonomyReader,
            config: TaxonomyFacetsConfig = TaxonomyFacetsConfig(),
            aggregationFunction: AssociationAggregationFunction = AssociationAggregationFunction.SUM,
            matchingDocs: Collection<Int>? = null,
            indexFieldName: String = SortedSetFacetCounts.DEFAULT_FIELD,
        ): TaxonomyFacetFloatAssociations = TaxonomyFacetFloatAssociations(
            reader = reader,
            taxoReader = taxoReader,
            config = config,
            aggregationFunction = aggregationFunction,
            matchingDocs = matchingDocs,
            indexFieldName = indexFieldName,
        )

        private fun aggregateBinaryState(
            reader: Lucene10IndexReader,
            indexFieldName: String,
            matchingDocs: Collection<Int>?,
            aggregationFunction: AssociationAggregationFunction,
            taxoReader: DirectoryTaxonomyReader,
        ): FloatState {
            val vals = FloatArray(taxoReader.size)
            val cnts = IntArray(taxoReader.size)
            val wanted = matchingDocs?.toHashSet()
            var init = false
            var base = 0
            for (seg in reader.segments) {
                val dv = seg.docValues(indexFieldName) as? DocValuesField.Binary
                if (dv != null) {
                    for ((i, doc) in dv.docs.withIndex()) {
                        if (seg.liveDocs?.isLive(doc) == false) continue
                        if (wanted != null && (base + doc) !in wanted) continue
                        init = true
                        val bytes = dv.values[i]
                        var offset = 0
                        while (offset + 8 <= bytes.size) {
                            val ord = readBigEndianInt(bytes, offset)
                            val f = Float.fromBits(readBigEndianInt(bytes, offset + 4))
                            offset += 8
                            if (ord in vals.indices) {
                                vals[ord] = if (cnts[ord] == 0) f else aggregationFunction.aggregate(vals[ord], f)
                                cnts[ord]++
                            }
                        }
                    }
                }
                base += seg.maxDoc
            }
            return FloatState(vals, cnts, init)
        }

        /**
         * Aggregates dynamic per-document weights returned by [valueForDoc] over sorted-numeric
         * facet ordinals in [indexFieldName] and rolls up single-valued hierarchical dimensions,
         * matching Apache Lucene's `TaxonomyFacetFloatAssociations(..., valueSource)`.
         */
        public fun fromValuesSource(
            reader: Lucene10IndexReader,
            taxoReader: DirectoryTaxonomyReader,
            config: TaxonomyFacetsConfig = TaxonomyFacetsConfig(),
            aggregationFunction: AssociationAggregationFunction = AssociationAggregationFunction.SUM,
            matchingDocs: Collection<Int>? = null,
            indexFieldName: String = SortedSetFacetCounts.DEFAULT_FIELD,
            valueForDoc: (globalDocId: Int) -> Float?,
        ): TaxonomyFacetFloatAssociations {
            val vals = FloatArray(taxoReader.size)
            val cnts = IntArray(taxoReader.size)
            val wanted = matchingDocs?.toHashSet()
            var init = false
            var base = 0
            for (seg in reader.segments) {
                val dv = seg.docValues(indexFieldName)
                when (dv) {
                    is DocValuesField.SortedNumeric -> {
                        for ((i, doc) in dv.docs.withIndex()) {
                            if (seg.liveDocs?.isLive(doc) == false) continue
                            val globalDoc = base + doc
                            if (wanted != null && globalDoc !in wanted) continue
                            init = true
                            val w = valueForDoc(globalDoc) ?: continue
                            for (ordLong in dv.values[i]) {
                                val ord = ordLong.toInt()
                                if (ord in vals.indices) {
                                    vals[ord] = if (cnts[ord] == 0) w else aggregationFunction.aggregate(vals[ord], w)
                                    cnts[ord]++
                                }
                            }
                        }
                    }
                    is DocValuesField.Numeric -> {
                        for ((i, doc) in dv.docs.withIndex()) {
                            if (seg.liveDocs?.isLive(doc) == false) continue
                            val globalDoc = base + doc
                            if (wanted != null && globalDoc !in wanted) continue
                            init = true
                            val w = valueForDoc(globalDoc) ?: continue
                            val ord = dv.values[i].toInt()
                            if (ord in vals.indices) {
                                vals[ord] = if (cnts[ord] == 0) w else aggregationFunction.aggregate(vals[ord], w)
                                cnts[ord]++
                            }
                        }
                    }
                    else -> Unit
                }
                base += seg.maxDoc
            }

            if (init) {
                val children = taxoReader.children()
                val siblings = taxoReader.siblings()
                fun rollupSubtree(ord: Int): Float {
                    var cur = ord
                    var agg = 0f
                    var hasAgg = false
                    while (cur != TaxonomyConstants.INVALID_ORDINAL) {
                        val child = children[cur]
                        if (child != TaxonomyConstants.INVALID_ORDINAL) {
                            val sub = rollupSubtree(child)
                            if (cnts[child] > 0 || hasChildCounts(child, cnts, siblings)) {
                                vals[cur] = if (cnts[cur] == 0) sub else aggregationFunction.aggregate(vals[cur], sub)
                                cnts[cur]++
                            }
                        }
                        if (cnts[cur] > 0) {
                            agg = if (!hasAgg) {
                                hasAgg = true
                                vals[cur]
                            } else {
                                aggregationFunction.aggregate(agg, vals[cur])
                            }
                        }
                        cur = siblings[cur]
                    }
                    return agg
                }

                for ((dim, ft) in config.dimConfigs()) {
                    if (ft.hierarchical && !ft.multiValued) {
                        val dimOrd = taxoReader.getOrdinal(dim)
                        if (dimOrd > TaxonomyConstants.ROOT_ORDINAL) {
                            val child = children[dimOrd]
                            if (child != TaxonomyConstants.INVALID_ORDINAL) {
                                val sub = rollupSubtree(child)
                                if (cnts[dimOrd] == 0) vals[dimOrd] = sub
                                else vals[dimOrd] = aggregationFunction.aggregate(vals[dimOrd], sub)
                                cnts[dimOrd]++
                            }
                        }
                    }
                }
            }

            return TaxonomyFacetFloatAssociations(
                taxoReader = taxoReader,
                config = config,
                aggregationFunction = aggregationFunction,
                indexFieldName = indexFieldName,
                state = FloatState(vals, cnts, init),
            )
        }

        private fun hasChildCounts(firstChild: Int, cnts: IntArray, siblings: IntArray): Boolean {
            var cur = firstChild
            while (cur != TaxonomyConstants.INVALID_ORDINAL) {
                if (cnts[cur] > 0) return true
                cur = siblings[cur]
            }
            return false
        }
    }
}

/**
 * Retrieves previously indexed facet category paths directly from ordinal doc values without
 * requiring extra stored fields, matching Apache Lucene's `TaxonomyFacetLabels`.
 */
public class TaxonomyFacetLabels(
    private val taxoReader: DirectoryTaxonomyReader,
    private val indexFieldName: String = SortedSetFacetCounts.DEFAULT_FIELD,
) {
    /** Opens a per-segment stateful [FacetLabelReader] for monotonic local [docId] iteration. */
    public fun facetLabelReader(segment: Lucene10SegmentReader): FacetLabelReader {
        val dv = segment.docValues(indexFieldName)
        return FacetLabelReader(dv)
    }

    /**
     * Convenience helper returning all facet paths stored on global document [globalDocId]
     * (optionally restricted to [facetDimension]).
     */
    public fun labelsForDoc(
        reader: Lucene10IndexReader,
        globalDocId: Int,
        facetDimension: String? = null,
    ): List<List<String>> {
        var base = 0
        for (seg in reader.segments) {
            val end = base + seg.maxDoc
            if (globalDocId in base until end) {
                val lr = facetLabelReader(seg)
                val localDoc = globalDocId - base
                val out = ArrayList<List<String>>()
                while (true) {
                    val next = if (facetDimension != null) {
                        lr.nextFacetLabel(localDoc, facetDimension)
                    } else {
                        lr.nextFacetLabel(localDoc)
                    } ?: break
                    out.add(next)
                }
                return out
            }
            base = end
        }
        throw IllegalArgumentException("globalDocId out of bounds: $globalDocId")
    }

    /**
     * Stateful per-segment reader yielding facet paths on each document in non-decreasing [docId]
     * order, matching Apache Lucene's `TaxonomyFacetLabels.FacetLabelReader`.
     */
    public inner class FacetLabelReader internal constructor(
        dv: DocValuesField?,
    ) {
        private val docOrdinals: Map<Int, IntArray> = when (dv) {
            is DocValuesField.SortedNumeric -> dv.docs.withIndex().associate { (i, d) -> d to dv.values[i].map { it.toInt() }.toIntArray() }
            is DocValuesField.Numeric -> dv.docs.withIndex().associate { (i, d) -> d to intArrayOf(dv.values[i].toInt()) }
            else -> emptyMap()
        }
        private var currentDocId: Int = -1
        private var currentOrdinals: IntArray = IntArray(0)
        private var currentPos: Int = 0
        private var parents: IntArray? = null

        private fun prepareDoc(docId: Int) {
            if (currentDocId != docId) {
                require(docId >= currentDocId) {
                    "docs out of order: previous docId=$currentDocId current docId=$docId"
                }
                currentDocId = docId
                currentOrdinals = docOrdinals[docId] ?: IntArray(0)
                currentPos = 0
            }
        }

        /** Returns the next category path for [docId], or `null` when no more exist for this doc. */
        public fun nextFacetLabel(docId: Int): List<String>? {
            prepareDoc(docId)
            if (currentPos >= currentOrdinals.size) return null
            val ord = currentOrdinals[currentPos++]
            return taxoReader.getPath(ord)
        }

        /**
         * Returns the next category path for [docId] beneath [facetDimension], or `null` when
         * exhausted. Throws [IllegalArgumentException] if [facetDimension] is not in the taxonomy.
         */
        public fun nextFacetLabel(docId: Int, facetDimension: String): List<String>? {
            val parentOrd = taxoReader.getOrdinal(facetDimension)
            require(parentOrd != TaxonomyConstants.INVALID_ORDINAL) {
                "Category ordinal not found for facet dimension: $facetDimension"
            }
            prepareDoc(docId)
            if (currentPos >= currentOrdinals.size) return null
            val p = parents ?: taxoReader.parents().also { parents = it }
            while (currentPos < currentOrdinals.size) {
                val ord = currentOrdinals[currentPos++]
                if (isDescendant(ord, parentOrd, p)) {
                    return taxoReader.getPath(ord)
                }
            }
            return null
        }

        private fun isDescendant(ord: Int, ancestorOrd: Int, parents: IntArray): Boolean {
            var cur = ord
            while (cur != TaxonomyConstants.INVALID_ORDINAL && cur != TaxonomyConstants.ROOT_ORDINAL) {
                val parent = parents[cur]
                if (parent == ancestorOrd) return true
                cur = parent
            }
            return false
        }
    }
}

/**
 * Reusable accumulator for taxonomy ordinal value aggregation, matching Apache Lucene's
 * `TaxonomyFacets.AggregatedValue`.
 */
public abstract class AggregatedValue {
    /** Aggregates the value corresponding to [ord] into this accumulator. */
    public abstract fun aggregate(ord: Int)

    /** Returns the accumulated value. */
    public abstract fun get(): Number
}

/**
 * Integer specialization of [AggregatedValue] matching Apache Lucene's
 * `IntTaxonomyFacets.IntAggregatedValue`.
 */
public class IntAggregatedValue(
    private var value: Int = 0,
    private val aggregationFunction: AssociationAggregationFunction = AssociationAggregationFunction.SUM,
    private val valueForOrdinal: (ord: Int) -> Int,
) : AggregatedValue() {
    override fun aggregate(ord: Int) {
        value = aggregationFunction.aggregate(value, valueForOrdinal(ord))
    }

    override fun get(): Number = value
}

/**
 * Float specialization of [AggregatedValue] matching Apache Lucene's
 * `FloatTaxonomyFacets.FloatAggregatedValue`.
 */
public class FloatAggregatedValue(
    private var value: Float = 0f,
    private val aggregationFunction: AssociationAggregationFunction = AssociationAggregationFunction.SUM,
    private val valueForOrdinal: (ord: Int) -> Float,
) : AggregatedValue() {
    override fun aggregate(ord: Int) {
        value = aggregationFunction.aggregate(value, valueForOrdinal(ord))
    }

    override fun get(): Number = value
}

/**
 * Formats summary statistics and optional hierarchy tree over a [DirectoryTaxonomyReader],
 * matching Apache Lucene's `PrintTaxonomyStats`.
 */
public object PrintTaxonomyStats {
    /**
     * Writes the category count summary and optional hierarchy tree to [out], matching Apache
     * Lucene's `PrintTaxonomyStats.printStats(TaxonomyReader, PrintStream, boolean)`.
     */
    public fun printStats(
        taxoReader: DirectoryTaxonomyReader,
        out: Appendable,
        printTree: Boolean = false,
    ) {
        out.append(formatStats(taxoReader, printTree))
    }
    /**
     * Renders the category count summary and optionally every node's subtree identically to
     * Lucene's `PrintTaxonomyStats.printStats(r, out, printTree)`.
     */
    public fun formatStats(taxoReader: DirectoryTaxonomyReader, printTree: Boolean = false): String = buildString {
        val children = taxoReader.children()
        val siblings = taxoReader.siblings()
        append(taxoReader.size).append(" total categories.\n")

        var child = if (children.isNotEmpty()) children[TaxonomyConstants.ROOT_ORDINAL] else TaxonomyConstants.INVALID_ORDINAL
        while (child != TaxonomyConstants.INVALID_ORDINAL) {
            var numImmediateChildren = 0
            var imm = children[child]
            while (imm != TaxonomyConstants.INVALID_ORDINAL) {
                numImmediateChildren++
                imm = siblings[imm]
            }
            val cp = taxoReader.getPath(child)!!
            append('/')
                .append(cp[0])
                .append(": ")
                .append(numImmediateChildren)
                .append(" immediate children; ")
                .append(1 + countAllChildren(children, siblings, child))
                .append(" total categories\n")
            if (printTree) {
                printAllChildren(this, taxoReader, children, siblings, child, "  ", 1)
            }
            child = siblings[child]
        }
    }

    private fun countAllChildren(children: IntArray, siblings: IntArray, ord: Int): Int {
        var count = 0
        var child = children[ord]
        while (child != TaxonomyConstants.INVALID_ORDINAL) {
            count += 1 + countAllChildren(children, siblings, child)
            child = siblings[child]
        }
        return count
    }

    private fun printAllChildren(
        sb: StringBuilder,
        r: DirectoryTaxonomyReader,
        children: IntArray,
        siblings: IntArray,
        ord: Int,
        indent: String,
        depth: Int,
    ) {
        var child = children[ord]
        while (child != TaxonomyConstants.INVALID_ORDINAL) {
            sb.append(indent).append('/').append(r.getPath(child)!![depth]).append('\n')
            printAllChildren(sb, r, children, siblings, child, "$indent  ", depth + 1)
            child = siblings[child]
        }
    }
}

private fun putBigEndianInt(out: ByteArray, offset: Int, value: Int) {
    out[offset] = (value ushr 24).toByte()
    out[offset + 1] = (value ushr 16).toByte()
    out[offset + 2] = (value ushr 8).toByte()
    out[offset + 3] = value.toByte()
}

private fun readBigEndianInt(bytes: ByteArray, offset: Int): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)
