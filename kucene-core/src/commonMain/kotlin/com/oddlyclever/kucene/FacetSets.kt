package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.math.min
import kotlin.math.nextDown
import kotlin.math.nextUp

/**
 * Holds a multidimensional set of facet values encoded into a [BinaryDocValuesField] via
 * [FacetSetsField], matching Apache Lucene's `FacetSet`.
 *
 * @property dims Number of dimension values in this set.
 */
public abstract class FacetSet protected constructor(
    public val dims: Int,
) {
    init {
        require(dims > 0) { "dims must be positive: $dims" }
    }

    /** Returns the dimension values in this facet set as comparable signed 64-bit longs. */
    public abstract fun getComparableValues(): LongArray

    /**
     * Packs this set's dimension values into [buf] starting at [start] and returns the number of
     * bytes written. Defaults to big-endian sortable 64-bit integers matching Lucene's `LongPoint`.
     */
    public open fun packValues(buf: ByteArray, start: Int): Int {
        val comparableValues = getComparableValues()
        var offset = start
        for (value in comparableValues) {
            encodeSortableLong(value, buf, offset)
            offset += Long.SIZE_BYTES
        }
        return comparableValues.size * Long.SIZE_BYTES
    }

    /** Returns the encoded byte length written by [packValues] (`dims * 8` by default). */
    public open fun sizePackedBytes(): Int = dims * Long.SIZE_BYTES
}

/** A [FacetSet] encoding 32-bit integer dimension values, matching Lucene's `IntFacetSet`. */
public class IntFacetSet(public vararg val values: Int) : FacetSet(validateNonEmpty(values.size)) {
    override fun getComparableValues(): LongArray = LongArray(values.size) { values[it].toLong() }

    override fun packValues(buf: ByteArray, start: Int): Int {
        var offset = start
        for (value in values) {
            encodeSortableInt(value, buf, offset)
            offset += Int.SIZE_BYTES
        }
        return values.size * Int.SIZE_BYTES
    }

    override fun sizePackedBytes(): Int = dims * Int.SIZE_BYTES
}

/** A [FacetSet] encoding 64-bit integer dimension values, matching Lucene's `LongFacetSet`. */
public class LongFacetSet(public vararg val values: Long) : FacetSet(validateNonEmpty(values.size)) {
    override fun getComparableValues(): LongArray = values
}

/** A [FacetSet] encoding 32-bit IEEE-754 float dimension values, matching Lucene's `FloatFacetSet`. */
public class FloatFacetSet(public vararg val values: Float) : FacetSet(validateNonEmpty(values.size)) {
    override fun getComparableValues(): LongArray =
        LongArray(values.size) { floatToSortableInt(values[it]).toLong() }

    override fun packValues(buf: ByteArray, start: Int): Int {
        var offset = start
        for (value in values) {
            encodeSortableInt(floatToSortableInt(value), buf, offset)
            offset += Int.SIZE_BYTES
        }
        return values.size * Int.SIZE_BYTES
    }

    override fun sizePackedBytes(): Int = dims * Int.SIZE_BYTES
}

/** A [FacetSet] encoding 64-bit IEEE-754 double dimension values, matching Lucene's `DoubleFacetSet`. */
public class DoubleFacetSet(public vararg val values: Double) : FacetSet(validateNonEmpty(values.size)) {
    override fun getComparableValues(): LongArray =
        LongArray(values.size) { doubleToSortableLong(values[it]) }
}

private fun validateNonEmpty(size: Int): Int {
    require(size > 0) { "values cannot be empty" }
    return size
}

/**
 * Factory for indexing one or more same-type, equal-dimensionality [FacetSet]s in a single
 * [BinaryDocValuesField], byte-compatible with Apache Lucene's `FacetSetsField`.
 */
public object FacetSetsField {
    /** Creates a [BinaryDocValuesField] named [name] storing [facetSets]. */
    public fun create(name: String, vararg facetSets: FacetSet): BinaryDocValuesField =
        create(name, facetSets.toList())

    /** Creates a [BinaryDocValuesField] named [name] storing [facetSets]. */
    public fun create(name: String, facetSets: List<FacetSet>): BinaryDocValuesField {
        require(facetSets.isNotEmpty()) { "FacetSets cannot be empty!" }
        val numDims = facetSets[0].dims
        val expectedClass = facetSets[0]::class
        val buf = ByteArray(Int.SIZE_BYTES + facetSets.sumOf { it.sizePackedBytes() })
        encodeSortableInt(numDims, buf, 0)
        var offset = Int.SIZE_BYTES
        for (facetSet in facetSets) {
            require(facetSet.dims == numDims) {
                "All FacetSets must have the same number of dimensions. Expected $numDims found ${facetSet.dims}"
            }
            require(facetSet::class == expectedClass) {
                "All FacetSets must be the same type. Expected $expectedClass found ${facetSet::class}"
            }
            offset += facetSet.packValues(buf, offset)
        }
        val packed = if (offset == buf.size) buf else buf.copyOf(offset)
        return BinaryDocValuesField(name, packed)
    }
}

/**
 * Decodes packed facet-set dimension values into comparable `Long`s, matching Apache Lucene's
 * `FacetSetDecoder`.
 */
public fun interface FacetSetDecoder {
    /** Decodes one facet set from [bytes] at [start] into [dest] and returns the bytes consumed. */
    public fun decode(bytes: ByteArray, start: Int, dest: LongArray): Int

    public companion object {
        /** Decoder for [LongFacetSet] and [DoubleFacetSet] values (8 bytes per dimension). */
        public val decodeLongs: FacetSetDecoder = FacetSetDecoder { bytes, start, dest ->
            var offset = start
            for (i in dest.indices) {
                dest[i] = decodeSortableLong(bytes, offset)
                offset += Long.SIZE_BYTES
            }
            dest.size * Long.SIZE_BYTES
        }

        /** Decoder for [IntFacetSet] and [FloatFacetSet] values (4 bytes per dimension). */
        public val decodeInts: FacetSetDecoder = FacetSetDecoder { bytes, start, dest ->
            var offset = start
            for (i in dest.indices) {
                dest[i] = decodeSortableInt(bytes, offset).toLong()
                offset += Int.SIZE_BYTES
            }
            dest.size * Int.SIZE_BYTES
        }
    }
}

/**
 * Closed comparable range `[min, max]` for a single [FacetSet] dimension, matching Lucene's
 * `DimRange`.
 */
public data class DimRange(
    public val min: Long,
    public val max: Long,
) {
    public companion object {
        /** Creates a [DimRange] from signed `Long` or `Int` bounds. */
        public fun fromLongs(
            minIn: Long,
            minInclusive: Boolean,
            maxIn: Long,
            maxInclusive: Boolean,
        ): DimRange {
            var lo = minIn
            var hi = maxIn
            if (!minInclusive) {
                require(lo != Long.MAX_VALUE) { "Invalid min input: $minIn" }
                lo++
            }
            if (!maxInclusive) {
                require(hi != Long.MIN_VALUE) { "Invalid max input: $maxIn" }
                hi--
            }
            require(lo <= hi) { "Minimum cannot be greater than maximum, max=$hi, min=$lo" }
            return DimRange(lo, hi)
        }

        /** Creates a [DimRange] from `Double` bounds normalized via `nextUp`/`nextDown`. */
        public fun fromDoubles(
            minIn: Double,
            minInclusive: Boolean,
            maxIn: Double,
            maxInclusive: Boolean,
        ): DimRange {
            require(!minIn.isNaN()) { "min cannot be NaN" }
            require(!maxIn.isNaN()) { "max cannot be NaN" }
            val lo = if (!minInclusive) minIn.nextUp() else minIn
            val hi = if (!maxInclusive) maxIn.nextDown() else maxIn
            require(lo <= hi) { "Minimum cannot be greater than maximum" }
            return DimRange(doubleToSortableLong(lo), doubleToSortableLong(hi))
        }

        /** Creates a [DimRange] from `Float` bounds normalized via `nextUp`/`nextDown`. */
        public fun fromFloats(
            minIn: Float,
            minInclusive: Boolean,
            maxIn: Float,
            maxInclusive: Boolean,
        ): DimRange {
            require(!minIn.isNaN()) { "min cannot be NaN" }
            require(!maxIn.isNaN()) { "max cannot be NaN" }
            val lo = if (!minInclusive) floatNextUp(minIn) else minIn
            val hi = if (!maxInclusive) floatNextDown(maxIn) else maxIn
            require(lo <= hi) { "Minimum cannot be greater than maximum" }
            return DimRange(floatToSortableInt(lo).toLong(), floatToSortableInt(hi).toLong())
        }
    }
}

/**
 * Matches decoded comparable facet-set values, matching Apache Lucene's `FacetSetMatcher`.
 */
public abstract class FacetSetMatcher protected constructor(
    public val label: String,
    public val dims: Int,
) {
    init {
        require(dims > 0) { "dims must be greater than 0: $dims" }
    }

    /** Returns `true` if the decoded [dimValues] satisfy this matcher. */
    public abstract fun matches(dimValues: LongArray): Boolean
}

/** Matches a [FacetSet] whose comparable dimension values equal [facetSet] exactly. */
public class ExactFacetSetMatcher(
    label: String,
    facetSet: FacetSet,
) : FacetSetMatcher(label, facetSet.dims) {
    private val expected: LongArray = facetSet.getComparableValues().copyOf()

    override fun matches(dimValues: LongArray): Boolean {
        require(dimValues.size == dims) {
            "Encoded dimensions (dims=${dimValues.size}) is incompatible with FacetSet dimensions (dims=$dims)"
        }
        return dimValues.contentEquals(expected)
    }
}

/** Matches a [FacetSet] whose every dimension falls within the corresponding [DimRange]. */
public class RangeFacetSetMatcher(
    label: String,
    vararg dimRanges: DimRange,
) : FacetSetMatcher(label, validateRanges(dimRanges)) {
    private val lowerRanges: LongArray = LongArray(dimRanges.size) { dimRanges[it].min }
    private val upperRanges: LongArray = LongArray(dimRanges.size) { dimRanges[it].max }

    override fun matches(dimValues: LongArray): Boolean {
        require(dimValues.size == dims) {
            "Encoded dimensions (dims=${dimValues.size}) is incompatible with range dimensions (dims=$dims)"
        }
        for (i in dimValues.indices) {
            if (dimValues[i] < lowerRanges[i] || dimValues[i] > upperRanges[i]) {
                return false
            }
        }
        return true
    }

    private companion object {
        private fun validateRanges(dimRanges: Array<out DimRange>): Int {
            require(dimRanges.isNotEmpty()) { "dimRanges cannot be empty" }
            return dimRanges.size
        }
    }
}

/**
 * Counts matching facet sets indexed in [field] via [FacetSetsField], matching Apache Lucene's
 * `MatchingFacetSetsCounts`.
 */
public class MatchingFacetSetsCounts(
    public val field: String,
    reader: IndexReader,
    facetSetDecoder: FacetSetDecoder,
    matchingDocs: Collection<Int>? = null,
    fastMatchQuery: Query? = null,
    matchers: List<FacetSetMatcher>,
) : Facets {
    /** Convenience constructor counting all live documents or [matchingDocs]. */
    public constructor(
        field: String,
        reader: IndexReader,
        facetSetDecoder: FacetSetDecoder,
        vararg matchers: FacetSetMatcher,
    ) : this(field, reader, facetSetDecoder, null, null, matchers.toList())

    private val facetSetMatchers: List<FacetSetMatcher> = matchers.toList()
    private val counts: IntArray
    private val totCount: Int

    init {
        require(facetSetMatchers.isNotEmpty()) { "facetSetMatchers cannot be empty" }
        val expectedDims = facetSetMatchers[0].dims
        require(facetSetMatchers.all { it.dims == expectedDims }) {
            "All facet set matchers must be the same dimensionality"
        }
        counts = IntArray(facetSetMatchers.size)

        val fastMatchSet: Set<Int>? = fastMatchQuery?.let { IndexSearcher(reader).matchingScores(it).keys }
        var total = 0
        var checkedDims = -1
        var dimValues = LongArray(0)

        for (ctx in reader.leaves()) {
            val binaryDv = ctx.reader.binaryDocValues(field) ?: continue
            val candidateDocs = collectLeafCandidates(ctx, matchingDocs, fastMatchSet) ?: continue
            for (localDoc in candidateDocs) {
                if (!binaryDv.advanceExact(localDoc)) continue
                val bytes = binaryDv.binaryValue()
                val numDims = decodeSortableInt(bytes, 0)
                if (checkedDims == -1) {
                    checkedDims = numDims
                    dimValues = LongArray(numDims)
                } else {
                    require(numDims == checkedDims) {
                        "Expected ($checkedDims) dimensions, found ($numDims) for doc (${ctx.docBase + localDoc})"
                    }
                }
                var shouldCountDoc = false
                var start = Int.SIZE_BYTES
                while (start < bytes.size) {
                    val read = facetSetDecoder.decode(bytes, start, dimValues)
                    require(read > 0) { "FacetSetDecoder must advance at least 1 byte" }
                    start += read
                    for (j in facetSetMatchers.indices) {
                        if (facetSetMatchers[j].matches(dimValues)) {
                            counts[j]++
                            shouldCountDoc = true
                        }
                    }
                }
                if (shouldCountDoc) {
                    total++
                }
            }
        }
        totCount = total
    }

    override fun allChildren(dim: String, vararg path: String): FacetResult {
        require(field == dim) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.isEmpty()) { "path.length should be 0" }
        val labelValues = List(counts.size) { i -> LabelAndValue(facetSetMatchers[i].label, counts[i]) }
        return FacetResult(dim = dim, value = totCount, childCount = labelValues.size, labelValues = labelValues)
    }

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        require(field == dim) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.isEmpty()) { "path.length should be 0" }
        val nonZero = ArrayList<LabelAndValue>()
        for (i in counts.indices) {
            if (counts[i] > 0) {
                nonZero.add(LabelAndValue(facetSetMatchers[i].label, counts[i]))
            }
        }
        val sorted = nonZero
            .sortedWith(compareByDescending<LabelAndValue> { it.value }.thenBy { it.label })
            .take(min(topN, counts.size))
        return FacetResult(dim = dim, value = totCount, childCount = nonZero.size, labelValues = sorted)
    }

    override fun specificValue(dim: String, vararg path: String): Int {
        throw UnsupportedOperationException("MatchingFacetSetsCounts does not support specificValue")
    }

    override fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        return listOf(topChildren(topN, field))
    }
}

/**
 * Helpers for creating `BinaryDocValuesField` values storing packed range fields compatible with
 * Apache Lucene's `LongRangeDocValuesField`, `IntRangeDocValuesField`, `DoubleRangeDocValuesField`, and
 * `FloatRangeDocValuesField`, together with their `newSlowIntersectsQuery` / `newSlowRangeQuery` helpers.
 */
public object RangeDocValuesField {
    /** Creates a 1D long-range doc-values field for `[min, max]`. */
    public fun longs(name: String, min: Long, max: Long): BinaryDocValuesField =
        BinaryDocValuesField(name, RangeEncoding.longs(longArrayOf(min), longArrayOf(max)))

    /** Creates an N-D (1..4 dimensions) long-range doc-values field matching Lucene's `LongRangeDocValuesField`. */
    public fun longs(name: String, min: LongArray, max: LongArray): BinaryDocValuesField =
        BinaryDocValuesField(name, RangeEncoding.longs(min, max))

    /** Creates a 1D int-range doc-values field for `[min, max]`. */
    public fun ints(name: String, min: Int, max: Int): BinaryDocValuesField =
        BinaryDocValuesField(name, RangeEncoding.ints(intArrayOf(min), intArrayOf(max)))

    /** Creates an N-D (1..4 dimensions) int-range doc-values field matching Lucene's `IntRangeDocValuesField`. */
    public fun ints(name: String, min: IntArray, max: IntArray): BinaryDocValuesField =
        BinaryDocValuesField(name, RangeEncoding.ints(min, max))

    /** Creates a 1D double-range doc-values field for `[min, max]`. */
    public fun doubles(name: String, min: Double, max: Double): BinaryDocValuesField =
        BinaryDocValuesField(name, RangeEncoding.doubles(doubleArrayOf(min), doubleArrayOf(max)))

    /** Creates an N-D (1..4 dimensions) double-range doc-values field matching Lucene's `DoubleRangeDocValuesField`. */
    public fun doubles(name: String, min: DoubleArray, max: DoubleArray): BinaryDocValuesField =
        BinaryDocValuesField(name, RangeEncoding.doubles(min, max))

    /** Creates a 1D float-range doc-values field for `[min, max]`. */
    public fun floats(name: String, min: Float, max: Float): BinaryDocValuesField =
        BinaryDocValuesField(name, RangeEncoding.floats(floatArrayOf(min), floatArrayOf(max)))

    /** Creates an N-D (1..4 dimensions) float-range doc-values field matching Lucene's `FloatRangeDocValuesField`. */
    public fun floats(name: String, min: FloatArray, max: FloatArray): BinaryDocValuesField =
        BinaryDocValuesField(name, RangeEncoding.floats(min, max))

    /** Creates a 1D `Long` slow intersects query matching Lucene's `LongRangeDocValuesField.newSlowIntersectsQuery`. */
    public fun newSlowIntersectsQuery(field: String, min: Long, max: Long): BinaryRangeFieldRangeQuery =
        BinaryRangeFieldRangeQuery(field, RangeEncoding.longs(longArrayOf(min), longArrayOf(max)), bytesPerDim = 8)

    /** Creates an N-D `Long` slow intersects query matching Lucene's `LongRangeDocValuesField.newSlowIntersectsQuery`. */
    public fun newSlowIntersectsQuery(field: String, min: LongArray, max: LongArray): BinaryRangeFieldRangeQuery =
        BinaryRangeFieldRangeQuery(field, RangeEncoding.longs(min, max), bytesPerDim = 8)

    /** Creates a 1D `Int` slow intersects query matching Lucene's `IntRangeDocValuesField.newSlowIntersectsQuery`. */
    public fun newSlowIntersectsQuery(field: String, min: Int, max: Int): BinaryRangeFieldRangeQuery =
        BinaryRangeFieldRangeQuery(field, RangeEncoding.ints(intArrayOf(min), intArrayOf(max)), bytesPerDim = 4)

    /** Creates an N-D `Int` slow intersects query matching Lucene's `IntRangeDocValuesField.newSlowIntersectsQuery`. */
    public fun newSlowIntersectsQuery(field: String, min: IntArray, max: IntArray): BinaryRangeFieldRangeQuery =
        BinaryRangeFieldRangeQuery(field, RangeEncoding.ints(min, max), bytesPerDim = 4)

    /** Creates a 1D `Double` slow intersects query matching Lucene's `DoubleRangeDocValuesField.newSlowIntersectsQuery`. */
    public fun newSlowIntersectsQuery(field: String, min: Double, max: Double): BinaryRangeFieldRangeQuery =
        BinaryRangeFieldRangeQuery(field, RangeEncoding.doubles(doubleArrayOf(min), doubleArrayOf(max)), bytesPerDim = 8)

    /** Creates an N-D `Double` slow intersects query matching Lucene's `DoubleRangeDocValuesField.newSlowIntersectsQuery`. */
    public fun newSlowIntersectsQuery(field: String, min: DoubleArray, max: DoubleArray): BinaryRangeFieldRangeQuery =
        BinaryRangeFieldRangeQuery(field, RangeEncoding.doubles(min, max), bytesPerDim = 8)

    /** Creates a 1D `Float` slow intersects query matching Lucene's `FloatRangeDocValuesField.newSlowIntersectsQuery`. */
    public fun newSlowIntersectsQuery(field: String, min: Float, max: Float): BinaryRangeFieldRangeQuery =
        BinaryRangeFieldRangeQuery(field, RangeEncoding.floats(floatArrayOf(min), floatArrayOf(max)), bytesPerDim = 4)

    /** Creates an N-D `Float` slow intersects query matching Lucene's `FloatRangeDocValuesField.newSlowIntersectsQuery`. */
    public fun newSlowIntersectsQuery(field: String, min: FloatArray, max: FloatArray): BinaryRangeFieldRangeQuery =
        BinaryRangeFieldRangeQuery(field, RangeEncoding.floats(min, max), bytesPerDim = 4)

    /** Creates a slow range query with an explicit [relation] (`Intersects`, `Within`, `Contains`, or `Crosses`). */
    public fun newSlowRangeQuery(
        field: String,
        packedRange: ByteArray,
        bytesPerDim: Int,
        relation: RangeRelation = RangeRelation.Intersects,
    ): BinaryRangeFieldRangeQuery = BinaryRangeFieldRangeQuery(field, packedRange, bytesPerDim, relation)
}

/**
 * Labeled multidimensional range for range-on-range faceting ([LongRangeOnRange],
 * [DoubleRangeOnRange]), matching Apache Lucene's `org.apache.lucene.facet.rangeonrange.Range`.
 */
public sealed class RangeOnRange(
    public val label: String,
    public val dims: Int,
) {
    internal abstract fun encode(): ByteArray
}

/**
 * Multidimensional closed integer interval for [LongRangeOnRangeFacetCounts], matching Apache
 * Lucene's `org.apache.lucene.facet.rangeonrange.LongRange`.
 */
public class LongRangeOnRange : RangeOnRange {
    /** Inclusive lower bounds per dimension. */
    public val min: LongArray

    /** Inclusive upper bounds per dimension. */
    public val max: LongArray

    /** Constructs a 1D labeled long range, normalizing exclusive bounds identically to Lucene. */
    public constructor(
        label: String,
        minIn: Long,
        minInclusive: Boolean,
        maxIn: Long,
        maxInclusive: Boolean,
    ) : super(label, 1) {
        var lo = minIn
        var hi = maxIn
        if (!minInclusive) {
            require(lo != Long.MAX_VALUE) { "range \"$label\" matches nothing" }
            lo++
        }
        if (!maxInclusive) {
            require(hi != Long.MIN_VALUE) { "range \"$label\" matches nothing" }
            hi--
        }
        require(lo <= hi) { "range \"$label\" matches nothing" }
        this.min = longArrayOf(lo)
        this.max = longArrayOf(hi)
    }

    /** Constructs a 1..4-D labeled long range from inclusive bound arrays. */
    public constructor(label: String, min: LongArray, max: LongArray) : super(label, min.size) {
        require(min.size == max.size) { "min and max arrays must have equal length" }
        require(min.size in 1..4) { "range dimensions must be between 1 and 4" }
        for (i in min.indices) {
            require(min[i] <= max[i]) { "min[${min[i]}] > max[${max[i]}] in range \"$label\"" }
        }
        this.min = min.copyOf()
        this.max = max.copyOf()
    }

    override fun encode(): ByteArray = RangeEncoding.longs(min, max)

    override fun equals(other: Any?): Boolean =
        other is LongRangeOnRange &&
            label == other.label &&
            dims == other.dims &&
            min.contentEquals(other.min) &&
            max.contentEquals(other.max)

    override fun hashCode(): Int =
        ((label.hashCode() * 31 + dims) * 31 + min.contentHashCode()) * 31 + max.contentHashCode()

    override fun toString(): String = "LongRangeOnRange(label=$label, min=${min.toList()}, max=${max.toList()})"
}

/**
 * Multidimensional closed floating-point interval for [DoubleRangeOnRangeFacetCounts], matching
 * Apache Lucene's `org.apache.lucene.facet.rangeonrange.DoubleRange`.
 */
public class DoubleRangeOnRange : RangeOnRange {
    /** Inclusive lower bounds per dimension. */
    public val min: DoubleArray

    /** Inclusive upper bounds per dimension. */
    public val max: DoubleArray

    /** Constructs a 1D labeled double range, normalizing exclusive bounds identically to Lucene. */
    public constructor(
        label: String,
        minIn: Double,
        minInclusive: Boolean,
        maxIn: Double,
        maxInclusive: Boolean,
    ) : super(label, 1) {
        require(!minIn.isNaN()) { "min cannot be NaN" }
        require(!maxIn.isNaN()) { "max cannot be NaN" }
        val lo = if (!minInclusive) minIn.nextUp() else minIn
        val hi = if (!maxInclusive) maxIn.nextDown() else maxIn
        require(lo <= hi) { "range \"$label\" matches nothing" }
        this.min = doubleArrayOf(lo)
        this.max = doubleArrayOf(hi)
    }

    /** Constructs a 1..4-D labeled double range from inclusive bound arrays. */
    public constructor(label: String, min: DoubleArray, max: DoubleArray) : super(label, min.size) {
        require(min.size == max.size) { "min and max arrays must have equal length" }
        require(min.size in 1..4) { "range dimensions must be between 1 and 4" }
        for (i in min.indices) {
            require(!min[i].isNaN() && !max[i].isNaN()) { "range bounds cannot be NaN" }
            require(min[i] <= max[i]) { "min > max in range \"$label\"" }
        }
        this.min = min.copyOf()
        this.max = max.copyOf()
    }

    override fun encode(): ByteArray = RangeEncoding.doubles(min, max)

    override fun equals(other: Any?): Boolean =
        other is DoubleRangeOnRange &&
            label == other.label &&
            dims == other.dims &&
            min.size == other.min.size &&
            min.indices.all { i ->
                min[i].toRawBits() == other.min[i].toRawBits() &&
                    max[i].toRawBits() == other.max[i].toRawBits()
            }

    override fun hashCode(): Int {
        var h = label.hashCode() * 31 + dims
        for (i in min.indices) {
            h = (h * 31 + min[i].toRawBits().hashCode()) * 31 + max[i].toRawBits().hashCode()
        }
        return h
    }

    override fun toString(): String = "DoubleRangeOnRange(label=$label, min=${min.toList()}, max=${max.toList()})"
}

/**
 * Shared evaluation logic for [LongRangeOnRangeFacetCounts] and [DoubleRangeOnRangeFacetCounts],
 * matching Apache Lucene's `RangeOnRangeFacetCounts`.
 */
public sealed class RangeOnRangeFacetCountsBase(
    public val field: String,
    reader: IndexReader,
    queryType: RangeRelation,
    matchingDocs: Collection<Int>?,
    fastMatchQuery: Query?,
    ranges: List<RangeOnRange>,
) : Facets {
    private val labels: List<String>
    private val counts: IntArray
    private val totCount: Int

    init {
        require(ranges.isNotEmpty()) { "ranges cannot be empty" }
        val dims = ranges[0].dims
        require(ranges.all { it.dims == dims }) { "All ranges must have the same number of dimensions ($dims)" }
        labels = ranges.map { it.label }
        counts = IntArray(ranges.size)
        val queries = ranges.map { RangeFieldQuery(field, it.encode(), 8, queryType) }
        val expectedPackedLen = 2 * dims * Long.SIZE_BYTES

        val fastMatchSet: Set<Int>? = fastMatchQuery?.let { IndexSearcher(reader).matchingScores(it).keys }
        var hitsSeen = 0
        var missingCount = 0

        for (ctx in reader.leaves()) {
            val baseHits = collectLeafBaseHits(ctx, matchingDocs)
            if (baseHits.isEmpty()) continue
            val binaryDv = ctx.reader.binaryDocValues(field)
            if (fastMatchSet != null) {
                val filtered = baseHits.filter { ctx.docBase + it in fastMatchSet }
                if (filtered.isEmpty()) continue
                hitsSeen += baseHits.size
                if (binaryDv == null) {
                    missingCount += filtered.size
                    continue
                }
                for (localDoc in filtered) {
                    if (!countDocRanges(binaryDv, localDoc, expectedPackedLen, queries, counts)) {
                        missingCount++
                    }
                }
            } else {
                hitsSeen += baseHits.size
                if (binaryDv == null) {
                    missingCount += baseHits.size
                    continue
                }
                for (localDoc in baseHits) {
                    if (!countDocRanges(binaryDv, localDoc, expectedPackedLen, queries, counts)) {
                        missingCount++
                    }
                }
            }
        }
        totCount = hitsSeen - missingCount
    }

    override fun allChildren(dim: String, vararg path: String): FacetResult {
        require(field == dim) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.isEmpty()) { "path.length should be 0" }
        val labelValues = List(counts.size) { i -> LabelAndValue(labels[i], counts[i]) }
        return FacetResult(dim = dim, value = totCount, childCount = labelValues.size, labelValues = labelValues)
    }

    override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        require(field == dim) { "invalid dim \"$dim\"; should be \"$field\"" }
        require(path.isEmpty()) { "path.length should be 0" }
        val nonZero = ArrayList<LabelAndValue>()
        for (i in counts.indices) {
            if (counts[i] > 0) {
                nonZero.add(LabelAndValue(labels[i], counts[i]))
            }
        }
        val sorted = nonZero
            .sortedWith(compareByDescending<LabelAndValue> { it.value }.thenBy { it.label })
            .take(min(topN, counts.size))
        return FacetResult(dim = dim, value = totCount, childCount = nonZero.size, labelValues = sorted)
    }

    override fun specificValue(dim: String, vararg path: String): Int {
        throw UnsupportedOperationException("RangeOnRangeFacetCounts does not support specificValue")
    }

    override fun allDims(topN: Int): List<FacetResult> {
        require(topN > 0) { "topN must be > 0 (got: $topN)" }
        return listOf(topChildren(topN, field))
    }

    private companion object {
        private fun countDocRanges(
            binaryDv: com.oddlyclever.kucene.store.index.BinaryDocValues,
            localDoc: Int,
            expectedPackedLen: Int,
            queries: List<RangeFieldQuery>,
            counts: IntArray,
        ): Boolean {
            if (!binaryDv.advanceExact(localDoc)) return false
            val packedRange = binaryDv.binaryValue()
            require(packedRange.size == expectedPackedLen) {
                "Expected $expectedPackedLen packed range bytes, got ${packedRange.size}"
            }
            var hasValidRange = false
            for (i in queries.indices) {
                if (queries[i].matches(packedRange)) {
                    counts[i]++
                    hasValidRange = true
                }
            }
            return hasValidRange
        }
    }
}

/**
 * Range-on-range facet counts over `LongRangeDocValuesField` ([RangeDocValuesField.longs]),
 * matching Apache Lucene's `LongRangeOnRangeFacetCounts`.
 */
public class LongRangeOnRangeFacetCounts(
    field: String,
    reader: IndexReader,
    public val queryType: RangeRelation,
    public val ranges: List<LongRangeOnRange>,
    matchingDocs: Collection<Int>? = null,
    fastMatchQuery: Query? = null,
) : RangeOnRangeFacetCountsBase(field, reader, queryType, matchingDocs, fastMatchQuery, ranges) {
    /** Convenience constructor for vararg [ranges] across all matching docs or [matchingDocs]. */
    public constructor(
        field: String,
        reader: IndexReader,
        queryType: RangeRelation,
        vararg ranges: LongRangeOnRange,
    ) : this(field, reader, queryType, ranges.toList(), null, null)
}

/**
 * Range-on-range facet counts over `DoubleRangeDocValuesField` ([RangeDocValuesField.doubles]),
 * matching Apache Lucene's `DoubleRangeOnRangeFacetCounts`.
 */
public class DoubleRangeOnRangeFacetCounts(
    field: String,
    reader: IndexReader,
    public val queryType: RangeRelation,
    public val ranges: List<DoubleRangeOnRange>,
    matchingDocs: Collection<Int>? = null,
    fastMatchQuery: Query? = null,
) : RangeOnRangeFacetCountsBase(field, reader, queryType, matchingDocs, fastMatchQuery, ranges) {
    /** Convenience constructor for vararg [ranges] across all matching docs or [matchingDocs]. */
    public constructor(
        field: String,
        reader: IndexReader,
        queryType: RangeRelation,
        vararg ranges: DoubleRangeOnRange,
    ) : this(field, reader, queryType, ranges.toList(), null, null)
}

/**
 * Deterministic bin-based random sampler for facet counting, matching Apache Lucene's
 * `RandomSamplingFacetsCollector` (`XORShift64Random` + bin sampling + `amortizeFacetCounts`).
 */
public class RandomSamplingFacetsCollector(
    public val sampleSize: Int,
    private val seed: Long = 0L,
) : SimpleCollector() {
    init {
        require(sampleSize > 0) { "sampleSize must be positive: $sampleSize" }
    }

    private var x: Long = if (seed == 0L) 0xdeadbeefL else seed

    /** Total hit count before sampling from the most recent [sample] call. */
    public var totalHits: Int = 0
        private set

    /** Effective sampling rate (`sampleSize.toDouble() / totalHits`, or `1.0` when unsampled). */
    public var samplingRate: Double = 1.0
        private set

    /** Original (unsampled) matching global doc IDs from the most recent [sample] call. */
    public var originalMatchingDocs: Set<Int> = emptySet()
        private set

    /** Sampled matching global doc IDs from the most recent [sample] call. */
    public var sampledMatchingDocs: Set<Int> = emptySet()
        private set

    private var leftoverBin: Int = NOT_CALCULATED
    private var leftoverIndex: Int = NOT_CALCULATED
    private val collectedLeaves: ArrayList<Pair<LeafReaderContext, MutableList<Int>>> = ArrayList()
    private var currentLeafDocs: MutableList<Int>? = null
    private var lastReaderLeaves: List<Pair<LeafReaderContext, List<Int>>>? = null
    private var sampledMatchingDocsCache: List<FacetsCollector.MatchingDocs>? = null

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES

    override fun doSetNextReader(context: LeafReaderContext) {
        val docs = ArrayList<Int>()
        collectedLeaves.add(context to docs)
        currentLeafDocs = docs
        sampledMatchingDocsCache = null
    }

    override fun collect(doc: Int) {
        checkNotNull(currentLeafDocs) { "collect() called before getLeafCollector()" }.add(doc)
        sampledMatchingDocsCache = null
    }

    /** Returns sampled [FacetsCollector.MatchingDocs] across collected leaves (or the latest [sample] run). */
    public fun getMatchingDocs(): List<FacetsCollector.MatchingDocs> {
        sampledMatchingDocsCache?.let { return it }
        val rawLeaves: List<Pair<LeafReaderContext, List<Int>>> = if (collectedLeaves.isNotEmpty()) {
            collectedLeaves.map { (ctx, list) -> ctx to list.toList() }
        } else {
            lastReaderLeaves ?: emptyList()
        }
        if (rawLeaves.isEmpty()) {
            return emptyList()
        }
        val matching = sampleLeafDocs(rawLeaves)
        sampledMatchingDocsCache = matching
        return matching
    }

    private fun randomLong(): Long {
        x = x xor (x shl 21)
        x = x xor (x ushr 35)
        x = x xor (x shl 4)
        return x
    }

    private fun nextInt(n: Int): Int {
        val res = (randomLong() % n).toInt()
        return if (res < 0) -res else res
    }

    /** Executes [query] on [searcher] and returns the sampled global document IDs. */
    public fun sample(searcher: IndexSearcher, query: Query): Set<Int> =
        sample(searcher.reader, searcher.matchingScores(query).keys)

    /** Samples [matchingDocs] across [reader]'s leaves in ascending doc order. */
    public fun sample(reader: IndexReader, matchingDocs: Collection<Int>): Set<Int> {
        val leafDocsList = ArrayList<Pair<LeafReaderContext, List<Int>>>()
        for (ctx in reader.leaves()) {
            val base = collectLeafBaseHits(ctx, matchingDocs)
            leafDocsList.add(ctx to base)
        }
        lastReaderLeaves = leafDocsList
        sampledMatchingDocsCache = sampleLeafDocs(leafDocsList)
        return sampledMatchingDocs
    }

    private fun sampleLeafDocs(
        leafDocsList: List<Pair<LeafReaderContext, List<Int>>>,
    ): List<FacetsCollector.MatchingDocs> {
        val orderedOriginal = LinkedHashSet<Int>()
        for ((ctx, base) in leafDocsList) {
            for (local in base) {
                orderedOriginal.add(ctx.docBase + local)
            }
        }
        originalMatchingDocs = orderedOriginal
        totalHits = orderedOriginal.size
        leftoverBin = NOT_CALCULATED
        leftoverIndex = NOT_CALCULATED

        if (totalHits <= sampleSize) {
            samplingRate = 1.0
            sampledMatchingDocs = orderedOriginal
            return leafDocsList.mapNotNull { (ctx, base) ->
                if (base.isEmpty()) null
                else FacetsCollector.MatchingDocs(ctx, base.toIntArray(), base.size)
            }
        }

        samplingRate = sampleSize.toDouble() / totalHits
        val binSize = (1.0 / samplingRate).toInt()
        val sampled = LinkedHashSet<Int>()
        val sampledLeaves = ArrayList<FacetsCollector.MatchingDocs>()

        for ((ctx, docsInLeaf) in leafDocsList) {
            var counter = 0
            var limit: Int
            var randomIndex: Int
            if (leftoverBin != NOT_CALCULATED) {
                limit = leftoverBin
                randomIndex = leftoverIndex
            } else {
                limit = binSize
                randomIndex = nextInt(binSize)
            }
            val sampledLocal = ArrayList<Int>()
            for (local in docsInLeaf) {
                if (counter == randomIndex) {
                    sampled.add(ctx.docBase + local)
                    sampledLocal.add(local)
                }
                counter++
                if (counter >= limit) {
                    counter = 0
                    limit = binSize
                    randomIndex = nextInt(binSize)
                }
            }
            if (counter == 0) {
                leftoverBin = NOT_CALCULATED
                leftoverIndex = NOT_CALCULATED
            } else {
                leftoverBin = limit - counter
                leftoverIndex = if (randomIndex > counter) randomIndex - counter else NOT_CALCULATED
            }
            if (sampledLocal.isNotEmpty()) {
                sampledLeaves.add(FacetsCollector.MatchingDocs(ctx, sampledLocal.toIntArray(), docsInLeaf.size))
            }
        }
        sampledMatchingDocs = sampled
        return sampledLeaves
    }

    /**
     * Scales sampled [result] counts back toward population totals using [samplingRate], capped by
     * each term's [IndexReader] document frequency (when present) and `reader.numDocs`, matching
     * Apache Lucene's `amortizeFacetCounts`.
     */
    public fun amortizeFacetCounts(
        result: FacetResult,
        reader: IndexReader,
        config: FacetsConfig = FacetsConfig(),
    ): FacetResult {
        if (totalHits <= sampleSize) return result
        val indexFieldName = config.getIndexFieldName(result.dim)
        val numDocs = reader.numDocs
        val fixedLabelValues = result.labelValues.map { lv ->
            val pathParts = ArrayList<String>(1 + result.path.size + 1)
            pathParts.add(result.dim)
            pathParts.addAll(result.path)
            pathParts.add(lv.label)
            val fullPath = FacetsConfig.pathToString(pathParts)
            val maxDf = termDocFreq(reader, indexFieldName, fullPath)
            val cap = if (maxDf > 0) maxDf else numDocs
            val corrected = min(cap, (lv.value.toDouble() / samplingRate).toInt())
            LabelAndValue(lv.label, corrected)
        }
        val correctedTotal = if (result.value > 0) {
            min(numDocs, (result.value.toDouble() / samplingRate).toInt())
        } else {
            result.value
        }
        return result.copy(value = correctedTotal, labelValues = fixedLabelValues)
    }

    public companion object {
        private const val NOT_CALCULATED = -1

        /**
         * Creates a [CollectorManager] reducing slice [RandomSamplingFacetsCollector]s across
         * segments, matching Apache Lucene's `RandomSamplingFacetsCollector.createManager`.
         */
        public fun createManager(
            sampleSize: Int,
            seed: Long = 0L,
        ): CollectorManager<RandomSamplingFacetsCollector, RandomSamplingFacetsCollector> =
            object : CollectorManager<RandomSamplingFacetsCollector, RandomSamplingFacetsCollector> {
                override fun newCollector(): RandomSamplingFacetsCollector =
                    RandomSamplingFacetsCollector(sampleSize, seed)

                override fun reduce(collectors: Collection<RandomSamplingFacetsCollector>): RandomSamplingFacetsCollector {
                    if (collectors.isEmpty()) return RandomSamplingFacetsCollector(sampleSize, seed)
                    val merged = RandomSamplingFacetsCollector(sampleSize, seed)
                    for (c in collectors) {
                        merged.collectedLeaves.addAll(c.collectedLeaves)
                    }
                    merged.getMatchingDocs()
                    return merged
                }
            }

        private fun termDocFreq(reader: IndexReader, field: String, term: String): Int {
            var total = 0
            for (ctx in reader.leaves()) {
                val terms = ctx.reader.terms(field) ?: continue
                val te = terms.iterator()
                if (te.seekExact(term)) {
                    total += te.docFreq()
                }
            }
            return total
        }
    }
}

private fun collectLeafBaseHits(
    ctx: com.oddlyclever.kucene.store.index.LeafReaderContext,
    matchingDocs: Collection<Int>?,
): List<Int> {
    val maxDoc = ctx.reader.maxDoc
    val live = ctx.reader.liveDocs
    if (matchingDocs == null) {
        val out = ArrayList<Int>(maxDoc)
        for (d in 0 until maxDoc) {
            if (live == null || live.get(d)) out.add(d)
        }
        return out
    }
    val end = ctx.docBase + maxDoc
    val local = ArrayList<Int>()
    for (global in matchingDocs) {
        if (global >= ctx.docBase && global < end) {
            val l = global - ctx.docBase
            if (live == null || live.get(l)) local.add(l)
        }
    }
    local.sort()
    return local
}

private fun collectLeafCandidates(
    ctx: com.oddlyclever.kucene.store.index.LeafReaderContext,
    matchingDocs: Collection<Int>?,
    fastMatchSet: Set<Int>?,
): List<Int>? {
    val base = collectLeafBaseHits(ctx, matchingDocs)
    if (base.isEmpty()) return null
    if (fastMatchSet == null) return base
    val filtered = base.filter { ctx.docBase + it in fastMatchSet }
    return filtered.ifEmpty { null }
}

private fun floatToSortableInt(value: Float): Int {
    val bits = value.toRawBits()
    return bits xor ((bits shr 31) and Int.MAX_VALUE)
}

private fun floatNextUp(value: Float): Float {
    if (value.isNaN() || value == Float.POSITIVE_INFINITY) return value
    if (value == 0.0f) return Float.fromBits(1)
    val bits = value.toRawBits()
    return Float.fromBits(if (value > 0.0f) bits + 1 else bits - 1)
}

private fun floatNextDown(value: Float): Float = -floatNextUp(-value)

private fun encodeSortableInt(value: Int, out: ByteArray, offset: Int) {
    val u = value xor Int.MIN_VALUE
    out[offset] = (u ushr 24).toByte()
    out[offset + 1] = (u ushr 16).toByte()
    out[offset + 2] = (u ushr 8).toByte()
    out[offset + 3] = u.toByte()
}

private fun decodeSortableInt(bytes: ByteArray, offset: Int): Int {
    val u = ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)
    return u xor Int.MIN_VALUE
}

private fun encodeSortableLong(value: Long, out: ByteArray, offset: Int) {
    val u = value xor Long.MIN_VALUE
    for (i in 0 until 8) {
        out[offset + i] = (u ushr (56 - 8 * i)).toByte()
    }
}

private fun decodeSortableLong(bytes: ByteArray, offset: Int): Long {
    var u = 0L
    for (i in 0 until 8) {
        u = (u shl 8) or (bytes[offset + i].toLong() and 0xFFL)
    }
    return u xor Long.MIN_VALUE
}
