package com.oddlyclever.kucene

/** How an indexed range must relate to a [RangeFieldQuery]'s range, like Lucene's `RangeFieldQuery.QueryType`. */
public enum class RangeRelation {
    /** The indexed range and the query range overlap. */
    Intersects,

    /** The indexed range lies inside the query range. */
    Within,

    /** The indexed range contains the query range. */
    Contains,

    /** The ranges overlap but the indexed range is not within the query range. */
    Crosses,
}

/**
 * Lucene's range-field packing (`LongRange`, `IntRange`, `DoubleRange`, `FloatRange`): every dimension's minimum,
 * then every maximum, as sortable big-endian bytes. Index the packed value as a point with `2 * dimensions`
 * dimensions of [bytesPerDim] bytes.
 */
public object RangeEncoding {
    private fun putLong(out: ByteArray, offset: Int, v: Long) {
        val u = v xor Long.MIN_VALUE
        for (i in 0 until 8) out[offset + i] = (u ushr (56 - 8 * i)).toByte()
    }

    private fun putInt(out: ByteArray, offset: Int, v: Int) {
        val u = v xor Int.MIN_VALUE
        for (i in 0 until 4) out[offset + i] = (u ushr (24 - 8 * i)).toByte()
    }

    private fun sortableDouble(d: Double): Long = d.toRawBits().let { it xor ((it shr 63) and 0x7fffffffffffffffL) }

    private fun sortableFloat(f: Float): Int = f.toRawBits().let { it xor ((it shr 31) and 0x7fffffff) }

    private fun check(minSize: Int, maxSize: Int) {
        require(minSize == maxSize) { "min/max ranges must agree" }
        require(minSize in 1..4) { "range fields accept 1-4 dimensions" }
    }

    /** A `LongRange` value. */
    public fun longs(min: LongArray, max: LongArray): ByteArray {
        check(min.size, max.size)
        for (d in min.indices) require(min[d] <= max[d]) { "min value (${min[d]}) is greater than max value (${max[d]})" }
        return ByteArray(16 * min.size).also { out -> for (d in min.indices) { putLong(out, d * 8, min[d]); putLong(out, (min.size + d) * 8, max[d]) } }
    }

    /** An `IntRange` value. */
    public fun ints(min: IntArray, max: IntArray): ByteArray {
        check(min.size, max.size)
        for (d in min.indices) require(min[d] <= max[d]) { "min value is greater than max value" }
        return ByteArray(8 * min.size).also { out -> for (d in min.indices) { putInt(out, d * 4, min[d]); putInt(out, (min.size + d) * 4, max[d]) } }
    }

    /** A `DoubleRange` value. */
    public fun doubles(min: DoubleArray, max: DoubleArray): ByteArray {
        check(min.size, max.size)
        for (d in min.indices) {
            require(!min[d].isNaN() && !max[d].isNaN()) { "invalid NaN value" }
            require(min[d] <= max[d]) { "min value is greater than max value" }
        }
        return ByteArray(16 * min.size).also { out ->
            for (d in min.indices) { putLong(out, d * 8, sortableDouble(min[d])); putLong(out, (min.size + d) * 8, sortableDouble(max[d])) }
        }
    }

    /** A `FloatRange` value. */
    public fun floats(min: FloatArray, max: FloatArray): ByteArray {
        check(min.size, max.size)
        for (d in min.indices) {
            require(!min[d].isNaN() && !max[d].isNaN()) { "invalid NaN value" }
            require(min[d] <= max[d]) { "min value is greater than max value" }
        }
        return ByteArray(8 * min.size).also { out ->
            for (d in min.indices) { putInt(out, d * 4, sortableFloat(min[d])); putInt(out, (min.size + d) * 4, sortableFloat(max[d])) }
        }
    }
}

/**
 * Matches documents with a range in [field] (packed by [RangeEncoding]) that has [relation] to the query range
 * [packedRange], with constant score `1.0`, like Lucene's `LongRange.newIntersectsQuery`, `newWithinQuery`,
 * `newContainsQuery` and `newCrossesQuery` (and their `IntRange`, `DoubleRange` and `FloatRange` versions).
 * A document matches when any of its ranges does.
 */
public class RangeFieldQuery(
    public val field: String,
    public val packedRange: ByteArray,
    public val bytesPerDim: Int,
    public val relation: RangeRelation,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.rangeFieldLeafDocs(this))

    override fun visit(visitor: QueryVisitor) {
        if (visitor.acceptField(field)) {
            visitor.visitLeaf(this)
        }
    }


    init {
        require(bytesPerDim == 4 || bytesPerDim == 8 || bytesPerDim == 16) { "bytesPerDim must be 4, 8, or 16" }
        require(packedRange.size % (2 * bytesPerDim) == 0) { "packed range does not match bytesPerDim" }
    }

    internal val numDims: Int = packedRange.size / (2 * bytesPerDim)

    private fun cmp(a: ByteArray, aOff: Int, b: ByteArray, bOff: Int): Int {
        for (i in 0 until bytesPerDim) {
            val x = a[aOff + i].toInt() and 0xFF
            val y = b[bOff + i].toInt() and 0xFF
            if (x != y) return x - y
        }
        return 0
    }

    private fun all(value: ByteArray, test: (minOff: Int, maxOff: Int) -> Boolean): Boolean =
        (0 until numDims).all { d -> test(d * bytesPerDim, d * bytesPerDim + bytesPerDim * numDims) }

    private fun intersects(v: ByteArray) = all(v) { mn, mx -> cmp(packedRange, mx, v, mn) >= 0 && cmp(packedRange, mn, v, mx) <= 0 }

    private fun within(v: ByteArray) = all(v) { mn, mx -> cmp(packedRange, mn, v, mn) <= 0 && cmp(packedRange, mx, v, mx) >= 0 }

    private fun contains(v: ByteArray) = all(v) { mn, mx -> cmp(packedRange, mn, v, mn) >= 0 && cmp(packedRange, mx, v, mx) <= 0 }

    /** Whether one indexed range [value] matches, as Lucene's `QueryType.matches`. */
    internal fun matches(value: ByteArray): Boolean = when (relation) {
        RangeRelation.Intersects -> intersects(value)
        RangeRelation.Within -> within(value)
        RangeRelation.Contains -> contains(value)
        RangeRelation.Crosses -> intersects(value) && !within(value)
    }

    override fun equals(other: Any?): Boolean = other is RangeFieldQuery && field == other.field && packedRange.contentEquals(other.packedRange) &&
        bytesPerDim == other.bytesPerDim && relation == other.relation

    override fun hashCode(): Int = ((field.hashCode() * 31 + packedRange.contentHashCode()) * 31 + bytesPerDim) * 31 + relation.hashCode()

    override fun toString(): String = "RangeFieldQuery($field, $relation, dims=$numDims)"

    public companion object {
        /** A `LongRange` query. */
        public fun longs(field: String, min: LongArray, max: LongArray, relation: RangeRelation): RangeFieldQuery =
            RangeFieldQuery(field, RangeEncoding.longs(min, max), 8, relation)

        /** An `IntRange` query. */
        public fun ints(field: String, min: IntArray, max: IntArray, relation: RangeRelation): RangeFieldQuery =
            RangeFieldQuery(field, RangeEncoding.ints(min, max), 4, relation)

        /** A `DoubleRange` query. */
        public fun doubles(field: String, min: DoubleArray, max: DoubleArray, relation: RangeRelation): RangeFieldQuery =
            RangeFieldQuery(field, RangeEncoding.doubles(min, max), 8, relation)

        /** A `FloatRange` query. */
        public fun floats(field: String, min: FloatArray, max: FloatArray, relation: RangeRelation): RangeFieldQuery =
            RangeFieldQuery(field, RangeEncoding.floats(min, max), 4, relation)
    }
}
