package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.index.DocIdSetIterator.Companion.NO_MORE_DOCS
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.Impacts
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.PostingsEnum

internal class Lucene84ForUtil {
    private val tmp = LongArray(BLOCK_SIZE / 2)

    fun numBytes(bitsPerValue: Int): Int = bitsPerValue shl (BLOCK_SIZE_LOG2 - 3)

    fun decode(bitsPerValue: Int, input: DataInput, longs: LongArray) {
        if (bitsPerValue !in 1..32) {
            throw CorruptIndexException("Invalid Lucene84 ForUtil bitsPerValue: $bitsPerValue")
        }
        val primitiveSize = when {
            bitsPerValue <= 8 -> 8
            bitsPerValue <= 16 -> 16
            else -> 32
        }
        val numLongs = (BLOCK_SIZE * primitiveSize) ushr 6
        val numLongsPerShift = bitsPerValue shl 1
        for (i in 0 until numLongsPerShift) {
            tmp[i] = readLELong(input)
        }
        val laneMask = mask(primitiveSize, bitsPerValue)
        var idx = 0
        var shift = primitiveSize - bitsPerValue
        while (shift >= 0) {
            for (i in 0 until numLongsPerShift) {
                longs[idx++] = (tmp[i] ushr shift) and laneMask
            }
            shift -= bitsPerValue
        }
        for (i in idx until numLongs) {
            longs[i] = 0L
        }
        val remainingBitsPerLong = shift + bitsPerValue
        val maskRemaining = mask(primitiveSize, remainingBitsPerLong)
        var tmpIdx = 0
        var remainingBitsPerValue = bitsPerValue
        while (idx < numLongs) {
            if (remainingBitsPerValue >= remainingBitsPerLong) {
                remainingBitsPerValue -= remainingBitsPerLong
                longs[idx] = longs[idx] or ((tmp[tmpIdx++] and maskRemaining) shl remainingBitsPerValue)
                if (remainingBitsPerValue == 0) {
                    idx++
                    remainingBitsPerValue = bitsPerValue
                }
            } else {
                val b1 = remainingBitsPerValue
                val b2 = remainingBitsPerLong - remainingBitsPerValue
                val mask1 = mask(primitiveSize, b1)
                val mask2 = mask(primitiveSize, b2)
                longs[idx] = longs[idx] or ((tmp[tmpIdx] ushr b2) and mask1)
                idx++
                remainingBitsPerValue = bitsPerValue - b2
                longs[idx] = longs[idx] or ((tmp[tmpIdx++] and mask2) shl remainingBitsPerValue)
            }
        }
        when (primitiveSize) {
            8 -> expand8(longs)
            16 -> expand16(longs)
            else -> expand32(longs)
        }
    }

    fun decodeAndPrefixSum(bitsPerValue: Int, input: DataInput, base: Long, longs: LongArray) {
        decode(bitsPerValue, input, longs)
        longs[0] += base
        for (i in 1 until BLOCK_SIZE) {
            longs[i] += longs[i - 1]
        }
    }

    private fun readLELong(input: DataInput): Long {
        val b0 = input.readByte().toLong() and 0xFFL
        val b1 = input.readByte().toLong() and 0xFFL
        val b2 = input.readByte().toLong() and 0xFFL
        val b3 = input.readByte().toLong() and 0xFFL
        val b4 = input.readByte().toLong() and 0xFFL
        val b5 = input.readByte().toLong() and 0xFFL
        val b6 = input.readByte().toLong() and 0xFFL
        val b7 = input.readByte().toLong() and 0xFFL
        return b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24) or
            (b4 shl 32) or (b5 shl 40) or (b6 shl 48) or (b7 shl 56)
    }

    private fun mask(primitiveSize: Int, bits: Int): Long = when (primitiveSize) {
        8 -> masks8[bits]
        16 -> masks16[bits]
        32 -> masks32[bits]
        else -> error("Unsupported primitiveSize: $primitiveSize")
    }

    companion object {
        const val BLOCK_SIZE: Int = 128
        const val BLOCK_SIZE_LOG2: Int = 7

        private val masks8 = LongArray(9) { bits -> expandMask8(bits) }
        private val masks16 = LongArray(17) { bits -> expandMask16(bits) }
        private val masks32 = LongArray(33) { bits -> expandMask32(bits) }

        private fun expandMask32(bits: Int): Long {
            if (bits == 0) return 0L
            val m = if (bits >= 32) 0xFFFFFFFFL else (1L shl bits) - 1L
            return m or (m shl 32)
        }

        private fun expandMask16(bits: Int): Long {
            if (bits == 0) return 0L
            val m = if (bits >= 16) 0xFFFFL else (1L shl bits) - 1L
            val m32 = m or (m shl 16)
            return m32 or (m32 shl 32)
        }

        private fun expandMask8(bits: Int): Long {
            if (bits == 0) return 0L
            val m = if (bits >= 8) 0xFFL else (1L shl bits) - 1L
            val m16 = m or (m shl 8)
            val m32 = m16 or (m16 shl 16)
            return m32 or (m32 shl 32)
        }

        private fun expand8(arr: LongArray) {
            for (i in 0 until 16) {
                val l = arr[i]
                arr[i] = (l ushr 56) and 0xFFL
                arr[16 + i] = (l ushr 48) and 0xFFL
                arr[32 + i] = (l ushr 40) and 0xFFL
                arr[48 + i] = (l ushr 32) and 0xFFL
                arr[64 + i] = (l ushr 24) and 0xFFL
                arr[80 + i] = (l ushr 16) and 0xFFL
                arr[96 + i] = (l ushr 8) and 0xFFL
                arr[112 + i] = l and 0xFFL
            }
        }

        private fun expand16(arr: LongArray) {
            for (i in 0 until 32) {
                val l = arr[i]
                arr[i] = (l ushr 48) and 0xFFFFL
                arr[32 + i] = (l ushr 32) and 0xFFFFL
                arr[64 + i] = (l ushr 16) and 0xFFFFL
                arr[96 + i] = l and 0xFFFFL
            }
        }

        private fun expand32(arr: LongArray) {
            for (i in 0 until 64) {
                val l = arr[i]
                arr[i] = l ushr 32
                arr[64 + i] = l and 0xFFFFFFFFL
            }
        }
    }
}

internal class Lucene84ForDeltaUtil(private val forUtil: Lucene84ForUtil) {
    fun decodeAndPrefixSum(input: DataInput, base: Long, longs: LongArray) {
        val bitsPerValue = input.readByte().toInt() and 0xFF
        if (bitsPerValue == 0) {
            for (i in 0 until Lucene84ForUtil.BLOCK_SIZE) {
                longs[i] = base + i + 1L
            }
        } else {
            forUtil.decodeAndPrefixSum(bitsPerValue, input, base, longs)
        }
    }

    fun skip(input: DataInput) {
        val bitsPerValue = input.readByte().toInt() and 0xFF
        if (bitsPerValue != 0) {
            if (input is IndexInput) {
                input.seek(input.filePointer + forUtil.numBytes(bitsPerValue))
            } else {
                input.skipBytes(forUtil.numBytes(bitsPerValue).toLong())
            }
        }
    }
}

internal class Lucene84PForUtil(private val forUtil: Lucene84ForUtil) {
    fun decode(input: DataInput, longs: LongArray) {
        val token = input.readByte().toInt() and 0xFF
        val bitsPerValue = token and 0x1F
        val numExceptions = token ushr 5
        if (bitsPerValue == 0) {
            longs.fill(input.readVLong(), 0, Lucene84ForUtil.BLOCK_SIZE)
        } else {
            forUtil.decode(bitsPerValue, input, longs)
        }
        for (i in 0 until numExceptions) {
            val pos = input.readByte().toInt() and 0xFF
            val exc = input.readByte().toLong() and 0xFFL
            longs[pos] = longs[pos] or (exc shl bitsPerValue)
        }
    }

    fun skip(input: DataInput) {
        val token = input.readByte().toInt() and 0xFF
        val bitsPerValue = token and 0x1F
        val numExceptions = token ushr 5
        if (bitsPerValue == 0) {
            input.readVLong()
            val extra = (numExceptions shl 1).toLong()
            if (input is IndexInput) input.seek(input.filePointer + extra) else input.skipBytes(extra)
        } else {
            val extra = (forUtil.numBytes(bitsPerValue) + (numExceptions shl 1)).toLong()
            if (input is IndexInput) input.seek(input.filePointer + extra) else input.skipBytes(extra)
        }
    }
}

/**
 * Metadata and postings reader constants for Apache Lucene 8.4–8.11 (`Lucene84PostingsFormat`).
 */
public object Lucene84PostingsFormat {
    /** File extension for document IDs, frequencies, and skip data. */
    public const val DOC_EXTENSION: String = "doc"

    /** File extension for token positions. */
    public const val POS_EXTENSION: String = "pos"

    /** File extension for token payloads and character offsets. */
    public const val PAY_EXTENSION: String = "pay"

    internal const val TERMS_CODEC: String = "Lucene84PostingsWriterTerms"
    internal const val DOC_CODEC: String = "Lucene84PostingsWriterDoc"
    internal const val POS_CODEC: String = "Lucene84PostingsWriterPos"
    internal const val PAY_CODEC: String = "Lucene84PostingsWriterPay"

    internal const val VERSION_START: Int = 0
    internal const val VERSION_COMPRESSED_TERMS_DICT_IDS: Int = 1
    internal const val VERSION_CURRENT: Int = VERSION_COMPRESSED_TERMS_DICT_IDS

    /** Number of postings packed into a single PFOR/ForDelta block. */
    public const val BLOCK_SIZE: Int = Lucene84ForUtil.BLOCK_SIZE

    internal const val MAX_SKIP_LEVELS: Int = 10
}

/**
 * Read-only postings reader compatible with Apache Lucene's `Lucene84PostingsReader`.
 */
internal class Lucene84PostingsReader(
    dir: Directory,
    segment: SegmentInfo,
    fieldInfos: FieldInfos,
    segmentSuffix: String = "",
) : Lucene8xPostingsReader {
    private val docIn: IndexInput
    private val posIn: IndexInput?
    private val payIn: IndexInput?
    private val version: Int

    init {
        var openedDoc: IndexInput? = null
        var openedPos: IndexInput? = null
        var openedPay: IndexInput? = null
        try {
            val docName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene84PostingsFormat.DOC_EXTENSION)
            openedDoc = EndiannessReverserUtil.openInput(dir, docName)
            version = CodecUtil.checkIndexHeader(
                openedDoc,
                Lucene84PostingsFormat.DOC_CODEC,
                Lucene84PostingsFormat.VERSION_START,
                Lucene84PostingsFormat.VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            CodecUtil.retrieveChecksum(openedDoc)

            val hasProx = fieldInfos.any { it.indexOptions.hasPositions }
            if (hasProx) {
                val posName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene84PostingsFormat.POS_EXTENSION)
                openedPos = EndiannessReverserUtil.openInput(dir, posName)
                CodecUtil.checkIndexHeader(
                    openedPos,
                    Lucene84PostingsFormat.POS_CODEC,
                    version,
                    version,
                    segment.id,
                    segmentSuffix,
                )
                CodecUtil.retrieveChecksum(openedPos)

                val hasPayOrOffsets = fieldInfos.any { it.storePayloads || it.indexOptions.hasOffsets }
                if (hasPayOrOffsets) {
                    val payName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene84PostingsFormat.PAY_EXTENSION)
                    openedPay = EndiannessReverserUtil.openInput(dir, payName)
                    CodecUtil.checkIndexHeader(
                        openedPay,
                        Lucene84PostingsFormat.PAY_CODEC,
                        version,
                        version,
                        segment.id,
                        segmentSuffix,
                    )
                    CodecUtil.retrieveChecksum(openedPay)
                }
            }
            docIn = openedDoc
            posIn = openedPos
            payIn = openedPay
        } catch (t: Throwable) {
            try { openedDoc?.close() } catch (s: Throwable) { t.addSuppressed(s) }
            try { openedPos?.close() } catch (s: Throwable) { t.addSuppressed(s) }
            try { openedPay?.close() } catch (s: Throwable) { t.addSuppressed(s) }
            throw t
        }
    }

    override fun init(termsIn: IndexInput, segment: SegmentInfo, segmentSuffix: String) {
        CodecUtil.checkIndexHeader(
            termsIn,
            Lucene84PostingsFormat.TERMS_CODEC,
            Lucene84PostingsFormat.VERSION_START,
            Lucene84PostingsFormat.VERSION_CURRENT,
            segment.id,
            segmentSuffix,
        )
        val indexBlockSize = termsIn.readVInt()
        if (indexBlockSize != Lucene84PostingsFormat.BLOCK_SIZE) {
            throw CorruptIndexException(
                "index-time BLOCK_SIZE ($indexBlockSize) != read-time BLOCK_SIZE (${Lucene84PostingsFormat.BLOCK_SIZE})",
            )
        }
    }

    override fun newTermState(): Lucene8xBlockTermState = Lucene8xBlockTermState()

    override fun decodeTerm(
        input: DataInput,
        fieldInfo: FieldInfo,
        state: Lucene8xBlockTermState,
        absolute: Boolean,
    ) {
        val fieldHasPositions = fieldInfo.indexOptions.hasPositions
        val fieldHasOffsets = fieldInfo.indexOptions.hasOffsets
        val fieldHasPayloads = fieldInfo.storePayloads

        if (absolute) {
            state.docStartFP = 0L
            state.posStartFP = 0L
            state.payStartFP = 0L
        }
        if (version >= Lucene84PostingsFormat.VERSION_COMPRESSED_TERMS_DICT_IDS) {
            val l = input.readVLong()
            if ((l and 0x01L) == 0L) {
                state.docStartFP += l ushr 1
                state.singletonDocID = if (state.docFreq == 1) input.readVInt() else -1
            } else {
                val z = l ushr 1
                state.singletonDocID += ((z ushr 1) xor -(z and 1L)).toInt()
            }
        } else {
            state.docStartFP += input.readVLong()
        }

        if (fieldHasPositions) {
            state.posStartFP += input.readVLong()
            if (fieldHasOffsets || fieldHasPayloads) {
                state.payStartFP += input.readVLong()
            }
        }
        if (version < Lucene84PostingsFormat.VERSION_COMPRESSED_TERMS_DICT_IDS) {
            state.singletonDocID = if (state.docFreq == 1) input.readVInt() else -1
        }
        state.lastPosBlockOffset = if (fieldHasPositions && state.totalTermFreq > Lucene84PostingsFormat.BLOCK_SIZE) {
            input.readVLong()
        } else {
            -1L
        }
        state.skipOffset = if (state.docFreq > Lucene84PostingsFormat.BLOCK_SIZE) {
            input.readVLong()
        } else {
            -1L
        }
    }

    override fun postings(fieldInfo: FieldInfo, state: Lucene8xBlockTermState, flags: Int): PostingsEnum {
        val indexHasPositions = fieldInfo.indexOptions.hasPositions
        return if (!indexHasPositions || !PostingsEnum.featureRequested(flags, PostingsEnum.POSITIONS.toShort())) {
            BlockDocsEnum(fieldInfo, state, flags)
        } else {
            EverythingEnum(fieldInfo, state, flags)
        }
    }

    override fun impacts(fieldInfo: FieldInfo, state: Lucene8xBlockTermState, flags: Int): ImpactsEnum {
        if (state.docFreq <= Lucene84PostingsFormat.BLOCK_SIZE) {
            val delegate = postings(fieldInfo, state, flags)
            val maxFreq = if (fieldInfo.indexOptions.hasFreqs) Int.MAX_VALUE else 1
            return object : ImpactsEnum() {
                private val defaultImpacts = listOf(Impact(maxFreq, 1L))
                override fun docID(): Int = delegate.docID()
                override fun nextDoc(): Int = delegate.nextDoc()
                override fun advance(target: Int): Int = delegate.advance(target)
                override fun cost(): Long = delegate.cost()
                override fun freq(): Int = delegate.freq()
                override fun nextPosition(): Int = delegate.nextPosition()
                override fun startOffset(): Int = delegate.startOffset()
                override fun endOffset(): Int = delegate.endOffset()
                override fun payload(): ByteArray? = delegate.payload()
                override fun advanceShallow(target: Int): Int = NO_MORE_DOCS
                override fun blockImpacts(): List<Impact> = defaultImpacts
            }
        }
        return BlockImpactsEverythingEnum(fieldInfo, state, flags)
    }

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(docIn)
        posIn?.let { CodecUtil.checksumEntireFile(it) }
        payIn?.let { CodecUtil.checksumEntireFile(it) }
    }

    override fun close() {
        var err: Throwable? = null
        for (input in listOfNotNull(docIn, posIn, payIn)) {
            try {
                input.close()
            } catch (t: Throwable) {
                if (err == null) err = t else err.addSuppressed(t)
            }
        }
        if (err != null) throw err
    }

    private fun readVIntBlock(
        input: IndexInput,
        docBuffer: LongArray,
        freqBuffer: LongArray,
        num: Int,
        indexHasFreq: Boolean,
    ) {
        if (indexHasFreq) {
            for (i in 0 until num) {
                val code = input.readVInt()
                docBuffer[i] = (code ushr 1).toLong()
                freqBuffer[i] = if ((code and 1) != 0) 1L else input.readVInt().toLong()
            }
        } else {
            for (i in 0 until num) {
                docBuffer[i] = input.readVInt().toLong()
            }
        }
    }

    private fun prefixSum(buffer: LongArray, num: Int, base: Long) {
        buffer[0] += base
        for (i in 1 until num) {
            buffer[i] += buffer[i - 1]
        }
    }

    private fun findFirstGreater(buffer: LongArray, target: Int, fromIndex: Int): Int {
        var i = fromIndex
        while (buffer[i] < target) {
            i++
        }
        return i
    }

    private inner class BlockDocsEnum(
        fieldInfo: FieldInfo,
        termState: Lucene8xBlockTermState,
        flags: Int,
    ) : PostingsEnum() {
        private val forUtil = Lucene84ForUtil()
        private val forDeltaUtil = Lucene84ForDeltaUtil(forUtil)
        private val pforUtil = Lucene84PForUtil(forUtil)

        private val docBuffer = LongArray(Lucene84PostingsFormat.BLOCK_SIZE + 1).apply {
            this[Lucene84PostingsFormat.BLOCK_SIZE] = NO_MORE_DOCS.toLong()
        }
        private val freqBuffer = LongArray(Lucene84PostingsFormat.BLOCK_SIZE)

        private val indexHasFreq = fieldInfo.indexOptions.hasFreqs
        private val indexHasPos = fieldInfo.indexOptions.hasPositions
        private val indexHasOffsets = fieldInfo.indexOptions.hasOffsets
        private val indexHasPayloads = fieldInfo.storePayloads

        private val docFreq = termState.docFreq
        private val totalTermFreq = if (indexHasFreq) termState.totalTermFreq else docFreq.toLong()
        private val docTermStartFP = termState.docStartFP
        private val skipOffset = termState.skipOffset
        private val singletonDocID = termState.singletonDocID
        private val localDocIn: IndexInput? = if (docFreq > 1) docIn.clone().apply { seek(docTermStartFP) } else null
        private val needsFreq = PostingsEnum.featureRequested(flags, PostingsEnum.FREQS.toShort())

        private var docBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
        private var isFreqsRead = true
        private var blockUpto = 0
        private var doc = -1
        private var accum = 0L
        private var nextSkipDoc = Lucene84PostingsFormat.BLOCK_SIZE - 1
        private var skipper: Lucene50SkipReader? = null
        private var skipped = false

        init {
            if (!indexHasFreq || !needsFreq) {
                freqBuffer.fill(1L)
            }
        }

        override fun docID(): Int = doc
        override fun nextPosition(): Int = -1
        override fun startOffset(): Int = -1
        override fun endOffset(): Int = -1
        override fun cost(): Long = docFreq.toLong()

        override fun freq(): Int {
            if (!isFreqsRead) {
                pforUtil.decode(localDocIn!!, freqBuffer)
                isFreqsRead = true
            }
            return freqBuffer[docBufferUpto - 1].toInt()
        }

        private fun refillDocs() {
            if (!isFreqsRead) {
                pforUtil.skip(localDocIn!!)
                isFreqsRead = true
            }
            val left = docFreq - blockUpto
            if (left >= Lucene84PostingsFormat.BLOCK_SIZE) {
                forDeltaUtil.decodeAndPrefixSum(localDocIn!!, accum, docBuffer)
                if (indexHasFreq) {
                    if (needsFreq) isFreqsRead = false else pforUtil.skip(localDocIn)
                }
                blockUpto += Lucene84PostingsFormat.BLOCK_SIZE
            } else if (docFreq == 1) {
                docBuffer[0] = singletonDocID.toLong()
                freqBuffer[0] = totalTermFreq
                docBuffer[1] = NO_MORE_DOCS.toLong()
                blockUpto++
            } else {
                readVIntBlock(localDocIn!!, docBuffer, freqBuffer, left, indexHasFreq)
                prefixSum(docBuffer, left, accum)
                docBuffer[left] = NO_MORE_DOCS.toLong()
                blockUpto += left
            }
            accum = docBuffer[Lucene84PostingsFormat.BLOCK_SIZE - 1]
            docBufferUpto = 0
        }

        override fun nextDoc(): Int {
            if (docBufferUpto == Lucene84PostingsFormat.BLOCK_SIZE) {
                refillDocs()
            }
            doc = docBuffer[docBufferUpto].toInt()
            docBufferUpto++
            return doc
        }

        override fun advance(target: Int): Int {
            if (docFreq > Lucene84PostingsFormat.BLOCK_SIZE && target > nextSkipDoc) {
                val sk = skipper ?: Lucene50SkipReader(
                    version = Lucene50PostingsFormat.VERSION_IMPACT_SKIP_DATA,
                    skipStream = localDocIn!!.clone(),
                    maxSkipLevels = Lucene84PostingsFormat.MAX_SKIP_LEVELS,
                    hasPos = indexHasPos,
                    hasOffsets = indexHasOffsets,
                    hasPayloads = indexHasPayloads,
                ).also { skipper = it }
                if (!skipped) {
                    sk.init(docTermStartFP + skipOffset, docTermStartFP, 0L, 0L, docFreq)
                    skipped = true
                }
                val newDocUpto = sk.skipTo(target) + 1
                if (newDocUpto >= blockUpto) {
                    blockUpto = newDocUpto
                    docBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
                    accum = sk.getDoc().toLong()
                    localDocIn!!.seek(sk.getDocPointer())
                    isFreqsRead = true
                }
                nextSkipDoc = sk.getNextSkipDoc()
            }
            if (docBufferUpto == Lucene84PostingsFormat.BLOCK_SIZE) {
                refillDocs()
            }
            val next = findFirstGreater(docBuffer, target, docBufferUpto)
            doc = docBuffer[next].toInt()
            docBufferUpto = next + 1
            return doc
        }
    }

    private inner class EverythingEnum(
        fieldInfo: FieldInfo,
        termState: Lucene8xBlockTermState,
        flags: Int,
    ) : PostingsEnum() {
        private val forUtil = Lucene84ForUtil()
        private val forDeltaUtil = Lucene84ForDeltaUtil(forUtil)
        private val pforUtil = Lucene84PForUtil(forUtil)

        private val indexHasOffsets = fieldInfo.indexOptions.hasOffsets
        private val indexHasPayloads = fieldInfo.storePayloads

        private val docBuffer = LongArray(Lucene84PostingsFormat.BLOCK_SIZE + 1).apply {
            this[Lucene84PostingsFormat.BLOCK_SIZE] = NO_MORE_DOCS.toLong()
        }
        private val freqBuffer = LongArray(Lucene84PostingsFormat.BLOCK_SIZE + 1)
        private val posDeltaBuffer = LongArray(Lucene84PostingsFormat.BLOCK_SIZE)
        private val payloadLengthBuffer = if (indexHasPayloads) LongArray(Lucene84PostingsFormat.BLOCK_SIZE) else LongArray(0)
        private val offsetStartDeltaBuffer = if (indexHasOffsets) LongArray(Lucene84PostingsFormat.BLOCK_SIZE) else LongArray(0)
        private val offsetLengthBuffer = if (indexHasOffsets) LongArray(Lucene84PostingsFormat.BLOCK_SIZE) else LongArray(0)

        private var payloadBytes = if (indexHasPayloads) ByteArray(128) else ByteArray(0)
        private var payloadByteUpto = 0
        private var payloadLength = 0
        private var lastPayload: ByteArray? = null

        private var lastStartOffset = 0
        private var startOffset = -1
        private var endOffset = -1

        private val docFreq = termState.docFreq
        private val totalTermFreq = termState.totalTermFreq
        private val docTermStartFP = termState.docStartFP
        private val posTermStartFP = termState.posStartFP
        private val payTermStartFP = termState.payStartFP
        private val skipOffset = termState.skipOffset
        private val singletonDocID = termState.singletonDocID

        private val localDocIn: IndexInput? = if (docFreq > 1) docIn.clone().apply { seek(docTermStartFP) } else null
        private val localPosIn: IndexInput = posIn!!.clone()
        private val localPayIn: IndexInput? = if (indexHasOffsets || indexHasPayloads) payIn!!.clone() else null

        private val needsOffsets = indexHasOffsets && PostingsEnum.featureRequested(flags, PostingsEnum.OFFSETS.toShort())
        private val needsPayloads = indexHasPayloads && (
            PostingsEnum.featureRequested(flags, PostingsEnum.ALL.toShort()) || (flags and (1 shl 6)) != 0
            )

        private var docBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
        private var posBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
        private var blockUpto = 0
        private var doc = -1
        private var accum = 0L
        private var freq = 0
        private var position = 0
        private var posPendingCount = 0
        private var posPendingFP = posTermStartFP
        private var payPendingFP = payTermStartFP
        private val lastPosBlockFP: Long = when {
            totalTermFreq < Lucene84PostingsFormat.BLOCK_SIZE -> posTermStartFP
            totalTermFreq == Lucene84PostingsFormat.BLOCK_SIZE.toLong() -> -1L
            else -> posTermStartFP + termState.lastPosBlockOffset
        }
        private var nextSkipDoc = if (docFreq > Lucene84PostingsFormat.BLOCK_SIZE) Lucene84PostingsFormat.BLOCK_SIZE - 1 else NO_MORE_DOCS
        private var skipper: Lucene50SkipReader? = null
        private var skipped = false

        override fun docID(): Int = doc
        override fun freq(): Int = freq
        override fun startOffset(): Int = startOffset
        override fun endOffset(): Int = endOffset
        override fun payload(): ByteArray? = lastPayload
        override fun cost(): Long = docFreq.toLong()

        private fun refillDocs() {
            val left = docFreq - blockUpto
            if (left >= Lucene84PostingsFormat.BLOCK_SIZE) {
                forDeltaUtil.decodeAndPrefixSum(localDocIn!!, accum, docBuffer)
                pforUtil.decode(localDocIn, freqBuffer)
                blockUpto += Lucene84PostingsFormat.BLOCK_SIZE
            } else if (docFreq == 1) {
                docBuffer[0] = singletonDocID.toLong()
                freqBuffer[0] = totalTermFreq
                docBuffer[1] = NO_MORE_DOCS.toLong()
                blockUpto++
            } else {
                readVIntBlock(localDocIn!!, docBuffer, freqBuffer, left, true)
                prefixSum(docBuffer, left, accum)
                docBuffer[left] = NO_MORE_DOCS.toLong()
                blockUpto += left
            }
            accum = docBuffer[Lucene84PostingsFormat.BLOCK_SIZE - 1]
            docBufferUpto = 0
        }

        private fun refillPositions() {
            if (localPosIn.filePointer == lastPosBlockFP) {
                val count = (totalTermFreq % Lucene84PostingsFormat.BLOCK_SIZE).toInt()
                var curPayloadLen = 0
                var curOffsetLen = 0
                payloadByteUpto = 0
                for (i in 0 until count) {
                    val code = localPosIn.readVInt()
                    if (indexHasPayloads) {
                        if ((code and 1) != 0) curPayloadLen = localPosIn.readVInt()
                        payloadLengthBuffer[i] = curPayloadLen.toLong()
                        posDeltaBuffer[i] = (code ushr 1).toLong()
                        if (curPayloadLen != 0) {
                            if (payloadByteUpto + curPayloadLen > payloadBytes.size) {
                                payloadBytes = payloadBytes.copyOf(maxOf(payloadBytes.size * 2, payloadByteUpto + curPayloadLen))
                            }
                            localPosIn.readBytes(payloadBytes, payloadByteUpto, curPayloadLen)
                            payloadByteUpto += curPayloadLen
                        }
                    } else {
                        posDeltaBuffer[i] = code.toLong()
                    }
                    if (indexHasOffsets) {
                        val deltaCode = localPosIn.readVInt()
                        if ((deltaCode and 1) != 0) curOffsetLen = localPosIn.readVInt()
                        offsetStartDeltaBuffer[i] = (deltaCode ushr 1).toLong()
                        offsetLengthBuffer[i] = curOffsetLen.toLong()
                    }
                }
                payloadByteUpto = 0
            } else {
                pforUtil.decode(localPosIn, posDeltaBuffer)
                if (indexHasPayloads) {
                    if (needsPayloads) {
                        pforUtil.decode(localPayIn!!, payloadLengthBuffer)
                        val numBytes = localPayIn.readVInt()
                        if (numBytes > payloadBytes.size) {
                            payloadBytes = payloadBytes.copyOf(maxOf(payloadBytes.size * 2, numBytes))
                        }
                        if (numBytes > 0) localPayIn.readBytes(payloadBytes, 0, numBytes)
                    } else {
                        pforUtil.skip(localPayIn!!)
                        val numBytes = localPayIn.readVInt()
                        localPayIn.seek(localPayIn.filePointer + numBytes)
                    }
                    payloadByteUpto = 0
                }
                if (indexHasOffsets) {
                    if (needsOffsets) {
                        pforUtil.decode(localPayIn!!, offsetStartDeltaBuffer)
                        pforUtil.decode(localPayIn, offsetLengthBuffer)
                    } else {
                        pforUtil.skip(localPayIn!!)
                        pforUtil.skip(localPayIn)
                    }
                }
            }
        }

        override fun nextDoc(): Int {
            if (docBufferUpto == Lucene84PostingsFormat.BLOCK_SIZE) {
                refillDocs()
            }
            doc = docBuffer[docBufferUpto].toInt()
            freq = freqBuffer[docBufferUpto].toInt()
            posPendingCount += freq
            docBufferUpto++
            position = 0
            lastStartOffset = 0
            lastPayload = null
            return doc
        }

        override fun advance(target: Int): Int {
            if (target > nextSkipDoc) {
                val sk = skipper ?: Lucene50SkipReader(
                    version = Lucene50PostingsFormat.VERSION_IMPACT_SKIP_DATA,
                    skipStream = localDocIn!!.clone(),
                    maxSkipLevels = Lucene84PostingsFormat.MAX_SKIP_LEVELS,
                    hasPos = true,
                    hasOffsets = indexHasOffsets,
                    hasPayloads = indexHasPayloads,
                ).also { skipper = it }
                if (!skipped) {
                    sk.init(docTermStartFP + skipOffset, docTermStartFP, posTermStartFP, payTermStartFP, docFreq)
                    skipped = true
                }
                val newDocUpto = sk.skipTo(target) + 1
                if (newDocUpto > blockUpto - Lucene84PostingsFormat.BLOCK_SIZE + docBufferUpto) {
                    blockUpto = newDocUpto
                    docBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
                    accum = sk.getDoc().toLong()
                    localDocIn!!.seek(sk.getDocPointer())
                    posPendingFP = sk.getPosPointer()
                    payPendingFP = sk.getPayPointer()
                    posPendingCount = sk.getPosBufferUpto()
                    lastStartOffset = 0
                    payloadByteUpto = sk.getPayloadByteUpto()
                }
                nextSkipDoc = sk.getNextSkipDoc()
            }
            if (docBufferUpto == Lucene84PostingsFormat.BLOCK_SIZE) {
                refillDocs()
            }
            var curDoc: Long
            while (true) {
                curDoc = docBuffer[docBufferUpto]
                freq = freqBuffer[docBufferUpto].toInt()
                posPendingCount += freq
                docBufferUpto++
                if (curDoc >= target) break
            }
            position = 0
            lastStartOffset = 0
            lastPayload = null
            doc = curDoc.toInt()
            return doc
        }

        private fun skipPositions() {
            var toSkip = posPendingCount - freq
            val leftInBlock = Lucene84PostingsFormat.BLOCK_SIZE - posBufferUpto
            if (toSkip < leftInBlock) {
                val end = posBufferUpto + toSkip
                while (posBufferUpto < end) {
                    if (indexHasPayloads) payloadByteUpto += payloadLengthBuffer[posBufferUpto].toInt()
                    posBufferUpto++
                }
            } else {
                toSkip -= leftInBlock
                while (toSkip >= Lucene84PostingsFormat.BLOCK_SIZE) {
                    pforUtil.skip(localPosIn)
                    if (indexHasPayloads) {
                        pforUtil.skip(localPayIn!!)
                        val numBytes = localPayIn.readVInt()
                        localPayIn.seek(localPayIn.filePointer + numBytes)
                    }
                    if (indexHasOffsets) {
                        pforUtil.skip(localPayIn!!)
                        pforUtil.skip(localPayIn)
                    }
                    toSkip -= Lucene84PostingsFormat.BLOCK_SIZE
                }
                refillPositions()
                payloadByteUpto = 0
                posBufferUpto = 0
                while (posBufferUpto < toSkip) {
                    if (indexHasPayloads) payloadByteUpto += payloadLengthBuffer[posBufferUpto].toInt()
                    posBufferUpto++
                }
            }
            position = 0
            lastStartOffset = 0
        }

        override fun nextPosition(): Int {
            if (posPendingFP != -1L) {
                localPosIn.seek(posPendingFP)
                posPendingFP = -1L
                if (payPendingFP != -1L && localPayIn != null) {
                    localPayIn.seek(payPendingFP)
                    payPendingFP = -1L
                }
                posBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
            }
            if (posPendingCount > freq) {
                skipPositions()
                posPendingCount = freq
            }
            if (posBufferUpto == Lucene84PostingsFormat.BLOCK_SIZE) {
                refillPositions()
                posBufferUpto = 0
            }
            position += posDeltaBuffer[posBufferUpto].toInt()
            if (indexHasPayloads) {
                payloadLength = payloadLengthBuffer[posBufferUpto].toInt()
                lastPayload = if (needsPayloads && payloadLength > 0) {
                    payloadBytes.copyOfRange(payloadByteUpto, payloadByteUpto + payloadLength)
                } else {
                    null
                }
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
    }

    private inner class BlockImpactsEverythingEnum(
        fieldInfo: FieldInfo,
        termState: Lucene8xBlockTermState,
        flags: Int,
    ) : ImpactsEnum() {
        private val forUtil = Lucene84ForUtil()
        private val forDeltaUtil = Lucene84ForDeltaUtil(forUtil)
        private val pforUtil = Lucene84PForUtil(forUtil)

        private val indexHasFreq = fieldInfo.indexOptions.hasFreqs
        private val indexHasPos = fieldInfo.indexOptions.hasPositions
        private val indexHasOffsets = fieldInfo.indexOptions.hasOffsets
        private val indexHasPayloads = fieldInfo.storePayloads

        private val needsPositions = indexHasPos && PostingsEnum.featureRequested(flags, PostingsEnum.POSITIONS.toShort())
        private val needsOffsets = indexHasOffsets && PostingsEnum.featureRequested(flags, PostingsEnum.OFFSETS.toShort())
        private val needsPayloads = indexHasPayloads && (
            PostingsEnum.featureRequested(flags, PostingsEnum.ALL.toShort()) || (flags and (1 shl 6)) != 0
            )

        private val docBuffer = LongArray(Lucene84PostingsFormat.BLOCK_SIZE + 1).apply {
            this[Lucene84PostingsFormat.BLOCK_SIZE] = NO_MORE_DOCS.toLong()
        }
        private val freqBuffer = LongArray(Lucene84PostingsFormat.BLOCK_SIZE)
        private val posDeltaBuffer = if (needsPositions) LongArray(Lucene84PostingsFormat.BLOCK_SIZE) else LongArray(0)
        private val payloadLengthBuffer = if (needsPositions && indexHasPayloads) LongArray(Lucene84PostingsFormat.BLOCK_SIZE) else LongArray(0)
        private val offsetStartDeltaBuffer = if (needsPositions && indexHasOffsets) LongArray(Lucene84PostingsFormat.BLOCK_SIZE) else LongArray(0)
        private val offsetLengthBuffer = if (needsPositions && indexHasOffsets) LongArray(Lucene84PostingsFormat.BLOCK_SIZE) else LongArray(0)

        private var payloadBytes = if (needsPositions && indexHasPayloads) ByteArray(128) else ByteArray(0)
        private var payloadByteUpto = 0
        private var payloadLength = 0
        private var lastPayload: ByteArray? = null

        private var lastStartOffset = 0
        private var startOffset = -1
        private var endOffset = -1

        private val docFreq = termState.docFreq
        private val totalTermFreq = if (indexHasFreq) termState.totalTermFreq else docFreq.toLong()
        private val docTermStartFP = termState.docStartFP
        private val posTermStartFP = termState.posStartFP
        private val payTermStartFP = termState.payStartFP
        private val lastPosBlockFP: Long = when {
            !needsPositions -> -1L
            totalTermFreq < Lucene84PostingsFormat.BLOCK_SIZE -> posTermStartFP
            totalTermFreq == Lucene84PostingsFormat.BLOCK_SIZE.toLong() -> -1L
            else -> posTermStartFP + termState.lastPosBlockOffset
        }

        private val localDocIn = docIn.clone().apply { seek(docTermStartFP) }
        private val localPosIn = if (needsPositions) posIn!!.clone() else null
        private val localPayIn = if (needsPositions && (needsOffsets || needsPayloads)) payIn!!.clone() else null

        private val skipper = Lucene50ScoreSkipReader(
            version = Lucene50PostingsFormat.VERSION_IMPACT_SKIP_DATA,
            skipStream = localDocIn.clone(),
            maxSkipLevels = Lucene84PostingsFormat.MAX_SKIP_LEVELS,
            hasPos = indexHasPos,
            hasOffsets = indexHasOffsets,
            hasPayloads = indexHasPayloads,
        ).apply {
            init(docTermStartFP + termState.skipOffset, docTermStartFP, posTermStartFP, payTermStartFP, docFreq)
        }

        private var docBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
        private var posBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
        private var docUpto = 0
        private var posDocUpto = 0
        private var doc = -1
        private var accum = 0L
        private var position = 0
        private var posPendingCount = 0
        private var posPendingFP = posTermStartFP
        private var payPendingFP = payTermStartFP
        private var isFreqsRead = true
        private var nextSkipDoc = -1
        private var seekTo = -1L

        init {
            if (!indexHasFreq) freqBuffer.fill(1L)
        }

        override fun docID(): Int = doc
        override fun startOffset(): Int = startOffset
        override fun endOffset(): Int = endOffset
        override fun payload(): ByteArray? = lastPayload
        override fun cost(): Long = docFreq.toLong()

        override fun freq(): Int {
            if (indexHasFreq && !isFreqsRead) {
                pforUtil.decode(localDocIn, freqBuffer)
                isFreqsRead = true
            }
            return freqBuffer[docBufferUpto - 1].toInt()
        }

        private fun refillDocs() {
            if (indexHasFreq) {
                if (!isFreqsRead) {
                    if (needsPositions && posDocUpto < docUpto) {
                        pforUtil.decode(localDocIn, freqBuffer)
                    } else {
                        pforUtil.skip(localDocIn)
                    }
                    isFreqsRead = true
                }
                if (needsPositions) {
                    while (posDocUpto < docUpto) {
                        posPendingCount += freqBuffer[docBufferUpto - (docUpto - posDocUpto)].toInt()
                        posDocUpto++
                    }
                }
            }
            val left = docFreq - docUpto
            if (left >= Lucene84PostingsFormat.BLOCK_SIZE) {
                forDeltaUtil.decodeAndPrefixSum(localDocIn, accum, docBuffer)
                if (indexHasFreq) isFreqsRead = false
            } else {
                readVIntBlock(localDocIn, docBuffer, freqBuffer, left, indexHasFreq)
                prefixSum(docBuffer, left, accum)
                docBuffer[left] = NO_MORE_DOCS.toLong()
            }
            accum = docBuffer[Lucene84PostingsFormat.BLOCK_SIZE - 1]
            docBufferUpto = 0
        }

        private fun refillPositions() {
            val posStream = localPosIn!!
            if (posStream.filePointer == lastPosBlockFP) {
                val count = (totalTermFreq % Lucene84PostingsFormat.BLOCK_SIZE).toInt()
                var curPayloadLen = 0
                var curOffsetLen = 0
                payloadByteUpto = 0
                for (i in 0 until count) {
                    val code = posStream.readVInt()
                    if (indexHasPayloads) {
                        if ((code and 1) != 0) curPayloadLen = posStream.readVInt()
                        payloadLengthBuffer[i] = curPayloadLen.toLong()
                        posDeltaBuffer[i] = (code ushr 1).toLong()
                        if (curPayloadLen != 0) {
                            if (payloadByteUpto + curPayloadLen > payloadBytes.size) {
                                payloadBytes = payloadBytes.copyOf(maxOf(payloadBytes.size * 2, payloadByteUpto + curPayloadLen))
                            }
                            posStream.readBytes(payloadBytes, payloadByteUpto, curPayloadLen)
                            payloadByteUpto += curPayloadLen
                        }
                    } else {
                        posDeltaBuffer[i] = code.toLong()
                    }
                    if (indexHasOffsets) {
                        val deltaCode = posStream.readVInt()
                        if ((deltaCode and 1) != 0) curOffsetLen = posStream.readVInt()
                        offsetStartDeltaBuffer[i] = (deltaCode ushr 1).toLong()
                        offsetLengthBuffer[i] = curOffsetLen.toLong()
                    }
                }
                payloadByteUpto = 0
            } else {
                pforUtil.decode(posStream, posDeltaBuffer)
                if (indexHasPayloads && localPayIn != null) {
                    if (needsPayloads) {
                        pforUtil.decode(localPayIn, payloadLengthBuffer)
                        val numBytes = localPayIn.readVInt()
                        if (numBytes > payloadBytes.size) {
                            payloadBytes = payloadBytes.copyOf(maxOf(payloadBytes.size * 2, numBytes))
                        }
                        if (numBytes > 0) localPayIn.readBytes(payloadBytes, 0, numBytes)
                    } else {
                        pforUtil.skip(localPayIn)
                        val numBytes = localPayIn.readVInt()
                        localPayIn.seek(localPayIn.filePointer + numBytes)
                    }
                    payloadByteUpto = 0
                }
                if (indexHasOffsets && localPayIn != null) {
                    if (needsOffsets) {
                        pforUtil.decode(localPayIn, offsetStartDeltaBuffer)
                        pforUtil.decode(localPayIn, offsetLengthBuffer)
                    } else {
                        pforUtil.skip(localPayIn)
                        pforUtil.skip(localPayIn)
                    }
                }
            }
        }

        override fun advanceShallow(target: Int): Int {
            if (target > nextSkipDoc) {
                val newDocUpto = skipper.skipTo(target) + 1
                if (newDocUpto > docUpto) {
                    docUpto = newDocUpto
                    posDocUpto = docUpto
                    docBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
                    accum = skipper.getDoc().toLong()
                    posPendingFP = skipper.getPosPointer()
                    payPendingFP = skipper.getPayPointer()
                    posPendingCount = skipper.getPosBufferUpto()
                    lastStartOffset = 0
                    payloadByteUpto = skipper.getPayloadByteUpto()
                    seekTo = skipper.getDocPointer()
                }
                nextSkipDoc = skipper.getNextSkipDoc()
            }
            return nextSkipDoc
        }

        override fun blockImpacts(): List<Impact> {
            advanceShallow(doc)
            return skipper.levelImpacts(0)
        }

        override fun getImpacts(): Impacts {
            advanceShallow(doc)
            return skipper.getImpactsSnapshot()
        }

        override fun nextDoc(): Int = advance(doc + 1)

        override fun advance(target: Int): Int {
            if (target > nextSkipDoc) advanceShallow(target)
            if (docUpto == docFreq) {
                doc = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            if (docBufferUpto == Lucene84PostingsFormat.BLOCK_SIZE) {
                if (seekTo >= 0L) {
                    localDocIn.seek(seekTo)
                    seekTo = -1L
                    isFreqsRead = true
                }
                refillDocs()
            }
            var curDoc: Long
            while (true) {
                curDoc = docBuffer[docBufferUpto]
                docBufferUpto++
                docUpto++
                if (curDoc >= target) break
                if (docBufferUpto == Lucene84PostingsFormat.BLOCK_SIZE) {
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
            }
            position = 0
            lastStartOffset = 0
            lastPayload = null
            doc = curDoc.toInt()
            return doc
        }

        private fun skipPositions() {
            var toSkip = posPendingCount - freqBuffer[docBufferUpto - 1].toInt()
            val leftInBlock = Lucene84PostingsFormat.BLOCK_SIZE - posBufferUpto
            if (toSkip < leftInBlock) {
                val end = posBufferUpto + toSkip
                while (posBufferUpto < end) {
                    if (indexHasPayloads) payloadByteUpto += payloadLengthBuffer[posBufferUpto].toInt()
                    posBufferUpto++
                }
            } else {
                toSkip -= leftInBlock
                while (toSkip >= Lucene84PostingsFormat.BLOCK_SIZE) {
                    pforUtil.skip(localPosIn!!)
                    if (indexHasPayloads && localPayIn != null) {
                        pforUtil.skip(localPayIn)
                        val numBytes = localPayIn.readVInt()
                        localPayIn.seek(localPayIn.filePointer + numBytes)
                    }
                    if (indexHasOffsets && localPayIn != null) {
                        pforUtil.skip(localPayIn)
                        pforUtil.skip(localPayIn)
                    }
                    toSkip -= Lucene84PostingsFormat.BLOCK_SIZE
                }
                refillPositions()
                payloadByteUpto = 0
                posBufferUpto = 0
                while (posBufferUpto < toSkip) {
                    if (indexHasPayloads) payloadByteUpto += payloadLengthBuffer[posBufferUpto].toInt()
                    posBufferUpto++
                }
            }
            position = 0
            lastStartOffset = 0
        }

        override fun nextPosition(): Int {
            if (!needsPositions) return -1
            if (indexHasFreq && !isFreqsRead) {
                pforUtil.decode(localDocIn, freqBuffer)
                isFreqsRead = true
            }
            if (indexHasFreq) {
                while (posDocUpto < docUpto) {
                    posPendingCount += freqBuffer[docBufferUpto - (docUpto - posDocUpto)].toInt()
                    posDocUpto++
                }
            }
            if (posPendingFP != -1L) {
                localPosIn!!.seek(posPendingFP)
                posPendingFP = -1L
                if (payPendingFP != -1L && localPayIn != null) {
                    localPayIn.seek(payPendingFP)
                    payPendingFP = -1L
                }
                posBufferUpto = Lucene84PostingsFormat.BLOCK_SIZE
            }
            if (posPendingCount > freqBuffer[docBufferUpto - 1].toInt()) {
                skipPositions()
                posPendingCount = freqBuffer[docBufferUpto - 1].toInt()
            }
            if (posBufferUpto == Lucene84PostingsFormat.BLOCK_SIZE) {
                refillPositions()
                posBufferUpto = 0
            }
            position += posDeltaBuffer[posBufferUpto].toInt()
            if (indexHasPayloads) {
                payloadLength = payloadLengthBuffer[posBufferUpto].toInt()
                lastPayload = if (needsPayloads && payloadLength > 0) {
                    payloadBytes.copyOfRange(payloadByteUpto, payloadByteUpto + payloadLength)
                } else {
                    null
                }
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
    }
}
