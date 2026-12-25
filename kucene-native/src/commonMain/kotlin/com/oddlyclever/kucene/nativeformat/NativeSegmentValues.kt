package com.oddlyclever.kucene.nativeformat

import com.oddlyclever.kucene.BinaryDocValuesField
import com.oddlyclever.kucene.DoubleDocValuesField
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.FloatDocValuesField
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.LatLonDocValuesField
import com.oddlyclever.kucene.LatLonPoint
import com.oddlyclever.kucene.LatLonPointField
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.PackedPointField
import com.oddlyclever.kucene.SortedDocValuesField
import com.oddlyclever.kucene.SortedNumericDocValuesField
import com.oddlyclever.kucene.SortedSetDocValuesField
import com.oddlyclever.kucene.XYDocValuesField
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.LeafReader

/**
 * The points and doc values of a segment handed to [NativeSegmentCodec.writeNativeSegment], keyed by field name.
 *
 * @property docValues each doc-values field's values. Every field whose field info declares a doc-values type is here,
 * even when no document has a value left.
 * @property points each point field's `(document, packed value)` pairs, in document order.
 */
public class NativeSegmentValues(
    public val docValues: Map<String, DocValuesField> = emptyMap(),
    public val points: Map<String, List<Pair<Int, ByteArray>>> = emptyMap(),
) {
    public companion object {
        /** A segment without points or doc values. */
        public val NONE: NativeSegmentValues = NativeSegmentValues()
    }
}

/** One field's points in one document. */
internal class DocumentPoints(val numDims: Int, val bytesPerDim: Int) {
    val packedValues = ArrayList<ByteArray>(1)
}

/** One field's doc values in one document: [longs] for the numeric types, [bytes] for the others. */
internal class DocumentDocValues(val type: DocValuesType) {
    val longs = ArrayList<Long>(1)
    val bytes = ArrayList<ByteArray>(1)
}

/** One field's doc values, added in document order while a segment is buffered or merged. */
internal class DocValuesBuilder(private val type: DocValuesType) {
    private val docs = ArrayList<Int>()
    private val longs = ArrayList<LongArray>()
    private val bytes = ArrayList<List<ByteArray>>()

    fun add(docId: Int, values: DocumentDocValues) {
        if (type.isNumeric) addLongs(docId, values.longs.toLongArray()) else addBytes(docId, values.bytes)
    }

    private fun addLongs(docId: Int, values: LongArray) {
        docs += docId
        longs += values
    }

    private fun addBytes(docId: Int, values: List<ByteArray>) {
        docs += docId
        bytes += values
    }

    /** Adds the values of [field] in [leaf] whose document [docMap] keeps (`-1` drops one), under the new number. */
    fun addAll(leaf: LeafReader, field: String, docMap: IntArray) {
        when (type) {
            DocValuesType.NUMERIC -> leaf.numericDocValues(field)?.let { dv ->
                dv.forEachKept(docMap) { doc -> addLongs(doc, longArrayOf(dv.longValue())) }
            }
            DocValuesType.SORTED_NUMERIC -> leaf.sortedNumericDocValues(field)?.let { dv ->
                dv.forEachKept(docMap) { doc -> addLongs(doc, dv.longValues()) }
            }
            DocValuesType.BINARY -> leaf.binaryDocValues(field)?.let { dv ->
                dv.forEachKept(docMap) { doc -> addBytes(doc, listOf(dv.binaryValue().copyOf())) }
            }
            DocValuesType.SORTED -> leaf.sortedDocValues(field)?.let { dv ->
                dv.forEachKept(docMap) { doc -> addBytes(doc, listOf(dv.lookupOrd(dv.ordValue()))) }
            }
            DocValuesType.SORTED_SET -> leaf.sortedSetDocValues(field)?.let { dv ->
                dv.forEachKept(docMap) { doc -> addBytes(doc, List(dv.docValueCount()) { dv.lookupOrd(dv.nextOrd()) }) }
            }
            DocValuesType.NONE -> Unit
        }
    }

    /** The values of the documents [docMap] keeps (`-1` drops one), renumbered by it. */
    fun build(docMap: IntArray? = null): DocValuesField {
        val kept = docs.indices.filter { docMap == null || docMap[docs[it]] != -1 }
        val newDocs = IntArray(kept.size) { i -> docs[kept[i]].let { docMap?.get(it) ?: it } }
        return when (type) {
            DocValuesType.NUMERIC -> DocValuesField.Numeric(newDocs, LongArray(kept.size) { longs[kept[it]][0] })
            DocValuesType.SORTED_NUMERIC -> DocValuesField.SortedNumeric(newDocs, kept.map { longs[it] })
            DocValuesType.BINARY -> DocValuesField.Binary(newDocs, kept.map { bytes[it][0] })
            DocValuesType.SORTED -> DocValuesField.Sorted(newDocs, kept.map { bytes[it][0] })
            DocValuesType.SORTED_SET -> DocValuesField.SortedSet(newDocs, kept.map { bytes[it] })
            DocValuesType.NONE -> error("a field without a doc-values type has no doc values")
        }
    }

    private inline fun DocIdSetIterator.forEachKept(docMap: IntArray, action: (newDoc: Int) -> Unit) {
        while (true) {
            val doc = nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            if (docMap[doc] != -1) action(docMap[doc])
        }
    }
}

private val DocValuesType.isNumeric: Boolean
    get() = this == DocValuesType.NUMERIC || this == DocValuesType.SORTED_NUMERIC

/** The points and doc values of one document, by field, encoded as Lucene encodes them. */
internal class DocumentValues {
    val points = LinkedHashMap<String, DocumentPoints>()
    val docValues = LinkedHashMap<String, DocumentDocValues>()

    /**
     * Adds [field] when it is a point or doc-values field, and does nothing for any other.
     *
     * @throws IllegalArgumentException if it does not fit the document's other fields of the same name, or a limit of
     * the format.
     */
    fun add(field: Field) {
        when (field) {
            is IntPointField -> addPoint(field.name, NumericPointUtils.encodeInt(field.pointValue), 4)
            is LongPointField -> addPoint(field.name, NumericPointUtils.encodeLong(field.pointValue), 8)
            is DoublePointField -> addPoint(field.name, NumericPointUtils.encodeDouble(field.pointValue), 8)
            is LatLonPointField -> addPoint(field.name, LatLonPoint(field.name, field.latitude, field.longitude).packedValue, 4)
            is PackedPointField -> addPoint(field.name, field.packedValue, field.bytesPerDim)
            is NumericDocValuesField -> addLong(field.name, DocValuesType.NUMERIC, field.numericValue)
            is DoubleDocValuesField -> addLong(field.name, DocValuesType.NUMERIC, field.doubleValue.toRawBits())
            is FloatDocValuesField -> addLong(field.name, DocValuesType.NUMERIC, field.floatValue.toRawBits().toLong())
            is SortedNumericDocValuesField -> addLong(field.name, DocValuesType.SORTED_NUMERIC, field.numericValue)
            // Lucene's LatLonDocValuesField and XYDocValuesField are sorted-numeric fields.
            is LatLonDocValuesField -> addLong(field.name, DocValuesType.SORTED_NUMERIC, field.numericValue)
            is XYDocValuesField -> addLong(field.name, DocValuesType.SORTED_NUMERIC, field.numericValue)
            is SortedDocValuesField -> addBytes(field.name, DocValuesType.SORTED, field.stringValue.encodeToByteArray())
            is SortedSetDocValuesField -> addBytes(field.name, DocValuesType.SORTED_SET, field.stringValue.encodeToByteArray())
            is BinaryDocValuesField -> addBytes(field.name, DocValuesType.BINARY, field.binaryValue)
            else -> Unit
        }
    }

    private fun addPoint(name: String, packedValue: ByteArray, bytesPerDim: Int) {
        val numDims = packedValue.size / bytesPerDim
        require(numDims <= MAX_POINT_DIMS && bytesPerDim <= MAX_POINT_BYTES) {
            "Point field '$name' has $numDims dimensions of $bytesPerDim bytes; at most $MAX_POINT_DIMS of $MAX_POINT_BYTES bytes can be indexed"
        }
        val points = this.points.getOrPut(name) { DocumentPoints(numDims, bytesPerDim) }
        require(points.numDims == numDims && points.bytesPerDim == bytesPerDim) {
            "Field '$name' has points of different dimensions or widths in the same document"
        }
        points.packedValues += packedValue
    }

    private fun addLong(name: String, type: DocValuesType, value: Long) {
        docValuesOf(name, type).longs += value
    }

    private fun addBytes(name: String, type: DocValuesType, value: ByteArray) {
        require(type == DocValuesType.BINARY || value.size <= MAX_SORTED_VALUE_BYTES) {
            "Doc values field '$name' has a value of ${value.size} bytes; a sorted value can have at most $MAX_SORTED_VALUE_BYTES"
        }
        docValuesOf(name, type).bytes += value
    }

    private fun docValuesOf(name: String, type: DocValuesType): DocumentDocValues {
        val existing = docValues[name] ?: return DocumentDocValues(type).also { docValues[name] = it }
        require(existing.type == type) { "Field '$name' has both ${existing.type} and $type doc values in the same document" }
        require(type == DocValuesType.SORTED_NUMERIC || type == DocValuesType.SORTED_SET) {
            "Doc values field '$name' appears more than once in this document (only one value is allowed per field)"
        }
        return existing
    }

    private companion object {
        /** Lucene's `PointValues.MAX_INDEX_DIMENSIONS`: every dimension is indexed. */
        const val MAX_POINT_DIMS = 8

        /** Lucene's `PointValues.MAX_NUM_BYTES`. */
        const val MAX_POINT_BYTES = 16

        /** The longest value Lucene accepts in a sorted or sorted-set field. */
        const val MAX_SORTED_VALUE_BYTES = 32766
    }
}
