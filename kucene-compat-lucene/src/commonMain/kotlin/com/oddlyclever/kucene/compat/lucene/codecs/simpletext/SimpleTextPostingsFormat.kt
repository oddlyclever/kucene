package com.oddlyclever.kucene.compat.lucene.codecs.simpletext

import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.compat.lucene.codecs.CompetitiveImpactAccumulator
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.MultiLevelSkipListReader
import com.oddlyclever.kucene.compat.lucene.codecs.MultiLevelSkipListWriter
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.store.BufferedChecksumIndexInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.Impacts
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SlowImpactsEnum
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum

internal class SimpleTextPostingsFormat : PostingsFormat("SimpleText") {
    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer = SimpleTextFieldsWriter(state)
    override fun fieldsProducer(state: SegmentReadState): FieldsProducer = SimpleTextFieldsReader(state)

    companion object {
        const val POSTINGS_EXTENSION: String = "pst"

        fun getPostingsFileName(segment: String, segmentSuffix: String): String =
            IndexFileNames.segmentFileName(segment, segmentSuffix, POSTINGS_EXTENSION)
    }
}

internal class SimpleTextSkipWriter(
    writeState: SegmentWriteState,
) : MultiLevelSkipListWriter(
    skipInterval = BLOCK_SIZE,
    skipMultiplier = SKIP_MULTIPLIER,
    maxSkipLevels = MAX_SKIP_LEVELS,
    df = writeState.segmentInfo.maxDoc,
) {
    private val wroteHeaderPerLevel = BooleanArray(MAX_SKIP_LEVELS)
    private var curDoc: Int = -1
    private var curDocFilePointer: Long = -1L
    private val curCompetitiveFreqNorms: Array<CompetitiveImpactAccumulator> =
        Array(MAX_SKIP_LEVELS) { CompetitiveImpactAccumulator() }

    init {
        resetSkip()
    }

    public override fun resetSkip() {
        super.resetSkip()
        wroteHeaderPerLevel.fill(false)
        curDoc = -1
        curDocFilePointer = -1L
        for (acc in curCompetitiveFreqNorms) {
            acc.clear()
        }
    }

    override fun writeSkipData(level: Int, skipBuffer: DataOutput) {
        if (!wroteHeaderPerLevel[level]) {
            SimpleTextUtil.writeLine(skipBuffer, LEVEL, level.toString())
            wroteHeaderPerLevel[level] = true
        }
        SimpleTextUtil.writeLine(skipBuffer, SKIP_DOC, curDoc.toString())
        SimpleTextUtil.writeLine(skipBuffer, SKIP_DOC_FP, curDocFilePointer.toString())
        val acc = curCompetitiveFreqNorms[level]
        val impacts = acc.getCompetitiveFreqNormPairs()
        check(impacts.isNotEmpty())
        if (level + 1 < numberOfSkipLevels) {
            curCompetitiveFreqNorms[level + 1].addAll(acc)
        }
        SimpleTextUtil.write(skipBuffer, IMPACTS)
        SimpleTextUtil.writeNewline(skipBuffer)
        for (impact in impacts) {
            SimpleTextUtil.write(skipBuffer, IMPACT)
            SimpleTextUtil.writeNewline(skipBuffer)
            SimpleTextUtil.writeLine(skipBuffer, FREQ, impact.freq.toString())
            SimpleTextUtil.writeLine(skipBuffer, NORM, impact.norm.toString())
        }
        SimpleTextUtil.write(skipBuffer, IMPACTS_END)
        SimpleTextUtil.writeNewline(skipBuffer)
        acc.clear()
    }

    fun writeSkipList(output: IndexOutput): Long {
        val skipOffset = output.filePointer
        SimpleTextUtil.write(output, SKIP_LIST)
        SimpleTextUtil.writeNewline(output)
        super.writeSkip(output)
        return skipOffset
    }

    fun bufferSkip(
        doc: Int,
        docFilePointer: Long,
        numDocs: Int,
        competitiveImpactAccumulator: CompetitiveImpactAccumulator,
    ) {
        check(doc > curDoc) { "doc=$doc must exceed curDoc=$curDoc" }
        curDoc = doc
        curDocFilePointer = docFilePointer
        curCompetitiveFreqNorms[0].addAll(competitiveImpactAccumulator)
        bufferSkip(numDocs)
    }

    override fun writeLevelLength(levelLength: Long, output: IndexOutput) {
        SimpleTextUtil.writeLine(output, LEVEL_LENGTH, levelLength.toString())
    }

    override fun writeChildPointer(childPointer: Long, skipBuffer: DataOutput) {
        SimpleTextUtil.writeLine(skipBuffer, CHILD_POINTER, childPointer.toString())
    }

    companion object {
        const val SKIP_MULTIPLIER: Int = 3
        const val MAX_SKIP_LEVELS: Int = 4
        const val BLOCK_SIZE: Int = 8

        val SKIP_LIST = "    skipList ".encodeToByteArray()
        val LEVEL_LENGTH = "      levelLength ".encodeToByteArray()
        val LEVEL = "      level ".encodeToByteArray()
        val SKIP_DOC = "        skipDoc ".encodeToByteArray()
        val SKIP_DOC_FP = "        skipDocFP ".encodeToByteArray()
        val IMPACTS = "        impacts ".encodeToByteArray()
        val IMPACT = "          impact ".encodeToByteArray()
        val FREQ = "            freq ".encodeToByteArray()
        val NORM = "            norm ".encodeToByteArray()
        val IMPACTS_END = "        impactsEnd ".encodeToByteArray()
        val CHILD_POINTER = "        childPointer ".encodeToByteArray()
    }
}

internal class SimpleTextSkipReader(
    skipStream: IndexInput,
) : MultiLevelSkipListReader(
    skipStreamInput = skipStream,
    maxNumberOfSkipLevels = SimpleTextSkipWriter.MAX_SKIP_LEVELS,
    skipIntervalVal = SimpleTextSkipWriter.BLOCK_SIZE,
    skipMultiplier = SimpleTextSkipWriter.SKIP_MULTIPLIER,
) {
    private val perLevelImpacts: Array<ArrayList<Impact>> =
        Array(maxNumberOfSkipLevels) { ArrayList() }
    private var nextSkipDocFP: Long = -1L
    private var activeLevels: Int = 1
    private var hasSkipListFlag: Boolean = false

    private val impactsView: Impacts = object : Impacts() {
        override fun numLevels(): Int = activeLevels
        override fun getDocIdUpTo(level: Int): Int = skipDoc[level]
        override fun getImpacts(level: Int): List<Impact> = perLevelImpacts[level]
    }

    init {
        resetState()
    }

    private fun resetState() {
        nextSkipDocFP = -1L
        activeLevels = 1
        for (lvl in 0 until maxNumberOfSkipLevels) {
            perLevelImpacts[lvl].clear()
            perLevelImpacts[lvl].add(Impact(Int.MAX_VALUE, 1L))
        }
        hasSkipListFlag = false
    }

    fun reset(skipPointer: Long, docFreq: Int) {
        resetState()
        if (skipPointer > 0L) {
            super.init(skipPointer, docFreq)
            hasSkipListFlag = true
        }
    }

    override fun skipTo(target: Int): Int {
        if (!hasSkipListFlag) return -1
        val result = super.skipTo(target)
        if (numberOfSkipLevels > 0) {
            activeLevels = numberOfSkipLevels
        } else {
            activeLevels = 1
            perLevelImpacts[0].clear()
            perLevelImpacts[0].add(Impact(Int.MAX_VALUE, 1L))
        }
        return result
    }

    override fun readSkipData(level: Int, skipStream: IndexInput): Int {
        perLevelImpacts[level].clear()
        var docDelta = DocIdSetIterator.NO_MORE_DOCS
        var freq = 1
        while (true) {
            val line = SimpleTextUtil.readLine(skipStream)
            if (SimpleTextUtil.contentEquals(line, SimpleTextFieldsWriter.END) ||
                SimpleTextUtil.contentEquals(line, SimpleTextSkipWriter.IMPACTS_END) ||
                SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.TERM) ||
                SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.FIELD)
            ) {
                break
            } else if (SimpleTextUtil.startsWith(line, SimpleTextSkipWriter.SKIP_LIST)) {
                // continue
            } else if (SimpleTextUtil.startsWith(line, SimpleTextSkipWriter.SKIP_DOC)) {
                val absDoc = SimpleTextUtil.stripPrefixString(line, SimpleTextSkipWriter.SKIP_DOC).toInt()
                docDelta = absDoc - skipDoc[level]
            } else if (SimpleTextUtil.startsWith(line, SimpleTextSkipWriter.SKIP_DOC_FP)) {
                nextSkipDocFP = SimpleTextUtil.stripPrefixString(line, SimpleTextSkipWriter.SKIP_DOC_FP).toLong()
            } else if (SimpleTextUtil.startsWith(line, SimpleTextSkipWriter.IMPACTS) ||
                SimpleTextUtil.startsWith(line, SimpleTextSkipWriter.IMPACT)
            ) {
                // continue
            } else if (SimpleTextUtil.startsWith(line, SimpleTextSkipWriter.FREQ)) {
                freq = SimpleTextUtil.stripPrefixString(line, SimpleTextSkipWriter.FREQ).toInt()
            } else if (SimpleTextUtil.startsWith(line, SimpleTextSkipWriter.NORM)) {
                val norm = SimpleTextUtil.stripPrefixString(line, SimpleTextSkipWriter.NORM).toLong()
                perLevelImpacts[level].add(Impact(freq, norm))
            }
        }
        return docDelta
    }

    override fun readLevelLength(skipStream: IndexInput): Long {
        val line = SimpleTextUtil.readLine(skipStream)
        return SimpleTextUtil.stripPrefixString(line, SimpleTextSkipWriter.LEVEL_LENGTH).toLong()
    }

    override fun readChildPointer(skipStream: IndexInput): Long {
        val line = SimpleTextUtil.readLine(skipStream)
        return SimpleTextUtil.stripPrefixString(line, SimpleTextSkipWriter.CHILD_POINTER).toLong()
    }

    fun getImpacts(): Impacts = impactsView
    fun getNextSkipDocFP(): Long = nextSkipDocFP
    fun getNextSkipDoc(): Int = if (!hasSkipListFlag) DocIdSetIterator.NO_MORE_DOCS else skipDoc[0]
}

internal class SimpleTextFieldsWriter(
    private val writeState: SegmentWriteState,
) : FieldsConsumer() {
    private var out: IndexOutput? = writeState.directory.createOutput(
        SimpleTextPostingsFormat.getPostingsFileName(writeState.segmentInfo.name, writeState.segmentSuffix),
        writeState.context,
    )
    private val skipWriter = SimpleTextSkipWriter(writeState)
    private val competitiveImpactAccumulator = CompetitiveImpactAccumulator()

    override fun write(fields: Fields, norms: NormsProducer?) {
        val output = checkNotNull(out)
        val fieldInfos = writeState.fieldInfos
        for (field in fields) {
            val terms = fields.terms(field) ?: continue
            val fieldInfo = checkNotNull(fieldInfos.fieldInfo(field)) { "Unknown field '$field'" }
            val hasFreqs = terms.hasFreqs()
            val hasPositions = terms.hasPositions()
            val hasOffsets = terms.hasOffsets()
            val hasPayloads = fieldInfo.storePayloads
            val normValues = if (fieldInfo.hasNorms && norms != null) norms.getNorms(fieldInfo) else null

            val flags = when {
                !hasFreqs -> PostingsEnum.NONE
                !hasPositions -> PostingsEnum.FREQS
                hasOffsets -> PostingsEnum.ALL
                else -> PostingsEnum.POSITIONS
            }

            var wroteField = false
            val termsEnum = terms.iterator()
            while (termsEnum.next() != null) {
                val termBytes = termsEnum.termBytes()
                var docCount = 0
                skipWriter.resetSkip()
                competitiveImpactAccumulator.clear()
                var lastDocFP = -1L
                val pe = termsEnum.postings(flags)
                var wroteTerm = false

                while (true) {
                    val doc = pe.nextDoc()
                    if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                    if (!wroteTerm) {
                        if (!wroteField) {
                            SimpleTextUtil.writeLine(output, FIELD, field)
                            wroteField = true
                        }
                        SimpleTextUtil.writeLine(output, TERM, termBytes)
                        wroteTerm = true
                    }
                    if (lastDocFP == -1L) {
                        lastDocFP = output.filePointer
                    }
                    SimpleTextUtil.writeLine(output, DOC, doc.toString())
                    if (hasFreqs) {
                        val freq = pe.freq()
                        SimpleTextUtil.writeLine(output, FREQ, freq.toString())
                        if (hasPositions) {
                            for (i in 0 until freq) {
                                val pos = pe.nextPosition()
                                SimpleTextUtil.writeLine(output, POS, pos.toString())
                                if (hasOffsets) {
                                    SimpleTextUtil.writeLine(output, START_OFFSET, pe.startOffset().toString())
                                    SimpleTextUtil.writeLine(output, END_OFFSET, pe.endOffset().toString())
                                }
                                val payload = if (hasPayloads) pe.payload() else null
                                if (payload != null && payload.isNotEmpty()) {
                                    SimpleTextUtil.writeLine(output, PAYLOAD, payload)
                                }
                            }
                        }
                        competitiveImpactAccumulator.add(freq, readNorm(doc, normValues))
                    } else {
                        competitiveImpactAccumulator.add(1, readNorm(doc, normValues))
                    }
                    docCount++
                    if (docCount % SimpleTextSkipWriter.BLOCK_SIZE == 0) {
                        skipWriter.bufferSkip(doc, lastDocFP, docCount, competitiveImpactAccumulator)
                        competitiveImpactAccumulator.clear()
                        lastDocFP = -1L
                    }
                }
                if (docCount >= SimpleTextSkipWriter.BLOCK_SIZE) {
                    skipWriter.writeSkipList(output)
                }
            }
        }
    }

    private fun readNorm(doc: Int, norms: NumericDocValues?): Long {
        if (norms == null) return 1L
        return if (norms.advanceExact(doc)) norms.longValue() else 1L
    }

    override fun close() {
        val output = out ?: return
        out = null
        try {
            SimpleTextUtil.write(output, END)
            SimpleTextUtil.writeNewline(output)
            SimpleTextUtil.writeChecksum(output)
        } finally {
            output.close()
        }
    }

    companion object {
        val END = "END".encodeToByteArray()
        val FIELD = "field ".encodeToByteArray()
        val TERM = "  term ".encodeToByteArray()
        val DOC = "    doc ".encodeToByteArray()
        val FREQ = "      freq ".encodeToByteArray()
        val POS = "      pos ".encodeToByteArray()
        val START_OFFSET = "      startOffset ".encodeToByteArray()
        val END_OFFSET = "      endOffset ".encodeToByteArray()
        val PAYLOAD = "        payload ".encodeToByteArray()
    }
}

internal class SimpleTextFieldsReader(
    state: SegmentReadState,
) : FieldsProducer() {
    private val fieldInfos: FieldInfos = state.fieldInfos
    private val maxDoc: Int = state.segmentInfo.maxDoc
    private val input: IndexInput = state.directory.openInput(
        SimpleTextPostingsFormat.getPostingsFileName(state.segmentInfo.name, state.segmentSuffix),
        state.context,
    )
    private val fieldStarts: LinkedHashMap<String, Long> = LinkedHashMap()
    private val loadedFields: LinkedHashMap<String, SimpleTextTerms> = LinkedHashMap()

    init {
        try {
            input.clone().use { clone ->
                val checksumIn = BufferedChecksumIndexInput(clone)
                while (true) {
                    val line = SimpleTextUtil.readLine(checksumIn)
                    if (SimpleTextUtil.contentEquals(line, SimpleTextFieldsWriter.END)) {
                        SimpleTextUtil.checkFooter(checksumIn)
                        break
                    } else if (SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.FIELD)) {
                        val fieldName = SimpleTextUtil.stripPrefixString(line, SimpleTextFieldsWriter.FIELD)
                        fieldStarts[fieldName] = checksumIn.filePointer
                    }
                }
            }
        } catch (t: Throwable) {
            input.close()
            throw t
        }
    }

    override fun iterator(): Iterator<String> = fieldStarts.keys.iterator()

    override fun size(): Int = fieldStarts.size

    override fun terms(field: String): Terms? {
        val start = fieldStarts[field] ?: return null
        return loadedFields.getOrPut(field) {
            val fi = checkNotNull(fieldInfos.fieldInfo(field)) { "Unknown field '$field'" }
            SimpleTextTerms(fi, start)
        }
    }

    override fun checkIntegrity() {
        input.clone().use { clone ->
            clone.seek(0L)
            val checksumIn = BufferedChecksumIndexInput(clone)
            while (true) {
                val line = SimpleTextUtil.readLine(checksumIn)
                if (SimpleTextUtil.contentEquals(line, SimpleTextFieldsWriter.END)) {
                    SimpleTextUtil.checkFooter(checksumIn)
                    break
                }
            }
        }
    }

    override fun close() {
        input.close()
    }

    private data class TermEntry(
        val termBytes: ByteArray,
        val termString: String,
        val docsStart: Long,
        val skipPointer: Long,
        val docFreq: Int,
        val totalTermFreq: Long,
    )

    private inner class SimpleTextTerms(
        private val fieldInfo: FieldInfo,
        termsStart: Long,
    ) : Terms() {
        private val entries: ArrayList<TermEntry> = ArrayList()
        private var sumTtf: Long = 0L
        private val docCountValue: Int

        init {
            val visitedDocs = FixedBitSet(maxDoc)
            input.clone().use { scanIn ->
                scanIn.seek(termsStart)
                var lastTerm: ByteArray? = null
                var lastDocsStart = -1L
                var df = 0
                var ttf = 0L
                var skipPtr = 0L

                fun flushTerm() {
                    val t = lastTerm ?: return
                    entries.add(TermEntry(t, t.decodeToString(), lastDocsStart, skipPtr, df, ttf))
                    sumTtf += ttf
                }

                while (true) {
                    val line = SimpleTextUtil.readLine(scanIn)
                    if (SimpleTextUtil.contentEquals(line, SimpleTextFieldsWriter.END) ||
                        SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.FIELD)
                    ) {
                        flushTerm()
                        break
                    } else if (SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.DOC)) {
                        df++
                        ttf++
                        val docId = SimpleTextUtil.stripPrefixString(line, SimpleTextFieldsWriter.DOC).toInt()
                        if (docId in 0 until maxDoc) visitedDocs.set(docId)
                    } else if (SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.FREQ)) {
                        val f = SimpleTextUtil.stripPrefixString(line, SimpleTextFieldsWriter.FREQ).toInt()
                        ttf += (f - 1).toLong()
                    } else if (SimpleTextUtil.startsWith(line, SimpleTextSkipWriter.SKIP_LIST)) {
                        skipPtr = scanIn.filePointer
                    } else if (SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.TERM)) {
                        flushTerm()
                        lastDocsStart = scanIn.filePointer
                        lastTerm = SimpleTextUtil.stripPrefixBytes(line, SimpleTextFieldsWriter.TERM)
                        df = 0
                        ttf = 0L
                        skipPtr = 0L
                    }
                }
            }
            docCountValue = visitedDocs.cardinality()
        }

        override fun size(): Long = entries.size.toLong()
        override fun docCount(): Int = docCountValue
        override fun sumTotalTermFreq(): Long = if (hasFreqs()) sumTtf else docFreqSum()
        private fun docFreqSum(): Long = entries.sumOf { it.docFreq.toLong() }
        override fun hasFreqs(): Boolean = fieldInfo.indexOptions != IndexOptions.DOCS && fieldInfo.indexOptions != IndexOptions.NONE
        override fun hasPositions(): Boolean =
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
                fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
        override fun hasOffsets(): Boolean =
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
        override fun hasPayloads(): Boolean = fieldInfo.storePayloads

        override fun iterator(): TermsEnum = object : TermsEnum() {
            private var idx = -1

            override fun next(): String? {
                idx++
                return if (idx < entries.size) entries[idx].termString else null
            }

            override fun seekCeil(term: String): SeekStatus {
                val target = term.encodeToByteArray()
                var lo = 0
                var hi = entries.size - 1
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    val cmp = TrieWriter.compareUnsigned(entries[mid].termBytes, target)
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
                return if (lo >= entries.size) SeekStatus.END else SeekStatus.NOT_FOUND
            }

            override fun term(): String = entries[idx].termString
            override fun termBytes(): ByteArray = entries[idx].termBytes.copyOf()
            override fun docFreq(): Int = entries[idx].docFreq
            override fun totalTermFreq(): Long {
                val e = entries[idx]
                return if (fieldInfo.indexOptions == IndexOptions.DOCS) e.docFreq.toLong() else e.totalTermFreq
            }

            override fun postings(flags: Int): PostingsEnum {
                val e = entries[idx]
                return if (hasPositions() && (flags and PostingsEnum.POSITIONS) != 0) {
                    SimpleTextPostingsEnum().reset(e.docsStart, fieldInfo.indexOptions, e.docFreq, e.skipPointer)
                } else {
                    SimpleTextDocsEnum().reset(
                        e.docsStart,
                        fieldInfo.indexOptions == IndexOptions.DOCS,
                        e.docFreq,
                        e.skipPointer,
                    )
                }
            }

            override fun impacts(flags: Int): ImpactsEnum {
                val e = entries[idx]
                val pe = postings(flags)
                return if (e.docFreq <= SimpleTextSkipWriter.BLOCK_SIZE) {
                    SlowImpactsEnum(pe)
                } else {
                    pe as ImpactsEnum
                }
            }
        }
    }

    private inner class SimpleTextDocsEnum : ImpactsEnum() {
        private val stream = input.clone()
        private val skipReader = SimpleTextSkipReader(input.clone())
        private var omitTF = false
        private var curDocId = -1
        private var curFreq = 1
        private var termCost = 0L
        private var nextSkipDoc = 0
        private var seekTo = -1L

        fun reset(fp: Long, omitTF: Boolean, docFreq: Int, skipPointer: Long): SimpleTextDocsEnum {
            stream.seek(fp)
            this.omitTF = omitTF
            curDocId = -1
            curFreq = 1
            termCost = docFreq.toLong()
            skipReader.reset(skipPointer, docFreq)
            nextSkipDoc = 0
            seekTo = -1L
            return this
        }

        override fun docID(): Int = curDocId
        override fun freq(): Int = curFreq
        override fun nextPosition(): Int = -1
        override fun startOffset(): Int = -1
        override fun endOffset(): Int = -1
        override fun payload(): ByteArray? = null
        override fun cost(): Long = termCost
        override fun nextDoc(): Int = advance(curDocId + 1)

        override fun advance(target: Int): Int {
            if (curDocId == NO_MORE_DOCS) return NO_MORE_DOCS
            advanceShallow(target)
            if (seekTo > 0L) {
                stream.seek(seekTo)
                seekTo = -1L
            }
            while (true) {
                val doc = readDoc()
                if (doc >= target) return doc
            }
        }

        private fun readDoc(): Int {
            if (curDocId == NO_MORE_DOCS) return NO_MORE_DOCS
            var first = true
            var freqAccum = 0
            while (true) {
                val lineStart = stream.filePointer
                val line = SimpleTextUtil.readLine(stream)
                if (SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.DOC)) {
                    if (!first) {
                        stream.seek(lineStart)
                        if (!omitTF) curFreq = freqAccum
                        return curDocId
                    }
                    curDocId = SimpleTextUtil.stripPrefixString(line, SimpleTextFieldsWriter.DOC).toInt()
                    freqAccum = 0
                    first = false
                } else if (SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.FREQ)) {
                    freqAccum = SimpleTextUtil.stripPrefixString(line, SimpleTextFieldsWriter.FREQ).toInt()
                } else if (
                    SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.POS) ||
                    SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.START_OFFSET) ||
                    SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.END_OFFSET) ||
                    SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.PAYLOAD)
                ) {
                    // skip positions/offsets/payloads when only docs/freqs are needed
                } else {
                    if (!first) {
                        stream.seek(lineStart)
                        if (!omitTF) curFreq = freqAccum
                        return curDocId
                    }
                    curDocId = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
            }
        }

        override fun advanceShallow(target: Int): Int {
            if (target > nextSkipDoc) {
                skipReader.skipTo(target)
                if (skipReader.getNextSkipDoc() != NO_MORE_DOCS) {
                    seekTo = skipReader.getNextSkipDocFP()
                }
                nextSkipDoc = skipReader.getNextSkipDoc()
            }
            return nextSkipDoc
        }

        override fun blockImpacts(): List<Impact> =
            skipReader.getImpacts().let { imp -> if (imp.numLevels() > 0) imp.getImpacts(0) else emptyList() }

        override fun getImpacts(): Impacts {
            advanceShallow(curDocId)
            return skipReader.getImpacts()
        }
    }

    private inner class SimpleTextPostingsEnum : ImpactsEnum() {
        private val stream = input.clone()
        private val skipReader = SimpleTextSkipReader(input.clone())
        private var curDocId = -1
        private var curFreq = 0
        private var curPos = -1
        private var curStartOff = -1
        private var curEndOff = -1
        private var curPayload: ByteArray? = null
        private var nextDocStart = 0L
        private var readPositions = false
        private var readOffsets = false
        private var termCost = 0L
        private var nextSkipDoc = 0
        private var seekTo = -1L

        fun reset(
            fp: Long,
            indexOptions: IndexOptions,
            docFreq: Int,
            skipPointer: Long,
        ): SimpleTextPostingsEnum {
            nextDocStart = fp
            curDocId = -1
            curFreq = 0
            curPos = -1
            readPositions = indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
                indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
            readOffsets = indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
            curStartOff = -1
            curEndOff = -1
            curPayload = null
            termCost = docFreq.toLong()
            skipReader.reset(skipPointer, docFreq)
            nextSkipDoc = 0
            seekTo = -1L
            return this
        }

        override fun docID(): Int = curDocId
        override fun freq(): Int = curFreq
        override fun startOffset(): Int = curStartOff
        override fun endOffset(): Int = curEndOff
        override fun payload(): ByteArray? = curPayload
        override fun cost(): Long = termCost
        override fun nextDoc(): Int = advance(curDocId + 1)

        override fun advance(target: Int): Int {
            if (curDocId == NO_MORE_DOCS) return NO_MORE_DOCS
            advanceShallow(target)
            if (seekTo > 0L) {
                nextDocStart = seekTo
                seekTo = -1L
            }
            while (true) {
                val doc = readDoc()
                if (doc >= target) return doc
            }
        }

        private fun readDoc(): Int {
            var first = true
            stream.seek(nextDocStart)
            var posStart = 0L
            while (true) {
                val lineStart = stream.filePointer
                val line = SimpleTextUtil.readLine(stream)
                if (SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.DOC)) {
                    if (!first) {
                        nextDocStart = lineStart
                        stream.seek(posStart)
                        return curDocId
                    }
                    curDocId = SimpleTextUtil.stripPrefixString(line, SimpleTextFieldsWriter.DOC).toInt()
                    curFreq = 0
                    first = false
                } else if (SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.FREQ)) {
                    curFreq = SimpleTextUtil.stripPrefixString(line, SimpleTextFieldsWriter.FREQ).toInt()
                    posStart = stream.filePointer
                } else if (
                    SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.POS) ||
                    SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.START_OFFSET) ||
                    SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.END_OFFSET) ||
                    SimpleTextUtil.startsWith(line, SimpleTextFieldsWriter.PAYLOAD)
                ) {
                    // positions belong to current doc
                } else {
                    if (!first) {
                        nextDocStart = lineStart
                        stream.seek(posStart)
                        return curDocId
                    }
                    curDocId = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
            }
        }

        override fun nextPosition(): Int {
            curPos = if (readPositions) {
                val line = SimpleTextUtil.readLine(stream)
                SimpleTextUtil.stripPrefixString(line, SimpleTextFieldsWriter.POS).toInt()
            } else {
                -1
            }
            if (readOffsets) {
                val sLine = SimpleTextUtil.readLine(stream)
                curStartOff = SimpleTextUtil.stripPrefixString(sLine, SimpleTextFieldsWriter.START_OFFSET).toInt()
                val eLine = SimpleTextUtil.readLine(stream)
                curEndOff = SimpleTextUtil.stripPrefixString(eLine, SimpleTextFieldsWriter.END_OFFSET).toInt()
            }
            val fp = stream.filePointer
            val nextLine = SimpleTextUtil.readLine(stream)
            if (SimpleTextUtil.startsWith(nextLine, SimpleTextFieldsWriter.PAYLOAD)) {
                curPayload = SimpleTextUtil.stripPrefixBytes(nextLine, SimpleTextFieldsWriter.PAYLOAD)
            } else {
                curPayload = null
                stream.seek(fp)
            }
            return curPos
        }

        override fun advanceShallow(target: Int): Int {
            if (target > nextSkipDoc) {
                skipReader.skipTo(target)
                if (skipReader.getNextSkipDoc() != NO_MORE_DOCS) {
                    seekTo = skipReader.getNextSkipDocFP()
                }
                nextSkipDoc = skipReader.getNextSkipDoc()
            }
            return nextSkipDoc
        }

        override fun blockImpacts(): List<Impact> =
            skipReader.getImpacts().let { imp -> if (imp.numLevels() > 0) imp.getImpacts(0) else emptyList() }

        override fun getImpacts(): Impacts {
            advanceShallow(curDocId)
            return skipReader.getImpacts()
        }
    }
}
