package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.compressing.FieldTermVectorTerms
import com.oddlyclever.kucene.store.index.ArraySortedDocValues
import com.oddlyclever.kucene.store.index.ArraySortedSetDocValues
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PointValues
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms

/**
 * Presents one Lucene segment's doc values, points and term vectors through kucene-store's `LeafReader` types. The
 * Lucene 9 and Lucene 10 leaf readers both delegate to it, so a segment reads the same through either.
 *
 * Every function returns `null` (or, for [termVectors], an empty reader) when the field has no such data. The caller
 * keeps ownership of the readers passed in and closes them.
 *
 * @param fieldInfos the segment's fields.
 * @param docValues each doc-values field's values, keyed by field number, as [Lucene90DocValuesFormat.readFields] returns them.
 * @param points the segment's points, or `null` when it has none.
 * @param termVectors the segment's term vectors, or `null` when it has none.
 */
public class SegmentValueReaders(
    private val fieldInfos: FieldInfos,
    private val docValues: Map<Int, DocValuesField>,
    private val points: PointsSource?,
    private val termVectors: TermVectorsReader?,
) {
    private fun docValues(field: String): DocValuesField? = fieldInfos[field]?.let { docValues[it.number] }

    /** [field]'s numeric doc values, or the first value of each document of a multi-valued field. As `LeafReader.numericDocValues`. */
    public fun numericDocValues(field: String): NumericDocValues? = when (val dv = docValues(field)) {
        is DocValuesField.Numeric -> ArrayNumericDocValues(dv.docs, dv.values)
        is DocValuesField.SortedNumeric -> ArrayNumericDocValues(dv.docs, LongArray(dv.docs.size) { dv.values[it][0] })
        else -> null
    }

    /** [field]'s string doc values, or the first value of each document of a multi-valued field. As `LeafReader.sortedDocValues`. */
    public fun sortedDocValues(field: String): SortedDocValues? = when (val dv = docValues(field)) {
        is DocValuesField.Sorted -> ArraySortedDocValues(dv.docs, dv.values.map { it.decodeToString() })
        is DocValuesField.SortedSet -> ArraySortedDocValues(dv.docs, dv.values.map { it[0].decodeToString() })
        else -> null
    }

    /** [field]'s raw byte doc values. As `LeafReader.binaryDocValues`. */
    public fun binaryDocValues(field: String): BinaryDocValues? = when (val dv = docValues(field)) {
        is DocValuesField.Binary -> ArrayBinaryDocValues(dv.docs, dv.values)
        else -> null
    }

    /** [field]'s multi-valued numeric doc values. As `LeafReader.sortedNumericDocValues`. */
    public fun sortedNumericDocValues(field: String): SortedNumericDocValues? = when (val dv = docValues(field)) {
        is DocValuesField.SortedNumeric -> ArraySortedNumericDocValues(dv.docs, dv.values)
        else -> null
    }

    /** [field]'s numeric doc values, or `null` when a document has more than one. As `LeafReader.singleValuedNumericDocValues`. */
    public fun singleValuedNumericDocValues(field: String): NumericDocValues? = when (val dv = docValues(field)) {
        is DocValuesField.Numeric -> ArrayNumericDocValues(dv.docs, dv.values)
        is DocValuesField.SortedNumeric -> if (dv.values.all { it.size <= 1 }) {
            ArrayNumericDocValues(dv.docs, LongArray(dv.docs.size) { dv.values[it][0] })
        } else {
            null
        }
        else -> null
    }

    /** [field]'s multi-valued string doc values. As `LeafReader.sortedSetDocValues`. */
    public fun sortedSetDocValues(field: String): SortedSetDocValues? = when (val dv = docValues(field)) {
        is DocValuesField.SortedSet -> ArraySortedSetDocValues(dv.docs, dv.values.map { v -> v.map { it.decodeToString() } })
        else -> null
    }

    /** Documents whose `IntPoint` or `LongPoint` in [field] lies in `[minValue, maxValue]`. As `LeafReader.longPointRange`. */
    public fun longPointRange(field: String, minValue: Long, maxValue: Long): DocIdSetIterator? {
        val points = points?.get(field) ?: return null
        if (points.config.numIndexDims != 1) return null
        if (minValue > maxValue) return ArrayDocIdSetIterator(IntArray(0))
        return when (points.config.bytesPerDim) {
            8 -> ArrayDocIdSetIterator(points.rangeQuery(NumericPointUtils.encodeLong(minValue), NumericPointUtils.encodeLong(maxValue)))
            4 -> {
                if (maxValue < Int.MIN_VALUE || minValue > Int.MAX_VALUE) {
                    ArrayDocIdSetIterator(IntArray(0))
                } else {
                    val lo = minValue.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
                    val hi = maxValue.coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()
                    ArrayDocIdSetIterator(points.rangeQuery(NumericPointUtils.encodeInt(lo), NumericPointUtils.encodeInt(hi)))
                }
            }
            else -> null
        }
    }

    /** Documents whose `DoublePoint` in [field] lies in `[minValue, maxValue]`. As `LeafReader.doublePointRange`. */
    public fun doublePointRange(field: String, minValue: Double, maxValue: Double): DocIdSetIterator? {
        val points = points?.get(field) ?: return null
        if (points.config.numIndexDims != 1 || points.config.bytesPerDim != 8) return null
        if (minValue.isNaN() || maxValue.isNaN() || minValue.compareTo(maxValue) > 0) {
            return ArrayDocIdSetIterator(IntArray(0))
        }
        return ArrayDocIdSetIterator(points.rangeQuery(NumericPointUtils.encodeDouble(minValue), NumericPointUtils.encodeDouble(maxValue)))
    }

    /** [field]'s point tree. As `LeafReader.pointValues`. */
    public fun pointValues(field: String): PointValues? = points?.get(field)

    /** A cursor over the skip index of [field]'s doc values. As `LeafReader.docValuesSkipper`. */
    public fun docValuesSkipper(field: String): DocValuesSkipper? =
        docValues(field)?.skipIndex?.newSkipper()

    /** Passes every point of [field] to [visit]; `false` when the field has no points. As `LeafReader.visitPoints`. */
    public fun visitPoints(field: String, visit: (docId: Int, packedValue: ByteArray) -> Unit): Boolean {
        val points = points?.get(field) ?: return false
        points.intersect(object : PointIntersectVisitor {
            override fun visit(docId: Int) = Unit

            override fun visit(docId: Int, packedValue: ByteArray) = visit(docId, packedValue.copyOf())

            override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                PointRelation.CellCrossesQuery
        })
        return true
    }

    /** Documents with a `LatLonPoint` in [field] that lies in one of [boxes] and passes [accept]. As `LeafReader.latLonPoints`. */
    public fun latLonPoints(field: String, boxes: List<IntArray>, accept: (lat: Int, lon: Int) -> Boolean): DocIdSetIterator? {
        val points = points?.get(field) ?: return null
        if (points.config.numDims != 2 || points.config.bytesPerDim != 4) return null
        val matched = HashSet<Int>()
        points.intersect(object : PointIntersectVisitor {
            override fun visit(docId: Int) = Unit

            override fun visit(docId: Int, packedValue: ByteArray) {
                val lat = NumericPointUtils.sortableBytesToInt(packedValue, 0)
                val lon = NumericPointUtils.sortableBytesToInt(packedValue, 4)
                if (boxes.any { lat >= it[0] && lat <= it[1] && lon >= it[2] && lon <= it[3] } && accept(lat, lon)) matched += docId
            }

            override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation {
                val minLat = NumericPointUtils.sortableBytesToInt(minPackedValue, 0)
                val maxLat = NumericPointUtils.sortableBytesToInt(maxPackedValue, 0)
                val minLon = NumericPointUtils.sortableBytesToInt(minPackedValue, 4)
                val maxLon = NumericPointUtils.sortableBytesToInt(maxPackedValue, 4)
                val overlaps = boxes.any { maxLat >= it[0] && minLat <= it[1] && maxLon >= it[2] && minLon <= it[3] }
                // Cells are never reported inside: every candidate goes through accept, as Lucene's cross-cell test does.
                return if (overlaps) PointRelation.CellCrossesQuery else PointRelation.CellOutsideQuery
            }
        })
        return ArrayDocIdSetIterator(matched.sorted().toIntArray())
    }

    /** Each document's term vectors by field name, or [TermVectors.EMPTY] when the segment has none. */
    public fun termVectors(): TermVectors {
        val source = termVectors ?: return TermVectors.EMPTY
        return object : TermVectors {
            override fun get(docId: Int): Map<String, Terms>? {
                val vectors = source.get(docId)?.takeIf { it.isNotEmpty() } ?: return null
                val out = LinkedHashMap<String, Terms>(vectors.size)
                for (vector in vectors) {
                    val info = fieldInfos.byNumber(vector.fieldNumber) ?: continue
                    out[info.name] = FieldTermVectorTerms(vector)
                }
                return out
            }
        }
    }
}

/** Iterates [docs], which must be strictly increasing. */
public class ArrayDocIdSetIterator(private val docs: IntArray) : DocIdSetIterator() {
    private var i = -1

    override fun docID(): Int = if (i < 0) -1 else if (i >= docs.size) NO_MORE_DOCS else docs[i]

    override fun nextDoc(): Int {
        i++
        return docID()
    }

    override fun advance(target: Int): Int {
        while (docID() < target) nextDoc()
        return docID()
    }

    override fun cost(): Long = docs.size.toLong()
}

/** Numeric doc values held in memory: `values[i]` belongs to `docs[i]`, with [docs] strictly increasing. */
public class ArrayNumericDocValues(private val docs: IntArray, private val values: LongArray) : NumericDocValues() {
    private var i = -1

    override fun docID(): Int = if (i < 0) -1 else if (i >= docs.size) NO_MORE_DOCS else docs[i]

    override fun nextDoc(): Int {
        i++
        return docID()
    }

    override fun advance(target: Int): Int {
        while (docID() < target) nextDoc()
        return docID()
    }

    override fun advanceExact(target: Int): Boolean {
        val at = docs.binarySearchInts(target)
        if (at >= 0) i = at
        return at >= 0
    }

    override fun longValue(): Long = values[i]

    override fun cost(): Long = docs.size.toLong()
}

private class ArraySortedNumericDocValues(private val docs: IntArray, private val values: List<LongArray>) : SortedNumericDocValues() {
    private var i = -1

    override fun docID(): Int = if (i < 0) -1 else if (i >= docs.size) NO_MORE_DOCS else docs[i]

    override fun nextDoc(): Int {
        i++
        return docID()
    }

    override fun advance(target: Int): Int {
        while (docID() < target) nextDoc()
        return docID()
    }

    override fun advanceExact(target: Int): Boolean {
        val at = docs.binarySearchInts(target)
        if (at >= 0) i = at
        return at >= 0
    }

    override fun longValues(): LongArray = values[i].sortedArray()

    override fun cost(): Long = docs.size.toLong()
}

private class ArrayBinaryDocValues(private val docs: IntArray, private val values: List<ByteArray>) : BinaryDocValues() {
    private var i = -1

    override fun docID(): Int = if (i < 0) -1 else if (i >= docs.size) NO_MORE_DOCS else docs[i]

    override fun nextDoc(): Int {
        i++
        return docID()
    }

    override fun advance(target: Int): Int {
        while (docID() < target) nextDoc()
        return docID()
    }

    override fun advanceExact(target: Int): Boolean {
        val at = docs.binarySearchInts(target)
        if (at >= 0) i = at
        return at >= 0
    }

    override fun binaryValue(): ByteArray = values[i]

    override fun cost(): Long = docs.size.toLong()
}

private fun IntArray.binarySearchInts(key: Int): Int {
    var lo = 0
    var hi = size - 1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        when {
            this[mid] < key -> lo = mid + 1
            this[mid] > key -> hi = mid - 1
            else -> return mid
        }
    }
    return -1
}
