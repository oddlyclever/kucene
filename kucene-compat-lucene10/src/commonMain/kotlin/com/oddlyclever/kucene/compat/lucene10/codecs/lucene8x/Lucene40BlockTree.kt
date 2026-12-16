package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LZ4
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.OffHeapFstStore
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as FstBytesRef
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum

internal object Lucene40BlockTreeConstants {
    const val TERMS_EXTENSION = "tim"
    const val TERMS_CODEC_NAME = "BlockTreeTermsDict"
    const val TERMS_INDEX_EXTENSION = "tip"
    const val TERMS_INDEX_CODEC_NAME = "BlockTreeTermsIndex"
    const val TERMS_META_EXTENSION = "tmd"
    const val TERMS_META_CODEC_NAME = "BlockTreeTermsMeta"

    const val VERSION_START = 3
    const val VERSION_META_LONGS_REMOVED = 4
    const val VERSION_COMPRESSED_SUFFIXES = 5
    const val VERSION_META_FILE = 6
    const val VERSION_CURRENT = VERSION_META_FILE

    const val OUTPUT_FLAGS_NUM_BITS = 2
    const val OUTPUT_FLAG_IS_FLOOR = 1
    const val OUTPUT_FLAG_HAS_TERMS = 2
}

private enum class Lucene40CompressionAlgorithm(val code: Int) {
    NO_COMPRESSION(0),
    LOWERCASE_ASCII(1),
    LZ4_ALG(2),
    ;

    fun read(input: DataInput, out: ByteArray, len: Int) {
        when (this) {
            NO_COMPRESSION -> if (len > 0) input.readBytes(out, 0, len)
            LOWERCASE_ASCII -> decompressLowercaseAscii(input, out, len)
            LZ4_ALG -> if (len > 0) LZ4.decompress(input, len, out, 0)
        }
    }

    companion object {
        fun byCode(code: Int): Lucene40CompressionAlgorithm = when (code) {
            0 -> NO_COMPRESSION
            1 -> LOWERCASE_ASCII
            2 -> LZ4_ALG
            else -> throw CorruptIndexException("Illegal compression algorithm code: $code")
        }

        private fun decompressLowercaseAscii(input: DataInput, out: ByteArray, len: Int) {
            val saved = len ushr 2
            val compressedLen = len - saved
            if (compressedLen > 0) input.readBytes(out, 0, compressedLen)
            for (i in 0 until saved) {
                val b0 = out[i].toInt() and 0xC0
                val b1 = out[saved + i].toInt() and 0xC0
                val b2 = out[(saved shl 1) + i].toInt() and 0xC0
                out[compressedLen + i] = ((b0 ushr 2) or (b1 ushr 4) or (b2 ushr 6)).toByte()
            }
            for (i in 0 until len) {
                val b = out[i].toInt()
                out[i] = (((b and 0x1F) or 0x20 or ((b and 0x20) shl 1)) - 1).toByte()
            }
            val numExceptions = input.readVInt()
            var idx = 0
            for (e in 0 until numExceptions) {
                idx += input.readByte().toInt() and 0xFF
                out[idx] = input.readByte()
            }
        }
    }
}

/**
 * Read-only BlockTree terms dictionary reader compatible with Apache Lucene's
 * `Lucene40BlockTreeTermsReader` (versions 3..6, covering Lucene 8.0–8.11 segments).
 */
internal class Lucene40BlockTreeTermsReader(
    dir: Directory,
    segment: SegmentInfo,
    fieldInfos: FieldInfos,
    internal val postingsReader: Lucene8xPostingsReader,
    segmentSuffix: String = "",
) : AutoCloseable {
    internal val termsIn: IndexInput
    internal val indexIn: IndexInput
    internal val version: Int
    private val fieldMap = LinkedHashMap<String, FieldReader>()

    init {
        var openedTerms: IndexInput? = null
        var openedIndex: IndexInput? = null
        var openedMeta: IndexInput? = null
        try {
            val termsName = IndexFileNames.segmentFileName(
                segment.name,
                segmentSuffix,
                Lucene40BlockTreeConstants.TERMS_EXTENSION,
            )
            openedTerms = EndiannessReverserUtil.openInput(dir, termsName)
            version = CodecUtil.checkIndexHeader(
                openedTerms,
                Lucene40BlockTreeConstants.TERMS_CODEC_NAME,
                Lucene40BlockTreeConstants.VERSION_START,
                Lucene40BlockTreeConstants.VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )

            val indexName = IndexFileNames.segmentFileName(
                segment.name,
                segmentSuffix,
                Lucene40BlockTreeConstants.TERMS_INDEX_EXTENSION,
            )
            openedIndex = EndiannessReverserUtil.openInput(dir, indexName)
            CodecUtil.checkIndexHeader(
                openedIndex,
                Lucene40BlockTreeConstants.TERMS_INDEX_CODEC_NAME,
                version,
                version,
                segment.id,
                segmentSuffix,
            )

            if (version < Lucene40BlockTreeConstants.VERSION_META_FILE) {
                postingsReader.init(openedTerms, segment, segmentSuffix)
                CodecUtil.retrieveChecksum(openedIndex)
                CodecUtil.retrieveChecksum(openedTerms)
            }

            val metaName = IndexFileNames.segmentFileName(
                segment.name,
                segmentSuffix,
                Lucene40BlockTreeConstants.TERMS_META_EXTENSION,
            )
            val metaChecksum = if (version >= Lucene40BlockTreeConstants.VERSION_META_FILE) {
                EndiannessReverserUtil.openChecksumInput(dir, metaName).also { openedMeta = it }
            } else {
                null
            }

            var indexLength = -1L
            var termsLength = -1L
            val indexMetaIn: IndexInput
            val termsMetaIn: IndexInput
            if (metaChecksum != null) {
                CodecUtil.checkIndexHeader(
                    metaChecksum,
                    Lucene40BlockTreeConstants.TERMS_META_CODEC_NAME,
                    version,
                    version,
                    segment.id,
                    segmentSuffix,
                )
                indexMetaIn = metaChecksum
                termsMetaIn = metaChecksum
                postingsReader.init(metaChecksum, segment, segmentSuffix)
            } else {
                seekDir(openedTerms)
                seekDir(openedIndex)
                indexMetaIn = openedIndex
                termsMetaIn = openedTerms
            }

            val numFields = termsMetaIn.readVInt()
            if (numFields < 0) throw CorruptIndexException("invalid numFields: $numFields")
            repeat(numFields) {
                val fieldNumber = termsMetaIn.readVInt()
                val numTerms = termsMetaIn.readVLong()
                if (numTerms <= 0L) throw CorruptIndexException("Illegal numTerms for field $fieldNumber: $numTerms")
                val rootCode = readBytesRef(termsMetaIn)
                val fieldInfo = fieldInfos.byNumber(fieldNumber)
                    ?: throw CorruptIndexException("Invalid field number in blocktree: $fieldNumber")
                val sumTotalTermFreq = termsMetaIn.readVLong()
                val sumDocFreq = if (!fieldInfo.indexOptions.hasFreqs) {
                    sumTotalTermFreq
                } else {
                    termsMetaIn.readVLong()
                }
                val docCount = termsMetaIn.readVInt()
                if (version < Lucene40BlockTreeConstants.VERSION_META_LONGS_REMOVED) {
                    val longsSize = termsMetaIn.readVInt()
                    if (longsSize < 0) {
                        throw CorruptIndexException("Invalid longsSize for ${fieldInfo.name}: $longsSize")
                    }
                }
                val minTerm = readBytesRef(termsMetaIn)
                val maxTerm = readBytesRef(termsMetaIn)
                if (docCount < 0 || docCount > segment.maxDoc) {
                    throw CorruptIndexException("Invalid docCount $docCount > maxDoc ${segment.maxDoc}")
                }
                if (sumDocFreq < docCount) {
                    throw CorruptIndexException("Invalid sumDocFreq $sumDocFreq < docCount $docCount")
                }
                if (sumTotalTermFreq < sumDocFreq) {
                    throw CorruptIndexException("Invalid sumTotalTermFreq $sumTotalTermFreq < sumDocFreq $sumDocFreq")
                }
                val indexStartFP = indexMetaIn.readVLong()
                val fr = FieldReader(
                    parent = this,
                    fieldInfo = fieldInfo,
                    numTerms = numTerms,
                    rootCode = rootCode,
                    sumTotalTermFreq = sumTotalTermFreq,
                    sumDocFreq = sumDocFreq,
                    docCount = docCount,
                    initialIndexStartFP = indexStartFP,
                    metaIn = indexMetaIn,
                    indexIn = openedIndex,
                    minTerm = minTerm,
                    maxTerm = maxTerm,
                )
                if (fieldMap.put(fieldInfo.name, fr) != null) {
                    throw CorruptIndexException("Duplicate field ${fieldInfo.name}")
                }
            }
            if (metaChecksum != null) {
                indexLength = metaChecksum.readLong()
                termsLength = metaChecksum.readLong()
                CodecUtil.checkFooter(metaChecksum)
                metaChecksum.close()
                openedMeta = null
                if (indexLength != openedIndex.length) {
                    throw CorruptIndexException("BlockTree index length mismatch: $indexLength vs ${openedIndex.length}")
                }
                if (termsLength != openedTerms.length) {
                    throw CorruptIndexException("BlockTree terms length mismatch: $termsLength vs ${openedTerms.length}")
                }
                CodecUtil.retrieveChecksum(openedIndex)
                CodecUtil.retrieveChecksum(openedTerms)
            }
            termsIn = openedTerms
            indexIn = openedIndex
        } catch (t: Throwable) {
            try { openedMeta?.close() } catch (s: Throwable) { t.addSuppressed(s) }
            try { openedIndex?.close() } catch (s: Throwable) { t.addSuppressed(s) }
            try { openedTerms?.close() } catch (s: Throwable) { t.addSuppressed(s) }
            try { postingsReader.close() } catch (s: Throwable) { t.addSuppressed(s) }
            throw t
        }
    }

    fun terms(field: String): FieldReader? = fieldMap[field]

    fun fieldNames(): Set<String> = fieldMap.keys

    fun checkIntegrity() {
        CodecUtil.checksumEntireFile(indexIn)
        CodecUtil.checksumEntireFile(termsIn)
        postingsReader.checkIntegrity()
    }

    override fun close() {
        var firstErr: Throwable? = null
        for (c in listOf(indexIn, termsIn, postingsReader)) {
            try {
                c.close()
            } catch (t: Throwable) {
                if (firstErr == null) firstErr = t else firstErr.addSuppressed(t)
            }
        }
        fieldMap.clear()
        if (firstErr != null) throw firstErr
    }

    private fun seekDir(input: IndexInput) {
        input.seek(input.length - CodecUtil.FOOTER_LENGTH - 8L)
        val offset = input.readLong()
        input.seek(offset)
    }

    private fun readBytesRef(input: DataInput): ByteArray {
        val numBytes = input.readVInt()
        if (numBytes < 0) throw CorruptIndexException("invalid bytes length: $numBytes")
        val bytes = ByteArray(numBytes)
        if (numBytes > 0) input.readBytes(bytes, 0, numBytes)
        return bytes
    }

    internal class FieldReader(
        val parent: Lucene40BlockTreeTermsReader,
        val fieldInfo: FieldInfo,
        val numTerms: Long,
        val rootCode: ByteArray,
        val sumTotalTermFreq: Long,
        val sumDocFreq: Long,
        val docCount: Int,
        initialIndexStartFP: Long,
        metaIn: IndexInput,
        indexIn: IndexInput,
        val minTerm: ByteArray,
        val maxTerm: ByteArray,
    ) : Terms() {
        val rootBlockFP: Long =
            ByteArrayDataInput(rootCode).readVLong() ushr Lucene40BlockTreeConstants.OUTPUT_FLAGS_NUM_BITS
        val index: Fst<FstBytesRef>

        init {
            var fstStartFP = initialIndexStartFP
            val fstMetadata = if (metaIn === indexIn) {
                val clone = indexIn.clone()
                clone.seek(fstStartFP)
                val meta = Fst.readMetadata(clone, ByteSequenceOutputs)
                fstStartFP = clone.filePointer
                clone.close()
                meta
            } else {
                Fst.readMetadata(metaIn, ByteSequenceOutputs)
            }
            index = Fst(fstMetadata, OffHeapFstStore(indexIn, fstStartFP, fstMetadata.numBytes))
        }

        override fun size(): Long = numTerms
        override fun docCount(): Int = docCount
        override fun sumTotalTermFreq(): Long = sumTotalTermFreq
        override fun sumDocFreq(): Long = sumDocFreq
        override fun hasFreqs(): Boolean = fieldInfo.indexOptions.hasFreqs
        override fun hasPositions(): Boolean = fieldInfo.indexOptions.hasPositions
        override fun hasOffsets(): Boolean = fieldInfo.indexOptions.hasOffsets
        override fun hasPayloads(): Boolean = fieldInfo.storePayloads
        override fun iterator(): Lucene40TermsEnum = Lucene40TermsEnum(this)
    }

    private class BlockTermStateWrapper(val inner: Lucene8xBlockTermState) : TermState() {
        override fun copyFrom(other: TermState) {
            if (other is BlockTermStateWrapper) inner.copyFrom(other.inner)
        }

        override fun clone(): TermState = BlockTermStateWrapper(inner.clone())
    }

    internal class Lucene40TermsEnum(private val fr: FieldReader) : TermsEnum() {
        private var input: IndexInput? = null
        private var stack = Array<Frame?>(8) { null }
        private val staticFrame = Frame(this, -1)
        private var currentFrame: Frame = staticFrame
        private var arcs = Array(8) { Fst.Arc<FstBytesRef>() }
        private val fstReader = fr.index.getBytesReader()
        private val scratchReader = ByteArrayDataInput()

        var termExists: Boolean = false
        var termBytes: ByteArray = ByteArray(16)
        var termLength: Int = 0
        private var validIndexPrefix: Int = 0
        private var targetBeforeCurrentLength: Int = 0

        init {
            val rootArc = fr.index.getFirstArc(arcs[0])
            val out = rootArc.output ?: FstBytesRef.EMPTY
            val rootOut = ByteSequenceOutputs.add(out, rootArc.nextFinalOutput ?: FstBytesRef.EMPTY)
            currentFrame = staticFrame
            currentFrame = pushFrame(rootArc, rootOut, 0)
        }

        fun ensureInput(): IndexInput {
            var local = input
            if (local == null) {
                local = fr.parent.termsIn.clone()
                input = local
            }
            return local
        }

        fun growTerm(minSize: Int) {
            if (termBytes.size < minSize) {
                termBytes = termBytes.copyOf(maxOf(termBytes.size * 2, minSize))
            }
        }

        private fun getFrame(ord: Int): Frame {
            if (ord >= stack.size) {
                stack = stack.copyOf(maxOf(stack.size * 2, ord + 1))
            }
            var f = stack[ord]
            if (f == null) {
                f = Frame(this, ord)
                stack[ord] = f
            }
            return f
        }

        private fun getArc(ord: Int): Fst.Arc<FstBytesRef> {
            if (ord >= arcs.size) {
                val oldLen = arcs.size
                arcs = Array(maxOf(oldLen * 2, ord + 1)) { i ->
                    if (i < oldLen) arcs[i] else Fst.Arc()
                }
            }
            return arcs[ord]
        }

        private fun pushFrame(arc: Fst.Arc<FstBytesRef>?, frameData: FstBytesRef, length: Int): Frame {
            scratchReader.reset(frameData.bytes, frameData.offset, frameData.length)
            val code = scratchReader.readVLong()
            val fpSeek = code ushr Lucene40BlockTreeConstants.OUTPUT_FLAGS_NUM_BITS
            val f = getFrame(1 + currentFrame.ord)
            f.hasTerms = (code.toInt() and Lucene40BlockTreeConstants.OUTPUT_FLAG_HAS_TERMS) != 0
            f.hasTermsOrig = f.hasTerms
            f.isFloor = (code.toInt() and Lucene40BlockTreeConstants.OUTPUT_FLAG_IS_FLOOR) != 0
            if (f.isFloor) {
                f.setFloorData(scratchReader, frameData)
            }
            return pushFrame(arc, fpSeek, length)
        }

        private fun pushFrame(arc: Fst.Arc<FstBytesRef>?, fp: Long, length: Int): Frame {
            val f = getFrame(1 + currentFrame.ord)
            f.arc = arc
            if (f.fpOrig == fp && f.nextEnt != -1) {
                if (f.ord > targetBeforeCurrentLength) {
                    f.rewind()
                }
            } else {
                f.nextEnt = -1
                f.prefix = length
                f.state.termBlockOrd = 0
                f.fpOrig = fp
                f.fp = fp
                f.lastSubFP = -1L
            }
            return f
        }

        override fun seekExact(term: String): Boolean = seekExactBytes(term.encodeToByteArray())

        fun seekExactBytes(target: ByteArray): Boolean {
            if (fr.numTerms > 0L) {
                if (compareUnsigned(target, 0, target.size, fr.minTerm, 0, fr.minTerm.size) < 0 ||
                    compareUnsigned(target, 0, target.size, fr.maxTerm, 0, fr.maxTerm.size) > 0
                ) {
                    return false
                }
            }
            growTerm(1 + target.size)
            var arc: Fst.Arc<FstBytesRef>
            var targetUpto: Int
            var output: FstBytesRef
            targetBeforeCurrentLength = currentFrame.ord

            if (currentFrame !== staticFrame) {
                arc = arcs[0]
                output = arc.output ?: FstBytesRef.EMPTY
                targetUpto = 0
                var lastFrame = stack[0]!!
                val targetLimit = minOf(target.size, validIndexPrefix)
                var cmp = 0
                while (targetUpto < targetLimit) {
                    cmp = (termBytes[targetUpto].toInt() and 0xFF) - (target[targetUpto].toInt() and 0xFF)
                    if (cmp != 0) break
                    arc = arcs[1 + targetUpto]
                    val ao = arc.output
                    if (ao != null && ao.length > 0) output = ByteSequenceOutputs.add(output, ao)
                    if (arc.isFinal) lastFrame = stack[1 + lastFrame.ord]!!
                    targetUpto++
                }
                if (cmp == 0) {
                    cmp = compareUnsigned(termBytes, targetUpto, termLength, target, targetUpto, target.size)
                }
                when {
                    cmp < 0 -> currentFrame = lastFrame
                    cmp > 0 -> {
                        targetBeforeCurrentLength = lastFrame.ord
                        currentFrame = lastFrame
                        currentFrame.rewind()
                    }
                    else -> return termExists
                }
            } else {
                targetBeforeCurrentLength = -1
                arc = fr.index.getFirstArc(arcs[0])
                output = arc.output ?: FstBytesRef.EMPTY
                currentFrame = staticFrame
                targetUpto = 0
                val rootOut = ByteSequenceOutputs.add(output, arc.nextFinalOutput ?: FstBytesRef.EMPTY)
                currentFrame = pushFrame(arc, rootOut, 0)
            }

            while (targetUpto < target.size) {
                val targetLabel = target[targetUpto].toInt() and 0xFF
                val nextArc = fr.index.findTargetArc(targetLabel, arc, getArc(1 + targetUpto), fstReader)
                if (nextArc == null) {
                    validIndexPrefix = currentFrame.prefix
                    currentFrame.scanToFloorFrame(target)
                    if (!currentFrame.hasTerms) {
                        termExists = false
                        termBytes[targetUpto] = targetLabel.toByte()
                        termLength = 1 + targetUpto
                        return false
                    }
                    currentFrame.loadBlock()
                    return currentFrame.scanToTerm(target, exactOnly = true) == SeekStatus.FOUND
                } else {
                    arc = nextArc
                    termBytes[targetUpto] = targetLabel.toByte()
                    val ao = arc.output
                    if (ao != null && ao.length > 0) output = ByteSequenceOutputs.add(output, ao)
                    targetUpto++
                    if (arc.isFinal) {
                        val finalOut = ByteSequenceOutputs.add(output, arc.nextFinalOutput ?: FstBytesRef.EMPTY)
                        currentFrame = pushFrame(arc, finalOut, targetUpto)
                    }
                }
            }

            validIndexPrefix = currentFrame.prefix
            currentFrame.scanToFloorFrame(target)
            if (!currentFrame.hasTerms) {
                termExists = false
                termLength = targetUpto
                return false
            }
            currentFrame.loadBlock()
            return currentFrame.scanToTerm(target, exactOnly = true) == SeekStatus.FOUND
        }

        override fun seekCeil(term: String): SeekStatus = seekCeilBytes(term.encodeToByteArray())

        fun seekCeilBytes(target: ByteArray): SeekStatus {
            growTerm(1 + target.size)
            var arc: Fst.Arc<FstBytesRef>
            var targetUpto: Int
            var output: FstBytesRef
            targetBeforeCurrentLength = currentFrame.ord

            if (currentFrame !== staticFrame) {
                arc = arcs[0]
                output = arc.output ?: FstBytesRef.EMPTY
                targetUpto = 0
                var lastFrame = stack[0]!!
                val targetLimit = minOf(target.size, validIndexPrefix)
                var cmp = 0
                while (targetUpto < targetLimit) {
                    cmp = (termBytes[targetUpto].toInt() and 0xFF) - (target[targetUpto].toInt() and 0xFF)
                    if (cmp != 0) break
                    arc = arcs[1 + targetUpto]
                    val ao = arc.output
                    if (ao != null && ao.length > 0) output = ByteSequenceOutputs.add(output, ao)
                    if (arc.isFinal) lastFrame = stack[1 + lastFrame.ord]!!
                    targetUpto++
                }
                if (cmp == 0) {
                    cmp = compareUnsigned(termBytes, targetUpto, termLength, target, targetUpto, target.size)
                }
                when {
                    cmp < 0 -> currentFrame = lastFrame
                    cmp > 0 -> {
                        targetBeforeCurrentLength = 0
                        currentFrame = lastFrame
                        currentFrame.rewind()
                    }
                    else -> {
                        if (termExists) return SeekStatus.FOUND
                    }
                }
            } else {
                targetBeforeCurrentLength = -1
                arc = fr.index.getFirstArc(arcs[0])
                output = arc.output ?: FstBytesRef.EMPTY
                currentFrame = staticFrame
                targetUpto = 0
                val rootOut = ByteSequenceOutputs.add(output, arc.nextFinalOutput ?: FstBytesRef.EMPTY)
                currentFrame = pushFrame(arc, rootOut, 0)
            }

            while (targetUpto < target.size) {
                val targetLabel = target[targetUpto].toInt() and 0xFF
                val nextArc = fr.index.findTargetArc(targetLabel, arc, getArc(1 + targetUpto), fstReader)
                if (nextArc == null) {
                    validIndexPrefix = currentFrame.prefix
                    currentFrame.scanToFloorFrame(target)
                    currentFrame.loadBlock()
                    val result = currentFrame.scanToTerm(target, exactOnly = false)
                    if (result == SeekStatus.END) {
                        growTerm(target.size)
                        target.copyInto(termBytes)
                        termLength = target.size
                        termExists = false
                        return if (next() != null) SeekStatus.NOT_FOUND else SeekStatus.END
                    }
                    return result
                } else {
                    termBytes[targetUpto] = targetLabel.toByte()
                    arc = nextArc
                    val ao = arc.output
                    if (ao != null && ao.length > 0) output = ByteSequenceOutputs.add(output, ao)
                    targetUpto++
                    if (arc.isFinal) {
                        val finalOut = ByteSequenceOutputs.add(output, arc.nextFinalOutput ?: FstBytesRef.EMPTY)
                        currentFrame = pushFrame(arc, finalOut, targetUpto)
                    }
                }
            }

            validIndexPrefix = currentFrame.prefix
            currentFrame.scanToFloorFrame(target)
            currentFrame.loadBlock()
            val result = currentFrame.scanToTerm(target, exactOnly = false)
            if (result == SeekStatus.END) {
                growTerm(target.size)
                target.copyInto(termBytes)
                termLength = target.size
                termExists = false
                return if (next() != null) SeekStatus.NOT_FOUND else SeekStatus.END
            }
            return result
        }

        override fun next(): String? = nextBytes()?.decodeToString()

        fun nextBytes(): ByteArray? {
            if (input == null) {
                val arc = fr.index.getFirstArc(arcs[0])
                val empty = ByteSequenceOutputs.add(
                    arc.output ?: FstBytesRef.EMPTY,
                    arc.nextFinalOutput ?: FstBytesRef.EMPTY,
                )
                currentFrame = staticFrame
                currentFrame = pushFrame(arc, empty, 0)
                currentFrame.loadBlock()
            }
            targetBeforeCurrentLength = currentFrame.ord
            if (currentFrame === staticFrame) {
                val found = seekExactBytes(termBytes.copyOf(termLength))
                check(found)
            }
            while (currentFrame.nextEnt == currentFrame.entCount) {
                if (!currentFrame.isLastInFloor) {
                    currentFrame.loadNextFloorBlock()
                    break
                } else {
                    if (currentFrame.ord == 0) {
                        termLength = 0
                        validIndexPrefix = 0
                        currentFrame.rewind()
                        termExists = false
                        return null
                    }
                    val lastFP = currentFrame.fpOrig
                    currentFrame = stack[currentFrame.ord - 1]!!
                    if (currentFrame.nextEnt == -1 || currentFrame.lastSubFP != lastFP) {
                        currentFrame.scanToFloorFrame(termBytes.copyOf(termLength))
                        currentFrame.loadBlock()
                        currentFrame.scanToSubBlock(lastFP)
                    }
                    validIndexPrefix = minOf(validIndexPrefix, currentFrame.prefix)
                }
            }
            while (true) {
                if (currentFrame.next()) {
                    currentFrame = pushFrame(null, currentFrame.lastSubFP, termLength)
                    currentFrame.loadBlock()
                } else {
                    return termBytes.copyOf(termLength)
                }
            }
        }

        override fun term(): String = termBytes.decodeToString(0, termLength)
        override fun termBytes(): ByteArray = termBytes.copyOf(termLength)

        override fun docFreq(): Int {
            currentFrame.decodeMetaData()
            return currentFrame.state.docFreq
        }

        override fun totalTermFreq(): Long {
            currentFrame.decodeMetaData()
            return currentFrame.state.totalTermFreq
        }

        override fun postings(flags: Int): PostingsEnum {
            currentFrame.decodeMetaData()
            return fr.parent.postingsReader.postings(fr.fieldInfo, currentFrame.state, flags)
        }

        override fun impacts(flags: Int): ImpactsEnum {
            currentFrame.decodeMetaData()
            return fr.parent.postingsReader.impacts(fr.fieldInfo, currentFrame.state, flags)
        }

        override fun termState(): TermState {
            currentFrame.decodeMetaData()
            return BlockTermStateWrapper(currentFrame.state.clone())
        }

        override fun seekExact(term: String, state: TermState) {
            val target = term.encodeToByteArray()
            if (compareUnsigned(target, 0, target.size, termBytes, 0, termLength) != 0 || !termExists) {
                val wrapper = state as BlockTermStateWrapper
                currentFrame = staticFrame
                currentFrame.state.copyFrom(wrapper.inner)
                growTerm(target.size)
                target.copyInto(termBytes)
                termLength = target.size
                currentFrame.metaDataUpto = currentFrame.getTermBlockOrd()
                validIndexPrefix = 0
                termExists = true
            }
        }

        private class Frame(private val ste: Lucene40TermsEnum, val ord: Int) {
            private val version = ste.fr.parent.version
            val state: Lucene8xBlockTermState = ste.fr.parent.postingsReader.newTermState().apply {
                totalTermFreq = -1L
            }

            var arc: Fst.Arc<FstBytesRef>? = null
            var fp: Long = 0L
            var fpOrig: Long = 0L
            var fpEnd: Long = 0L
            var prefix: Int = 0
            var entCount: Int = 0
            var nextEnt: Int = -1
            var isLastInFloor: Boolean = false
            var isLeafBlock: Boolean = false
            var hasTerms: Boolean = false
            var hasTermsOrig: Boolean = false
            var isFloor: Boolean = false
            var lastSubFP: Long = -1L
            var metaDataUpto: Int = 0

            private var floorData = ByteArray(32)
            private val floorDataReader = ByteArrayDataInput()
            private var numFollowFloorBlocks = 0
            private var nextFloorLabel = 0

            private var suffixBytes = ByteArray(128)
            private val suffixesReader = ByteArrayDataInput()
            private var suffixLengthBytes: ByteArray? =
                if (version >= Lucene40BlockTreeConstants.VERSION_COMPRESSED_SUFFIXES) ByteArray(32) else null
            private val suffixLengthsReader =
                if (version >= Lucene40BlockTreeConstants.VERSION_COMPRESSED_SUFFIXES) ByteArrayDataInput() else suffixesReader

            private var statBytes = ByteArray(64)
            private val statsReader = ByteArrayDataInput()
            private var statsSingletonRunLength = 0

            private var metaBytes = ByteArray(32)
            private val metaReader = ByteArrayDataInput()

            private var startBytePos = 0
            private var suffix = 0
            private var subCode = 0L

            fun setFloorData(reader: ByteArrayDataInput, source: FstBytesRef) {
                val numBytes = source.length - (reader.position - source.offset)
                if (numBytes > floorData.size) floorData = ByteArray(numBytes)
                source.bytes.copyInto(floorData, 0, reader.position, reader.position + numBytes)
                floorDataReader.reset(floorData, 0, numBytes)
                numFollowFloorBlocks = floorDataReader.readVInt()
                nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
            }

            fun getTermBlockOrd(): Int = if (isLeafBlock) nextEnt else state.termBlockOrd

            fun loadNextFloorBlock() {
                fp = fpEnd
                nextEnt = -1
                loadBlock()
            }

            fun loadBlock() {
                val stream = ste.ensureInput()
                if (nextEnt != -1) return
                stream.seek(fp)
                val code = stream.readVInt()
                entCount = code ushr 1
                isLastInFloor = (code and 1) != 0

                if (version >= Lucene40BlockTreeConstants.VERSION_COMPRESSED_SUFFIXES) {
                    val codeL = stream.readVLong()
                    isLeafBlock = (codeL and 0x04L) != 0L
                    val numSuffixBytes = (codeL ushr 3).toInt()
                    if (suffixBytes.size < numSuffixBytes) suffixBytes = ByteArray(numSuffixBytes)
                    val alg = Lucene40CompressionAlgorithm.byCode((codeL and 0x03L).toInt())
                    alg.read(stream, suffixBytes, numSuffixBytes)
                    suffixesReader.reset(suffixBytes, 0, numSuffixBytes)

                    val lenCode = stream.readVInt()
                    val allEqual = (lenCode and 1) != 0
                    val numLenBytes = lenCode ushr 1
                    var lenBuf = suffixLengthBytes!!
                    if (lenBuf.size < numLenBytes) {
                        lenBuf = ByteArray(numLenBytes)
                        suffixLengthBytes = lenBuf
                    }
                    if (allEqual) {
                        lenBuf.fill(stream.readByte(), 0, numLenBytes)
                    } else if (numLenBytes > 0) {
                        stream.readBytes(lenBuf, 0, numLenBytes)
                    }
                    suffixLengthsReader.reset(lenBuf, 0, numLenBytes)
                } else {
                    val sCode = stream.readVInt()
                    isLeafBlock = (sCode and 1) != 0
                    val numBytes = sCode ushr 1
                    if (suffixBytes.size < numBytes) suffixBytes = ByteArray(numBytes)
                    if (numBytes > 0) stream.readBytes(suffixBytes, 0, numBytes)
                    suffixesReader.reset(suffixBytes, 0, numBytes)
                }

                val statLen = stream.readVInt()
                if (statBytes.size < statLen) statBytes = ByteArray(statLen)
                if (statLen > 0) stream.readBytes(statBytes, 0, statLen)
                statsReader.reset(statBytes, 0, statLen)
                statsSingletonRunLength = 0
                metaDataUpto = 0
                state.termBlockOrd = 0
                nextEnt = 0
                lastSubFP = -1L

                val metaLen = stream.readVInt()
                if (metaBytes.size < metaLen) metaBytes = ByteArray(metaLen)
                if (metaLen > 0) stream.readBytes(metaBytes, 0, metaLen)
                metaReader.reset(metaBytes, 0, metaLen)
                fpEnd = stream.filePointer
            }

            fun rewind() {
                fp = fpOrig
                nextEnt = -1
                hasTerms = hasTermsOrig
                if (isFloor) {
                    floorDataReader.rewind()
                    numFollowFloorBlocks = floorDataReader.readVInt()
                    nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
                }
            }

            fun next(): Boolean = if (isLeafBlock) {
                nextLeaf()
                false
            } else {
                nextNonLeaf()
            }

            private fun nextLeaf() {
                nextEnt++
                suffix = suffixLengthsReader.readVInt()
                startBytePos = suffixesReader.position
                ste.growTerm(prefix + suffix)
                if (suffix > 0) suffixesReader.readBytes(ste.termBytes, prefix, suffix)
                ste.termLength = prefix + suffix
                ste.termExists = true
            }

            private fun nextNonLeaf(): Boolean {
                while (true) {
                    if (nextEnt == entCount) {
                        loadNextFloorBlock()
                        if (isLeafBlock) {
                            nextLeaf()
                            return false
                        }
                        continue
                    }
                    nextEnt++
                    val code = suffixLengthsReader.readVInt()
                    suffix = code ushr 1
                    startBytePos = suffixesReader.position
                    ste.growTerm(prefix + suffix)
                    if (suffix > 0) suffixesReader.readBytes(ste.termBytes, prefix, suffix)
                    ste.termLength = prefix + suffix
                    if ((code and 1) == 0) {
                        ste.termExists = true
                        subCode = 0L
                        state.termBlockOrd++
                        return false
                    } else {
                        ste.termExists = false
                        subCode = suffixLengthsReader.readVLong()
                        lastSubFP = fp - subCode
                        return true
                    }
                }
            }

            fun scanToFloorFrame(target: ByteArray) {
                if (!isFloor || target.size <= prefix) return
                val targetLabel = target[prefix].toInt() and 0xFF
                if (targetLabel < nextFloorLabel) return
                var newFP = fpOrig
                while (true) {
                    val code = floorDataReader.readVLong()
                    newFP = fpOrig + (code ushr 1)
                    hasTerms = (code and 1L) != 0L
                    isLastInFloor = numFollowFloorBlocks == 1
                    numFollowFloorBlocks--
                    if (isLastInFloor) {
                        nextFloorLabel = 256
                        break
                    } else {
                        nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
                        if (targetLabel < nextFloorLabel) break
                    }
                }
                if (newFP != fp) {
                    nextEnt = -1
                    fp = newFP
                }
            }

            fun decodeMetaData() {
                val limit = getTermBlockOrd()
                var absolute = metaDataUpto == 0
                while (metaDataUpto < limit) {
                    if (version >= Lucene40BlockTreeConstants.VERSION_COMPRESSED_SUFFIXES) {
                        if (statsSingletonRunLength > 0) {
                            state.docFreq = 1
                            state.totalTermFreq = 1L
                            statsSingletonRunLength--
                        } else {
                            val token = statsReader.readVInt()
                            if ((token and 1) == 1) {
                                state.docFreq = 1
                                state.totalTermFreq = 1L
                                statsSingletonRunLength = token ushr 1
                            } else {
                                state.docFreq = token ushr 1
                                state.totalTermFreq = if (!ste.fr.fieldInfo.indexOptions.hasFreqs) {
                                    state.docFreq.toLong()
                                } else {
                                    state.docFreq.toLong() + statsReader.readVLong()
                                }
                            }
                        }
                    } else {
                        state.docFreq = statsReader.readVInt()
                        state.totalTermFreq = if (!ste.fr.fieldInfo.indexOptions.hasFreqs) {
                            state.docFreq.toLong()
                        } else {
                            state.docFreq.toLong() + statsReader.readVLong()
                        }
                    }
                    ste.fr.parent.postingsReader.decodeTerm(metaReader, ste.fr.fieldInfo, state, absolute)
                    metaDataUpto++
                    absolute = false
                }
                state.termBlockOrd = metaDataUpto
            }

            fun scanToSubBlock(subFP: Long) {
                if (lastSubFP == subFP) return
                val targetSubCode = fp - subFP
                while (true) {
                    nextEnt++
                    val code = suffixLengthsReader.readVInt()
                    suffixesReader.skipBytes((code ushr 1).toLong())
                    if ((code and 1) != 0) {
                        val s = suffixLengthsReader.readVLong()
                        if (s == targetSubCode) {
                            lastSubFP = subFP
                            return
                        }
                    } else {
                        state.termBlockOrd++
                    }
                }
            }

            fun scanToTerm(target: ByteArray, exactOnly: Boolean): SeekStatus =
                if (isLeafBlock) scanToTermLeaf(target, exactOnly) else scanToTermNonLeaf(target, exactOnly)

            private fun scanToTermLeaf(target: ByteArray, exactOnly: Boolean): SeekStatus {
                ste.termExists = true
                subCode = 0L
                if (nextEnt == entCount) {
                    if (exactOnly) fillTerm()
                    return SeekStatus.END
                }
                while (nextEnt < entCount) {
                    nextEnt++
                    suffix = suffixLengthsReader.readVInt()
                    startBytePos = suffixesReader.position
                    suffixesReader.skipBytes(suffix.toLong())
                    val cmp = compareUnsigned(
                        suffixBytes,
                        startBytePos,
                        startBytePos + suffix,
                        target,
                        prefix,
                        target.size,
                    )
                    if (cmp > 0) {
                        fillTerm()
                        return SeekStatus.NOT_FOUND
                    } else if (cmp == 0) {
                        fillTerm()
                        return SeekStatus.FOUND
                    }
                }
                if (exactOnly) fillTerm()
                return SeekStatus.END
            }

            private fun scanToTermNonLeaf(target: ByteArray, exactOnly: Boolean): SeekStatus {
                if (nextEnt == entCount) {
                    if (exactOnly) {
                        fillTerm()
                        ste.termExists = subCode == 0L
                    }
                    return SeekStatus.END
                }
                while (nextEnt < entCount) {
                    nextEnt++
                    val code = suffixLengthsReader.readVInt()
                    suffix = code ushr 1
                    val termLen = prefix + suffix
                    startBytePos = suffixesReader.position
                    suffixesReader.skipBytes(suffix.toLong())
                    ste.termExists = (code and 1) == 0
                    if (ste.termExists) {
                        state.termBlockOrd++
                        subCode = 0L
                    } else {
                        subCode = suffixLengthsReader.readVLong()
                        lastSubFP = fp - subCode
                    }
                    val cmp = compareUnsigned(
                        suffixBytes,
                        startBytePos,
                        startBytePos + suffix,
                        target,
                        prefix,
                        target.size,
                    )
                    if (cmp > 0) {
                        fillTerm()
                        if (!exactOnly && !ste.termExists) {
                            ste.currentFrame = ste.pushFrame(null, ste.currentFrame.lastSubFP, termLen)
                            ste.currentFrame.loadBlock()
                            while (ste.currentFrame.next()) {
                                ste.currentFrame = ste.pushFrame(null, ste.currentFrame.lastSubFP, ste.termLength)
                                ste.currentFrame.loadBlock()
                            }
                        }
                        return SeekStatus.NOT_FOUND
                    } else if (cmp == 0) {
                        fillTerm()
                        return SeekStatus.FOUND
                    }
                }
                if (exactOnly) fillTerm()
                return SeekStatus.END
            }

            private fun fillTerm() {
                val termLen = prefix + suffix
                ste.growTerm(termLen)
                if (suffix > 0) {
                    suffixBytes.copyInto(ste.termBytes, destinationOffset = prefix, startIndex = startBytePos, endIndex = startBytePos + suffix)
                }
                ste.termLength = termLen
            }
        }
    }
}

private fun compareUnsigned(a: ByteArray, aFrom: Int, aTo: Int, b: ByteArray, bFrom: Int, bTo: Int): Int {
    val aLen = aTo - aFrom
    val bLen = bTo - bFrom
    val minLen = minOf(aLen, bLen)
    for (i in 0 until minLen) {
        val cmp = (a[aFrom + i].toInt() and 0xFF) - (b[bFrom + i].toInt() and 0xFF)
        if (cmp != 0) return cmp
    }
    return aLen - bLen
}
