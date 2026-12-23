package com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.codecs.BlockTermState
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsReaderBase
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsWriterBase
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.compat.lucene10.Lucene104PostingsCodec
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.automaton.ByteRunnable
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.Transition
import com.oddlyclever.kucene.store.automaton.TransitionAccessor
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.jvm.JvmOverloads

/**
 * Groups a field's terms into blocks of about [targetNumBlockLines] lines and writes them, like
 * Lucene's `org.apache.lucene.codecs.uniformsplit.BlockWriter`. A block is split where the
 * terms' distinguishing prefix is shortest, within [deltaNumLines] of the target.
 */
public open class BlockWriter(
    protected val blockOutput: IndexOutput,
    protected val targetNumBlockLines: Int,
    protected val deltaNumLines: Int,
    protected val blockEncoder: BlockEncoder?,
) {
    protected val blockLines: MutableList<BlockLine> = ArrayList(targetNumBlockLines)
    protected val blockLinesWriteBuffer: ByteBuffersDataOutput = ByteBuffersDataOutput.newResettableInstance()
    protected val termStatesWriteBuffer: ByteBuffersDataOutput = ByteBuffersDataOutput.newResettableInstance()
    protected val blockWriteBuffer: ByteBuffersDataOutput = ByteBuffersDataOutput.newResettableInstance()
    protected val blockHeaderWriter: BlockHeader.Serializer by lazy { createBlockHeaderSerializer() }
    protected val blockLineWriter: BlockLine.Serializer by lazy { createBlockLineSerializer() }
    protected val termStateSerializer: DeltaBaseTermStateSerializer by lazy { createDeltaBaseTermStateSerializer() }
    protected val reusableBlockHeader: BlockHeader = BlockHeader.empty()
    protected var fieldMetadata: FieldMetadata? = null
    protected var lastTerm: BytesRef? = null

    init {
        require(targetNumBlockLines > 0)
        require(deltaNumLines in 0 until targetNumBlockLines)
    }

    protected open fun createBlockHeaderSerializer(): BlockHeader.Serializer = BlockHeader.Serializer()

    protected open fun createBlockLineSerializer(): BlockLine.Serializer = BlockLine.Serializer()

    protected open fun createDeltaBaseTermStateSerializer(): DeltaBaseTermStateSerializer = DeltaBaseTermStateSerializer()

    /** Adds the line for [term], writing a block when enough lines are buffered. */
    public open fun addLine(term: BytesRef, blockTermState: BlockTermState, dictionaryBuilder: IndexDictionary.Builder) {
        val mdpLength = TermBytes.computeMdpLength(lastTerm, term)
        blockLines.add(BlockLine(TermBytes(mdpLength, term), blockTermState))
        lastTerm = term
        if (blockLines.size >= targetNumBlockLines + deltaNumLines) {
            splitAndWriteBlock(dictionaryBuilder)
        }
    }

    /** Writes the remaining lines of the current field. */
    public open fun finishLastBlock(dictionaryBuilder: IndexDictionary.Builder) {
        while (blockLines.isNotEmpty()) {
            splitAndWriteBlock(dictionaryBuilder)
        }
        fieldMetadata = null
        lastTerm = null
    }

    protected open fun splitAndWriteBlock(dictionaryBuilder: IndexDictionary.Builder) {
        val numLines = blockLines.size
        if (numLines <= targetNumBlockLines - deltaNumLines) {
            writeBlock(blockLines, dictionaryBuilder)
            blockLines.clear()
            return
        }
        val deltaStart = numLines - deltaNumLines * 2
        var minMdpLength = Int.MAX_VALUE
        var minMdpEndIndex = 0
        for (i in deltaStart until numLines) {
            val mdpLength = blockLines[i].termBytes.mdpLength
            if (mdpLength <= minMdpLength) {
                minMdpLength = mdpLength
                minMdpEndIndex = i
            }
        }
        val subList = blockLines.subList(0, minMdpEndIndex)
        writeBlock(subList, dictionaryBuilder)
        subList.clear()
    }

    protected open fun writeBlock(blockLines: List<BlockLine>, dictionaryBuilder: IndexDictionary.Builder) {
        val blockStartFP = blockOutput.filePointer
        addBlockKey(blockLines, dictionaryBuilder)
        val middle = blockLines.size shr 1
        var middleOffset = -1
        var previousLine: BlockLine? = null
        for (i in blockLines.indices) {
            var isIncrementalEncodingSeed = i == 0
            if (i == middle) {
                middleOffset = blockLinesWriteBuffer.size().toIntExact()
                isIncrementalEncodingSeed = true
            }
            val line = blockLines[i]
            writeBlockLine(isIncrementalEncodingSeed, line, previousLine)
            previousLine = line
        }
        reusableBlockHeader.reset(
            blockLines.size,
            termStateSerializer.baseDocStartFP,
            termStateSerializer.basePosStartFP,
            termStateSerializer.basePayStartFP,
            blockLinesWriteBuffer.size().toIntExact(),
            middleOffset,
        )
        blockHeaderWriter.write(blockWriteBuffer, reusableBlockHeader)
        blockLinesWriteBuffer.copyTo(blockWriteBuffer)
        termStatesWriteBuffer.copyTo(blockWriteBuffer)
        val encoder = blockEncoder
        if (encoder == null) {
            blockOutput.writeVInt(blockWriteBuffer.size().toIntExact())
            blockWriteBuffer.copyTo(blockOutput)
        } else {
            val encodedBytes = encoder.encode(blockWriteBuffer.toDataInput(), blockWriteBuffer.size())
            blockOutput.writeVInt(encodedBytes.size().toIntExact())
            encodedBytes.writeTo(blockOutput)
        }
        blockLinesWriteBuffer.reset()
        termStatesWriteBuffer.reset()
        blockWriteBuffer.reset()
        termStateSerializer.resetBaseStartFP()
        updateFieldMetadata(blockStartFP)
    }

    protected open fun updateFieldMetadata(blockStartFP: Long) {
        val fm = checkNotNull(fieldMetadata)
        if (fm.firstBlockStartFP == -1L) fm.firstBlockStartFP = blockStartFP
        fm.lastBlockStartFP = blockStartFP
    }

    internal fun setField(fieldMetadata: FieldMetadata) {
        this.fieldMetadata = fieldMetadata
    }

    protected open fun writeBlockLine(isIncrementalEncodingSeed: Boolean, line: BlockLine, previousLine: BlockLine?) {
        val fm = checkNotNull(fieldMetadata)
        blockLineWriter.writeLine(blockLinesWriteBuffer, line, previousLine, termStatesWriteBuffer.size().toIntExact(), isIncrementalEncodingSeed)
        blockLineWriter.writeLineTermState(termStatesWriteBuffer, line, checkNotNull(fm.fieldInfo), termStateSerializer)
    }

    protected open fun addBlockKey(blockLines: List<BlockLine>, dictionaryBuilder: IndexDictionary.Builder) {
        val firstTerm = blockLines[0].termBytes
        dictionaryBuilder.add(BytesRef(firstTerm.bytes, 0, firstTerm.mdpLength), blockOutput.filePointer)
    }
}

internal fun Long.toIntExact(): Int {
    if (this < Int.MIN_VALUE || this > Int.MAX_VALUE) throw ArithmeticException("integer overflow")
    return toInt()
}

/**
 * Writes a UniformSplit terms dictionary (`.ustb` blocks and `.ustd` FST dictionary), like Lucene's
 * `org.apache.lucene.codecs.uniformsplit.UniformSplitTermsWriter`.
 */
public open class UniformSplitTermsWriter protected constructor(
    protected val postingsWriter: PostingsWriterBase,
    state: SegmentWriteState,
    protected val targetNumBlockLines: Int,
    protected val deltaNumLines: Int,
    protected val blockEncoder: BlockEncoder?,
    protected val fieldMetadataWriter: FieldMetadata.Serializer,
    codecName: String,
    versionCurrent: Int,
    termsBlocksExtension: String,
    dictionaryExtension: String,
) : FieldsConsumer() {
    protected val fieldInfos: FieldInfos = state.fieldInfos
    protected val maxDoc: Int = state.segmentInfo.maxDoc
    protected val blockOutput: IndexOutput
    protected val dictionaryOutput: IndexOutput

    /** Writes with the default block sizes. */
    public constructor(postingsWriter: PostingsWriterBase, state: SegmentWriteState, blockEncoder: BlockEncoder?) :
        this(postingsWriter, state, DEFAULT_TARGET_NUM_BLOCK_LINES, DEFAULT_DELTA_NUM_LINES, blockEncoder)

    /** Writes blocks of about [targetNumBlockLines] lines, give or take [deltaNumLines]. */
    public constructor(
        postingsWriter: PostingsWriterBase,
        state: SegmentWriteState,
        targetNumBlockLines: Int,
        deltaNumLines: Int,
        blockEncoder: BlockEncoder?,
    ) : this(
        postingsWriter, state, targetNumBlockLines, deltaNumLines, blockEncoder, FieldMetadata.Serializer.INSTANCE,
        UniformSplitPostingsFormat.NAME, UniformSplitPostingsFormat.VERSION_CURRENT,
        UniformSplitPostingsFormat.TERMS_BLOCKS_EXTENSION, UniformSplitPostingsFormat.TERMS_DICTIONARY_EXTENSION,
    )

    init {
        validateSettings(targetNumBlockLines, deltaNumLines)
        var bo: IndexOutput? = null
        var dout: IndexOutput? = null
        try {
            bo = state.directory.createOutput(IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, termsBlocksExtension), state.context)
            CodecUtil.writeIndexHeader(bo, codecName, versionCurrent, state.segmentInfo.id, state.segmentSuffix)
            dout = state.directory.createOutput(IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, dictionaryExtension), state.context)
            CodecUtil.writeIndexHeader(dout, codecName, versionCurrent, state.segmentInfo.id, state.segmentSuffix)
            postingsWriter.init(bo, state)
        } catch (t: Throwable) {
            runCatching { bo?.close() }
            runCatching { dout?.close() }
            throw t
        }
        blockOutput = bo
        dictionaryOutput = dout
    }

    override fun write(fields: Fields, norms: NormsProducer?) {
        val blockWriter = BlockWriter(blockOutput, targetNumBlockLines, deltaNumLines, blockEncoder)
        val fieldsOutput = ByteBuffersDataOutput()
        var fieldsNumber = 0
        for (field in fields.toList().sorted()) {
            val terms = fields.terms(field) ?: continue
            val fieldInfo = fieldInfos.fieldInfo(field) ?: continue
            fieldsNumber += writeFieldTerms(blockWriter, fieldsOutput, terms.iterator(), fieldInfo, norms)
        }
        writeFieldsMetadata(fieldsNumber, fieldsOutput)
        CodecUtil.writeFooter(dictionaryOutput)
    }

    protected open fun writeFieldsMetadata(fieldsNumber: Int, fieldsOutput: ByteBuffersDataOutput) {
        val fieldsStartPosition = blockOutput.filePointer
        blockOutput.writeVInt(fieldsNumber)
        val encoder = blockEncoder
        if (encoder == null) {
            fieldsOutput.copyTo(blockOutput)
        } else {
            val encodedBytes = encoder.encode(fieldsOutput.toDataInput(), fieldsOutput.size())
            blockOutput.writeVLong(encodedBytes.size())
            encodedBytes.writeTo(blockOutput)
        }
        blockOutput.writeLong(fieldsStartPosition)
        CodecUtil.writeFooter(blockOutput)
    }

    protected open fun writeFieldTerms(
        blockWriter: BlockWriter,
        fieldsOutput: DataOutput,
        termsEnum: TermsEnum,
        fieldInfo: FieldInfo,
        norms: NormsProducer?,
    ): Int {
        val fieldMetadata = FieldMetadata(fieldInfo, maxDoc)
        fieldMetadata.dictionaryStartFP = dictionaryOutput.filePointer
        postingsWriter.setField(fieldInfo)
        blockWriter.setField(fieldMetadata)
        val dictionaryBuilder = FSTDictionary.Builder()
        var lastTerm: BytesRef? = null
        while (termsEnum.next() != null) {
            val termBytes = termsEnum.termBytes()
            val blockTermState = writePostingLine(termBytes, termsEnum, fieldMetadata, norms)
            if (blockTermState != null) {
                lastTerm = BytesRef(termBytes)
                blockWriter.addLine(lastTerm, blockTermState, dictionaryBuilder)
            }
        }
        blockWriter.finishLastBlock(dictionaryBuilder)
        if (fieldMetadata.numTerms > 0) {
            fieldMetadata.lastTerm = lastTerm
            fieldMetadataWriter.write(fieldsOutput, fieldMetadata)
            writeDictionary(dictionaryBuilder)
            return 1
        }
        return 0
    }

    protected open fun writePostingLine(
        termBytes: ByteArray,
        termsEnum: TermsEnum,
        fieldMetadata: FieldMetadata,
        norms: NormsProducer?,
    ): BlockTermState? {
        val state = postingsWriter.writeTerm(termBytes, termsEnum, checkNotNull(fieldMetadata.docsSeen), norms) ?: return null
        fieldMetadata.updateStats(state)
        return state
    }

    protected fun writeDictionary(dictionaryBuilder: IndexDictionary.Builder) {
        dictionaryBuilder.build().write(dictionaryOutput, blockEncoder)
    }

    override fun close() {
        try {
            blockOutput.close()
        } finally {
            try {
                dictionaryOutput.close()
            } finally {
                postingsWriter.close()
            }
        }
    }

    public companion object {
        /** Default target number of lines per block. */
        public const val DEFAULT_TARGET_NUM_BLOCK_LINES: Int = 32

        /** Default allowed deviation from the target number of lines. */
        public const val DEFAULT_DELTA_NUM_LINES: Int = (DEFAULT_TARGET_NUM_BLOCK_LINES * 0.1).toInt()

        /** Maximum number of lines a block may hold. */
        public const val MAX_NUM_BLOCK_LINES: Int = 1_000

        /** Validates block sizing, throwing [IllegalArgumentException] as Lucene does. */
        public fun validateSettings(targetNumBlockLines: Int, deltaNumLines: Int) {
            if (targetNumBlockLines <= 0) {
                throw IllegalArgumentException("Invalid negative or nul targetNumBlockLines=$targetNumBlockLines")
            }
            if (deltaNumLines < 0) {
                throw IllegalArgumentException("Invalid negative deltaNumLines=$deltaNumLines")
            }
            if (deltaNumLines >= targetNumBlockLines) {
                throw IllegalArgumentException("Invalid too large deltaNumLines=$deltaNumLines, it must be < targetNumBlockLines=$targetNumBlockLines")
            }
            if (targetNumBlockLines + deltaNumLines > MAX_NUM_BLOCK_LINES) {
                throw IllegalArgumentException(
                    "Invalid (targetNumBlockLines + deltaNumLines)=${targetNumBlockLines + deltaNumLines}, it must be <= MAX_NUM_BLOCK_LINES=$MAX_NUM_BLOCK_LINES",
                )
            }
        }
    }
}

/**
 * The UniformSplit postings format (`"UniformSplit"`): terms in blocks of about the same number of
 * lines, an FST dictionary of block keys, and Lucene 10.4 postings, like Lucene's
 * `org.apache.lucene.codecs.uniformsplit.UniformSplitPostingsFormat`. [blockEncoder] and
 * [blockDecoder] must both be set or both be `null`.
 */
public open class UniformSplitPostingsFormat protected constructor(
    name: String,
    protected val targetNumBlockLines: Int,
    protected val deltaNumLines: Int,
    protected val blockEncoder: BlockEncoder?,
    protected val blockDecoder: BlockDecoder?,
    protected val dictionaryOnHeap: Boolean,
) : PostingsFormat(name) {
    /** The format with Lucene's default block sizes and no block encoding. */
    public constructor() : this(UniformSplitTermsWriter.DEFAULT_TARGET_NUM_BLOCK_LINES, UniformSplitTermsWriter.DEFAULT_DELTA_NUM_LINES, null, null, false)

    /** The format with custom block sizes and optional block encoding. */
    public constructor(
        targetNumBlockLines: Int,
        deltaNumLines: Int,
        blockEncoder: BlockEncoder?,
        blockDecoder: BlockDecoder?,
        dictionaryOnHeap: Boolean,
    ) : this(NAME, targetNumBlockLines, deltaNumLines, blockEncoder, blockDecoder, dictionaryOnHeap)

    init {
        Lucene104PostingsCodec.register()
        UniformSplitTermsWriter.validateSettings(targetNumBlockLines, deltaNumLines)
        if ((blockEncoder != null) != (blockDecoder != null)) {
            throw IllegalArgumentException("Invalid blockEncoder=$blockEncoder and blockDecoder=$blockDecoder, both must be null or both must be non-null")
        }
    }

    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
        val postingsWriter = PostingsFormat.newPostingsWriter(Lucene104PostingsCodec.format.getName(), state)
        try {
            return createUniformSplitTermsWriter(postingsWriter, state, targetNumBlockLines, deltaNumLines, blockEncoder)
        } catch (t: Throwable) {
            runCatching { postingsWriter.close() }
            throw t
        }
    }

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val postingsReader = PostingsFormat.newPostingsReader(Lucene104PostingsCodec.format.getName(), state)
        try {
            return createUniformSplitTermsReader(postingsReader, state, blockDecoder)
        } catch (t: Throwable) {
            runCatching { postingsReader.close() }
            throw t
        }
    }

    protected open fun createUniformSplitTermsWriter(
        postingsWriter: PostingsWriterBase,
        state: SegmentWriteState,
        targetNumBlockLines: Int,
        deltaNumLines: Int,
        blockEncoder: BlockEncoder?,
    ): FieldsConsumer = UniformSplitTermsWriter(postingsWriter, state, targetNumBlockLines, deltaNumLines, blockEncoder)

    protected open fun createUniformSplitTermsReader(
        postingsReader: PostingsReaderBase,
        state: SegmentReadState,
        blockDecoder: BlockDecoder?,
    ): FieldsProducer = UniformSplitTermsReader(postingsReader, state, blockDecoder, dictionaryOnHeap)

    public companion object {
        /** Extension of the FST dictionary file. */
        public const val TERMS_DICTIONARY_EXTENSION: String = "ustd"

        /** Extension of the terms blocks file. */
        public const val TERMS_BLOCKS_EXTENSION: String = "ustb"

        /** First wire format version. */
        public const val VERSION_START: Int = 0

        /** Version that allows the fields metadata to be encoded. */
        public const val VERSION_ENCODABLE_FIELDS_METADATA: Int = 1

        /** Current wire format version. */
        public const val VERSION_CURRENT: Int = VERSION_ENCODABLE_FIELDS_METADATA

        /** The format's SPI name. */
        public const val NAME: String = "UniformSplit"
    }
}

/** A field's terms in a UniformSplit dictionary, like Lucene's `UniformSplitTerms`. */
public open class UniformSplitTerms protected constructor(
    protected val blockInput: IndexInput,
    /** The field's metadata. */
    public val fieldMetadata: FieldMetadata,
    protected val postingsReader: PostingsReaderBase,
    protected val blockDecoder: BlockDecoder?,
    protected val dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
) : Terms() {
    internal constructor(
        blockInput: IndexInput,
        fieldMetadata: FieldMetadata,
        postingsReader: PostingsReaderBase,
        blockDecoder: BlockDecoder?,
        dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
        @Suppress("UNUSED_PARAMETER") marker: Unit,
    ) : this(blockInput, fieldMetadata, postingsReader, blockDecoder, dictionaryBrowserSupplier)

    private val fieldInfo: FieldInfo get() = checkNotNull(fieldMetadata.fieldInfo)

    override fun iterator(): BlockReader = BlockReader(dictionaryBrowserSupplier, blockInput, postingsReader, fieldMetadata, blockDecoder)

    /**
     * Enumerates the terms accepted by [compiled] after [startTerm], like Lucene's `Terms.intersect`.
     * Throws [IllegalArgumentException] for an automaton that is not of type `NORMAL`.
     */
    override fun intersect(compiled: CompiledAutomaton, startTerm: String?): TermsEnum =
        intersect(compiled, startTerm?.let { BytesRef.fromUtf8(it) })

    public open fun intersect(compiled: CompiledAutomaton, startTerm: BytesRef?): TermsEnum {
        checkIntersectAutomatonType(compiled)
        return IntersectBlockReader(compiled, startTerm, dictionaryBrowserSupplier, blockInput, postingsReader, fieldMetadata, blockDecoder)
    }

    protected fun checkIntersectAutomatonType(automaton: CompiledAutomaton) {
        if (automaton.type != CompiledAutomaton.AUTOMATON_TYPE.NORMAL) {
            throw IllegalArgumentException("please use CompiledAutomaton.getTermsEnum instead")
        }
    }

    /** The largest term. */
    override fun getMax(): ByteArray? = fieldMetadata.lastTerm?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }

    /** Sum of the document frequencies of all terms. */
    public fun getSumDocFreq(): Long = fieldMetadata.sumDocFreq

    override fun size(): Long = fieldMetadata.numTerms

    override fun sumTotalTermFreq(): Long = fieldMetadata.sumTotalTermFreq

    override fun docCount(): Int = fieldMetadata.docCount

    override fun hasFreqs(): Boolean = fieldInfo.indexOptions.usHasFreqs()

    override fun hasPositions(): Boolean = fieldInfo.indexOptions.usHasPositions()

    override fun hasOffsets(): Boolean = fieldInfo.indexOptions.usHasOffsets()

    override fun hasPayloads(): Boolean = fieldInfo.storePayloads
}

/** Reads a UniformSplit terms dictionary, like Lucene's `UniformSplitTermsReader`. */
public open class UniformSplitTermsReader protected constructor(
    protected val postingsReader: PostingsReaderBase,
    state: SegmentReadState,
    blockDecoder: BlockDecoder?,
    dictionaryOnHeap: Boolean,
    fieldMetadataReader: FieldMetadata.Serializer,
    codecName: String,
    versionStart: Int,
    versionCurrent: Int,
    termsBlocksExtension: String,
    dictionaryExtension: String,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) : FieldsProducer() {
    /** The file's wire format version. */
    protected var version: Int = 0
    protected lateinit var blockInput: IndexInput
    protected lateinit var dictionaryInput: IndexInput
    protected val fieldToTermsMap: MutableMap<String, UniformSplitTerms> = HashMap()
    protected var sortedFieldNames: List<String> = emptyList()

    /** Opens the dictionary of [state] with Lucene's file names and versions. */
    public constructor(
        postingsReader: PostingsReaderBase,
        state: SegmentReadState,
        blockDecoder: BlockDecoder?,
        dictionaryOnHeap: Boolean,
    ) : this(
        postingsReader, state, blockDecoder, dictionaryOnHeap, FieldMetadata.Serializer.INSTANCE,
        UniformSplitPostingsFormat.NAME, UniformSplitPostingsFormat.VERSION_START, UniformSplitPostingsFormat.VERSION_CURRENT,
        UniformSplitPostingsFormat.TERMS_BLOCKS_EXTENSION, UniformSplitPostingsFormat.TERMS_DICTIONARY_EXTENSION, Unit,
    )

    init {
        var din: IndexInput? = null
        var bin: IndexInput? = null
        try {
            val segmentName = state.segmentInfo.name
            bin = state.directory.openInput(IndexFileNames.segmentFileName(segmentName, state.segmentSuffix, termsBlocksExtension))
            version = CodecUtil.checkIndexHeader(bin, codecName, versionStart, versionCurrent, state.segmentInfo.id, state.segmentSuffix)
            din = state.directory.openInput(IndexFileNames.segmentFileName(segmentName, state.segmentSuffix, dictionaryExtension))
            CodecUtil.checkIndexHeader(din, codecName, version, version, state.segmentInfo.id, state.segmentSuffix)
            CodecUtil.checksumEntireFile(din)
            postingsReader.init(bin, state)
            CodecUtil.retrieveChecksum(bin)
            seekFieldsMetadata(bin)
            val fieldMetadataCollection = readFieldsMetadata(bin, blockDecoder, state.fieldInfos, fieldMetadataReader, state.segmentInfo.maxDoc)
            blockInput = bin
            dictionaryInput = din
            fillFieldMap(postingsReader, state, blockDecoder, dictionaryOnHeap, din, bin, fieldMetadataCollection, state.fieldInfos)
            sortedFieldNames = fieldToTermsMap.keys.sorted()
        } catch (t: Throwable) {
            runCatching { bin?.close() }
            runCatching { din?.close() }
            throw t
        }
    }

    protected open fun fillFieldMap(
        postingsReader: PostingsReaderBase,
        state: SegmentReadState,
        blockDecoder: BlockDecoder?,
        dictionaryOnHeap: Boolean,
        dictionaryInput: IndexInput,
        blockInput: IndexInput,
        fieldMetadataCollection: Collection<FieldMetadata>,
        fieldInfos: FieldInfos,
    ) {
        for (fieldMetadata in fieldMetadataCollection) {
            val supplier = createDictionaryBrowserSupplier(state, dictionaryInput, fieldMetadata, blockDecoder, dictionaryOnHeap)
            fieldToTermsMap[checkNotNull(fieldMetadata.fieldInfo).name] =
                UniformSplitTerms(blockInput, fieldMetadata, postingsReader, blockDecoder, supplier, Unit)
        }
    }

    protected fun createDictionaryBrowserSupplier(
        state: SegmentReadState,
        dictionaryInput: IndexInput,
        fieldMetadata: FieldMetadata,
        blockDecoder: BlockDecoder?,
        dictionaryOnHeap: Boolean,
    ): IndexDictionary.BrowserSupplier = FSTDictionary.BrowserSupplier(dictionaryInput, fieldMetadata.dictionaryStartFP, blockDecoder, dictionaryOnHeap)

    protected fun readFieldsMetadata(
        indexInput: IndexInput,
        blockDecoder: BlockDecoder?,
        fieldInfos: FieldInfos,
        fieldMetadataReader: FieldMetadata.Serializer,
        maxNumDocs: Int,
    ): Collection<FieldMetadata> {
        val numFields = indexInput.readVInt()
        if (numFields < 0) throw CorruptIndexException("Illegal number of fields= $numFields")
        if (blockDecoder != null && version >= UniformSplitPostingsFormat.VERSION_ENCODABLE_FIELDS_METADATA) {
            val encodedLength = indexInput.readVLong()
            if (encodedLength < 0) throw CorruptIndexException("Illegal encoded length: $encodedLength")
            val decoded = blockDecoder.decode(indexInput, encodedLength)
            return readUnencoded(numFields, ByteArrayDataInput(decoded.bytes, decoded.offset, decoded.length), fieldInfos, fieldMetadataReader, maxNumDocs)
        }
        return readUnencoded(numFields, indexInput, fieldInfos, fieldMetadataReader, maxNumDocs)
    }

    private fun readUnencoded(
        numFields: Int,
        metadataInput: DataInput,
        fieldInfos: FieldInfos,
        fieldMetadataReader: FieldMetadata.Serializer,
        maxNumDocs: Int,
    ): Collection<FieldMetadata> = List(numFields) { fieldMetadataReader.read(metadataInput, fieldInfos, maxNumDocs) }

    protected fun seekFieldsMetadata(indexInput: IndexInput) {
        indexInput.seek(indexInput.length - CodecUtil.FOOTER_LENGTH - 8)
        indexInput.seek(indexInput.readLong())
    }

    override fun close() {
        try {
            try {
                blockInput.close()
            } finally {
                try {
                    dictionaryInput.close()
                } finally {
                    postingsReader.close()
                }
            }
        } finally {
            fieldToTermsMap.clear()
        }
    }

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(blockInput)
        postingsReader.checkIntegrity()
    }

    override fun iterator(): Iterator<String> = sortedFieldNames.iterator()

    override fun terms(field: String): Terms? = fieldToTermsMap[field]

    override fun size(): Int = fieldToTermsMap.size
}

/**
 * Enumerates and seeks the terms of a UniformSplit field, block by block, like Lucene's
 * `org.apache.lucene.codecs.uniformsplit.BlockReader`. Ordinal operations are unsupported, as in
 * Lucene.
 */
public open class BlockReader internal constructor(
    protected val dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
    protected var blockInput: IndexInput,
    protected val postingsReader: PostingsReaderBase,
    protected val fieldMetadata: FieldMetadata,
    protected val blockDecoder: BlockDecoder?,
) : TermsEnum() {
    protected lateinit var blockHeaderReader: BlockHeader.Serializer
    protected lateinit var blockLineReader: BlockLine.Serializer
    protected lateinit var blockReadBuffer: ByteArrayDataInput
    protected lateinit var termStatesReadBuffer: ByteArrayDataInput
    protected lateinit var termStateSerializer: DeltaBaseTermStateSerializer
    protected var dictionaryBrowser: IndexDictionary.Browser? = null
    protected var blockStartFP: Long = -1L
    protected var blockHeader: BlockHeader? = null
    protected var blockLine: BlockLine? = null
    protected var termState: BlockTermState? = null
    protected var blockFirstLineStart: Int = 0
    protected var lineIndexInBlock: Int = 0
    protected var termStateForced: Boolean = false
    protected var forcedTerm: ByteArray? = null
    protected var scratchBlockBytes: ByteArray = ByteArray(0)
    protected val scratchTermState: BlockTermState = postingsReader.newTermState()
    protected var scratchBlockLine: BlockLine? = null

    protected val fieldInfo: FieldInfo get() = checkNotNull(fieldMetadata.fieldInfo)

    /** Seeks to the first term at or after [searchedTerm]. */
    public open fun seekCeil(searchedTerm: BytesRef): SeekStatus {
        if (isCurrentTerm(searchedTerm)) return SeekStatus.FOUND
        clearTermState()
        var startFP = getOrCreateDictionaryBrowser().seekBlock(searchedTerm)
        startFP = maxOf(startFP, fieldMetadata.firstBlockStartFP)
        if (isBeyondLastTerm(searchedTerm, startFP)) return SeekStatus.END
        val seekStatus = seekInBlock(searchedTerm, startFP)
        if (seekStatus != SeekStatus.END) return seekStatus
        return if (nextTerm() == null) SeekStatus.END else SeekStatus.NOT_FOUND
    }

    /** Seeks to exactly [searchedTerm], returning whether it exists. */
    public open fun seekExact(searchedTerm: BytesRef): Boolean {
        if (isCurrentTerm(searchedTerm)) return true
        clearTermState()
        val startFP = getOrCreateDictionaryBrowser().seekBlock(searchedTerm)
        if (startFP < fieldMetadata.firstBlockStartFP || isBeyondLastTerm(searchedTerm, startFP)) return false
        return seekInBlock(searchedTerm, startFP) == SeekStatus.FOUND
    }

    override fun seekCeil(term: String): SeekStatus = seekCeil(BytesRef(term.encodeToByteArray()))

    override fun seekExact(term: String): Boolean = seekExact(BytesRef(term.encodeToByteArray()))

    protected fun isCurrentTerm(searchedTerm: BytesRef): Boolean {
        val current = termBytesRef() ?: return false
        return current.compareTo(searchedTerm) == 0
    }

    protected open fun isBeyondLastTerm(searchedTerm: BytesRef, blockStartFP: Long): Boolean =
        blockStartFP == fieldMetadata.lastBlockStartFP && searchedTerm.compareTo(checkNotNull(fieldMetadata.lastTerm)) > 0

    protected fun seekInBlock(searchedTerm: BytesRef, blockStartFP: Long): SeekStatus {
        initializeHeader(searchedTerm, blockStartFP)
        if (blockHeader == null) throw newCorruptIndexException("Illegal absence of block", blockStartFP)
        return seekInBlock(searchedTerm)
    }

    protected fun seekInBlock(searchedTerm: BytesRef): SeekStatus {
        if (compareToMiddleAndJump(searchedTerm) == 0) return SeekStatus.FOUND
        var comparisonOffset = 0
        while (true) {
            if (readLineInBlock() == null) return SeekStatus.END
            val lineTermBytes = checkNotNull(blockLine).termBytes
            val lineBytes = lineTermBytes.bytes
            val lineLength = lineTermBytes.length
            val suffixOffset = lineTermBytes.suffixOffset
            val start = minOf(comparisonOffset, suffixOffset)
            val end = minOf(searchedTerm.length, lineLength)
            var comparison = searchedTerm.length - lineLength
            for (i in start until end) {
                val byteDiff = (searchedTerm.bytes[i + searchedTerm.offset].toInt() and 0xFF) - (lineBytes[i].toInt() and 0xFF)
                if (byteDiff != 0) {
                    comparison = byteDiff
                    break
                }
                comparisonOffset = i + 1
            }
            if (comparison == 0) return SeekStatus.FOUND else if (comparison < 0) return SeekStatus.NOT_FOUND
        }
    }

    protected fun compareToMiddleAndJump(searchedTerm: BytesRef): Int {
        if (lineIndexInBlock != 0) return -1
        val header = checkNotNull(blockHeader)
        blockReadBuffer.skipBytes(header.middleLineOffset.toLong())
        lineIndexInBlock = header.middleLineIndex
        readLineInBlock()
        if (blockLine == null) throw newCorruptIndexException("Illegal absence of line at the middle of the block", null)
        val compare = searchedTerm.compareTo(checkNotNull(termBytesRef()))
        if (compare < 0) {
            blockReadBuffer.position = blockFirstLineStart
            lineIndexInBlock = 0
        }
        return compare
    }

    protected fun readLineInBlock(): BlockLine? {
        val header = checkNotNull(blockHeader)
        if (lineIndexInBlock >= header.linesCount) {
            blockLine = null
            return null
        }
        val isIncrementalEncodingSeed = lineIndexInBlock == 0 || lineIndexInBlock == header.middleLineIndex
        lineIndexInBlock++
        val line = blockLineReader.readLine(blockReadBuffer, isIncrementalEncodingSeed, scratchBlockLine)
        scratchBlockLine = line
        blockLine = line
        return line
    }

    /** Positions on [term] using a [state] obtained from [termState], without reading the dictionary. */
    public open fun seekExact(term: BytesRef, state: TermState) {
        termStateForced = true
        termState = scratchTermState
        scratchTermState.copyFrom(state)
        forcedTerm = term.bytes.copyOfRange(term.offset, term.offset + term.length)
    }

    /** Unsupported, as in Lucene. */
    public open override fun seekExact(ord: Long) {
        throw UnsupportedOperationException()
    }

    /** Unsupported, as in Lucene. */
    public open override fun ord(): Long = throw UnsupportedOperationException()

    override fun next(): String? = nextBytes()?.let { BytesRefString.of(it) }

    /** Advances to the next term, returning its bytes or `null` at the end. */
    public open fun nextBytes(): BytesRef? {
        if (termStateForced) {
            val forced = checkNotNull(forcedTerm)
            val state = checkNotNull(termState)
            initializeHeader(BytesRef(forced), state.blockFilePointer)
            if (blockHeader == null) throw newCorruptIndexException("Illegal absence of block for TermState", state.blockFilePointer)
            for (i in lineIndexInBlock until state.termBlockOrd) readLineInBlock()
        }
        clearTermState()
        return nextTerm()
    }

    protected open fun nextTerm(): BytesRef? {
        if (blockHeader == null) {
            initializeHeader(null, fieldMetadata.firstBlockStartFP)
            if (blockHeader == null) throw newCorruptIndexException("Illegal absence of first block", fieldMetadata.firstBlockStartFP)
        }
        if (readLineInBlock() == null) {
            initializeHeader(null, blockInput.filePointer)
            if (blockHeader == null) return null
            readLineInBlock()
        }
        return termBytesRef()
    }

    protected fun initializeHeader(searchedTerm: BytesRef?, targetBlockStartFP: Long) {
        initializeBlockReadLazily()
        if (blockStartFP == targetBlockStartFP) {
            if (blockHeader == null) throw newCorruptIndexException("Illegal absence of block", blockStartFP)
            val line = blockLine
            if (searchedTerm == null || line == null || searchedTerm.compareTo(line.termBytes.term) <= 0) {
                blockReadBuffer.position = blockFirstLineStart
                lineIndexInBlock = 0
            }
        } else {
            blockInput.seek(targetBlockStartFP)
            blockStartFP = targetBlockStartFP
            readHeader()
            blockFirstLineStart = blockReadBuffer.position
            lineIndexInBlock = 0
        }
    }

    protected fun initializeBlockReadLazily() {
        if (blockStartFP == -1L) {
            blockInput = blockInput.clone()
            blockHeaderReader = createBlockHeaderSerializer()
            blockLineReader = createBlockLineSerializer()
            blockReadBuffer = ByteArrayDataInput()
            termStatesReadBuffer = ByteArrayDataInput()
            termStateSerializer = createDeltaBaseTermStateSerializer()
            scratchBlockBytes = ByteArray(0)
            scratchBlockLine = BlockLine(TermBytes(0, ByteArray(0), 0), 0)
        }
    }

    protected open fun createBlockHeaderSerializer(): BlockHeader.Serializer = BlockHeader.Serializer()

    protected open fun createBlockLineSerializer(): BlockLine.Serializer = BlockLine.Serializer()

    protected open fun createDeltaBaseTermStateSerializer(): DeltaBaseTermStateSerializer = DeltaBaseTermStateSerializer()

    protected fun readHeader(): BlockHeader? {
        if (blockInput.filePointer > fieldMetadata.lastBlockStartFP) {
            blockHeader = null
            return null
        }
        val numBlockBytes = blockInput.readVInt()
        val block = decodeBlockBytesIfNeeded(numBlockBytes)
        blockReadBuffer.reset(block.bytes, block.offset, block.length)
        termStatesReadBuffer.reset(block.bytes, block.offset, block.length)
        val header = blockHeaderReader.read(blockReadBuffer, blockHeader)
        blockHeader = header
        return header
    }

    protected fun decodeBlockBytesIfNeeded(numBlockBytes: Int): BytesRef {
        if (scratchBlockBytes.size < numBlockBytes) scratchBlockBytes = ByteArray(maxOf(numBlockBytes, scratchBlockBytes.size * 3 / 2 + 1))
        blockInput.readBytes(scratchBlockBytes, 0, numBlockBytes)
        val decoder = blockDecoder ?: return BytesRef(scratchBlockBytes, 0, numBlockBytes)
        blockReadBuffer.reset(scratchBlockBytes, 0, numBlockBytes)
        return decoder.decode(blockReadBuffer, numBlockBytes.toLong())
    }

    protected open fun readTermStateIfNotRead(): BlockTermState? {
        if (termState == null) {
            val state = readTermState()
            termState = state
            if (state != null) {
                state.termBlockOrd = lineIndexInBlock
                state.blockFilePointer = blockStartFP
            }
        }
        return termState
    }

    protected open fun readTermState(): BlockTermState? {
        val header = checkNotNull(blockHeader)
        termStatesReadBuffer.position = blockFirstLineStart + header.termStatesBaseOffset + checkNotNull(blockLine).termStateRelativeOffset
        val state = termStateSerializer.readTermState(
            header.baseDocsFP, header.basePositionsFP, header.basePayloadsFP, termStatesReadBuffer, fieldInfo, scratchTermState,
        )
        termState = state
        return state
    }

    /** The current term's bytes, or `null` when unpositioned. */
    public fun termBytesRef(): BytesRef? {
        if (termStateForced) return BytesRef(checkNotNull(forcedTerm))
        val line = blockLine ?: return null
        return line.termBytes.term
    }

    override fun term(): String = BytesRefString.of(checkNotNull(termBytesRef()))

    override fun termBytes(): ByteArray {
        val t = checkNotNull(termBytesRef())
        return t.bytes.copyOfRange(t.offset, t.offset + t.length)
    }

    override fun docFreq(): Int = checkNotNull(readTermStateIfNotRead()).docFreq

    override fun totalTermFreq(): Long = checkNotNull(readTermStateIfNotRead()).totalTermFreq

    /** A copy of the current term's state, for [seekExact]. */
    public open override fun termState(): TermState = checkNotNull(readTermStateIfNotRead()).clone()

    override fun postings(flags: Int): PostingsEnum = postingsReader.postings(fieldInfo, checkNotNull(readTermStateIfNotRead()), null, flags)

    override fun impacts(flags: Int): ImpactsEnum = postingsReader.impacts(fieldInfo, checkNotNull(readTermStateIfNotRead()), flags)

    protected fun getOrCreateDictionaryBrowser(): IndexDictionary.Browser =
        dictionaryBrowser ?: dictionaryBrowserSupplier.get().also { dictionaryBrowser = it }

    protected fun clearTermState() {
        termState = null
        termStateForced = false
    }

    protected fun newCorruptIndexException(msg: String, fp: Long?): CorruptIndexException =
        CorruptIndexException(msg + (if (fp == null) "" else " at FP $fp") + " for field \"${fieldInfo.name}\"")
}

internal object BytesRefString {
    fun of(b: BytesRef): String = b.bytes.decodeToString(b.offset, b.offset + b.length)
}

/**
 * Enumerates the terms of a UniformSplit field that an automaton accepts, skipping blocks and lines
 * that cannot match, like Lucene's `org.apache.lucene.codecs.uniformsplit.IntersectBlockReader`.
 * Seeking is unsupported, as in Lucene.
 */
public open class IntersectBlockReader internal constructor(
    compiled: CompiledAutomaton,
    startTerm: BytesRef?,
    dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
    blockInput: IndexInput,
    postingsReader: PostingsReaderBase,
    fieldMetadata: FieldMetadata,
    blockDecoder: BlockDecoder?,
) : BlockReader(dictionaryBrowserSupplier, blockInput, postingsReader, fieldMetadata, blockDecoder) {
    /** How the next block is reached. */
    protected enum class BlockIteration { Next, Seek, End }

    protected val numConsecutivelyRejectedTermsThreshold: Int = 4
    protected val transitionAccessor: TransitionAccessor = checkNotNull(compiled.getTransitionAccessor())
    protected val byteRunnable: ByteRunnable = checkNotNull(compiled.getByteRunnable())
    protected val finite: Boolean = compiled.finite
    protected val commonSuffix: ByteArray? = compiled.commonSuffixBytes
    protected val minTermLength: Int
    protected val nextStringCalculator: AutomatonNextTermCalculator
    protected var seekTerm: BytesRef? = startTerm
    protected var numMatchedBytes: Int = 0
    protected var states: IntArray = IntArray(0)
    protected var blockIteration: BlockIteration = BlockIteration.Next
    protected var numConsecutivelyRejectedTerms: Int = 0

    init {
        minTermLength = computeMinTermLength()
        nextStringCalculator = AutomatonNextTermCalculator(compiled)
    }

    private fun computeMinTermLength(): Int {
        val commonSuffixLength = commonSuffix?.size ?: 0
        if (!finite) return commonSuffixLength
        var commonPrefixLength = 0
        var state = 0
        var t: Transition? = null
        while (true) {
            if (byteRunnable.isAccept(state)) return maxOf(commonPrefixLength, commonSuffixLength)
            if (transitionAccessor.getNumTransitions(state) == 1) {
                val tr = t ?: Transition().also { t = it }
                transitionAccessor.getTransition(state, 0, tr)
                if (tr.min == tr.max) {
                    state = tr.dest
                    commonPrefixLength++
                    continue
                }
            }
            break
        }
        return commonPrefixLength + commonSuffixLength
    }

    override fun nextBytes(): BytesRef? {
        if (blockHeader == null) {
            if (!seekFirstBlock()) return null
            states = IntArray(32)
            blockIteration = BlockIteration.Next
        }
        termState = null
        do {
            val term = nextTermInBlockMatching()
            if (term != null) return term
        } while (nextBlock())
        return null
    }

    protected fun seekFirstBlock(): Boolean {
        val st = nextStringCalculator.nextSeekTerm(seekTerm) ?: run {
            seekTerm = null
            return false
        }
        seekTerm = st
        var startFP = getOrCreateDictionaryBrowser().seekBlock(st)
        if (startFP == -1L) {
            startFP = fieldMetadata.firstBlockStartFP
        } else if (isBeyondLastTerm(st, startFP)) {
            return false
        }
        initializeHeader(st, startFP)
        return blockHeader != null
    }

    protected fun nextTermInBlockMatching(): BytesRef? {
        val st = seekTerm
        if (st == null) {
            if (readLineInBlock() == null) return null
        } else {
            val seekStatus = seekInBlock(st)
            seekTerm = null
            if (seekStatus == SeekStatus.END) return null
        }
        while (true) {
            val lineTermBytes = checkNotNull(blockLine).termBytes
            val lineBytes = lineTermBytes.bytes
            val lineLength = lineTermBytes.length
            if (states.size <= lineLength) states = states.copyOf(maxOf(lineLength + 1, states.size * 3 / 2 + 1))
            var index = minOf(lineTermBytes.suffixOffset, numMatchedBytes)
            if (lineLength >= minTermLength && (commonSuffix == null || endsWithCommonSuffix(lineBytes, lineLength))) {
                var state = states[index]
                while (true) {
                    if (index == lineLength) {
                        if (byteRunnable.isAccept(state)) {
                            numMatchedBytes = index
                            if (numConsecutivelyRejectedTerms > 0) numConsecutivelyRejectedTerms = 0
                            return lineTermBytes.term
                        }
                        break
                    }
                    state = byteRunnable.step(state, lineBytes[index].toInt() and 0xff)
                    if (state == -1) break
                    states[++index] = state
                }
            }
            numMatchedBytes = index
            if (++numConsecutivelyRejectedTerms >= numConsecutivelyRejectedTermsThreshold &&
                lineIndexInBlock < checkNotNull(blockHeader).linesCount - 1 &&
                !nextStringCalculator.isLinearState(lineTermBytes.term)
            ) {
                val next = nextStringCalculator.nextSeekTerm(lineTermBytes.term)
                if (next == null) {
                    seekTerm = null
                    blockIteration = BlockIteration.End
                    return null
                }
                seekTerm = next
                readLineInBlock()
                if (next.compareTo(checkNotNull(blockLine).termBytes.term) > 0) {
                    blockIteration = BlockIteration.Seek
                    return null
                }
                seekTerm = null
                numConsecutivelyRejectedTerms = Int.MIN_VALUE
            } else if (readLineInBlock() == null) {
                return null
            }
        }
    }

    protected fun endsWithCommonSuffix(termBytes: ByteArray, termLength: Int): Boolean {
        val suffix = checkNotNull(commonSuffix)
        val offset = termLength - suffix.size
        for (i in suffix.indices) if (termBytes[offset + i] != suffix[i]) return false
        return true
    }

    protected fun nextBlock(): Boolean {
        val startFP: Long
        when (blockIteration) {
            BlockIteration.Next -> startFP = blockInput.filePointer
            BlockIteration.Seek -> {
                val st = checkNotNull(seekTerm)
                startFP = getOrCreateDictionaryBrowser().seekBlock(st)
                if (isBeyondLastTerm(st, startFP)) return false
                blockIteration = BlockIteration.Next
            }
            BlockIteration.End -> return false
        }
        numMatchedBytes = 0
        numConsecutivelyRejectedTerms = 0
        initializeHeader(seekTerm, startFP)
        return blockHeader != null
    }

    override fun seekExact(searchedTerm: BytesRef): Boolean = throw UnsupportedOperationException()

    override fun seekExact(ord: Long): Unit = throw UnsupportedOperationException()

    override fun seekExact(term: BytesRef, state: TermState): Unit = throw UnsupportedOperationException()

    override fun seekCeil(searchedTerm: BytesRef): SeekStatus = throw UnsupportedOperationException()

    /** Computes the next term an automaton could accept, as Lucene's `AutomatonNextTermCalculator`. */
    protected inner class AutomatonNextTermCalculator(compiled: CompiledAutomaton) {
        private var visited: ShortArray? = if (compiled.finite) null else ShortArray(byteRunnable.getSize())
        private var curGen: Short = 0
        private var seek: ByteArray = ByteArray(16)
        private var seekLength: Int = 0
        private var linear: Boolean = false
        private var linearUpperBound: ByteArray = ByteArray(0)
        private var linearUpperBoundLength: Int = 0
        private val transition = Transition()
        private val savedStates = IntsRefBuilder()

        private fun setVisited(state: Int) {
            if (!finite) {
                var v = checkNotNull(visited)
                if (state >= v.size) {
                    v = v.copyOf(maxOf(state + 1, v.size * 3 / 2 + 1))
                    visited = v
                }
                v[state] = curGen
            }
        }

        private fun isVisited(state: Int): Boolean {
            val v = visited
            return !finite && v != null && state < v.size && v[state] == curGen
        }

        /** Whether [term] is below the linear upper bound. */
        public fun isLinearState(term: BytesRef): Boolean =
            linear && compareBytes(term.bytes.copyOfRange(term.offset, term.offset + term.length), term.length, linearUpperBound, linearUpperBoundLength) < 0

        private fun seekByteAt(i: Int): Int = seek[i].toInt() and 0xff

        private fun appendSeek(b: Byte) {
            if (seekLength == seek.size) seek = seek.copyOf(seek.size * 2)
            seek[seekLength++] = b
        }

        /** The next term to seek to after [term], or `null` when no further term can match. */
        public fun nextSeekTerm(term: BytesRef?): BytesRef? {
            if (term == null) {
                if (byteRunnable.isAccept(0)) return BytesRef(seek, 0, seekLength)
            } else {
                if (seek.size < term.length) seek = ByteArray(maxOf(term.length, seek.size * 2))
                term.bytes.copyInto(seek, 0, term.offset, term.offset + term.length)
                seekLength = term.length
            }
            return if (nextString()) BytesRef(seek.copyOf(seekLength), 0, seekLength) else null
        }

        private fun setLinear(position: Int) {
            var state = 0
            var maxInterval = 0xff
            for (i in 0 until position) {
                state = byteRunnable.step(state, seekByteAt(i))
            }
            val numTransitions = transitionAccessor.getNumTransitions(state)
            transitionAccessor.initTransition(state, transition)
            for (i in 0 until numTransitions) {
                transitionAccessor.getNextTransition(transition)
                if (transition.min <= seekByteAt(position) && seekByteAt(position) <= transition.max) {
                    maxInterval = transition.max
                    break
                }
            }
            if (maxInterval != 0xff) maxInterval++
            val length = position + 1
            if (linearUpperBound.size < length) linearUpperBound = ByteArray(length)
            seek.copyInto(linearUpperBound, 0, 0, position)
            linearUpperBound[position] = maxInterval.toByte()
            linearUpperBoundLength = length
            linear = true
        }

        private fun nextString(): Boolean {
            var state: Int
            var pos = 0
            savedStates.grow(seekLength + 1)
            savedStates.setIntAt(0, 0)
            while (true) {
                if (!finite && ++curGen == 0.toShort()) checkNotNull(visited).fill(-1)
                linear = false
                state = savedStates.intAt(pos)
                while (pos < seekLength) {
                    setVisited(state)
                    val nextState = byteRunnable.step(state, seekByteAt(pos))
                    if (nextState == -1) break
                    savedStates.setIntAt(pos + 1, nextState)
                    if (!linear && isVisited(nextState)) setLinear(pos)
                    state = nextState
                    pos++
                }
                if (nextString(state, pos)) {
                    return true
                } else {
                    pos = backtrack(pos)
                    if (pos < 0) return false
                    val newState = byteRunnable.step(savedStates.intAt(pos), seekByteAt(pos))
                    if (newState >= 0 && byteRunnable.isAccept(newState)) return true
                    if (!finite) pos = 0
                }
            }
        }

        private fun nextString(stateIn: Int, position: Int): Boolean {
            var state = stateIn
            var c = 0
            if (position < seekLength) {
                c = seekByteAt(position)
                if (c++ == 0xff) return false
            }
            seekLength = position
            setVisited(state)
            val numTransitions = transitionAccessor.getNumTransitions(state)
            transitionAccessor.initTransition(state, transition)
            for (i in 0 until numTransitions) {
                transitionAccessor.getNextTransition(transition)
                if (transition.max >= c) {
                    val nextChar = maxOf(c, transition.min)
                    appendSeek(nextChar.toByte())
                    state = transition.dest
                    while (!isVisited(state) && !byteRunnable.isAccept(state)) {
                        setVisited(state)
                        transitionAccessor.initTransition(state, transition)
                        transitionAccessor.getNextTransition(transition)
                        state = transition.dest
                        appendSeek(transition.min.toByte())
                        if (!linear && isVisited(state)) setLinear(seekLength - 1)
                    }
                    return true
                }
            }
            return false
        }

        private fun backtrack(positionIn: Int): Int {
            var position = positionIn
            while (position-- > 0) {
                var nextChar = seekByteAt(position)
                if (nextChar++ != 0xff) {
                    seek[position] = nextChar.toByte()
                    seekLength = position + 1
                    return position
                }
            }
            return -1
        }
    }
}
