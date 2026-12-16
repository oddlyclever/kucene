package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FilteredDocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import kotlin.math.nextDown
import kotlin.math.nextUp

/**
 * One child label and its matching document count in a [FacetResult].
 */
public data class LabelAndValue(
    public val label: String,
    public val value: Int,
)

/**
 * Counts for one facet dimension (or ancestor [path]), matching Apache Lucene's `FacetResult`.
 *
 * @property dim Facet dimension name.
 * @property value Matching document count for [dim] (or [path]).
 * @property childCount Total number of immediate children with non-zero counts (or total ranges).
 * @property labelValues Returned child labels and counts.
 * @property path Ancestor path components beneath [dim], empty for root results.
 */
public data class FacetResult(
    public val dim: String,
    public val value: Int,
    public val childCount: Int,
    public val labelValues: List<LabelAndValue>,
    public val path: List<String> = emptyList(),
)

/**
 * Common interface implemented by facet-counting evaluators ([FacetCountsWithFilterQuery],
 * [LongRangeFacetCounts], [DoubleRangeFacetCounts], [SortedSetDocValuesFacets],
 * [LongValueFacetCounts], [StringValueFacetCounts], and [MultiFacets]), matching Apache Lucene's
 * `Facets`.
 */
public interface Facets {
    /**
     * Returns up to [topN] highest-count children beneath [dim] (and optional [path]), or `null` if
     * no matching document carried a child beneath that path.
     */
    public fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult?

    /**
     * Returns all children beneath [dim] (and optional [path]) in canonical order (constructor order
     * for range facets, ordinal order for doc-value facets), or `null` if absent.
     */
    public fun allChildren(dim: String, vararg path: String): FacetResult?

    /**
     * Returns the exact count for [dim] and [path], or throws [UnsupportedOperationException] for
     * facet implementations that do not support specific-value lookup (such as range facets).
     */
    public fun specificValue(dim: String, vararg path: String): Int

    /**
     * Returns [topChildren] for each indexed or configured dimension with matches, ordered by count
     * descending with dimension name tie-breaking.
     */
    public fun allDims(topN: Int): List<FacetResult>

    /**
     * Returns up to [dimsTopN] highest-count dimensions with up to [topNChildren] children each,
     * matching Apache Lucene's `Facets.getTopDims`.
     */
    public fun getTopDims(dimsTopN: Int, topNChildren: Int): List<FacetResult> {
        require(dimsTopN > 0) { "dimsTopN must be > 0 (got: $dimsTopN)" }
        require(topNChildren > 0) { "topNChildren must be > 0 (got: $topNChildren)" }
        return allDims(topNChildren)
            .sortedWith(compareByDescending<FacetResult> { it.value }.thenBy { it.dim })
            .take(dimsTopN)
    }
}

/**
 * Per-dimension configuration controlling facet indexing field names and cardinality rules, matching
 * Apache Lucene's `FacetsConfig`.
 */
public class FacetsConfig {
    /** Controls which drill-down terms [build] indexes for faceted fields, matching Lucene's `FacetsConfig.DrillDownTermsIndexing`. */
    public enum class DrillDownTermsIndexing {
        /** Do not index any drill-down terms. */
        NONE,

        /** Index only the full path drill-down term (excluding bare dimension and intermediate prefixes). */
        FULL_PATH_ONLY,

        /** Index ancestor sub-paths and the full path, excluding the bare dimension term. */
        ALL_PATHS_NO_DIM,

        /** Index the bare dimension term and the full path, excluding intermediate sub-paths. */
        DIMENSION_AND_FULL_PATH,

        /** Index the bare dimension term, all sub-paths, and the full path (default). */
        ALL,
    }

    /** Per-dimension configuration flags. */
    public data class DimConfig(
        public var indexFieldName: String = DEFAULT_INDEX_FIELD_NAME,
        public var hierarchical: Boolean = false,
        public var multiValued: Boolean = false,
        public var requireDimCount: Boolean = false,
        public var drillDownTermsIndexing: DrillDownTermsIndexing = DrillDownTermsIndexing.ALL,
    )

    private val fieldTypes: HashMap<String, DimConfig> = HashMap()

    /** Returns the [DimConfig] for [dimName], or a default configuration if unconfigured. */
    public fun getDimConfig(dimName: String): DimConfig =
        fieldTypes[dimName] ?: DEFAULT_DIM_CONFIG

    /** Returns `true` if [dimName] has an explicit configuration entry in this [FacetsConfig]. */
    public fun isDimConfigured(dimName: String): Boolean = dimName in fieldTypes

    /** Returns a snapshot of all explicitly configured dimensions and their [DimConfig]s. */
    public fun getDimConfigs(): Map<String, DimConfig> = fieldTypes.toMap()

    /** Configures whether [dimName] supports hierarchical paths. */
    public fun setHierarchical(dimName: String, hierarchical: Boolean) {
        fieldTypes.getOrPut(dimName) { DimConfig() }.hierarchical = hierarchical
    }

    /** Returns `true` if [dimName] is configured as hierarchical. */
    public fun isHierarchical(dimName: String): Boolean =
        getDimConfig(dimName).hierarchical

    /** Configures whether [dimName] can occur multiple times per document. */
    public fun setMultiValued(dimName: String, multiValued: Boolean) {
        fieldTypes.getOrPut(dimName) { DimConfig() }.multiValued = multiValued
    }

    /** Returns `true` if [dimName] is configured as multi-valued. */
    public fun isMultiValued(dimName: String): Boolean =
        getDimConfig(dimName).multiValued

    /** Configures whether bare dimension counts are indexed for [dimName]. */
    public fun setRequireDimCount(dimName: String, requireDimCount: Boolean) {
        fieldTypes.getOrPut(dimName) { DimConfig() }.requireDimCount = requireDimCount
    }

    /** Returns `true` if [dimName] requires dimension-level counts. */
    public fun isRequireDimCount(dimName: String): Boolean =
        getDimConfig(dimName).requireDimCount

    /** Overrides the indexed field name for [dimName] (defaults to [DEFAULT_INDEX_FIELD_NAME]). */
    public fun setIndexFieldName(dimName: String, indexFieldName: String) {
        require(indexFieldName.isNotEmpty()) { "indexFieldName must not be empty" }
        fieldTypes.getOrPut(dimName) { DimConfig() }.indexFieldName = indexFieldName
    }

    /** Returns the indexed field name used by [dimName]. */
    public fun getIndexFieldName(dimName: String): String =
        getDimConfig(dimName).indexFieldName

    /** Configures which drill-down terms are indexed for [dimName]. */
    public fun setDrillDownTermsIndexing(dimName: String, drillDownTermsIndexing: DrillDownTermsIndexing) {
        fieldTypes.getOrPut(dimName) { DimConfig() }.drillDownTermsIndexing = drillDownTermsIndexing
    }

    /** Returns the [DrillDownTermsIndexing] mode configured for [dimName]. */
    public fun getDrillDownTermsIndexing(dimName: String): DrillDownTermsIndexing =
        getDimConfig(dimName).drillDownTermsIndexing

    /**
     * Validates faceted `SortedSetDocValuesField` entries on [doc] against each dimension's
     * [DimConfig] and appends configured drill-down [StringField] terms according to
     * [DrillDownTermsIndexing], matching Lucene's `FacetsConfig.build(Document)`.
     */
    public fun build(doc: Document): Document {
        val resultFields = ArrayList<Field>(doc.fields.size)
        val seenDims = HashSet<String>()
        val configuredIndexFields = buildSet {
            add(DEFAULT_INDEX_FIELD_NAME)
            for (cfg in fieldTypes.values) add(cfg.indexFieldName)
        }
        val emittedTerms = HashSet<Pair<String, String>>()
        for (field in doc.fields) {
            resultFields.add(field)
            if (field !is SortedSetDocValuesField || field.name !in configuredIndexFields) continue
            val parts = stringToPath(field.stringValue)
            if (parts.isEmpty()) continue
            val dim = parts[0]
            val path = parts.drop(1)
            val dimConfig = getDimConfig(dim)
            require(field.name == dimConfig.indexFieldName) {
                "dimension \"$dim\" is configured for index field \"${dimConfig.indexFieldName}\" but field used \"${field.name}\""
            }
            require(dimConfig.hierarchical || path.size <= 1) {
                "dimension \"$dim\" is not hierarchical, yet had path size ${path.size}"
            }
            if (!dimConfig.multiValued && !seenDims.add(dim)) {
                throw IllegalArgumentException(
                    "dimension \"$dim\" is not multiValued, yet more than one value was supplied",
                )
            }
            fun emit(components: List<String>) {
                val encoded = pathToString(components)
                if (emittedTerms.add(dimConfig.indexFieldName to encoded)) {
                    resultFields.add(StringField(dimConfig.indexFieldName, encoded, stored = false))
                }
            }
            when (dimConfig.drillDownTermsIndexing) {
                DrillDownTermsIndexing.NONE -> Unit
                DrillDownTermsIndexing.FULL_PATH_ONLY -> emit(parts)
                DrillDownTermsIndexing.ALL_PATHS_NO_DIM -> {
                    for (endIdx in 2..parts.size) {
                        emit(parts.subList(0, endIdx))
                    }
                    if (parts.size == 1) emit(parts)
                }
                DrillDownTermsIndexing.DIMENSION_AND_FULL_PATH -> {
                    emit(listOf(dim))
                    emit(parts)
                }
                DrillDownTermsIndexing.ALL -> {
                    for (endIdx in 1..parts.size) {
                        emit(parts.subList(0, endIdx))
                    }
                }
            }
        }
        return Document(resultFields)
    }

    /** Configures [dimName] using a fluent block. */
    public fun configure(dimName: String, block: DimConfig.() -> Unit): FacetsConfig {
        fieldTypes.getOrPut(dimName) { DimConfig() }.block()
        return this
    }

    public companion object {
        /** Default Lucene facet index field name (`"$facets"`). */
        public const val DEFAULT_INDEX_FIELD_NAME: String = "\$facets"

        private const val DELIM = '\u001F'
        private const val ESCAPE = '\u001E'
        private val DEFAULT_DIM_CONFIG = DimConfig()

        /** Encodes [path] components with Lucene's `\u001F` delimiter and `\u001E` escaping. */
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

        /** Decodes a string encoded by [pathToString] back into its path components. */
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
    }
}

/**
 * Routes per-dimension [Facets] calls to overridden [dimToFacets] instances or falls back to
 * [defaultFacets], matching Apache Lucene's `MultiFacets`.
 */
public class MultiFacets(
    private val dimToFacets: Map<String, Facets>,
    private val defaultFacets: Facets? = null,
) : Facets {

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult? {
        val f = dimToFacets[dim] ?: defaultFacets ?: return null
        return f.topChildren(topN, dim, *path)
    }

    override fun allChildren(dim: String, vararg path: String): FacetResult? {
        val f = dimToFacets[dim] ?: defaultFacets ?: return null
        return f.allChildren(dim, *path)
    }

    override fun specificValue(dim: String, vararg path: String): Int {
        val f = dimToFacets[dim] ?: defaultFacets
            ?: throw IllegalArgumentException("dimension \"$dim\" was not indexed")
        return f.specificValue(dim, *path)
    }

    override fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        val results = ArrayList<FacetResult>()
        for ((dim, facets) in dimToFacets) {
            facets.topChildren(topN, dim)?.let { results.add(it) }
        }
        if (defaultFacets != null) {
            for (result in defaultFacets.allDims(topN)) {
                if (result.dim !in dimToFacets) {
                    results.add(result)
                }
            }
        }
        return results
    }
}

/**
 * Base class for labeled facet ranges ([LongRange] and [DoubleRange]), matching Apache Lucene's
 * `org.apache.lucene.facet.range.Range`.
 */
public abstract class FacetRange(
    /** Display label for this range. */
    public val label: String,
)

/**
 * Closed integer interval `[min, max]` with a display [label], normalizing exclusive bounds from
 * `[minIn, maxIn]` identically to Apache Lucene's `LongRange`.
 */
public class LongRange(
    label: String,
    minIn: Long,
    minInclusive: Boolean,
    maxIn: Long,
    maxInclusive: Boolean,
) : FacetRange(label) {
    /** Inclusive lower bound. */
    public val min: Long

    /** Inclusive upper bound. */
    public val max: Long

    init {
        var lo = minIn
        var hi = maxIn
        if (!minInclusive) {
            require(lo != Long.MAX_VALUE) { "range \"$label\" cannot match any values" }
            lo++
        }
        if (!maxInclusive) {
            require(hi != Long.MIN_VALUE) { "range \"$label\" cannot match any values" }
            hi--
        }
        require(lo <= hi) { "range \"$label\" cannot match any values: min=$lo > max=$hi" }
        this.min = lo
        this.max = hi
    }

    /** Returns `true` if [value] lies within `[min, max]`. */
    public fun accept(value: Long): Boolean = value in min..max

    /** Returns a [LongRangeQuery] matching documents with points inside this range in [field]. */
    public fun toQuery(field: String): Query = LongRangeQuery(field, min, max)

    /**
     * Returns a [Query] matching documents whose [valueSource] value falls within `[min, max]`
     * (optionally pre-filtered by [fastMatchQuery]), matching Lucene's `LongRange.getQuery`.
     */
    public fun getQuery(fastMatchQuery: Query?, valueSource: DoubleValuesSource): Query =
        rangeValueQuery(
            range = this,
            fastMatchQuery = fastMatchQuery,
            matchDoc = { ctx, scores, doc ->
                val fv = FunctionEvaluator(listOf(ctx), BM25Similarity()) { scores }
                val v = fv.values(valueSource, listOf(ctx.docBase + doc), scores)[ctx.docBase + doc]
                v != null && !v.isNaN() && accept(v.toLong())
            },
            tag = "LongRange($label:$valueSource)",
        )

    /**
     * Returns a [Query] matching documents where at least one value from [valuesSource] falls within
     * `[min, max]` (optionally pre-filtered by [fastMatchQuery]), matching Lucene's `LongRange.getQuery`.
     */
    public fun getQuery(fastMatchQuery: Query?, valuesSource: MultiLongValuesSource): Query =
        rangeValueQuery(
            range = this,
            fastMatchQuery = fastMatchQuery,
            matchLeaf = { ctx ->
                val mv = valuesSource.getValues(ctx)
                val pred: (Int) -> Boolean = { doc ->
                    if (!mv.advanceExact(doc)) {
                        false
                    } else {
                        val count = mv.getValueCount().toInt()
                        var hit = false
                        for (i in 0 until count) {
                            if (accept(mv.nextValue())) hit = true
                        }
                        hit
                    }
                }
                pred
            },
            tag = "LongRange($label:$valuesSource)",
        )

    override fun equals(other: Any?): Boolean =
        other is LongRange && label == other.label && min == other.min && max == other.max

    override fun hashCode(): Int {
        var result = label.hashCode()
        result = 31 * result + min.hashCode()
        result = 31 * result + max.hashCode()
        return result
    }

    override fun toString(): String = "LongRange($label: $min to $max)"

    public companion object {
        /** Matches indexed `LongRange` fields intersecting `[min, max]`, matching Lucene's `LongRange.newIntersectsQuery`. */
        public fun newIntersectsQuery(field: String, min: LongArray, max: LongArray): RangeFieldQuery =
            RangeFieldQuery.longs(field, min, max, RangeRelation.Intersects)

        /** Matches indexed `LongRange` fields completely containing `[min, max]`, matching Lucene's `LongRange.newContainsQuery`. */
        public fun newContainsQuery(field: String, min: LongArray, max: LongArray): RangeFieldQuery =
            RangeFieldQuery.longs(field, min, max, RangeRelation.Contains)

        /** Matches indexed `LongRange` fields completely within `[min, max]`, matching Lucene's `LongRange.newWithinQuery`. */
        public fun newWithinQuery(field: String, min: LongArray, max: LongArray): RangeFieldQuery =
            RangeFieldQuery.longs(field, min, max, RangeRelation.Within)

        /** Matches indexed `LongRange` fields crossing `[min, max]`, matching Lucene's `LongRange.newCrossesQuery`. */
        public fun newCrossesQuery(field: String, min: LongArray, max: LongArray): RangeFieldQuery =
            RangeFieldQuery.longs(field, min, max, RangeRelation.Crosses)

        /** Validates and encodes `[min, max]` bounds, matching Lucene's `LongRange.verifyAndEncode`. */
        public fun verifyAndEncode(min: LongArray, max: LongArray): ByteArray = RangeEncoding.longs(min, max)

        /** Validates and writes encoded `[min, max]` bounds into [bytes], matching Lucene's `LongRange.verifyAndEncode`. */
        public fun verifyAndEncode(min: LongArray, max: LongArray, bytes: ByteArray) {
            val encoded = RangeEncoding.longs(min, max)
            require(bytes.size == encoded.size) { "bytes length must be ${encoded.size}, got ${bytes.size}" }
            encoded.copyInto(bytes)
        }
    }
}

/**
 * Closed floating-point interval `[min, max]` with a display [label], normalizing exclusive bounds
 * using `nextUp`/`nextDown` identically to Apache Lucene's `DoubleRange`.
 */
public class DoubleRange(
    label: String,
    minIn: Double,
    minInclusive: Boolean,
    maxIn: Double,
    maxInclusive: Boolean,
) : FacetRange(label) {
    /** Inclusive lower bound. */
    public val min: Double

    /** Inclusive upper bound. */
    public val max: Double

    internal val minSortable: Long
    internal val maxSortable: Long

    init {
        require(!minIn.isNaN()) { "min cannot be NaN" }
        require(!maxIn.isNaN()) { "max cannot be NaN" }
        val lo = if (!minInclusive) minIn.nextUp() else minIn
        val hi = if (!maxInclusive) maxIn.nextDown() else maxIn
        require(lo <= hi) { "range \"$label\" cannot match any values: min=$lo > max=$hi" }
        this.min = lo
        this.max = hi
        this.minSortable = doubleToSortableLong(lo)
        this.maxSortable = doubleToSortableLong(hi)
    }

    /** Returns `true` if [value] lies within `[min, max]`. */
    public fun accept(value: Double): Boolean = value >= min && value <= max

    internal fun acceptSortable(sortableBits: Long): Boolean =
        sortableBits in minSortable..maxSortable

    /** Returns a [DoubleRangeQuery] matching documents with points inside this range in [field]. */
    public fun toQuery(field: String): Query = DoubleRangeQuery(field, min, max)

    /**
     * Returns a [Query] matching documents whose [valueSource] value falls within `[min, max]`
     * (optionally pre-filtered by [fastMatchQuery]), matching Lucene's `DoubleRange.getQuery`.
     */
    public fun getQuery(fastMatchQuery: Query?, valueSource: DoubleValuesSource): Query =
        rangeValueQuery(
            range = this,
            fastMatchQuery = fastMatchQuery,
            matchDoc = { ctx, scores, doc ->
                val fv = FunctionEvaluator(listOf(ctx), BM25Similarity()) { scores }
                val v = fv.values(valueSource, listOf(ctx.docBase + doc), scores)[ctx.docBase + doc]
                v != null && !v.isNaN() && accept(v)
            },
            tag = "DoubleRange($label:$valueSource)",
        )

    /**
     * Returns a [Query] matching documents where at least one value from [valuesSource] falls within
     * `[min, max]` (optionally pre-filtered by [fastMatchQuery]), matching Lucene's `DoubleRange.getQuery`.
     */
    public fun getQuery(fastMatchQuery: Query?, valuesSource: MultiDoubleValuesSource): Query =
        rangeValueQuery(
            range = this,
            fastMatchQuery = fastMatchQuery,
            matchLeaf = { ctx ->
                val mv = valuesSource.getValues(ctx)
                val pred: (Int) -> Boolean = { doc ->
                    if (!mv.advanceExact(doc)) {
                        false
                    } else {
                        val count = mv.getValueCount().toInt()
                        var hit = false
                        for (i in 0 until count) {
                            if (accept(mv.nextValue())) hit = true
                        }
                        hit
                    }
                }
                pred
            },
            tag = "DoubleRange($label:$valuesSource)",
        )

    override fun equals(other: Any?): Boolean =
        other is DoubleRange &&
            label == other.label &&
            min.toRawBits() == other.min.toRawBits() &&
            max.toRawBits() == other.max.toRawBits()

    override fun hashCode(): Int {
        var result = label.hashCode()
        result = 31 * result + min.toRawBits().hashCode()
        result = 31 * result + max.toRawBits().hashCode()
        return result
    }

    override fun toString(): String = "DoubleRange($label: $min to $max)"

    public companion object {
        /** Matches indexed `DoubleRange` fields intersecting `[min, max]`, matching Lucene's `DoubleRange.newIntersectsQuery`. */
        public fun newIntersectsQuery(field: String, min: DoubleArray, max: DoubleArray): RangeFieldQuery =
            RangeFieldQuery.doubles(field, min, max, RangeRelation.Intersects)

        /** Matches indexed `DoubleRange` fields completely containing `[min, max]`, matching Lucene's `DoubleRange.newContainsQuery`. */
        public fun newContainsQuery(field: String, min: DoubleArray, max: DoubleArray): RangeFieldQuery =
            RangeFieldQuery.doubles(field, min, max, RangeRelation.Contains)

        /** Matches indexed `DoubleRange` fields completely within `[min, max]`, matching Lucene's `DoubleRange.newWithinQuery`. */
        public fun newWithinQuery(field: String, min: DoubleArray, max: DoubleArray): RangeFieldQuery =
            RangeFieldQuery.doubles(field, min, max, RangeRelation.Within)

        /** Matches indexed `DoubleRange` fields crossing `[min, max]`, matching Lucene's `DoubleRange.newCrossesQuery`. */
        public fun newCrossesQuery(field: String, min: DoubleArray, max: DoubleArray): RangeFieldQuery =
            RangeFieldQuery.doubles(field, min, max, RangeRelation.Crosses)

        /** Validates and encodes `[min, max]` bounds, matching Lucene's `DoubleRange.verifyAndEncode`. */
        public fun verifyAndEncode(min: DoubleArray, max: DoubleArray): ByteArray = RangeEncoding.doubles(min, max)

        /** Validates and writes encoded `[min, max]` bounds into [bytes], matching Lucene's `DoubleRange.verifyAndEncode`. */
        public fun verifyAndEncode(min: DoubleArray, max: DoubleArray, bytes: ByteArray) {
            val encoded = RangeEncoding.doubles(min, max)
            require(bytes.size == encoded.size) { "bytes length must be ${encoded.size}, got ${bytes.size}" }
            encoded.copyInto(bytes)
        }
    }
}

internal fun doubleToSortableLong(value: Double): Long {
    val bits = value.toRawBits()
    return bits xor ((bits shr 63) and Long.MAX_VALUE)
}

/**
 * Per-document cursor yielding zero or more 64-bit integer values in order, matching Apache
 * Lucene's `org.apache.lucene.facet.MultiLongValues`.
 */
public abstract class MultiLongValues {
    /** Positions this cursor on segment-local document [doc], returning `true` if values exist. */
    public abstract fun advanceExact(doc: Int): Boolean

    /** Returns the number of values available for the current document. */
    public abstract fun getValueCount(): Long

    /** Returns the next 64-bit value for the current document. */
    public abstract fun nextValue(): Long
}

/**
 * Segment-scoped factory producing [MultiLongValues] cursors for range faceting, matching Apache
 * Lucene's `org.apache.lucene.facet.MultiLongValuesSource`.
 */
public abstract class MultiLongValuesSource {
    /** Returns a [MultiLongValues] cursor bound to segment [ctx]. */
    public abstract fun getValues(ctx: LeafReaderContext): MultiLongValues

    /** Converts this source into a [MultiDoubleValuesSource] widening values via `toDouble()`. */
    public fun toMultiDoubleValuesSource(): MultiDoubleValuesSource {
        val self = this
        return object : MultiDoubleValuesSource() {
            override fun getValues(ctx: LeafReaderContext): MultiDoubleValues {
                val lv = self.getValues(ctx)
                return object : MultiDoubleValues() {
                    override fun advanceExact(doc: Int): Boolean = lv.advanceExact(doc)
                    override fun getValueCount(): Long = lv.getValueCount()
                    override fun nextValue(): Double = lv.nextValue().toDouble()
                }
            }
        }
    }

    private class SingleValuedWrapper(val inner: DoubleValuesSource) : MultiLongValuesSource() {
        override fun getValues(ctx: LeafReaderContext): MultiLongValues {
            val fv = FunctionEvaluator(listOf(ctx), BM25Similarity()) { emptyMap() }
            return object : MultiLongValues() {
                private var hasValue = false
                private var value = 0L

                override fun advanceExact(doc: Int): Boolean {
                    val v = fv.values(inner, listOf(ctx.docBase + doc), null)[ctx.docBase + doc]
                    hasValue = v != null && !v.isNaN()
                    if (hasValue) value = v!!.toLong()
                    return hasValue
                }

                override fun getValueCount(): Long = if (hasValue) 1L else 0L

                override fun nextValue(): Long = value
            }
        }
    }

    public companion object {
        private object EmptyMultiLongValues : MultiLongValues() {
            override fun advanceExact(doc: Int): Boolean = false
            override fun getValueCount(): Long = 0L
            override fun nextValue(): Long = 0L
        }

        /** Reads multi-valued `SortedNumericDocValues` (falling back to single-valued `NumericDocValues`) from [field]. */
        public fun fromLongField(field: String): MultiLongValuesSource = object : MultiLongValuesSource() {
            override fun getValues(ctx: LeafReaderContext): MultiLongValues {
                val multi = ctx.reader.sortedNumericDocValues(field)
                if (multi != null) {
                    return object : MultiLongValues() {
                        private var values: LongArray = LongArray(0)
                        private var idx = 0

                        override fun advanceExact(doc: Int): Boolean {
                            if (!multi.advanceExact(doc)) {
                                values = LongArray(0)
                                idx = 0
                                return false
                            }
                            values = multi.longValues()
                            idx = 0
                            return values.isNotEmpty()
                        }

                        override fun getValueCount(): Long = values.size.toLong()

                        override fun nextValue(): Long = values[idx++]
                    }
                }
                val single = ctx.reader.numericDocValues(field) ?: return EmptyMultiLongValues
                return object : MultiLongValues() {
                    private var present = false
                    private var value = 0L

                    override fun advanceExact(doc: Int): Boolean {
                        present = single.advanceExact(doc)
                        if (present) value = single.longValue()
                        return present
                    }

                    override fun getValueCount(): Long = if (present) 1L else 0L

                    override fun nextValue(): Long = value
                }
            }
        }

        /** Reads integer values from [field], matching `MultiLongValuesSource.fromIntField`. */
        public fun fromIntField(field: String): MultiLongValuesSource = fromLongField(field)

        /** Wraps a single-valued [DoubleValuesSource] as a [MultiLongValuesSource]. */
        public fun fromSingleValued(source: DoubleValuesSource): MultiLongValuesSource =
            SingleValuedWrapper(source)

        /** Unwraps a [MultiLongValuesSource] created with [fromSingleValued], or returns `null`. */
        public fun unwrapSingleton(source: MultiLongValuesSource): DoubleValuesSource? =
            (source as? SingleValuedWrapper)?.inner
    }
}

/**
 * Per-document cursor yielding zero or more 64-bit IEEE-754 double values, matching Apache
 * Lucene's `org.apache.lucene.facet.MultiDoubleValues`.
 */
public abstract class MultiDoubleValues {
    /** Positions this cursor on segment-local document [doc], returning `true` if values exist. */
    public abstract fun advanceExact(doc: Int): Boolean

    /** Returns the number of values available for the current document. */
    public abstract fun getValueCount(): Long

    /** Returns the next double value for the current document. */
    public abstract fun nextValue(): Double
}

/**
 * Segment-scoped factory producing [MultiDoubleValues] cursors for range faceting, matching Apache
 * Lucene's `org.apache.lucene.facet.MultiDoubleValuesSource`.
 */
public abstract class MultiDoubleValuesSource {
    /** Returns a [MultiDoubleValues] cursor bound to segment [ctx]. */
    public abstract fun getValues(ctx: LeafReaderContext): MultiDoubleValues

    /** Converts this source into a [MultiLongValuesSource] encoding values via sortable-long bits. */
    public fun toMultiLongValuesSource(): MultiLongValuesSource {
        val self = this
        return object : MultiLongValuesSource() {
            override fun getValues(ctx: LeafReaderContext): MultiLongValues {
                val dv = self.getValues(ctx)
                return object : MultiLongValues() {
                    override fun advanceExact(doc: Int): Boolean = dv.advanceExact(doc)
                    override fun getValueCount(): Long = dv.getValueCount()
                    override fun nextValue(): Long = doubleToSortableLong(dv.nextValue())
                }
            }
        }
    }

    /** Alias matching Lucene 10.6 `MultiDoubleValuesSource.toSortableMultiLongValuesSource()`. */
    public fun toSortableMultiLongValuesSource(): MultiLongValuesSource = toMultiLongValuesSource()

    private class SingleValuedWrapper(val inner: DoubleValuesSource) : MultiDoubleValuesSource() {
        override fun getValues(ctx: LeafReaderContext): MultiDoubleValues {
            val fv = FunctionEvaluator(listOf(ctx), BM25Similarity()) { emptyMap() }
            return object : MultiDoubleValues() {
                private var hasValue = false
                private var value = 0.0

                override fun advanceExact(doc: Int): Boolean {
                    val v = fv.values(inner, listOf(ctx.docBase + doc), null)[ctx.docBase + doc]
                    hasValue = v != null && !v.isNaN()
                    if (hasValue) value = v!!
                    return hasValue
                }

                override fun getValueCount(): Long = if (hasValue) 1L else 0L

                override fun nextValue(): Double = value
            }
        }
    }

    public companion object {
        private object EmptyMultiDoubleValues : MultiDoubleValues() {
            override fun advanceExact(doc: Int): Boolean = false
            override fun getValueCount(): Long = 0L
            override fun nextValue(): Double = 0.0
        }

        /** Reads multi-valued `SortedNumericDocValues` (or `NumericDocValues`) from [field] using [decoder]. */
        public fun fromField(
            field: String,
            decoder: (Long) -> Double,
        ): MultiDoubleValuesSource = object : MultiDoubleValuesSource() {
            override fun getValues(ctx: LeafReaderContext): MultiDoubleValues {
                val multi = ctx.reader.sortedNumericDocValues(field)
                if (multi != null) {
                    return object : MultiDoubleValues() {
                        private var values: LongArray = LongArray(0)
                        private var idx = 0

                        override fun advanceExact(doc: Int): Boolean {
                            if (!multi.advanceExact(doc)) {
                                values = LongArray(0)
                                idx = 0
                                return false
                            }
                            values = multi.longValues()
                            idx = 0
                            return values.isNotEmpty()
                        }

                        override fun getValueCount(): Long = values.size.toLong()

                        override fun nextValue(): Double = decoder(values[idx++])
                    }
                }
                val single = ctx.reader.numericDocValues(field) ?: return EmptyMultiDoubleValues
                return object : MultiDoubleValues() {
                    private var present = false
                    private var value = 0.0

                    override fun advanceExact(doc: Int): Boolean {
                        present = single.advanceExact(doc)
                        if (present) value = decoder(single.longValue())
                        return present
                    }

                    override fun getValueCount(): Long = if (present) 1L else 0L

                    override fun nextValue(): Double = value
                }
            }
        }

        /** Reads IEEE-754 double bit patterns (`DoubleDocValuesField`) from [field]. */
        public fun fromDoubleField(field: String): MultiDoubleValuesSource =
            fromField(field) { Double.fromBits(it) }

        /** Reads IEEE-754 float bit patterns (`FloatDocValuesField`) from [field]. */
        public fun fromFloatField(field: String): MultiDoubleValuesSource =
            fromField(field) { Float.fromBits(it.toInt()).toDouble() }

        /** Reads 64-bit signed integer values from [field] as doubles. */
        public fun fromLongField(field: String): MultiDoubleValuesSource =
            fromField(field) { it.toDouble() }

        /** Reads 32-bit signed integer values from [field] as doubles. */
        public fun fromIntField(field: String): MultiDoubleValuesSource =
            fromField(field) { it.toInt().toDouble() }

        /** Reads sortable-bit double values indexed via [DoubleField] / `SortedNumericDocValuesField`. */
        public fun fromSortableDoubleField(field: String): MultiDoubleValuesSource =
            fromField(field) { DoublePoint.fromSortableDoubleLong(it) }

        /** Reads sortable-bit float values indexed via [FloatField] / `SortedNumericDocValuesField`. */
        public fun fromSortableFloatField(field: String): MultiDoubleValuesSource =
            fromField(field) { FloatPoint.fromSortableFloatInt(it.toInt()).toDouble() }

        /** Wraps a single-valued [DoubleValuesSource] as a [MultiDoubleValuesSource]. */
        public fun fromSingleValued(source: DoubleValuesSource): MultiDoubleValuesSource =
            SingleValuedWrapper(source)

        /** Unwraps a [MultiDoubleValuesSource] created with [fromSingleValued], or returns `null`. */
        public fun unwrapSingleton(source: MultiDoubleValuesSource): DoubleValuesSource? =
            (source as? SingleValuedWrapper)?.inner
    }
}

private fun matchingDocsIndexReader(hits: FacetsCollector): IndexReader {
    val leafContexts = hits.getMatchingDocs().map { it.context }
    return object : IndexReader() {
        override fun leaves(): List<LeafReaderContext> = leafContexts
        override fun doClose() {}
    }
}

/**
 * Base class for [Facets] implementations that accept an optional [fastMatchQuery] to pre-filter
 * candidate documents before evaluating facet values, matching Apache Lucene's
 * `FacetCountsWithFilterQuery`.
 *
 * @property fastMatchQuery Optional query used to restrict candidate documents before counting, or
 *   `null` to check all matching documents.
 */
public abstract class FacetCountsWithFilterQuery protected constructor(
    protected val fastMatchQuery: Query?,
) : Facets {
    /**
     * Builds a segment-local [DocIdSetIterator] intersecting [hits], all [iterators], and (when
     * non-null) [fastMatchQuery], matching Apache Lucene's `FacetCountsWithFilterQuery.createIterator`.
     *
     * Returns `null` if any supplied iterator is `null` or if [fastMatchQuery] matches no
     * documents in [hits]'s leaf segment.
     */
    protected fun createIterator(
        hits: FacetsCollector.MatchingDocs,
        vararg iterators: DocIdSetIterator?,
    ): DocIdSetIterator? {
        for (it in iterators) {
            if (it == null) return null
        }

        val sortedDocs = hits.docs.let { docs ->
            if (docs.size > 1 && (1 until docs.size).any { i -> docs[i] <= docs[i - 1] }) {
                docs.sorted().distinct().toIntArray()
            } else {
                docs
            }
        }

        val allIterators = ArrayList<DocIdSetIterator>(2 + iterators.size)
        allIterators.add(IntArrayDocIdSetIterator(sortedDocs))
        for (it in iterators) {
            if (it != null) allIterators.add(it)
        }

        if (fastMatchQuery != null) {
            val leafReader = object : IndexReader() {
                override fun leaves(): List<LeafReaderContext> = listOf(hits.context)
                override fun doClose() {}
            }
            val globalMatches = IndexSearcher(leafReader).matchingScores(fastMatchQuery).keys
            val docBase = hits.context.docBase
            val maxDoc = hits.context.reader.maxDoc
            val fastLocalDocs = globalMatches
                .map { it - docBase }
                .filter { it in 0 until maxDoc }
                .sorted()
                .toIntArray()
            if (fastLocalDocs.isEmpty()) {
                return null
            }
            allIterators.add(IntArrayDocIdSetIterator(fastLocalDocs))
        }

        return if (allIterators.size == 1) {
            allIterators[0]
        } else {
            ConjunctionDocIdSetIterator(allIterators)
        }
    }

    private class ConjunctionDocIdSetIterator(
        iterators: List<DocIdSetIterator>,
    ) : DocIdSetIterator() {
        private val lead: DocIdSetIterator
        private val others: Array<DocIdSetIterator>
        private var curDoc: Int = -1

        init {
            val ordered = iterators.sortedBy { it.cost() }
            lead = ordered[0]
            others = ordered.drop(1).toTypedArray()
        }

        override fun docID(): Int = curDoc

        override fun nextDoc(): Int = advanceToMatch(lead.nextDoc())

        override fun advance(target: Int): Int = advanceToMatch(lead.advance(target))

        override fun cost(): Long = lead.cost()

        private fun advanceToMatch(initialDoc: Int): Int {
            var doc = initialDoc
            outer@ while (doc != NO_MORE_DOCS) {
                for (other in others) {
                    val otherDoc = if (other.docID() < doc) other.advance(doc) else other.docID()
                    if (otherDoc == NO_MORE_DOCS) {
                        doc = NO_MORE_DOCS
                        break@outer
                    }
                    if (otherDoc > doc) {
                        doc = lead.advance(otherDoc)
                        continue@outer
                    }
                }
                break
            }
            curDoc = doc
            return doc
        }
    }
}

/**
 * Counts matching documents falling into each [LongRange] using a numeric or sorted-numeric
 * [MultiLongValuesSource], matching Apache Lucene's `LongRangeFacetCounts`.
 *
 * Multiple values on the same document landing in the same range count at most once per document.
 *
 * @property field Facet dimension / field name.
 * @property ranges Ranges to count.
 */
public class LongRangeFacetCounts : FacetCountsWithFilterQuery {
    /** Facet dimension / field name. */
    public val field: String

    /** Ranges counted by this instance. */
    public val ranges: List<LongRange>

    private val counts: IntArray
    private var totCount: Int = 0

    private constructor(
        field: String,
        ranges: List<LongRange>,
        hits: FacetsCollector?,
        reader: IndexReader?,
        matchingDocs: Collection<Int>?,
        valueSource: MultiLongValuesSource,
        fastMatchQuery: Query?,
    ) : super(fastMatchQuery) {
        this.field = field
        this.ranges = ranges
        this.counts = IntArray(ranges.size)
        val perDocMatched = BooleanArray(ranges.size)

        fun countLeaf(ctx: LeafReaderContext, localDocs: IntArray?) {
            val values = valueSource.getValues(ctx)
            val live = ctx.reader.liveDocs
            if (localDocs != null) {
                for (localDoc in localDocs) {
                    if (live != null && !live.get(localDoc)) continue
                    if (!values.advanceExact(localDoc)) continue
                    val vc = values.getValueCount()
                    if (vc <= 0L) continue
                    perDocMatched.fill(false)
                    var docMatchedAny = false
                    for (k in 0L until vc) {
                        val v = values.nextValue()
                        for (i in ranges.indices) {
                            if (!perDocMatched[i] && ranges[i].accept(v)) {
                                perDocMatched[i] = true
                                docMatchedAny = true
                            }
                        }
                    }
                    if (docMatchedAny) {
                        totCount++
                        for (i in ranges.indices) {
                            if (perDocMatched[i]) counts[i]++
                        }
                    }
                }
            } else {
                for (localDoc in 0 until ctx.reader.maxDoc) {
                    if (live != null && !live.get(localDoc)) continue
                    if (!values.advanceExact(localDoc)) continue
                    val vc = values.getValueCount()
                    if (vc <= 0L) continue
                    perDocMatched.fill(false)
                    var docMatchedAny = false
                    for (k in 0L until vc) {
                        val v = values.nextValue()
                        for (i in ranges.indices) {
                            if (!perDocMatched[i] && ranges[i].accept(v)) {
                                perDocMatched[i] = true
                                docMatchedAny = true
                            }
                        }
                    }
                    if (docMatchedAny) {
                        totCount++
                        for (i in ranges.indices) {
                            if (perDocMatched[i]) counts[i]++
                        }
                    }
                }
            }
        }

        if (hits != null) {
            val mdList = hits.getMatchingDocs()
            val fastAllowed = if (fastMatchQuery != null && mdList.isNotEmpty()) {
                IndexSearcher(matchingDocsIndexReader(hits)).matchingScores(fastMatchQuery).keys
            } else {
                null
            }
            for (md in mdList) {
                val filteredDocs = if (fastAllowed == null) {
                    md.docs
                } else {
                    md.docs.filter { (md.context.docBase + it) in fastAllowed }.toIntArray()
                }
                if (filteredDocs.isNotEmpty()) {
                    countLeaf(md.context, filteredDocs)
                }
            }
        } else if (reader != null) {
            val baseAllowed = matchingDocs?.toHashSet()
            val fastAllowed = if (fastMatchQuery != null) {
                IndexSearcher(reader).matchingScores(fastMatchQuery).keys
            } else {
                null
            }
            val effectiveWanted = when {
                baseAllowed != null && fastAllowed != null -> baseAllowed.intersect(fastAllowed)
                baseAllowed != null -> baseAllowed
                fastAllowed != null -> fastAllowed
                else -> null
            }
            for (ctx in reader.leaves()) {
                if (effectiveWanted == null) {
                    countLeaf(ctx, null)
                } else {
                    val base = ctx.docBase
                    val end = base + ctx.reader.maxDoc
                    val localDocs = effectiveWanted.filter { it in base until end }.map { it - base }.sorted().toIntArray()
                    if (localDocs.isNotEmpty()) {
                        countLeaf(ctx, localDocs)
                    }
                }
            }
        }
    }

    /** Primary reader/matching-docs constructor. */
    public constructor(
        field: String,
        reader: IndexReader,
        matchingDocs: Collection<Int>? = null,
        ranges: List<LongRange>,
    ) : this(field, ranges, null, reader, matchingDocs, MultiLongValuesSource.fromLongField(field), null)

    /** Vararg convenience constructor matching Lucene's `LongRangeFacetCounts`. */
    public constructor(
        field: String,
        reader: IndexReader,
        matchingDocs: Collection<Int>? = null,
        vararg ranges: LongRange,
    ) : this(field, reader, matchingDocs, ranges.toList())

    /** Convenience constructor executing [query] against [searcher] before counting. */
    public constructor(
        field: String,
        searcher: IndexSearcher,
        query: Query,
        vararg ranges: LongRange,
    ) : this(field, searcher.reader, searcher.matchingScores(query).keys, ranges.toList())

    /** Counts ranges over [hits] collected by [FacetsCollector] using [field]'s numeric doc values. */
    public constructor(
        field: String,
        hits: FacetsCollector,
        ranges: List<LongRange>,
    ) : this(field, ranges, hits, null, null, MultiLongValuesSource.fromLongField(field), null)

    /** Counts ranges over [hits] collected by [FacetsCollector] using [field]'s numeric doc values. */
    public constructor(
        field: String,
        hits: FacetsCollector,
        vararg ranges: LongRange,
    ) : this(field, hits, ranges.toList())

    /**
     * Counts ranges over [hits] reading values from [valueSource] and optionally pre-filtering
     * hits by [fastMatchQuery], matching Lucene's `LongRangeFacetCounts(field, valueSource, hits, fastMatchQuery, ranges)`.
     */
    public constructor(
        field: String,
        valueSource: MultiLongValuesSource,
        hits: FacetsCollector,
        fastMatchQuery: Query? = null,
        ranges: List<LongRange>,
    ) : this(field, ranges, hits, null, null, valueSource, fastMatchQuery)

    /** Vararg variant taking [valueSource], [hits], and optional [fastMatchQuery]. */
    public constructor(
        field: String,
        valueSource: MultiLongValuesSource,
        hits: FacetsCollector,
        fastMatchQuery: Query? = null,
        vararg ranges: LongRange,
    ) : this(field, valueSource, hits, fastMatchQuery, ranges.toList())

    /** Counts ranges directly over [reader] using [valueSource] and optional [fastMatchQuery]. */
    public constructor(
        field: String,
        valueSource: MultiLongValuesSource,
        reader: IndexReader,
        matchingDocs: Collection<Int>? = null,
        fastMatchQuery: Query? = null,
        ranges: List<LongRange>,
    ) : this(field, ranges, null, reader, matchingDocs, valueSource, fastMatchQuery)

    override fun allChildren(dim: String, vararg path: String): FacetResult {
        validateDimAndPath(dim, path)
        val labels = ranges.indices.map { i -> LabelAndValue(ranges[i].label, counts[i]) }
        return FacetResult(dim = dim, value = totCount, childCount = labels.size, labelValues = labels)
    }

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        validateDimAndPath(dim, path)
        if (totCount == 0 && counts.all { it == 0 }) {
            return FacetResult(dim = dim, value = 0, childCount = 0, labelValues = emptyList())
        }
        val nonZero = ArrayList<LabelAndValue>()
        for (i in ranges.indices) {
            if (counts[i] != 0) {
                nonZero.add(LabelAndValue(ranges[i].label, counts[i]))
            }
        }
        nonZero.sortWith(compareByDescending<LabelAndValue> { it.value }.thenBy { it.label })
        return FacetResult(
            dim = dim,
            value = totCount,
            childCount = nonZero.size,
            labelValues = nonZero.take(topN),
        )
    }

    override fun specificValue(dim: String, vararg path: String): Int {
        throw UnsupportedOperationException("specificValue is not supported by LongRangeFacetCounts")
    }

    override fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        return listOf(topChildren(topN, field))
    }

    private fun validateDimAndPath(dim: String, path: Array<out String>) {
        require(dim == field) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.isEmpty()) { "path.length should be 0" }
    }
}

/**
 * Counts matching documents falling into each [DoubleRange] using a double [MultiDoubleValuesSource]
 * (or numeric/sorted-numeric doc-values field with IEEE-754 double bits by default), matching
 * Apache Lucene's `DoubleRangeFacetCounts`.
 *
 * Multiple values on the same document landing in the same range count at most once per document.
 *
 * @property field Facet dimension / field name.
 * @property ranges Ranges to count.
 */
public class DoubleRangeFacetCounts : FacetCountsWithFilterQuery {
    /** Facet dimension / field name. */
    public val field: String

    /** Ranges counted by this instance. */
    public val ranges: List<DoubleRange>

    private val counts: IntArray
    private var totCount: Int = 0

    private constructor(
        field: String,
        ranges: List<DoubleRange>,
        hits: FacetsCollector?,
        reader: IndexReader?,
        matchingDocs: Collection<Int>?,
        valueSource: MultiDoubleValuesSource,
        fastMatchQuery: Query?,
    ) : super(fastMatchQuery) {
        this.field = field
        this.ranges = ranges
        this.counts = IntArray(ranges.size)
        val sortableSource = valueSource.toMultiLongValuesSource()
        val longRanges = ranges.map { LongRange(it.label, it.minSortable, true, it.maxSortable, true) }
        val perDocMatched = BooleanArray(ranges.size)

        fun countLeaf(ctx: LeafReaderContext, localDocs: IntArray?) {
            val values = sortableSource.getValues(ctx)
            val live = ctx.reader.liveDocs
            if (localDocs != null) {
                for (localDoc in localDocs) {
                    if (live != null && !live.get(localDoc)) continue
                    if (!values.advanceExact(localDoc)) continue
                    val vc = values.getValueCount()
                    if (vc <= 0L) continue
                    perDocMatched.fill(false)
                    var docMatchedAny = false
                    for (k in 0L until vc) {
                        val sortable = values.nextValue()
                        for (i in longRanges.indices) {
                            if (!perDocMatched[i] && longRanges[i].accept(sortable)) {
                                perDocMatched[i] = true
                                docMatchedAny = true
                            }
                        }
                    }
                    if (docMatchedAny) {
                        totCount++
                        for (i in longRanges.indices) {
                            if (perDocMatched[i]) counts[i]++
                        }
                    }
                }
            } else {
                for (localDoc in 0 until ctx.reader.maxDoc) {
                    if (live != null && !live.get(localDoc)) continue
                    if (!values.advanceExact(localDoc)) continue
                    val vc = values.getValueCount()
                    if (vc <= 0L) continue
                    perDocMatched.fill(false)
                    var docMatchedAny = false
                    for (k in 0L until vc) {
                        val sortable = values.nextValue()
                        for (i in longRanges.indices) {
                            if (!perDocMatched[i] && longRanges[i].accept(sortable)) {
                                perDocMatched[i] = true
                                docMatchedAny = true
                            }
                        }
                    }
                    if (docMatchedAny) {
                        totCount++
                        for (i in longRanges.indices) {
                            if (perDocMatched[i]) counts[i]++
                        }
                    }
                }
            }
        }

        if (hits != null) {
            val mdList = hits.getMatchingDocs()
            val fastAllowed = if (fastMatchQuery != null && mdList.isNotEmpty()) {
                IndexSearcher(matchingDocsIndexReader(hits)).matchingScores(fastMatchQuery).keys
            } else {
                null
            }
            for (md in mdList) {
                val filteredDocs = if (fastAllowed == null) {
                    md.docs
                } else {
                    md.docs.filter { (md.context.docBase + it) in fastAllowed }.toIntArray()
                }
                if (filteredDocs.isNotEmpty()) {
                    countLeaf(md.context, filteredDocs)
                }
            }
        } else if (reader != null) {
            val baseAllowed = matchingDocs?.toHashSet()
            val fastAllowed = if (fastMatchQuery != null) {
                IndexSearcher(reader).matchingScores(fastMatchQuery).keys
            } else {
                null
            }
            val effectiveWanted = when {
                baseAllowed != null && fastAllowed != null -> baseAllowed.intersect(fastAllowed)
                baseAllowed != null -> baseAllowed
                fastAllowed != null -> fastAllowed
                else -> null
            }
            for (ctx in reader.leaves()) {
                if (effectiveWanted == null) {
                    countLeaf(ctx, null)
                } else {
                    val base = ctx.docBase
                    val end = base + ctx.reader.maxDoc
                    val localDocs = effectiveWanted.filter { it in base until end }.map { it - base }.sorted().toIntArray()
                    if (localDocs.isNotEmpty()) {
                        countLeaf(ctx, localDocs)
                    }
                }
            }
        }
    }

    /** Primary reader/matching-docs constructor. */
    public constructor(
        field: String,
        reader: IndexReader,
        matchingDocs: Collection<Int>? = null,
        ranges: List<DoubleRange>,
    ) : this(field, ranges, null, reader, matchingDocs, MultiDoubleValuesSource.fromDoubleField(field), null)

    /** Vararg convenience constructor matching Lucene's `DoubleRangeFacetCounts`. */
    public constructor(
        field: String,
        reader: IndexReader,
        matchingDocs: Collection<Int>? = null,
        vararg ranges: DoubleRange,
    ) : this(field, reader, matchingDocs, ranges.toList())

    /** Convenience constructor executing [query] against [searcher] before counting. */
    public constructor(
        field: String,
        searcher: IndexSearcher,
        query: Query,
        vararg ranges: DoubleRange,
    ) : this(field, searcher.reader, searcher.matchingScores(query).keys, ranges.toList())

    /** Counts ranges over [hits] collected by [FacetsCollector] using [field]'s double doc values. */
    public constructor(
        field: String,
        hits: FacetsCollector,
        ranges: List<DoubleRange>,
    ) : this(field, ranges, hits, null, null, MultiDoubleValuesSource.fromDoubleField(field), null)

    /** Counts ranges over [hits] collected by [FacetsCollector] using [field]'s double doc values. */
    public constructor(
        field: String,
        hits: FacetsCollector,
        vararg ranges: DoubleRange,
    ) : this(field, hits, ranges.toList())

    /**
     * Counts ranges over [hits] reading values from [valueSource] and optionally pre-filtering
     * hits by [fastMatchQuery], matching Lucene's `DoubleRangeFacetCounts(field, valueSource, hits, fastMatchQuery, ranges)`.
     */
    public constructor(
        field: String,
        valueSource: MultiDoubleValuesSource,
        hits: FacetsCollector,
        fastMatchQuery: Query? = null,
        ranges: List<DoubleRange>,
    ) : this(field, ranges, hits, null, null, valueSource, fastMatchQuery)

    /** Vararg variant taking [valueSource], [hits], and optional [fastMatchQuery]. */
    public constructor(
        field: String,
        valueSource: MultiDoubleValuesSource,
        hits: FacetsCollector,
        fastMatchQuery: Query? = null,
        vararg ranges: DoubleRange,
    ) : this(field, valueSource, hits, fastMatchQuery, ranges.toList())

    /** Counts ranges directly over [reader] using [valueSource] and optional [fastMatchQuery]. */
    public constructor(
        field: String,
        valueSource: MultiDoubleValuesSource,
        reader: IndexReader,
        matchingDocs: Collection<Int>? = null,
        fastMatchQuery: Query? = null,
        ranges: List<DoubleRange>,
    ) : this(field, ranges, null, reader, matchingDocs, valueSource, fastMatchQuery)

    override fun allChildren(dim: String, vararg path: String): FacetResult {
        validateDimAndPath(dim, path)
        val labels = ranges.indices.map { i -> LabelAndValue(ranges[i].label, counts[i]) }
        return FacetResult(dim = dim, value = totCount, childCount = labels.size, labelValues = labels)
    }

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        validateDimAndPath(dim, path)
        if (totCount == 0 && counts.all { it == 0 }) {
            return FacetResult(dim = dim, value = 0, childCount = 0, labelValues = emptyList())
        }
        val nonZero = ArrayList<LabelAndValue>()
        for (i in ranges.indices) {
            if (counts[i] != 0) {
                nonZero.add(LabelAndValue(ranges[i].label, counts[i]))
            }
        }
        nonZero.sortWith(compareByDescending<LabelAndValue> { it.value }.thenBy { it.label })
        return FacetResult(
            dim = dim,
            value = totCount,
            childCount = nonZero.size,
            labelValues = nonZero.take(topN),
        )
    }

    override fun specificValue(dim: String, vararg path: String): Int {
        throw UnsupportedOperationException("specificValue is not supported by DoubleRangeFacetCounts")
    }

    override fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        return listOf(topChildren(topN, field))
    }

    private fun validateDimAndPath(dim: String, path: Array<out String>) {
        require(dim == field) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.isEmpty()) { "path.length should be 0" }
    }
}

/**
 * Helper utilities for facet iteration, matching Apache Lucene's `org.apache.lucene.facet.FacetUtils`.
 */
public object FacetUtils {
    /**
     * Wraps [it] to skip deleted documents indicated by [liveDocs], or returns [it] unchanged
     * when [liveDocs] is `null`.
     */
    public fun liveDocsDISI(it: DocIdSetIterator, liveDocs: Bits?): DocIdSetIterator {
        if (liveDocs == null) return it
        return object : FilteredDocIdSetIterator(it) {
            override fun match(doc: Int): Boolean = liveDocs.get(doc)
        }
    }
}

/**
 * Wraps an [IndexReader] and resolves global sorted-set ordinals and dimension ranges/hierarchies
 * using indexed `SortedSetDocValues`, matching Apache Lucene's `SortedSetDocValuesReaderState`.
 */
public abstract class SortedSetDocValuesReaderState protected constructor() {
    /**
     * Inclusive start/end ordinal range for a flat dimension, matching
     * `SortedSetDocValuesReaderState.OrdRange`.
     */
    public data class OrdRange(
        /** Inclusive start ordinal. */
        public val start: Int,
        /** Inclusive end ordinal. */
        public val end: Int,
    ) {
        /** Iterates from [start] to [end] inclusive. */
        public fun iterator(): IntIterator = object : IntIterator() {
            private var current: Int = start

            override fun hasNext(): Boolean = current <= end

            override fun nextInt(): Int = if (current <= end) current++ else INVALID_ORDINAL
        }
    }

    /**
     * Holds child and sibling linkage for a hierarchical dimension, matching
     * `SortedSetDocValuesReaderState.DimTree`.
     */
    public class DimTree(
        /** Global ordinal of the root dimension node. */
        public val dimStartOrd: Int,
        siblings: List<Int>,
        hasChildren: List<Boolean>,
    ) {
        private val hasChildrenBits: FixedBitSet
        private val siblingArray: IntArray

        init {
            require(siblings.size == hasChildren.size) {
                "Sibling list and children list must have the same size. Got sibling list size of " +
                    "${siblings.size} and child list size of ${hasChildren.size}"
            }
            hasChildrenBits = FixedBitSet(hasChildren.size)
            siblingArray = IntArray(siblings.size)
            for (i in siblings.indices) {
                if (hasChildren[i]) {
                    hasChildrenBits.set(i)
                }
                siblingArray[i] = siblings[i]
            }
        }

        /** Iterates over all direct first-level child ordinals of the dimension. */
        public fun iterator(): IntIterator = iterator(dimStartOrd)

        /** Iterates over all direct child ordinals of [pathOrd]. */
        public fun iterator(pathOrd: Int): IntIterator = object : IntIterator() {
            private var atStart: Boolean = true
            private var currentOrd: Int = pathOrd - dimStartOrd

            override fun hasNext(): Boolean =
                if (atStart) {
                    currentOrd in 0 until hasChildrenBits.length && hasChildrenBits.get(currentOrd)
                } else {
                    currentOrd in siblingArray.indices && siblingArray[currentOrd] != INVALID_ORDINAL
                }

            override fun nextInt(): Int {
                if (atStart) {
                    if (currentOrd !in 0 until hasChildrenBits.length) return INVALID_ORDINAL
                    atStart = false
                    return if (hasChildrenBits.get(currentOrd)) {
                        currentOrd++
                        currentOrd + dimStartOrd
                    } else {
                        INVALID_ORDINAL
                    }
                }
                currentOrd = siblingArray[currentOrd]
                return if (currentOrd == INVALID_ORDINAL) INVALID_ORDINAL else currentOrd + dimStartOrd
            }
        }
    }

    /** Indexed sorted-set facet field read by this state. */
    public abstract fun getField(): String

    /** Backing [IndexReader]. */
    public abstract fun getReader(): IndexReader

    /** Number of unique sorted-set facet ordinals across all leaves. */
    public abstract fun getSize(): Int

    /** Associated [FacetsConfig]. */
    public abstract fun getFacetsConfig(): FacetsConfig

    /** Returns the [OrdRange] for flat dimension [dim], or `null` if absent. */
    public abstract fun getOrdRange(dim: String): OrdRange?

    /** Returns the mapping from flat dimension name to [OrdRange]. */
    public abstract fun getPrefixToOrdRange(): Map<String, OrdRange>

    /** Returns the [DimTree] for hierarchical dimension [dim], or `null` if absent. */
    public abstract fun getDimTree(dim: String): DimTree?

    /** Returns all indexed facet dimensions tracked by this state. */
    public abstract fun getDims(): Iterable<String>

    /** Returns the encoded facet path string for global ordinal [ord]. */
    public abstract fun lookupOrd(ord: Int): String

    /** Returns a [SortedSetDocValues] view over the underlying sorted-set field across the reader, or `null`. */
    public abstract fun getDocValues(): SortedSetDocValues?

    /** Returns the top-level dimension name for global ordinal [ord]. */
    public fun getDimension(ord: Int): String = FacetsConfig.stringToPath(lookupOrd(ord))[0]

    public companion object {
        /** Sentinel representing an invalid or exhausted ordinal (`-1`). */
        public const val INVALID_ORDINAL: Int = -1
    }
}

/**
 * Default [SortedSetDocValuesReaderState] implementation computing global sorted-set facet ordinals
 * and flat/hierarchical lookup structures from [reader], matching Lucene's
 * `DefaultSortedSetDocValuesReaderState`.
 */
public class DefaultSortedSetDocValuesReaderState(
    private val reader: IndexReader,
    private val field: String = FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
    private val config: FacetsConfig = FacetsConfig(),
) : SortedSetDocValuesReaderState() {
    /** Creates state reading from [FacetsConfig.DEFAULT_INDEX_FIELD_NAME] with [config]. */
    public constructor(
        reader: IndexReader,
        config: FacetsConfig,
    ) : this(reader, FacetsConfig.DEFAULT_INDEX_FIELD_NAME, config)

    private data class OrdAndComponent(val ord: Int, val component: List<String>)

    private val terms: List<String>
    private val prefixToDimTree: MutableMap<String, DimTree> = LinkedHashMap()
    private val prefixToOrdRange: MutableMap<String, OrdRange> = LinkedHashMap()

    init {
        val distinct = HashSet<String>()
        var sawSortedSetField = false
        for (ctx in reader.leaves()) {
            val fi = ctx.reader.fieldInfos.fieldInfo(field)
            if (fi != null && fi.docValuesType != DocValuesType.SORTED_SET && fi.docValuesType != DocValuesType.NONE) {
                throw IllegalArgumentException(
                    "field \"$field\" was not indexed with SortedSetDocValues",
                )
            }
            val sdv = ctx.reader.sortedSetDocValues(field)
            if (fi?.docValuesType == DocValuesType.SORTED_SET || sdv != null) {
                sawSortedSetField = true
            }
            if (sdv != null) {
                while (sdv.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                    for (v in sdv.stringValues()) {
                        distinct.add(v)
                    }
                }
            }
        }
        if (!sawSortedSetField) {
            throw IllegalArgumentException(
                "field \"$field\" was not indexed with SortedSetDocValues",
            )
        }
        terms = distinct.sortedWith(::compareUtf8Bytes)

        var ord = 0
        while (ord < terms.size) {
            val components = FacetsConfig.stringToPath(terms[ord])
            val dim = components[0]
            ord = if (config.isHierarchical(dim)) {
                createOneHierarchicalFacetDimState(ord) + 1
            } else {
                createOneFlatFacetDimState(ord) + 1
            }
        }
    }

    private fun createOneHierarchicalFacetDimState(dimStartOrd: Int): Int {
        val hasChildren = ArrayList<Boolean>()
        val siblings = ArrayList<Int>()
        val siblingStack = ArrayDeque<OrdAndComponent>()

        var dimEndOrd = dimStartOrd
        var nextComponents = FacetsConfig.stringToPath(terms[dimEndOrd])
        val dim = nextComponents[0]

        while (true) {
            val components = nextComponents
            val relOrd = dimEndOrd - dimStartOrd

            while (siblingStack.isNotEmpty() && siblingStack.last().component.size >= components.size) {
                val possibleSibling = siblingStack.removeLast()
                if (possibleSibling.component.size == components.size) {
                    siblings[possibleSibling.ord] = relOrd
                }
            }

            if (dimEndOrd + 1 == terms.size) {
                siblings.add(INVALID_ORDINAL)
                hasChildren.add(false)
                break
            }

            nextComponents = FacetsConfig.stringToPath(terms[dimEndOrd + 1])
            if (nextComponents[0] != components[0]) {
                siblings.add(INVALID_ORDINAL)
                hasChildren.add(false)
                break
            }

            if (components.size < nextComponents.size) {
                hasChildren.add(true)
                siblingStack.addLast(OrdAndComponent(relOrd, components))
                siblings.add(INVALID_ORDINAL)
            } else if (components.size == nextComponents.size) {
                siblings.add(relOrd + 1)
                hasChildren.add(false)
            } else {
                siblings.add(INVALID_ORDINAL)
                hasChildren.add(false)
            }

            dimEndOrd++
        }

        prefixToDimTree[dim] = DimTree(dimStartOrd, siblings, hasChildren)
        return dimEndOrd
    }

    private fun createOneFlatFacetDimState(dimStartOrd: Int): Int {
        var dimEndOrd = dimStartOrd
        var nextComponents = FacetsConfig.stringToPath(terms[dimEndOrd])
        if (nextComponents.size > 2) {
            throw IllegalArgumentException(
                "dimension not configured to handle hierarchical field; got: $nextComponents ${terms[dimEndOrd]}",
            )
        }
        val dim = nextComponents[0]

        while (true) {
            val components = nextComponents
            if (dimEndOrd + 1 == terms.size) break

            nextComponents = FacetsConfig.stringToPath(terms[dimEndOrd + 1])
            if (nextComponents[0] != components[0]) break

            if (nextComponents.size != 2) {
                throw IllegalArgumentException(
                    "dimension not configured to handle hierarchical field; got: $nextComponents ${terms[dimEndOrd + 1]}",
                )
            }

            dimEndOrd++
        }

        prefixToOrdRange[dim] = OrdRange(dimStartOrd, dimEndOrd)
        return dimEndOrd
    }

    override fun getField(): String = field

    override fun getReader(): IndexReader = reader

    override fun getSize(): Int = terms.size

    override fun getFacetsConfig(): FacetsConfig = config

    override fun getDims(): Iterable<String> = prefixToDimTree.keys + prefixToOrdRange.keys

    override fun getPrefixToOrdRange(): Map<String, OrdRange> = prefixToOrdRange

    override fun getOrdRange(dim: String): OrdRange? {
        if (config.isHierarchical(dim)) {
            throw UnsupportedOperationException("This operation is only supported for flat dimensions")
        }
        return prefixToOrdRange[dim]
    }

    override fun getDimTree(dim: String): DimTree? {
        if (!config.isHierarchical(dim)) {
            throw UnsupportedOperationException("This operation is only supported for hierarchical facets")
        }
        return prefixToDimTree[dim]
    }

    override fun lookupOrd(ord: Int): String = terms[ord]

    override fun getDocValues(): SortedSetDocValues? {
        val leaves = reader.leaves()
        val leafDvs = leaves.map { it.reader.sortedSetDocValues(field) }
        if (leafDvs.all { it == null }) return null
        return object : SortedSetDocValues() {
            private var currentGlobalDoc: Int = -1
            private var currentValues: List<String> = emptyList()

            override fun docID(): Int = currentGlobalDoc

            override fun nextDoc(): Int {
                val next = currentGlobalDoc + 1
                val maxGlobal = leaves.sumOf { it.reader.maxDoc }
                var candidate = next
                while (candidate < maxGlobal) {
                    if (advanceExact(candidate)) return candidate
                    candidate++
                }
                currentGlobalDoc = DocIdSetIterator.NO_MORE_DOCS
                currentValues = emptyList()
                return DocIdSetIterator.NO_MORE_DOCS
            }

            override fun advance(target: Int): Int {
                val maxGlobal = leaves.sumOf { it.reader.maxDoc }
                var candidate = maxOf(target, currentGlobalDoc + 1)
                while (candidate < maxGlobal) {
                    if (advanceExact(candidate)) return candidate
                    candidate++
                }
                currentGlobalDoc = DocIdSetIterator.NO_MORE_DOCS
                currentValues = emptyList()
                return DocIdSetIterator.NO_MORE_DOCS
            }

            override fun advanceExact(target: Int): Boolean {
                for (i in leaves.indices) {
                    val ctx = leaves[i]
                    val local = target - ctx.docBase
                    if (local in 0 until ctx.reader.maxDoc) {
                        val sdv = leafDvs[i] ?: return false
                        return if (sdv.advanceExact(local)) {
                            currentGlobalDoc = target
                            currentValues = sdv.stringValues()
                            true
                        } else {
                            false
                        }
                    }
                }
                return false
            }

            override fun cost(): Long = leaves.sumOf { it.reader.maxDoc.toLong() }

            override fun stringValues(): List<String> = currentValues

            // Global ordinals are positions in this state's sorted dictionary of every segment's values.
            private val termIndex: Map<String, Long> by lazy { terms.withIndex().associate { (i, t) -> t to i.toLong() } }
            private var nextIndex = 0
            private var ordsDoc = -1

            override fun docValueCount(): Int = currentValues.size

            override fun nextOrd(): Long {
                if (ordsDoc != currentGlobalDoc) {
                    ordsDoc = currentGlobalDoc
                    nextIndex = 0
                }
                return termIndex.getValue(currentValues[nextIndex++])
            }

            override fun lookupOrd(ord: Long): ByteArray = terms[ord.toInt()].encodeToByteArray()

            override fun getValueCount(): Long = terms.size.toLong()
        }
    }

    private companion object {
        fun compareUtf8Bytes(a: String, b: String): Int {
            val ab = a.encodeToByteArray()
            val bb = b.encodeToByteArray()
            val minLen = minOf(ab.size, bb.size)
            for (i in 0 until minLen) {
                val ai = ab[i].toInt() and 0xFF
                val bi = bb[i].toInt() and 0xFF
                if (ai != bi) return ai - bi
            }
            return ab.size.compareTo(bb.size)
        }
    }
}

private class SortedSetFacetAccumulator(
    private val config: FacetsConfig,
) {
    private val indexedPaths = HashSet<List<String>>()
    private val indexedDims = HashSet<String>()
    private val pathCounts = HashMap<List<String>, Int>()
    private val childrenByParent = HashMap<List<String>, MutableMap<String, Int>>()
    private var hasAnyCounts: Boolean = false

    fun collectLeaf(
        ctx: LeafReaderContext,
        field: String,
        wantedGlobalDocs: Set<Int>?,
    ) {
        val reader = ctx.reader
        val live = reader.liveDocs
        val sdv = reader.sortedSetDocValues(field)
        if (sdv != null) {
            while (true) {
                val localDoc = sdv.nextDoc()
                if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                val values = sdv.stringValues()
                for (v in values) recordIndexed(v)
                if (live != null && !live.get(localDoc)) continue
                if (wantedGlobalDocs != null && (ctx.docBase + localDoc) !in wantedGlobalDocs) continue
                for (v in values) tally(v)
            }
        } else {
            val sorted = reader.sortedDocValues(field) ?: return
            while (true) {
                val localDoc = sorted.nextDoc()
                if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                val v = sorted.stringValue()
                recordIndexed(v)
                if (live != null && !live.get(localDoc)) continue
                if (wantedGlobalDocs != null && (ctx.docBase + localDoc) !in wantedGlobalDocs) continue
                tally(v)
            }
        }
    }

    fun mergeFrom(other: SortedSetFacetAccumulator) {
        indexedPaths.addAll(other.indexedPaths)
        indexedDims.addAll(other.indexedDims)
        if (other.hasAnyCounts) hasAnyCounts = true
        for ((path, count) in other.pathCounts) {
            pathCounts[path] = (pathCounts[path] ?: 0) + count
        }
        for ((parent, otherChildren) in other.childrenByParent) {
            val dest = childrenByParent.getOrPut(parent) { HashMap() }
            for ((child, count) in otherChildren) {
                dest[child] = (dest[child] ?: 0) + count
            }
        }
    }

    private fun recordIndexed(raw: String) {
        val parts = FacetsConfig.stringToPath(raw)
        if (parts.isEmpty()) return
        indexedPaths.add(parts)
        indexedDims.add(parts[0])
    }

    private fun tally(raw: String) {
        val parts = FacetsConfig.stringToPath(raw)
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

    private fun computePathCount(dim: String, parent: List<String>, childSum: Int): Int = when {
        config.isHierarchical(dim) -> pathCounts[parent] ?: 0
        config.isMultiValued(dim) -> if (listOf(dim) in indexedPaths) pathCounts[listOf(dim)] ?: 0 else -1
        else -> childSum
    }

    fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult? {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        if (!hasAnyCounts) return null
        if (!config.isHierarchical(dim) && path.isNotEmpty()) {
            throw IllegalArgumentException("Field is not configured as hierarchical, path should be 0 length")
        }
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

    fun allChildren(dim: String, vararg path: String): FacetResult? {
        if (!config.isHierarchical(dim) && path.isNotEmpty()) {
            throw IllegalArgumentException("Field is not configured as hierarchical, path should be 0 length")
        }
        val parent = buildList(1 + path.size) {
            add(dim)
            addAll(path)
        }
        val indexed = if (config.isHierarchical(dim)) parent in indexedPaths else dim in indexedDims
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

    fun specificValue(dim: String, vararg path: String): Int {
        if (!config.isHierarchical(dim) && path.size != 1) {
            throw IllegalArgumentException("$dim is not configured as hierarchical, path must be length=1")
        }
        val fullPath = buildList(1 + path.size) {
            add(dim)
            addAll(path)
        }
        if (fullPath !in indexedPaths) return -1
        return if (!hasAnyCounts) 0 else (pathCounts[fullPath] ?: 0)
    }

    fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        if (!hasAnyCounts) return emptyList()
        return indexedDims
            .mapNotNull { topChildren(topN, it) }
            .sortedWith(compareByDescending<FacetResult> { it.value }.thenBy { it.dim })
    }

    companion object {
        fun collectHitDocIds(hits: FacetsCollector): Set<Int> {
            val ids = HashSet<Int>(hits.totalHits)
            for (md in hits.getMatchingDocs()) {
                val base = md.context.docBase
                for (d in md.docs) {
                    ids.add(base + d)
                }
            }
            return ids
        }

        private fun compareEncodedComponent(a: String, b: String): Int {
            val ab = FacetsConfig.pathToString(listOf(a)).encodeToByteArray()
            val bb = FacetsConfig.pathToString(listOf(b)).encodeToByteArray()
            val minLen = minOf(ab.size, bb.size)
            for (i in 0 until minLen) {
                val ai = ab[i].toInt() and 0xFF
                val bi = bb[i].toInt() and 0xFF
                if (ai != bi) return ai - bi
            }
            return ab.size.compareTo(bb.size)
        }
    }
}

/**
 * Counts facets from sorted-set (or single-valued sorted) doc values through [IndexReader],
 * implementing [Facets] for use with [DrillSideways], [SortedSetDocValuesReaderState], and
 * standalone facet queries.
 */
public class SortedSetDocValuesFacets(
    reader: IndexReader,
    matchingDocs: Collection<Int>? = null,
    private val config: FacetsConfig = FacetsConfig(),
    private val field: String = FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
) : Facets {
    /** Counts sorted-set facets from [state] over optional [hits], matching `SortedSetDocValuesFacetCounts`. */
    public constructor(
        state: SortedSetDocValuesReaderState,
        hits: FacetsCollector? = null,
    ) : this(
        reader = state.getReader(),
        matchingDocs = hits?.let { SortedSetFacetAccumulator.collectHitDocIds(it) },
        config = state.getFacetsConfig(),
        field = state.getField(),
    )

    /** Counts sorted-set facets from [reader] over [hits]. */
    public constructor(
        reader: IndexReader,
        hits: FacetsCollector,
        config: FacetsConfig = FacetsConfig(),
        field: String = FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
    ) : this(
        reader = reader,
        matchingDocs = SortedSetFacetAccumulator.collectHitDocIds(hits),
        config = config,
        field = field,
    )

    private val counts = SortedSetFacetAccumulator(config)

    init {
        val wanted = matchingDocs?.toHashSet()
        for (ctx in reader.leaves()) {
            counts.collectLeaf(ctx, field, wanted)
        }
    }

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult? =
        counts.topChildren(topN, dim, *path)

    override fun allChildren(dim: String, vararg path: String): FacetResult? =
        counts.allChildren(dim, *path)

    override fun specificValue(dim: String, vararg path: String): Int =
        counts.specificValue(dim, *path)

    override fun allDims(topN: Int): List<FacetResult> = counts.allDims(topN)
}

/** Lucene-named alias for [SortedSetDocValuesFacets]. */
public typealias SortedSetDocValuesFacetCounts = SortedSetDocValuesFacets

/**
 * Aggregates sorted-set doc-values facet counts per segment via pluggable [dispatch] work items
 * before merging them into unified facet results, matching Apache Lucene's
 * `org.apache.lucene.facet.sortedset.ConcurrentSortedSetDocValuesFacetCounts`.
 *
 * Each per-segment task operates on an isolated segment accumulator and reads only immutable
 * segment structures, so callers on JVM/Native platforms may execute tasks concurrently on a
 * thread pool while JS/WASM callers run them sequentially by default (`dispatch = null`).
 */
public class ConcurrentSortedSetDocValuesFacetCounts(
    /** Pre-computed sorted-set reader state providing the reader, facet field, and config. */
    state: SortedSetDocValuesReaderState,
    /** Optional hit collector restricting counts to matched documents (`null` counts all docs). */
    hits: FacetsCollector? = null,
    /**
     * Optional work dispatcher invoked with one independent per-segment task per leaf; defaults to
     * running every task sequentially in the current context.
     */
    dispatch: ((List<() -> Unit>) -> Unit)? = null,
) : Facets {
    private val counts: SortedSetFacetAccumulator

    init {
        val config = state.getFacetsConfig()
        val field = state.getField()
        val wanted = hits?.let { SortedSetFacetAccumulator.collectHitDocIds(it) }
        val leaves = state.getReader().leaves()
        val perLeaf = List(leaves.size) { SortedSetFacetAccumulator(config) }
        val tasks = leaves.mapIndexed { idx, ctx ->
            val acc = perLeaf[idx]
            val task: () -> Unit = { acc.collectLeaf(ctx, field, wanted) }
            task
        }
        if (dispatch != null) {
            dispatch(tasks)
        } else {
            tasks.forEach { it() }
        }
        val merged = SortedSetFacetAccumulator(config)
        for (acc in perLeaf) {
            merged.mergeFrom(acc)
        }
        counts = merged
    }

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult? =
        counts.topChildren(topN, dim, *path)

    override fun allChildren(dim: String, vararg path: String): FacetResult? =
        counts.allChildren(dim, *path)

    override fun specificValue(dim: String, vararg path: String): Int =
        counts.specificValue(dim, *path)

    override fun allDims(topN: Int): List<FacetResult> = counts.allDims(topN)
}

/**
 * Combines an optional [baseQuery] with zero or more facet dimension constraints, matching Apache
 * Lucene's `DrillDownQuery`.
 *
 * Multiple calls to [add] for the same dimension are combined with `OR` (`Occur.Should`), while
 * distinct dimensions are combined with `AND` (`Occur.Filter`) alongside [baseQuery] (`Occur.Must`).
 */
public class DrillDownQuery(
    public val config: FacetsConfig = FacetsConfig(),
    public val baseQuery: Query? = null,
) : Query {
    /** Scores as the boolean query this drill-down builds. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(toQuery(), scoreMode, boost)

    /** Rewrites this drill-down query to its underlying [MatchAllDocsQuery] or [BooleanQuery]. */
    override fun rewrite(searcher: IndexSearcher): Query = toQuery().rewrite(searcher)

    /** Visits the rewritten drill-down clauses with [visitor]. */
    override fun visit(visitor: QueryVisitor) {
        toQuery().visit(visitor)
    }


    private val drillDownDims: LinkedHashMap<String, Int> = LinkedHashMap()
    private val dimClauses: ArrayList<MutableList<BooleanClause>> = ArrayList()

    /** Adds a drill-down constraint matching indexed facet term `(dim, *path)`. */
    public fun add(dim: String, vararg path: String) {
        val indexedField = config.getIndexFieldName(dim)
        val encoded = FacetsConfig.pathToString(buildList(1 + path.size) {
            add(dim)
            addAll(path)
        })
        add(dim, TermQuery(indexedField, encoded))
    }

    /** Adds an arbitrary sub-query constraint under dimension [dim] (e.g. a range query). */
    public fun add(dim: String, subQuery: Query) {
        val idx = drillDownDims.getOrPut(dim) {
            dimClauses.add(ArrayList())
            dimClauses.size - 1
        }
        dimClauses[idx].add(BooleanClause(subQuery, Occur.Should))
    }

    /** Returns an ordered map of drilled-down dimension names to their clause indices. */
    public fun getDims(): Map<String, Int> = LinkedHashMap(drillDownDims)

    /** Returns the per-dimension `OR` query list in dimension insertion order. */
    public fun getDrillDownQueries(): List<Query> =
        dimClauses.map { BooleanQuery(it.toList()) }

    /** Rewrites this query into an equivalent [MatchAllDocsQuery] or [BooleanQuery]. */
    public fun toQuery(): Query {
        val queries = getDrillDownQueries()
        if (baseQuery == null && queries.isEmpty()) {
            return MatchAllDocsQuery
        }
        val clauses = ArrayList<BooleanClause>(queries.size + if (baseQuery != null) 1 else 0)
        if (baseQuery != null) {
            clauses.add(BooleanClause(baseQuery, Occur.Must))
        }
        for (q in queries) {
            clauses.add(BooleanClause(q, Occur.Filter))
        }
        return BooleanQuery(clauses)
    }

    /** Returns a deep copy of this [DrillDownQuery] whose dim clauses can be mutated independently. */
    public fun copy(): DrillDownQuery {
        val clone = DrillDownQuery(config, baseQuery)
        for ((dim, idx) in drillDownDims) {
            clone.drillDownDims[dim] = idx
            clone.dimClauses.add(ArrayList(dimClauses[idx]))
        }
        return clone
    }

    override fun equals(other: Any?): Boolean =
        other is DrillDownQuery && baseQuery == other.baseQuery && dimClauses == other.dimClauses

    override fun hashCode(): Int {
        var result = baseQuery?.hashCode() ?: 0
        result = 31 * result + dimClauses.hashCode()
        return result
    }

    override fun toString(): String = toQuery().toString()
}

/**
 * Result of a [DrillSideways.search] query carrying both matching [hits] and sideways-aware
 * [facets].
 */
public data class DrillSidewaysResult(
    public val facets: Facets,
    public val hits: TopDocs,
)

/**
 * Evaluates a [DrillDownQuery] while computing sideways facet counts for every drilled-down
 * dimension so sibling categories within a drilled dimension remain countable alongside normal
 * drill-down counts for remaining dimensions, matching Apache Lucene's `DrillSideways`.
 *
 * @property searcher [IndexSearcher] to execute main and per-dimension queries against.
 * @property config [FacetsConfig] used by the default [SortedSetDocValuesFacets] counter.
 * @property facetsFactory Constructs a [Facets] instance from a matching global document ID set.
 */
public open class DrillSideways(
    public val searcher: IndexSearcher,
    public val config: FacetsConfig = FacetsConfig(),
    private val facetsFactory: (Set<Int>) -> Facets = { docs ->
        SortedSetDocValuesFacets(searcher.reader, docs, config)
    },
) {
    /**
     * Executes [query] collecting up to [topN] hits (ordered by [sort]) along with drill-down
     * and per-dimension drill-sideways [Facets].
     */
    public fun search(
        query: DrillDownQuery,
        topN: Int,
        sort: Sort = Sort.RELEVANCE,
    ): DrillSidewaysResult {
        val hits =
            if (sort == Sort.RELEVANCE) {
                searcher.search(query, topN)
            } else {
                searcher.search(query, topN, sort)
            }

        val drillDownDocs = searcher.matchingScores(query).keys
        val drillDownFacets = facetsFactory(drillDownDocs)

        val dims = query.getDims()
        if (dims.isEmpty()) {
            return DrillSidewaysResult(facets = drillDownFacets, hits = hits)
        }

        val dimQueries = query.getDrillDownQueries()
        val sidewaysFacets = LinkedHashMap<String, Facets>(dims.size)
        val base = query.baseQuery ?: MatchAllDocsQuery

        for ((dim, omitIdx) in dims) {
            val sidewaysQuery = buildSidewaysQuery(base, dimQueries, omitIdx)
            val sidewaysDocs = searcher.matchingScores(sidewaysQuery).keys
            sidewaysFacets[dim] = facetsFactory(sidewaysDocs)
        }

        return DrillSidewaysResult(
            facets = MultiFacets(sidewaysFacets, drillDownFacets),
            hits = hits,
        )
    }

    /**
     * Executes [query] collecting drill-down hits with [drillDownCollectorManager] and each
     * drilled-down dimension's sideways hits with the corresponding entry in
     * [drillSidewaysCollectorManagers], matching Apache Lucene's
     * `DrillSideways.search(DrillDownQuery, CollectorManager, List)`.
     */
    public fun <C : Collector, T, K : Collector, R> search(
        query: DrillDownQuery,
        drillDownCollectorManager: CollectorManager<C, T>,
        drillSidewaysCollectorManagers: List<CollectorManager<K, R>>,
    ): CollectorResult<T, R> {
        val dims = query.getDims()
        require(drillSidewaysCollectorManagers.size == dims.size) {
            "Expected ${dims.size} drill-sideways collector managers, got ${drillSidewaysCollectorManagers.size}"
        }
        val drillDownResult = searcher.search(query, drillDownCollectorManager)
        if (dims.isEmpty()) {
            return CollectorResult(drillDownResult, emptyList())
        }
        val dimQueries = query.getDrillDownQueries()
        val base = query.baseQuery ?: MatchAllDocsQuery
        val sidewaysResults = ArrayList<R>(dims.size)
        for (omitIdx in dimQueries.indices) {
            val sidewaysQuery = buildSidewaysQuery(base, dimQueries, omitIdx)
            sidewaysResults.add(searcher.search(sidewaysQuery, drillSidewaysCollectorManagers[omitIdx]))
        }
        return CollectorResult(drillDownResult, sidewaysResults)
    }

    private fun buildSidewaysQuery(base: Query, dimQueries: List<Query>, omitIdx: Int): Query {
        val clauses = ArrayList<BooleanClause>(dimQueries.size)
        clauses.add(BooleanClause(base, Occur.Must))
        for (i in dimQueries.indices) {
            if (i != omitIdx) {
                clauses.add(BooleanClause(dimQueries[i], Occur.Filter))
            }
        }
        return BooleanQuery(clauses)
    }

    /**
     * Result of collector-based [DrillSideways.search], matching Apache Lucene's
     * `DrillSideways.Result`.
     */
    public data class CollectorResult<T, R>(
        /** Result produced by the drill-down [CollectorManager]. */
        public val drillDownResult: T,
        /** Per-dimension results produced by each drill-sideways [CollectorManager]. */
        public val drillSidewaysResults: List<R>,
    )

    /**
     * Result of collector-manager-based sideways search, matching Apache Lucene's
     * `DrillSideways.ConcurrentDrillSidewaysResult`.
     */
    public open class ConcurrentDrillSidewaysResult<R>(
        public val facets: Facets,
        public val hits: TopDocs,
        public val collectorResult: R,
        public val drillDownFacetsCollector: FacetsCollector? = null,
        public val drillSidewaysFacetsCollector: List<FacetsCollector> = emptyList(),
        public val drillSidewaysDims: List<String> = emptyList(),
    )
}

/**
 * Counts unique `Long` doc values directly from single-valued `NumericDocValues` or multi-valued
 * `SortedNumericDocValues` without range bucketing, matching Apache Lucene's `LongValueFacetCounts`.
 *
 * Counts small non-negative values (`0..1023`) in a dense array and other values in a hash map;
 * duplicate values within a single multi-valued document are counted once per document, matching
 * Lucene.
 *
 * @property field Doc-values field name whose 64-bit values are counted.
 */
public class LongValueFacetCounts(
    public val field: String,
    reader: IndexReader,
    matchingDocs: Collection<Int>? = null,
) : Facets {
    private val counts = IntArray(1024)
    private val hashCounts = HashMap<Long, Int>()
    private var totCount: Int = 0

    /** Convenience constructor executing [query] against [searcher] before counting. */
    public constructor(
        field: String,
        searcher: IndexSearcher,
        query: Query,
    ) : this(field, searcher.reader, searcher.matchingScores(query).keys)

    init {
        val wanted = matchingDocs?.toHashSet()
        for (ctx in reader.leaves()) {
            val live = ctx.reader.liveDocs
            val multi = ctx.reader.sortedNumericDocValues(field)
            if (multi != null) {
                while (true) {
                    val localDoc = multi.nextDoc()
                    if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                    if (live != null && !live.get(localDoc)) continue
                    if (wanted != null && (ctx.docBase + localDoc) !in wanted) continue
                    val vals = multi.longValues()
                    if (vals.isNotEmpty()) {
                        totCount++
                        var prev = 0L
                        for (i in vals.indices) {
                            val v = vals[i]
                            if (i == 0 || v != prev) {
                                increment(v)
                                prev = v
                            }
                        }
                    }
                }
            } else {
                val single = ctx.reader.numericDocValues(field) ?: continue
                while (true) {
                    val localDoc = single.nextDoc()
                    if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                    if (live != null && !live.get(localDoc)) continue
                    if (wanted != null && (ctx.docBase + localDoc) !in wanted) continue
                    totCount++
                    increment(single.longValue())
                }
            }
        }
    }

    private fun increment(value: Long) {
        if (value in 0L until counts.size.toLong()) {
            counts[value.toInt()]++
        } else {
            hashCounts[value] = (hashCounts[value] ?: 0) + 1
        }
    }

    private fun collectNonZeroEntries(): List<Pair<Long, Int>> {
        val entries = ArrayList<Pair<Long, Int>>()
        for (i in counts.indices) {
            val c = counts[i]
            if (c != 0) entries.add(i.toLong() to c)
        }
        for ((v, c) in hashCounts) {
            if (c != 0) entries.add(v to c)
        }
        return entries
    }

    private fun validateDimAndPath(dim: String, path: Array<out String>) {
        require(dim == field) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.isEmpty()) { "path.length should be 0 (got: ${path.size})" }
    }

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        validateDimAndPath(dim, path)
        val nonZero = collectNonZeroEntries()
        if (nonZero.isEmpty()) {
            return FacetResult(dim = field, value = totCount, childCount = 0, labelValues = emptyList())
        }
        nonZero.let { list ->
            val sorted = list.sortedWith(compareByDescending<Pair<Long, Int>> { it.second }.thenBy { it.first })
            return FacetResult(
                dim = field,
                value = totCount,
                childCount = sorted.size,
                labelValues = sorted.take(topN).map { LabelAndValue(it.first.toString(), it.second) },
            )
        }
    }

    /**
     * Returns all counted values sorted in ascending numerical order, matching Apache Lucene's
     * `getAllChildrenSortByValue()`.
     */
    public fun allChildrenSortByValue(): FacetResult {
        val nonZero = collectNonZeroEntries().sortedBy { it.first }
        return FacetResult(
            dim = field,
            value = totCount,
            childCount = nonZero.size,
            labelValues = nonZero.map { LabelAndValue(it.first.toString(), it.second) },
        )
    }

    override fun allChildren(dim: String, vararg path: String): FacetResult {
        validateDimAndPath(dim, path)
        return allChildrenSortByValue()
    }

    override fun specificValue(dim: String, vararg path: String): Int {
        throw UnsupportedOperationException("specificValue is not supported by LongValueFacetCounts")
    }

    override fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        return listOf(topChildren(topN, field))
    }
}

/**
 * Precomputed doc-values reader state for a sorted/sorted-set string [field] over [reader],
 * reusable across multiple [StringValueFacetCounts] queries, matching Apache Lucene's
 * `StringDocValuesReaderState`.
 */
public class StringDocValuesReaderState(
    public val reader: IndexReader,
    public val field: String,
) {
    internal val knownTerms: Set<String>
    internal val valuesByDoc: Map<Int, List<String>>

    /** Total number of distinct string values present across [reader] for [field]. */
    public val valueCount: Int get() = knownTerms.size

    init {
        val terms = HashSet<String>()
        val byDoc = HashMap<Int, List<String>>()
        for (ctx in reader.leaves()) {
            val live = ctx.reader.liveDocs
            val multi = ctx.reader.sortedSetDocValues(field)
            if (multi != null) {
                while (true) {
                    val localDoc = multi.nextDoc()
                    if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                    val values = multi.stringValues()
                    for (v in values) terms.add(v)
                    if (live != null && !live.get(localDoc)) continue
                    if (values.isNotEmpty()) {
                        byDoc[ctx.docBase + localDoc] = values.distinct()
                    }
                }
            } else {
                val single = ctx.reader.sortedDocValues(field) ?: continue
                while (true) {
                    val localDoc = single.nextDoc()
                    if (localDoc == DocIdSetIterator.NO_MORE_DOCS) break
                    val v = single.stringValue()
                    terms.add(v)
                    if (live != null && !live.get(localDoc)) continue
                    byDoc[ctx.docBase + localDoc] = listOf(v)
                }
            }
        }
        knownTerms = terms
        valuesByDoc = byDoc
    }

    override fun toString(): String = "StringDocValuesReaderState(field=$field reader=$reader)"
}

/**
 * Counts unique string doc values directly from a `SortedDocValues` or `SortedSetDocValues` field
 * without `FacetsConfig` encoding, treating [field] itself as the single facet dimension, matching
 * Apache Lucene's `StringValueFacetCounts`.
 *
 * Ties in [topChildren] and order in [allChildren] follow unsigned UTF-8 byte order (`BytesRef`
 * order), and [specificValue] returns `-1` for terms absent from the reader or `0` for known terms
 * with no matching hits.
 *
 * @property field Doc-values field name whose string values are counted.
 */
public class StringValueFacetCounts private constructor(
    public val field: String,
    matchingDocs: Collection<Int>?,
    state: StringDocValuesReaderState,
) : Facets {
    private val counts = HashMap<String, Int>()
    private val knownTerms: Set<String> = state.knownTerms
    private var totalDocCount: Int = 0

    /** Counts string doc values for [field] over [reader] (optionally restricted to [matchingDocs]). */
    public constructor(
        field: String,
        reader: IndexReader,
        matchingDocs: Collection<Int>? = null,
    ) : this(field, matchingDocs, StringDocValuesReaderState(reader, field))

    /** Convenience constructor executing [query] against [searcher] before counting. */
    public constructor(
        field: String,
        searcher: IndexSearcher,
        query: Query,
    ) : this(field, searcher.reader, searcher.matchingScores(query).keys)

    /** Counts string doc values using a prebuilt [state] (optionally restricted to [matchingDocs]). */
    public constructor(
        state: StringDocValuesReaderState,
        matchingDocs: Collection<Int>? = null,
    ) : this(state.field, matchingDocs, state)

    /** Convenience constructor counting over [query] results using a prebuilt [state]. */
    public constructor(
        state: StringDocValuesReaderState,
        searcher: IndexSearcher,
        query: Query,
    ) : this(state, searcher.matchingScores(query).keys)

    init {
        val wanted = matchingDocs?.toHashSet()
        for ((globalDoc, values) in state.valuesByDoc) {
            if (wanted != null && globalDoc !in wanted) continue
            totalDocCount++
            for (v in values) {
                counts[v] = (counts[v] ?: 0) + 1
            }
        }
    }

    private fun validateDimAndPath(dim: String, path: Array<out String>) {
        require(dim == field) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.isEmpty()) { "path.length should be 0 (got: ${path.size})" }
    }

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        validateDimAndPath(dim, path)
        if (counts.isEmpty()) {
            return FacetResult(dim = field, value = totalDocCount, childCount = 0, labelValues = emptyList())
        }
        val sorted = counts.entries.sortedWith(
            compareByDescending<Map.Entry<String, Int>> { it.value }
                .thenComparator { a, b -> compareUtf8Unsigned(a.key, b.key) },
        )
        return FacetResult(
            dim = field,
            value = totalDocCount,
            childCount = sorted.size,
            labelValues = sorted.take(topN).map { LabelAndValue(it.key, it.value) },
        )
    }

    override fun allChildren(dim: String, vararg path: String): FacetResult {
        validateDimAndPath(dim, path)
        if (counts.isEmpty()) {
            return FacetResult(dim = field, value = totalDocCount, childCount = 0, labelValues = emptyList())
        }
        val sorted = counts.entries
            .sortedWith { a, b -> compareUtf8Unsigned(a.key, b.key) }
            .map { LabelAndValue(it.key, it.value) }
        return FacetResult(
            dim = field,
            value = totalDocCount,
            childCount = sorted.size,
            labelValues = sorted,
        )
    }

    override fun specificValue(dim: String, vararg path: String): Int {
        require(dim == field) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.size == 1) { "path must be length=1 (got: ${path.size})" }
        val term = path[0]
        if (term !in knownTerms) return -1
        return counts[term] ?: 0
    }

    override fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        return listOf(topChildren(topN, field))
    }

    private companion object {
        fun compareUtf8Unsigned(a: String, b: String): Int {
            val ab = a.encodeToByteArray()
            val bb = b.encodeToByteArray()
            val minLen = minOf(ab.size, bb.size)
            for (i in 0 until minLen) {
                val ai = ab[i].toInt() and 0xFF
                val bi = bb[i].toInt() and 0xFF
                if (ai != bi) return ai - bi
            }
            return ab.size.compareTo(bb.size)
        }
    }
}

/**
 * Creates a term [Query] matching indexed facet path ([dimension], [path]) using [config], matching
 * Apache Lucene's `FacetQuery` (factory returning [TermQuery] directly rather than a subclass).
 */
public fun FacetQuery(config: FacetsConfig, dimension: String, vararg path: String): TermQuery {
    val indexedField = config.getIndexFieldName(dimension)
    val encoded = FacetsConfig.pathToString(buildList(1 + path.size) {
        add(dimension)
        addAll(path)
    })
    return TermQuery(indexedField, encoded)
}

/**
 * Creates a term [Query] matching indexed facet path ([dimension], [path]) using the default
 * [FacetsConfig], matching Apache Lucene's `FacetQuery` (factory returning [TermQuery] directly).
 */
public fun FacetQuery(dimension: String, vararg path: String): TermQuery =
    FacetQuery(FacetsConfig(), dimension, *path)

/**
 * Creates a [TermInSetQuery] matching any facet [paths] under [dimension] using [config], matching
 * Apache Lucene's `MultiFacetQuery` (factory returning [TermInSetQuery] directly rather than a subclass).
 */
public fun MultiFacetQuery(
    config: FacetsConfig,
    dimension: String,
    vararg paths: List<String>,
): TermInSetQuery {
    val indexedField = config.getIndexFieldName(dimension)
    val terms = paths.mapTo(LinkedHashSet()) { p ->
        FacetsConfig.pathToString(buildList(1 + p.size) {
            add(dimension)
            addAll(p)
        })
    }
    return TermInSetQuery(indexedField, terms)
}

/** Creates a [TermInSetQuery] matching any array [paths] under [dimension] using [config]. */
public fun MultiFacetQuery(
    config: FacetsConfig,
    dimension: String,
    vararg paths: Array<out String>,
): TermInSetQuery = MultiFacetQuery(config, dimension, *Array(paths.size) { i -> paths[i].toList() })

/**
 * Creates a [TermInSetQuery] matching any facet [paths] under [dimension] using the default
 * [FacetsConfig], matching Apache Lucene's `MultiFacetQuery`.
 */
public fun MultiFacetQuery(dimension: String, vararg paths: List<String>): TermInSetQuery =
    MultiFacetQuery(FacetsConfig(), dimension, *paths)

/** Creates a [TermInSetQuery] matching any array [paths] under [dimension] using default config. */
public fun MultiFacetQuery(dimension: String, vararg paths: Array<out String>): TermInSetQuery =
    MultiFacetQuery(FacetsConfig(), dimension, *paths)

private inline fun rangeValueQuery(
    range: FacetRange,
    fastMatchQuery: Query?,
    crossinline matchLeaf: (LeafReaderContext) -> (Int) -> Boolean,
    tag: String,
): Query = object : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val candidates = if (fastMatchQuery != null) searcher.scoreQuery(fastMatchQuery).keys else null
        val matched = LinkedHashMap<Int, Double>()
        for (ctx in searcher.leaves) {
            val predicate = matchLeaf(ctx)
            val live = ctx.reader.liveDocs
            for (local in 0 until ctx.reader.maxDoc) {
                if (live != null && !live.get(local)) continue
                val globalDoc = ctx.docBase + local
                if (candidates != null && globalDoc !in candidates) continue
                if (predicate(local)) matched[globalDoc] = boost.toDouble()
            }
        }
        return precomputedWeight(searcher, this, 1f, matched)
    }

    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }

    override fun toString(): String = tag
}

private inline fun rangeValueQuery(
    range: FacetRange,
    fastMatchQuery: Query?,
    crossinline matchDoc: (LeafReaderContext, Map<Int, Double>, Int) -> Boolean,
    tag: String,
): Query = object : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val baseScores = if (fastMatchQuery != null) searcher.scoreQuery(fastMatchQuery) else null
        val matched = LinkedHashMap<Int, Double>()
        for (ctx in searcher.leaves) {
            val live = ctx.reader.liveDocs
            val leafScoreMap = baseScores ?: emptyMap()
            for (local in 0 until ctx.reader.maxDoc) {
                if (live != null && !live.get(local)) continue
                val globalDoc = ctx.docBase + local
                if (baseScores != null && globalDoc !in baseScores) continue
                if (matchDoc(ctx, leafScoreMap, local)) matched[globalDoc] = boost.toDouble()
            }
        }
        return precomputedWeight(searcher, this, 1f, matched)
    }

    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }

    override fun toString(): String = tag
}

/**
 * Parameters of a single equi-weight dynamic numeric range, matching Lucene's `DynamicRangeInfo`.
 *
 * @property count Number of items in the range.
 * @property weight Summed weight of the items in the range.
 * @property min Inclusive lower bound of the range.
 * @property max Inclusive upper bound of the range.
 * @property centroid Mean field value in the range.
 */
public data class DynamicRangeInfo(
    public val count: Int,
    public val weight: Long,
    public val min: Long,
    public val max: Long,
    public val centroid: Double,
)

/**
 * Computes equi-weight dynamic numeric ranges over weighted values, matching Apache Lucene's
 * `DynamicRangeUtil`.
 */
public object DynamicRangeUtil {
    private fun addExact(a: Long, b: Long, weightFieldName: String): Long {
        val r = a + b
        if (((a xor r) and (b xor r)) < 0L) {
            throw IllegalArgumentException("weight field \"$weightFieldName\": long totalWeight value out of bounds")
        }
        return r
    }

    /**
     * Groups the first [len] entries of [values] and [weights] (with pre-summed [totalWeight]) into
     * up to [topN] equi-weight [DynamicRangeInfo] buckets after sorting in-place by `(value, weight)`
     * ascending.
     */
    public fun computeDynamicNumericRanges(
        values: LongArray,
        weights: LongArray,
        len: Int = values.size,
        totalWeight: Long = run {
            var sum = 0L
            for (i in 0 until len) sum = addExact(sum, weights[i], "weight")
            sum
        },
        topN: Int,
    ): List<DynamicRangeInfo> {
        require(values.size == weights.size) { "values and weights must have the same length" }
        require(len in 0..values.size) { "len out of bounds: $len (size=${values.size})" }
        require(topN >= 0) { "topN must be non-negative: $topN" }
        val result = ArrayList<DynamicRangeInfo>()
        if (len == 0 || topN == 0) return result

        mergeSortPairs(values, weights, 0, len, LongArray(len), LongArray(len))

        var accuWeight = 0L
        var valueSum = 0L
        var count = 0
        var minIdx = 0
        val rangeWeightTarget = totalWeight.toDouble() / minOf(topN, len)

        for (i in 0 until len) {
            accuWeight += weights[i]
            valueSum += values[i]
            count++
            if (accuWeight >= rangeWeightTarget) {
                result += DynamicRangeInfo(
                    count = count,
                    weight = accuWeight,
                    min = values[minIdx],
                    max = values[i],
                    centroid = valueSum.toDouble() / count,
                )
                count = 0
                accuWeight = 0L
                valueSum = 0L
                minIdx = i + 1
            }
        }
        if (minIdx < len) {
            result += DynamicRangeInfo(
                count = count,
                weight = accuWeight,
                min = values[minIdx],
                max = values[len - 1],
                centroid = valueSum.toDouble() / count,
            )
        }
        return result
    }

    /**
     * Collects [fieldValueSource] and [weightValueSource] across live hits matching [query] in
     * [searcher] (skipping docs missing either value or having zero weight) and computes up to [topN]
     * equi-weight dynamic ranges.
     */
    public fun computeDynamicRanges(
        searcher: IndexSearcher,
        query: Query = MatchAllDocsQuery,
        fieldValueSource: DoubleValuesSource,
        weightValueSource: DoubleValuesSource,
        topN: Int,
        weightFieldName: String = "weight",
    ): List<DynamicRangeInfo> {
        val docs = searcher.functionValues.matchingDocs(query).sorted()
        if (docs.isEmpty() || topN == 0) return emptyList()
        val fieldVals = searcher.functionValues.values(fieldValueSource, docs, null)
        val weightVals = searcher.functionValues.values(weightValueSource, docs, null)
        val values = LongArray(docs.size)
        val weights = LongArray(docs.size)
        var len = 0
        var totalWeight = 0L
        for (doc in docs) {
            val fv = fieldVals[doc] ?: continue
            val wv = weightVals[doc] ?: continue
            val curWeight = wv.toLong()
            if (curWeight == 0L) continue
            values[len] = fv.toLong()
            weights[len] = curWeight
            totalWeight = addExact(totalWeight, curWeight, weightFieldName)
            len++
        }
        return computeDynamicNumericRanges(values, weights, len, totalWeight, topN)
    }

    /** Convenience overload computing dynamic ranges directly from long doc-value field names [field] and [weightField]. */
    public fun computeDynamicRanges(
        searcher: IndexSearcher,
        query: Query = MatchAllDocsQuery,
        field: String,
        weightField: String,
        topN: Int,
    ): List<DynamicRangeInfo> = computeDynamicRanges(
        searcher = searcher,
        query = query,
        fieldValueSource = DoubleValuesSource.fromLongField(field),
        weightValueSource = DoubleValuesSource.fromLongField(weightField),
        topN = topN,
        weightFieldName = weightField,
    )

    private fun mergeSortPairs(
        values: LongArray,
        weights: LongArray,
        from: Int,
        to: Int,
        tmpValues: LongArray,
        tmpWeights: LongArray,
    ) {
        if (to - from <= 1) return
        val mid = (from + to) ushr 1
        mergeSortPairs(values, weights, from, mid, tmpValues, tmpWeights)
        mergeSortPairs(values, weights, mid, to, tmpValues, tmpWeights)
        var i = from
        var j = mid
        var k = from
        while (i < mid && j < to) {
            val takeLeft = values[i] < values[j] || (values[i] == values[j] && weights[i] <= weights[j])
            if (takeLeft) {
                tmpValues[k] = values[i]
                tmpWeights[k] = weights[i]
                i++
            } else {
                tmpValues[k] = values[j]
                tmpWeights[k] = weights[j]
                j++
            }
            k++
        }
        while (i < mid) {
            tmpValues[k] = values[i]
            tmpWeights[k] = weights[i]
            i++
            k++
        }
        while (j < to) {
            tmpValues[k] = values[j]
            tmpWeights[k] = weights[j]
            j++
            k++
        }
        for (p in from until to) {
            values[p] = tmpValues[p]
            weights[p] = tmpWeights[p]
        }
    }
}

/**
 * [Collector] counting documents falling into fixed-width `[k * bucketWidth, (k + 1) * bucketWidth)`
 * buckets for a numeric or sorted-numeric doc-values [field], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.plain.histograms.HistogramCollector`.
 *
 * Documents with multiple sorted-numeric values mapping to the same bucket are counted once per
 * bucket, matching Lucene's per-document deduplication.
 */
public class HistogramCollector internal constructor(
    private val field: String,
    private val bucketWidth: Long,
    private val maxBuckets: Int,
) : Collector {
    private val counts: LinkedHashMap<Long, Int> = LinkedHashMap()

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES

    override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
        val fi = context.reader.fieldInfos.fieldInfo(field) ?: throw CollectionTerminatedException()
        if (fi.docValuesType != DocValuesType.NUMERIC && fi.docValuesType != DocValuesType.SORTED_NUMERIC) {
            throw IllegalStateException(
                "Expected numeric field, but got doc-value type: ${fi.docValuesType}",
            )
        }
        val multi = context.reader.sortedNumericDocValues(field)
        val single = if (multi == null) context.reader.numericDocValues(field) else null
        return if (multi != null) {
            object : LeafCollector {
                override fun setScorer(scorer: Scorable) {}

                override fun collect(doc: Int) {
                    if (!multi.advanceExact(doc)) return
                    val vals = multi.longValues()
                    var hasPrev = false
                    var prevBucket = 0L
                    for (v in vals) {
                        val bucket = v.floorDiv(bucketWidth)
                        if (!hasPrev || bucket != prevBucket) {
                            counts[bucket] = (counts[bucket] ?: 0) + 1
                            checkMaxBuckets(counts.size, maxBuckets)
                            prevBucket = bucket
                            hasPrev = true
                        }
                    }
                }
            }
        } else {
            val dv = single ?: throw CollectionTerminatedException()
            object : LeafCollector {
                override fun setScorer(scorer: Scorable) {}

                override fun collect(doc: Int) {
                    if (!dv.advanceExact(doc)) return
                    val bucket = dv.longValue().floorDiv(bucketWidth)
                    counts[bucket] = (counts[bucket] ?: 0) + 1
                    checkMaxBuckets(counts.size, maxBuckets)
                }
            }
        }
    }

    /** Returns a copy of the collected bucket counts (`bucketKey -> docCount`). */
    public fun getCounts(): Map<Long, Int> = LinkedHashMap(counts)

    internal companion object {
        fun checkMaxBuckets(size: Int, maxBuckets: Int) {
            if (size > maxBuckets) {
                throw IllegalStateException(
                    "Collected $size buckets, which is more than the configured max number of buckets: $maxBuckets",
                )
            }
        }
    }
}

/**
 * [CollectorManager] computing numeric value histograms over [field] with interval size
 * [bucketWidth], matching Apache Lucene's
 * `org.apache.lucene.sandbox.facet.plain.histograms.HistogramCollectorManager`.
 */
public class HistogramCollectorManager(
    /** Numeric or sorted-numeric doc-values field name. */
    public val field: String,
    /** Width of each bucket interval (`>= 2`). */
    public val bucketWidth: Long,
    /** Maximum number of distinct buckets permitted before throwing [IllegalStateException]. */
    public val maxBuckets: Int = DEFAULT_MAX_BUCKETS,
) : CollectorManager<HistogramCollector, Map<Long, Int>> {
    init {
        require(bucketWidth >= 2L) { "bucketWidth must be at least 2, got: $bucketWidth" }
        require(maxBuckets >= 1) { "maxBuckets must be at least 1, got: $maxBuckets" }
    }

    override fun newCollector(): HistogramCollector =
        HistogramCollector(field, bucketWidth, maxBuckets)

    override fun reduce(collectors: Collection<HistogramCollector>): Map<Long, Int> {
        val reduced = LinkedHashMap<Long, Int>()
        for (collector in collectors) {
            for ((bucket, count) in collector.getCounts()) {
                reduced[bucket] = (reduced[bucket] ?: 0) + count
                HistogramCollector.checkMaxBuckets(reduced.size, maxBuckets)
            }
        }
        return reduced
    }

    public companion object {
        /** Default maximum bucket count (`1024`). */
        public const val DEFAULT_MAX_BUCKETS: Int = 1024
    }
}
