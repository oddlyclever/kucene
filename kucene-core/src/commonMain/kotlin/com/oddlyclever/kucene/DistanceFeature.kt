package com.oddlyclever.kucene

/**
 * Scores documents by how close their numeric doc value in [field] is to [origin], like Lucene's
 * `LongField.newDistanceFeatureQuery`: `weight * pivotDistance / (pivotDistance + distance)`, computed
 * in double and rounded to float. A document with several values uses the one closest to [origin].
 * Every document with a value in [field] matches, so combine it with a SHOULD clause to boost recency
 * or proximity. Lucene also requires the field to be indexed as points in the segment; this query only
 * reads the doc values.
 */
public data class LongDistanceFeatureQuery(
    public val field: String,
    public val origin: Long,
    public val pivotDistance: Long,
    public val weight: Float = 1f,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        boostedLeafWeight(searcher, this, boost, searcher.docValuesLeafScores(field) { score(select(it), weight * boost) })


    init {
        require(pivotDistance > 0) { "pivotDistance must be > 0, got $pivotDistance" }
    }

    /** The value of [values] (ascending) Lucene scores: the closest to [origin], the lower one on a tie. */
    internal fun select(values: LongArray): Long {
        var next = values[0]
        if (values.size == 1 || next >= origin) return next
        var previous = next
        for (i in 1 until values.size) {
            next = values[i]
            if (next >= origin) {
                return if ((origin - previous).toULong() < (next - origin).toULong()) previous else next
            }
            previous = next
        }
        return next
    }

    /** The score of a document whose selected value is [value], with the query boost [boost]. */
    internal fun score(value: Long, boost: Float): Double {
        var distance = maxOf(value, origin) - minOf(value, origin)
        if (distance < 0) distance = Long.MAX_VALUE
        return (boost * (pivotDistance / (pivotDistance + distance.toDouble()))).toFloat().toDouble()
    }
}

/**
 * Scores documents by the haversine distance from their [LatLonDocValuesField] in [field] to
 * ([originLatitude], [originLongitude]), like Lucene's `LatLonPoint.newDistanceFeatureQuery`:
 * `weight * pivotDistanceMeters / (pivotDistanceMeters + meters)`, rounded to float. A document with
 * several points uses the closest. Every document with a value in [field] matches.
 */
public data class LatLonPointDistanceFeatureQuery(
    public val field: String,
    public val originLatitude: Double,
    public val originLongitude: Double,
    public val pivotDistanceMeters: Double,
    public val weight: Float = 1f,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        boostedLeafWeight(searcher, this, boost, searcher.docValuesLeafScores(field) { score(it, weight * boost) })


    init {
        GeoEncoding.checkLatitude(originLatitude)
        GeoEncoding.checkLongitude(originLongitude)
        require(pivotDistanceMeters > 0) { "pivotDistance must be > 0, got $pivotDistanceMeters" }
    }

    private fun sortKey(encoded: Long): Double = SloppyMath.haversinSortKey(
        originLatitude,
        originLongitude,
        GeoEncoding.decodeLatitude((encoded shr 32).toInt()),
        GeoEncoding.decodeLongitude(encoded.toInt()),
    )

    /** The score of a document with the encoded points [values], with the query boost [boost]. */
    internal fun score(values: LongArray, boost: Float): Double {
        var best = values[0]
        if (values.size > 1) {
            var key = sortKey(best)
            for (i in 1 until values.size) {
                val k = sortKey(values[i])
                if (k < key) {
                    key = k
                    best = values[i]
                }
            }
        }
        val distance = SloppyMath.haversinMeters(sortKey(best))
        return (boost * (pivotDistanceMeters / (pivotDistanceMeters + distance))).toFloat().toDouble()
    }
}

/**
 * Matches documents with a point in [field] equal to any of [packedPoints], with a constant score of
 * 1, like Lucene's `PointInSetQuery` (`LongPoint.newSetQuery` and its `IntPoint`, `DoublePoint` and
 * `FloatPoint` versions). Each packed point holds every dimension as [bytesPerDim] sortable bytes.
 */
public class PointInSetQuery(
    public val field: String,
    packedPoints: Collection<ByteArray>,
    public val bytesPerDim: Int,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost, searcher.pointInSetLeafDocs(this))


    /** The distinct packed points, in sorted unsigned byte order. */
    public val packedPoints: List<ByteArray> = packedPoints.map { it.copyOf() }
        .sortedWith { a, b -> compareUnsigned(a, b) }
        .fold(ArrayList<ByteArray>()) { acc, p -> if (acc.isEmpty() || !acc.last().contentEquals(p)) acc.add(p); acc }

    /** Returns the number of indexed point dimensions, matching Lucene's `PointInSetQuery.getNumDims`. */
    public fun getNumDims(): Int = packedPoints.firstOrNull()?.let { it.size / bytesPerDim } ?: 1

    init {
        require(bytesPerDim > 0) { "bytesPerDim must be > 0" }
        val size = this.packedPoints.firstOrNull()?.size
        require(this.packedPoints.all { it.size == size && it.size % bytesPerDim == 0 }) { "all packed points must have the same length, a multiple of bytesPerDim" }
    }

    private val keys: Set<String> = this.packedPoints.mapTo(HashSet()) { key(it) }

    internal fun contains(packed: ByteArray): Boolean = key(packed) in keys

    override fun equals(other: Any?): Boolean = other is PointInSetQuery && field == other.field && bytesPerDim == other.bytesPerDim &&
        packedPoints.size == other.packedPoints.size && packedPoints.indices.all { packedPoints[it].contentEquals(other.packedPoints[it]) }

    override fun hashCode(): Int = (field.hashCode() * 31 + bytesPerDim) * 31 + packedPoints.fold(1) { h, p -> h * 31 + p.contentHashCode() }

    override fun toString(): String = "PointInSetQuery($field, ${packedPoints.size} points)"

    public companion object {
        private fun key(p: ByteArray): String = p.joinToString(",")

        private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
            for (i in 0 until minOf(a.size, b.size)) {
                val c = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
                if (c != 0) return c
            }
            return a.size - b.size
        }

        private fun longBytes(v: Long): ByteArray = (v xor Long.MIN_VALUE).let { u -> ByteArray(8) { i -> (u ushr (56 - 8 * i)).toByte() } }

        private fun intBytes(v: Int): ByteArray = (v xor Int.MIN_VALUE).let { u -> ByteArray(4) { i -> (u ushr (24 - 8 * i)).toByte() } }

        /** `LongPoint.newSetQuery`. */
        public fun longs(field: String, vararg values: Long): PointInSetQuery = PointInSetQuery(field, values.map { longBytes(it) }, 8)

        /** `IntPoint.newSetQuery`. */
        public fun ints(field: String, vararg values: Int): PointInSetQuery = PointInSetQuery(field, values.map { intBytes(it) }, 4)

        /** `DoublePoint.newSetQuery`. */
        public fun doubles(field: String, vararg values: Double): PointInSetQuery =
            PointInSetQuery(field, values.map { d -> longBytes(d.toRawBits().let { it xor ((it shr 63) and 0x7fffffffffffffffL) }) }, 8)

        /** `FloatPoint.newSetQuery`. */
        public fun floats(field: String, vararg values: Float): PointInSetQuery =
            PointInSetQuery(field, values.map { f -> intBytes(f.toRawBits().let { it xor ((it shr 31) and 0x7fffffff) }) }, 4)
    }
}

/**
 * Matches documents with a [LatLonDocValuesField] value in [field] inside [shape], with a constant
 * score of 1, like Lucene's `LatLonDocValuesField.newSlowBoxQuery`, `newSlowDistanceQuery` and
 * `newSlowPolygonQuery`. It reads doc values instead of points, so it suits filtering a small set of
 * documents; a document matches when any of its values does.
 */
public data class LatLonDocValuesQuery(public val field: String, public val shape: GeoShape) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val test = GeoMatcher.of(shape).test
        return constantLeafWeight(this, boost, searcher.docValuesLeafDocs(field) { values -> values.any { v -> test((v shr 32).toInt(), v.toInt()) } })
    }
}

/**
 * Runs [indexQuery], which [dvQuery] must match identically, like Lucene's `IndexOrDocValuesQuery`.
 * Lucene picks whichever is cheaper per segment; this implementation always evaluates [indexQuery].
 */
public data class IndexOrDocValuesQuery(public val indexQuery: Query, public val dvQuery: Query) : Query {
    /** Returns the doc-values fallback query, matching Lucene's `IndexOrDocValuesQuery.getRandomAccessQuery`. */
    public fun getRandomAccessQuery(): Query = dvQuery

    /** Scores through the index query; both queries match the same documents, as Lucene requires. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(indexQuery, scoreMode, boost)
}
