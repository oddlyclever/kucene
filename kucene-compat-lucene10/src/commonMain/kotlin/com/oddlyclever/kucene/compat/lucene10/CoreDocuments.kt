package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BinaryDocValuesField
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.DoubleDocValuesField
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.Field
import com.oddlyclever.kucene.FloatDocValuesField
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.KnnByteVectorField
import com.oddlyclever.kucene.KnnFloatVectorField
import com.oddlyclever.kucene.LatLonDocValuesField
import com.oddlyclever.kucene.LatLonPointField
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.PackedPointField
import com.oddlyclever.kucene.SortedDocValuesField
import com.oddlyclever.kucene.SortedNumericDocValuesField
import com.oddlyclever.kucene.SortedSetDocValuesField
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.XYDocValuesField
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction
import com.oddlyclever.kucene.store.NumericUtils
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import com.oddlyclever.kucene.document.column.ColumnBatch
import com.oddlyclever.kucene.document.column.ColumnFieldAdapter
import com.oddlyclever.kucene.document.column.LongColumn
import com.oddlyclever.kucene.document.column.VectorColumn
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType as StoreDocValuesType
import com.oddlyclever.kucene.store.index.IndexOptions as StoreIndexOptions
import com.oddlyclever.kucene.store.index.StoredValue as StoreStoredValue

/**
 * Converts core [Document]s into the writer's pre-analyzed [Lucene10Document]s the way Lucene's indexing chain
 * inverts and encodes fields (ADR-0008).
 *
 * Text is analyzed with [analyzer]. Several values of one indexed field become one inverted field: each value after
 * the first starts `analyzer.getPositionIncrementGap(field)` positions after the previous value's last token, and
 * its offsets start after the previous value's text plus `analyzer.getOffsetGap(field)`, as in Lucene. Stored values
 * keep the document's field order.
 */
public class CoreDocumentConverter(private val analyzer: Analyzer) {
    /** [document] as the writer's field model. */
    public fun convert(document: Document): Lucene10Document {
        val out = ArrayList<IndexableField>()
        val inverted = LinkedHashMap<String, InvertState>()
        for (field in document.fields) {
            when (field) {
                is TextField -> {
                    invert(inverted, field.name, IndexOptions.DocsAndFreqsAndPositions, omitNorms = false)
                        .addText(field.name, field.value)
                    if (field.stored) out += IndexableField.Stored(field.name, StoredValue.Text(field.value))
                }
                is StringField -> {
                    invert(inverted, field.name, IndexOptions.Docs, omitNorms = true).addKeyword(field.name, field.value.encodeToByteArray(), field.value.length)
                    if (field.stored) out += IndexableField.Stored(field.name, StoredValue.Text(field.value))
                }
                is StoredField -> out += IndexableField.Stored(field.name, StoredValue.Text(field.value))
                is IntPointField -> out += IndexableField.Point(field.name, ByteArray(4).also { NumericUtils.intToSortableBytes(field.pointValue, it, 0) }, 1, 4)
                is LongPointField -> out += IndexableField.Point(field.name, ByteArray(8).also { NumericUtils.longToSortableBytes(field.pointValue, it, 0) }, 1, 8)
                is DoublePointField -> out += IndexableField.Point(
                    field.name,
                    ByteArray(8).also { NumericUtils.longToSortableBytes(NumericUtils.doubleToSortableLong(field.pointValue), it, 0) },
                    1,
                    8,
                )
                is PackedPointField -> out += IndexableField.Point(field.name, field.packedValue, field.packedValue.size / field.bytesPerDim, field.bytesPerDim)
                is LatLonPointField -> out += IndexableField.Point(field.name, com.oddlyclever.kucene.LatLonPoint(field.name, field.latitude, field.longitude).packedValue, 2, 4)
                is NumericDocValuesField -> out += IndexableField.DocValue.numeric(field.name, field.numericValue)
                is DoubleDocValuesField -> out += IndexableField.DocValue.numeric(field.name, field.doubleValue.toRawBits())
                is FloatDocValuesField -> out += IndexableField.DocValue.numeric(field.name, field.floatValue.toRawBits().toLong())
                is SortedNumericDocValuesField -> out += IndexableField.DocValue.sortedNumeric(field.name, field.numericValue)
                // Lucene's LatLonDocValuesField and XYDocValuesField are sorted-numeric fields.
                is LatLonDocValuesField -> out += IndexableField.DocValue.sortedNumeric(field.name, field.numericValue)
                is XYDocValuesField -> out += IndexableField.DocValue.sortedNumeric(field.name, field.numericValue)
                is SortedDocValuesField -> out += IndexableField.DocValue.sorted(field.name, field.stringValue.encodeToByteArray())
                is SortedSetDocValuesField -> out += IndexableField.DocValue.sortedSet(field.name, field.stringValue.encodeToByteArray())
                is BinaryDocValuesField -> out += IndexableField.DocValue.binary(field.name, field.binaryValue)
                is KnnFloatVectorField -> out += IndexableField.Vector(field.name, field.vectorValue(), similarity(field.fieldType.vectorSimilarityFunction()))
                is KnnByteVectorField -> out += IndexableField.ByteVector(field.name, field.vectorValue(), similarity(field.fieldType.vectorSimilarityFunction()))
                else -> throw IllegalArgumentException("${field::class.simpleName} cannot be written to a Lucene index: field ${field.name}")
            }
        }
        val indexed = inverted.map { (name, state) -> IndexableField.Indexed(name, state.tokens, state.indexOptions, state.omitNorms) }
        return Lucene10Document(indexed + out)
    }

    /**
     * The documents of [batch], one per batch document, each holding the values its columns give it, as Lucene's
     * `IndexWriter.addBatch` indexes them: stored values, inverted terms (token streams, or the raw bytes of a
     * non-tokenized binary column), doc values, points and vectors, per each column's field type.
     *
     * @throws IllegalArgumentException when two columns name the same field, as Lucene rejects.
     */
    public fun convert(batch: ColumnBatch): List<Lucene10Document> {
        val numDocs = batch.numDocs()
        val stored = List(numDocs) { ArrayList<IndexableField>() }
        val other = List(numDocs) { ArrayList<IndexableField>() }
        val inverted = List(numDocs) { LinkedHashMap<String, InvertState>() }
        val seen = HashSet<String>()
        for (column in batch.columns()) {
            val name = column.name()
            require(seen.add(name)) { "ColumnBatch has multiple columns for field \"$name\"" }
            val type = column.fieldType()
            if (column is VectorColumn<*>) {
                val cursor = column.tuples()
                while (true) {
                    val doc = cursor.nextDoc()
                    if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                    other[doc] += when (val v = cursor.value()) {
                        is FloatArray -> IndexableField.Vector(name, v, similarity(type.vectorSimilarityFunction()))
                        is ByteArray -> IndexableField.ByteVector(name, v, similarity(type.vectorSimilarityFunction()))
                        else -> throw IllegalArgumentException("Unsupported vector value ${v?.let { it::class.simpleName }} in column \"$name\"")
                    }
                }
                continue
            }
            val adapter = ColumnFieldAdapter.create(column)
            val kind = (column as? LongColumn)?.numericKind()
            while (true) {
                val doc = adapter.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                adapter.storedValue()?.let { stored[doc] += IndexableField.Stored(name, storedValue(it)) }
                if (type.indexOptions() != StoreIndexOptions.NONE) {
                    val state = invert(inverted[doc], name, indexOptions(type.indexOptions()), type.omitNorms())
                    val ts = adapter.tokenStreamValue()
                    if (ts != null) {
                        state.addTokens(name, ts.drainToTokens())
                    } else {
                        val bytes = adapter.binaryValue() ?: throw IllegalArgumentException("column \"$name\" has no value to invert")
                        state.addKeyword(name, bytes)
                    }
                }
                when (type.docValuesType()) {
                    StoreDocValuesType.NONE -> Unit
                    StoreDocValuesType.NUMERIC -> other[doc] += IndexableField.DocValue.numeric(name, adapter.numericValue()!!)
                    StoreDocValuesType.SORTED_NUMERIC -> other[doc] += IndexableField.DocValue.sortedNumeric(name, adapter.numericValue()!!)
                    StoreDocValuesType.BINARY -> other[doc] += IndexableField.DocValue.binary(name, adapter.binaryValue()!!)
                    StoreDocValuesType.SORTED -> other[doc] += IndexableField.DocValue.sorted(name, adapter.binaryValue()!!)
                    StoreDocValuesType.SORTED_SET -> other[doc] += IndexableField.DocValue.sortedSet(name, adapter.binaryValue()!!)
                }
                if (type.pointDimensionCount() > 0) {
                    val bytesPerDim = type.pointNumBytes()
                    val packed = if (kind != null) {
                        val v = adapter.numericValue()!!
                        when (kind) {
                            // Float and double columns hold Lucene's sortable int and long bits already.
                            LongColumn.NumericKind.INT, LongColumn.NumericKind.FLOAT -> ByteArray(4).also { NumericUtils.intToSortableBytes(v.toInt(), it, 0) }
                            LongColumn.NumericKind.LONG, LongColumn.NumericKind.DOUBLE -> ByteArray(8).also { NumericUtils.longToSortableBytes(v, it, 0) }
                        }
                    } else {
                        adapter.binaryValue()!!
                    }
                    other[doc] += IndexableField.Point(name, packed, type.pointDimensionCount(), bytesPerDim, type.pointIndexDimensionCount())
                }
            }
        }
        return List(numDocs) { d ->
            Lucene10Document(inverted[d].map { (n, st) -> IndexableField.Indexed(n, st.tokens, st.indexOptions, st.omitNorms) } + stored[d] + other[d])
        }
    }

    private fun storedValue(v: StoreStoredValue): StoredValue = when (v) {
        is StoreStoredValue.Text -> StoredValue.Text(v.value)
        is StoreStoredValue.Binary -> StoredValue.Bytes(v.value)
        is StoreStoredValue.IntVal -> StoredValue.IntValue(v.value)
        is StoreStoredValue.LongVal -> StoredValue.LongValue(v.value)
        is StoreStoredValue.FloatVal -> StoredValue.FloatValue(v.value)
        is StoreStoredValue.DoubleVal -> StoredValue.DoubleValue(v.value)
    }

    private fun indexOptions(o: StoreIndexOptions): IndexOptions = when (o) {
        StoreIndexOptions.NONE -> IndexOptions.None
        StoreIndexOptions.DOCS -> IndexOptions.Docs
        StoreIndexOptions.DOCS_AND_FREQS -> IndexOptions.DocsAndFreqs
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS -> IndexOptions.DocsAndFreqsAndPositions
        StoreIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS -> IndexOptions.DocsAndFreqsAndPositionsAndOffsets
    }

    private fun invert(map: MutableMap<String, InvertState>, name: String, options: IndexOptions, omitNorms: Boolean): InvertState {
        val state = map.getOrPut(name) { InvertState(options, omitNorms) }
        require(state.indexOptions == options) { "cannot change field \"$name\" from index options=${state.indexOptions} to inconsistent index options=$options" }
        return state
    }

    private inner class InvertState(val indexOptions: IndexOptions, val omitNorms: Boolean) {
        val tokens = ArrayList<TokenOccurrence>()
        private var first = true
        private var position = -1
        private var offset = 0

        fun addText(field: String, text: String) = addTokens(field, analyzer.tokenize(field, text), text.length)

        /** Adds one field value's [analyzed] tokens; [finalOffset] is the value's end offset, as a token stream's `end()` sets it. */
        fun addTokens(field: String, analyzed: List<com.oddlyclever.kucene.Token>, finalOffset: Int = analyzed.maxOfOrNull { it.endOffset } ?: 0) {
            if (!first) {
                position += analyzer.getPositionIncrementGap(field)
                offset += analyzer.getOffsetGap(field)
            }
            val base = position + 1
            for (t in analyzed) {
                tokens += TokenOccurrence(t.term.encodeToByteArray(), base + t.position, offset + t.startOffset, offset + t.endOffset)
                position = base + t.position
            }
            offset += finalOffset
            first = false
        }

        /** Adds a non-tokenized value as one term of [term] bytes spanning [length] characters. */
        fun addKeyword(field: String, term: ByteArray, length: Int = term.size) {
            if (!first) {
                position += analyzer.getPositionIncrementGap(field)
                offset += analyzer.getOffsetGap(field)
            }
            position++
            tokens += TokenOccurrence(term, position, offset, offset + length)
            offset += length
            first = false
        }
    }

    private fun similarity(kind: VectorSimilarityKind): VectorSimilarityFunction = when (kind) {
        VectorSimilarityKind.EUCLIDEAN -> VectorSimilarityFunction.Euclidean
        VectorSimilarityKind.DOT_PRODUCT -> VectorSimilarityFunction.DotProduct
        VectorSimilarityKind.COSINE -> VectorSimilarityFunction.Cosine
        VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> VectorSimilarityFunction.MaximumInnerProduct
    }
}
