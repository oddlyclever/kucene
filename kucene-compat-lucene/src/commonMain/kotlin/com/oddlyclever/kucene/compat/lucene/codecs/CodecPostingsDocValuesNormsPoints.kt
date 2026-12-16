package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.MathUtil
import com.oddlyclever.kucene.compat.lucene.PointValues
import com.oddlyclever.kucene.store.NamedSPILoader
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.TermsEnum

/**
 * Encodes and decodes inverted term dictionaries and postings lists, matching Apache Lucene's
 * `org.apache.lucene.codecs.PostingsFormat`.
 */
public abstract class PostingsFormat protected constructor(
    private val name: String,
) : NamedSPILoader.NamedSPI {
    override fun getName(): String = name

    /** Opens a [FieldsConsumer] writing terms and postings for [state]. */
    public abstract fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer

    /** Opens a [FieldsProducer] reading terms and postings for [state]. */
    public abstract fun fieldsProducer(state: SegmentReadState): FieldsProducer

    override fun toString(): String = "PostingsFormat(name=$name)"

    public companion object {
        /** Shared empty [PostingsFormat] array. */
        public val EMPTY: Array<PostingsFormat> = emptyArray()

        private val loader: NamedSPILoader<PostingsFormat> = NamedSPILoader()
        private val baseWriters: LinkedHashMap<String, (SegmentWriteState) -> PostingsWriterBase> = LinkedHashMap()
        private val baseReaders: LinkedHashMap<String, (SegmentReadState) -> PostingsReaderBase> = LinkedHashMap()

        /** Looks up a registered [PostingsFormat] by [name]. */
        public fun forName(name: String): PostingsFormat = loader.lookup(name)

        /** Returns the set of all registered [PostingsFormat] names. */
        public fun availablePostingsFormats(): Set<String> = loader.availableServices()

        /** Registers [format] in the global postings format SPI loader. */
        public fun register(format: PostingsFormat) {
            loader.register(format)
        }

        /**
         * Registers factory functions for creating [PostingsWriterBase] and [PostingsReaderBase]
         * instances bound to [name] (such as `"Lucene104"`), allowing alternate term dictionaries to
         * encode and decode Lucene's real postings wire format.
         */
        public fun registerPostingsBase(
            name: String,
            writerFactory: (SegmentWriteState) -> PostingsWriterBase,
            readerFactory: (SegmentReadState) -> PostingsReaderBase,
        ) {
            if (!baseWriters.containsKey(name)) {
                baseWriters[name] = writerFactory
            }
            if (!baseReaders.containsKey(name)) {
                baseReaders[name] = readerFactory
            }
        }

        /** Creates a new [PostingsWriterBase] registered for [name] under [state]. */
        public fun newPostingsWriter(name: String, state: SegmentWriteState): PostingsWriterBase =
            (baseWriters[name] ?: throw IllegalArgumentException(
                "No PostingsWriterBase registered for '$name'; registered: ${baseWriters.keys}",
            )).invoke(state)

        /** Creates a new [PostingsReaderBase] registered for [name] under [state]. */
        public fun newPostingsReader(name: String, state: SegmentReadState): PostingsReaderBase =
            (baseReaders[name] ?: throw IllegalArgumentException(
                "No PostingsReaderBase registered for '$name'; registered: ${baseReaders.keys}",
            )).invoke(state)
    }
}

/**
 * Streaming consumer receiving fields, terms, and postings during flush or merge, matching Apache
 * Lucene's `org.apache.lucene.codecs.FieldsConsumer`.
 */
public abstract class FieldsConsumer protected constructor() : AutoCloseable {
    /** Writes all fields exposed by [fields] using optional [norms]. */
    public abstract fun write(fields: Fields, norms: NormsProducer?)

    /** Merges fields across segments described by [mergeState] using optional [norms]. */
    public open fun merge(mergeState: MergeState, norms: NormsProducer?) {
        // Subclasses override with streaming multi-segment postings merge.
    }
}

/**
 * Readable codec producer exposing [Fields] and checksum integrity verification, matching Apache
 * Lucene's `org.apache.lucene.codecs.FieldsProducer`.
 */
public abstract class FieldsProducer protected constructor() : Fields(), AutoCloseable {
    /** Verifies structural and checksum integrity across postings files. */
    public abstract fun checkIntegrity()

    /** Returns an instance optimized for sequential merge reads. */
    public open fun getMergeInstance(): FieldsProducer = this
}

/**
 * Codec reader contract decoding postings lists and impacts from [BlockTermState] metadata,
 * matching Apache Lucene's `org.apache.lucene.codecs.PostingsReaderBase`.
 */
public abstract class PostingsReaderBase protected constructor() : AutoCloseable {
    /** Initializes header state from [termsIn] and [state]. */
    public abstract fun init(termsIn: IndexInput, state: SegmentReadState)

    /** Creates an empty [BlockTermState] instance for term decoding. */
    public abstract fun newTermState(): BlockTermState

    /** Decodes metadata for the next term into [state]. */
    public abstract fun decodeTerm(
        inInput: DataInput,
        fieldInfo: FieldInfo,
        state: BlockTermState,
        absolute: Boolean,
    )

    /** Opens a [PostingsEnum] over documents referenced by [state]. */
    public abstract fun postings(
        fieldInfo: FieldInfo,
        state: BlockTermState,
        reuse: PostingsEnum?,
        flags: Int,
    ): PostingsEnum

    /** Opens an [ImpactsEnum] over documents referenced by [state]. */
    public abstract fun impacts(
        fieldInfo: FieldInfo,
        state: BlockTermState,
        flags: Int,
    ): ImpactsEnum

    /** Checks integrity of postings files. */
    public abstract fun checkIntegrity()
}

/**
 * Codec writer contract serializing postings lists and encoding [BlockTermState] metadata, matching
 * Apache Lucene's `org.apache.lucene.codecs.PostingsWriterBase`.
 */
public abstract class PostingsWriterBase protected constructor() : AutoCloseable {
    /** Initializes file headers on [termsOut] for [state]. */
    public abstract fun init(termsOut: IndexOutput, state: SegmentWriteState)

    /** Writes postings for [term] read from [termsEnum], updating [docsSeen], or returns `null` if empty. */
    public abstract fun writeTerm(
        term: ByteArray,
        termsEnum: TermsEnum,
        docsSeen: FixedBitSet,
        norms: NormsProducer?,
    ): BlockTermState?

    /** Encodes [state] metadata for [fieldInfo] onto [out]. */
    public abstract fun encodeTerm(
        out: DataOutput,
        fieldInfo: FieldInfo,
        state: BlockTermState,
        absolute: Boolean,
    )

    /** Prepares writer state for emitting terms of [fieldInfo]. */
    public abstract fun setField(fieldInfo: FieldInfo)
}

/**
 * Push-style [PostingsWriterBase] driving [startTerm], [startDoc], [addPosition], [finishDoc], and
 * [finishTerm] per term from a [TermsEnum] cursor, matching Apache Lucene's
 * `org.apache.lucene.codecs.PushPostingsWriterBase`.
 */
public abstract class PushPostingsWriterBase protected constructor() : PostingsWriterBase() {
    /** Field currently being written. */
    protected var fieldInfo: FieldInfo? = null

    /** Creates a fresh [BlockTermState] instance for the current term. */
    public abstract fun newTermState(): BlockTermState

    /** Begins encoding postings for a new term with optional [norms]. */
    public abstract fun startTerm(norms: NumericDocValues?)

    /** Begins encoding document [docID] having term frequency [freq]. */
    public abstract fun startDoc(docID: Int, freq: Int)

    /** Records a term occurrence at [position] with optional offsets and [payload]. */
    public abstract fun addPosition(position: Int, payload: ByteArray?, startOffset: Int, endOffset: Int)

    /** Completes encoding the current document. */
    public abstract fun finishDoc()

    /** Finalizes the current term and populates [state]. */
    public abstract fun finishTerm(state: BlockTermState)

    override fun setField(fieldInfo: FieldInfo) {
        this.fieldInfo = fieldInfo
    }

    override fun writeTerm(
        term: ByteArray,
        termsEnum: TermsEnum,
        docsSeen: FixedBitSet,
        norms: NormsProducer?,
    ): BlockTermState? {
        val fi = checkNotNull(fieldInfo)
        val writeFreqs = fi.indexOptions != IndexOptions.NONE && fi.indexOptions != IndexOptions.DOCS
        val writePositions = fi.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
            fi.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
        val writeOffsets = fi.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS
        val writePayloads = fi.storePayloads
        val flags = when {
            !writeFreqs -> PostingsEnum.NONE
            !writePositions -> PostingsEnum.FREQS
            writeOffsets -> PostingsEnum.OFFSETS
            else -> PostingsEnum.POSITIONS
        }
        val normValues = if (fi.hasNorms && norms != null) norms.getNorms(fi) else null
        val postings = termsEnum.postings(flags)
        startTerm(normValues)
        var docFreq = 0
        var totalTermFreq = 0L
        var doc = postings.nextDoc()
        while (doc != DocIdSetIterator.NO_MORE_DOCS) {
            docFreq++
            docsSeen.set(doc)
            val freq = if (writeFreqs) postings.freq().also { totalTermFreq += it.toLong() } else -1
            startDoc(doc, freq)
            if (writePositions) {
                for (i in 0 until freq) {
                    val pos = postings.nextPosition()
                    val payload = if (writePayloads) postings.payload() else null
                    val startOff = if (writeOffsets) postings.startOffset() else -1
                    val endOff = if (writeOffsets) postings.endOffset() else -1
                    addPosition(pos, payload, startOff, endOff)
                }
            }
            finishDoc()
            doc = postings.nextDoc()
        }
        if (docFreq == 0) return null
        return newTermState().also {
            it.docFreq = docFreq
            it.totalTermFreq = if (writeFreqs) totalTermFreq else -1L
            finishTerm(it)
        }
    }
}

/**
 * Multi-level skip list serializer buffering per-level skip blocks and writing pointer chains,
 * matching Apache Lucene's `org.apache.lucene.codecs.MultiLevelSkipListWriter`.
 */
public abstract class MultiLevelSkipListWriter protected constructor(
    private val skipInterval: Int,
    private val skipMultiplier: Int,
    maxSkipLevels: Int,
    df: Int,
) {
    protected constructor(skipInterval: Int, maxSkipLevels: Int, df: Int) : this(
        skipInterval = skipInterval,
        skipMultiplier = skipInterval,
        maxSkipLevels = maxSkipLevels,
        df = df,
    )

    /** Number of active skip levels computed from document frequency [df]. */
    protected val numberOfSkipLevels: Int = if (df > skipInterval) {
        minOf(1 + MathUtil.log((df / skipInterval).toLong(), skipMultiplier), maxSkipLevels)
    } else {
        1
    }

    private val windowLength: Int = (skipInterval.toLong() * skipMultiplier.toLong()).toInt()
    private val skipBuffer: Array<ByteBuffersDataOutput?> = arrayOfNulls(numberOfSkipLevels)

    /** Allocates and initializes level skip buffers. */
    protected fun init() {
        for (i in 0 until numberOfSkipLevels) {
            skipBuffer[i] = ByteBuffersDataOutput()
        }
    }

    /** Clears all skip buffers for the next term. */
    protected open fun resetSkip() {
        if (skipBuffer.isNotEmpty() && skipBuffer[0] == null) {
            init()
        } else {
            for (i in 0 until numberOfSkipLevels) {
                skipBuffer[i]?.reset()
            }
        }
    }

    /** Serializes skip data for [level] into [skipBuffer]. */
    protected abstract fun writeSkipData(level: Int, skipBuffer: DataOutput)

    /** Emits level-0..N skip entries whenever [df] hits the level's skip interval. */
    public fun bufferSkip(df: Int) {
        require(df % skipInterval == 0) { "df=$df must be divisible by skipInterval=$skipInterval" }
        var numLevels = 1
        var rem = df
        if (rem % windowLength == 0) {
            numLevels++
            rem /= windowLength
            while (rem % skipMultiplier == 0 && numLevels < numberOfSkipLevels) {
                numLevels++
                rem /= skipMultiplier
            }
        }
        var childPointer = 0L
        for (level in 0 until numLevels) {
            val out = checkNotNull(skipBuffer[level])
            writeSkipData(level, out)
            val newChildPointer = out.size()
            if (level != 0) {
                writeChildPointer(childPointer, out)
            }
            childPointer = newChildPointer
        }
    }

    /** Flushes all non-empty skip levels to [output] and returns the top-level start pointer. */
    public fun writeSkip(output: IndexOutput): Long {
        val skipPointer = output.filePointer
        val firstBuf = skipBuffer[0] ?: return skipPointer
        for (level in numberOfSkipLevels - 1 downTo 1) {
            val buf = skipBuffer[level] ?: continue
            val len = buf.size()
            if (len > 0L) {
                writeLevelLength(len, output)
                output.copyBytes(buf.toDataInput(), len)
            }
        }
        output.copyBytes(firstBuf.toDataInput(), firstBuf.size())
        return skipPointer
    }

    /** Writes skip level byte length [levelLength] to [output]. */
    protected open fun writeLevelLength(levelLength: Long, output: IndexOutput) {
        output.writeVLong(levelLength)
    }

    /** Writes lower-level child offset [childPointer] onto [skipBuffer]. */
    protected open fun writeChildPointer(childPointer: Long, skipBuffer: DataOutput) {
        skipBuffer.writeVLong(childPointer)
    }
}

/**
 * Multi-level skip list decoder paired with [MultiLevelSkipListWriter], matching Apache Lucene's
 * `org.apache.lucene.codecs.MultiLevelSkipListReader`.
 */
public abstract class MultiLevelSkipListReader protected constructor(
    skipStreamInput: IndexInput,
    /** Maximum skip levels supported by the stream. */
    protected val maxNumberOfSkipLevels: Int,
    skipIntervalVal: Int,
    private val skipMultiplier: Int = skipIntervalVal,
) : AutoCloseable {
    /** Active skip level count decoded for the current term. */
    protected var numberOfSkipLevels: Int = 0

    /** Current document ID recorded at each skip level. */
    protected var skipDoc: IntArray = IntArray(maxNumberOfSkipLevels)

    private val skipStream: Array<IndexInput?> = arrayOfNulls(maxNumberOfSkipLevels)
    private val skipPointer: LongArray = LongArray(maxNumberOfSkipLevels)
    private val childPointer: LongArray = LongArray(maxNumberOfSkipLevels)
    private val skipInterval: IntArray = IntArray(maxNumberOfSkipLevels)
    private val numSkipped: IntArray = IntArray(maxNumberOfSkipLevels)
    private var docCount: Int = 0
    private var lastDoc: Int = 0
    private var lastChildPointer: Long = 0L

    init {
        skipStream[0] = skipStreamInput
        skipInterval[0] = skipIntervalVal
        for (i in 1 until maxNumberOfSkipLevels) {
            skipInterval[i] = skipInterval[i - 1] * skipMultiplier
        }
    }

    /** Returns the last skipped document ID reached by [skipTo]. */
    public fun getDoc(): Int = lastDoc

    /** Resets reader state and positions stream pointers for a postings list at [skipPointer] with [df]. */
    public open fun init(skipPointer: Long, df: Int) {
        this.skipPointer[0] = skipPointer
        this.docCount = df
        lastDoc = 0
        lastChildPointer = 0L
        skipDoc.fill(0)
        numSkipped.fill(0)
        childPointer.fill(0L)
        for (i in 1 until numberOfSkipLevels) {
            skipStream[i]?.close()
            skipStream[i] = null
        }
        loadSkipLevels()
    }

    private fun loadSkipLevels() {
        numberOfSkipLevels = if (docCount <= skipInterval[0]) {
            1
        } else {
            minOf(
                1 + MathUtil.log((docCount / skipInterval[0]).toLong(), skipMultiplier),
                maxNumberOfSkipLevels,
            )
        }
        val s0 = checkNotNull(skipStream[0])
        s0.seek(skipPointer[0])
        for (i in numberOfSkipLevels - 1 downTo 1) {
            val length = readLevelLength(s0)
            skipPointer[i] = s0.filePointer
            val clone = s0.clone()
            skipStream[i] = clone
            s0.seek(s0.filePointer + length)
        }
        skipPointer[0] = s0.filePointer
    }

    /** Skips forward to the highest skip entry `< target`, returning the skipped postings count. */
    public open fun skipTo(target: Int): Int {
        var level = 0
        while (level < numberOfSkipLevels - 1 && target > skipDoc[level + 1]) {
            level++
        }
        while (level >= 0) {
            if (target > skipDoc[level]) {
                if (!loadNextSkip(level)) {
                    continue
                }
            } else {
                if (level > 0 && lastChildPointer > checkNotNull(skipStream[level - 1]).filePointer) {
                    seekChild(level - 1)
                }
                level--
            }
        }
        return numSkipped[0] - skipInterval[0] - 1
    }

    private fun loadNextSkip(level: Int): Boolean {
        setLastSkipData(level)
        numSkipped[level] += skipInterval[level]
        if (numSkipped[level].toUInt() > docCount.toUInt()) {
            skipDoc[level] = Int.MAX_VALUE
            if (numberOfSkipLevels > level) {
                numberOfSkipLevels = level
            }
            return false
        }
        skipDoc[level] += readSkipData(level, checkNotNull(skipStream[level]))
        if (level != 0) {
            childPointer[level] = readChildPointer(checkNotNull(skipStream[level])) + skipPointer[level - 1]
        }
        return true
    }

    /** Seeks child [level] to the child pointer saved by the parent skip level. */
    protected open fun seekChild(level: Int) {
        val stream = checkNotNull(skipStream[level])
        stream.seek(lastChildPointer)
        numSkipped[level] = numSkipped[level + 1] - skipInterval[level + 1]
        skipDoc[level] = lastDoc
        if (level > 0) {
            childPointer[level] = readChildPointer(stream) + skipPointer[level - 1]
        }
    }

    /** Reads delta-encoded doc and payload/freq skip fields at [level]. */
    protected abstract fun readSkipData(level: Int, skipStream: IndexInput): Int

    /** Reads byte length of an upper skip level. */
    protected open fun readLevelLength(skipStream: IndexInput): Long = skipStream.readVLong()

    /** Reads child skip-level pointer offset. */
    protected open fun readChildPointer(skipStream: IndexInput): Long = skipStream.readVLong()

    /** Copies the values of the last read skip entry at [level] into [lastDoc] and the active child pointer. */
    protected open fun setLastSkipData(level: Int) {
        lastDoc = skipDoc[level]
        lastChildPointer = childPointer[level]
    }

    override fun close() {
        for (i in 1 until skipStream.size) {
            skipStream[i]?.close()
            skipStream[i] = null
        }
    }
}

/**
 * Encodes and decodes per-document columnar values, matching Apache Lucene's
 * `org.apache.lucene.codecs.DocValuesFormat`.
 */
public abstract class DocValuesFormat protected constructor(
    private val name: String,
) : NamedSPILoader.NamedSPI {
    override fun getName(): String = name

    /** Opens a [DocValuesConsumer] writing doc values for [state]. */
    public abstract fun fieldsConsumer(state: SegmentWriteState): DocValuesConsumer

    /** Opens a [DocValuesProducer] reading doc values for [state]. */
    public abstract fun fieldsProducer(state: SegmentReadState): DocValuesProducer

    override fun toString(): String = "DocValuesFormat(name=$name)"

    public companion object {
        private val loader: NamedSPILoader<DocValuesFormat> = NamedSPILoader()

        /** Looks up a registered [DocValuesFormat] by [name]. */
        public fun forName(name: String): DocValuesFormat = loader.lookup(name)

        /** Returns the set of all registered [DocValuesFormat] names. */
        public fun availableDocValuesFormats(): Set<String> = loader.availableServices()

        /** Registers [format] in the global doc-values format SPI loader. */
        public fun register(format: DocValuesFormat) {
            loader.register(format)
        }
    }
}

/**
 * Streaming consumer writing doc values columns for a segment, matching Apache Lucene's
 * `org.apache.lucene.codecs.DocValuesConsumer`.
 */
public abstract class DocValuesConsumer protected constructor() : AutoCloseable {
    /** Writes a numeric doc-values column for [field] supplied by [valuesProducer]. */
    public abstract fun addNumericField(field: FieldInfo, valuesProducer: DocValuesProducer)

    /** Writes a binary doc-values column for [field] supplied by [valuesProducer]. */
    public abstract fun addBinaryField(field: FieldInfo, valuesProducer: DocValuesProducer)

    /** Writes a sorted doc-values column for [field] supplied by [valuesProducer]. */
    public abstract fun addSortedField(field: FieldInfo, valuesProducer: DocValuesProducer)

    /** Writes a sorted-numeric doc-values column for [field] supplied by [valuesProducer]. */
    public abstract fun addSortedNumericField(field: FieldInfo, valuesProducer: DocValuesProducer)

    /** Writes a sorted-set doc-values column for [field] supplied by [valuesProducer]. */
    public abstract fun addSortedSetField(field: FieldInfo, valuesProducer: DocValuesProducer)

    /** Merges a single numeric [fieldInfo] using [mergeState]. */
    public open fun mergeNumericField(fieldInfo: FieldInfo, mergeState: MergeState) {}

    /** Merges a single binary [fieldInfo] using [mergeState]. */
    public open fun mergeBinaryField(fieldInfo: FieldInfo, mergeState: MergeState) {}

    /** Merges a single sorted [fieldInfo] using [mergeState]. */
    public open fun mergeSortedField(fieldInfo: FieldInfo, mergeState: MergeState) {}

    /** Merges a single sorted-numeric [fieldInfo] using [mergeState]. */
    public open fun mergeSortedNumericField(fieldInfo: FieldInfo, mergeState: MergeState) {}

    /** Merges a single sorted-set [fieldInfo] using [mergeState]. */
    public open fun mergeSortedSetField(fieldInfo: FieldInfo, mergeState: MergeState) {}

    public companion object {
        /**
         * Returns `true` if every multi-valued document in [values] has at most one value,
         * matching Lucene's `DocValuesConsumer.isSingleValued`.
         */
        public fun isSingleValued(values: SortedNumericDocValues): Boolean {
            val single = com.oddlyclever.kucene.store.index.DocValues.unwrapSingleton(values)
            if (single != null) return true
            while (true) {
                val d = values.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                if (values.longValues().size > 1) return false
            }
            return true
        }

        /**
         * Adapts a single-valued [SortedNumericDocValues] as a single-value iterable view, matching
         * Lucene's `DocValuesConsumer.singletonView` helper.
         */
        public fun singletonView(values: SortedNumericDocValues): NumericDocValues =
            com.oddlyclever.kucene.store.index.DocValues.unwrapSingleton(values)
                ?: object : NumericDocValues() {
                    override fun docID(): Int = values.docID()
                    override fun nextDoc(): Int = values.nextDoc()
                    override fun advance(target: Int): Int = values.advance(target)
                    override fun advanceExact(target: Int): Boolean = values.advanceExact(target)
                    override fun cost(): Long = values.cost()
                    override fun longValue(): Long = values.longValues()[0]
                }
    }
}

/**
 * Codec producer reading doc-values columns for a segment, matching Apache Lucene's
 * `org.apache.lucene.codecs.DocValuesProducer`.
 */
public abstract class DocValuesProducer protected constructor() : AutoCloseable {
    /** Returns [NumericDocValues] for [field], or `null` if absent. */
    public abstract fun getNumeric(field: FieldInfo): NumericDocValues?

    /** Returns [BinaryDocValues] for [field], or `null` if absent. */
    public abstract fun getBinary(field: FieldInfo): BinaryDocValues?

    /** Returns [SortedDocValues] for [field], or `null` if absent. */
    public abstract fun getSorted(field: FieldInfo): SortedDocValues?

    /** Returns [SortedNumericDocValues] for [field], or `null` if absent. */
    public abstract fun getSortedNumeric(field: FieldInfo): SortedNumericDocValues?

    /** Returns [SortedSetDocValues] for [field], or `null` if absent. */
    public abstract fun getSortedSet(field: FieldInfo): SortedSetDocValues?

    /** Verifies integrity across doc-values files. */
    public abstract fun checkIntegrity()

    /** Returns the [DocValuesSkipper] index for [field], or `null` if unavailable. */
    public open fun getSkipper(field: FieldInfo): DocValuesSkipper? = null

    /** Returns an instance optimized for sequential merge reads. */
    public open fun getMergeInstance(): DocValuesProducer = this
}

/**
 * Encodes and decodes per-field document length normalization values, matching Apache Lucene's
 * `org.apache.lucene.codecs.NormsFormat`.
 */
public abstract class NormsFormat protected constructor() {
    /** Opens a [NormsConsumer] writing norms for [state]. */
    public abstract fun normsConsumer(state: SegmentWriteState): NormsConsumer

    /** Opens a [NormsProducer] reading norms for [state]. */
    public abstract fun normsProducer(state: SegmentReadState): NormsProducer
}

/**
 * Streaming consumer writing length norms for indexed fields, matching Apache Lucene's
 * `org.apache.lucene.codecs.NormsConsumer`.
 */
public abstract class NormsConsumer protected constructor() : AutoCloseable {
    /** Persists norms for [field] supplied by [normsProducer]. */
    public abstract fun addNormsField(field: FieldInfo, normsProducer: NormsProducer)

    /** Merges length norms for [fieldInfo] described by [mergeState]. */
    public open fun mergeNormsField(fieldInfo: FieldInfo, mergeState: MergeState) {}
}

/**
 * Codec producer reading document length norms, matching Apache Lucene's
 * `org.apache.lucene.codecs.NormsProducer`.
 */
public abstract class NormsProducer protected constructor() : AutoCloseable {
    /** Returns [NumericDocValues] norms for [field], or `null` if omitted. */
    public abstract fun getNorms(field: FieldInfo): NumericDocValues?

    /** Verifies checksum integrity of norms files. */
    public abstract fun checkIntegrity()

    /** Returns an instance optimized for sequential merge reads. */
    public open fun getMergeInstance(): NormsProducer = this
}

/**
 * Encodes and decodes multi-dimensional points (BKD trees), matching Apache Lucene's
 * `org.apache.lucene.codecs.PointsFormat`.
 */
public abstract class PointsFormat protected constructor() {
    /** Opens a [PointsWriter] for [state]. */
    public abstract fun fieldsWriter(state: SegmentWriteState): PointsWriter

    /** Opens a [PointsReader] for [state]. */
    public abstract fun fieldsReader(state: SegmentReadState): PointsReader

    public companion object {
        /** Empty [PointsFormat] producing no points fields. */
        public val EMPTY: PointsFormat = object : PointsFormat() {
            override fun fieldsWriter(state: SegmentWriteState): PointsWriter =
                throw UnsupportedOperationException("PointsFormat.EMPTY cannot write")

            override fun fieldsReader(state: SegmentReadState): PointsReader = object : PointsReader() {
                override fun checkIntegrity() {}
                override fun close() {}
            }
        }
    }
}

/**
 * Streaming writer persisting point fields for a segment, matching Apache Lucene's
 * `org.apache.lucene.codecs.PointsWriter`.
 */
public abstract class PointsWriter protected constructor() : AutoCloseable {
    /** Writes points for [fieldInfo] sourced from [reader]. */
    public abstract fun writeField(fieldInfo: FieldInfo, reader: PointsReader)

    /** Finalizes points files for the segment. */
    public abstract fun finish()
}

/**
 * Codec reader providing access to BKD point fields, matching Apache Lucene's
 * `org.apache.lucene.codecs.PointsReader`.
 */
public abstract class PointsReader protected constructor() : AutoCloseable {
    /** Returns [PointValues] for [fieldName], or `null` if none were written, matching `PointsReader.getValues`. */
    public open fun getValues(fieldName: String): PointValues? = null

    /** Verifies checksum integrity across point index and data files. */
    public abstract fun checkIntegrity()

    /** Returns an instance optimized for sequential merge reads. */
    public open fun getMergeInstance(): PointsReader = this
}

/**
 * Accumulates the `(freq, norm)` pairs that may produce competitive scores, discarding dominated
 * entries and matching Apache Lucene's `org.apache.lucene.codecs.CompetitiveImpactAccumulator`.
 */
public class CompetitiveImpactAccumulator {
    private val maxFreqs: IntArray = IntArray(256)
    private val otherFreqNormPairs: ArrayList<Impact> = ArrayList()

    /** Resets all accumulated `(freq, norm)` pairs to an empty state. */
    public fun clear() {
        maxFreqs.fill(0)
        otherFreqNormPairs.clear()
    }

    /** Records a `(freq, norm)` observation if not already dominated by a more competitive entry. */
    public fun add(freq: Int, norm: Long) {
        if (norm >= Byte.MIN_VALUE && norm <= Byte.MAX_VALUE) {
            val index = norm.toByte().toInt() and 0xff
            if (freq > maxFreqs[index]) {
                maxFreqs[index] = freq
            }
        } else {
            add(Impact(freq, norm), otherFreqNormPairs)
        }
    }

    /** Merges all competitive entries from [acc] into this accumulator. */
    public fun addAll(acc: CompetitiveImpactAccumulator) {
        for (i in maxFreqs.indices) {
            if (acc.maxFreqs[i] > maxFreqs[i]) {
                maxFreqs[i] = acc.maxFreqs[i]
            }
        }
        for (entry in acc.otherFreqNormPairs) {
            add(entry, otherFreqNormPairs)
        }
    }

    /** Replaces the contents of this accumulator with a copy of [acc]. */
    public fun copy(acc: CompetitiveImpactAccumulator) {
        acc.maxFreqs.copyInto(maxFreqs)
        otherFreqNormPairs.clear()
        otherFreqNormPairs.addAll(acc.otherFreqNormPairs)
    }

    /**
     * Returns competitive `(freq, norm)` pairs ordered by strictly increasing `freq` and
     * strictly increasing unsigned `norm`.
     */
    public fun getCompetitiveFreqNormPairs(): List<Impact> {
        val impacts = ArrayList<Impact>()
        var maxFreqForLowerNorms = 0
        for (i in maxFreqs.indices) {
            val maxFreq = maxFreqs[i]
            if (maxFreq > maxFreqForLowerNorms) {
                impacts.add(Impact(maxFreq, i.toByte().toLong()))
                maxFreqForLowerNorms = maxFreq
            }
        }
        if (otherFreqNormPairs.isEmpty()) {
            return impacts
        }
        val merged = ArrayList<Impact>(otherFreqNormPairs.size + impacts.size).apply {
            addAll(otherFreqNormPairs)
        }
        for (impact in impacts) {
            add(impact, merged)
        }
        return merged.toList()
    }

    override fun toString(): String = getCompetitiveFreqNormPairs().toString()

    private companion object {
        fun compareImpacts(a: Impact, b: Impact): Int {
            val cmp = a.freq.compareTo(b.freq)
            return if (cmp != 0) cmp else b.norm.toULong().compareTo(a.norm.toULong())
        }

        fun add(newEntry: Impact, pairs: ArrayList<Impact>) {
            var lo = 0
            var hi = pairs.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (compareImpacts(pairs[mid], newEntry) < 0) {
                    lo = mid + 1
                } else {
                    hi = mid
                }
            }
            if (lo < pairs.size) {
                val next = pairs[lo]
                if (next.norm.toULong() <= newEntry.norm.toULong()) {
                    return
                }
            }
            pairs.add(lo, newEntry)
            var idx = lo - 1
            while (idx >= 0) {
                val entry = pairs[idx]
                if (entry.norm.toULong() >= newEntry.norm.toULong()) {
                    pairs.removeAt(idx)
                    idx--
                } else {
                    break
                }
            }
        }
    }
}
