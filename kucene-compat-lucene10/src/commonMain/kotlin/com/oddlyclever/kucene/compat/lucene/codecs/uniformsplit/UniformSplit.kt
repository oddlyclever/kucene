package com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.StringHelper
import com.oddlyclever.kucene.compat.lucene.codecs.BlockTermState
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsReaderBase
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsWriterBase
import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.BytesRefFstEnum
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.FstUtil
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.compat.lucene10.Lucene104BlockTermState
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsFormat
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.automaton.ByteRunnable
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.Transition
import com.oddlyclever.kucene.store.automaton.TransitionAccessor
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.jvm.JvmOverloads

// Ported from Apache Lucene 10.6.0 org.apache.lucene.codecs.uniformsplit (Apache License 2.0).
// The on-disk layout (.ustb blocks, .ustd FST dictionary) is byte-identical to Lucene's and is
// verified by two-way differential tests in jvmTest.

internal fun IndexOptions.usHasFreqs(): Boolean = this != IndexOptions.NONE && this != IndexOptions.DOCS

internal fun IndexOptions.usHasPositions(): Boolean =
    this == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS || this == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

internal fun IndexOptions.usHasOffsets(): Boolean = this == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

/** Unsigned lexicographic comparison of two byte slices, like Lucene's `BytesRef.compareTo`. */
internal fun compareBytes(a: ByteArray, aLen: Int, b: ByteArray, bLen: Int): Int {
    val n = minOf(aLen, bLen)
    for (i in 0 until n) {
        val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        if (d != 0) return d
    }
    return aLen - bLen
}

internal fun BytesRef.compareTo(other: BytesRef): Int {
    val n = minOf(length, other.length)
    for (i in 0 until n) {
        val d = (bytes[offset + i].toInt() and 0xFF) - (other.bytes[other.offset + i].toInt() and 0xFF)
        if (d != 0) return d
    }
    return length - other.length
}

internal fun BytesRef.deepCopy(): BytesRef = BytesRef(bytes.copyOfRange(offset, offset + length))

/**
 * Encodes a block of bytes (for example to compress or encrypt it) before UniformSplit writes it,
 * like Lucene's `org.apache.lucene.codecs.uniformsplit.BlockEncoder`. It must be paired with a
 * [BlockDecoder] that reverses it.
 */
public fun interface BlockEncoder {
    /** Encodes the next [length] bytes of [blockBytes]. */
    public fun encode(blockBytes: DataInput, length: Long): WritableBytes

    /** Encoded bytes, ready to be written. */
    public interface WritableBytes {
        /** Number of encoded bytes. */
        public fun size(): Long

        /** Writes the encoded bytes to [dataOutput]. */
        public fun writeTo(dataOutput: DataOutput)
    }
}

/** Decodes a block written through a [BlockEncoder], like Lucene's `BlockDecoder`. */
public fun interface BlockDecoder {
    /** Decodes the next [length] encoded bytes of [blockBytes]. */
    public fun decode(blockBytes: DataInput, length: Long): BytesRef
}

/**
 * The header of a UniformSplit terms block: line count, base postings file pointers, and offsets to
 * the term states and the middle line, like Lucene's `BlockHeader`.
 */
public open class BlockHeader protected constructor() {
    /** Number of lines (terms) in the block. */
    public var linesCount: Int = 0
        protected set

    /** Base `.doc` file pointer the block's term states are relative to. */
    public var baseDocsFP: Long = 0L
        protected set

    /** Base `.pos` file pointer the block's term states are relative to. */
    public var basePositionsFP: Long = 0L
        protected set

    /** Base `.pay` file pointer the block's term states are relative to. */
    public var basePayloadsFP: Long = 0L
        protected set

    /** Offset of the term states, relative to the first line. */
    public var termStatesBaseOffset: Int = 0
        protected set

    /** Index of the middle line, which is an incremental-encoding seed. */
    public var middleLineIndex: Int = 0
        protected set

    /** Offset of the middle line, relative to the first line. */
    public var middleLineOffset: Int = 0
        protected set

    /** Resets every field; [middleLineIndex] is derived from [linesCount]. */
    public fun reset(
        linesCount: Int,
        baseDocsFP: Long,
        basePositionsFP: Long,
        basePayloadsFP: Long,
        termStatesBaseOffset: Int,
        middleTermOffset: Int,
    ): BlockHeader {
        this.baseDocsFP = baseDocsFP
        this.basePositionsFP = basePositionsFP
        this.basePayloadsFP = basePayloadsFP
        this.linesCount = linesCount
        this.middleLineIndex = linesCount shr 1
        this.termStatesBaseOffset = termStatesBaseOffset
        this.middleLineOffset = middleTermOffset
        return this
    }

    /** Estimated heap usage. */
    public open fun ramBytesUsed(): Long = RAM_USAGE

    /** Reads and writes [BlockHeader]s. */
    public open class Serializer {
        /** Writes [blockHeader] to [output]. */
        public open fun write(output: DataOutput, blockHeader: BlockHeader) {
            check(blockHeader.linesCount > 0) { "Block header is not initialized" }
            output.writeVInt(blockHeader.linesCount)
            output.writeVLong(blockHeader.baseDocsFP)
            output.writeVLong(blockHeader.basePositionsFP)
            output.writeVLong(blockHeader.basePayloadsFP)
            output.writeVInt(blockHeader.termStatesBaseOffset)
            output.writeVInt(blockHeader.middleLineOffset)
        }

        /** Reads a header from [input] into [reuse], or a new header when [reuse] is `null`. */
        public open fun read(input: DataInput, reuse: BlockHeader?): BlockHeader {
            val linesCount = input.readVInt()
            if (linesCount <= 0 || linesCount > UniformSplitTermsWriter.MAX_NUM_BLOCK_LINES) {
                throw CorruptIndexException("Illegal number of lines in block: $linesCount")
            }
            val baseDocsFP = input.readVLong()
            val basePositionsFP = input.readVLong()
            val basePayloadsFP = input.readVLong()
            val termStatesBaseOffset = input.readVInt()
            if (termStatesBaseOffset < 0) {
                throw CorruptIndexException("Illegal termStatesBaseOffset= $termStatesBaseOffset")
            }
            val middleTermOffset = input.readVInt()
            if (middleTermOffset < 0) {
                throw CorruptIndexException("Illegal middleTermOffset= $middleTermOffset")
            }
            val blockHeader = reuse ?: BlockHeader()
            return blockHeader.reset(linesCount, baseDocsFP, basePositionsFP, basePayloadsFP, termStatesBaseOffset, middleTermOffset)
        }
    }

    public companion object {
        private const val RAM_USAGE: Long = 56L

        /** Creates an initialized header. */
        public fun create(
            linesCount: Int,
            baseDocsFP: Long,
            basePositionsFP: Long,
            basePayloadsFP: Long,
            termStatesBaseOffset: Int,
            middleLineOffset: Int,
        ): BlockHeader = BlockHeader().reset(linesCount, baseDocsFP, basePositionsFP, basePayloadsFP, termStatesBaseOffset, middleLineOffset)

        internal fun empty(): BlockHeader = BlockHeader()
    }
}

/**
 * A term with its minimal distinguishing prefix (MDP) length, like Lucene's `TermBytes`. The term is
 * held as a byte buffer whose first [length] bytes are the term; readers reuse the buffer.
 */
public open class TermBytes(mdpLength: Int, bytes: ByteArray, length: Int) {
    /** Minimal distinguishing prefix length relative to the previous term. */
    public var mdpLength: Int = 0
        protected set
    internal var bytes: ByteArray = bytes
    internal var length: Int = 0

    init {
        reset(mdpLength, bytes, length)
    }

    /** Creates term bytes for [term]. */
    public constructor(mdpLength: Int, term: BytesRef) : this(mdpLength, term.bytes.copyOfRange(term.offset, term.offset + term.length), term.length)

    /** Resets this instance to [mdpLength] over the first [length] bytes of [bytes]. */
    public fun reset(mdpLength: Int, bytes: ByteArray, length: Int): TermBytes {
        this.mdpLength = mdpLength
        this.bytes = bytes
        this.length = length
        return this
    }

    /** The term, as a view of the current bytes. */
    public val term: BytesRef get() = BytesRef(bytes, 0, length)

    /** Offset of the suffix that differs from the previous term. */
    public val suffixOffset: Int get() = maxOf(mdpLength - 1, 0)

    /** Length of the suffix that differs from the previous term. */
    public val suffixLength: Int get() = length - suffixOffset

    /** Estimated heap usage. */
    public open fun ramBytesUsed(): Long = 32L + RamUsageEstimator.sizeOf(bytes)

    public companion object {
        /** Minimal distinguishing prefix length of [currentTerm] relative to [previousTerm], capped at its length. */
        public fun computeMdpLength(previousTerm: BytesRef?, currentTerm: BytesRef): Int {
            val mdpLength = if (previousTerm == null) 1 else StringHelper.sortKeyLength(previousTerm, currentTerm)
            return minOf(mdpLength, currentTerm.length)
        }
    }
}

/** One line of a terms block: a term and the offset of its term state, like Lucene's `BlockLine`. */
public open class BlockLine private constructor(
    termBytes: TermBytes,
    termStateRelativeOffset: Int,
    /** The term state, set only while writing. */
    public val termState: BlockTermState?,
) {
    /** The line's term. */
    public var termBytes: TermBytes = termBytes
        protected set

    /** Offset of the line's term state, relative to the block's term states. */
    public var termStateRelativeOffset: Int = termStateRelativeOffset
        protected set

    /** A line to write, carrying [termState]. */
    public constructor(termBytes: TermBytes, termState: BlockTermState?) : this(termBytes, -1, termState)

    /** A line that was read, pointing at its term state. */
    public constructor(termBytes: TermBytes, termStateRelativeOffset: Int) : this(termBytes, termStateRelativeOffset, null)

    /** Resets a read line. */
    public fun reset(termBytes: TermBytes, termStateRelativeOffset: Int): BlockLine {
        check(termState == null)
        this.termBytes = termBytes
        this.termStateRelativeOffset = termStateRelativeOffset
        return this
    }

    /** Estimated heap usage. */
    public open fun ramBytesUsed(): Long = 32L + termBytes.ramBytesUsed() + (if (termState == null) 0L else DeltaBaseTermStateSerializer.ramBytesUsed(termState))

    /** Reads and writes lines with incremental term encoding. */
    public open class Serializer {
        /** The reader's reusable current-term buffer. */
        protected var currentTerm: ByteArray = ByteArray(64)
        protected var currentTermLength: Int = 0

        /** Reads one line; [isIncrementalEncodingSeed] lines carry their whole term. */
        public open fun readLine(blockInput: DataInput, isIncrementalEncodingSeed: Boolean, reuse: BlockLine?): BlockLine {
            val termStateRelativeOffset = blockInput.readVInt()
            if (termStateRelativeOffset < 0) {
                throw CorruptIndexException("Illegal termStateRelativeOffset= $termStateRelativeOffset")
            }
            return if (reuse == null) {
                BlockLine(readIncrementallyEncodedTerm(blockInput, isIncrementalEncodingSeed, null), termStateRelativeOffset)
            } else {
                reuse.reset(readIncrementallyEncodedTerm(blockInput, isIncrementalEncodingSeed, reuse.termBytes), termStateRelativeOffset)
            }
        }

        /** Writes [line]'s term relative to [previousLine], with its term state offset. */
        public open fun writeLine(
            blockOutput: DataOutput,
            line: BlockLine,
            previousLine: BlockLine?,
            termStateRelativeOffset: Int,
            isIncrementalEncodingSeed: Boolean,
        ) {
            blockOutput.writeVInt(termStateRelativeOffset)
            writeIncrementallyEncodedTerm(line.termBytes, previousLine?.termBytes, isIncrementalEncodingSeed, blockOutput)
        }

        /** Writes [line]'s term state. */
        public open fun writeLineTermState(
            termStatesOutput: DataOutput,
            line: BlockLine,
            fieldInfo: FieldInfo,
            encoder: DeltaBaseTermStateSerializer,
        ) {
            encoder.writeTermState(termStatesOutput, fieldInfo, checkNotNull(line.termState))
        }

        protected open fun writeIncrementallyEncodedTerm(
            termBytes: TermBytes,
            previousTermBytes: TermBytes?,
            isIncrementalEncodingSeed: Boolean,
            blockOutput: DataOutput,
        ) {
            if (isIncrementalEncodingSeed) {
                blockOutput.writeVLong(termBytes.length.toLong())
                blockOutput.writeBytes(termBytes.bytes, 0, termBytes.length)
                return
            }
            if (termBytes.length == 0) {
                blockOutput.writeVLong(0L)
                return
            }
            val previous = checkNotNull(previousTermBytes)
            val numMdpBits = numBitsToEncode(previous.length)
            val mdpAndSuffixLengths = (termBytes.suffixLength.toLong() shl numMdpBits) or (termBytes.mdpLength - 1).toLong()
            blockOutput.writeVLong(mdpAndSuffixLengths)
            blockOutput.writeBytes(termBytes.bytes, termBytes.suffixOffset, termBytes.suffixLength)
        }

        protected open fun readIncrementallyEncodedTerm(
            blockInput: DataInput,
            isIncrementalEncodingSeed: Boolean,
            reuse: TermBytes?,
        ): TermBytes {
            val mdpLength: Int
            if (isIncrementalEncodingSeed) {
                val length = blockInput.readVLong().toInt()
                mdpLength = if (length == 0) 0 else 1
                readBytes(blockInput, 0, length)
            } else {
                val mdpAndSuffixLengths = blockInput.readVLong()
                if (mdpAndSuffixLengths == 0L) {
                    mdpLength = 0
                    currentTermLength = 0
                } else {
                    val numMdpBits = numBitsToEncode(currentTermLength)
                    mdpLength = (mdpAndSuffixLengths and ((1L shl numMdpBits) - 1)).toInt() + 1
                    val suffixLength = (mdpAndSuffixLengths ushr numMdpBits).toInt()
                    readBytes(blockInput, mdpLength - 1, suffixLength)
                }
            }
            return reuse?.reset(mdpLength, currentTerm, currentTermLength)
                ?: TermBytes(mdpLength, currentTerm, currentTermLength)
        }

        protected fun readBytes(input: DataInput, offset: Int, length: Int) {
            if (offset < 0 || length < 0) throw CorruptIndexException("Illegal term bytes offset=$offset length=$length")
            val newLength = offset + length
            if (currentTerm.size < newLength) currentTerm = currentTerm.copyOf(maxOf(newLength, currentTerm.size * 3 / 2 + 1))
            currentTermLength = newLength
            input.readBytes(currentTerm, offset, length)
        }

        /** Estimated heap usage. */
        public open fun ramBytesUsed(): Long = 16L + RamUsageEstimator.sizeOf(currentTerm)

        public companion object {
            /** Bits needed to encode [i]. */
            public fun numBitsToEncode(i: Int): Int = 32 - i.countLeadingZeroBits()
        }
    }
}

/**
 * Writes and reads Lucene 10.4 postings term states relative to per-block base file pointers, like
 * Lucene's `DeltaBaseTermStateSerializer`. The states are [Lucene104BlockTermState]s.
 */
public open class DeltaBaseTermStateSerializer {
    /** Base `.doc` file pointer of the current block. */
    public var baseDocStartFP: Long = 0L
        protected set

    /** Base `.pos` file pointer of the current block. */
    public var basePosStartFP: Long = 0L
        protected set

    /** Base `.pay` file pointer of the current block. */
    public var basePayStartFP: Long = 0L
        protected set

    /** Resets the base file pointers to 0; called before writing each block. */
    public fun resetBaseStartFP() {
        baseDocStartFP = 0L
        basePosStartFP = 0L
        basePayStartFP = 0L
    }

    /** Writes [termState] for [fieldInfo]. */
    public open fun writeTermState(termStatesOutput: DataOutput, fieldInfo: FieldInfo, termState: BlockTermState) {
        val indexOptions = fieldInfo.indexOptions
        val hasFreqs = indexOptions != IndexOptions.DOCS
        val hasPositions = indexOptions.usHasPositions()
        val hasOffsets = indexOptions.usHasOffsets()
        val hasPayloads = fieldInfo.storePayloads
        val typed = termState as? Lucene104BlockTermState
            ?: throw IllegalArgumentException("UniformSplit requires Lucene 10.4 postings term states")
        val inner = typed.inner
        termStatesOutput.writeVInt(typed.docFreq)
        if (hasFreqs) {
            termStatesOutput.writeVLong(typed.totalTermFreq - typed.docFreq)
        }
        if (inner.singletonDocId != -1) {
            termStatesOutput.writeVInt(inner.singletonDocId)
        } else {
            if (baseDocStartFP == 0L) baseDocStartFP = inner.docStartFp
            termStatesOutput.writeVLong(inner.docStartFp - baseDocStartFP)
        }
        if (hasPositions) {
            if (basePosStartFP == 0L) basePosStartFP = inner.posStartFp
            termStatesOutput.writeVLong(inner.posStartFp - basePosStartFP)
            if (hasPayloads || hasOffsets) {
                if (basePayStartFP == 0L) basePayStartFP = inner.payStartFp
                termStatesOutput.writeVLong(inner.payStartFp - basePayStartFP)
            }
            if (inner.lastPosBlockOffset != -1L) {
                termStatesOutput.writeVLong(inner.lastPosBlockOffset)
            }
        }
    }

    /** Reads a term state for [fieldInfo] into [reuse], or a new state when [reuse] is `null`. */
    public open fun readTermState(
        baseDocStartFP: Long,
        basePosStartFP: Long,
        basePayStartFP: Long,
        termStatesInput: DataInput,
        fieldInfo: FieldInfo,
        reuse: BlockTermState?,
    ): BlockTermState {
        val indexOptions = fieldInfo.indexOptions
        val hasFreqs = indexOptions != IndexOptions.DOCS
        val hasPositions = indexOptions.usHasPositions()
        val state = if (reuse != null) reset(reuse as Lucene104BlockTermState) else Lucene104BlockTermState()
        val inner = state.inner
        state.docFreq = termStatesInput.readVInt()
        state.totalTermFreq = if (hasFreqs) state.docFreq + termStatesInput.readVLong() else state.docFreq.toLong()
        if (state.totalTermFreq < state.docFreq) {
            throw CorruptIndexException("Illegal totalTermFreq=${state.totalTermFreq} docFreq=${state.docFreq}")
        }
        if (state.docFreq == 1) {
            inner.singletonDocId = termStatesInput.readVInt()
        } else {
            inner.docStartFp = baseDocStartFP + termStatesInput.readVLong()
        }
        if (hasPositions) {
            inner.posStartFp = basePosStartFP + termStatesInput.readVLong()
            val hasOffsets = indexOptions.usHasOffsets()
            if (hasOffsets || fieldInfo.storePayloads) {
                inner.payStartFp = basePayStartFP + termStatesInput.readVLong()
            }
            if (state.totalTermFreq > Lucene104PostingsFormat.BLOCK_SIZE) {
                inner.lastPosBlockOffset = termStatesInput.readVLong()
            }
        }
        inner.docFreq = state.docFreq
        inner.totalTermFreq = state.totalTermFreq
        return state
    }

    protected open fun reset(termState: Lucene104BlockTermState): Lucene104BlockTermState {
        termState.ord = 0L
        termState.docFreq = 0
        termState.totalTermFreq = 0L
        termState.termBlockOrd = 0
        termState.blockFilePointer = 0L
        val inner = termState.inner
        inner.docFreq = 0
        inner.totalTermFreq = 0L
        inner.docStartFp = 0L
        inner.posStartFp = 0L
        inner.payStartFp = 0L
        inner.lastPosBlockOffset = -1L
        inner.singletonDocId = -1
        return termState
    }

    /** Estimated heap usage. */
    public open fun ramBytesUsed(): Long = RAM_USAGE

    public companion object {
        private const val RAM_USAGE: Long = 40L

        /** Estimated heap usage of [termState]. */
        public fun ramBytesUsed(termState: TermState): Long = if (termState is Lucene104BlockTermState) 80L else 48L
    }
}

/**
 * Utility helpers estimating heap usage for UniformSplit dictionary structures, matching Apache
 * Lucene's `org.apache.lucene.codecs.uniformsplit.RamUsageUtil`.
 */
public object RamUsageUtil {
    private val BYTES_REF_BASE_RAM_USAGE: Long =
        RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
                RamUsageEstimator.NUM_BYTES_OBJECT_REF.toLong() +
                2 * Int.SIZE_BYTES,
        )
    private val BYTES_REF_BUILDER_BASE_RAM_USAGE: Long =
        RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
                RamUsageEstimator.NUM_BYTES_OBJECT_REF.toLong(),
        )
    private val HASH_MAP_BASE_RAM_USAGE: Long =
        RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
                4L * RamUsageEstimator.NUM_BYTES_OBJECT_REF +
                3L * Int.SIZE_BYTES +
                Float.SIZE_BYTES,
        )
    private val HASH_MAP_ENTRY_BASE_RAM_USAGE: Long =
        RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
                Int.SIZE_BYTES +
                3L * RamUsageEstimator.NUM_BYTES_OBJECT_REF,
        )
    private val UNMODIFIABLE_ARRAY_LIST_BASE_RAM_USAGE: Long =
        RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
                2L * RamUsageEstimator.NUM_BYTES_OBJECT_REF,
        ) + RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
                RamUsageEstimator.NUM_BYTES_OBJECT_REF.toLong() +
                2L * Int.SIZE_BYTES,
        )

    /** Returns estimated shallow + backing-array heap bytes used by [bytesRef]. */
    public fun ramBytesUsed(bytesRef: BytesRef): Long =
        BYTES_REF_BASE_RAM_USAGE + RamUsageEstimator.sizeOf(bytesRef.bytes)

    /** Returns estimated shallow + buffered heap bytes used by [bytesRefBuilder]. */
    public fun ramBytesUsed(bytesRefBuilder: BytesRefBuilder): Long =
        BYTES_REF_BUILDER_BASE_RAM_USAGE + ramBytesUsed(bytesRefBuilder.get())

    /** Returns estimated heap bytes used by [termState]. */
    public fun ramBytesUsed(termState: TermState): Long =
        DeltaBaseTermStateSerializer.ramBytesUsed(termState)

    /** Returns aligned heap size of a `ByteArray` of [length] bytes. */
    public fun ramBytesUsedByByteArrayOfLength(length: Int): Long =
        RamUsageEstimator.alignObjectSize(RamUsageEstimator.NUM_BYTES_ARRAY_HEADER.toLong() + length.toLong())

    /** Returns estimated heap bytes for a hash map holding [size] entries. */
    public fun ramBytesUsedByHashMapOfSize(size: Int): Long =
        HASH_MAP_BASE_RAM_USAGE +
            ramBytesUsedByObjectArrayOfLength((size / 0.6).toInt()) +
            HASH_MAP_ENTRY_BASE_RAM_USAGE * size

    /** Returns estimated heap bytes for an unmodifiable list backed by an array of [size]. */
    public fun ramBytesUsedByUnmodifiableArrayListOfSize(size: Int): Long =
        UNMODIFIABLE_ARRAY_LIST_BASE_RAM_USAGE + ramBytesUsedByObjectArrayOfLength(size)

    /** Returns aligned heap size of an object-reference array of [length] slots. */
    public fun ramBytesUsedByObjectArrayOfLength(length: Int): Long =
        RamUsageEstimator.alignObjectSize(
            RamUsageEstimator.NUM_BYTES_ARRAY_HEADER.toLong() +
                RamUsageEstimator.NUM_BYTES_OBJECT_REF.toLong() * length,
        )
}

/** Per-field statistics and block pointers, like Lucene's `FieldMetadata`. */
public open class FieldMetadata protected constructor(
    /** The field, or `null` for a union of fields. */
    public val fieldInfo: FieldInfo?,
    maxDoc: Int,
    /** Whether this metadata is being built by a writer. */
    protected val isMutable: Boolean,
) {
    /** Documents seen while writing, or `null` when read. */
    public val docsSeen: FixedBitSet? = if (isMutable) FixedBitSet(maxDoc) else null

    /** Sum of the terms' document frequencies. */
    public var sumDocFreq: Long = 0L
        internal set

    /** Number of terms. */
    public var numTerms: Long = 0L
        internal set

    /** Sum of the terms' total frequencies. */
    public var sumTotalTermFreq: Long = 0L
        internal set
    internal var docCountValue: Int = 0

    /** Start of the field's dictionary in the `.ustd` file. */
    public var dictionaryStartFP: Long = -1L

    /** Start of the field's first block. */
    public var firstBlockStartFP: Long = -1L

    /** Start of the field's last block. */
    public var lastBlockStartFP: Long = -1L

    /** The field's last term. */
    public var lastTerm: BytesRef? = null
        set(value) {
            field = checkNotNull(value)
        }

    /** Mutable metadata for writing [fieldInfo] in a segment of [maxDoc] documents. */
    public constructor(fieldInfo: FieldInfo, maxDoc: Int) : this(fieldInfo, maxDoc, true)

    /** Immutable metadata for a union of fields. */
    public constructor(dictionaryStartFP: Long, firstBlockStartFP: Long, lastBlockStartFP: Long, lastTerm: BytesRef) : this(null, 0, false) {
        this.dictionaryStartFP = dictionaryStartFP
        this.firstBlockStartFP = firstBlockStartFP
        this.lastBlockStartFP = lastBlockStartFP
        this.lastTerm = lastTerm
    }

    /** Number of documents with at least one term. */
    public val docCount: Int get() = docsSeen?.cardinality() ?: docCountValue

    /** Adds [state]'s statistics. */
    public fun updateStats(state: BlockTermState) {
        sumDocFreq += state.docFreq
        if (state.totalTermFreq > 0) sumTotalTermFreq += state.totalTermFreq
        numTerms++
    }

    /** Reads and writes [FieldMetadata]. */
    public open class Serializer {
        /** Writes [fieldMetadata]. */
        public open fun write(output: DataOutput, fieldMetadata: FieldMetadata) {
            val fieldInfo = checkNotNull(fieldMetadata.fieldInfo)
            check(fieldMetadata.numTerms > 0) { "There should be at least one term for field ${fieldInfo.name}: ${fieldMetadata.numTerms}" }
            val lastTerm = checkNotNull(fieldMetadata.lastTerm) { "you must set the last term" }
            output.writeVInt(fieldInfo.number)
            output.writeVLong(fieldMetadata.numTerms)
            output.writeVLong(fieldMetadata.sumDocFreq)
            if (fieldInfo.indexOptions.usHasFreqs()) {
                output.writeVLong(fieldMetadata.sumTotalTermFreq - fieldMetadata.sumDocFreq)
            }
            output.writeVInt(fieldMetadata.docCount)
            output.writeVLong(fieldMetadata.dictionaryStartFP)
            output.writeVLong(fieldMetadata.firstBlockStartFP)
            output.writeVLong(fieldMetadata.lastBlockStartFP)
            if (lastTerm.length > 0) {
                output.writeVInt(lastTerm.length)
                output.writeBytes(lastTerm.bytes, lastTerm.offset, lastTerm.length)
            } else {
                output.writeVInt(0)
            }
        }

        /** Reads metadata for a field of [fieldInfos] in a segment of at most [maxNumDocs] documents. */
        public open fun read(input: DataInput, fieldInfos: FieldInfos, maxNumDocs: Int): FieldMetadata {
            val fieldId = input.readVInt()
            val fieldInfo = fieldInfos.fieldInfo(fieldId) ?: throw CorruptIndexException("Illegal field id= $fieldId")
            val fieldMetadata = FieldMetadata(fieldInfo, 0, false)
            fieldMetadata.numTerms = input.readVLong()
            if (fieldMetadata.numTerms <= 0) {
                throw CorruptIndexException("Illegal number of terms= ${fieldMetadata.numTerms} for field= $fieldId")
            }
            fieldMetadata.sumDocFreq = input.readVLong()
            fieldMetadata.sumTotalTermFreq = fieldMetadata.sumDocFreq
            if (fieldInfo.indexOptions.usHasFreqs()) {
                fieldMetadata.sumTotalTermFreq += input.readVLong()
                if (fieldMetadata.sumTotalTermFreq < fieldMetadata.sumDocFreq) {
                    throw CorruptIndexException(
                        "Illegal sumTotalTermFreq= ${fieldMetadata.sumTotalTermFreq} sumDocFreq= ${fieldMetadata.sumDocFreq} for field= $fieldId",
                    )
                }
            }
            fieldMetadata.docCountValue = input.readVInt()
            if (fieldMetadata.docCountValue < 0 || fieldMetadata.docCountValue > maxNumDocs) {
                throw CorruptIndexException("Illegal number of docs= ${fieldMetadata.docCountValue} maxNumDocs= $maxNumDocs for field=$fieldId")
            }
            if (fieldMetadata.sumDocFreq < fieldMetadata.docCountValue) {
                throw CorruptIndexException("Illegal sumDocFreq= ${fieldMetadata.sumDocFreq} docCount= ${fieldMetadata.docCountValue} for field= $fieldId")
            }
            fieldMetadata.dictionaryStartFP = input.readVLong()
            fieldMetadata.firstBlockStartFP = input.readVLong()
            fieldMetadata.lastBlockStartFP = input.readVLong()
            val lastTermLength = input.readVInt()
            if (lastTermLength < 0) {
                throw CorruptIndexException("Illegal last term length= $lastTermLength for field= $fieldId")
            }
            val lastTerm = ByteArray(lastTermLength)
            if (lastTermLength > 0) input.readBytes(lastTerm, 0, lastTermLength)
            fieldMetadata.lastTerm = BytesRef(lastTerm)
            return fieldMetadata
        }

        public companion object {
            /** Shared instance. */
            public val INSTANCE: Serializer = Serializer()
        }
    }

}

/** Maps block keys to block file pointers, like Lucene's `IndexDictionary`. */
public interface IndexDictionary {
    /** Writes the dictionary, encoding it with [blockEncoder] when non-null. */
    public fun write(output: DataOutput, blockEncoder: BlockEncoder?)

    /** A browser to look blocks up. */
    public fun browser(): Browser

    /** Builds a dictionary from block keys added in order. */
    public interface Builder {
        /** Adds a block whose first term starts with [blockKey], at [blockFilePointer]. */
        public fun add(blockKey: BytesRef, blockFilePointer: Long)

        /** Builds the dictionary. */
        public fun build(): IndexDictionary
    }

    /** Looks up blocks. */
    public interface Browser {
        /** File pointer of the block that may contain [term], or `-1` if it precedes every block. */
        public fun seekBlock(term: BytesRef): Long
    }

    /** Supplies a [Browser], loading the dictionary lazily. */
    public fun interface BrowserSupplier {
        /** Returns a browser. */
        public fun get(): Browser
    }
}

/** An [IndexDictionary] backed by an FST of block keys to file pointers, like Lucene's `FSTDictionary`. */
public open class FSTDictionary protected constructor(
    /** The FST. */
    protected val fst: Fst<Long>,
) : IndexDictionary {
    override fun write(output: DataOutput, blockEncoder: BlockEncoder?) {
        if (blockEncoder == null) {
            fst.save(output, output)
        } else {
            val bytesDataOutput = ByteBuffersDataOutput.newResettableInstance()
            fst.save(bytesDataOutput, bytesDataOutput)
            val encodedBytes = blockEncoder.encode(bytesDataOutput.toDataInput(), bytesDataOutput.size())
            output.writeVLong(encodedBytes.size())
            encodedBytes.writeTo(output)
        }
    }

    override fun browser(): IndexDictionary.Browser = FstBrowser()

    /** Seeks blocks with a floor lookup in the FST. */
    protected open inner class FstBrowser : IndexDictionary.Browser {
        private val fstEnum = BytesRefFstEnum(fst)

        override fun seekBlock(term: BytesRef): Long = fstEnum.seekFloor(term)?.output ?: -1L
    }

    /**
     * Loads the dictionary of a field the first time a browser is asked for. The FST is always read
     * onto the heap; `isFSTOnHeap` is kept for API parity and changes no results.
     */
    public open class BrowserSupplier(
        dictionaryInput: IndexInput,
        dictionaryStartFP: Long,
        protected val blockDecoder: BlockDecoder?,
        protected val isFSTOnHeap: Boolean,
    ) : IndexDictionary.BrowserSupplier {
        protected val dictionaryInput: IndexInput = dictionaryInput.clone().also { it.seek(dictionaryStartFP) }
        protected var dictionary: IndexDictionary? = null

        override fun get(): IndexDictionary.Browser {
            val d = dictionary ?: read(dictionaryInput, blockDecoder).also { dictionary = it }
            return d.browser()
        }
    }

    /** Builds an [FSTDictionary]. */
    public open class Builder : IndexDictionary.Builder {
        protected val fstCompiler: FstCompiler<Long> = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        protected val scratchInts: IntsRefBuilder = IntsRefBuilder()

        override fun add(blockKey: BytesRef, blockFilePointer: Long) {
            val ints = FstUtil.toIntsRef(blockKey, scratchInts)
            fstCompiler.add(ints.ints.copyOfRange(ints.offset, ints.offset + ints.length), blockFilePointer)
        }

        override fun build(): FSTDictionary =
            FSTDictionary(fstCompiler.compileToFst() ?: throw IllegalStateException("empty dictionary"))
    }

    public companion object {
        /** Reads a dictionary from [input], decoding it with [blockDecoder] when non-null. */
        public fun read(input: DataInput, blockDecoder: BlockDecoder?): FSTDictionary {
            val fstDataInput: DataInput = if (blockDecoder == null) {
                input
            } else {
                val numBytes = input.readVLong()
                val decoded = blockDecoder.decode(input, numBytes)
                ByteArrayDataInput(decoded.bytes, decoded.offset, decoded.length)
            }
            return FSTDictionary(Fst.read(fstDataInput, fstDataInput, PositiveIntOutputs))
        }
    }
}
