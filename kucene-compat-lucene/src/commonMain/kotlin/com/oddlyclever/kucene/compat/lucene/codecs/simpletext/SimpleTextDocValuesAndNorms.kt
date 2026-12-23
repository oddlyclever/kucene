package com.oddlyclever.kucene.compat.lucene.codecs.simpletext

import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.compat.lucene.codecs.DocValuesConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.DocValuesFormat
import com.oddlyclever.kucene.compat.lucene.codecs.DocValuesProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues

internal class SimpleTextDocValuesFormat : DocValuesFormat("SimpleText") {
    override fun fieldsConsumer(state: SegmentWriteState): DocValuesConsumer =
        SimpleTextDocValuesWriter(state, DOC_VALUES_EXTENSION)

    override fun fieldsProducer(state: SegmentReadState): DocValuesProducer =
        SimpleTextDocValuesReader(state, DOC_VALUES_EXTENSION)

    companion object {
        const val DOC_VALUES_EXTENSION: String = "dat"
    }
}

internal class SimpleTextDocValuesWriter(
    state: SegmentWriteState,
    ext: String,
) : DocValuesConsumer() {
    private var data: IndexOutput? = state.directory.createOutput(
        IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, ext),
        state.context,
    )
    private val numDocs: Int = state.segmentInfo.maxDoc
    private val fieldsSeen = LinkedHashSet<String>()

    data class SkipInterval(
        val minDocID: Int,
        val maxDocID: Int,
        val minValue: Long,
        val maxValue: Long,
        val docCount: Int,
    )

    private fun checkFieldOnce(field: FieldInfo) {
        require(fieldsSeen.add(field.name)) { "Field '${field.name}' was added more than once during flush" }
    }

    override fun addNumericField(field: FieldInfo, valuesProducer: DocValuesProducer) {
        checkFieldOnce(field)
        val out = checkNotNull(data)
        writeFieldEntry(out, field, DocValuesType.NUMERIC)

        var minValue = Long.MAX_VALUE
        var maxValue = Long.MIN_VALUE
        var docCount = 0
        val intervals = ArrayList<SkipInterval>()
        var intervalCount = 0
        var intervalMinDoc = -1
        var intervalMaxDoc = -1
        var intervalMinVal = Long.MAX_VALUE
        var intervalMaxVal = Long.MIN_VALUE

        val firstPass = valuesProducer.getNumeric(field)
        if (firstPass != null) {
            while (true) {
                val doc = firstPass.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                val v = firstPass.longValue()
                minValue = minOf(minValue, v)
                maxValue = maxOf(maxValue, v)
                docCount++
                if (intervalCount == 0) intervalMinDoc = doc
                intervalMaxDoc = doc
                intervalMinVal = minOf(intervalMinVal, v)
                intervalMaxVal = maxOf(intervalMaxVal, v)
                intervalCount++
                if (intervalCount == SKIP_INTERVAL_SIZE) {
                    intervals.add(SkipInterval(intervalMinDoc, intervalMaxDoc, intervalMinVal, intervalMaxVal, intervalCount))
                    intervalCount = 0
                    intervalMinVal = Long.MAX_VALUE
                    intervalMaxVal = Long.MIN_VALUE
                }
            }
        }
        if (intervalCount > 0) {
            intervals.add(SkipInterval(intervalMinDoc, intervalMaxDoc, intervalMinVal, intervalMaxVal, intervalCount))
        }

        SimpleTextUtil.writeLine(out, MINVALUE, minValue.toString())
        SimpleTextUtil.writeLine(out, MAXVALUE, maxValue.toString())
        SimpleTextUtil.writeLine(out, DOCCOUNT, docCount.toString())
        SimpleTextUtil.writeLine(out, MAXVALUECOUNT, (if (docCount == 0) 0 else 1).toString())

        if (docCount != numDocs) {
            minValue = minOf(minValue, 0L)
            maxValue = maxOf(maxValue, 0L)
        }
        SimpleTextUtil.writeLine(out, ORIGIN, minValue.toString())
        val width = SimpleTextUtil.unsignedDeltaWidth(minValue, maxValue)
        SimpleTextUtil.writeLine(out, PATTERN, "0".repeat(width))

        val values = valuesProducer.getNumeric(field)
        var curDoc = values?.nextDoc() ?: DocIdSetIterator.NO_MORE_DOCS
        for (doc in 0 until numDocs) {
            while (curDoc < doc) {
                curDoc = values!!.nextDoc()
            }
            val present = curDoc == doc
            val raw = if (present) values!!.longValue() else 0L
            SimpleTextUtil.write(out, SimpleTextUtil.formatUnsignedDelta(raw, minValue, width))
            SimpleTextUtil.writeNewline(out)
            SimpleTextUtil.write(out, if (present) "T" else "F")
            SimpleTextUtil.writeNewline(out)
        }
        writeSkipData(out, intervals)
    }

    override fun addBinaryField(field: FieldInfo, valuesProducer: DocValuesProducer) {
        checkFieldOnce(field)
        val out = checkNotNull(data)
        writeFieldEntry(out, field, DocValuesType.BINARY)
        doAddBinaryField(out, valuesProducer.getBinary(field), maxValueCountOverride = -1)
    }

    private fun doAddBinaryField(
        out: IndexOutput,
        binaryValues: BinaryDocValues?,
        maxValueCountOverride: Int,
    ) {
        val hexByDoc = HashMap<Int, String>()
        var docCount = 0
        var maxLength = 0
        if (binaryValues != null) {
            while (true) {
                val doc = binaryValues.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                val hex = SimpleTextUtil.bytesToHexString(binaryValues.binaryValue())
                hexByDoc[doc] = hex
                maxLength = maxOf(maxLength, hex.length)
                docCount++
            }
        }
        writeBinaryHeaderAndRows(out, hexByDoc, docCount, maxLength, maxValueCountOverride)
    }

    private fun writeBinaryHeaderAndRows(
        out: IndexOutput,
        hexByDoc: Map<Int, String>,
        docCount: Int,
        maxLength: Int,
        maxValueCountOverride: Int,
    ) {
        SimpleTextUtil.writeLine(out, DOCCOUNT, docCount.toString())
        val maxValCount = if (maxValueCountOverride == -1) (if (docCount == 0) 0 else 1) else maxValueCountOverride
        SimpleTextUtil.writeLine(out, MAXVALUECOUNT, maxValCount.toString())
        SimpleTextUtil.writeLine(out, MAXLENGTH, maxLength.toString())
        val lenWidth = maxLength.toLong().toString().length
        SimpleTextUtil.writeLine(out, PATTERN, "0".repeat(lenWidth))

        for (doc in 0 until numDocs) {
            val hex = hexByDoc[doc]
            val len = hex?.length ?: 0
            SimpleTextUtil.writeLine(out, LENGTH, len.toString().padStart(lenWidth, '0'))
            if (hex != null) {
                SimpleTextUtil.write(out, hex)
            }
            for (j in len until maxLength) {
                out.writeByte(' '.code.toByte())
            }
            SimpleTextUtil.writeNewline(out)
            SimpleTextUtil.write(out, if (hex == null) "F" else "T")
            SimpleTextUtil.writeNewline(out)
        }
    }

    override fun addSortedField(field: FieldInfo, valuesProducer: DocValuesProducer) {
        checkFieldOnce(field)
        val out = checkNotNull(data)
        writeFieldEntry(out, field, DocValuesType.SORTED)

        val sorted = valuesProducer.getSorted(field)
        val docStrings = HashMap<Int, String>()
        val distinctSet = HashMap<String, ByteArray>()
        if (sorted != null) {
            while (true) {
                val doc = sorted.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                val s = sorted.stringValue()
                docStrings[doc] = s
                if (!distinctSet.containsKey(s)) {
                    distinctSet[s] = s.encodeToByteArray()
                }
            }
        }
        val sortedDict = distinctSet.entries
            .map { it.key to it.value }
            .sortedWith { a, b -> TrieWriter.compareUnsigned(a.second, b.second) }
        val termToOrd = HashMap<String, Int>(sortedDict.size * 2)
        var maxLength = -1
        for (idx in sortedDict.indices) {
            termToOrd[sortedDict[idx].first] = idx
            maxLength = maxOf(maxLength, sortedDict[idx].second.size)
        }

        val docCount = docStrings.size
        val intervals = ArrayList<SkipInterval>()
        var intervalCount = 0
        var intervalMinDoc = -1
        var intervalMaxDoc = -1
        var intervalMinOrd = Long.MAX_VALUE
        var intervalMaxOrd = Long.MIN_VALUE
        for (doc in docStrings.keys.sorted()) {
            val ord = termToOrd.getValue(docStrings.getValue(doc)).toLong()
            if (intervalCount == 0) intervalMinDoc = doc
            intervalMaxDoc = doc
            intervalMinOrd = minOf(intervalMinOrd, ord)
            intervalMaxOrd = maxOf(intervalMaxOrd, ord)
            intervalCount++
            if (intervalCount == SKIP_INTERVAL_SIZE) {
                intervals.add(SkipInterval(intervalMinDoc, intervalMaxDoc, intervalMinOrd, intervalMaxOrd, intervalCount))
                intervalCount = 0
                intervalMinOrd = Long.MAX_VALUE
                intervalMaxOrd = Long.MIN_VALUE
            }
        }
        if (intervalCount > 0) {
            intervals.add(SkipInterval(intervalMinDoc, intervalMaxDoc, intervalMinOrd, intervalMaxOrd, intervalCount))
        }

        SimpleTextUtil.writeLine(out, DOCCOUNT, docCount.toString())
        SimpleTextUtil.writeLine(out, MAXVALUECOUNT, (if (docCount == 0) 0 else 1).toString())
        val valueCount = sortedDict.size
        SimpleTextUtil.writeLine(out, NUMVALUES, valueCount.toString())
        SimpleTextUtil.writeLine(out, MAXLENGTH, maxLength.toString())

        val lenWidth = maxLength.toString().length
        SimpleTextUtil.writeLine(out, PATTERN, "0".repeat(lenWidth))
        val ordWidth = (valueCount + 1L).toString().length
        SimpleTextUtil.writeLine(out, ORDPATTERN, "0".repeat(ordWidth))

        for ((_, bytes) in sortedDict) {
            SimpleTextUtil.writeLine(out, LENGTH, bytes.size.toString().padStart(lenWidth, '0'))
            out.writeBytes(bytes, 0, bytes.size)
            for (j in bytes.size until maxLength) {
                out.writeByte(' '.code.toByte())
            }
            SimpleTextUtil.writeNewline(out)
        }

        for (doc in 0 until numDocs) {
            val ord = docStrings[doc]?.let { termToOrd.getValue(it) } ?: -1
            SimpleTextUtil.write(out, (ord + 1L).toString().padStart(ordWidth, '0'))
            SimpleTextUtil.writeNewline(out)
        }
        writeSkipData(out, intervals)
    }

    override fun addSortedNumericField(field: FieldInfo, valuesProducer: DocValuesProducer) {
        checkFieldOnce(field)
        val out = checkNotNull(data)
        writeFieldEntry(out, field, DocValuesType.SORTED_NUMERIC)

        val sortedNum = valuesProducer.getSortedNumeric(field)
        var minValue = Long.MAX_VALUE
        var maxValue = Long.MIN_VALUE
        var maxValueCount = 0
        var docCount = 0
        val hexByDoc = HashMap<Int, String>()
        var maxLength = 0

        val intervals = ArrayList<SkipInterval>()
        var intervalCount = 0
        var intervalMinDoc = -1
        var intervalMaxDoc = -1
        var intervalMinVal = Long.MAX_VALUE
        var intervalMaxVal = Long.MIN_VALUE

        if (sortedNum != null) {
            while (true) {
                val doc = sortedNum.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                val vals = sortedNum.longValues()
                docCount++
                maxValueCount = maxOf(maxValueCount, vals.size)
                if (intervalCount == 0) intervalMinDoc = doc
                intervalMaxDoc = doc
                for (v in vals) {
                    minValue = minOf(minValue, v)
                    maxValue = maxOf(maxValue, v)
                    intervalMinVal = minOf(intervalMinVal, v)
                    intervalMaxVal = maxOf(intervalMaxVal, v)
                }
                intervalCount++
                if (intervalCount == SKIP_INTERVAL_SIZE) {
                    intervals.add(SkipInterval(intervalMinDoc, intervalMaxDoc, intervalMinVal, intervalMaxVal, intervalCount))
                    intervalCount = 0
                    intervalMinVal = Long.MAX_VALUE
                    intervalMaxVal = Long.MIN_VALUE
                }
                val csvBytes = vals.joinToString(",").encodeToByteArray()
                val hex = SimpleTextUtil.bytesToHexString(csvBytes)
                hexByDoc[doc] = hex
                maxLength = maxOf(maxLength, hex.length)
            }
        }
        if (intervalCount > 0) {
            intervals.add(SkipInterval(intervalMinDoc, intervalMaxDoc, intervalMinVal, intervalMaxVal, intervalCount))
        }

        SimpleTextUtil.writeLine(out, MINVALUE, minValue.toString())
        SimpleTextUtil.writeLine(out, MAXVALUE, maxValue.toString())
        writeBinaryHeaderAndRows(out, hexByDoc, docCount, maxLength, maxValueCount)
        writeSkipData(out, intervals)
    }

    override fun addSortedSetField(field: FieldInfo, valuesProducer: DocValuesProducer) {
        checkFieldOnce(field)
        val out = checkNotNull(data)
        writeFieldEntry(out, field, DocValuesType.SORTED_SET)

        val sortedSet = valuesProducer.getSortedSet(field)
        val docStrings = HashMap<Int, List<String>>()
        val distinctSet = HashMap<String, ByteArray>()
        var maxValueCount = 0
        if (sortedSet != null) {
            while (true) {
                val doc = sortedSet.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                val vals = sortedSet.stringValues()
                docStrings[doc] = vals
                maxValueCount = maxOf(maxValueCount, vals.size)
                for (s in vals) {
                    if (!distinctSet.containsKey(s)) {
                        distinctSet[s] = s.encodeToByteArray()
                    }
                }
            }
        }
        val sortedDict = distinctSet.entries
            .map { it.key to it.value }
            .sortedWith { a, b -> TrieWriter.compareUnsigned(a.second, b.second) }
        val termToOrd = HashMap<String, Int>(sortedDict.size * 2)
        var maxLength = 0
        for (idx in sortedDict.indices) {
            termToOrd[sortedDict[idx].first] = idx
            maxLength = maxOf(maxLength, sortedDict[idx].second.size)
        }

        val docCount = docStrings.size
        val intervals = ArrayList<SkipInterval>()
        var intervalCount = 0
        var intervalMinDoc = -1
        var intervalMaxDoc = -1
        var intervalMinOrd = Long.MAX_VALUE
        var intervalMaxOrd = Long.MIN_VALUE
        val docOrdCsv = HashMap<Int, String>(docStrings.size)
        var maxOrdListLength = 0
        for (doc in docStrings.keys.sorted()) {
            val ords = docStrings.getValue(doc).map { termToOrd.getValue(it) }
            if (intervalCount == 0) intervalMinDoc = doc
            intervalMaxDoc = doc
            for (o in ords) {
                intervalMinOrd = minOf(intervalMinOrd, o.toLong())
                intervalMaxOrd = maxOf(intervalMaxOrd, o.toLong())
            }
            intervalCount++
            if (intervalCount == SKIP_INTERVAL_SIZE) {
                intervals.add(SkipInterval(intervalMinDoc, intervalMaxDoc, intervalMinOrd, intervalMaxOrd, intervalCount))
                intervalCount = 0
                intervalMinOrd = Long.MAX_VALUE
                intervalMaxOrd = Long.MIN_VALUE
            }
            val csv = ords.joinToString(",")
            docOrdCsv[doc] = csv
            maxOrdListLength = maxOf(maxOrdListLength, csv.length)
        }
        if (intervalCount > 0) {
            intervals.add(SkipInterval(intervalMinDoc, intervalMaxDoc, intervalMinOrd, intervalMaxOrd, intervalCount))
        }

        SimpleTextUtil.writeLine(out, DOCCOUNT, docCount.toString())
        SimpleTextUtil.writeLine(out, MAXVALUECOUNT, maxValueCount.toString())
        val valueCount = sortedDict.size.toLong()
        SimpleTextUtil.writeLine(out, NUMVALUES, valueCount.toString())
        SimpleTextUtil.writeLine(out, MAXLENGTH, maxLength.toString())
        val lenWidth = maxLength.toString().length
        SimpleTextUtil.writeLine(out, PATTERN, "0".repeat(lenWidth))
        SimpleTextUtil.writeLine(out, ORDPATTERN, "X".repeat(maxOrdListLength))

        for ((_, bytes) in sortedDict) {
            SimpleTextUtil.writeLine(out, LENGTH, bytes.size.toString().padStart(lenWidth, '0'))
            out.writeBytes(bytes, 0, bytes.size)
            for (j in bytes.size until maxLength) {
                out.writeByte(' '.code.toByte())
            }
            SimpleTextUtil.writeNewline(out)
        }

        for (doc in 0 until numDocs) {
            val csv = docOrdCsv[doc] ?: ""
            SimpleTextUtil.write(out, csv)
            for (j in csv.length until maxOrdListLength) {
                out.writeByte(' '.code.toByte())
            }
            SimpleTextUtil.writeNewline(out)
        }
        writeSkipData(out, intervals)
    }

    private fun writeFieldEntry(out: IndexOutput, field: FieldInfo, type: DocValuesType) {
        SimpleTextUtil.writeLine(out, FIELD, field.name)
        SimpleTextUtil.writeLine(out, TYPE, type.name)
    }

    private fun writeSkipData(out: IndexOutput, intervals: List<SkipInterval>) {
        SimpleTextUtil.write(out, SKIP_DATA)
        SimpleTextUtil.writeNewline(out)
        for (interval in intervals) {
            SimpleTextUtil.write(out, SKIP_INTERVAL)
            SimpleTextUtil.writeNewline(out)
            SimpleTextUtil.writeLine(out, SKIP_MIN_DOC_ID, interval.minDocID.toString())
            SimpleTextUtil.writeLine(out, SKIP_MAX_DOC_ID, interval.maxDocID.toString())
            SimpleTextUtil.writeLine(out, SKIP_MIN_VALUE, interval.minValue.toString())
            SimpleTextUtil.writeLine(out, SKIP_MAX_VALUE, interval.maxValue.toString())
            SimpleTextUtil.writeLine(out, SKIP_DOC_COUNT, interval.docCount.toString())
        }
        SimpleTextUtil.write(out, SKIP_END)
        SimpleTextUtil.writeNewline(out)
    }

    override fun close() {
        val out = data ?: return
        data = null
        try {
            check(fieldsSeen.isNotEmpty()) { "At least one field must be written" }
            SimpleTextUtil.write(out, END)
            SimpleTextUtil.writeNewline(out)
            SimpleTextUtil.writeChecksum(out)
        } finally {
            out.close()
        }
    }

    companion object {
        const val SKIP_INTERVAL_SIZE: Int = 8
        val END = "END".encodeToByteArray()
        val FIELD = "field ".encodeToByteArray()
        val TYPE = "  type ".encodeToByteArray()
        val DOCCOUNT = "  doccount ".encodeToByteArray()
        val ORIGIN = "  origin ".encodeToByteArray()
        // Intentional: matches Apache Lucene 10.6.0's literal wire prefix typo in SimpleTextDocValuesWriter.MINVALUE — do not fix.
        val MINVALUE = "  minalue ".encodeToByteArray()
        val MAXVALUE = "  maxvalue ".encodeToByteArray()
        val MAXVALUECOUNT = "  maxvaluecount ".encodeToByteArray()
        val PATTERN = "  pattern ".encodeToByteArray()
        val LENGTH = "length ".encodeToByteArray()
        val MAXLENGTH = "  maxlength ".encodeToByteArray()
        val NUMVALUES = "  numvalues ".encodeToByteArray()
        val ORDPATTERN = "  ordpattern ".encodeToByteArray()
        val SKIP_DATA = "  skipdata".encodeToByteArray()
        val SKIP_INTERVAL = "    interval".encodeToByteArray()
        val SKIP_MIN_DOC_ID = "      minDocID ".encodeToByteArray()
        val SKIP_MAX_DOC_ID = "      maxDocID ".encodeToByteArray()
        val SKIP_MIN_VALUE = "      minValue ".encodeToByteArray()
        val SKIP_MAX_VALUE = "      maxValue ".encodeToByteArray()
        val SKIP_DOC_COUNT = "      docCount ".encodeToByteArray()
        val SKIP_END = "  skipend".encodeToByteArray()
    }
}

internal class SimpleTextDocValuesReader(
    state: SegmentReadState,
    ext: String,
) : DocValuesProducer() {
    private class OneField {
        var dvType: DocValuesType = DocValuesType.NONE
        var docCount: Int = 0
        var dataStartFilePointer: Long = 0L
        var pattern: String = ""
        var ordPattern: String = ""
        var maxLength: Int = 0
        var origin: Long = 0L
        var minValue: Long = 0L
        var maxValue: Long = 0L
        var maxValueCount: Int = 0
        var numValues: Long = 0L
    }

    private val maxDoc: Int = state.segmentInfo.maxDoc
    private val data: IndexInput = state.directory.openInput(
        IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, ext),
        state.context,
    )
    private val fields = LinkedHashMap<String, OneField>()

    init {
        try {
            while (true) {
                val line = SimpleTextUtil.readLine(data)
                if (SimpleTextUtil.contentEquals(line, SimpleTextDocValuesWriter.END)) break
                val fieldName = SimpleTextUtil.stripPrefixString(line, SimpleTextDocValuesWriter.FIELD)
                val f = OneField()
                fields[fieldName] = f
                val dvType = DocValuesType.valueOf(
                    SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.TYPE),
                )
                f.dvType = dvType

                if (dvType == DocValuesType.NUMERIC || dvType == DocValuesType.SORTED_NUMERIC) {
                    f.minValue = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.MINVALUE).toLong()
                    f.maxValue = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.MAXVALUE).toLong()
                }
                f.docCount = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.DOCCOUNT).toInt()
                var nextLine = SimpleTextUtil.readLine(data)
                if (SimpleTextUtil.startsWith(nextLine, SimpleTextDocValuesWriter.MAXVALUECOUNT)) {
                    f.maxValueCount = SimpleTextUtil.stripPrefixString(nextLine, SimpleTextDocValuesWriter.MAXVALUECOUNT).toInt()
                    nextLine = SimpleTextUtil.readLine(data)
                } else {
                    f.maxValueCount = if (f.docCount == 0) 0 else if (dvType == DocValuesType.NUMERIC || dvType == DocValuesType.SORTED) 1 else -1
                }

                when (dvType) {
                    DocValuesType.NUMERIC -> {
                        f.origin = SimpleTextUtil.stripPrefixString(nextLine, SimpleTextDocValuesWriter.ORIGIN).toLong()
                        f.pattern = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.PATTERN)
                        f.dataStartFilePointer = data.filePointer
                        data.seek(data.filePointer + (1L + f.pattern.length + 2L) * maxDoc.toLong())
                        skipPastSkipData()
                    }
                    DocValuesType.BINARY, DocValuesType.SORTED_NUMERIC -> {
                        f.maxLength = SimpleTextUtil.stripPrefixString(nextLine, SimpleTextDocValuesWriter.MAXLENGTH).toInt()
                        f.pattern = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.PATTERN)
                        f.dataStartFilePointer = data.filePointer
                        data.seek(data.filePointer + (9L + f.pattern.length + f.maxLength + 2L) * maxDoc.toLong())
                        if (dvType == DocValuesType.SORTED_NUMERIC) {
                            skipPastSkipData()
                        }
                    }
                    DocValuesType.SORTED, DocValuesType.SORTED_SET -> {
                        f.numValues = SimpleTextUtil.stripPrefixString(nextLine, SimpleTextDocValuesWriter.NUMVALUES).toLong()
                        f.maxLength = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.MAXLENGTH).toInt()
                        f.pattern = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.PATTERN)
                        f.ordPattern = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.ORDPATTERN)
                        f.dataStartFilePointer = data.filePointer
                        data.seek(
                            data.filePointer +
                                (9L + f.pattern.length + f.maxLength) * f.numValues +
                                (1L + f.ordPattern.length) * maxDoc.toLong(),
                        )
                        skipPastSkipData()
                    }
                    DocValuesType.NONE -> throw IllegalStateException("Unexpected NONE doc values type")
                }
            }
        } catch (t: Throwable) {
            data.close()
            throw t
        }
    }

    private fun skipPastSkipData() {
        SimpleTextUtil.requirePrefix(SimpleTextUtil.readLine(data), SimpleTextDocValuesWriter.SKIP_DATA)
        while (true) {
            val line = SimpleTextUtil.readLine(data)
            if (SimpleTextUtil.startsWith(line, SimpleTextDocValuesWriter.SKIP_END)) break
            SimpleTextUtil.requirePrefix(line, SimpleTextDocValuesWriter.SKIP_INTERVAL)
            SimpleTextUtil.readLine(data) // minDocID
            SimpleTextUtil.readLine(data) // maxDocID
            SimpleTextUtil.readLine(data) // minValue
            SimpleTextUtil.readLine(data) // maxValue
            SimpleTextUtil.readLine(data) // docCount
        }
    }

    override fun getNumeric(field: FieldInfo): NumericDocValues? {
        val f = fields[field.name] ?: return null
        val inp = data.clone()
        val rowStride = 1L + f.pattern.length + 2L
        return object : NumericDocValues() {
            private var doc = -1
            private var curVal = 0L

            override fun docID(): Int = doc
            override fun cost(): Long = maxDoc.toLong()
            override fun nextDoc(): Int = advance(doc + 1)

            override fun advance(target: Int): Int {
                for (i in maxOf(target, 0) until maxDoc) {
                    if (readAt(i)) {
                        doc = i
                        return i
                    }
                }
                doc = NO_MORE_DOCS
                return doc
            }

            override fun advanceExact(target: Int): Boolean {
                doc = target
                return readAt(target)
            }

            override fun longValue(): Long = curVal

            private fun readAt(target: Int): Boolean {
                inp.seek(f.dataStartFilePointer + rowStride * target.toLong())
                val deltaStr = SimpleTextUtil.readLine(inp).decodeToString()
                val marker = SimpleTextUtil.readLine(inp)
                val present = marker.isNotEmpty() && marker[0] == 'T'.code.toByte()
                if (present) {
                    curVal = SimpleTextUtil.parseUnsignedDelta(f.origin, deltaStr)
                }
                return present
            }
        }
    }

    override fun getBinary(field: FieldInfo): BinaryDocValues? {
        val f = fields[field.name] ?: return null
        val inp = data.clone()
        val rowStride = 9L + f.pattern.length + f.maxLength + 2L
        return object : BinaryDocValues() {
            private var doc = -1
            private var curVal: ByteArray = ByteArray(0)

            override fun docID(): Int = doc
            override fun cost(): Long = maxDoc.toLong()
            override fun nextDoc(): Int = advance(doc + 1)

            override fun advance(target: Int): Int {
                for (i in maxOf(target, 0) until maxDoc) {
                    if (readAt(i)) {
                        doc = i
                        return i
                    }
                }
                doc = NO_MORE_DOCS
                return doc
            }

            override fun advanceExact(target: Int): Boolean {
                doc = target
                return readAt(target)
            }

            override fun binaryValue(): ByteArray = curVal

            private fun readAt(target: Int): Boolean {
                inp.seek(f.dataStartFilePointer + rowStride * target.toLong())
                val lenLine = SimpleTextUtil.readLine(inp)
                val len = SimpleTextUtil.stripPrefixString(lenLine, SimpleTextDocValuesWriter.LENGTH).toInt()
                val rawHex = ByteArray(len)
                inp.readBytes(rawHex, 0, len)
                inp.seek(f.dataStartFilePointer + rowStride * target.toLong() + (9L + f.pattern.length + f.maxLength))
                val marker = SimpleTextUtil.readLine(inp)
                val present = marker.isNotEmpty() && marker[0] == 'T'.code.toByte()
                if (present) {
                    curVal = SimpleTextUtil.fromBytesRefString(rawHex.decodeToString())
                }
                return present
            }
        }
    }

    override fun getSorted(field: FieldInfo): SortedDocValues? {
        val f = fields[field.name] ?: return null
        val inp = data.clone()
        val dictStride = 9L + f.pattern.length + f.maxLength
        val ordSectionStart = f.dataStartFilePointer + f.numValues * dictStride
        val ordRowStride = 1L + f.ordPattern.length

        return object : SortedDocValues() {
            private var doc = -1
            private var curOrd = -1

            override fun docID(): Int = doc
            override fun cost(): Long = maxDoc.toLong()
            override fun nextDoc(): Int = advance(doc + 1)

            override fun advance(target: Int): Int {
                for (i in maxOf(target, 0) until maxDoc) {
                    inp.seek(ordSectionStart + ordRowStride * i.toLong())
                    val ord = SimpleTextUtil.readLine(inp).decodeToString().toInt() - 1
                    if (ord >= 0) {
                        curOrd = ord
                        doc = i
                        return i
                    }
                }
                doc = NO_MORE_DOCS
                return doc
            }

            override fun advanceExact(target: Int): Boolean {
                doc = target
                inp.seek(ordSectionStart + ordRowStride * target.toLong())
                curOrd = SimpleTextUtil.readLine(inp).decodeToString().toInt() - 1
                return curOrd >= 0
            }

            override fun stringValue(): String = lookupDictString(inp, f.dataStartFilePointer, dictStride, curOrd)

            override fun ordValue(): Int = curOrd

            override fun lookupOrd(ord: Int): ByteArray = lookupDictBytes(inp, f.dataStartFilePointer, dictStride, ord)

            override fun getValueCount(): Int = f.numValues.toInt()
        }
    }

    override fun getSortedNumeric(field: FieldInfo): SortedNumericDocValues? {
        val bin = getBinary(field) ?: return null
        return object : SortedNumericDocValues() {
            private var vals: LongArray = LongArray(0)

            override fun docID(): Int = bin.docID()
            override fun cost(): Long = bin.cost()
            override fun nextDoc(): Int = bin.nextDoc().also { decode() }
            override fun advance(target: Int): Int = bin.advance(target).also { decode() }
            override fun advanceExact(target: Int): Boolean = bin.advanceExact(target).also { if (it) decode() }
            override fun longValues(): LongArray = vals

            private fun decode() {
                if (bin.docID() == NO_MORE_DOCS) return
                val csv = bin.binaryValue().decodeToString()
                vals = if (csv.isEmpty()) LongArray(0) else csv.split(',').map { it.toLong() }.toLongArray()
            }
        }
    }

    override fun getSortedSet(field: FieldInfo): SortedSetDocValues? {
        val f = fields[field.name] ?: return null
        val inp = data.clone()
        val dictStride = 9L + f.pattern.length + f.maxLength
        val ordSectionStart = f.dataStartFilePointer + f.numValues * dictStride
        val ordRowStride = 1L + f.ordPattern.length

        return object : SortedSetDocValues() {
            private var doc = -1
            private var curOrds: IntArray = IntArray(0)

            override fun docID(): Int = doc
            override fun cost(): Long = maxDoc.toLong()
            override fun nextDoc(): Int = advance(doc + 1)

            override fun advance(target: Int): Int {
                for (i in maxOf(target, 0) until maxDoc) {
                    if (readOrds(i)) {
                        doc = i
                        return i
                    }
                }
                doc = NO_MORE_DOCS
                return doc
            }

            override fun advanceExact(target: Int): Boolean {
                doc = target
                return readOrds(target)
            }

            override fun stringValues(): List<String> =
                curOrds.map { lookupDictString(inp, f.dataStartFilePointer, dictStride, it) }

            private var nextIndex = 0

            override fun docValueCount(): Int = curOrds.size

            override fun nextOrd(): Long = curOrds[nextIndex++].toLong()

            override fun lookupOrd(ord: Long): ByteArray = lookupDictBytes(inp, f.dataStartFilePointer, dictStride, ord.toInt())

            override fun getValueCount(): Long = f.numValues.toLong()

            private fun readOrds(target: Int): Boolean {
                inp.seek(ordSectionStart + ordRowStride * target.toLong())
                val raw = SimpleTextUtil.readLine(inp).decodeToString().trim()
                if (raw.isEmpty()) {
                    curOrds = IntArray(0)
                    return false
                }
                curOrds = raw.split(',').map { it.toInt() }.toIntArray()
                nextIndex = 0
                return curOrds.isNotEmpty()
            }
        }
    }

    private fun lookupDictBytes(inp: IndexInput, basePtr: Long, dictStride: Long, ord: Int): ByteArray {
        inp.seek(basePtr + dictStride * ord.toLong())
        val len = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextDocValuesWriter.LENGTH).toInt()
        val bytes = ByteArray(len)
        inp.readBytes(bytes, 0, len)
        return bytes
    }

    private fun lookupDictString(inp: IndexInput, basePtr: Long, dictStride: Long, ord: Int): String {
        inp.seek(basePtr + dictStride * ord.toLong())
        val len = SimpleTextUtil.stripPrefixString(SimpleTextUtil.readLine(inp), SimpleTextDocValuesWriter.LENGTH).toInt()
        val bytes = ByteArray(len)
        inp.readBytes(bytes, 0, len)
        return bytes.decodeToString()
    }

    override fun checkIntegrity() {
        SimpleTextUtil.checkFooterAtEnd(data)
    }

    override fun close() {
        data.close()
    }
}

/**
 * Plain-text `.len` document norms format matching Apache Lucene's
 * `org.apache.lucene.codecs.simpletext.SimpleTextNormsFormat`.
 */
public open class SimpleTextNormsFormat : NormsFormat() {
    override fun normsConsumer(state: SegmentWriteState): NormsConsumer = SimpleTextNormsConsumer(state)
    override fun normsProducer(state: SegmentReadState): NormsProducer = SimpleTextNormsProducer(state)

    /**
     * Plain-text [NormsProducer] backed by the segment's `.len` file, matching Apache Lucene's
     * `SimpleTextNormsFormat.SimpleTextNormsProducer`.
     */
    public open class SimpleTextNormsProducer(
        state: SegmentReadState,
    ) : NormsProducer() {
        private val impl = SimpleTextDocValuesReader(state, NORMS_SEG_EXTENSION)

        override fun getNorms(field: FieldInfo): NumericDocValues? = impl.getNumeric(field)
        override fun checkIntegrity(): Unit = impl.checkIntegrity()
        override fun close(): Unit = impl.close()
    }

    /**
     * Plain-text [NormsConsumer] writing length norms to `.len`, matching Apache Lucene's
     * `SimpleTextNormsFormat.SimpleTextNormsConsumer`.
     */
    public open class SimpleTextNormsConsumer(
        state: SegmentWriteState,
    ) : NormsConsumer() {
        private val impl = SimpleTextDocValuesWriter(state, NORMS_SEG_EXTENSION)

        override fun addNormsField(field: FieldInfo, normsProducer: NormsProducer) {
            impl.addNumericField(
                field,
                object : DocValuesProducer() {
                    override fun getNumeric(field: FieldInfo): NumericDocValues? = normsProducer.getNorms(field)
                    override fun getBinary(field: FieldInfo): BinaryDocValues? = null
                    override fun getSorted(field: FieldInfo): SortedDocValues? = null
                    override fun getSortedNumeric(field: FieldInfo): SortedNumericDocValues? = null
                    override fun getSortedSet(field: FieldInfo): SortedSetDocValues? = null
                    override fun checkIntegrity() {}
                    override fun close() {}
                },
            )
        }

        override fun close(): Unit = impl.close()
    }

    internal companion object {
        const val NORMS_SEG_EXTENSION: String = "len"
    }
}
