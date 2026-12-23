package com.oddlyclever.kucene.compat.lucene.codecs.blockterms

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.MonotonicBlockPackedReader
import com.oddlyclever.kucene.compat.lucene.MonotonicBlockPackedWriter
import com.oddlyclever.kucene.compat.lucene.PagedBytes
import com.oddlyclever.kucene.compat.lucene.StringHelper
import com.oddlyclever.kucene.compat.lucene.codecs.BlockTermState
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsReaderBase
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsWriterBase
import com.oddlyclever.kucene.compat.lucene.codecs.TermStats
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.BytesRefFstEnum
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.FstUtil
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.ChecksumIndexInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.FieldInfo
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

/**
 * Pluggable terms-index writer contract consumed by [BlockTermsWriter], matching Apache Lucene's
 * `org.apache.lucene.codecs.blockterms.TermsIndexWriterBase`.
 */
public abstract class TermsIndexWriterBase protected constructor() : AutoCloseable {
    /** Per-field writer notified as terms are added to [BlockTermsWriter]. */
    public abstract class FieldWriter {
        /** Returns `true` when [text] (with [stats]) should start a new indexed term block. */
        public abstract fun checkIndexTerm(text: BytesRef, stats: TermStats): Boolean

        /** Records index entry for [text] pointing to [termsFilePointer] in `.tib`. */
        public abstract fun add(text: BytesRef, stats: TermStats, termsFilePointer: Long)

        /** Finalizes this field's index structures at [termsFilePointer]. */
        public abstract fun finish(termsFilePointer: Long)
    }

    /** Begins indexing a new field starting at [termsFilePointer] in `.tib`. */
    public abstract fun addField(fieldInfo: FieldInfo, termsFilePointer: Long): FieldWriter
}

/**
 * Pluggable terms-index reader contract consumed by [BlockTermsReader], matching Apache Lucene's
 * `org.apache.lucene.codecs.blockterms.TermsIndexReaderBase`.
 */
public abstract class TermsIndexReaderBase protected constructor() : AutoCloseable {
    /** Per-field index cursor returning `.tib` file pointers for seek operations. */
    public abstract class FieldIndexEnum {
        /** Seeks to the largest indexed term `<= target` and returns its `.tib` file pointer. */
        public abstract fun seek(target: BytesRef): Long

        /** Advances to the next indexed term and returns its `.tib` pointer, or `-1L` at end. */
        public abstract fun next(): Long

        /** Returns the indexed term bytes positioned by the last [seek] or [next]. */
        public abstract fun term(): BytesRef

        /** Seeks directly to the block holding term ordinal [ord] and returns its `.tib` pointer. */
        public abstract fun seek(ord: Long): Long

        /** Returns the starting term ordinal of the current indexed block. */
        public abstract fun ord(): Long
    }

    /** Returns `true` if this index supports random-access term ordinal lookups (`ord`/`seek(ord)`). */
    public abstract fun supportsOrd(): Boolean

    /** Returns the [FieldIndexEnum] for [fieldInfo], or `null` if [fieldInfo] has no indexed terms. */
    public abstract fun getFieldEnum(fieldInfo: FieldInfo): FieldIndexEnum?
}

/**
 * Fixed-interval terms index writer recording every `termIndexInterval`-th term into `.tii`
 * (`FixedGapTermsIndex` v4) using `MonotonicBlockPackedWriter`, matching Apache Lucene's
 * `org.apache.lucene.codecs.blockterms.FixedGapTermsIndexWriter`.
 */
public open class FixedGapTermsIndexWriter @JvmOverloads constructor(
    state: SegmentWriteState,
    private val termIndexInterval: Int = DEFAULT_TERM_INDEX_INTERVAL,
) : TermsIndexWriterBase() {

    private var out: IndexOutput? = null
    private val fields = ArrayList<SimpleFieldWriter>()
    private var closed = false

    init {
        require(termIndexInterval > 0) { "invalid termIndexInterval: $termIndexInterval" }
        val indexFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            TERMS_INDEX_EXTENSION,
        )
        val created = state.directory.createOutput(indexFileName, state.context)
        try {
            CodecUtil.writeIndexHeader(
                created,
                CODEC_NAME,
                VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            created.writeVInt(termIndexInterval)
            created.writeVInt(PACKED_INTS_VERSION_CURRENT)
            created.writeVInt(BLOCKSIZE)
            out = created
        } catch (t: Throwable) {
            runCatching { created.close() }
            throw t
        }
    }

    override fun addField(fieldInfo: FieldInfo, termsFilePointer: Long): FieldWriter {
        val writer = SimpleFieldWriter(fieldInfo, termsFilePointer)
        fields.add(writer)
        return writer
    }

    /**
     * Returns the minimal prefix length needed to distinguish [indexedTerm] from [priorTerm].
     */
    protected open fun indexedTermPrefixLength(priorTerm: BytesRef, indexedTerm: BytesRef): Int =
        StringHelper.sortKeyLength(priorTerm, indexedTerm)

    private inner class SimpleFieldWriter(
        val fieldInfo: FieldInfo,
        termsFilePointer: Long,
    ) : FieldWriter() {
        var numIndexTerms: Int = 0
        val indexStart: Long = checkNotNull(out).filePointer
        val termsStart: Long = termsFilePointer
        var packedIndexStart: Long = 0L
        var packedOffsetsStart: Long = 0L
        private var numTerms: Long = 0L

        private var offsetsBuffer: ByteBuffersDataOutput? = ByteBuffersDataOutput()
        private var termOffsets: MonotonicBlockPackedWriter? =
            MonotonicBlockPackedWriter(offsetsBuffer!!, BLOCKSIZE).apply { add(0L) }
        private var currentOffset: Long = 0L

        private var addressBuffer: ByteBuffersDataOutput? = ByteBuffersDataOutput()
        private var termAddresses: MonotonicBlockPackedWriter? =
            MonotonicBlockPackedWriter(addressBuffer!!, BLOCKSIZE)

        private var lastTerm: BytesRef = BytesRef.EMPTY

        override fun checkIndexTerm(text: BytesRef, stats: TermStats): Boolean {
            if (numTerms++ % termIndexInterval == 0L) {
                return true
            }
            if (numTerms % termIndexInterval == 0L) {
                lastTerm = BytesRef(text.toByteArray())
            }
            return false
        }

        override fun add(text: BytesRef, stats: TermStats, termsFilePointer: Long) {
            val indexedTermLength = if (numIndexTerms == 0) {
                0
            } else {
                indexedTermPrefixLength(lastTerm, text)
            }
            val output = checkNotNull(out)
            if (indexedTermLength > 0) {
                output.writeBytes(text.bytes, text.offset, indexedTermLength)
            }
            termAddresses!!.add(termsFilePointer - termsStart)
            currentOffset += indexedTermLength.toLong()
            termOffsets!!.add(currentOffset)
            lastTerm = BytesRef(text.toByteArray())
            numIndexTerms++
        }

        override fun finish(termsFilePointer: Long) {
            val output = checkNotNull(out)
            packedIndexStart = output.filePointer
            termAddresses!!.finish()
            addressBuffer!!.copyTo(output)
            packedOffsetsStart = output.filePointer
            termOffsets!!.finish()
            offsetsBuffer!!.copyTo(output)
            termOffsets = null
            termAddresses = null
            addressBuffer = null
            offsetsBuffer = null
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        val output = out ?: return
        try {
            output.use { indexOut ->
                val dirStart = indexOut.filePointer
                var nonNullFieldCount = 0
                for (field in fields) {
                    if (field.numIndexTerms > 0) nonNullFieldCount++
                }
                indexOut.writeVInt(nonNullFieldCount)
                for (field in fields) {
                    if (field.numIndexTerms > 0) {
                        indexOut.writeVInt(field.fieldInfo.number)
                        indexOut.writeVInt(field.numIndexTerms)
                        indexOut.writeVLong(field.termsStart)
                        indexOut.writeVLong(field.indexStart)
                        indexOut.writeVLong(field.packedIndexStart)
                        indexOut.writeVLong(field.packedOffsetsStart)
                    }
                }
                indexOut.writeLong(dirStart)
                CodecUtil.writeFooter(indexOut)
            }
        } finally {
            out = null
        }
    }

    public companion object {
        internal const val TERMS_INDEX_EXTENSION: String = "tii"
        internal const val CODEC_NAME: String = "FixedGapTermsIndex"
        internal const val VERSION_START: Int = 4
        internal const val VERSION_CURRENT: Int = VERSION_START
        internal const val BLOCKSIZE: Int = 4096
        internal const val PACKED_INTS_VERSION_CURRENT: Int = 2

        /** Default term index interval (`32`). */
        public const val DEFAULT_TERM_INDEX_INTERVAL: Int = 32
    }
}

/**
 * Fixed-interval terms index reader decoding `.tii` (`FixedGapTermsIndex` v4) files written by
 * [FixedGapTermsIndexWriter], supporting ordinal seeks, matching Apache Lucene's
 * `org.apache.lucene.codecs.blockterms.FixedGapTermsIndexReader`.
 */
public open class FixedGapTermsIndexReader(
    state: SegmentReadState,
) : TermsIndexReaderBase() {
    private val indexInterval: Long
    private val packedIntsVersion: Int
    private val blocksize: Int
    private val termBytesReader: PagedBytes.Reader
    private val fields = HashMap<String, FieldIndexData>()

    init {
        val termBytes = PagedBytes(PAGED_BYTES_BITS)
        val fileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            FixedGapTermsIndexWriter.TERMS_INDEX_EXTENSION,
        )
        try {
            state.directory.openInput(fileName, state.context).use { input ->
                CodecUtil.checkIndexHeader(
                    input,
                    FixedGapTermsIndexWriter.CODEC_NAME,
                    FixedGapTermsIndexWriter.VERSION_CURRENT,
                    FixedGapTermsIndexWriter.VERSION_CURRENT,
                    state.segmentInfo.id,
                    state.segmentSuffix,
                )
                CodecUtil.checksumEntireFile(input)
                indexInterval = input.readVInt().toLong()
                if (indexInterval < 1L) {
                    throw CorruptIndexException("invalid indexInterval: $indexInterval")
                }
                packedIntsVersion = input.readVInt()
                blocksize = input.readVInt()

                input.seek(input.length - CodecUtil.FOOTER_LENGTH - 8L)
                val dirOffset = input.readLong()
                input.seek(dirOffset)

                val numFields = input.readVInt()
                if (numFields < 0) {
                    throw CorruptIndexException("invalid numFields: $numFields")
                }
                for (i in 0 until numFields) {
                    val field = input.readVInt()
                    val numIndexTerms = input.readVInt().toLong()
                    if (numIndexTerms < 0L) {
                        throw CorruptIndexException("invalid numIndexTerms: $numIndexTerms")
                    }
                    val termsStart = input.readVLong()
                    val indexStart = input.readVLong()
                    val packedIndexStart = input.readVLong()
                    val packedOffsetsStart = input.readVLong()
                    if (packedIndexStart < indexStart) {
                        throw CorruptIndexException(
                            "invalid packedIndexStart: $packedIndexStart indexStart: $indexStart",
                        )
                    }
                    val fieldInfo = state.fieldInfos.fieldInfo(field)
                        ?: throw CorruptIndexException("Unknown field number: $field")
                    val data = FieldIndexData(
                        input = input,
                        termBytes = termBytes,
                        indexStart = indexStart,
                        termsStart = termsStart,
                        packedIndexStart = packedIndexStart,
                        numIndexTerms = numIndexTerms,
                    )
                    if (fields.put(fieldInfo.name, data) != null) {
                        throw CorruptIndexException("duplicate field: ${fieldInfo.name}")
                    }
                }
            }
        } finally {
            termBytesReader = termBytes.freeze(true)
        }
    }

    private inner class FieldIndexData(
        input: IndexInput,
        termBytes: PagedBytes,
        indexStart: Long,
        val termsStart: Long,
        packedIndexStart: Long,
        val numIndexTerms: Long,
    ) {
        val termBytesStart: Long = termBytes.getPointer()
        val termsDictOffsets: MonotonicBlockPackedReader
        val termOffsets: MonotonicBlockPackedReader

        init {
            val clone = input.clone()
            clone.use { c ->
                c.seek(indexStart)
                val numTermBytes = packedIndexStart - indexStart
                termBytes.copy(c, numTermBytes)
                termsDictOffsets = MonotonicBlockPackedReader.of(c, packedIntsVersion, blocksize, numIndexTerms)
                termOffsets = MonotonicBlockPackedReader.of(c, packedIntsVersion, blocksize, 1L + numIndexTerms)
            }
        }
    }

    private inner class IndexEnum(
        private val fieldIndex: FieldIndexData,
    ) : FieldIndexEnum() {
        private var currentTerm: BytesRef = BytesRef.EMPTY
        private var currentOrd: Long = 0L

        override fun term(): BytesRef = currentTerm

        override fun seek(target: BytesRef): Long {
            var lo = 0L
            var hi = fieldIndex.numIndexTerms - 1L
            while (hi >= lo) {
                val mid = (lo + hi) ushr 1
                val offset = fieldIndex.termOffsets.get(mid)
                val length = (fieldIndex.termOffsets.get(1L + mid) - offset).toInt()
                val slice = termBytesReader.fillSlice(fieldIndex.termBytesStart + offset, length)
                val delta = target.compareTo(slice)
                when {
                    delta < 0 -> hi = mid - 1L
                    delta > 0 -> lo = mid + 1L
                    else -> {
                        currentTerm = BytesRef(slice.toByteArray())
                        currentOrd = mid * indexInterval
                        return fieldIndex.termsStart + fieldIndex.termsDictOffsets.get(mid)
                    }
                }
            }
            if (hi < 0L) hi = 0L
            val offset = fieldIndex.termOffsets.get(hi)
            val length = (fieldIndex.termOffsets.get(1L + hi) - offset).toInt()
            currentTerm = BytesRef(termBytesReader.fillSlice(fieldIndex.termBytesStart + offset, length).toByteArray())
            currentOrd = hi * indexInterval
            return fieldIndex.termsStart + fieldIndex.termsDictOffsets.get(hi)
        }

        override fun next(): Long {
            val idx = 1L + (currentOrd / indexInterval)
            if (idx >= fieldIndex.numIndexTerms) return -1L
            currentOrd += indexInterval
            val offset = fieldIndex.termOffsets.get(idx)
            val length = (fieldIndex.termOffsets.get(1L + idx) - offset).toInt()
            currentTerm = BytesRef(termBytesReader.fillSlice(fieldIndex.termBytesStart + offset, length).toByteArray())
            return fieldIndex.termsStart + fieldIndex.termsDictOffsets.get(idx)
        }

        override fun ord(): Long = currentOrd

        override fun seek(ord: Long): Long {
            val idx = ord / indexInterval
            require(idx < fieldIndex.numIndexTerms) { "ord $ord out of bounds" }
            val offset = fieldIndex.termOffsets.get(idx)
            val length = (fieldIndex.termOffsets.get(1L + idx) - offset).toInt()
            currentTerm = BytesRef(termBytesReader.fillSlice(fieldIndex.termBytesStart + offset, length).toByteArray())
            currentOrd = idx * indexInterval
            return fieldIndex.termsStart + fieldIndex.termsDictOffsets.get(idx)
        }
    }

    override fun supportsOrd(): Boolean = true

    override fun getFieldEnum(fieldInfo: FieldInfo): FieldIndexEnum? =
        fields[fieldInfo.name]?.let { IndexEnum(it) }

    override fun close() {}

    override fun toString(): String = "FixedGapTermsIndexReader(fields=${fields.size},interval=$indexInterval)"

    private companion object {
        const val PAGED_BYTES_BITS: Int = 15
    }
}

/**
 * Variable-interval FST-backed terms index writer encoding `.tmv` (`VariableGapTermsMeta` v4) and
 * `.tiv` (`VariableGapTermsIndex` v4), matching Apache Lucene's
 * `org.apache.lucene.codecs.blockterms.VariableGapTermsIndexWriter`.
 */
public open class VariableGapTermsIndexWriter(
    state: SegmentWriteState,
    private val policy: IndexTermSelector,
) : TermsIndexWriterBase() {

    /** Hook selecting which terms become index entry points. */
    public abstract class IndexTermSelector {
        /** Returns `true` when [term] with [stats] should be added to the terms index. */
        public abstract fun isIndexTerm(term: BytesRef, stats: TermStats): Boolean

        /** Resets per-field selection state when starting [fieldInfo]. */
        public abstract fun newField(fieldInfo: FieldInfo)
    }

    /** Policy selecting every `interval`-th term, matching Lucene's `EveryNTermSelector`. */
    public class EveryNTermSelector(
        private val interval: Int,
    ) : IndexTermSelector() {
        private var count: Int = interval

        override fun isIndexTerm(term: BytesRef, stats: TermStats): Boolean {
            return if (count >= interval) {
                count = 1
                true
            } else {
                count++
                false
            }
        }

        override fun newField(fieldInfo: FieldInfo) {
            count = interval
        }
    }

    /**
     * Policy selecting high-frequency terms (`docFreq >= docFreqThresh`) or every `interval`-th
     * term, matching Lucene's `EveryNOrDocFreqTermSelector`.
     */
    public class EveryNOrDocFreqTermSelector(
        private val docFreqThresh: Int,
        private val interval: Int,
    ) : IndexTermSelector() {
        private var count: Int = interval

        override fun isIndexTerm(term: BytesRef, stats: TermStats): Boolean {
            return if (stats.docFreq >= docFreqThresh || count >= interval) {
                count = 1
                true
            } else {
                count++
                false
            }
        }

        override fun newField(fieldInfo: FieldInfo) {
            count = interval
        }
    }

    private var metaOut: IndexOutput? = null
    private var out: IndexOutput? = null
    private var closed = false

    init {
        val metaFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            TERMS_META_EXTENSION,
        )
        val indexFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            TERMS_INDEX_EXTENSION,
        )
        var createdMeta: IndexOutput? = null
        var createdOut: IndexOutput? = null
        try {
            createdMeta = state.directory.createOutput(metaFileName, state.context)
            createdOut = state.directory.createOutput(indexFileName, state.context)
            CodecUtil.writeIndexHeader(
                createdMeta,
                META_CODEC_NAME,
                VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            CodecUtil.writeIndexHeader(
                createdOut,
                CODEC_NAME,
                VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            metaOut = createdMeta
            out = createdOut
        } catch (t: Throwable) {
            runCatching { createdOut?.close() }
            runCatching { createdMeta?.close() }
            throw t
        }
    }

    override fun addField(fieldInfo: FieldInfo, termsFilePointer: Long): FieldWriter {
        policy.newField(fieldInfo)
        return FSTFieldWriter(fieldInfo, termsFilePointer)
    }

    /** Returns the shortest prefix of [indexedTerm] sufficient to follow [priorTerm] in sorted order. */
    protected open fun indexedTermPrefixLength(priorTerm: BytesRef, indexedTerm: BytesRef): Int {
        val idxOff = indexedTerm.offset
        val priorOff = priorTerm.offset
        val limit = minOf(priorTerm.length, indexedTerm.length)
        for (byteIdx in 0 until limit) {
            if (priorTerm.bytes[priorOff + byteIdx] != indexedTerm.bytes[idxOff + byteIdx]) {
                return byteIdx + 1
            }
        }
        return minOf(1 + priorTerm.length, indexedTerm.length)
    }

    private inner class FSTFieldWriter(
        private val fieldInfo: FieldInfo,
        private val startTermsFilePointer: Long,
    ) : FieldWriter() {
        private val fstCompiler = FstCompiler(InputType.Byte1, PositiveIntOutputs)
        private val scratchIntsRef = IntsRefBuilder()
        private var lastTerm: BytesRef = BytesRef.EMPTY
        private var first = true

        init {
            fstCompiler.add(IntArray(0), startTermsFilePointer)
        }

        override fun checkIndexTerm(text: BytesRef, stats: TermStats): Boolean {
            if (policy.isIndexTerm(text, stats) || first) {
                first = false
                return true
            }
            lastTerm = BytesRef(text.toByteArray())
            return false
        }

        override fun add(text: BytesRef, stats: TermStats, termsFilePointer: Long) {
            if (text.length == 0) {
                return
            }
            val prefixLen = indexedTermPrefixLength(lastTerm, text)
            val prefixRef = BytesRef(text.bytes, text.offset, prefixLen)
            val ints = FstUtil.toIntsRef(prefixRef, scratchIntsRef)
            fstCompiler.add(ints.ints.copyOfRange(ints.offset, ints.offset + ints.length), termsFilePointer)
            lastTerm = BytesRef(text.toByteArray())
        }

        override fun finish(termsFilePointer: Long) {
            val fst = fstCompiler.compileToFst() ?: return
            val meta = checkNotNull(metaOut)
            val index = checkNotNull(out)
            meta.writeInt(fieldInfo.number)
            meta.writeVLong(index.filePointer)
            fst.save(meta, index)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        val m = metaOut
        val o = out
        try {
            if (m != null) {
                m.writeInt(-1)
                CodecUtil.writeFooter(m)
            }
            if (o != null) {
                CodecUtil.writeFooter(o)
            }
        } finally {
            try {
                o?.close()
            } finally {
                metaOut = null
                out = null
                m?.close()
            }
        }
    }

    public companion object {
        internal const val TERMS_INDEX_EXTENSION: String = "tiv"
        internal const val TERMS_META_EXTENSION: String = "tmv"
        internal const val META_CODEC_NAME: String = "VariableGapTermsMeta"
        internal const val CODEC_NAME: String = "VariableGapTermsIndex"
        internal const val VERSION_START: Int = 4
        internal const val VERSION_CURRENT: Int = VERSION_START
    }
}

/**
 * Variable-interval FST-backed terms index reader decoding `.tmv`/`.tiv` files written by
 * [VariableGapTermsIndexWriter], matching Apache Lucene's
 * `org.apache.lucene.codecs.blockterms.VariableGapTermsIndexReader`.
 */
public open class VariableGapTermsIndexReader(
    state: SegmentReadState,
) : TermsIndexReaderBase() {
    private val fields = HashMap<String, Fst<Long>>()

    init {
        val metaFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            VariableGapTermsIndexWriter.TERMS_META_EXTENSION,
        )
        val indexFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            VariableGapTermsIndexWriter.TERMS_INDEX_EXTENSION,
        )
        var metaIn: ChecksumIndexInput? = null
        var indexIn: ChecksumIndexInput? = null
        try {
            metaIn = state.directory.openChecksumInput(metaFileName)
            indexIn = state.directory.openChecksumInput(indexFileName)
            CodecUtil.checkIndexHeader(
                metaIn,
                VariableGapTermsIndexWriter.META_CODEC_NAME,
                VariableGapTermsIndexWriter.VERSION_START,
                VariableGapTermsIndexWriter.VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            CodecUtil.checkIndexHeader(
                indexIn,
                VariableGapTermsIndexWriter.CODEC_NAME,
                VariableGapTermsIndexWriter.VERSION_START,
                VariableGapTermsIndexWriter.VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            while (true) {
                val field = metaIn.readInt()
                if (field == -1) break
                val indexStart = metaIn.readVLong()
                val fieldInfo = state.fieldInfos.fieldInfo(field)
                    ?: throw CorruptIndexException("Unknown field number: $field")
                if (indexIn.filePointer != indexStart) {
                    throw CorruptIndexException(
                        "Gap in FST, expected position ${indexIn.filePointer}, got $indexStart",
                    )
                }
                val fst = Fst.read(metaIn, indexIn, PositiveIntOutputs)
                if (fields.put(fieldInfo.name, fst) != null) {
                    throw CorruptIndexException("duplicate field: ${fieldInfo.name}")
                }
            }
            CodecUtil.checkFooter(metaIn)
            CodecUtil.checkFooter(indexIn)
        } finally {
            try {
                indexIn?.close()
            } finally {
                metaIn?.close()
            }
        }
    }

    private class IndexEnum(
        fst: Fst<Long>,
    ) : FieldIndexEnum() {
        private val fstEnum = BytesRefFstEnum(fst)
        private var current: BytesRefFstEnum.InputOutput<Long>? = null
        private var currentBytes: BytesRef = BytesRef.EMPTY

        override fun term(): BytesRef = currentBytes

        override fun seek(target: BytesRef): Long {
            val found = fstEnum.seekFloor(target)
                ?: throw CorruptIndexException("VariableGapTermsIndex seekFloor returned null for $target")
            current = found
            currentBytes = BytesRef(found.input.toByteArray())
            return found.output
        }

        override fun next(): Long {
            val next = fstEnum.next()
            current = next
            if (next == null) return -1L
            currentBytes = BytesRef(next.input.toByteArray())
            return next.output
        }

        override fun ord(): Long {
            throw UnsupportedOperationException("VariableGapTermsIndex does not support ord()")
        }

        override fun seek(ord: Long): Long {
            throw UnsupportedOperationException("VariableGapTermsIndex does not support seek(ord)")
        }
    }

    override fun supportsOrd(): Boolean = false

    override fun getFieldEnum(fieldInfo: FieldInfo): FieldIndexEnum? =
        fields[fieldInfo.name]?.let { IndexEnum(it) }

    override fun close() {}

    override fun toString(): String = "VariableGapTermsIndexReader(fields=${fields.size})"
}

/**
 * Column-strided block terms dictionary writer encoding `.tib` (`BlockTermsWriter` v4) files using a
 * pluggable [TermsIndexWriterBase] and delegating postings to [PostingsWriterBase], matching Apache
 * Lucene's `org.apache.lucene.codecs.blockterms.BlockTermsWriter`.
 */
public open class BlockTermsWriter(
    private val termsIndexWriter: TermsIndexWriterBase,
    private val state: SegmentWriteState,
    private val postingsWriter: PostingsWriterBase,
) : FieldsConsumer() {

    private class FieldMetaData(
        val fieldInfo: FieldInfo,
        val numTerms: Long,
        val termsStartPointer: Long,
        val sumTotalTermFreq: Long,
        val sumDocFreq: Long,
        val docCount: Int,
    )

    private class TermEntry(
        val term: ByteArray,
        val state: BlockTermState,
    )

    private var out: IndexOutput? = null
    private val maxDoc: Int = state.segmentInfo.maxDoc
    private val fields = ArrayList<FieldMetaData>()
    private var closed = false

    init {
        val termsFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            TERMS_EXTENSION,
        )
        val created = state.directory.createOutput(termsFileName, state.context)
        try {
            CodecUtil.writeIndexHeader(
                created,
                CODEC_NAME,
                VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            postingsWriter.init(created, state)
            out = created
        } catch (t: Throwable) {
            runCatching { created.close() }
            throw t
        }
    }

    override fun write(fields: Fields, norms: NormsProducer?) {
        for (field in fields.toList().sorted()) {
            val terms = fields.terms(field) ?: continue
            val fieldInfo = state.fieldInfos.fieldInfo(field) ?: continue
            val te = terms.iterator()
            val termsWriter = addField(fieldInfo)
            while (true) {
                if (te.next() == null) break
                val termBytes = te.termBytes()
                termsWriter.write(termBytes, te, norms)
            }
            termsWriter.finish()
        }
    }

    private fun addField(field: FieldInfo): TermsWriter {
        val output = checkNotNull(out)
        val fieldIndexWriter = termsIndexWriter.addField(field, output.filePointer)
        return TermsWriter(fieldIndexWriter, field, output)
    }

    private inner class TermsWriter(
        private val fieldIndexWriter: TermsIndexWriterBase.FieldWriter,
        private val fieldInfo: FieldInfo,
        private val output: IndexOutput,
    ) {
        private val termsStartPointer: Long = output.filePointer
        private val docsSeen = FixedBitSet(maxDoc)
        private var numTerms: Long = 0L
        private var sumTotalTermFreq: Long = 0L
        private var sumDocFreq: Long = 0L
        private val pendingTerms = ArrayList<TermEntry>(32)
        private var lastPrevTerm: ByteArray = ByteArray(0)
        private val bytesWriter = ByteBuffersDataOutput()

        init {
            postingsWriter.setField(fieldInfo)
        }

        fun write(text: ByteArray, termsEnum: com.oddlyclever.kucene.store.index.TermsEnum, norms: NormsProducer?) {
            val termState = postingsWriter.writeTerm(text, termsEnum, docsSeen, norms) ?: return
            sumDocFreq += termState.docFreq.toLong()
            if (fieldInfo.indexOptions != IndexOptions.DOCS) {
                sumTotalTermFreq += termState.totalTermFreq
            }
            val stats = TermStats(termState.docFreq, termState.totalTermFreq)
            val textRef = BytesRef(text)
            if (fieldIndexWriter.checkIndexTerm(textRef, stats)) {
                if (pendingTerms.isNotEmpty()) {
                    flushBlock()
                }
                fieldIndexWriter.add(textRef, stats, output.filePointer)
            }
            pendingTerms.add(TermEntry(text.copyOf(), termState))
            numTerms++
        }

        fun finish() {
            if (pendingTerms.isNotEmpty()) {
                flushBlock()
            }
            output.writeVInt(0)
            fieldIndexWriter.finish(output.filePointer)
            if (numTerms > 0L) {
                fields.add(
                    FieldMetaData(
                        fieldInfo = fieldInfo,
                        numTerms = numTerms,
                        termsStartPointer = termsStartPointer,
                        sumTotalTermFreq = if (fieldInfo.indexOptions != IndexOptions.DOCS) sumTotalTermFreq else -1L,
                        sumDocFreq = sumDocFreq,
                        docCount = docsSeen.cardinality(),
                    ),
                )
            }
        }

        private fun sharedPrefix(a: ByteArray, b: ByteArray): Int {
            val limit = minOf(a.size, b.size)
            for (i in 0 until limit) {
                if (a[i] != b[i]) return i
            }
            return limit
        }

        private fun flushBlock() {
            var commonPrefix = sharedPrefix(lastPrevTerm, pendingTerms[0].term)
            for (i in 1 until pendingTerms.size) {
                commonPrefix = minOf(commonPrefix, sharedPrefix(lastPrevTerm, pendingTerms[i].term))
            }

            output.writeVInt(pendingTerms.size)
            output.writeVInt(commonPrefix)

            // Suffixes blob
            for (entry in pendingTerms) {
                val suffix = entry.term.size - commonPrefix
                bytesWriter.writeVInt(suffix)
                if (suffix > 0) {
                    bytesWriter.writeBytes(entry.term, commonPrefix, suffix)
                }
            }
            output.writeVInt(bytesWriter.size().toInt())
            bytesWriter.copyTo(output)
            bytesWriter.reset()

            // Stats blob
            for (entry in pendingTerms) {
                val st = entry.state
                bytesWriter.writeVInt(st.docFreq)
                if (fieldInfo.indexOptions != IndexOptions.DOCS) {
                    bytesWriter.writeVLong(st.totalTermFreq - st.docFreq.toLong())
                }
            }
            output.writeVInt(bytesWriter.size().toInt())
            bytesWriter.copyTo(output)
            bytesWriter.reset()

            // Postings metadata blob
            var absolute = true
            for (entry in pendingTerms) {
                postingsWriter.encodeTerm(bytesWriter, fieldInfo, entry.state, absolute)
                absolute = false
            }
            output.writeVInt(bytesWriter.size().toInt())
            bytesWriter.copyTo(output)
            bytesWriter.reset()

            lastPrevTerm = pendingTerms[pendingTerms.size - 1].term
            pendingTerms.clear()
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        val output = out
        try {
            if (output != null) {
                val dirStart = output.filePointer
                output.writeVInt(fields.size)
                for (field in fields) {
                    output.writeVInt(field.fieldInfo.number)
                    output.writeVLong(field.numTerms)
                    output.writeVLong(field.termsStartPointer)
                    if (field.fieldInfo.indexOptions != IndexOptions.DOCS) {
                        output.writeVLong(field.sumTotalTermFreq)
                    }
                    output.writeVLong(field.sumDocFreq)
                    output.writeVInt(field.docCount)
                }
                output.writeLong(dirStart)
                CodecUtil.writeFooter(output)
            }
        } finally {
            out = null
            try {
                output?.close()
            } finally {
                try {
                    postingsWriter.close()
                } finally {
                    termsIndexWriter.close()
                }
            }
        }
    }

    public companion object {
        internal const val CODEC_NAME: String = "BlockTermsWriter"
        internal const val TERMS_EXTENSION: String = "tib"

        /** Initial `.tib` wire format version (`4`). */
        public const val VERSION_START: Int = 4

        /** Current `.tib` wire format version (`4`). */
        public const val VERSION_CURRENT: Int = VERSION_START
    }
}

/**
 * Column-strided block terms dictionary reader decoding `.tib` (`BlockTermsWriter` v4) via a
 * [TermsIndexReaderBase] and [PostingsReaderBase], matching Apache Lucene's
 * `org.apache.lucene.codecs.blockterms.BlockTermsReader`.
 */
public open class BlockTermsReader(
    private var indexReader: TermsIndexReaderBase?,
    private val postingsReader: PostingsReaderBase,
    state: SegmentReadState,
) : FieldsProducer() {

    private val input: IndexInput
    private val fields = LinkedHashMap<String, FieldReader>()

    init {
        val filename = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            BlockTermsWriter.TERMS_EXTENSION,
        )
        input = state.directory.openInput(filename, state.context)
        try {
            CodecUtil.checkIndexHeader(
                input,
                BlockTermsWriter.CODEC_NAME,
                BlockTermsWriter.VERSION_START,
                BlockTermsWriter.VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            postingsReader.init(input, state)
            CodecUtil.retrieveChecksum(input)

            input.seek(input.length - CodecUtil.FOOTER_LENGTH - 8L)
            val dirOffset = input.readLong()
            input.seek(dirOffset)

            val numFields = input.readVInt()
            if (numFields < 0) {
                throw CorruptIndexException("invalid number of fields: $numFields")
            }
            for (i in 0 until numFields) {
                val field = input.readVInt()
                val numTerms = input.readVLong()
                val termsStartPointer = input.readVLong()
                val fieldInfo = state.fieldInfos.fieldInfo(field)
                    ?: throw CorruptIndexException("Unknown field number: $field")
                val sumTotalTermFreq = input.readVLong()
                val sumDocFreq = if (fieldInfo.indexOptions == IndexOptions.DOCS) {
                    sumTotalTermFreq
                } else {
                    input.readVLong()
                }
                val docCount = input.readVInt()
                if (docCount < 0 || docCount > state.segmentInfo.maxDoc) {
                    throw CorruptIndexException("invalid docCount: $docCount maxDoc: ${state.segmentInfo.maxDoc}")
                }
                if (sumDocFreq < docCount) {
                    throw CorruptIndexException("invalid sumDocFreq: $sumDocFreq docCount: $docCount")
                }
                if (sumTotalTermFreq < sumDocFreq) {
                    throw CorruptIndexException("invalid sumTotalTermFreq: $sumTotalTermFreq sumDocFreq: $sumDocFreq")
                }
                val reader = FieldReader(
                    fieldInfo = fieldInfo,
                    numTerms = numTerms,
                    termsStartPointer = termsStartPointer,
                    sumTotalTermFreqValue = sumTotalTermFreq,
                    sumDocFreqValue = sumDocFreq,
                    docCountValue = docCount,
                )
                if (fields.put(fieldInfo.name, reader) != null) {
                    throw CorruptIndexException("duplicate fields: ${fieldInfo.name}")
                }
            }
        } catch (t: Throwable) {
            runCatching { input.close() }
            throw t
        }
    }

    override fun iterator(): Iterator<String> = fields.keys.iterator()

    override fun terms(field: String): Terms? = fields[field]

    override fun size(): Int = fields.size

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(input)
        postingsReader.checkIntegrity()
    }

    override fun close() {
        try {
            try {
                indexReader?.close()
            } finally {
                indexReader = null
                input.close()
            }
        } finally {
            postingsReader.close()
        }
    }

    override fun toString(): String = "BlockTermsReader(index=$indexReader,delegate=$postingsReader)"

    private inner class FieldReader(
        private val fieldInfo: FieldInfo,
        private val numTerms: Long,
        private val termsStartPointer: Long,
        private val sumTotalTermFreqValue: Long,
        private val sumDocFreqValue: Long,
        private val docCountValue: Int,
    ) : Terms() {
        override fun size(): Long = numTerms
        override fun docCount(): Int = docCountValue
        override fun sumTotalTermFreq(): Long = sumTotalTermFreqValue
        override fun hasFreqs(): Boolean = fieldInfo.indexOptions != IndexOptions.DOCS
        override fun hasPositions(): Boolean =
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
                fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

        override fun hasOffsets(): Boolean =
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

        override fun hasPayloads(): Boolean = fieldInfo.storePayloads

        /** Returns the total document frequency summed across all terms in this field. */
        fun getSumDocFreq(): Long = sumDocFreqValue

        override fun iterator(): TermsEnum = SegmentTermsEnum()

        private inner class SegmentTermsEnum : TermsEnum() {
            private val inStream: IndexInput = input.clone().apply { seek(termsStartPointer) }
            private val state: BlockTermState = postingsReader.newTermState().apply {
                totalTermFreq = -1L
                ord = -1L
            }
            private val ir = checkNotNull(indexReader)
            private val doOrd: Boolean = ir.supportsOrd()
            private val indexEnum: TermsIndexReaderBase.FieldIndexEnum? = ir.getFieldEnum(fieldInfo)

            private var termBytes = ByteArray(0)
            private var termLen = 0
            private var indexIsCurrent = false
            private var didIndexNext = false
            private var nextIndexTerm: BytesRef? = null
            private var seekPending = false

            private var termSuffixes = ByteArray(0)
            private var termSuffixesReader = ByteArrayDataInput(ByteArray(0))
            private var termBlockPrefix = 0
            private var blockTermCount = 0

            private var docFreqBytes = ByteArray(0)
            private var freqReader = ByteArrayDataInput(ByteArray(0))
            private var metaDataUpto = 0
            private var metaBytes = ByteArray(0)
            private var bytesReader = ByteArrayDataInput(ByteArray(0))

            private fun ensureTermCapacity(needed: Int) {
                if (termBytes.size < needed) {
                    termBytes = termBytes.copyOf(maxOf(needed, (termBytes.size * 3 + 1) ushr 1))
                }
            }

            private fun copyIntoTerm(src: BytesRef) {
                ensureTermCapacity(src.length)
                if (src.length > 0) {
                    src.bytes.copyInto(termBytes, 0, src.offset, src.offset + src.length)
                }
                termLen = src.length
            }

            private fun compareCurrentTerm(target: BytesRef): Int {
                val minLen = minOf(termLen, target.length)
                for (i in 0 until minLen) {
                    val a = termBytes[i].toInt() and 0xFF
                    val b = target.bytes[target.offset + i].toInt() and 0xFF
                    if (a != b) return a - b
                }
                return termLen - target.length
            }

            override fun seekCeil(term: String): SeekStatus {
                val target = BytesRef.fromUtf8(term)
                val idxEnum = indexEnum ?: throw IllegalStateException("terms index was not loaded")
                var doSeek = true
                if (indexIsCurrent) {
                    val cmp = compareCurrentTerm(target)
                    if (cmp == 0) {
                        return SeekStatus.FOUND
                    } else if (cmp < 0) {
                        if (!didIndexNext) {
                            nextIndexTerm = if (idxEnum.next() == -1L) null else BytesRef(idxEnum.term().toByteArray())
                            didIndexNext = true
                        }
                        val nextIdx = nextIndexTerm
                        if (nextIdx == null || target < nextIdx) {
                            doSeek = false
                        }
                    }
                }
                if (doSeek) {
                    inStream.seek(idxEnum.seek(target))
                    val result = nextBlock()
                    check(result) { "Expected block at index seek target" }
                    indexIsCurrent = true
                    didIndexNext = false
                    if (doOrd) {
                        state.ord = idxEnum.ord() - 1L
                    }
                    copyIntoTerm(idxEnum.term())
                } else if (state.termBlockOrd == blockTermCount && !nextBlock()) {
                    indexIsCurrent = false
                    return SeekStatus.END
                }
                seekPending = false
                var common = 0
                while (true) {
                    if (common < termBlockPrefix) {
                        val cmp = (termBytes[common].toInt() and 0xFF) -
                            (target.bytes[target.offset + common].toInt() and 0xFF)
                        if (cmp < 0) {
                            if (state.termBlockOrd < blockTermCount) {
                                while (state.termBlockOrd < blockTermCount - 1) {
                                    state.termBlockOrd++
                                    state.ord++
                                    termSuffixesReader.skipBytes(termSuffixesReader.readVInt().toLong())
                                }
                                val suffix = termSuffixesReader.readVInt()
                                val newLen = termBlockPrefix + suffix
                                ensureTermCapacity(newLen)
                                termLen = newLen
                                if (suffix > 0) {
                                    termSuffixesReader.readBytes(termBytes, termBlockPrefix, suffix)
                                }
                            }
                            state.ord++
                            if (!nextBlock()) {
                                indexIsCurrent = false
                                return SeekStatus.END
                            }
                            common = 0
                        } else if (cmp > 0) {
                            val suffix = termSuffixesReader.readVInt()
                            val newLen = termBlockPrefix + suffix
                            ensureTermCapacity(newLen)
                            termLen = newLen
                            if (suffix > 0) {
                                termSuffixesReader.readBytes(termBytes, termBlockPrefix, suffix)
                            }
                            state.termBlockOrd++
                            state.ord++
                            return SeekStatus.NOT_FOUND
                        } else {
                            common++
                        }
                        continue
                    }

                    while (true) {
                        state.termBlockOrd++
                        state.ord++
                        val suffix = termSuffixesReader.readVInt()
                        val fullLen = termBlockPrefix + suffix
                        var bytePos = termSuffixesReader.position
                        var next = false
                        val limit = target.offset + minOf(fullLen, target.length)
                        var targetPos = target.offset + termBlockPrefix
                        while (targetPos < limit) {
                            val cmp = (termSuffixes[bytePos++].toInt() and 0xFF) -
                                (target.bytes[targetPos++].toInt() and 0xFF)
                            if (cmp < 0) {
                                next = true
                                break
                            } else if (cmp > 0) {
                                ensureTermCapacity(fullLen)
                                termLen = fullLen
                                if (suffix > 0) {
                                    termSuffixesReader.readBytes(termBytes, termBlockPrefix, suffix)
                                }
                                return SeekStatus.NOT_FOUND
                            }
                        }
                        if (!next && target.length <= fullLen) {
                            ensureTermCapacity(fullLen)
                            termLen = fullLen
                            if (suffix > 0) {
                                termSuffixesReader.readBytes(termBytes, termBlockPrefix, suffix)
                            }
                            return if (target.length == fullLen) SeekStatus.FOUND else SeekStatus.NOT_FOUND
                        }
                        if (state.termBlockOrd == blockTermCount) {
                            ensureTermCapacity(fullLen)
                            termLen = fullLen
                            if (suffix > 0) {
                                termSuffixesReader.readBytes(termBytes, termBlockPrefix, suffix)
                            }
                            break
                        } else if (suffix > 0) {
                            termSuffixesReader.skipBytes(suffix.toLong())
                        }
                    }

                    if (!nextBlock()) {
                        indexIsCurrent = false
                        return SeekStatus.END
                    }
                    common = 0
                }
            }

            override fun next(): String? {
                if (seekPending) {
                    inStream.seek(state.blockFilePointer)
                    val pendingSeekCount = state.termBlockOrd
                    val result = nextBlock()
                    val savOrd = state.ord
                    check(result)
                    while (state.termBlockOrd < pendingSeekCount) {
                        checkNotNull(nextInternal())
                    }
                    seekPending = false
                    state.ord = savOrd
                }
                val bytes = nextInternal() ?: return null
                return bytes.decodeToString()
            }

            private fun nextInternal(): ByteArray? {
                if (state.termBlockOrd == blockTermCount && !nextBlock()) {
                    indexIsCurrent = false
                    return null
                }
                val suffix = termSuffixesReader.readVInt()
                val newLen = termBlockPrefix + suffix
                ensureTermCapacity(newLen)
                termLen = newLen
                if (suffix > 0) {
                    termSuffixesReader.readBytes(termBytes, termBlockPrefix, suffix)
                }
                state.termBlockOrd++
                state.ord++
                return termBytes()
            }

            /** Seeks directly to term ordinal [ord] when supported by the backing [TermsIndexReaderBase]. */
            override fun seekExact(ord: Long) {
                val idxEnum = indexEnum ?: throw IllegalStateException("terms index was not loaded")
                require(ord in 0L until numTerms) { "ord=$ord out of bounds (0 until $numTerms)" }
                inStream.seek(idxEnum.seek(ord))
                val result = nextBlock()
                check(result)
                indexIsCurrent = true
                didIndexNext = false
                seekPending = false
                state.ord = idxEnum.ord() - 1L
                copyIntoTerm(idxEnum.term())
                var left = (ord - state.ord).toInt()
                while (left > 0) {
                    checkNotNull(nextInternal())
                    left--
                }
            }

            /** Returns the zero-based ordinal of the current term when supported by the terms index. */
            override fun ord(): Long {
                if (!doOrd) throw UnsupportedOperationException("terms index does not support ord()")
                return state.ord
            }

            /** Positions at a previously captured [TermState] without immediate block seeking. */
            fun seekExact(target: BytesRef, otherState: TermState) {
                state.copyFrom(otherState)
                seekPending = true
                indexIsCurrent = false
                copyIntoTerm(target)
            }

            override fun term(): String = termBytes.decodeToString(0, termLen)
            override fun termBytes(): ByteArray = termBytes.copyOf(termLen)

            override fun docFreq(): Int {
                decodeMetaData()
                return state.docFreq
            }

            override fun totalTermFreq(): Long {
                decodeMetaData()
                return state.totalTermFreq
            }

            override fun postings(flags: Int): PostingsEnum {
                decodeMetaData()
                return postingsReader.postings(fieldInfo, state, null, flags)
            }

            override fun impacts(flags: Int): ImpactsEnum {
                decodeMetaData()
                return postingsReader.impacts(fieldInfo, state, flags)
            }

            private fun nextBlock(): Boolean {
                state.blockFilePointer = inStream.filePointer
                blockTermCount = inStream.readVInt()
                if (blockTermCount == 0) {
                    return false
                }
                termBlockPrefix = inStream.readVInt()

                val suffixLen = inStream.readVInt()
                termSuffixes = ByteArray(suffixLen)
                if (suffixLen > 0) inStream.readBytes(termSuffixes, 0, suffixLen)
                termSuffixesReader = ByteArrayDataInput(termSuffixes, 0, suffixLen)

                val freqLen = inStream.readVInt()
                docFreqBytes = ByteArray(freqLen)
                if (freqLen > 0) inStream.readBytes(docFreqBytes, 0, freqLen)
                freqReader = ByteArrayDataInput(docFreqBytes, 0, freqLen)

                val metaLen = inStream.readVInt()
                metaBytes = ByteArray(metaLen)
                if (metaLen > 0) inStream.readBytes(metaBytes, 0, metaLen)
                bytesReader = ByteArrayDataInput(metaBytes, 0, metaLen)

                metaDataUpto = 0
                state.termBlockOrd = 0
                indexIsCurrent = false
                return true
            }

            private fun decodeMetaData() {
                if (!seekPending) {
                    val limit = state.termBlockOrd
                    var absolute = metaDataUpto == 0
                    while (metaDataUpto < limit) {
                        state.docFreq = freqReader.readVInt()
                        state.totalTermFreq = if (fieldInfo.indexOptions == IndexOptions.DOCS) {
                            state.docFreq.toLong()
                        } else {
                            state.docFreq.toLong() + freqReader.readVLong()
                        }
                        postingsReader.decodeTerm(bytesReader, fieldInfo, state, absolute)
                        metaDataUpto++
                        absolute = false
                    }
                }
            }
        }
    }
}
