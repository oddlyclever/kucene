package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import kotlin.math.sqrt

/**
 * Helpers for indexing and querying IEEE-754 binary16 half-float points (`2` bytes per dimension),
 * matching Apache Lucene's `org.apache.lucene.sandbox.document.HalfFloatPoint`.
 *
 * Values are rounded to nearest even when converted from 32-bit `Float` to 16-bit half-float.
 */
public object HalfFloatPoint {
    /** Number of bytes per half-float dimension (`2`). */
    public const val BYTES: Int = 2

    /**
     * Returns the smallest representable half-float strictly greater than [v] (preserving `NaN` and
     * `+Infinity`), matching Lucene's `HalfFloatPoint.nextUp`.
     */
    public fun nextUp(v: Float): Float {
        if (v.isNaN() || v == Float.POSITIVE_INFINITY) return v
        val s = halfFloatToSortableShort(v)
        var r = sortableShortToHalfFloat(s)
        if (r <= v) {
            r = sortableShortToHalfFloat((s + 1).toShort())
        }
        return r
    }

    /**
     * Returns the largest representable half-float strictly smaller than [v] (preserving `NaN` and
     * `-Infinity`), matching Lucene's `HalfFloatPoint.nextDown`.
     */
    public fun nextDown(v: Float): Float {
        if (v.isNaN() || v == Float.NEGATIVE_INFINITY) return v
        val s = halfFloatToSortableShort(v)
        var r = sortableShortToHalfFloat(s)
        if (r >= v) {
            r = sortableShortToHalfFloat((s - 1).toShort())
        }
        return r
    }

    /**
     * Converts [v] into a signed 16-bit integer preserving IEEE-754 float sort order, matching
     * Lucene's `HalfFloatPoint.halfFloatToSortableShort`.
     */
    public fun halfFloatToSortableShort(v: Float): Short = sortableShortBits(halfFloatToShortBits(v))

    /**
     * Converts a sortable 16-bit integer produced by [halfFloatToSortableShort] back to `Float`,
     * matching Lucene's `HalfFloatPoint.sortableShortToHalfFloat`.
     */
    public fun sortableShortToHalfFloat(bits: Short): Float = shortBitsToHalfFloat(sortableShortBits(bits))

    private fun sortableShortBits(s: Short): Short =
        (s.toInt() xor ((s.toInt() shr 15) and 0x7fff)).toShort()

    private fun roundShift(i: Int, shift: Int): Int {
        var rounded = i + (1 shl (shift - 1))
        rounded -= (rounded ushr shift) and 1
        return rounded ushr shift
    }

    private fun halfFloatToShortBits(v: Float): Short {
        val floatBits = v.toBits()
        val sign = floatBits ushr 31
        var exp = (floatBits ushr 23) and 0xff
        var mantissa = floatBits and 0x7fffff

        if (exp == 0xff) {
            exp = 0x1f
            mantissa = mantissa ushr (23 - 10)
        } else if (exp == 0x00) {
            mantissa = 0
        } else {
            exp = exp - 127 + 15
            if (exp >= 0x1f) {
                exp = 0x1f
                mantissa = 0
            } else if (exp <= 0) {
                val shift = 23 - 10 - exp + 1
                if (shift >= 32) {
                    exp = 0
                    mantissa = 0
                } else {
                    mantissa = mantissa or 0x800000
                    mantissa = roundShift(mantissa, shift)
                    exp = mantissa ushr 10
                    mantissa = mantissa and 0x3ff
                }
            } else {
                mantissa = roundShift((exp shl 23) or mantissa, 23 - 10)
                exp = mantissa ushr 10
                mantissa = mantissa and 0x3ff
            }
        }
        return ((sign shl 15) or (exp shl 10) or mantissa).toShort()
    }

    private fun shortBitsToHalfFloat(s: Short): Float {
        val u = s.toInt() and 0xffff
        val sign = u ushr 15
        var exp = (u ushr 10) and 0x1f
        var mantissa = u and 0x3ff
        if (exp == 0x1f) {
            exp = 0xff
            mantissa = mantissa shl (23 - 10)
        } else if (mantissa == 0 && exp == 0) {
            // signed zero
        } else {
            if (exp == 0) {
                val shift = mantissa.countLeadingZeroBits() - (32 - 11)
                mantissa = (mantissa shl shift) and 0x3ff
                exp = exp - shift + 1
            }
            exp = exp + 127 - 15
            mantissa = mantissa shl (23 - 10)
        }
        return Float.fromBits((sign shl 31) or (exp shl 23) or mantissa)
    }

    /** Encodes [value] as 2 big-endian sortable bytes at `[offset, offset + 2)` in [dest]. */
    public fun encodeDimension(value: Float, dest: ByteArray, offset: Int) {
        val sortable = halfFloatToSortableShort(value).toInt() xor 0x8000
        dest[offset] = (sortable ushr 8).toByte()
        dest[offset + 1] = sortable.toByte()
    }

    /** Decodes a half-float dimension from 2 big-endian sortable bytes at `[offset, offset + 2)` in [value]. */
    public fun decodeDimension(value: ByteArray, offset: Int): Float {
        val raw = ((value[offset].toInt() and 0xff) shl 8) or (value[offset + 1].toInt() and 0xff)
        return sortableShortToHalfFloat((raw xor 0x8000).toShort())
    }

    /** Packs an N-dimensional [point] into `point.size * 2` sortable bytes. */
    public fun pack(vararg point: Float): ByteArray {
        require(point.isNotEmpty()) { "point must not be 0 dimensions" }
        val packed = ByteArray(point.size * BYTES)
        for (dim in point.indices) {
            encodeDimension(point[dim], packed, dim * BYTES)
        }
        return packed
    }

    /** Creates an indexable [PackedPointField] holding an N-dimensional half-float [point]. */
    public fun field(name: String, vararg point: Float): PackedPointField =
        PackedPointField(name, pack(*point), BYTES)

    /** Matches documents containing exact 1D half-float [value] in [field]. */
    public fun newExactQuery(field: String, value: Float): Query = newRangeQuery(field, value, value)

    /** Matches documents whose 1D half-float point in [field] falls in `[lowerValue, upperValue]` inclusive. */
    public fun newRangeQuery(field: String, lowerValue: Float, upperValue: Float): Query =
        newRangeQuery(field, floatArrayOf(lowerValue), floatArrayOf(upperValue))

    /** Matches documents whose N-dimensional half-float point in [field] lies in `[lowerValue, upperValue]` inclusive. */
    public fun newRangeQuery(field: String, lowerValue: FloatArray, upperValue: FloatArray): Query {
        require(lowerValue.isNotEmpty()) { "lowerValue must not be empty" }
        require(lowerValue.size == upperValue.size) { "lowerValue and upperValue dimensions must match" }
        val lo = pack(*lowerValue)
        val hi = pack(*upperValue)
        val dims = lowerValue.size
        val desc = "HalfFloatRange(${lowerValue.joinToString()}..${upperValue.joinToString()})"
        return PointPredicateQuery(field, desc) { packed ->
            if (packed.size != lo.size) return@PointPredicateQuery false
            for (d in 0 until dims) {
                val off = d * BYTES
                val p0 = packed[off].toInt() and 0xff
                val p1 = packed[off + 1].toInt() and 0xff
                val l0 = lo[off].toInt() and 0xff
                val l1 = lo[off + 1].toInt() and 0xff
                val h0 = hi[off].toInt() and 0xff
                val h1 = hi[off + 1].toInt() and 0xff
                val p = (p0 shl 8) or p1
                val l = (l0 shl 8) or l1
                val h = (h0 shl 8) or h1
                if (p < l || p > h) return@PointPredicateQuery false
            }
            true
        }
    }

    /** Matches documents with a 1D half-float point equal to any of [values] in [field]. */
    public fun newSetQuery(field: String, vararg values: Float): PointInSetQuery {
        val packed = values.map { v -> ByteArray(BYTES).also { encodeDimension(v, it, 0) } }
        return PointInSetQuery(field, packed, BYTES)
    }

    /** Matches documents with a 1D half-float point equal to any of [values] in [field]. */
    public fun newSetQuery(field: String, values: Collection<Float>): PointInSetQuery =
        newSetQuery(field, *values.toFloatArray())
}

/**
 * Helpers for indexing and querying 2D latitude/longitude bounding boxes, matching Apache Lucene's
 * `org.apache.lucene.sandbox.document.LatLonBoundingBox`.
 */
public object LatLonBoundingBox {
    /** Number of bytes per coordinate (`4`). */
    public const val BYTES: Int = 4

    private fun checkArgs(minLat: Double, minLon: Double, maxLat: Double, maxLon: Double) {
        require(minLon <= maxLon) { "cannot have minLon [$minLon] exceed maxLon [$maxLon]." }
        require(minLat <= maxLat) { "cannot have minLat [$minLat] exceed maxLat [$maxLat]." }
    }

    private fun putSortableInt(v: Int, dest: ByteArray, offset: Int) {
        val u = v xor Int.MIN_VALUE
        dest[offset] = (u ushr 24).toByte()
        dest[offset + 1] = (u ushr 16).toByte()
        dest[offset + 2] = (u ushr 8).toByte()
        dest[offset + 3] = u.toByte()
    }

    /** Encodes `(minLat, minLon, maxLat, maxLon)` into 16 sortable bytes matching Lucene's `LatLonBoundingBox`. */
    public fun encode(minLat: Double, minLon: Double, maxLat: Double, maxLon: Double): ByteArray {
        checkArgs(minLat, minLon, maxLat, maxLon)
        return ByteArray(BYTES * 4).also { out ->
            putSortableInt(GeoEncoding.encodeLatitude(minLat), out, 0)
            putSortableInt(GeoEncoding.encodeLongitude(minLon), out, BYTES)
            putSortableInt(GeoEncoding.encodeLatitude(maxLat), out, BYTES * 2)
            putSortableInt(GeoEncoding.encodeLongitude(maxLon), out, BYTES * 3)
        }
    }

    /** Creates an indexable [PackedPointField] representing a 2D geospatial bounding box in [name]. */
    public fun field(
        name: String,
        minLat: Double,
        minLon: Double,
        maxLat: Double,
        maxLon: Double,
    ): PackedPointField = PackedPointField(name, encode(minLat, minLon, maxLat, maxLon), BYTES)

    /** Matches indexed bounding boxes intersecting `[minLat..maxLat] x [minLon..maxLon]`. */
    public fun newIntersectsQuery(
        field: String,
        minLat: Double,
        minLon: Double,
        maxLat: Double,
        maxLon: Double,
    ): RangeFieldQuery =
        RangeFieldQuery(field, encode(minLat, minLon, maxLat, maxLon), BYTES, RangeRelation.Intersects)

    /** Matches indexed bounding boxes completely within `[minLat..maxLat] x [minLon..maxLon]`. */
    public fun newWithinQuery(
        field: String,
        minLat: Double,
        minLon: Double,
        maxLat: Double,
        maxLon: Double,
    ): RangeFieldQuery =
        RangeFieldQuery(field, encode(minLat, minLon, maxLat, maxLon), BYTES, RangeRelation.Within)

    /** Matches indexed bounding boxes completely containing `[minLat..maxLat] x [minLon..maxLon]`. */
    public fun newContainsQuery(
        field: String,
        minLat: Double,
        minLon: Double,
        maxLat: Double,
        maxLon: Double,
    ): RangeFieldQuery =
        RangeFieldQuery(field, encode(minLat, minLon, maxLat, maxLon), BYTES, RangeRelation.Contains)

    /** Matches indexed bounding boxes crossing `[minLat..maxLat] x [minLon..maxLon]`. */
    public fun newCrossesQuery(
        field: String,
        minLat: Double,
        minLon: Double,
        maxLat: Double,
        maxLon: Double,
    ): RangeFieldQuery =
        RangeFieldQuery(field, encode(minLat, minLon, maxLat, maxLon), BYTES, RangeRelation.Crosses)
}

/**
 * Exact N-dimensional Euclidean k-nearest-neighbor search over indexed float points, matching Apache
 * Lucene's `org.apache.lucene.sandbox.document.FloatPointNearestNeighbor`.
 */
public object FloatPointNearestNeighbor {
    private const val FLOAT_BYTES: Int = 4

    /** Encodes a float dimension into 4 big-endian sortable bytes matching Lucene's `FloatPoint`. */
    public fun encodeDimension(value: Float, dest: ByteArray, offset: Int) {
        val s = value.toBits().let { it xor ((it shr 31) and 0x7fffffff) } xor Int.MIN_VALUE
        dest[offset] = (s ushr 24).toByte()
        dest[offset + 1] = (s ushr 16).toByte()
        dest[offset + 2] = (s ushr 8).toByte()
        dest[offset + 3] = s.toByte()
    }

    /** Decodes a 4-byte sortable float point written by [encodeDimension] / Lucene `FloatPoint`. */
    public fun decodeDimension(value: ByteArray, offset: Int): Float {
        val raw = ((value[offset].toInt() and 0xff) shl 24) or
            ((value[offset + 1].toInt() and 0xff) shl 16) or
            ((value[offset + 2].toInt() and 0xff) shl 8) or
            (value[offset + 3].toInt() and 0xff)
        val sortable = raw xor Int.MIN_VALUE
        val floatBits = sortable xor ((sortable shr 31) and 0x7fffffff)
        return Float.fromBits(floatBits)
    }

    /** Packs an N-dimensional float point into `point.size * 4` sortable bytes. */
    public fun pack(vararg point: Float): ByteArray {
        require(point.isNotEmpty()) { "point must not be 0 dimensions" }
        val packed = ByteArray(point.size * FLOAT_BYTES)
        for (dim in point.indices) {
            encodeDimension(point[dim], packed, dim * FLOAT_BYTES)
        }
        return packed
    }

    /** Creates an indexable [PackedPointField] holding an N-dimensional float [point]. */
    public fun field(name: String, vararg point: Float): PackedPointField =
        PackedPointField(name, pack(*point), FLOAT_BYTES)

    private class NearestHit(val docId: Int, val distanceSquared: Double)

    /**
     * Finds up to [topN] live documents with float points in [field] closest (in Euclidean
     * distance) to [origin], returning [TopFieldDocs] with each hit's `fields[0]` set to the
     * `Float` Euclidean distance and `score` set to `0.0`, ordered by ascending distance then
     * ascending document ID.
     */
    public fun nearest(
        searcher: IndexSearcher,
        field: String,
        topN: Int,
        vararg origin: Float,
    ): TopFieldDocs {
        require(topN >= 1) { "topN must be at least 1; got $topN" }
        require(origin.isNotEmpty()) { "origin must have at least one dimension" }

        val expectedBytes = origin.size * FLOAT_BYTES
        val hits = ArrayList<NearestHit>()
        var totalHits = 0

        for (ctx in searcher.reader.leaves()) {
            val leaf = ctx.reader
            val live = leaf.liveDocs
            val seenDocs = HashSet<Int>()
            leaf.visitPoints(field) { localDoc, packed ->
                seenDocs.add(localDoc)
                if (live != null && !live.get(localDoc)) return@visitPoints
                if (packed.size != expectedBytes) return@visitPoints
                var distSq = 0.0
                for (d in origin.indices) {
                    val v = decodeDimension(packed, d * FLOAT_BYTES).toDouble()
                    val diff = v - origin[d].toDouble()
                    distSq += diff * diff
                }
                hits.add(NearestHit(ctx.docBase + localDoc, distSq))
            }
            totalHits += seenDocs.size
        }

        val ranked = hits
            .sortedWith(compareBy<NearestHit> { it.distanceSquared }.thenBy { it.docId })
            .take(topN)
            .map { h ->
                FieldDoc(
                    docId = h.docId,
                    score = 0.0,
                    fields = listOf(sqrt(h.distanceSquared).toFloat()),
                )
            }
        return TopFieldDocs(totalHits = totalHits, fieldDocs = ranked, fields = emptyList())
    }
}

/**
 * Callback interface collecting per-posting term/payload details during span query iteration,
 * matching Apache Lucene's `org.apache.lucene.queries.spans.SpanCollector`.
 */
public interface SpanCollector {
    /** Called for each leaf posting contributing to a span match. */
    public fun collectLeaf(postings: PostingsEnum, position: Int, field: String, term: String)

    /** Resets accumulated state ahead of the next span match or reuse. */
    public fun reset()
}

/**
 * [SpanCollector] capturing copied payload byte arrays from matching span postings, matching Apache
 * Lucene's `org.apache.lucene.payloads.PayloadSpanCollector`.
 */
public class PayloadSpanCollector : SpanCollector {
    private val payloads = ArrayList<ByteArray>()

    override fun collectLeaf(postings: PostingsEnum, position: Int, field: String, term: String) {
        val payload = postings.payload() ?: return
        payloads.add(payload.copyOf())
    }

    override fun reset() {
        payloads.clear()
    }

    /** Returns a snapshot of all collected payload byte arrays. */
    public fun getPayloads(): List<ByteArray> = payloads.toList()
}

/**
 * Extracts all payloads matched by a [Query] against [reader] (operating via span conversion, like
 * Lucene's Highlighter), matching Apache Lucene's `org.apache.lucene.payloads.PayloadSpanUtil`.
 */
public class PayloadSpanUtil(
    private val reader: IndexReader,
) {
    /**
     * Collects the matched payload byte arrays for [query] in document/position/clause order across
     * all leaves of [reader].
     */
    public fun getPayloadsForQuery(query: Query): List<ByteArray> {
        val collector = PayloadSpanCollector()
        collectPayloads(query, collector)
        return collector.getPayloads()
    }

    /**
     * Feeds every matched span posting for [query] across all leaves of [reader] into [collector].
     */
    public fun collectPayloads(query: Query, collector: SpanCollector) {
        collectFromQuery(query, collector)
    }

    private fun collectFromQuery(query: Query, collector: SpanCollector) {
        when (query) {
            is BooleanQuery -> {
                for (clause in query.clauses) {
                    if (clause.occur != Occur.MustNot) {
                        collectFromQuery(clause.query, collector)
                    }
                }
            }
            is PhraseQuery -> {
                if (query.terms.isNotEmpty()) {
                    val clauses = query.terms.map { SpanTermQuery(query.field, it) }
                    val gap = if (query.positions.size >= 2) {
                        (query.positions.last() - query.positions.first()) - (query.terms.size - 1)
                    } else {
                        0
                    }
                    val sp = SpanNearQuery(clauses, slop = query.slop + gap.coerceAtLeast(0), inOrder = query.slop == 0)
                    collectFromSpanQuery(sp, collector)
                }
            }
            is TermQuery -> collectFromSpanQuery(SpanTermQuery(query.field, query.term), collector)
            is SpanQuery -> collectFromSpanQuery(query, collector)
            is DisjunctionMaxQuery -> {
                for (d in query.disjuncts) {
                    collectFromQuery(d, collector)
                }
            }
            is MultiPhraseQuery -> {
                val termArrays = query.termArrays
                val positions = query.positions
                if (positions.isNotEmpty() && termArrays.all { it.isNotEmpty() }) {
                    val maxPosition = positions.max()
                    val disjunctLists = arrayOfNulls<MutableList<SpanQuery>>(maxPosition + 1)
                    var distinctPositions = 0
                    for (i in termArrays.indices) {
                        val pos = positions[i]
                        var disjuncts = disjunctLists[pos]
                        if (disjuncts == null) {
                            disjuncts = ArrayList(termArrays[i].size)
                            disjunctLists[pos] = disjuncts
                            distinctPositions++
                        }
                        for (term in termArrays[i]) {
                            disjuncts.add(SpanTermQuery(query.field, term))
                        }
                    }
                    if (distinctPositions > 0) {
                        var positionGaps = 0
                        val clauses = ArrayList<SpanQuery>(distinctPositions)
                        for (disjuncts in disjunctLists) {
                            if (disjuncts != null) {
                                clauses.add(SpanOrQuery(disjuncts))
                            } else {
                                positionGaps++
                            }
                        }
                        val sp = SpanNearQuery(
                            clauses = clauses,
                            slop = query.slop + positionGaps,
                            inOrder = query.slop == 0,
                        )
                        collectFromSpanQuery(sp, collector)
                    }
                }
            }
            is BoostQuery -> collectFromQuery(query.query, collector)
            is ConstantScoreQuery -> collectFromQuery(query.query, collector)
            is NGramPhraseQuery -> collectFromQuery(query.rewrite(), collector)
            is NamedQuery -> collectFromQuery(query.query, collector)
            is HumanReadableQuery -> collectFromQuery(query.wrappedQuery, collector)
            else -> Unit
        }
    }

    private fun collectFromSpanQuery(query: SpanQuery, collector: SpanCollector) {
        IndexSearcher(reader).collectSpanPayloads(query, collector)
    }
}
