package com.oddlyclever.kucene.compat.lucene9

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.DocValuesSkipIndexType
import com.oddlyclever.kucene.compat.lucene.DocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.VectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.index.DocIdSetIterator.Companion.NO_MORE_DOCS
import com.oddlyclever.kucene.store.index.PostingsEnum

/**
 * Read-only `.si` format used by Lucene 9.0 through Lucene 9.5 (`Lucene90SegmentInfo`, which lacks
 * the `hasBlocks` byte added in `Lucene99SegmentInfoFormat`).
 */
public object Lucene90SegmentInfoFormat {
    private const val CODEC_NAME = "Lucene90SegmentInfo"
    private const val VERSION_START = 0
    private const val VERSION_CURRENT = 0
    private const val YES: Byte = 1

    /** Reads segment [segmentName]'s `.si` file, checking its header against [segmentId]. */
    public fun read(dir: Directory, segmentName: String, segmentId: ByteArray): ApacheSegmentInfo {
        val fileName = IndexFileNames.segmentFileName(segmentName, "", "si")
        dir.openChecksumInput(fileName).use { input ->
            CodecUtil.checkIndexHeader(input, CODEC_NAME, VERSION_START, VERSION_CURRENT, segmentId, "")
            val version = LuceneVersion(input.readInt(), input.readInt(), input.readInt())
            val minVersion = when (val marker = input.readByte().toInt()) {
                0 -> null
                1 -> LuceneVersion(input.readInt(), input.readInt(), input.readInt())
                else -> throw CorruptIndexException("Illegal minVersion marker $marker in $fileName")
            }
            val maxDoc = input.readInt()
            if (maxDoc < 0) throw CorruptIndexException("invalid docCount: $maxDoc in $fileName")
            val isCompoundFile = input.readByte() == YES
            val diagnostics = input.readMapOfStrings()
            val files = input.readSetOfStrings()
            val attributes = input.readMapOfStrings()
            val numSortFields = input.readVInt()
            if (numSortFields < 0) throw CorruptIndexException("invalid index sort field count: $numSortFields in $fileName")
            val indexSort = if (numSortFields > 0) List(numSortFields) { IndexSortField.read(input) } else null
            CodecUtil.checkFooter(input)
            return ApacheSegmentInfo(
                name = segmentName,
                id = segmentId.copyOf(),
                version = version,
                minVersion = minVersion,
                maxDoc = maxDoc,
                isCompoundFile = isCompoundFile,
                hasBlocks = false,
                diagnostics = diagnostics,
                files = files,
                attributes = attributes,
                indexSort = indexSort,
            )
        }
    }
}

/**
 * Read-only `.fnm` format used by Lucene 9.0 through Lucene 9.2 (`Lucene90FieldInfos`, before
 * `Lucene94FieldInfosFormat` added per-field [VectorEncoding]).
 */
public object Lucene90FieldInfosFormat {
    private const val CODEC_NAME = "Lucene90FieldInfos"
    private const val FORMAT_START = 0
    private const val STORE_TERMVECTOR = 0x1
    private const val OMIT_NORMS = 0x2
    private const val STORE_PAYLOADS = 0x4
    private const val SOFT_DELETES_FIELD = 0x8

    /** Reads [segment]'s `.fnm` file (with [segmentSuffix] for a doc-values update generation). */
    public fun read(dir: Directory, segment: ApacheSegmentInfo, segmentSuffix: String = ""): ApacheFieldInfos {
        val fileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, "fnm")
        dir.openChecksumInput(fileName).use { input ->
            CodecUtil.checkIndexHeader(input, CODEC_NAME, FORMAT_START, FORMAT_START, segment.id, segmentSuffix)
            val size = input.readVInt()
            val fields = ArrayList<ApacheFieldInfo>(size)
            repeat(size) {
                val name = input.readString()
                val number = input.readVInt()
                if (number < 0) throw CorruptIndexException("invalid field number for $name: $number")
                val bits = input.readByte().toInt() and 0xFF
                val indexOptions = when (val b = input.readByte().toInt()) {
                    0 -> ApacheIndexOptions.None
                    1 -> ApacheIndexOptions.Docs
                    2 -> ApacheIndexOptions.DocsAndFreqs
                    3 -> ApacheIndexOptions.DocsAndFreqsAndPositions
                    4 -> ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets
                    else -> throw CorruptIndexException("invalid IndexOptions byte: $b")
                }
                val docValuesType = when (val b = input.readByte().toInt()) {
                    0 -> DocValuesType.None
                    1 -> DocValuesType.Numeric
                    2 -> DocValuesType.Binary
                    3 -> DocValuesType.Sorted
                    4 -> DocValuesType.SortedSet
                    5 -> DocValuesType.SortedNumeric
                    else -> throw CorruptIndexException("invalid DocValuesType byte: $b")
                }
                val dvGen = input.readLong()
                val attributes = input.readMapOfStrings()
                val pointDims = input.readVInt()
                var pointIndexDims = pointDims
                var pointNumBytes = 0
                if (pointDims != 0) {
                    pointIndexDims = input.readVInt()
                    pointNumBytes = input.readVInt()
                }
                val vectorDimension = input.readVInt()
                val similarity = when (val b = input.readByte().toInt()) {
                    0 -> VectorSimilarityFunction.Euclidean
                    1 -> VectorSimilarityFunction.DotProduct
                    2 -> VectorSimilarityFunction.Cosine
                    else -> throw CorruptIndexException("invalid distance function byte: $b")
                }
                fields += ApacheFieldInfo(
                    name = name,
                    number = number,
                    storeTermVectors = (bits and STORE_TERMVECTOR) != 0,
                    omitNorms = (bits and OMIT_NORMS) != 0,
                    storePayloads = (bits and STORE_PAYLOADS) != 0,
                    indexOptions = indexOptions,
                    docValuesType = docValuesType,
                    docValuesSkipIndex = DocValuesSkipIndexType.None,
                    docValuesGen = dvGen,
                    attributes = attributes,
                    pointDimensionCount = pointDims,
                    pointIndexDimensionCount = pointIndexDims,
                    pointNumBytes = pointNumBytes,
                    vectorDimension = vectorDimension,
                    vectorEncoding = VectorEncoding.Float32,
                    vectorSimilarity = similarity,
                    isSoftDeletesField = (bits and SOFT_DELETES_FIELD) != 0,
                    isParentField = false,
                )
            }
            CodecUtil.checkFooter(input)
            return ApacheFieldInfos(fields)
        }
    }
}

/**
 * Shared read-only implementation for `Lucene90PostingsFormat` (`isLucene99 = false`, PFor doc deltas +
 * VInt tail) and `Lucene99PostingsFormat` (`isLucene99 = true`, ForDelta doc deltas + GroupVInt tail).
 */
public class LegacyLucene9PostingsReader(
    directory: Directory,
    segment: ApacheSegmentInfo,
    fieldInfos: ApacheFieldInfos,
    segmentSuffix: String,
    private val isLucene99: Boolean,
) : PostingsReaderContract {
    private val docCodec = if (isLucene99) "Lucene99PostingsWriterDoc" else "Lucene90PostingsWriterDoc"
    private val posCodec = if (isLucene99) "Lucene99PostingsWriterPos" else "Lucene90PostingsWriterPos"
    private val payCodec = if (isLucene99) "Lucene99PostingsWriterPay" else "Lucene90PostingsWriterPay"
    private val maxDocVersion = if (isLucene99) 0 else 1

    private val docIn: IndexInput
    private val posIn: IndexInput?
    private val payIn: IndexInput?

    init {
        var dIn: IndexInput? = null
        var pIn: IndexInput? = null
        var yIn: IndexInput? = null
        var success = false
        try {
            dIn = directory.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, "doc"))
            val version = CodecUtil.checkIndexHeader(dIn, docCodec, 0, maxDocVersion, segment.id, segmentSuffix)
            CodecUtil.retrieveChecksum(dIn)

            if (fieldInfos.hasProx()) {
                pIn = directory.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, "pos"))
                CodecUtil.checkIndexHeader(pIn, posCodec, version, version, segment.id, segmentSuffix)
                CodecUtil.retrieveChecksum(pIn)

                if (fieldInfos.hasPayloads() || fieldInfos.hasOffsets()) {
                    yIn = directory.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, "pay"))
                    CodecUtil.checkIndexHeader(yIn, payCodec, version, version, segment.id, segmentSuffix)
                    CodecUtil.retrieveChecksum(yIn)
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

    override fun init(metaIn: IndexInput, segment: ApacheSegmentInfo, segmentSuffix: String) {
        CodecUtil.checkIndexHeader(metaIn, "Lucene90PostingsWriterTerms", 0, maxDocVersion, segment.id, segmentSuffix)
        val blockSize = metaIn.readVInt()
        if (blockSize != BLOCK_SIZE) {
            throw CorruptIndexException("index-time BLOCK_SIZE ($blockSize) != read-time BLOCK_SIZE ($BLOCK_SIZE)")
        }
    }

    override fun decodeTerm(input: DataInput, fieldInfo: ApacheFieldInfo, state: IntBlockTermState, absolute: Boolean) {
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
        state.skipOffset = if (state.docFreq > BLOCK_SIZE) input.readVLong() else -1L
    }

    override fun postings(fieldInfo: ApacheFieldInfo, state: IntBlockTermState, flags: Int): PostingsEnum {
        val indexHasPositions = fieldInfo.indexOptions.hasPositions()
        val wantsPositions = (flags and PostingsEnum.POSITIONS) == PostingsEnum.POSITIONS
        return LegacyPostingsEnum(
            fieldInfo = fieldInfo,
            termState = state,
            needsPositions = indexHasPositions && wantsPositions,
            needsFreq = (flags and PostingsEnum.FREQS) == PostingsEnum.FREQS,
        )
    }

    override fun close() {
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

    private inner class LegacyPostingsEnum(
        fieldInfo: ApacheFieldInfo,
        termState: IntBlockTermState,
        private val needsPositions: Boolean,
        private val needsFreq: Boolean,
    ) : PostingsEnum() {
        private val indexHasFreq = fieldInfo.indexOptions.hasFreqs()
        private val indexHasOffsets = fieldInfo.indexOptions.hasOffsets()
        private val indexHasPayloads = fieldInfo.storePayloads
        private val indexHasOffsetsOrPayloads = indexHasOffsets || indexHasPayloads

        private val docFreq = termState.docFreq
        private val totalTermFreq = if (indexHasFreq) termState.totalTermFreq else docFreq.toLong()
        private val singletonDocID = termState.singletonDocID

        private val localDocIn: IndexInput? = if (docFreq > 1) docIn.clone().also { it.seek(termState.docStartFP) } else null
        private val localPosIn: IndexInput? = if (needsPositions) posIn!!.clone().also { it.seek(termState.posStartFP) } else null
        private val localPayIn: IndexInput? =
            if (needsPositions && indexHasOffsetsOrPayloads) payIn!!.clone().also { it.seek(termState.payStartFP) } else null

        private val docBuffer = LongArray(BLOCK_SIZE + 1).apply { this[BLOCK_SIZE] = NO_MORE_DOCS.toLong() }
        private val freqBuffer = LongArray(BLOCK_SIZE) { 1L }
        private val posDeltaBuffer = LongArray(BLOCK_SIZE)
        private val payloadLengthBuffer = if (needsPositions && indexHasPayloads) LongArray(BLOCK_SIZE) else LongArray(0)
        private val offsetStartDeltaBuffer = if (needsPositions && indexHasOffsets) LongArray(BLOCK_SIZE) else LongArray(0)
        private val offsetLengthBuffer = if (needsPositions && indexHasOffsets) LongArray(BLOCK_SIZE) else LongArray(0)

        private var doc = -1
        private var freq = 1
        private var accum = 0L
        private var blockUpto = 0
        private var docBufferUpto = BLOCK_SIZE
        private var isFreqsRead = true

        private var posBufferUpto = BLOCK_SIZE
        private var posPendingCount = 0L
        private var position = 0
        private var startOffset = -1
        private var endOffset = -1
        private var lastStartOffset = 0
        private var payloadBytes = ByteArray(0)
        private var payloadByteUpto = 0
        private var payloadLength = 0
        private val lastPosBlockFP: Long = if (needsPositions) {
            when {
                totalTermFreq < BLOCK_SIZE -> termState.posStartFP
                totalTermFreq == BLOCK_SIZE.toLong() -> -1L
                else -> termState.posStartFP + termState.lastPosBlockOffset
            }
        } else {
            -1L
        }

        override fun docID(): Int = doc

        override fun freq(): Int {
            if (!needsPositions && !isFreqsRead) {
                PForUtil912.decode(localDocIn!!, freqBuffer)
                isFreqsRead = true
            }
            return if (needsPositions) freq else freqBuffer[docBufferUpto - 1].toInt()
        }

        override fun startOffset(): Int = if (needsPositions) startOffset else -1
        override fun endOffset(): Int = if (needsPositions) endOffset else -1
        override fun payload(): ByteArray? =
            if (!needsPositions || !indexHasPayloads || payloadLength == 0) null
            else payloadBytes.copyOfRange(payloadByteUpto - payloadLength, payloadByteUpto)
        override fun cost(): Long = docFreq.toLong()

        override fun nextDoc(): Int {
            if (docBufferUpto == BLOCK_SIZE) {
                refillDocs()
            }
            doc = docBuffer[docBufferUpto].toInt()
            if (needsPositions) {
                freq = freqBuffer[docBufferUpto].toInt()
                posPendingCount += freq
                position = 0
                lastStartOffset = 0
                payloadLength = 0
            }
            docBufferUpto++
            return doc
        }

        override fun advance(target: Int): Int {
            while (true) {
                val d = nextDoc()
                if (d >= target) return d
            }
        }

        override fun nextPosition(): Int {
            if (!needsPositions) return -1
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

        private fun refillDocs() {
            if (!needsPositions && !isFreqsRead) {
                PForUtil912.skip(localDocIn!!)
                isFreqsRead = true
            }
            val left = docFreq - blockUpto
            if (left >= BLOCK_SIZE) {
                val input = localDocIn!!
                if (isLucene99) {
                    ForDeltaUtil99.decodeAndPrefixSum(input, accum, docBuffer)
                } else {
                    PForUtil912.decode(input, docBuffer)
                    docBuffer[0] += accum
                    for (i in 1 until BLOCK_SIZE) docBuffer[i] += docBuffer[i - 1]
                }
                if (indexHasFreq) {
                    if (needsPositions) {
                        PForUtil912.decode(input, freqBuffer)
                    } else if (needsFreq) {
                        isFreqsRead = false
                    } else {
                        PForUtil912.skip(input)
                    }
                }
                blockUpto += BLOCK_SIZE
            } else if (docFreq == 1) {
                docBuffer[0] = singletonDocID.toLong()
                freqBuffer[0] = totalTermFreq
                docBuffer[1] = NO_MORE_DOCS.toLong()
                blockUpto++
            } else if (left > 0) {
                val input = localDocIn!!
                if (isLucene99) {
                    PostingsUtil912.readVIntBlock(input, docBuffer, freqBuffer, left, indexHasFreq, needsPositions || needsFreq)
                } else {
                    readClassicVIntBlock(input, docBuffer, freqBuffer, left, indexHasFreq)
                }
                docBuffer[0] += accum
                for (i in 1 until left) docBuffer[i] += docBuffer[i - 1]
                docBuffer[left] = NO_MORE_DOCS.toLong()
                blockUpto += left
            } else {
                docBuffer[0] = NO_MORE_DOCS.toLong()
            }
            accum = docBuffer[BLOCK_SIZE - 1]
            docBufferUpto = 0
        }

        private fun readClassicVIntBlock(
            input: IndexInput,
            docBuf: LongArray,
            freqBuf: LongArray,
            num: Int,
            hasFreq: Boolean,
        ) {
            if (hasFreq) {
                for (i in 0 until num) {
                    val code = input.readVInt()
                    docBuf[i] = (code ushr 1).toLong()
                    freqBuf[i] = if ((code and 1) != 0) 1L else input.readVInt().toLong() and 0xFFFFFFFFL
                }
            } else {
                for (i in 0 until num) {
                    docBuf[i] = input.readVInt().toLong() and 0xFFFFFFFFL
                }
            }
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
                val pos = localPosIn!!
                while (toSkip >= BLOCK_SIZE) {
                    PForUtil912.skip(pos)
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
            val pos = localPosIn!!
            if (pos.filePointer == lastPosBlockFP) {
                val count = (totalTermFreq % BLOCK_SIZE).toInt()
                var payloadLen = 0
                var offsetLen = 0
                payloadByteUpto = 0
                for (i in 0 until count) {
                    val code = pos.readVInt()
                    if (indexHasPayloads) {
                        if ((code and 1) != 0) payloadLen = pos.readVInt()
                        payloadLengthBuffer[i] = payloadLen.toLong()
                        posDeltaBuffer[i] = (code ushr 1).toLong()
                        if (payloadLen != 0) {
                            ensurePayloadCapacity(payloadByteUpto + payloadLen)
                            pos.readBytes(payloadBytes, payloadByteUpto, payloadLen)
                            payloadByteUpto += payloadLen
                        }
                    } else {
                        posDeltaBuffer[i] = code.toLong()
                    }
                    if (indexHasOffsets) {
                        val deltaCode = pos.readVInt()
                        if ((deltaCode and 1) != 0) offsetLen = pos.readVInt()
                        offsetStartDeltaBuffer[i] = (deltaCode ushr 1).toLong()
                        offsetLengthBuffer[i] = offsetLen.toLong()
                    }
                }
                payloadByteUpto = 0
            } else {
                PForUtil912.decode(pos, posDeltaBuffer)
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
    }
}
