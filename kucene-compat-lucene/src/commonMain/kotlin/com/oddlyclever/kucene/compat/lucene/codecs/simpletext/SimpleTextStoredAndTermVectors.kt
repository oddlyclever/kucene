package com.oddlyclever.kucene.compat.lucene.codecs.simpletext

import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.compat.lucene.codecs.StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.StoredFieldsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.TermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.TermVectorsWriter
import com.oddlyclever.kucene.store.BufferedChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFieldEntry
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum

/**
 * Plain-text `.fld` stored-fields format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextStoredFieldsFormat`.
 */
public open class SimpleTextStoredFieldsFormat : StoredFieldsFormat() {
    override fun fieldsReader(
        directory: Directory,
        si: SegmentInfo,
        fn: FieldInfos,
        context: IOContext,
    ): StoredFields = SimpleTextStoredFieldsReader(directory, si, fn, context)

    override fun fieldsWriter(
        directory: Directory,
        si: SegmentInfo,
        context: IOContext,
    ): StoredFieldsWriter = SimpleTextStoredFieldsWriter(directory, si.name, context)
}

/**
 * Streaming writer encoding stored fields in `.fld` plain text, matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextStoredFieldsWriter`.
 */
public open class SimpleTextStoredFieldsWriter(
    directory: Directory,
    segment: String,
    context: IOContext,
) : StoredFieldsWriter() {
    private var out: IndexOutput? = directory.createOutput(
        IndexFileNames.segmentFileName(segment, "", FIELDS_EXTENSION),
        context,
    )
    private var numDocsWritten: Int = 0

    override fun startDocument() {
        val output = checkNotNull(out)
        SimpleTextUtil.writeLine(output, DOC, numDocsWritten.toString())
        numDocsWritten++
    }

    override fun writeField(info: FieldInfo, value: StoredValue) {
        val output = checkNotNull(out)
        SimpleTextUtil.writeLine(output, FIELD, info.number.toString())
        SimpleTextUtil.writeLine(output, NAME, info.name)
        when (value) {
            is StoredValue.Text -> {
                SimpleTextUtil.writeLine(output, TYPE, TYPE_STRING_STR)
                SimpleTextUtil.writeLine(output, VALUE, value.value)
            }
            is StoredValue.Binary -> {
                SimpleTextUtil.writeLine(output, TYPE, TYPE_BINARY_STR)
                SimpleTextUtil.writeLine(output, VALUE, value.value)
            }
            is StoredValue.IntVal -> {
                SimpleTextUtil.writeLine(output, TYPE, TYPE_INT_STR)
                SimpleTextUtil.writeLine(output, VALUE, value.value.toString())
            }
            is StoredValue.LongVal -> {
                SimpleTextUtil.writeLine(output, TYPE, TYPE_LONG_STR)
                SimpleTextUtil.writeLine(output, VALUE, value.value.toString())
            }
            is StoredValue.FloatVal -> {
                SimpleTextUtil.writeLine(output, TYPE, TYPE_FLOAT_STR)
                SimpleTextUtil.writeLine(output, VALUE, value.value.toString())
            }
            is StoredValue.DoubleVal -> {
                SimpleTextUtil.writeLine(output, TYPE, TYPE_DOUBLE_STR)
                SimpleTextUtil.writeLine(output, VALUE, value.value.toString())
            }
        }
    }

    override fun finish(numDocs: Int) {
        val output = checkNotNull(out)
        if (numDocsWritten != numDocs) {
            throw CorruptIndexException(
                "Stored fields docCount mismatch: expected $numDocs, wrote $numDocsWritten",
            )
        }
        SimpleTextUtil.write(output, END)
        SimpleTextUtil.writeNewline(output)
        SimpleTextUtil.writeChecksum(output)
    }

    override fun ramBytesUsed(): Long = 0L

    override fun close() {
        val output = out ?: return
        out = null
        output.close()
    }

    internal companion object {
        const val FIELDS_EXTENSION: String = "fld"
        const val TYPE_STRING_STR: String = "string"
        const val TYPE_BINARY_STR: String = "binary"
        const val TYPE_INT_STR: String = "int"
        const val TYPE_LONG_STR: String = "long"
        const val TYPE_FLOAT_STR: String = "float"
        const val TYPE_DOUBLE_STR: String = "double"

        val TYPE_STRING = TYPE_STRING_STR.encodeToByteArray()
        val TYPE_BINARY = TYPE_BINARY_STR.encodeToByteArray()
        val TYPE_INT = TYPE_INT_STR.encodeToByteArray()
        val TYPE_LONG = TYPE_LONG_STR.encodeToByteArray()
        val TYPE_FLOAT = TYPE_FLOAT_STR.encodeToByteArray()
        val TYPE_DOUBLE = TYPE_DOUBLE_STR.encodeToByteArray()

        val END = "END".encodeToByteArray()
        val DOC = "doc ".encodeToByteArray()
        val FIELD = "  field ".encodeToByteArray()
        val NAME = "    name ".encodeToByteArray()
        val TYPE = "    type ".encodeToByteArray()
        val VALUE = "    value ".encodeToByteArray()
    }
}

/**
 * Random-access reader decoding `.fld` plain-text stored fields, matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextStoredFieldsReader`.
 */
public open class SimpleTextStoredFieldsReader private constructor(
    private val offsets: LongArray,
    private var input: IndexInput?,
    private val fieldInfos: FieldInfos,
) : StoredFields, AutoCloseable {
    public constructor(
        directory: Directory,
        si: SegmentInfo,
        fn: FieldInfos,
        context: IOContext,
    ) : this(
        offsets = LongArray(si.maxDoc),
        input = directory.openInput(
            IndexFileNames.segmentFileName(si.name, "", SimpleTextStoredFieldsWriter.FIELDS_EXTENSION),
            context,
        ),
        fieldInfos = fn,
    ) {
        try {
            readIndex()
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    private fun readIndex() {
        val inp = checkNotNull(input)
        val checksumIn = BufferedChecksumIndexInput(inp)
        var upto = 0
        while (true) {
            val line = SimpleTextUtil.readLine(checksumIn)
            if (SimpleTextUtil.contentEquals(line, SimpleTextStoredFieldsWriter.END)) {
                SimpleTextUtil.checkFooter(checksumIn)
                break
            }
            if (SimpleTextUtil.startsWith(line, SimpleTextStoredFieldsWriter.DOC)) {
                if (upto < offsets.size) {
                    offsets[upto] = checksumIn.filePointer
                }
                upto++
            }
        }
        if (upto != offsets.size) {
            throw CorruptIndexException("Expected ${offsets.size} stored documents, found $upto")
        }
    }

    override fun document(docId: Int): StoredDocument {
        val entries = ArrayList<StoredFieldEntry>()
        document(
            docId,
            object : StoredFieldVisitor() {
                override fun needsField(fieldInfo: FieldInfo): Status = Status.YES
                override fun stringField(fieldInfo: FieldInfo, value: String) {
                    entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.Text(value)))
                }
                override fun binaryField(fieldInfo: FieldInfo, value: ByteArray) {
                    entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.Binary(value)))
                }
                override fun intField(fieldInfo: FieldInfo, value: Int) {
                    entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.IntVal(value)))
                }
                override fun longField(fieldInfo: FieldInfo, value: Long) {
                    entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.LongVal(value)))
                }
                override fun floatField(fieldInfo: FieldInfo, value: Float) {
                    entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.FloatVal(value)))
                }
                override fun doubleField(fieldInfo: FieldInfo, value: Double) {
                    entries.add(StoredFieldEntry(fieldInfo.name, StoredValue.DoubleVal(value)))
                }
            },
        )
        return StoredDocument(entries)
    }

    override fun document(docId: Int, visitor: StoredFieldVisitor) {
        val inp = checkNotNull(input) { "SimpleTextStoredFieldsReader is closed" }
        require(docId in offsets.indices) { "docId=$docId out of bounds 0..<${offsets.size}" }
        inp.seek(offsets[docId])
        while (true) {
            val line = SimpleTextUtil.readLine(inp)
            if (!SimpleTextUtil.startsWith(line, SimpleTextStoredFieldsWriter.FIELD)) break
            val fieldNumber = SimpleTextUtil.stripPrefixString(line, SimpleTextStoredFieldsWriter.FIELD).toInt()
            val name = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextStoredFieldsWriter.NAME)
            val fieldInfo = fieldInfos.fieldInfo(fieldNumber) ?: FieldInfo(name, fieldNumber)
            val typeLine = SimpleTextUtil.readLine(inp)
            SimpleTextUtil.requirePrefix(typeLine, SimpleTextStoredFieldsWriter.TYPE)

            when (visitor.needsField(fieldInfo)) {
                StoredFieldVisitor.Status.YES -> {
                    val valueLine = SimpleTextUtil.readLine(inp)
                    val off = SimpleTextStoredFieldsWriter.TYPE.size
                    when {
                        SimpleTextUtil.equalsAt(SimpleTextStoredFieldsWriter.TYPE_STRING, typeLine, off) ->
                            visitor.stringField(fieldInfo, SimpleTextUtil.stripPrefixString(valueLine, SimpleTextStoredFieldsWriter.VALUE))
                        SimpleTextUtil.equalsAt(SimpleTextStoredFieldsWriter.TYPE_BINARY, typeLine, off) ->
                            visitor.binaryField(fieldInfo, SimpleTextUtil.stripPrefixBytes(valueLine, SimpleTextStoredFieldsWriter.VALUE))
                        SimpleTextUtil.equalsAt(SimpleTextStoredFieldsWriter.TYPE_INT, typeLine, off) ->
                            visitor.intField(fieldInfo, SimpleTextUtil.stripPrefixString(valueLine, SimpleTextStoredFieldsWriter.VALUE).toInt())
                        SimpleTextUtil.equalsAt(SimpleTextStoredFieldsWriter.TYPE_LONG, typeLine, off) ->
                            visitor.longField(fieldInfo, SimpleTextUtil.stripPrefixString(valueLine, SimpleTextStoredFieldsWriter.VALUE).toLong())
                        SimpleTextUtil.equalsAt(SimpleTextStoredFieldsWriter.TYPE_FLOAT, typeLine, off) ->
                            visitor.floatField(fieldInfo, SimpleTextUtil.stripPrefixString(valueLine, SimpleTextStoredFieldsWriter.VALUE).toFloat())
                        SimpleTextUtil.equalsAt(SimpleTextStoredFieldsWriter.TYPE_DOUBLE, typeLine, off) ->
                            visitor.doubleField(fieldInfo, SimpleTextUtil.stripPrefixString(valueLine, SimpleTextStoredFieldsWriter.VALUE).toDouble())
                        else -> throw CorruptIndexException("Unknown stored field type: ${typeLine.decodeToString()}")
                    }
                }
                StoredFieldVisitor.Status.NO -> {
                    SimpleTextUtil.requirePrefix(SimpleTextUtil.readLine(inp), SimpleTextStoredFieldsWriter.VALUE)
                }
                StoredFieldVisitor.Status.STOP -> return
            }
        }
    }

    /** Verifies checksum integrity of the `.fld` stream. */
    public open fun checkIntegrity() {
        val inp = checkNotNull(input) { "SimpleTextStoredFieldsReader is closed" }
        inp.clone().use { clone ->
            clone.seek(0L)
            val checksumIn = BufferedChecksumIndexInput(clone)
            while (true) {
                val line = SimpleTextUtil.readLine(checksumIn)
                if (SimpleTextUtil.contentEquals(line, SimpleTextStoredFieldsWriter.END)) {
                    SimpleTextUtil.checkFooter(checksumIn)
                    break
                }
            }
        }
    }

    /** Returns an independent clone sharing the indexed document offset table. */
    public open fun clone(): SimpleTextStoredFieldsReader {
        val inp = checkNotNull(input) { "SimpleTextStoredFieldsReader is closed" }
        return SimpleTextStoredFieldsReader(offsets, inp.clone(), fieldInfos)
    }

    override fun close() {
        val inp = input ?: return
        input = null
        inp.close()
    }
}

/**
 * Plain-text `.tvc` term-vectors format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextTermVectorsFormat`.
 */
public open class SimpleTextTermVectorsFormat : TermVectorsFormat() {
    override fun vectorsReader(
        directory: Directory,
        segmentInfo: SegmentInfo,
        fieldInfos: FieldInfos,
        context: IOContext,
    ): TermVectors = SimpleTextTermVectorsReader(directory, segmentInfo, context)

    override fun vectorsWriter(
        directory: Directory,
        segmentInfo: SegmentInfo,
        context: IOContext,
    ): TermVectorsWriter = SimpleTextTermVectorsWriter(directory, segmentInfo.name, context)
}

/**
 * Streaming writer encoding per-document term vectors in `.tvc` plain text, matching Apache
 * Lucene's `org.apache.lucene.codecs.simpletext.SimpleTextTermVectorsWriter`.
 */
public open class SimpleTextTermVectorsWriter(
    directory: Directory,
    segment: String,
    context: IOContext,
) : TermVectorsWriter() {
    private var out: IndexOutput? = directory.createOutput(
        IndexFileNames.segmentFileName(segment, "", VECTORS_EXTENSION),
        context,
    )
    private var numDocsWritten: Int = 0
    private var positions: Boolean = false
    private var offsets: Boolean = false
    private var payloads: Boolean = false

    override fun startDocument(numVectorFields: Int) {
        val output = checkNotNull(out)
        SimpleTextUtil.writeLine(output, DOC, numDocsWritten.toString())
        SimpleTextUtil.writeLine(output, NUMFIELDS, numVectorFields.toString())
        numDocsWritten++
    }

    override fun startField(
        info: FieldInfo,
        numTerms: Int,
        positions: Boolean,
        offsets: Boolean,
        payloads: Boolean,
    ) {
        val output = checkNotNull(out)
        SimpleTextUtil.writeLine(output, FIELD, info.number.toString())
        SimpleTextUtil.writeLine(output, FIELDNAME, info.name)
        SimpleTextUtil.writeLine(output, FIELDPOSITIONS, positions.toString())
        SimpleTextUtil.writeLine(output, FIELDOFFSETS, offsets.toString())
        SimpleTextUtil.writeLine(output, FIELDPAYLOADS, payloads.toString())
        SimpleTextUtil.writeLine(output, FIELDTERMCOUNT, numTerms.toString())
        this.positions = positions
        this.offsets = offsets
        this.payloads = payloads
    }

    override fun startTerm(term: ByteArray, freq: Int) {
        val output = checkNotNull(out)
        SimpleTextUtil.writeLine(output, TERMTEXT, term)
        SimpleTextUtil.writeLine(output, TERMFREQ, freq.toString())
    }

    override fun addPosition(
        position: Int,
        startOffset: Int,
        endOffset: Int,
        payload: ByteArray?,
    ) {
        val output = checkNotNull(out)
        if (positions) {
            SimpleTextUtil.writeLine(output, POSITION, position.toString())
            if (payloads) {
                SimpleTextUtil.write(output, PAYLOAD)
                if (payload != null && payload.isNotEmpty()) {
                    SimpleTextUtil.write(output, payload)
                }
                SimpleTextUtil.writeNewline(output)
            }
        }
        if (offsets) {
            SimpleTextUtil.writeLine(output, STARTOFFSET, startOffset.toString())
            SimpleTextUtil.writeLine(output, ENDOFFSET, endOffset.toString())
        }
    }

    override fun finish(numDocs: Int) {
        val output = checkNotNull(out)
        if (numDocsWritten != numDocs) {
            throw CorruptIndexException(
                "Term vectors docCount mismatch: expected $numDocs, wrote $numDocsWritten",
            )
        }
        SimpleTextUtil.write(output, END)
        SimpleTextUtil.writeNewline(output)
        SimpleTextUtil.writeChecksum(output)
    }

    override fun ramBytesUsed(): Long = 0L

    override fun close() {
        val output = out ?: return
        out = null
        output.close()
    }

    internal companion object {
        const val VECTORS_EXTENSION: String = "tvc"
        val END = "END".encodeToByteArray()
        val DOC = "doc ".encodeToByteArray()
        val NUMFIELDS = "  numfields ".encodeToByteArray()
        val FIELD = "  field ".encodeToByteArray()
        val FIELDNAME = "    name ".encodeToByteArray()
        val FIELDPOSITIONS = "    positions ".encodeToByteArray()
        val FIELDOFFSETS = "    offsets   ".encodeToByteArray()
        val FIELDPAYLOADS = "    payloads  ".encodeToByteArray()
        val FIELDTERMCOUNT = "    numterms ".encodeToByteArray()
        val TERMTEXT = "    term ".encodeToByteArray()
        val TERMFREQ = "      freq ".encodeToByteArray()
        val POSITION = "      position ".encodeToByteArray()
        val PAYLOAD = "        payload ".encodeToByteArray()
        val STARTOFFSET = "        startoffset ".encodeToByteArray()
        val ENDOFFSET = "        endoffset ".encodeToByteArray()
    }
}

/**
 * Random-access reader decoding `.tvc` plain-text term vectors, matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextTermVectorsReader`.
 */
public open class SimpleTextTermVectorsReader private constructor(
    private val offsets: LongArray,
    private var input: IndexInput?,
) : TermVectors, AutoCloseable {
    public constructor(
        directory: Directory,
        si: SegmentInfo,
        context: IOContext,
    ) : this(
        offsets = LongArray(si.maxDoc),
        input = directory.openInput(
            IndexFileNames.segmentFileName(si.name, "", SimpleTextTermVectorsWriter.VECTORS_EXTENSION),
            context,
        ),
    ) {
        try {
            readIndex()
        } catch (t: Throwable) {
            close()
            throw t
        }
    }

    private fun readIndex() {
        val inp = checkNotNull(input)
        val checksumIn = BufferedChecksumIndexInput(inp)
        var upto = 0
        while (true) {
            val line = SimpleTextUtil.readLine(checksumIn)
            if (SimpleTextUtil.contentEquals(line, SimpleTextTermVectorsWriter.END)) {
                SimpleTextUtil.checkFooter(checksumIn)
                break
            }
            if (SimpleTextUtil.startsWith(line, SimpleTextTermVectorsWriter.DOC)) {
                if (upto < offsets.size) {
                    offsets[upto] = checksumIn.filePointer
                }
                upto++
            }
        }
        if (upto != offsets.size) {
            throw CorruptIndexException("Expected ${offsets.size} term-vector documents, found $upto")
        }
    }

    override fun get(docId: Int): Map<String, Terms>? {
        val inp = checkNotNull(input) { "SimpleTextTermVectorsReader is closed" }
        require(docId in offsets.indices) { "docId=$docId out of bounds 0..<${offsets.size}" }
        inp.seek(offsets[docId])
        val numFields = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.NUMFIELDS).toInt()
        if (numFields == 0) return null

        val result = LinkedHashMap<String, Terms>(numFields)
        for (i in 0 until numFields) {
            SimpleTextUtil.requirePrefix(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.FIELD)
            val fieldName = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.FIELDNAME)
            val hasPos = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.FIELDPOSITIONS).toBooleanStrict()
            val hasOff = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.FIELDOFFSETS).toBooleanStrict()
            val hasPay = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.FIELDPAYLOADS).toBooleanStrict()
            val termCount = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.FIELDTERMCOUNT).toInt()

            val entries = ArrayList<TvTerm>(termCount)
            for (j in 0 until termCount) {
                val termBytes = SimpleTextUtil.stripPrefixBytes(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.TERMTEXT)
                val freq = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.TERMFREQ).toInt()
                val posArr = if (hasPos) IntArray(freq) else null
                val startArr = if (hasOff) IntArray(freq) else null
                val endArr = if (hasOff) IntArray(freq) else null
                val payloadList = if (hasPos && hasPay) ArrayList<ByteArray?>(freq) else null
                if (hasPos || hasOff) {
                    for (k in 0 until freq) {
                        if (hasPos) {
                            posArr!![k] = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.POSITION).toInt()
                            if (hasPay) {
                                val payBytes = SimpleTextUtil.stripPrefixBytes(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.PAYLOAD)
                                payloadList!!.add(if (payBytes.isEmpty()) null else payBytes)
                            }
                        }
                        if (hasOff) {
                            startArr!![k] = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.STARTOFFSET).toInt()
                            endArr!![k] = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextTermVectorsWriter.ENDOFFSET).toInt()
                        }
                    }
                }
                entries.add(TvTerm(termBytes, termBytes.decodeToString(), freq, posArr, startArr, endArr, payloadList))
            }
            entries.sortWith { a, b -> TrieWriter.compareUnsigned(a.termBytes, b.termBytes) }
            result[fieldName] = TvTerms(entries, hasPos, hasOff, hasPay)
        }
        return result
    }

    /** Verifies checksum integrity of the `.tvc` stream. */
    public open fun checkIntegrity() {
        val inp = checkNotNull(input) { "SimpleTextTermVectorsReader is closed" }
        inp.clone().use { clone ->
            clone.seek(0L)
            val checksumIn = BufferedChecksumIndexInput(clone)
            while (true) {
                val line = SimpleTextUtil.readLine(checksumIn)
                if (SimpleTextUtil.contentEquals(line, SimpleTextTermVectorsWriter.END)) {
                    SimpleTextUtil.checkFooter(checksumIn)
                    break
                }
            }
        }
    }

    /** Returns an independent clone sharing the indexed document offset table. */
    public open fun clone(): SimpleTextTermVectorsReader {
        val inp = checkNotNull(input) { "SimpleTextTermVectorsReader is closed" }
        return SimpleTextTermVectorsReader(offsets, inp.clone())
    }

    override fun close() {
        val inp = input ?: return
        input = null
        inp.close()
    }

    private class TvTerm(
        val termBytes: ByteArray,
        val termText: String,
        val freq: Int,
        val positions: IntArray?,
        val startOffsets: IntArray?,
        val endOffsets: IntArray?,
        val payloads: List<ByteArray?>?,
    )

    private class TvTerms(
        private val terms: List<TvTerm>,
        private val hasPos: Boolean,
        private val hasOff: Boolean,
        private val hasPay: Boolean,
    ) : Terms() {
        private val sumTtf: Long = terms.sumOf { it.freq.toLong() }

        override fun size(): Long = terms.size.toLong()
        override fun docCount(): Int = if (terms.isEmpty()) 0 else 1
        override fun sumTotalTermFreq(): Long = sumTtf
        override fun hasFreqs(): Boolean = true
        override fun hasPositions(): Boolean = hasPos
        override fun hasOffsets(): Boolean = hasOff
        override fun hasPayloads(): Boolean = hasPay

        override fun iterator(): TermsEnum = object : TermsEnum() {
            private var idx = -1

            override fun next(): String? {
                idx++
                return if (idx < terms.size) terms[idx].termText else null
            }

            override fun seekCeil(term: String): SeekStatus {
                val target = term.encodeToByteArray()
                var lo = 0
                var hi = terms.size - 1
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    val cmp = TrieWriter.compareUnsigned(terms[mid].termBytes, target)
                    when {
                        cmp < 0 -> lo = mid + 1
                        cmp > 0 -> hi = mid - 1
                        else -> {
                            idx = mid
                            return SeekStatus.FOUND
                        }
                    }
                }
                idx = lo
                return if (lo >= terms.size) SeekStatus.END else SeekStatus.NOT_FOUND
            }

            override fun term(): String = terms[idx].termText
            override fun termBytes(): ByteArray = terms[idx].termBytes.copyOf()
            override fun docFreq(): Int = 1
            override fun totalTermFreq(): Long = terms[idx].freq.toLong()

            override fun postings(flags: Int): PostingsEnum {
                val t = terms[idx]
                return object : PostingsEnum() {
                    private var doc = -1
                    private var posIdx = -1

                    override fun docID(): Int = doc
                    override fun cost(): Long = 1L
                    override fun nextDoc(): Int = if (doc < 0) 0.also { doc = 0 } else NO_MORE_DOCS.also { doc = NO_MORE_DOCS }
                    override fun advance(target: Int): Int = if (doc < target && target <= 0) 0.also { doc = 0 } else NO_MORE_DOCS.also { doc = NO_MORE_DOCS }
                    override fun freq(): Int = t.freq

                    override fun nextPosition(): Int {
                        if (!hasPos && !hasOff) return -1
                        posIdx++
                        return t.positions?.get(posIdx) ?: -1
                    }

                    override fun startOffset(): Int = t.startOffsets?.get(posIdx) ?: -1
                    override fun endOffset(): Int = t.endOffsets?.get(posIdx) ?: -1
                    override fun payload(): ByteArray? = t.payloads?.get(posIdx)?.copyOf()
                }
            }
        }
    }
}
