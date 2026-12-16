package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.PackedInts
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.codecs.MultiLevelSkipListReader
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.index.DocIdSetIterator.Companion.NO_MORE_DOCS
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.Impacts
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.PostingsEnum

internal class Lucene8xBlockTermState {
    var docFreq: Int = 0
    var totalTermFreq: Long = 0L
    var termBlockOrd: Int = 0
    var blockFilePointer: Long = 0L
    var docStartFP: Long = 0L
    var posStartFP: Long = 0L
    var payStartFP: Long = 0L
    var lastPosBlockOffset: Long = -1L
    var singletonDocID: Int = -1
    var skipOffset: Long = -1L

    fun copyFrom(other: Lucene8xBlockTermState) {
        docFreq = other.docFreq
        totalTermFreq = other.totalTermFreq
        termBlockOrd = other.termBlockOrd
        blockFilePointer = other.blockFilePointer
        docStartFP = other.docStartFP
        posStartFP = other.posStartFP
        payStartFP = other.payStartFP
        lastPosBlockOffset = other.lastPosBlockOffset
        singletonDocID = other.singletonDocID
        skipOffset = other.skipOffset
    }

    fun clone(): Lucene8xBlockTermState = Lucene8xBlockTermState().also { it.copyFrom(this) }
}

internal interface Lucene8xPostingsReader : AutoCloseable {
    fun init(termsIn: IndexInput, segment: SegmentInfo, segmentSuffix: String)
    fun newTermState(): Lucene8xBlockTermState
    fun decodeTerm(input: DataInput, fieldInfo: FieldInfo, state: Lucene8xBlockTermState, absolute: Boolean)
    fun postings(fieldInfo: FieldInfo, state: Lucene8xBlockTermState, flags: Int): PostingsEnum
    fun impacts(fieldInfo: FieldInfo, state: Lucene8xBlockTermState, flags: Int): ImpactsEnum
    fun checkIntegrity()
}

internal class Lucene50ForUtil(input: DataInput) {
    private val encodedSizes = IntArray(33)
    private val decoders = arrayOfNulls<PackedInts.Decoder>(33)
    private val iterations = IntArray(33)

    init {
        val packedIntsVersion = input.readVInt()
        PackedInts.checkVersion(packedIntsVersion)
        for (bpv in 1..32) {
            val code = input.readVInt()
            val formatId = code ushr 5
            val bitsPerValue = (code and 31) + 1
            val format = when (formatId) {
                0 -> PackedInts.Format.PACKED
                1 -> PackedInts.Format.PACKED_SINGLE_BLOCK
                else -> throw CorruptIndexException("Unknown PackedInts format id: $formatId")
            }
            val decoder = PackedInts.getDecoder(format, packedIntsVersion, bitsPerValue)
            encodedSizes[bpv] = format.byteCount(packedIntsVersion, BLOCK_SIZE, bitsPerValue).toInt()
            decoders[bpv] = decoder
            iterations[bpv] = (BLOCK_SIZE + decoder.byteValueCount() - 1) / decoder.byteValueCount()
        }
    }

    fun readBlock(input: IndexInput, encoded: ByteArray, decoded: IntArray) {
        val numBits = input.readByte().toInt() and 0xFF
        if (numBits == ALL_VALUES_EQUAL) {
            val value = input.readVInt()
            decoded.fill(value, 0, BLOCK_SIZE)
            return
        }
        if (numBits > 32) throw CorruptIndexException("Invalid ForUtil numBits: $numBits")
        val encodedSize = encodedSizes[numBits]
        input.readBytes(encoded, 0, encodedSize)
        decoders[numBits]!!.decode(encoded, 0, decoded, 0, iterations[numBits])
    }

    fun skipBlock(input: IndexInput) {
        val numBits = input.readByte().toInt() and 0xFF
        if (numBits == ALL_VALUES_EQUAL) {
            input.readVInt()
            return
        }
        if (numBits > 32) throw CorruptIndexException("Invalid ForUtil numBits: $numBits")
        input.seek(input.filePointer + encodedSizes[numBits])
    }

    companion object {
        const val BLOCK_SIZE: Int = 128
        const val ALL_VALUES_EQUAL: Int = 0
        const val MAX_ENCODED_SIZE: Int = BLOCK_SIZE * 4
        const val MAX_DATA_SIZE: Int = 256
    }
}

internal open class Lucene50SkipReader(
    private val version: Int,
    skipStream: IndexInput,
    maxSkipLevels: Int,
    hasPos: Boolean,
    hasOffsets: Boolean,
    hasPayloads: Boolean,
) : MultiLevelSkipListReader(skipStream, maxSkipLevels, Lucene50PostingsFormat.BLOCK_SIZE, 8) {
    private val docPointer = LongArray(maxSkipLevels)
    private val posPointer: LongArray? = if (hasPos) LongArray(maxSkipLevels) else null
    private val payPointer: LongArray? = if (hasPos && (hasOffsets || hasPayloads)) LongArray(maxSkipLevels) else null
    private val posBufferUpto: IntArray? = if (hasPos) IntArray(maxSkipLevels) else null
    private val payloadByteUpto: IntArray? = if (hasPos && hasPayloads) IntArray(maxSkipLevels) else null

    private var lastPosPointer: Long = 0L
    private var lastPayPointer: Long = 0L
    private var lastPayloadByteUpto: Int = 0
    private var lastDocPointer: Long = 0L
    private var lastPosBufferUpto: Int = 0

    protected open fun trim(df: Int): Int =
        if (df % Lucene50PostingsFormat.BLOCK_SIZE == 0) df - 1 else df

    fun init(
        skipPointer: Long,
        docBasePointer: Long,
        posBasePointer: Long,
        payBasePointer: Long,
        df: Int,
    ) {
        super.init(skipPointer, trim(df))
        lastDocPointer = docBasePointer
        lastPosPointer = posBasePointer
        lastPayPointer = payBasePointer
        docPointer.fill(docBasePointer)
        posPointer?.fill(posBasePointer)
        payPointer?.fill(payBasePointer)
    }

    fun getDocPointer(): Long = lastDocPointer
    fun getPosPointer(): Long = lastPosPointer
    fun getPosBufferUpto(): Int = lastPosBufferUpto
    fun getPayPointer(): Long = lastPayPointer
    fun getPayloadByteUpto(): Int = lastPayloadByteUpto
    fun getNextSkipDoc(): Int = skipDoc[0]

    override fun seekChild(level: Int) {
        super.seekChild(level)
        docPointer[level] = lastDocPointer
        posPointer?.let {
            it[level] = lastPosPointer
            posBufferUpto!![level] = lastPosBufferUpto
            payloadByteUpto?.set(level, lastPayloadByteUpto)
            payPointer?.set(level, lastPayPointer)
        }
    }

    override fun setLastSkipData(level: Int) {
        super.setLastSkipData(level)
        lastDocPointer = docPointer[level]
        posPointer?.let {
            lastPosPointer = it[level]
            lastPosBufferUpto = posBufferUpto!![level]
            payPointer?.let { p -> lastPayPointer = p[level] }
            payloadByteUpto?.let { pb -> lastPayloadByteUpto = pb[level] }
        }
    }

    override fun readSkipData(level: Int, skipStream: IndexInput): Int {
        val delta = skipStream.readVInt()
        docPointer[level] += skipStream.readVLong()
        posPointer?.let {
            it[level] += skipStream.readVLong()
            posBufferUpto!![level] = skipStream.readVInt()
            payloadByteUpto?.set(level, skipStream.readVInt())
            payPointer?.let { p -> p[level] += skipStream.readVLong() }
        }
        readImpacts(level, skipStream)
        return delta
    }

    protected open fun readImpacts(level: Int, skipStream: IndexInput) {
        if (version >= Lucene50PostingsFormat.VERSION_IMPACT_SKIP_DATA) {
            skipStream.skipBytes(skipStream.readVInt().toLong())
        }
    }
}

internal class Lucene50ScoreSkipReader(
    version: Int,
    skipStream: IndexInput,
    maxSkipLevels: Int,
    hasPos: Boolean,
    hasOffsets: Boolean,
    hasPayloads: Boolean,
) : Lucene50SkipReader(version, skipStream, maxSkipLevels, hasPos, hasOffsets, hasPayloads) {
    private val impactData = Array(maxSkipLevels) { ByteArray(0) }
    private val impactDataLength = IntArray(maxSkipLevels)
    private val badi = ByteArrayDataInput(ByteArray(0))
    private var numLevels = 1
    private val perLevelImpacts = Array(maxSkipLevels) { listOf(Impact(Int.MAX_VALUE, 1L)) }

    init {
        require(version >= Lucene50PostingsFormat.VERSION_IMPACT_SKIP_DATA) {
            "Cannot read score impacts on Lucene50 version $version"
        }
    }

    override fun skipTo(target: Int): Int {
        val result = super.skipTo(target)
        if (numberOfSkipLevels > 0) {
            numLevels = numberOfSkipLevels
        } else {
            numLevels = 1
            perLevelImpacts[0] = DEFAULT_IMPACTS
            impactDataLength[0] = 0
        }
        return result
    }

    fun getImpactsSnapshot(): Impacts = object : Impacts() {
        override fun numLevels(): Int = numLevels
        override fun getDocIdUpTo(level: Int): Int = skipDoc[level]
        override fun getImpacts(level: Int): List<Impact> = levelImpacts(level)
    }

    fun levelImpacts(level: Int): List<Impact> {
        if (impactDataLength[level] > 0) {
            badi.reset(impactData[level], 0, impactDataLength[level])
            perLevelImpacts[level] = readImpactsList(badi)
            impactDataLength[level] = 0
        }
        return perLevelImpacts[level]
    }

    override fun readImpacts(level: Int, skipStream: IndexInput) {
        val length = skipStream.readVInt()
        if (impactData[level].size < length) {
            impactData[level] = ByteArray(length)
        }
        skipStream.readBytes(impactData[level], 0, length)
        impactDataLength[level] = length
    }

    companion object {
        private val DEFAULT_IMPACTS = listOf(Impact(Int.MAX_VALUE, 1L))

        fun readImpactsList(input: ByteArrayDataInput): List<Impact> {
            val out = ArrayList<Impact>()
            var freq = 0
            var norm = 0L
            while (input.position < input.length()) {
                val freqDelta = input.readVInt()
                if ((freqDelta and 0x01) != 0) {
                    freq += 1 + (freqDelta ushr 1)
                    norm += 1L + input.readZLong()
                } else {
                    freq += 1 + (freqDelta ushr 1)
                    norm += 1L
                }
                out += Impact(freq, norm)
            }
            return out
        }
    }
}

/**
 * Metadata and postings reader constants for Apache Lucene 5.0–8.3 (`Lucene50PostingsFormat`).
 */
public object Lucene50PostingsFormat {
    /** File extension for document IDs, frequencies, and skip data. */
    public const val DOC_EXTENSION: String = "doc"

    /** File extension for token positions. */
    public const val POS_EXTENSION: String = "pos"

    /** File extension for token payloads and character offsets. */
    public const val PAY_EXTENSION: String = "pay"

    internal const val TERMS_CODEC: String = "Lucene50PostingsWriterTerms"
    internal const val DOC_CODEC: String = "Lucene50PostingsWriterDoc"
    internal const val POS_CODEC: String = "Lucene50PostingsWriterPos"
    internal const val PAY_CODEC: String = "Lucene50PostingsWriterPay"

    internal const val VERSION_START: Int = 0
    internal const val VERSION_IMPACT_SKIP_DATA: Int = 1
    internal const val VERSION_CURRENT: Int = VERSION_IMPACT_SKIP_DATA

    /** Number of postings packed into a single FOR block. */
    public const val BLOCK_SIZE: Int = Lucene50ForUtil.BLOCK_SIZE

    internal const val MAX_SKIP_LEVELS: Int = 10
}

/**
 * Read-only postings reader compatible with Apache Lucene's `Lucene50PostingsReader`.
 */
internal class Lucene50PostingsReader(
    dir: Directory,
    segment: SegmentInfo,
    fieldInfos: FieldInfos,
    segmentSuffix: String = "",
) : Lucene8xPostingsReader {
    private val docIn: IndexInput
    private val posIn: IndexInput?
    private val payIn: IndexInput?
    private val forUtil: Lucene50ForUtil
    private val version: Int

    init {
        var openedDoc: IndexInput? = null
        var openedPos: IndexInput? = null
        var openedPay: IndexInput? = null
        try {
            val docName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene50PostingsFormat.DOC_EXTENSION)
            openedDoc = EndiannessReverserUtil.openInput(dir, docName)
            version = CodecUtil.checkIndexHeader(
                openedDoc,
                Lucene50PostingsFormat.DOC_CODEC,
                Lucene50PostingsFormat.VERSION_START,
                Lucene50PostingsFormat.VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            forUtil = Lucene50ForUtil(openedDoc)
            CodecUtil.retrieveChecksum(openedDoc)

            val hasProx = fieldInfos.any { it.indexOptions.hasPositions }
            if (hasProx) {
                val posName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene50PostingsFormat.POS_EXTENSION)
                openedPos = EndiannessReverserUtil.openInput(dir, posName)
                CodecUtil.checkIndexHeader(
                    openedPos,
                    Lucene50PostingsFormat.POS_CODEC,
                    version,
                    version,
                    segment.id,
                    segmentSuffix,
                )
                CodecUtil.retrieveChecksum(openedPos)

                val hasPayOrOffsets = fieldInfos.any { it.storePayloads || it.indexOptions.hasOffsets }
                if (hasPayOrOffsets) {
                    val payName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene50PostingsFormat.PAY_EXTENSION)
                    openedPay = EndiannessReverserUtil.openInput(dir, payName)
                    CodecUtil.checkIndexHeader(
                        openedPay,
                        Lucene50PostingsFormat.PAY_CODEC,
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
            Lucene50PostingsFormat.TERMS_CODEC,
            Lucene50PostingsFormat.VERSION_START,
            Lucene50PostingsFormat.VERSION_CURRENT,
            segment.id,
            segmentSuffix,
        )
        val indexBlockSize = termsIn.readVInt()
        if (indexBlockSize != Lucene50PostingsFormat.BLOCK_SIZE) {
            throw CorruptIndexException(
                "index-time BLOCK_SIZE ($indexBlockSize) != read-time BLOCK_SIZE (${Lucene50PostingsFormat.BLOCK_SIZE})",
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
        state.docStartFP += input.readVLong()
        if (fieldHasPositions) {
            state.posStartFP += input.readVLong()
            if (fieldHasOffsets || fieldHasPayloads) {
                state.payStartFP += input.readVLong()
            }
        }
        state.singletonDocID = if (state.docFreq == 1) input.readVInt() else -1
        state.lastPosBlockOffset = if (fieldHasPositions && state.totalTermFreq > Lucene50PostingsFormat.BLOCK_SIZE) {
            input.readVLong()
        } else {
            -1L
        }
        state.skipOffset = if (state.docFreq > Lucene50PostingsFormat.BLOCK_SIZE) {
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
        if (state.docFreq <= Lucene50PostingsFormat.BLOCK_SIZE ||
            version < Lucene50PostingsFormat.VERSION_IMPACT_SKIP_DATA
        ) {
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
        docBuffer: IntArray,
        freqBuffer: IntArray,
        num: Int,
        indexHasFreq: Boolean,
    ) {
        if (indexHasFreq) {
            for (i in 0 until num) {
                val code = input.readVInt()
                docBuffer[i] = code ushr 1
                freqBuffer[i] = if ((code and 1) != 0) 1 else input.readVInt()
            }
        } else {
            for (i in 0 until num) {
                docBuffer[i] = input.readVInt()
            }
        }
    }

    private inner class BlockDocsEnum(
        fieldInfo: FieldInfo,
        termState: Lucene8xBlockTermState,
        flags: Int,
    ) : PostingsEnum() {
        private val encoded = ByteArray(Lucene50ForUtil.MAX_ENCODED_SIZE)
        private val docDeltaBuffer = IntArray(Lucene50ForUtil.MAX_DATA_SIZE)
        private val freqBuffer = IntArray(Lucene50ForUtil.MAX_DATA_SIZE)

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

        private var docBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
        private var isFreqsRead = true
        private var docUpto = 0
        private var doc = -1
        private var accum = 0
        private var nextSkipDoc = Lucene50PostingsFormat.BLOCK_SIZE - 1
        private var skipper: Lucene50SkipReader? = null
        private var skipped = false

        init {
            if (!indexHasFreq || !needsFreq) {
                freqBuffer.fill(1)
            }
        }

        override fun docID(): Int = doc
        override fun nextPosition(): Int = -1
        override fun startOffset(): Int = -1
        override fun endOffset(): Int = -1
        override fun cost(): Long = docFreq.toLong()

        override fun freq(): Int {
            if (!isFreqsRead) {
                forUtil.readBlock(localDocIn!!, encoded, freqBuffer)
                isFreqsRead = true
            }
            return freqBuffer[docBufferUpto - 1]
        }

        private fun refillDocs() {
            if (!isFreqsRead) {
                forUtil.skipBlock(localDocIn!!)
                isFreqsRead = true
            }
            val left = docFreq - docUpto
            if (left >= Lucene50PostingsFormat.BLOCK_SIZE) {
                forUtil.readBlock(localDocIn!!, encoded, docDeltaBuffer)
                if (indexHasFreq) {
                    if (needsFreq) {
                        isFreqsRead = false
                    } else {
                        forUtil.skipBlock(localDocIn)
                    }
                }
            } else if (docFreq == 1) {
                docDeltaBuffer[0] = singletonDocID
                freqBuffer[0] = totalTermFreq.toInt()
            } else {
                readVIntBlock(localDocIn!!, docDeltaBuffer, freqBuffer, left, indexHasFreq)
            }
            docBufferUpto = 0
        }

        override fun nextDoc(): Int {
            if (docUpto == docFreq) {
                doc = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            if (docBufferUpto == Lucene50PostingsFormat.BLOCK_SIZE) {
                refillDocs()
            }
            accum += docDeltaBuffer[docBufferUpto]
            docUpto++
            doc = accum
            docBufferUpto++
            return doc
        }

        override fun advance(target: Int): Int {
            if (docFreq > Lucene50PostingsFormat.BLOCK_SIZE && target > nextSkipDoc) {
                val sk = skipper ?: Lucene50SkipReader(
                    version = version,
                    skipStream = localDocIn!!.clone(),
                    maxSkipLevels = Lucene50PostingsFormat.MAX_SKIP_LEVELS,
                    hasPos = indexHasPos,
                    hasOffsets = indexHasOffsets,
                    hasPayloads = indexHasPayloads,
                ).also { skipper = it }
                if (!skipped) {
                    sk.init(docTermStartFP + skipOffset, docTermStartFP, 0L, 0L, docFreq)
                    skipped = true
                }
                val newDocUpto = sk.skipTo(target) + 1
                if (newDocUpto > docUpto) {
                    docUpto = newDocUpto
                    docBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
                    accum = sk.getDoc()
                    localDocIn!!.seek(sk.getDocPointer())
                    isFreqsRead = true
                }
                nextSkipDoc = sk.getNextSkipDoc()
            }
            if (docUpto == docFreq) {
                doc = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            if (docBufferUpto == Lucene50PostingsFormat.BLOCK_SIZE) {
                refillDocs()
            }
            while (true) {
                accum += docDeltaBuffer[docBufferUpto]
                docUpto++
                if (accum >= target) break
                docBufferUpto++
                if (docUpto == docFreq) {
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
            }
            docBufferUpto++
            doc = accum
            return doc
        }
    }

    private inner class EverythingEnum(
        fieldInfo: FieldInfo,
        termState: Lucene8xBlockTermState,
        flags: Int,
    ) : PostingsEnum() {
        private val indexHasOffsets = fieldInfo.indexOptions.hasOffsets
        private val indexHasPayloads = fieldInfo.storePayloads
        private val encoded = ByteArray(Lucene50ForUtil.MAX_ENCODED_SIZE)

        private val docDeltaBuffer = IntArray(Lucene50ForUtil.MAX_DATA_SIZE)
        private val freqBuffer = IntArray(Lucene50ForUtil.MAX_DATA_SIZE)
        private val posDeltaBuffer = IntArray(Lucene50ForUtil.MAX_DATA_SIZE)
        private val payloadLengthBuffer = if (indexHasPayloads) IntArray(Lucene50ForUtil.MAX_DATA_SIZE) else IntArray(0)
        private val offsetStartDeltaBuffer = if (indexHasOffsets) IntArray(Lucene50ForUtil.MAX_DATA_SIZE) else IntArray(0)
        private val offsetLengthBuffer = if (indexHasOffsets) IntArray(Lucene50ForUtil.MAX_DATA_SIZE) else IntArray(0)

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

        private var docBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
        private var posBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
        private var docUpto = 0
        private var doc = -1
        private var accum = 0
        private var freq = 0
        private var position = 0
        private var posPendingCount = 0
        private var posPendingFP = posTermStartFP
        private var payPendingFP = payTermStartFP
        private val lastPosBlockFP: Long = when {
            totalTermFreq < Lucene50PostingsFormat.BLOCK_SIZE -> posTermStartFP
            totalTermFreq == Lucene50PostingsFormat.BLOCK_SIZE.toLong() -> -1L
            else -> posTermStartFP + termState.lastPosBlockOffset
        }
        private var nextSkipDoc = if (docFreq > Lucene50PostingsFormat.BLOCK_SIZE) Lucene50PostingsFormat.BLOCK_SIZE - 1 else NO_MORE_DOCS
        private var skipper: Lucene50SkipReader? = null
        private var skipped = false

        override fun docID(): Int = doc
        override fun freq(): Int = freq
        override fun startOffset(): Int = startOffset
        override fun endOffset(): Int = endOffset
        override fun payload(): ByteArray? = lastPayload
        override fun cost(): Long = docFreq.toLong()

        private fun refillDocs() {
            val left = docFreq - docUpto
            if (left >= Lucene50PostingsFormat.BLOCK_SIZE) {
                forUtil.readBlock(localDocIn!!, encoded, docDeltaBuffer)
                forUtil.readBlock(localDocIn, encoded, freqBuffer)
            } else if (docFreq == 1) {
                docDeltaBuffer[0] = singletonDocID
                freqBuffer[0] = totalTermFreq.toInt()
            } else {
                readVIntBlock(localDocIn!!, docDeltaBuffer, freqBuffer, left, true)
            }
            docBufferUpto = 0
        }

        private fun refillPositions() {
            if (localPosIn.filePointer == lastPosBlockFP) {
                val count = (totalTermFreq % Lucene50PostingsFormat.BLOCK_SIZE).toInt()
                var curPayloadLen = 0
                var curOffsetLen = 0
                payloadByteUpto = 0
                for (i in 0 until count) {
                    val code = localPosIn.readVInt()
                    if (indexHasPayloads) {
                        if ((code and 1) != 0) curPayloadLen = localPosIn.readVInt()
                        payloadLengthBuffer[i] = curPayloadLen
                        posDeltaBuffer[i] = code ushr 1
                        if (curPayloadLen != 0) {
                            if (payloadByteUpto + curPayloadLen > payloadBytes.size) {
                                payloadBytes = payloadBytes.copyOf(maxOf(payloadBytes.size * 2, payloadByteUpto + curPayloadLen))
                            }
                            localPosIn.readBytes(payloadBytes, payloadByteUpto, curPayloadLen)
                            payloadByteUpto += curPayloadLen
                        }
                    } else {
                        posDeltaBuffer[i] = code
                    }
                    if (indexHasOffsets) {
                        val deltaCode = localPosIn.readVInt()
                        if ((deltaCode and 1) != 0) curOffsetLen = localPosIn.readVInt()
                        offsetStartDeltaBuffer[i] = deltaCode ushr 1
                        offsetLengthBuffer[i] = curOffsetLen
                    }
                }
                payloadByteUpto = 0
            } else {
                forUtil.readBlock(localPosIn, encoded, posDeltaBuffer)
                if (indexHasPayloads) {
                    if (needsPayloads) {
                        forUtil.readBlock(localPayIn!!, encoded, payloadLengthBuffer)
                        val numBytes = localPayIn.readVInt()
                        if (numBytes > payloadBytes.size) {
                            payloadBytes = payloadBytes.copyOf(maxOf(payloadBytes.size * 2, numBytes))
                        }
                        if (numBytes > 0) localPayIn.readBytes(payloadBytes, 0, numBytes)
                    } else {
                        forUtil.skipBlock(localPayIn!!)
                        val numBytes = localPayIn.readVInt()
                        localPayIn.seek(localPayIn.filePointer + numBytes)
                    }
                    payloadByteUpto = 0
                }
                if (indexHasOffsets) {
                    if (needsOffsets) {
                        forUtil.readBlock(localPayIn!!, encoded, offsetStartDeltaBuffer)
                        forUtil.readBlock(localPayIn, encoded, offsetLengthBuffer)
                    } else {
                        forUtil.skipBlock(localPayIn!!)
                        forUtil.skipBlock(localPayIn)
                    }
                }
            }
        }

        override fun nextDoc(): Int {
            if (docUpto == docFreq) {
                doc = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            if (docBufferUpto == Lucene50PostingsFormat.BLOCK_SIZE) {
                refillDocs()
            }
            accum += docDeltaBuffer[docBufferUpto]
            freq = freqBuffer[docBufferUpto]
            posPendingCount += freq
            docBufferUpto++
            docUpto++
            doc = accum
            position = 0
            lastStartOffset = 0
            lastPayload = null
            return doc
        }

        override fun advance(target: Int): Int {
            if (target > nextSkipDoc) {
                val sk = skipper ?: Lucene50SkipReader(
                    version = version,
                    skipStream = localDocIn!!.clone(),
                    maxSkipLevels = Lucene50PostingsFormat.MAX_SKIP_LEVELS,
                    hasPos = true,
                    hasOffsets = indexHasOffsets,
                    hasPayloads = indexHasPayloads,
                ).also { skipper = it }
                if (!skipped) {
                    sk.init(docTermStartFP + skipOffset, docTermStartFP, posTermStartFP, payTermStartFP, docFreq)
                    skipped = true
                }
                val newDocUpto = sk.skipTo(target) + 1
                if (newDocUpto > docUpto) {
                    docUpto = newDocUpto
                    docBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
                    accum = sk.getDoc()
                    localDocIn!!.seek(sk.getDocPointer())
                    posPendingFP = sk.getPosPointer()
                    payPendingFP = sk.getPayPointer()
                    posPendingCount = sk.getPosBufferUpto()
                    lastStartOffset = 0
                    payloadByteUpto = sk.getPayloadByteUpto()
                }
                nextSkipDoc = sk.getNextSkipDoc()
            }
            if (docUpto == docFreq) {
                doc = NO_MORE_DOCS
                return NO_MORE_DOCS
            }
            if (docBufferUpto == Lucene50PostingsFormat.BLOCK_SIZE) {
                refillDocs()
            }
            while (true) {
                accum += docDeltaBuffer[docBufferUpto]
                freq = freqBuffer[docBufferUpto]
                posPendingCount += freq
                docBufferUpto++
                docUpto++
                if (accum >= target) break
                if (docUpto == docFreq) {
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
            }
            position = 0
            lastStartOffset = 0
            lastPayload = null
            doc = accum
            return doc
        }

        private fun skipPositions() {
            var toSkip = posPendingCount - freq
            val leftInBlock = Lucene50PostingsFormat.BLOCK_SIZE - posBufferUpto
            if (toSkip < leftInBlock) {
                val end = posBufferUpto + toSkip
                while (posBufferUpto < end) {
                    if (indexHasPayloads) payloadByteUpto += payloadLengthBuffer[posBufferUpto]
                    posBufferUpto++
                }
            } else {
                toSkip -= leftInBlock
                while (toSkip >= Lucene50PostingsFormat.BLOCK_SIZE) {
                    forUtil.skipBlock(localPosIn)
                    if (indexHasPayloads) {
                        forUtil.skipBlock(localPayIn!!)
                        val numBytes = localPayIn.readVInt()
                        localPayIn.seek(localPayIn.filePointer + numBytes)
                    }
                    if (indexHasOffsets) {
                        forUtil.skipBlock(localPayIn!!)
                        forUtil.skipBlock(localPayIn)
                    }
                    toSkip -= Lucene50PostingsFormat.BLOCK_SIZE
                }
                refillPositions()
                payloadByteUpto = 0
                posBufferUpto = 0
                while (posBufferUpto < toSkip) {
                    if (indexHasPayloads) payloadByteUpto += payloadLengthBuffer[posBufferUpto]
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
                posBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
            }
            if (posPendingCount > freq) {
                skipPositions()
                posPendingCount = freq
            }
            if (posBufferUpto == Lucene50PostingsFormat.BLOCK_SIZE) {
                refillPositions()
                posBufferUpto = 0
            }
            position += posDeltaBuffer[posBufferUpto]
            if (indexHasPayloads) {
                payloadLength = payloadLengthBuffer[posBufferUpto]
                lastPayload = if (needsPayloads && payloadLength > 0) {
                    payloadBytes.copyOfRange(payloadByteUpto, payloadByteUpto + payloadLength)
                } else {
                    null
                }
                payloadByteUpto += payloadLength
            }
            if (indexHasOffsets) {
                startOffset = lastStartOffset + offsetStartDeltaBuffer[posBufferUpto]
                endOffset = startOffset + offsetLengthBuffer[posBufferUpto]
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
        private val indexHasFreq = fieldInfo.indexOptions.hasFreqs
        private val indexHasPos = fieldInfo.indexOptions.hasPositions
        private val indexHasOffsets = fieldInfo.indexOptions.hasOffsets
        private val indexHasPayloads = fieldInfo.storePayloads

        private val needsPositions = indexHasPos && PostingsEnum.featureRequested(flags, PostingsEnum.POSITIONS.toShort())
        private val needsOffsets = indexHasOffsets && PostingsEnum.featureRequested(flags, PostingsEnum.OFFSETS.toShort())
        private val needsPayloads = indexHasPayloads && (
            PostingsEnum.featureRequested(flags, PostingsEnum.ALL.toShort()) || (flags and (1 shl 6)) != 0
            )

        private val encoded = ByteArray(Lucene50ForUtil.MAX_ENCODED_SIZE)
        private val docDeltaBuffer = IntArray(Lucene50ForUtil.MAX_DATA_SIZE)
        private val freqBuffer = IntArray(Lucene50ForUtil.MAX_DATA_SIZE)
        private val posDeltaBuffer = if (needsPositions) IntArray(Lucene50ForUtil.MAX_DATA_SIZE) else IntArray(0)
        private val payloadLengthBuffer = if (needsPositions && indexHasPayloads) IntArray(Lucene50ForUtil.MAX_DATA_SIZE) else IntArray(0)
        private val offsetStartDeltaBuffer = if (needsPositions && indexHasOffsets) IntArray(Lucene50ForUtil.MAX_DATA_SIZE) else IntArray(0)
        private val offsetLengthBuffer = if (needsPositions && indexHasOffsets) IntArray(Lucene50ForUtil.MAX_DATA_SIZE) else IntArray(0)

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
            totalTermFreq < Lucene50PostingsFormat.BLOCK_SIZE -> posTermStartFP
            totalTermFreq == Lucene50PostingsFormat.BLOCK_SIZE.toLong() -> -1L
            else -> posTermStartFP + termState.lastPosBlockOffset
        }

        private val localDocIn = docIn.clone().apply { seek(docTermStartFP) }
        private val localPosIn = if (needsPositions) posIn!!.clone() else null
        private val localPayIn = if (needsPositions && (needsOffsets || needsPayloads)) payIn!!.clone() else null

        private val skipper = Lucene50ScoreSkipReader(
            version = version,
            skipStream = localDocIn.clone(),
            maxSkipLevels = Lucene50PostingsFormat.MAX_SKIP_LEVELS,
            hasPos = indexHasPos,
            hasOffsets = indexHasOffsets,
            hasPayloads = indexHasPayloads,
        ).apply {
            init(docTermStartFP + termState.skipOffset, docTermStartFP, posTermStartFP, payTermStartFP, docFreq)
        }

        private var docBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
        private var posBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
        private var docUpto = 0
        private var posDocUpto = 0
        private var doc = -1
        private var accum = 0
        private var position = 0
        private var posPendingCount = 0
        private var posPendingFP = posTermStartFP
        private var payPendingFP = payTermStartFP
        private var isFreqsRead = true
        private var nextSkipDoc = -1
        private var seekTo = -1L

        init {
            if (!indexHasFreq) freqBuffer.fill(1)
        }

        override fun docID(): Int = doc
        override fun startOffset(): Int = startOffset
        override fun endOffset(): Int = endOffset
        override fun payload(): ByteArray? = lastPayload
        override fun cost(): Long = docFreq.toLong()

        override fun freq(): Int {
            if (indexHasFreq && !isFreqsRead) {
                forUtil.readBlock(localDocIn, encoded, freqBuffer)
                isFreqsRead = true
            }
            return freqBuffer[docBufferUpto - 1]
        }

        private fun refillDocs() {
            if (indexHasFreq) {
                if (!isFreqsRead) {
                    if (needsPositions && posDocUpto < docUpto) {
                        forUtil.readBlock(localDocIn, encoded, freqBuffer)
                    } else {
                        forUtil.skipBlock(localDocIn)
                    }
                    isFreqsRead = true
                }
                if (needsPositions) {
                    while (posDocUpto < docUpto) {
                        posPendingCount += freqBuffer[docBufferUpto - (docUpto - posDocUpto)]
                        posDocUpto++
                    }
                }
            }
            val left = docFreq - docUpto
            if (left >= Lucene50PostingsFormat.BLOCK_SIZE) {
                forUtil.readBlock(localDocIn, encoded, docDeltaBuffer)
                if (indexHasFreq) isFreqsRead = false
            } else {
                readVIntBlock(localDocIn, docDeltaBuffer, freqBuffer, left, indexHasFreq)
            }
            docBufferUpto = 0
        }

        private fun refillPositions() {
            val posStream = localPosIn!!
            if (posStream.filePointer == lastPosBlockFP) {
                val count = (totalTermFreq % Lucene50PostingsFormat.BLOCK_SIZE).toInt()
                var curPayloadLen = 0
                var curOffsetLen = 0
                payloadByteUpto = 0
                for (i in 0 until count) {
                    val code = posStream.readVInt()
                    if (indexHasPayloads) {
                        if ((code and 1) != 0) curPayloadLen = posStream.readVInt()
                        payloadLengthBuffer[i] = curPayloadLen
                        posDeltaBuffer[i] = code ushr 1
                        if (curPayloadLen != 0) {
                            if (payloadByteUpto + curPayloadLen > payloadBytes.size) {
                                payloadBytes = payloadBytes.copyOf(maxOf(payloadBytes.size * 2, payloadByteUpto + curPayloadLen))
                            }
                            posStream.readBytes(payloadBytes, payloadByteUpto, curPayloadLen)
                            payloadByteUpto += curPayloadLen
                        }
                    } else {
                        posDeltaBuffer[i] = code
                    }
                    if (indexHasOffsets) {
                        val deltaCode = posStream.readVInt()
                        if ((deltaCode and 1) != 0) curOffsetLen = posStream.readVInt()
                        offsetStartDeltaBuffer[i] = deltaCode ushr 1
                        offsetLengthBuffer[i] = curOffsetLen
                    }
                }
                payloadByteUpto = 0
            } else {
                forUtil.readBlock(posStream, encoded, posDeltaBuffer)
                if (indexHasPayloads && localPayIn != null) {
                    if (needsPayloads) {
                        forUtil.readBlock(localPayIn, encoded, payloadLengthBuffer)
                        val numBytes = localPayIn.readVInt()
                        if (numBytes > payloadBytes.size) {
                            payloadBytes = payloadBytes.copyOf(maxOf(payloadBytes.size * 2, numBytes))
                        }
                        if (numBytes > 0) localPayIn.readBytes(payloadBytes, 0, numBytes)
                    } else {
                        forUtil.skipBlock(localPayIn)
                        val numBytes = localPayIn.readVInt()
                        localPayIn.seek(localPayIn.filePointer + numBytes)
                    }
                    payloadByteUpto = 0
                }
                if (indexHasOffsets && localPayIn != null) {
                    if (needsOffsets) {
                        forUtil.readBlock(localPayIn, encoded, offsetStartDeltaBuffer)
                        forUtil.readBlock(localPayIn, encoded, offsetLengthBuffer)
                    } else {
                        forUtil.skipBlock(localPayIn)
                        forUtil.skipBlock(localPayIn)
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
                    docBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
                    accum = skipper.getDoc()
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
            if (docBufferUpto == Lucene50PostingsFormat.BLOCK_SIZE) {
                if (seekTo >= 0L) {
                    localDocIn.seek(seekTo)
                    seekTo = -1L
                    isFreqsRead = true
                }
                refillDocs()
            }
            while (true) {
                accum += docDeltaBuffer[docBufferUpto]
                docBufferUpto++
                docUpto++
                if (accum >= target) break
                if (docUpto == docFreq) {
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
            }
            position = 0
            lastStartOffset = 0
            lastPayload = null
            doc = accum
            return doc
        }

        private fun skipPositions() {
            var toSkip = posPendingCount - freqBuffer[docBufferUpto - 1]
            val leftInBlock = Lucene50PostingsFormat.BLOCK_SIZE - posBufferUpto
            if (toSkip < leftInBlock) {
                val end = posBufferUpto + toSkip
                while (posBufferUpto < end) {
                    if (indexHasPayloads) payloadByteUpto += payloadLengthBuffer[posBufferUpto]
                    posBufferUpto++
                }
            } else {
                toSkip -= leftInBlock
                while (toSkip >= Lucene50PostingsFormat.BLOCK_SIZE) {
                    forUtil.skipBlock(localPosIn!!)
                    if (indexHasPayloads && localPayIn != null) {
                        forUtil.skipBlock(localPayIn)
                        val numBytes = localPayIn.readVInt()
                        localPayIn.seek(localPayIn.filePointer + numBytes)
                    }
                    if (indexHasOffsets && localPayIn != null) {
                        forUtil.skipBlock(localPayIn)
                        forUtil.skipBlock(localPayIn)
                    }
                    toSkip -= Lucene50PostingsFormat.BLOCK_SIZE
                }
                refillPositions()
                payloadByteUpto = 0
                posBufferUpto = 0
                while (posBufferUpto < toSkip) {
                    if (indexHasPayloads) payloadByteUpto += payloadLengthBuffer[posBufferUpto]
                    posBufferUpto++
                }
            }
            position = 0
            lastStartOffset = 0
        }

        override fun nextPosition(): Int {
            if (!needsPositions) return -1
            if (indexHasFreq && !isFreqsRead) {
                forUtil.readBlock(localDocIn, encoded, freqBuffer)
                isFreqsRead = true
            }
            if (indexHasFreq) {
                while (posDocUpto < docUpto) {
                    posPendingCount += freqBuffer[docBufferUpto - (docUpto - posDocUpto)]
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
                posBufferUpto = Lucene50PostingsFormat.BLOCK_SIZE
            }
            if (posPendingCount > freqBuffer[docBufferUpto - 1]) {
                skipPositions()
                posPendingCount = freqBuffer[docBufferUpto - 1]
            }
            if (posBufferUpto == Lucene50PostingsFormat.BLOCK_SIZE) {
                refillPositions()
                posBufferUpto = 0
            }
            position += posDeltaBuffer[posBufferUpto]
            if (indexHasPayloads) {
                payloadLength = payloadLengthBuffer[posBufferUpto]
                lastPayload = if (needsPayloads && payloadLength > 0) {
                    payloadBytes.copyOfRange(payloadByteUpto, payloadByteUpto + payloadLength)
                } else {
                    null
                }
                payloadByteUpto += payloadLength
            }
            if (indexHasOffsets) {
                startOffset = lastStartOffset + offsetStartDeltaBuffer[posBufferUpto]
                endOffset = startOffset + offsetLengthBuffer[posBufferUpto]
                lastStartOffset = startOffset
            }
            posBufferUpto++
            posPendingCount--
            return position
        }
    }
}
