package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.GroupVInt
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexOutput

/** Constants of the Lucene 10.4+ postings format. */
public object Lucene104PostingsFormat {
    public const val META_EXTENSION: String = "psm"
    public const val DOC_EXTENSION: String = "doc"
    public const val POS_EXTENSION: String = "pos"
    public const val PAY_EXTENSION: String = "pay"
    public const val BLOCK_SIZE: Int = 256
    public const val LEVEL1_FACTOR: Int = 32
    public const val LEVEL1_NUM_DOCS: Int = LEVEL1_FACTOR * BLOCK_SIZE
    internal const val LEVEL1_MASK = LEVEL1_NUM_DOCS - 1
    internal const val TERMS_CODEC = "Lucene104PostingsWriterTerms"
    internal const val META_CODEC = "Lucene104PostingsWriterMeta"
    internal const val DOC_CODEC = "Lucene104PostingsWriterDoc"
    internal const val POS_CODEC = "Lucene104PostingsWriterPos"
    internal const val PAY_CODEC = "Lucene104PostingsWriterPay"
    internal const val VERSION_CURRENT = 0
}

/**
 * Where a term's postings live and how many there are: what the terms dictionary stores per term.
 *
 * @property singletonDocId the only document of a term with document frequency 1, which then has no
 * entry in the `.doc` file; -1 otherwise.
 * @property lastPosBlockOffset offset from [posStartFp] of the term's trailing VInt positions block, or
 * -1 when every position fits in it (total frequency up to one block).
 */
public class IntBlockTermState(
    public var docFreq: Int = 0,
    public var totalTermFreq: Long = 0,
    public var docStartFp: Long = 0,
    public var posStartFp: Long = 0,
    public var payStartFp: Long = 0,
    public var lastPosBlockOffset: Long = -1,
    public var singletonDocId: Int = -1,
) {
    public fun copy(): IntBlockTermState =
        IntBlockTermState(docFreq, totalTermFreq, docStartFp, posStartFp, payStartFp, lastPosBlockOffset, singletonDocId)
}

/** A (frequency, norm) pair that a block's documents can score at most as well as. */
internal data class Impact(val freq: Int, val norm: Long)

/**
 * Tracks the competitive (frequency, norm) pairs of a block, as Lucene's
 * `CompetitiveImpactAccumulator`: a pair is dropped when another has a frequency at least as high and
 * a norm at most as high, comparing norms unsigned.
 */
internal class CompetitiveImpactAccumulator {
    private val maxFreqs = IntArray(256)
    private val others = ArrayList<Impact>() // sorted by freq ascending, then norm unsigned descending

    fun clear() {
        maxFreqs.fill(0)
        others.clear()
    }

    fun add(freq: Int, norm: Long) {
        if (norm in Byte.MIN_VALUE..Byte.MAX_VALUE) {
            val index = norm.toInt() and 0xFF
            maxFreqs[index] = maxOf(maxFreqs[index], freq)
        } else {
            add(Impact(freq, norm), others)
        }
    }

    fun addAll(acc: CompetitiveImpactAccumulator) {
        for (i in maxFreqs.indices) maxFreqs[i] = maxOf(maxFreqs[i], acc.maxFreqs[i])
        for (entry in acc.others) add(entry, others)
    }

    fun competitiveFreqNormPairs(): List<Impact> {
        val impacts = ArrayList<Impact>()
        var maxFreqForLowerNorms = 0
        for (i in maxFreqs.indices) {
            val maxFreq = maxFreqs[i]
            if (maxFreq > maxFreqForLowerNorms) {
                impacts += Impact(maxFreq, i.toByte().toLong())
                maxFreqForLowerNorms = maxFreq
            }
        }
        if (others.isEmpty()) return impacts
        val pairs = ArrayList(others)
        for (impact in impacts) add(impact, pairs)
        return pairs
    }

    private fun compare(a: Impact, b: Impact): Int {
        val c = a.freq.compareTo(b.freq)
        return if (c != 0) c else b.norm.toULong().compareTo(a.norm.toULong())
    }

    private fun add(newEntry: Impact, pairs: ArrayList<Impact>) {
        // ceiling: first entry >= newEntry
        var idx = pairs.indexOfFirst { compare(it, newEntry) >= 0 }
        if (idx == -1) {
            pairs.add(newEntry)
            idx = pairs.size - 1
        } else if (pairs[idx].norm.toULong() <= newEntry.norm.toULong()) {
            return
        } else if (compare(pairs[idx], newEntry) == 0) {
            return
        } else {
            pairs.add(idx, newEntry)
        }
        var i = idx - 1
        while (i >= 0) {
            if (pairs[i].norm.toULong() >= newEntry.norm.toULong()) {
                pairs.removeAt(i)
                i--
            } else {
                break
            }
        }
    }
}

/**
 * Writes postings in the Lucene 10.4+ format (`Lucene104PostingsFormat`), byte-compatible with Lucene's
 * `Lucene104PostingsWriter`.
 *
 * Doc ids are delta-coded in blocks of 256 — packed, as a bit set, or implied when consecutive —
 * frequencies are patched-packed, and each block carries skip data with the competitive (frequency,
 * norm) impacts used for dynamic pruning, with a second skip level every 32 blocks. Positions,
 * payloads and offsets go to `.pos` and `.pay` the same way. The terms dictionary drives it term by
 * term: [setField], [startTerm], then [startDoc]/[addPosition]/[finishDoc] per document, [finishTerm],
 * and [encodeTerm] to write the term's metadata.
 */
public class Lucene104PostingsWriter(
    dir: Directory,
    segment: SegmentInfo,
    private val segmentSuffix: String,
    hasProx: Boolean,
    hasPayloads: Boolean,
    hasOffsets: Boolean,
) : AutoCloseable {
    private val blockSize = Lucene104PostingsFormat.BLOCK_SIZE
    private val segmentId = segment.id
    private val metaOut: IndexOutput = dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene104PostingsFormat.META_EXTENSION))
    private val docOut: IndexOutput = dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene104PostingsFormat.DOC_EXTENSION))
    private val posOut: IndexOutput?
    private val payOut: IndexOutput?

    private val docDeltaBuffer = IntArray(blockSize)
    private val freqBuffer = IntArray(blockSize)
    private var docBufferUpto = 0
    private val posDeltaBuffer = IntArray(blockSize)
    private val payloadLengthBuffer = IntArray(blockSize)
    private val offsetStartDeltaBuffer = IntArray(blockSize)
    private val offsetLengthBuffer = IntArray(blockSize)
    private var posBufferUpto = 0
    private var payloadBytes = ByteArray(128)
    private var payloadByteUpto = 0

    private var docStartFp = 0L
    private var posStartFp = 0L
    private var payStartFp = 0L
    private var level0LastDocId = -1
    private var level0LastPosFp = 0L
    private var level0LastPayFp = 0L
    private var level1LastDocId = -1
    private var level1LastPosFp = 0L
    private var level1LastPayFp = 0L
    private var docId = 0
    private var lastDocId = -1
    private var lastPosition = 0
    private var lastStartOffset = 0
    private var docCount = 0

    private var writeFreqs = false
    private var writePositions = false
    private var writeOffsets = false
    private var writePayloads = false
    private var fieldHasNorms = false
    private var norms: ((Int) -> Long?)? = null
    private var lastState = IntBlockTermState()

    private val level0Impacts = CompetitiveImpactAccumulator()
    private val level1Impacts = CompetitiveImpactAccumulator()
    private var maxNumImpactsAtLevel0 = 0
    private var maxImpactNumBytesAtLevel0 = 0
    private var maxNumImpactsAtLevel1 = 0
    private var maxImpactNumBytesAtLevel1 = 0
    private var scratch = ByteArrayDataOutput()
    private var level0Output = ByteArrayDataOutput()
    private var level1Output = ByteArrayDataOutput()

    init {
        val version = Lucene104PostingsFormat.VERSION_CURRENT
        CodecUtil.writeIndexHeader(metaOut, Lucene104PostingsFormat.META_CODEC, version, segmentId, segmentSuffix)
        CodecUtil.writeIndexHeader(docOut, Lucene104PostingsFormat.DOC_CODEC, version, segmentId, segmentSuffix)
        if (hasProx) {
            posOut = dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene104PostingsFormat.POS_EXTENSION))
            CodecUtil.writeIndexHeader(posOut, Lucene104PostingsFormat.POS_CODEC, version, segmentId, segmentSuffix)
            payOut = if (hasPayloads || hasOffsets) {
                dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene104PostingsFormat.PAY_EXTENSION)).also {
                    CodecUtil.writeIndexHeader(it, Lucene104PostingsFormat.PAY_CODEC, version, segmentId, segmentSuffix)
                }
            } else {
                null
            }
        } else {
            posOut = null
            payOut = null
        }
    }

    /** Returns a fresh [IntBlockTermState] for encoding term dictionary entries. */
    public fun newTermState(): IntBlockTermState = IntBlockTermState()

    /** Writes the postings header the terms dictionary carries in its `.tim` file. */
    public fun init(termsOut: IndexOutput) {
        CodecUtil.writeIndexHeader(termsOut, Lucene104PostingsFormat.TERMS_CODEC, Lucene104PostingsFormat.VERSION_CURRENT, segmentId, segmentSuffix)
        termsOut.writeVInt(blockSize)
    }

    /** Starts writing the terms of [field]. */
    public fun setField(field: FieldInfo) {
        writeFreqs = field.indexOptions.hasFreqs
        writePositions = field.indexOptions.hasPositions
        writeOffsets = field.indexOptions.hasOffsets
        writePayloads = field.storePayloads
        fieldHasNorms = field.hasNorms
        lastState = IntBlockTermState()
    }

    /** Starts a term. [norms] returns a document's norm, or null if it has none. */
    public fun startTerm(norms: ((Int) -> Long?)?) {
        docStartFp = docOut.filePointer
        if (writePositions) {
            posStartFp = posOut!!.filePointer
            level0LastPosFp = posStartFp
            level1LastPosFp = posStartFp
            if (writePayloads || writeOffsets) {
                payStartFp = payOut!!.filePointer
                level0LastPayFp = payStartFp
                level1LastPayFp = payStartFp
            }
        }
        lastDocId = -1
        level0LastDocId = -1
        level1LastDocId = -1
        this.norms = norms
        if (writeFreqs) level0Impacts.clear()
    }

    /** Adds a document with [termDocFreq] occurrences (ignored when frequencies are not indexed). */
    public fun startDoc(doc: Int, termDocFreq: Int) {
        if (docBufferUpto == blockSize) {
            flushDocBlock(false)
            docBufferUpto = 0
        }
        val docDelta = doc - lastDocId
        if (doc < 0 || docDelta <= 0) throw CorruptIndexException("docs out of order ($doc <= $lastDocId )")
        docDeltaBuffer[docBufferUpto] = docDelta
        if (writeFreqs) freqBuffer[docBufferUpto] = termDocFreq
        docId = doc
        lastPosition = 0
        lastStartOffset = 0
        if (writeFreqs) {
            val norm = if (fieldHasNorms) norms?.invoke(doc) ?: 1L else 1L
            level0Impacts.add(termDocFreq, norm)
        }
    }

    /** Adds an occurrence of the current term in the current document. */
    public fun addPosition(position: Int, payload: ByteArray?, startOffset: Int, endOffset: Int) {
        if (position < 0) throw CorruptIndexException("position=$position is < 0")
        posDeltaBuffer[posBufferUpto] = position - lastPosition
        if (writePayloads) {
            if (payload == null || payload.isEmpty()) {
                payloadLengthBuffer[posBufferUpto] = 0
            } else {
                payloadLengthBuffer[posBufferUpto] = payload.size
                if (payloadByteUpto + payload.size > payloadBytes.size) payloadBytes = payloadBytes.copyOf(maxOf(payloadByteUpto + payload.size, payloadBytes.size * 2))
                payload.copyInto(payloadBytes, payloadByteUpto)
                payloadByteUpto += payload.size
            }
        }
        if (writeOffsets) {
            offsetStartDeltaBuffer[posBufferUpto] = startOffset - lastStartOffset
            offsetLengthBuffer[posBufferUpto] = endOffset - startOffset
            lastStartOffset = startOffset
        }
        posBufferUpto++
        lastPosition = position
        if (posBufferUpto == blockSize) {
            val pos = posOut!!
            PForUtil.encode(posDeltaBuffer, pos)
            if (writePayloads) {
                PForUtil.encode(payloadLengthBuffer, payOut!!)
                payOut.writeVInt(payloadByteUpto)
                payOut.writeBytes(payloadBytes, 0, payloadByteUpto)
                payloadByteUpto = 0
            }
            if (writeOffsets) {
                PForUtil.encode(offsetStartDeltaBuffer, payOut!!)
                PForUtil.encode(offsetLengthBuffer, payOut)
            }
            posBufferUpto = 0
        }
    }

    /** Ends the current document. */
    public fun finishDoc() {
        docBufferUpto++
        docCount++
        lastDocId = docId
    }

    private fun flushDocBlock(finishTerm: Boolean) {
        if (docBufferUpto < blockSize) {
            writeVIntBlock(level0Output, docDeltaBuffer, freqBuffer, docBufferUpto, writeFreqs)
        } else {
            if (writeFreqs) {
                val impacts = level0Impacts.competitiveFreqNormPairs()
                maxNumImpactsAtLevel0 = maxOf(maxNumImpactsAtLevel0, impacts.size)
                writeImpacts(impacts, scratch)
                maxImpactNumBytesAtLevel0 = maxOf(maxImpactNumBytesAtLevel0, scratch.size)
                level0Output.writeVLong(scratch.size.toLong())
                level0Output.writeBytes(scratch.toByteArray())
                scratch = ByteArrayDataOutput()
                if (writePositions) {
                    level0Output.writeVLong(posOut!!.filePointer - level0LastPosFp)
                    level0Output.writeByte(posBufferUpto.toByte())
                    level0LastPosFp = posOut.filePointer
                    if (writeOffsets || writePayloads) {
                        level0Output.writeVLong(payOut!!.filePointer - level0LastPayFp)
                        level0Output.writeVInt(payloadByteUpto)
                        level0LastPayFp = payOut.filePointer
                    }
                }
            }
            var numSkipBytes = level0Output.size.toLong()
            var or = 0
            for (i in docDeltaBuffer) or = or or i
            val bitsPerValue = PForCodec.bitsRequired(or)
            val docRange = lastDocId - level0LastDocId
            val numBitSetLongs = (docRange + 63) ushr 6
            val numBitsNextBitsPerValue = minOf(32, bitsPerValue + 1) * blockSize
            when {
                docRange == blockSize -> level0Output.writeByte(0)
                numBitsNextBitsPerValue <= docRange -> {
                    level0Output.writeByte(bitsPerValue.toByte())
                    ForUtil.encode(docDeltaBuffer, bitsPerValue, level0Output)
                }
                else -> {
                    val bits = LongArray(numBitSetLongs)
                    var s = -1
                    for (i in docDeltaBuffer) {
                        s += i
                        bits[s ushr 6] = bits[s ushr 6] or (1L shl (s and 63))
                    }
                    level0Output.writeByte((-numBitSetLongs).toByte())
                    for (word in bits) level0Output.writeLong(word)
                }
            }
            if (writeFreqs) PForUtil.encode(freqBuffer, level0Output)
            writeVLong15(scratch, (docId - level0LastDocId).toLong())
            writeVLong15(scratch, level0Output.size.toLong())
            numSkipBytes += scratch.size
            level1Output.writeVLong(numSkipBytes)
            level1Output.writeBytes(scratch.toByteArray())
            scratch = ByteArrayDataOutput()
        }
        level1Output.writeBytes(level0Output.toByteArray())
        level0Output = ByteArrayDataOutput()
        level0LastDocId = docId
        if (writeFreqs) {
            level1Impacts.addAll(level0Impacts)
            level0Impacts.clear()
        }
        if (docCount and Lucene104PostingsFormat.LEVEL1_MASK == 0) {
            writeLevel1SkipData()
            level1LastDocId = docId
            level1Impacts.clear()
        } else if (finishTerm) {
            docOut.writeBytes(level1Output.toByteArray())
            level1Output = ByteArrayDataOutput()
            level1Impacts.clear()
        }
    }

    private fun writeLevel1SkipData() {
        docOut.writeVInt(docId - level1LastDocId)
        if (writeFreqs) {
            val impacts = level1Impacts.competitiveFreqNormPairs()
            maxNumImpactsAtLevel1 = maxOf(maxNumImpactsAtLevel1, impacts.size)
            writeImpacts(impacts, scratch)
            val numImpactBytes = scratch.size
            maxImpactNumBytesAtLevel1 = maxOf(maxImpactNumBytesAtLevel1, numImpactBytes)
            if (writePositions) {
                scratch.writeVLong(posOut!!.filePointer - level1LastPosFp)
                scratch.writeByte(posBufferUpto.toByte())
                level1LastPosFp = posOut.filePointer
                if (writeOffsets || writePayloads) {
                    scratch.writeVLong(payOut!!.filePointer - level1LastPayFp)
                    scratch.writeVInt(payloadByteUpto)
                    level1LastPayFp = payOut.filePointer
                }
            }
            val level1Len = 2L * 2 + scratch.size + level1Output.size
            docOut.writeVLong(level1Len)
            docOut.writeShort((scratch.size + 2).toShort())
            docOut.writeShort(numImpactBytes.toShort())
            docOut.writeBytes(scratch.toByteArray())
            scratch = ByteArrayDataOutput()
        } else {
            docOut.writeVLong(level1Output.size.toLong())
        }
        docOut.writeBytes(level1Output.toByteArray())
        level1Output = ByteArrayDataOutput()
    }

    /** Ends the current term, filling [state] (whose docFreq and totalTermFreq the caller set). */
    public fun finishTerm(state: IntBlockTermState) {
        val singletonDocId: Int
        if (state.docFreq == 1) {
            singletonDocId = docDeltaBuffer[0] - 1
        } else {
            singletonDocId = -1
            flushDocBlock(true)
        }
        val lastPosBlockOffset: Long
        if (writePositions) {
            val pos = posOut!!
            lastPosBlockOffset = if (state.totalTermFreq > blockSize) pos.filePointer - posStartFp else -1
            if (posBufferUpto > 0) {
                var lastPayloadLength = -1
                var lastOffsetLength = -1
                var payloadBytesReadUpto = 0
                for (i in 0 until posBufferUpto) {
                    val posDelta = posDeltaBuffer[i]
                    if (writePayloads) {
                        val payloadLength = payloadLengthBuffer[i]
                        if (payloadLength != lastPayloadLength) {
                            lastPayloadLength = payloadLength
                            pos.writeVInt((posDelta shl 1) or 1)
                            pos.writeVInt(payloadLength)
                        } else {
                            pos.writeVInt(posDelta shl 1)
                        }
                        if (payloadLength != 0) {
                            pos.writeBytes(payloadBytes, payloadBytesReadUpto, payloadLength)
                            payloadBytesReadUpto += payloadLength
                        }
                    } else {
                        pos.writeVInt(posDelta)
                    }
                    if (writeOffsets) {
                        val delta = offsetStartDeltaBuffer[i]
                        val length = offsetLengthBuffer[i]
                        if (length == lastOffsetLength) {
                            pos.writeVInt(delta shl 1)
                        } else {
                            pos.writeVInt((delta shl 1) or 1)
                            pos.writeVInt(length)
                            lastOffsetLength = length
                        }
                    }
                }
                if (writePayloads) payloadByteUpto = 0
            }
        } else {
            lastPosBlockOffset = -1
        }
        state.docStartFp = docStartFp
        state.posStartFp = posStartFp
        state.payStartFp = payStartFp
        state.singletonDocId = singletonDocId
        state.lastPosBlockOffset = lastPosBlockOffset
        docBufferUpto = 0
        posBufferUpto = 0
        lastDocId = -1
        docCount = 0
    }

    /** Writes [state]'s metadata, delta-coded against the previous term unless [absolute]. */
    public fun encodeTerm(out: DataOutput, state: IntBlockTermState, absolute: Boolean) {
        if (absolute) lastState = IntBlockTermState()
        if (lastState.singletonDocId != -1 && state.singletonDocId != -1 && state.docStartFp == lastState.docStartFp) {
            val delta = state.singletonDocId.toLong() - lastState.singletonDocId
            out.writeVLong((((delta shl 1) xor (delta shr 63)) shl 1) or 0x01)
        } else {
            out.writeVLong((state.docStartFp - lastState.docStartFp) shl 1)
            if (state.singletonDocId != -1) out.writeVInt(state.singletonDocId)
        }
        if (writePositions) {
            out.writeVLong(state.posStartFp - lastState.posStartFp)
            if (writePayloads || writeOffsets) out.writeVLong(state.payStartFp - lastState.payStartFp)
            if (state.lastPosBlockOffset != -1L) out.writeVLong(state.lastPosBlockOffset)
        }
        lastState = state
    }

    override fun close() {
        CodecUtil.writeFooter(docOut)
        posOut?.let { CodecUtil.writeFooter(it) }
        payOut?.let { CodecUtil.writeFooter(it) }
        metaOut.writeInt(maxNumImpactsAtLevel0)
        metaOut.writeInt(maxImpactNumBytesAtLevel0)
        metaOut.writeInt(maxNumImpactsAtLevel1)
        metaOut.writeInt(maxImpactNumBytesAtLevel1)
        metaOut.writeLong(docOut.filePointer)
        if (posOut != null) {
            metaOut.writeLong(posOut.filePointer)
            if (payOut != null) metaOut.writeLong(payOut.filePointer)
        }
        CodecUtil.writeFooter(metaOut)
        metaOut.close()
        docOut.close()
        posOut?.close()
        payOut?.close()
    }

    internal companion object {
        fun writeVLong15(out: DataOutput, v: Long) {
            if (v and 0x7FFFL.inv() == 0L) {
                out.writeShort(v.toInt().toShort())
            } else {
                out.writeShort((0x8000 or (v and 0x7FFF).toInt()).toShort())
                out.writeVLong(v shr 15)
            }
        }

        fun writeImpacts(impacts: List<Impact>, out: DataOutput) {
            var previous = Impact(0, 0)
            for (impact in impacts) {
                val freqDelta = impact.freq - previous.freq - 1
                val normDelta = impact.norm - previous.norm - 1
                if (normDelta == 0L) {
                    out.writeVInt(freqDelta shl 1)
                } else {
                    out.writeVInt((freqDelta shl 1) or 1)
                    out.writeZLong(normDelta)
                }
                previous = impact
            }
        }

        fun writeVIntBlock(out: DataOutput, docBuffer: IntArray, freqBuffer: IntArray, num: Int, writeFreqs: Boolean) {
            if (writeFreqs) for (i in 0 until num) docBuffer[i] = (docBuffer[i] shl 1) or (if (freqBuffer[i] == 1) 1 else 0)
            GroupVInt.write(out, docBuffer, num)
            if (writeFreqs) for (i in 0 until num) if (freqBuffer[i] != 1) out.writeVInt(freqBuffer[i])
        }
    }
}
