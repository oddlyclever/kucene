package com.oddlyclever.kucene.compat.lucene9

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.DocIdSetIterator.Companion.NO_MORE_DOCS
import com.oddlyclever.kucene.store.index.PostingsEnum

/** Postings state decoded from a BlockTree term metadata block. */
public class IntBlockTermState {
    public var docFreq: Int = 0
    public var totalTermFreq: Long = 0L
    public var docStartFP: Long = 0L
    public var posStartFP: Long = 0L
    public var payStartFP: Long = 0L
    public var lastPosBlockOffset: Long = -1L
    public var singletonDocID: Int = -1
    public var skipOffset: Long = -1L

    /** Copies all decoded term-state fields from [other]. */
    public fun copyFrom(other: IntBlockTermState) {
        docFreq = other.docFreq
        totalTermFreq = other.totalTermFreq
        docStartFP = other.docStartFP
        posStartFP = other.posStartFP
        payStartFP = other.payStartFP
        lastPosBlockOffset = other.lastPosBlockOffset
        singletonDocID = other.singletonDocID
        skipOffset = other.skipOffset
    }
}

/** Contract implemented by Lucene 9.0, 9.9, and 9.12 postings readers consumed by [Lucene90BlockTreeTermsReader]. */
public interface PostingsReaderContract : AutoCloseable {
    /** Reads the `.psm` / term-dictionary postings header for [segment] from [metaIn]. */
    public fun init(metaIn: IndexInput, segment: ApacheSegmentInfo, segmentSuffix: String)

    /** Decodes the next term's postings metadata into [state], or resets deltas when [absolute] is true. */
    public fun decodeTerm(input: DataInput, fieldInfo: ApacheFieldInfo, state: IntBlockTermState, absolute: Boolean)

    /** Returns a [PostingsEnum] positioned over the postings referenced by [state]. */
    public fun postings(fieldInfo: ApacheFieldInfo, state: IntBlockTermState, flags: Int): PostingsEnum
}

private data class ImpactEntry(val freq: Int, val norm: Long)

/**
 * Tracks Pareto-optimal `(freq, norm)` pairs for Lucene 9.12 block impact skip headers, ordered by
 * ascending `freq` and ascending unsigned `norm`.
 */
private class CompetitiveImpactAccumulator9 {
    private val maxFreqs = IntArray(256)
    private val otherPairs = ArrayList<ImpactEntry>()

    fun clear() {
        maxFreqs.fill(0)
        otherPairs.clear()
    }

    fun add(freq: Int, norm: Long) {
        if (norm in Byte.MIN_VALUE..Byte.MAX_VALUE) {
            val idx = norm.toInt() and 0xFF
            if (freq > maxFreqs[idx]) maxFreqs[idx] = freq
        } else {
            insertNonByte(ImpactEntry(freq, norm))
        }
    }

    fun addAll(other: CompetitiveImpactAccumulator9) {
        for (i in 0 until 256) {
            if (other.maxFreqs[i] > maxFreqs[i]) {
                maxFreqs[i] = other.maxFreqs[i]
            }
        }
        for (entry in other.otherPairs) {
            insertNonByte(entry)
        }
    }

    fun getCompetitiveFreqNormPairs(): List<ImpactEntry> {
        val impacts = ArrayList<ImpactEntry>()
        var maxFreqForLowerNorms = 0
        for (i in 0 until 256) {
            val f = maxFreqs[i]
            if (f > maxFreqForLowerNorms) {
                impacts += ImpactEntry(f, i.toByte().toLong())
                maxFreqForLowerNorms = f
            }
        }
        if (otherPairs.isEmpty()) return impacts

        val merged = CompetitiveImpactAccumulator9()
        merged.otherPairs.addAll(otherPairs)
        for (e in impacts) merged.insertNonByte(e)
        return merged.otherPairs.toList()
    }

    private fun insertNonByte(entry: ImpactEntry) {
        var pos = 0
        while (pos < otherPairs.size) {
            val cur = otherPairs[pos]
            if (cur.freq == entry.freq) {
                // Keep the smaller unsigned norm for the same frequency.
                if (compareUnsignedLong(cur.norm, entry.norm) <= 0) return
                otherPairs[pos] = entry
                pruneAfter(pos, entry)
                return
            }
            if (cur.freq > entry.freq) {
                if (compareUnsignedLong(cur.norm, entry.norm) <= 0) return
                otherPairs.add(pos, entry)
                pruneBefore(pos, entry)
                return
            }
            pos++
        }
        otherPairs.add(entry)
        pruneBefore(otherPairs.lastIndex, entry)
    }

    private fun pruneAfter(insertedIndex: Int, entry: ImpactEntry) {
        var idx = insertedIndex - 1
        while (idx >= 0) {
            if (compareUnsignedLong(otherPairs[idx].norm, entry.norm) >= 0) {
                otherPairs.removeAt(idx)
            } else {
                break
            }
            idx--
        }
    }

    private fun pruneBefore(insertedIndex: Int, entry: ImpactEntry) {
        var idx = insertedIndex - 1
        while (idx >= 0) {
            if (compareUnsignedLong(otherPairs[idx].norm, entry.norm) >= 0) {
                otherPairs.removeAt(idx)
            } else {
                break
            }
            idx--
        }
    }
}

/**
 * Metadata and constants shared by the Lucene 9.12 postings reader and writer.
 */
internal object Lucene912PostingsConstants {
    const val META_EXTENSION = "psm"
    const val DOC_EXTENSION = "doc"
    const val POS_EXTENSION = "pos"
    const val PAY_EXTENSION = "pay"

    const val TERMS_CODEC = "Lucene90PostingsWriterTerms"
    const val META_CODEC = "Lucene912PostingsWriterMeta"
    const val DOC_CODEC = "Lucene912PostingsWriterDoc"
    const val POS_CODEC = "Lucene912PostingsWriterPos"
    const val PAY_CODEC = "Lucene912PostingsWriterPay"

    const val VERSION_START = 0
    const val VERSION_CURRENT = VERSION_START
    const val LEVEL1_FACTOR = 32
    const val LEVEL1_NUM_DOCS = LEVEL1_FACTOR * BLOCK_SIZE // 4096
    const val LEVEL1_MASK = LEVEL1_NUM_DOCS - 1

    fun readVInt15(input: DataInput): Int {
        val s = input.readShort()
        return if (s >= 0) s.toInt() else (s.toInt() and 0x7FFF) or (input.readVInt() shl 15)
    }

    fun readVLong15(input: DataInput): Long {
        val s = input.readShort()
        return if (s >= 0) s.toLong() else (s.toLong() and 0x7FFFL) or (input.readVLong() shl 15)
    }

    fun writeVInt15(out: DataOutput, v: Int) {
        writeVLong15(out, v.toLong())
    }

    fun writeVLong15(out: DataOutput, v: Long) {
        if ((v and 0x7FFFL.inv()) == 0L) {
            out.writeShort(v.toShort())
        } else {
            out.writeShort((0x8000L or (v and 0x7FFFL)).toShort())
            out.writeVLong(v ushr 15)
        }
    }

    fun zigZagEncode(i: Long): Long = (i shl 1) xor (i shr 63)

    fun zigZagDecode(i: Long): Long = (i ushr 1) xor -(i and 1L)
}

/**
 * Writes Lucene 9.12 postings (`.psm`, `.doc`, `.pos`, `.pay`), byte-compatible with Apache Lucene's
 * `Lucene912PostingsFormat`.
 */
internal class Lucene912PostingsWriter(
    private val directory: Directory,
    private val segment: ApacheSegmentInfo,
    private val fieldInfos: ApacheFieldInfos,
    private val segmentSuffix: String,
) : AutoCloseable {
    private val metaFileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene912PostingsConstants.META_EXTENSION)
    private val docFileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene912PostingsConstants.DOC_EXTENSION)
    private val posFileName: String? =
        if (fieldInfos.hasProx()) IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene912PostingsConstants.POS_EXTENSION) else null
    private val payFileName: String? =
        if (fieldInfos.hasProx() && (fieldInfos.hasPayloads() || fieldInfos.hasOffsets())) {
            IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene912PostingsConstants.PAY_EXTENSION)
        } else {
            null
        }

    private var metaOut: IndexOutput? = null
    private var docOut: IndexOutput? = null
    private var posOut: IndexOutput? = null
    private var payOut: IndexOutput? = null

    val createdFiles: List<String> = buildList {
        add(metaFileName)
        add(docFileName)
        posFileName?.let(::add)
        payFileName?.let(::add)
    }

    private val docDeltaBuffer = LongArray(BLOCK_SIZE)
    private val freqBuffer = LongArray(BLOCK_SIZE)
    private var docBufferUpto = 0

    private val posDeltaBuffer = LongArray(BLOCK_SIZE)
    private val payloadLengthBuffer = LongArray(BLOCK_SIZE)
    private val offsetStartDeltaBuffer = LongArray(BLOCK_SIZE)
    private val offsetLengthBuffer = LongArray(BLOCK_SIZE)
    private var posBufferUpto = 0

    private val payloadBytes = ByteArray(128)
    private var payloadByteUpto = 0

    private val level0Accumulator = CompetitiveImpactAccumulator9()
    private val level1Accumulator = CompetitiveImpactAccumulator9()
    private val scratchOut = BufferDataOutput()
    private val level0Out = BufferDataOutput()
    private val level1Out = BufferDataOutput()

    private var maxNumImpactsAtLevel0 = 0
    private var maxImpactNumBytesAtLevel0 = 0
    private var maxNumImpactsAtLevel1 = 0
    private var maxImpactNumBytesAtLevel1 = 0

    private var currentField: ApacheFieldInfo? = null
    private var writeFreqs = false
    private var writePositions = false
    private var writeOffsets = false
    private var writePayloads = false
    private var fieldHasNorms = false
    private var currentNorms: FieldNorms? = null

    private var lastState = IntBlockTermState()

    private var docStartFP = 0L
    private var posStartFP = 0L
    private var payStartFP = 0L

    private var docID = 0
    private var lastDocID = -1
    private var lastPosition = 0
    private var lastStartOffset = 0
    private var docCount = 0

    private var level0LastDocID = -1
    private var level0LastPosFP = 0L
    private var level0LastPayFP = 0L

    private var level1LastDocID = -1
    private var level1LastPosFP = 0L
    private var level1LastPayFP = 0L

    init {
        var success = false
        try {
            metaOut = directory.createOutput(metaFileName).also {
                CodecUtil.writeIndexHeader(it, Lucene912PostingsConstants.META_CODEC, Lucene912PostingsConstants.VERSION_CURRENT, segment.id, segmentSuffix)
            }
            docOut = directory.createOutput(docFileName).also {
                CodecUtil.writeIndexHeader(it, Lucene912PostingsConstants.DOC_CODEC, Lucene912PostingsConstants.VERSION_CURRENT, segment.id, segmentSuffix)
            }
            if (posFileName != null) {
                posOut = directory.createOutput(posFileName).also {
                    CodecUtil.writeIndexHeader(it, Lucene912PostingsConstants.POS_CODEC, Lucene912PostingsConstants.VERSION_CURRENT, segment.id, segmentSuffix)
                }
            }
            if (payFileName != null) {
                payOut = directory.createOutput(payFileName).also {
                    CodecUtil.writeIndexHeader(it, Lucene912PostingsConstants.PAY_CODEC, Lucene912PostingsConstants.VERSION_CURRENT, segment.id, segmentSuffix)
                }
            }
            success = true
        } finally {
            if (!success) {
                runCatching { metaOut?.close() }
                runCatching { docOut?.close() }
                runCatching { posOut?.close() }
                runCatching { payOut?.close() }
            }
        }
    }

    fun init(termsMetaOut: IndexOutput) {
        CodecUtil.writeIndexHeader(
            termsMetaOut,
            Lucene912PostingsConstants.TERMS_CODEC,
            Lucene912PostingsConstants.VERSION_CURRENT,
            segment.id,
            segmentSuffix,
        )
        termsMetaOut.writeVInt(BLOCK_SIZE)
    }

    fun setField(fieldInfo: ApacheFieldInfo, norms: FieldNorms?) {
        currentField = fieldInfo
        writeFreqs = fieldInfo.indexOptions.hasFreqs()
        writePositions = fieldInfo.indexOptions.hasPositions()
        writeOffsets = fieldInfo.indexOptions.hasOffsets()
        writePayloads = fieldInfo.storePayloads
        fieldHasNorms = fieldInfo.hasNorms
        currentNorms = norms
        lastState = IntBlockTermState()
    }

    fun startTerm() {
        docStartFP = docOut!!.filePointer
        if (writePositions) {
            posStartFP = posOut!!.filePointer
            level0LastPosFP = posStartFP
            level1LastPosFP = posStartFP
            if (writePayloads || writeOffsets) {
                payStartFP = payOut!!.filePointer
                level0LastPayFP = payStartFP
                level1LastPayFP = payStartFP
            }
        }
        docBufferUpto = 0
        posBufferUpto = 0
        payloadByteUpto = 0
        lastDocID = -1
        level0LastDocID = -1
        level1LastDocID = -1
        docCount = 0
        if (writeFreqs) {
            level0Accumulator.clear()
        }
    }

    fun startDoc(docID: Int, termDocFreq: Int) {
        if (docBufferUpto == BLOCK_SIZE) {
            flushDocBlock(finishTerm = false)
            docBufferUpto = 0
        }
        val docDelta = docID - lastDocID
        require(docID >= 0 && docDelta > 0) { "docs out of order: $docID <= $lastDocID" }

        docDeltaBuffer[docBufferUpto] = docDelta.toLong()
        if (writeFreqs) {
            freqBuffer[docBufferUpto] = termDocFreq.toLong()
            val norm = if (fieldHasNorms) currentNorms?.get(docID) ?: 1L else 1L
            level0Accumulator.add(termDocFreq, norm)
        }
        this.docID = docID
        lastPosition = 0
        lastStartOffset = 0
    }

    fun addPosition(position: Int, startOffset: Int, endOffset: Int) {
        require(position >= 0) { "position must be non-negative: $position" }
        posDeltaBuffer[posBufferUpto] = (position - lastPosition).toLong()
        if (writePayloads) {
            payloadLengthBuffer[posBufferUpto] = 0L
        }
        if (writeOffsets) {
            require(startOffset >= lastStartOffset && endOffset >= startOffset) {
                "offsets out of order: start=$startOffset end=$endOffset lastStart=$lastStartOffset"
            }
            offsetStartDeltaBuffer[posBufferUpto] = (startOffset - lastStartOffset).toLong()
            offsetLengthBuffer[posBufferUpto] = (endOffset - startOffset).toLong()
            lastStartOffset = startOffset
        }
        posBufferUpto++
        lastPosition = position
        if (posBufferUpto == BLOCK_SIZE) {
            val pos = posOut!!
            PForUtil912.encode(posDeltaBuffer, pos)
            if (writePayloads) {
                val pay = payOut!!
                PForUtil912.encode(payloadLengthBuffer, pay)
                pay.writeVInt(payloadByteUpto)
                if (payloadByteUpto > 0) pay.writeBytes(payloadBytes, 0, payloadByteUpto)
                payloadByteUpto = 0
            }
            if (writeOffsets) {
                val pay = payOut!!
                PForUtil912.encode(offsetStartDeltaBuffer, pay)
                PForUtil912.encode(offsetLengthBuffer, pay)
            }
            posBufferUpto = 0
        }
    }

    fun finishDoc() {
        docBufferUpto++
        docCount++
        lastDocID = docID
    }

    fun finishTerm(docFreq: Int, totalTermFreq: Long): IntBlockTermState {
        check(docFreq == docCount) { "docFreq ($docFreq) != docCount ($docCount)" }
        val singletonDocID: Int
        if (docFreq == 1) {
            singletonDocID = (docDeltaBuffer[0] - 1L).toInt()
        } else {
            singletonDocID = -1
            flushDocBlock(finishTerm = true)
        }

        val lastPosBlockOffset: Long
        if (writePositions) {
            val pos = posOut!!
            lastPosBlockOffset = if (totalTermFreq > BLOCK_SIZE) pos.filePointer - posStartFP else -1L
            if (posBufferUpto > 0) {
                var lastPayloadLength = -1
                var lastOffsetLength = -1
                for (i in 0 until posBufferUpto) {
                    val posDelta = posDeltaBuffer[i].toInt()
                    if (writePayloads) {
                        val payloadLen = payloadLengthBuffer[i].toInt()
                        if (payloadLen != lastPayloadLength) {
                            lastPayloadLength = payloadLen
                            pos.writeVInt((posDelta shl 1) or 1)
                            pos.writeVInt(payloadLen)
                        } else {
                            pos.writeVInt(posDelta shl 1)
                        }
                    } else {
                        pos.writeVInt(posDelta)
                    }
                    if (writeOffsets) {
                        val delta = offsetStartDeltaBuffer[i].toInt()
                        val len = offsetLengthBuffer[i].toInt()
                        if (len == lastOffsetLength) {
                            pos.writeVInt(delta shl 1)
                        } else {
                            pos.writeVInt((delta shl 1) or 1)
                            pos.writeVInt(len)
                            lastOffsetLength = len
                        }
                    }
                }
                if (writePayloads) payloadByteUpto = 0
            }
        } else {
            lastPosBlockOffset = -1L
        }

        val state = IntBlockTermState().apply {
            this.docFreq = docFreq
            this.totalTermFreq = if (writeFreqs) totalTermFreq else docFreq.toLong()
            this.docStartFP = this@Lucene912PostingsWriter.docStartFP
            this.posStartFP = this@Lucene912PostingsWriter.posStartFP
            this.payStartFP = this@Lucene912PostingsWriter.payStartFP
            this.singletonDocID = singletonDocID
            this.lastPosBlockOffset = lastPosBlockOffset
        }

        docBufferUpto = 0
        posBufferUpto = 0
        lastDocID = -1
        docCount = 0
        return state
    }

    fun encodeTerm(out: DataOutput, state: IntBlockTermState, absolute: Boolean) {
        if (absolute) {
            lastState = IntBlockTermState()
        }
        if (lastState.singletonDocID != -1 && state.singletonDocID != -1 && state.docStartFP == lastState.docStartFP) {
            val delta = state.singletonDocID.toLong() - lastState.singletonDocID.toLong()
            out.writeVLong((Lucene912PostingsConstants.zigZagEncode(delta) shl 1) or 0x01L)
        } else {
            out.writeVLong((state.docStartFP - lastState.docStartFP) shl 1)
            if (state.singletonDocID != -1) {
                out.writeVInt(state.singletonDocID)
            }
        }
        if (writePositions) {
            out.writeVLong(state.posStartFP - lastState.posStartFP)
            if (writePayloads || writeOffsets) {
                out.writeVLong(state.payStartFP - lastState.payStartFP)
            }
            if (state.totalTermFreq > BLOCK_SIZE) {
                out.writeVLong(state.lastPosBlockOffset)
            }
        }
        lastState = state
    }

    private fun flushDocBlock(finishTerm: Boolean) {
        check(docBufferUpto != 0)
        if (docBufferUpto < BLOCK_SIZE) {
            check(finishTerm)
            PostingsUtil912.writeVIntBlock(level0Out, docDeltaBuffer, freqBuffer, docBufferUpto, writeFreqs)
        } else {
            if (writeFreqs) {
                val impacts = level0Accumulator.getCompetitiveFreqNormPairs()
                if (impacts.size > maxNumImpactsAtLevel0) maxNumImpactsAtLevel0 = impacts.size
                scratchOut.reset()
                writeImpacts(impacts, scratchOut)
                if (scratchOut.size > maxImpactNumBytesAtLevel0) maxImpactNumBytesAtLevel0 = scratchOut.size
                level0Out.writeVLong(scratchOut.size.toLong())
                scratchOut.copyTo(level0Out)
                scratchOut.reset()
                if (writePositions) {
                    val posFP = posOut!!.filePointer
                    level0Out.writeVLong(posFP - level0LastPosFP)
                    level0Out.writeByte(posBufferUpto.toByte())
                    level0LastPosFP = posFP
                    if (writeOffsets || writePayloads) {
                        val payFP = payOut!!.filePointer
                        level0Out.writeVLong(payFP - level0LastPayFP)
                        level0Out.writeVInt(payloadByteUpto)
                        level0LastPayFP = payFP
                    }
                }
            }
            var numSkipBytes = level0Out.size.toLong()
            ForDeltaUtil912.encodeDeltas(docDeltaBuffer, level0Out)
            if (writeFreqs) {
                PForUtil912.encode(freqBuffer, level0Out)
            }
            Lucene912PostingsConstants.writeVInt15(scratchOut, docID - level0LastDocID)
            Lucene912PostingsConstants.writeVLong15(scratchOut, level0Out.size.toLong())
            numSkipBytes += scratchOut.size
            level1Out.writeVLong(numSkipBytes)
            scratchOut.copyTo(level1Out)
            scratchOut.reset()
        }

        level0Out.copyTo(level1Out)
        level0Out.reset()
        level0LastDocID = docID
        if (writeFreqs) {
            level1Accumulator.addAll(level0Accumulator)
            level0Accumulator.clear()
        }

        if ((docCount and Lucene912PostingsConstants.LEVEL1_MASK) == 0) {
            writeLevel1SkipData()
            level1LastDocID = docID
            level1Accumulator.clear()
        } else if (finishTerm) {
            level1Out.copyTo(docOut!!)
            level1Out.reset()
            level1Accumulator.clear()
        }
    }

    private fun writeLevel1SkipData() {
        val doc = docOut!!
        doc.writeVInt(docID - level1LastDocID)
        if (writeFreqs) {
            val impacts = level1Accumulator.getCompetitiveFreqNormPairs()
            if (impacts.size > maxNumImpactsAtLevel1) maxNumImpactsAtLevel1 = impacts.size
            scratchOut.reset()
            writeImpacts(impacts, scratchOut)
            val numImpactBytes = scratchOut.size
            if (numImpactBytes > maxImpactNumBytesAtLevel1) maxImpactNumBytesAtLevel1 = numImpactBytes
            if (writePositions) {
                val posFP = posOut!!.filePointer
                scratchOut.writeVLong(posFP - level1LastPosFP)
                scratchOut.writeByte(posBufferUpto.toByte())
                level1LastPosFP = posFP
                if (writeOffsets || writePayloads) {
                    val payFP = payOut!!.filePointer
                    scratchOut.writeVLong(payFP - level1LastPayFP)
                    scratchOut.writeVInt(payloadByteUpto)
                    level1LastPayFP = payFP
                }
            }
            val level1Len = (4 + scratchOut.size + level1Out.size).toLong()
            doc.writeVLong(level1Len)
            doc.writeShort((scratchOut.size + 2).toShort())
            doc.writeShort(numImpactBytes.toShort())
            scratchOut.copyTo(doc)
            scratchOut.reset()
        } else {
            doc.writeVLong(level1Out.size.toLong())
        }
        level1Out.copyTo(doc)
        level1Out.reset()
    }

    private fun writeImpacts(impacts: List<ImpactEntry>, out: DataOutput) {
        var prevFreq = 0
        var prevNorm = 0L
        for (impact in impacts) {
            val freqDelta = impact.freq - prevFreq - 1
            val normDelta = impact.norm - prevNorm - 1L
            if (normDelta == 0L) {
                out.writeVInt(freqDelta shl 1)
            } else {
                out.writeVInt((freqDelta shl 1) or 1)
                out.writeZLong(normDelta)
            }
            prevFreq = impact.freq
            prevNorm = impact.norm
        }
    }

    public override fun close() {
        try {
            docOut?.let { CodecUtil.writeFooter(it) }
            posOut?.let { CodecUtil.writeFooter(it) }
            payOut?.let { CodecUtil.writeFooter(it) }
            metaOut?.let { meta ->
                meta.writeInt(maxNumImpactsAtLevel0)
                meta.writeInt(maxImpactNumBytesAtLevel0)
                meta.writeInt(maxNumImpactsAtLevel1)
                meta.writeInt(maxImpactNumBytesAtLevel1)
                meta.writeLong(docOut!!.filePointer)
                posOut?.let { pos ->
                    meta.writeLong(pos.filePointer)
                    payOut?.let { pay -> meta.writeLong(pay.filePointer) }
                }
                CodecUtil.writeFooter(meta)
            }
        } finally {
            runCatching { metaOut?.close() }
            runCatching { docOut?.close() }
            runCatching { posOut?.close() }
            runCatching { payOut?.close() }
            metaOut = null
            docOut = null
            posOut = null
            payOut = null
        }
    }
}

/**
 * Reads Lucene 9.12 postings (`.psm`, `.doc`, `.pos`, `.pay`), compatible with Apache Lucene's
 * `Lucene912PostingsReader`.
 */
public class Lucene912PostingsReader(
    directory: Directory,
    private val segment: ApacheSegmentInfo,
    fieldInfos: ApacheFieldInfos,
    private val segmentSuffix: String,
) : PostingsReaderContract {
    private val docIn: IndexInput
    private val posIn: IndexInput?
    private val payIn: IndexInput?

    init {
        val metaName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene912PostingsConstants.META_EXTENSION)
        var expectedDocLength: Long
        var expectedPosLength: Long
        var expectedPayLength: Long
        val version = directory.openChecksumInput(metaName).use { meta ->
            val v = CodecUtil.checkIndexHeader(
                meta,
                Lucene912PostingsConstants.META_CODEC,
                Lucene912PostingsConstants.VERSION_START,
                Lucene912PostingsConstants.VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            meta.readInt() // maxNumImpactsAtLevel0
            meta.readInt() // maxImpactNumBytesAtLevel0
            meta.readInt() // maxNumImpactsAtLevel1
            meta.readInt() // maxImpactNumBytesAtLevel1
            expectedDocLength = meta.readLong()
            if (fieldInfos.hasProx()) {
                expectedPosLength = meta.readLong()
                expectedPayLength = if (fieldInfos.hasPayloads() || fieldInfos.hasOffsets()) meta.readLong() else -1L
            } else {
                expectedPosLength = -1L
                expectedPayLength = -1L
            }
            CodecUtil.checkFooter(meta)
            v
        }

        var dIn: IndexInput? = null
        var pIn: IndexInput? = null
        var yIn: IndexInput? = null
        var success = false
        try {
            dIn = directory.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene912PostingsConstants.DOC_EXTENSION))
            CodecUtil.checkIndexHeader(dIn, Lucene912PostingsConstants.DOC_CODEC, version, version, segment.id, segmentSuffix)
            CodecUtil.retrieveChecksum(dIn)
            if (dIn.length != expectedDocLength) {
                throw CorruptIndexException("Lucene912 .doc length mismatch: ${dIn.length} vs expected $expectedDocLength")
            }

            if (fieldInfos.hasProx()) {
                pIn = directory.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene912PostingsConstants.POS_EXTENSION))
                CodecUtil.checkIndexHeader(pIn, Lucene912PostingsConstants.POS_CODEC, version, version, segment.id, segmentSuffix)
                CodecUtil.retrieveChecksum(pIn)
                if (pIn.length != expectedPosLength) {
                    throw CorruptIndexException("Lucene912 .pos length mismatch: ${pIn.length} vs expected $expectedPosLength")
                }

                if (fieldInfos.hasPayloads() || fieldInfos.hasOffsets()) {
                    yIn = directory.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene912PostingsConstants.PAY_EXTENSION))
                    CodecUtil.checkIndexHeader(yIn, Lucene912PostingsConstants.PAY_CODEC, version, version, segment.id, segmentSuffix)
                    CodecUtil.retrieveChecksum(yIn)
                    if (yIn.length != expectedPayLength) {
                        throw CorruptIndexException("Lucene912 .pay length mismatch: ${yIn.length} vs expected $expectedPayLength")
                    }
                }
            }

            this.docIn = dIn
            this.posIn = pIn
            this.payIn = yIn
            success = true
        } finally {
            if (!success) {
                runCatching { dIn?.close() }
                runCatching { pIn?.close() }
                runCatching { yIn?.close() }
            }
        }
    }

    public override fun init(metaIn: IndexInput, segment: ApacheSegmentInfo, segmentSuffix: String) {
        CodecUtil.checkIndexHeader(
            metaIn,
            Lucene912PostingsConstants.TERMS_CODEC,
            Lucene912PostingsConstants.VERSION_START,
            Lucene912PostingsConstants.VERSION_CURRENT,
            segment.id,
            segmentSuffix,
        )
        val blockSize = metaIn.readVInt()
        if (blockSize != BLOCK_SIZE) {
            throw CorruptIndexException("index-time BLOCK_SIZE ($blockSize) != read-time BLOCK_SIZE ($BLOCK_SIZE)")
        }
    }

    public override fun decodeTerm(input: DataInput, fieldInfo: ApacheFieldInfo, state: IntBlockTermState, absolute: Boolean) {
        if (absolute) {
            state.docStartFP = 0L
            state.posStartFP = 0L
            state.payStartFP = 0L
        }
        val l = input.readVLong()
        if ((l and 0x01L) == 0L) {
            state.docStartFP += l ushr 1
            state.singletonDocID = if (state.docFreq == 1) input.readVInt() else -1
        } else {
            state.singletonDocID += Lucene912PostingsConstants.zigZagDecode(l ushr 1).toInt()
        }
        if (fieldInfo.indexOptions.hasPositions()) {
            state.posStartFP += input.readVLong()
            if (fieldInfo.indexOptions.hasOffsets() || fieldInfo.storePayloads) {
                state.payStartFP += input.readVLong()
            }
            state.lastPosBlockOffset = if (state.totalTermFreq > BLOCK_SIZE) input.readVLong() else -1L
        }
    }

    public override fun postings(fieldInfo: ApacheFieldInfo, state: IntBlockTermState, flags: Int): PostingsEnum {
        val indexHasPositions = fieldInfo.indexOptions.hasPositions()
        val wantsPositions = (flags and PostingsEnum.POSITIONS) == PostingsEnum.POSITIONS
        return if (!indexHasPositions || !wantsPositions) {
            BlockDocsEnum(fieldInfo, state, flags)
        } else {
            EverythingEnum(fieldInfo, state)
        }
    }

    public override fun close() {
        var err: Throwable? = null
        for (c in listOf(docIn, posIn, payIn)) {
            if (c != null) {
                try {
                    c.close()
                } catch (t: Throwable) {
                    if (err == null) err = t else err.addSuppressed(t)
                }
            }
        }
        if (err != null) throw err
    }

    private inner class BlockDocsEnum(
        fieldInfo: ApacheFieldInfo,
        termState: IntBlockTermState,
        flags: Int,
    ) : PostingsEnum() {
        private val indexHasFreq = fieldInfo.indexOptions.hasFreqs()
        private val needsFreq = (flags and FREQS) == FREQS
        private val docFreq = termState.docFreq
        private val totalTermFreq = if (indexHasFreq) termState.totalTermFreq else docFreq.toLong()
        private val singletonDocID = termState.singletonDocID
        private val localDocIn: IndexInput? = if (docFreq > 1) docIn.clone() else null

        private val docBuffer = LongArray(BLOCK_SIZE + 1).apply { this[BLOCK_SIZE] = NO_MORE_DOCS.toLong() }
        private val freqBuffer = LongArray(BLOCK_SIZE) { 1L }

        private var doc = -1
        private var prevDocID = -1L
        private var docCountUpto = 0
        private var docBufferSize = BLOCK_SIZE
        private var docBufferUpto = BLOCK_SIZE
        private var freqFP = -1L

        private var level0LastDocID = -1
        private var level1LastDocID = if (docFreq < Lucene912PostingsConstants.LEVEL1_NUM_DOCS) NO_MORE_DOCS else -1
        private var level1DocEndFP = termState.docStartFP
        private var level1DocCountUpto = 0

        init {
            if (docFreq in 2 until Lucene912PostingsConstants.LEVEL1_NUM_DOCS) {
                localDocIn!!.seek(termState.docStartFP)
            }
        }

        override fun docID(): Int = doc

        override fun freq(): Int {
            if (freqFP != -1L) {
                localDocIn!!.seek(freqFP)
                PForUtil912.decode(localDocIn, freqBuffer)
                freqFP = -1L
            }
            return freqBuffer[docBufferUpto - 1].toInt()
        }

        override fun nextPosition(): Int = -1
        override fun startOffset(): Int = -1
        override fun endOffset(): Int = -1
        override fun cost(): Long = docFreq.toLong()

        override fun nextDoc(): Int {
            if (docBufferUpto == BLOCK_SIZE) {
                moveToNextLevel0Block()
            }
            doc = docBuffer[docBufferUpto++].toInt()
            return doc
        }

        override fun advance(target: Int): Int {
            if (target > level0LastDocID) {
                if (target > level1LastDocID) {
                    skipLevel1To(target)
                }
                skipLevel0To(target)
                if (docFreq - docCountUpto >= BLOCK_SIZE) {
                    refillFullBlock()
                } else {
                    refillRemainder()
                }
            }
            var next = docBufferUpto
            while (next < docBufferSize && docBuffer[next] < target) {
                next++
            }
            if (next >= docBufferSize) {
                doc = NO_MORE_DOCS
                docBufferUpto = docBufferSize
                return NO_MORE_DOCS
            }
            doc = docBuffer[next].toInt()
            docBufferUpto = next + 1
            return doc
        }

        private fun moveToNextLevel0Block() {
            if (doc == level1LastDocID) {
                skipLevel1To(doc + 1)
            }
            prevDocID = level0LastDocID.toLong()
            if (docFreq - docCountUpto >= BLOCK_SIZE) {
                val input = localDocIn!!
                input.skipBytes(input.readVLong())
                refillFullBlock()
                level0LastDocID = docBuffer[BLOCK_SIZE - 1].toInt()
            } else {
                level0LastDocID = NO_MORE_DOCS
                refillRemainder()
            }
        }

        private fun skipLevel1To(target: Int) {
            val input = localDocIn!!
            while (true) {
                prevDocID = level1LastDocID.toLong()
                level0LastDocID = level1LastDocID
                input.seek(level1DocEndFP)
                docCountUpto = level1DocCountUpto
                level1DocCountUpto += Lucene912PostingsConstants.LEVEL1_NUM_DOCS

                if (docFreq - docCountUpto < Lucene912PostingsConstants.LEVEL1_NUM_DOCS) {
                    level1LastDocID = NO_MORE_DOCS
                    break
                }
                level1LastDocID += input.readVInt()
                level1DocEndFP = input.readVLong() + input.filePointer
                if (level1LastDocID >= target) {
                    if (indexHasFreq) {
                        input.skipBytes(input.readShort().toLong())
                    }
                    break
                }
            }
        }

        private fun skipLevel0To(target: Int) {
            val input = localDocIn
            while (true) {
                prevDocID = level0LastDocID.toLong()
                if (docFreq - docCountUpto >= BLOCK_SIZE) {
                    val skip0NumBytes = input!!.readVLong()
                    val skip0EndFP = input.filePointer + skip0NumBytes
                    val docDelta = Lucene912PostingsConstants.readVInt15(input)
                    level0LastDocID += docDelta
                    if (target <= level0LastDocID) {
                        input.seek(skip0EndFP)
                        break
                    }
                    input.skipBytes(Lucene912PostingsConstants.readVLong15(input))
                    docCountUpto += BLOCK_SIZE
                } else {
                    level0LastDocID = NO_MORE_DOCS
                    break
                }
            }
        }

        private fun refillFullBlock() {
            val input = localDocIn!!
            ForDeltaUtil912.decodeAndPrefixSum(input, prevDocID, docBuffer)
            if (indexHasFreq) {
                freqFP = if (needsFreq) input.filePointer else -1L
                PForUtil912.skip(input)
            }
            docCountUpto += BLOCK_SIZE
            prevDocID = docBuffer[BLOCK_SIZE - 1]
            docBufferUpto = 0
            docBufferSize = BLOCK_SIZE
        }

        private fun refillRemainder() {
            val left = docFreq - docCountUpto
            if (docFreq == 1) {
                docBuffer[0] = singletonDocID.toLong()
                freqBuffer[0] = totalTermFreq
                docBuffer[1] = NO_MORE_DOCS.toLong()
                docCountUpto++
            } else if (left > 0) {
                PostingsUtil912.readVIntBlock(localDocIn!!, docBuffer, freqBuffer, left, indexHasFreq, needsFreq)
                docBuffer[0] += prevDocID
                for (i in 1 until left) docBuffer[i] += docBuffer[i - 1]
                docBuffer[left] = NO_MORE_DOCS.toLong()
                docCountUpto += left
            } else {
                docBuffer[0] = NO_MORE_DOCS.toLong()
            }
            docBufferUpto = 0
            docBufferSize = left
            freqFP = -1L
        }
    }

    private inner class EverythingEnum(
        fieldInfo: ApacheFieldInfo,
        termState: IntBlockTermState,
    ) : PostingsEnum() {
        private val indexHasFreq = fieldInfo.indexOptions.hasFreqs()
        private val indexHasOffsets = fieldInfo.indexOptions.hasOffsets()
        private val indexHasPayloads = fieldInfo.storePayloads
        private val indexHasOffsetsOrPayloads = indexHasOffsets || indexHasPayloads

        private val docFreq = termState.docFreq
        private val totalTermFreq = termState.totalTermFreq
        private val singletonDocID = termState.singletonDocID
        private val localDocIn: IndexInput? = if (docFreq > 1) docIn.clone() else null
        private val localPosIn: IndexInput = posIn!!.clone()
        private val localPayIn: IndexInput? = if (indexHasOffsetsOrPayloads) payIn!!.clone() else null

        private val docBuffer = LongArray(BLOCK_SIZE + 1).apply { this[BLOCK_SIZE] = NO_MORE_DOCS.toLong() }
        private val freqBuffer = LongArray(BLOCK_SIZE + 1)
        private val posDeltaBuffer = LongArray(BLOCK_SIZE)
        private val payloadLengthBuffer = if (indexHasPayloads) LongArray(BLOCK_SIZE) else LongArray(0)
        private val offsetStartDeltaBuffer = if (indexHasOffsets) LongArray(BLOCK_SIZE) else LongArray(0)
        private val offsetLengthBuffer = if (indexHasOffsets) LongArray(BLOCK_SIZE) else LongArray(0)
        private var payloadBytes = if (indexHasPayloads) ByteArray(128) else ByteArray(0)
        private var payloadByteUpto = 0
        private var payloadLength = 0

        private var doc = -1
        private var freq = 0
        private var position = 0
        private var startOffset = -1
        private var endOffset = -1
        private var lastStartOffset = 0

        private var prevDocID = -1L
        private var docCountUpto = 0
        private var docBufferSize = BLOCK_SIZE
        private var docBufferUpto = BLOCK_SIZE

        private var posBufferUpto = BLOCK_SIZE
        private var posPendingCount = 0L
        private val lastPosBlockFP: Long

        private var level0LastDocID = -1
        private var level0PosEndFP = termState.posStartFP
        private var level0BlockPosUpto = 0
        private var level0PayEndFP = termState.payStartFP
        private var level0BlockPayUpto = 0

        private var level1LastDocID = if (docFreq < Lucene912PostingsConstants.LEVEL1_NUM_DOCS) NO_MORE_DOCS else -1
        private var level1DocEndFP = termState.docStartFP
        private var level1DocCountUpto = 0
        private var level1PosEndFP = termState.posStartFP
        private var level1BlockPosUpto = 0
        private var level1PayEndFP = termState.payStartFP
        private var level1BlockPayUpto = 0

        init {
            localPosIn.seek(termState.posStartFP)
            localPayIn?.seek(termState.payStartFP)
            lastPosBlockFP = when {
                totalTermFreq < BLOCK_SIZE -> termState.posStartFP
                totalTermFreq == BLOCK_SIZE.toLong() -> -1L
                else -> termState.posStartFP + termState.lastPosBlockOffset
            }
            if (docFreq in 2 until Lucene912PostingsConstants.LEVEL1_NUM_DOCS) {
                localDocIn!!.seek(termState.docStartFP)
            }
        }

        override fun docID(): Int = doc
        override fun freq(): Int = freq
        override fun startOffset(): Int = startOffset
        override fun endOffset(): Int = endOffset
        override fun payload(): ByteArray? =
            if (!indexHasPayloads || payloadLength == 0) null
            else payloadBytes.copyOfRange(payloadByteUpto - payloadLength, payloadByteUpto)
        override fun cost(): Long = docFreq.toLong()

        override fun nextDoc(): Int {
            if (docBufferUpto == BLOCK_SIZE) {
                moveToNextLevel0Block()
            }
            doc = docBuffer[docBufferUpto].toInt()
            freq = freqBuffer[docBufferUpto].toInt()
            docBufferUpto++
            posPendingCount += freq
            position = 0
            lastStartOffset = 0
            payloadLength = 0
            return doc
        }

        override fun advance(target: Int): Int {
            if (target > level0LastDocID) {
                if (target > level1LastDocID) {
                    skipLevel1To(target)
                }
                skipLevel0To(target)
                refillDocs()
            }
            var next = docBufferUpto
            while (next < docBufferSize && docBuffer[next] < target) {
                next++
            }
            for (i in docBufferUpto..minOf(next, docBufferSize - 1)) {
                posPendingCount += freqBuffer[i]
            }
            if (next >= docBufferSize) {
                doc = NO_MORE_DOCS
                docBufferUpto = docBufferSize
                return NO_MORE_DOCS
            }
            freq = freqBuffer[next].toInt()
            docBufferUpto = next + 1
            position = 0
            lastStartOffset = 0
            payloadLength = 0
            doc = docBuffer[next].toInt()
            return doc
        }

        override fun nextPosition(): Int {
            if (posPendingCount > freq) {
                skipPositions()
                posPendingCount = freq.toLong()
            }
            if (posBufferUpto == BLOCK_SIZE) {
                refillPositions()
                posBufferUpto = 0
            }
            position += posDeltaBuffer[posBufferUpto].toInt()
            if (indexHasPayloads) {
                payloadLength = payloadLengthBuffer[posBufferUpto].toInt()
                payloadByteUpto += payloadLength
            }
            if (indexHasOffsets) {
                startOffset = lastStartOffset + offsetStartDeltaBuffer[posBufferUpto].toInt()
                endOffset = startOffset + offsetLengthBuffer[posBufferUpto].toInt()
                lastStartOffset = startOffset
            }
            posBufferUpto++
            posPendingCount--
            return position
        }

        private fun skipPositions() {
            var toSkip = posPendingCount - freq
            val leftInBlock = BLOCK_SIZE - posBufferUpto
            if (toSkip < leftInBlock) {
                val end = (posBufferUpto + toSkip).toInt()
                if (indexHasPayloads) {
                    for (i in posBufferUpto until end) payloadByteUpto += payloadLengthBuffer[i].toInt()
                }
                posBufferUpto = end
            } else {
                toSkip -= leftInBlock
                while (toSkip >= BLOCK_SIZE) {
                    PForUtil912.skip(localPosIn)
                    if (indexHasPayloads) {
                        val pay = localPayIn!!
                        PForUtil912.skip(pay)
                        pay.skipBytes(pay.readVInt().toLong())
                    }
                    if (indexHasOffsets) {
                        val pay = localPayIn!!
                        PForUtil912.skip(pay)
                        PForUtil912.skip(pay)
                    }
                    toSkip -= BLOCK_SIZE
                }
                refillPositions()
                payloadByteUpto = 0
                val toSkipInt = toSkip.toInt()
                if (indexHasPayloads) {
                    for (i in 0 until toSkipInt) payloadByteUpto += payloadLengthBuffer[i].toInt()
                }
                posBufferUpto = toSkipInt
            }
            position = 0
            lastStartOffset = 0
        }

        private fun ensurePayloadCapacity(needed: Int) {
            if (payloadBytes.size >= needed) return
            var newSize = maxOf(128, payloadBytes.size)
            while (newSize < needed) newSize *= 2
            payloadBytes = payloadBytes.copyOf(newSize)
        }

        private fun refillPositions() {
            if (localPosIn.filePointer == lastPosBlockFP) {
                val count = (totalTermFreq % BLOCK_SIZE).toInt()
                var payloadLen = 0
                var offsetLen = 0
                payloadByteUpto = 0
                for (i in 0 until count) {
                    val code = localPosIn.readVInt()
                    if (indexHasPayloads) {
                        if ((code and 1) != 0) payloadLen = localPosIn.readVInt()
                        payloadLengthBuffer[i] = payloadLen.toLong()
                        posDeltaBuffer[i] = (code ushr 1).toLong()
                        if (payloadLen != 0) {
                            ensurePayloadCapacity(payloadByteUpto + payloadLen)
                            localPosIn.readBytes(payloadBytes, payloadByteUpto, payloadLen)
                            payloadByteUpto += payloadLen
                        }
                    } else {
                        posDeltaBuffer[i] = code.toLong()
                    }
                    if (indexHasOffsets) {
                        val deltaCode = localPosIn.readVInt()
                        if ((deltaCode and 1) != 0) offsetLen = localPosIn.readVInt()
                        offsetStartDeltaBuffer[i] = (deltaCode ushr 1).toLong()
                        offsetLengthBuffer[i] = offsetLen.toLong()
                    }
                }
                payloadByteUpto = 0
            } else {
                PForUtil912.decode(localPosIn, posDeltaBuffer)
                if (indexHasPayloads) {
                    val pay = localPayIn!!
                    PForUtil912.decode(pay, payloadLengthBuffer)
                    val numBytes = pay.readVInt()
                    if (numBytes > 0) {
                        ensurePayloadCapacity(numBytes)
                        pay.readBytes(payloadBytes, 0, numBytes)
                    }
                    payloadByteUpto = 0
                }
                if (indexHasOffsets) {
                    val pay = localPayIn!!
                    PForUtil912.decode(pay, offsetStartDeltaBuffer)
                    PForUtil912.decode(pay, offsetLengthBuffer)
                }
            }
        }

        private fun moveToNextLevel0Block() {
            if (doc == level1LastDocID) {
                skipLevel1To(doc + 1)
            }
            prevDocID = level0LastDocID.toLong()
            if (level0PosEndFP >= localPosIn.filePointer) {
                localPosIn.seek(level0PosEndFP)
                posPendingCount = level0BlockPosUpto.toLong()
                if (indexHasOffsetsOrPayloads) {
                    localPayIn!!.seek(level0PayEndFP)
                    payloadByteUpto = level0BlockPayUpto
                }
                posBufferUpto = BLOCK_SIZE
            }
            if (docFreq - docCountUpto >= BLOCK_SIZE) {
                val input = localDocIn!!
                input.readVLong() // skip0 bytes
                level0LastDocID += Lucene912PostingsConstants.readVInt15(input)
                Lucene912PostingsConstants.readVLong15(input) // block length
                input.skipBytes(input.readVLong()) // impacts
                level0PosEndFP += input.readVLong()
                level0BlockPosUpto = input.readByte().toInt()
                if (indexHasOffsetsOrPayloads) {
                    level0PayEndFP += input.readVLong()
                    level0BlockPayUpto = input.readVInt()
                }
            } else {
                level0LastDocID = NO_MORE_DOCS
            }
            refillDocs()
        }

        private fun skipLevel1To(target: Int) {
            val input = localDocIn!!
            while (true) {
                prevDocID = level1LastDocID.toLong()
                level0LastDocID = level1LastDocID
                input.seek(level1DocEndFP)
                level0PosEndFP = level1PosEndFP
                level0BlockPosUpto = level1BlockPosUpto
                if (indexHasOffsetsOrPayloads) {
                    level0PayEndFP = level1PayEndFP
                    level0BlockPayUpto = level1BlockPayUpto
                }
                docCountUpto = level1DocCountUpto
                level1DocCountUpto += Lucene912PostingsConstants.LEVEL1_NUM_DOCS
                if (docFreq - docCountUpto < Lucene912PostingsConstants.LEVEL1_NUM_DOCS) {
                    level1LastDocID = NO_MORE_DOCS
                    break
                }
                level1LastDocID += input.readVInt()
                level1DocEndFP = input.readVLong() + input.filePointer
                input.readShort() // skip1 length
                input.skipBytes(input.readShort().toLong()) // impacts
                level1PosEndFP += input.readVLong()
                level1BlockPosUpto = input.readByte().toInt()
                if (indexHasOffsetsOrPayloads) {
                    level1PayEndFP += input.readVLong()
                    level1BlockPayUpto = input.readVInt()
                }
                if (level1LastDocID >= target) break
            }
        }

        private fun skipLevel0To(target: Int) {
            val input = localDocIn
            while (true) {
                prevDocID = level0LastDocID.toLong()
                if (level0PosEndFP >= localPosIn.filePointer) {
                    localPosIn.seek(level0PosEndFP)
                    posPendingCount = level0BlockPosUpto.toLong()
                    if (indexHasOffsetsOrPayloads) {
                        localPayIn!!.seek(level0PayEndFP)
                        payloadByteUpto = level0BlockPayUpto
                    }
                    posBufferUpto = BLOCK_SIZE
                } else {
                    for (i in docBufferUpto until BLOCK_SIZE) posPendingCount += freqBuffer[i]
                }
                if (docFreq - docCountUpto >= BLOCK_SIZE) {
                    input!!.readVLong() // skip0 bytes
                    level0LastDocID += Lucene912PostingsConstants.readVInt15(input)
                    val blockLength = Lucene912PostingsConstants.readVLong15(input)
                    val blockEndFP = input.filePointer + blockLength
                    input.skipBytes(input.readVLong()) // impacts
                    level0PosEndFP += input.readVLong()
                    level0BlockPosUpto = input.readByte().toInt()
                    if (indexHasOffsetsOrPayloads) {
                        level0PayEndFP += input.readVLong()
                        level0BlockPayUpto = input.readVInt()
                    }
                    if (target <= level0LastDocID) break
                    input.seek(blockEndFP)
                    docCountUpto += BLOCK_SIZE
                } else {
                    level0LastDocID = NO_MORE_DOCS
                    break
                }
            }
        }

        private fun refillDocs() {
            val left = docFreq - docCountUpto
            if (left >= BLOCK_SIZE) {
                val input = localDocIn!!
                ForDeltaUtil912.decodeAndPrefixSum(input, prevDocID, docBuffer)
                PForUtil912.decode(input, freqBuffer)
                docCountUpto += BLOCK_SIZE
                docBufferSize = BLOCK_SIZE
            } else if (docFreq == 1) {
                docBuffer[0] = singletonDocID.toLong()
                freqBuffer[0] = totalTermFreq
                docBuffer[1] = NO_MORE_DOCS.toLong()
                docCountUpto++
                docBufferSize = 1
            } else if (left > 0) {
                PostingsUtil912.readVIntBlock(localDocIn!!, docBuffer, freqBuffer, left, indexHasFreq, true)
                docBuffer[0] += prevDocID
                for (i in 1 until left) docBuffer[i] += docBuffer[i - 1]
                docBuffer[left] = NO_MORE_DOCS.toLong()
                docCountUpto += left
                docBufferSize = left
            } else {
                docBuffer[0] = NO_MORE_DOCS.toLong()
                docBufferSize = 0
            }
            prevDocID = docBuffer[BLOCK_SIZE - 1]
            docBufferUpto = 0
        }
    }
}
