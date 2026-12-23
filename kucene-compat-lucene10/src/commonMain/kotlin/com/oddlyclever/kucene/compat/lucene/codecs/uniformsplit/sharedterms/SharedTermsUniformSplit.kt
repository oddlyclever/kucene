package com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.sharedterms

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.codecs.BlockTermState
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsReaderBase
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsWriterBase
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockDecoder
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockEncoder
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockHeader
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockLine
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockReader
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockWriter
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.DeltaBaseTermStateSerializer
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.FSTDictionary
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.FieldMetadata
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.IndexDictionary
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.IntersectBlockReader
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.TermBytes
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.UniformSplitPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.UniformSplitTerms
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.UniformSplitTermsReader
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.UniformSplitTermsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.compareTo
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.deepCopy
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.index.BaseTermsEnum
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.MappedMultiFields
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.MultiFields
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.ReaderSlice
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.TermsEnum

// Ported from Apache Lucene 10.6.0 org.apache.lucene.codecs.uniformsplit.sharedterms (Apache License 2.0).
// The `.stustb`/`.stustd` layout is byte-identical to Lucene's and is verified by two-way tests in jvmTest.
// Single-pass shared-terms segment merging (`STMergingTermsEnum` + `STUniformSplitTermsWriter.merge`)
// matches Lucene 10.6 and is verified by two-way merge parity tests in jvmTest.

/** A field's term state within a shared-terms line, like Lucene's `FieldMetadataTermState`. */
public data class FieldMetadataTermState(
    /** The field's metadata. */
    public val fieldMetadata: FieldMetadata,
    /** The term's state in that field. */
    public val state: BlockTermState,
)

/** A shared-terms line: one term and its state in every field it occurs in, like Lucene's `STBlockLine`. */
public open class STBlockLine(termBytes: TermBytes, termStates: List<FieldMetadataTermState>) : BlockLine(termBytes, null as BlockTermState?) {
    protected val termStates: List<FieldMetadataTermState> = ArrayList(termStates)

    init {
        require(termStates.isNotEmpty())
    }

    /** Adds the fields of this line to [collector]. */
    public fun collectFields(collector: MutableCollection<FieldMetadata>) {
        for (t in termStates) collector.add(t.fieldMetadata)
    }

    /** Reads and writes shared-terms lines and their per-field term states. */
    public open class Serializer : BlockLine.Serializer() {
        /** Writes [line]'s term states: one field as a negative id, several as a count and an id list. */
        public open fun writeLineTermStates(termStatesOutput: DataOutput, line: STBlockLine, encoder: DeltaBaseTermStateSerializer) {
            val size = line.termStates.size
            check(size > 0) { "not valid block line with :$size lines." }
            if (size == 1) {
                val only = line.termStates[0]
                val fieldInfo = checkNotNull(only.fieldMetadata.fieldInfo)
                termStatesOutput.writeZInt(-fieldInfo.number)
                encoder.writeTermState(termStatesOutput, fieldInfo, only.state)
                return
            }
            termStatesOutput.writeZInt(size)
            for (t in line.termStates) termStatesOutput.writeVInt(checkNotNull(t.fieldMetadata.fieldInfo).number)
            for (t in line.termStates) encoder.writeTermState(termStatesOutput, checkNotNull(t.fieldMetadata.fieldInfo), t.state)
        }

        /** Reads the term state of [fieldId] from a line, or `null` when the term does not occur in that field. */
        public open fun readTermStateForField(
            fieldId: Int,
            termStatesInput: DataInput,
            termStateSerializer: DeltaBaseTermStateSerializer,
            blockHeader: BlockHeader,
            fieldInfos: FieldInfos,
            reuse: BlockTermState?,
        ): BlockTermState? {
            val numFields = termStatesInput.readZInt()
            if (numFields <= 0) {
                val readFieldId = -numFields
                if (fieldId == readFieldId) {
                    return termStateSerializer.readTermState(
                        blockHeader.baseDocsFP, blockHeader.basePositionsFP, blockHeader.basePayloadsFP,
                        termStatesInput, checkNotNull(fieldInfos.fieldInfo(readFieldId)), reuse,
                    )
                }
                return null
            }
            var isFieldInList = false
            val readFieldIds = IntArray(numFields)
            for (i in 0 until numFields) {
                val readFieldId = termStatesInput.readVInt()
                if (!isFieldInList && readFieldId > fieldId) return null
                isFieldInList = isFieldInList or (readFieldId == fieldId)
                readFieldIds[i] = readFieldId
            }
            if (isFieldInList) {
                for (readFieldId in readFieldIds) {
                    val termState = termStateSerializer.readTermState(
                        blockHeader.baseDocsFP, blockHeader.basePositionsFP, blockHeader.basePayloadsFP,
                        termStatesInput, checkNotNull(fieldInfos.fieldInfo(readFieldId)), reuse,
                    )
                    if (fieldId == readFieldId) return termState
                }
            }
            return null
        }

        /** Reads every field's term state of a line into [fieldTermStatesMap], keyed by field name. */
        public open fun readFieldTermStatesMap(
            termStatesInput: DataInput,
            termStateSerializer: DeltaBaseTermStateSerializer,
            blockHeader: BlockHeader,
            fieldInfos: FieldInfos,
            fieldTermStatesMap: MutableMap<String, BlockTermState>,
        ) {
            fieldTermStatesMap.clear()
            val numFields = termStatesInput.readZInt()
            val ids = if (numFields <= 0) intArrayOf(-numFields) else readFieldIds(termStatesInput, numFields)
            for (fieldId in ids) {
                val fieldInfo = checkNotNull(fieldInfos.fieldInfo(fieldId))
                fieldTermStatesMap[fieldInfo.name] = termStateSerializer.readTermState(
                    blockHeader.baseDocsFP, blockHeader.basePositionsFP, blockHeader.basePayloadsFP, termStatesInput, fieldInfo, null,
                )
            }
        }

        /** Reads [numFields] field ids. */
        public fun readFieldIds(termStatesInput: DataInput, numFields: Int): IntArray = IntArray(numFields) { termStatesInput.readVInt() }
    }
}

/** Writes shared-terms blocks, tracking each block's fields, like Lucene's `STBlockWriter`. */
public open class STBlockWriter(
    blockOutput: IndexOutput,
    targetNumBlockLines: Int,
    deltaNumLines: Int,
    blockEncoder: BlockEncoder?,
) : BlockWriter(blockOutput, targetNumBlockLines, deltaNumLines, blockEncoder) {
    protected val fieldsInBlock: MutableSet<FieldMetadata> = LinkedHashSet()

    /** Adds the line for [term] with its states in each field; does nothing when [termStates] is empty. */
    public open fun addLine(term: BytesRef, termStates: List<FieldMetadataTermState>, dictionaryBuilder: IndexDictionary.Builder) {
        if (termStates.isEmpty()) return
        val mdpLength = TermBytes.computeMdpLength(lastTerm, term)
        blockLines.add(STBlockLine(TermBytes(mdpLength, term), termStates))
        lastTerm = term
        if (blockLines.size >= targetNumBlockLines + deltaNumLines) splitAndWriteBlock(dictionaryBuilder)
    }

    override fun createBlockLineSerializer(): BlockLine.Serializer = STBlockLine.Serializer()

    override fun writeBlockLine(isIncrementalEncodingSeed: Boolean, line: BlockLine, previousLine: BlockLine?) {
        blockLineWriter.writeLine(blockLinesWriteBuffer, line, previousLine, termStatesWriteBuffer.size().toInt(), isIncrementalEncodingSeed)
        (blockLineWriter as STBlockLine.Serializer).writeLineTermStates(termStatesWriteBuffer, line as STBlockLine, termStateSerializer)
        line.collectFields(fieldsInBlock)
    }

    override fun updateFieldMetadata(blockStartFP: Long) {
        for (fm in fieldsInBlock) {
            if (fm.firstBlockStartFP == -1L) fm.firstBlockStartFP = blockStartFP
            fm.lastBlockStartFP = blockStartFP
        }
        fieldsInBlock.clear()
    }
}

/** Enumerates one field's terms in a shared-terms dictionary, like Lucene's `STBlockReader`. */
public open class STBlockReader(
    dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
    blockInput: IndexInput,
    postingsReader: PostingsReaderBase,
    fieldMetadata: FieldMetadata,
    blockDecoder: BlockDecoder?,
    protected val fieldInfos: FieldInfos,
) : BlockReader(dictionaryBrowserSupplier, blockInput, postingsReader, fieldMetadata, blockDecoder) {
    override fun nextBytes(): BytesRef? {
        var next: BytesRef?
        do {
            next = super.nextBytes() ?: return null
        } while (!termOccursInField())
        return next
    }

    private fun termOccursInField(): Boolean = readTermStateIfNotRead() != null

    override fun nextTerm(): BytesRef? {
        val nextTerm = super.nextTerm()
        if (nextTerm != null && super.isBeyondLastTerm(nextTerm, blockStartFP)) return null
        return nextTerm
    }

    override fun seekCeil(searchedTerm: BytesRef): SeekStatus {
        var seekStatus = seekCeilIgnoreField(searchedTerm)
        if (seekStatus != SeekStatus.END && !termOccursInField()) {
            seekStatus = if (nextBytes() == null) SeekStatus.END else SeekStatus.NOT_FOUND
        }
        return seekStatus
    }

    internal fun seekCeilIgnoreField(searchedTerm: BytesRef): SeekStatus = super.seekCeil(searchedTerm)

    override fun seekExact(searchedTerm: BytesRef): Boolean = super.seekExact(searchedTerm) && termOccursInField()

    override fun isBeyondLastTerm(searchedTerm: BytesRef, blockStartFP: Long): Boolean =
        blockStartFP > fieldMetadata.lastBlockStartFP || super.isBeyondLastTerm(searchedTerm, blockStartFP)

    override fun createBlockLineSerializer(): BlockLine.Serializer = STBlockLine.Serializer()

    override fun readTermState(): BlockTermState? {
        val header = checkNotNull(blockHeader)
        termStatesReadBuffer.position = blockFirstLineStart + header.termStatesBaseOffset + checkNotNull(blockLine).termStateRelativeOffset
        val state = (blockLineReader as STBlockLine.Serializer).readTermStateForField(
            fieldInfo.number, termStatesReadBuffer, termStateSerializer, header, fieldInfos, scratchTermState,
        )
        termState = state
        return state
    }
}

/** Intersects one field's shared terms with an automaton, like Lucene's `STIntersectBlockReader`. */
public open class STIntersectBlockReader(
    compiled: CompiledAutomaton,
    startTerm: BytesRef?,
    dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
    blockInput: IndexInput,
    postingsReader: PostingsReaderBase,
    fieldMetadata: FieldMetadata,
    blockDecoder: BlockDecoder?,
    protected val fieldInfos: FieldInfos,
) : IntersectBlockReader(compiled, startTerm, dictionaryBrowserSupplier, blockInput, postingsReader, fieldMetadata, blockDecoder) {
    override fun nextBytes(): BytesRef? {
        var next: BytesRef?
        do {
            next = super.nextBytes() ?: return null
        } while (readTermStateIfNotRead() == null)
        return next
    }

    override fun createBlockLineSerializer(): BlockLine.Serializer = STBlockLine.Serializer()

    override fun readTermState(): BlockTermState? {
        val header = checkNotNull(blockHeader)
        termStatesReadBuffer.position = blockFirstLineStart + header.termStatesBaseOffset + checkNotNull(blockLine).termStateRelativeOffset
        return (blockLineReader as STBlockLine.Serializer).readTermStateForField(
            fieldInfo.number, termStatesReadBuffer, termStateSerializer, header, fieldInfos, scratchTermState,
        )
    }
}

/**
 * Walks every term of a shared-terms dictionary with all of its fields' states, for merging, like
 * Lucene's `STMergingBlockReader`. Seeking is unsupported.
 */
public open class STMergingBlockReader(
    dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
    blockInput: IndexInput,
    postingsReader: PostingsReaderBase,
    fieldMetadata: FieldMetadata,
    blockDecoder: BlockDecoder?,
    fieldInfos: FieldInfos,
) : STBlockReader(dictionaryBrowserSupplier, blockInput, postingsReader, fieldMetadata, blockDecoder, fieldInfos) {
    override fun seekCeil(searchedTerm: BytesRef): SeekStatus = throw UnsupportedOperationException()

    override fun seekExact(searchedTerm: BytesRef): Boolean = throw UnsupportedOperationException()

    override fun seekExact(term: BytesRef, state: TermState): Unit = throw UnsupportedOperationException()

    override fun seekExact(ord: Long): Unit = throw UnsupportedOperationException()

    override fun readTermStateIfNotRead(): BlockTermState? = throw UnsupportedOperationException()

    override fun nextBytes(): BytesRef? = nextTerm()

    /** Postings of [fieldName] for [termState]. */
    public fun postings(fieldName: String, termState: BlockTermState, reuse: PostingsEnum?, flags: Int): PostingsEnum =
        postingsReader.postings(checkNotNull(fieldInfos.fieldInfo(fieldName)), termState, reuse, flags)

    /** Reads the current term's state in every field into [fieldTermStatesMap]. */
    public fun readFieldTermStatesMap(fieldTermStatesMap: MutableMap<String, BlockTermState>) {
        if (termBytesRef() != null) {
            val header = checkNotNull(blockHeader)
            termStatesReadBuffer.position = blockFirstLineStart + header.termStatesBaseOffset + checkNotNull(blockLine).termStateRelativeOffset
            (blockLineReader as STBlockLine.Serializer).readFieldTermStatesMap(termStatesReadBuffer, termStateSerializer, header, fieldInfos, fieldTermStatesMap)
        }
    }
}

/** Builds the metadata spanning several fields that share one dictionary, like Lucene's `UnionFieldMetadataBuilder`. */
public class UnionFieldMetadataBuilder {
    private var dictionaryStartFP = -1L
    private var minStartBlockFP = Long.MAX_VALUE
    private var maxEndBlockFP = Long.MIN_VALUE
    private var maxLastTerm: BytesRef? = null

    /** Adds [fieldMetadata]. */
    public fun addFieldMetadata(fieldMetadata: FieldMetadata): UnionFieldMetadataBuilder {
        dictionaryStartFP = fieldMetadata.dictionaryStartFP
        minStartBlockFP = minOf(minStartBlockFP, fieldMetadata.firstBlockStartFP)
        maxEndBlockFP = maxOf(maxEndBlockFP, fieldMetadata.lastBlockStartFP)
        val last = checkNotNull(fieldMetadata.lastTerm)
        val current = maxLastTerm
        if (current == null || current.compareTo(last) < 0) maxLastTerm = last
        return this
    }

    /** Builds the union metadata; throws [IllegalStateException] when no metadata was added. */
    public fun build(): FieldMetadata {
        val last = maxLastTerm ?: throw IllegalStateException("no field metadata was provided")
        return FieldMetadata(dictionaryStartFP, minStartBlockFP, maxEndBlockFP, last)
    }
}

/** One field's terms in a shared-terms dictionary, like Lucene's `STUniformSplitTerms`. */
public open class STUniformSplitTerms protected constructor(
    blockInput: IndexInput,
    fieldMetadata: FieldMetadata,
    protected val unionFieldMetadata: FieldMetadata,
    postingsReader: PostingsReaderBase,
    blockDecoder: BlockDecoder?,
    protected val fieldInfos: FieldInfos,
    dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
) : UniformSplitTerms(blockInput, fieldMetadata, postingsReader, blockDecoder, dictionaryBrowserSupplier) {
    internal companion object {
        fun create(
            blockInput: IndexInput,
            fieldMetadata: FieldMetadata,
            unionFieldMetadata: FieldMetadata,
            postingsReader: PostingsReaderBase,
            blockDecoder: BlockDecoder?,
            fieldInfos: FieldInfos,
            dictionaryBrowserSupplier: IndexDictionary.BrowserSupplier,
        ): STUniformSplitTerms = STUniformSplitTerms(blockInput, fieldMetadata, unionFieldMetadata, postingsReader, blockDecoder, fieldInfos, dictionaryBrowserSupplier)
    }

    override fun intersect(compiled: CompiledAutomaton, startTerm: BytesRef?): TermsEnum {
        checkIntersectAutomatonType(compiled)
        return STIntersectBlockReader(compiled, startTerm, dictionaryBrowserSupplier, blockInput, postingsReader, fieldMetadata, blockDecoder, fieldInfos)
    }

    override fun iterator(): BlockReader = STBlockReader(dictionaryBrowserSupplier, blockInput, postingsReader, fieldMetadata, blockDecoder, fieldInfos)

    internal fun createMergingBlockReader(): STMergingBlockReader =
        STMergingBlockReader(dictionaryBrowserSupplier, blockInput, postingsReader, unionFieldMetadata, blockDecoder, fieldInfos)
}

/** Reads a shared-terms UniformSplit dictionary, like Lucene's `STUniformSplitTermsReader`. */
public open class STUniformSplitTermsReader(
    postingsReader: PostingsReaderBase,
    state: SegmentReadState,
    blockDecoder: BlockDecoder?,
    dictionaryOnHeap: Boolean,
) : UniformSplitTermsReader(
    postingsReader, state, blockDecoder, dictionaryOnHeap, FieldMetadata.Serializer.INSTANCE,
    STUniformSplitPostingsFormat.NAME, UniformSplitPostingsFormat.VERSION_START, STUniformSplitPostingsFormat.VERSION_CURRENT,
    STUniformSplitPostingsFormat.TERMS_BLOCKS_EXTENSION, STUniformSplitPostingsFormat.TERMS_DICTIONARY_EXTENSION, Unit,
) {
    override fun fillFieldMap(
        postingsReader: PostingsReaderBase,
        state: SegmentReadState,
        blockDecoder: BlockDecoder?,
        dictionaryOnHeap: Boolean,
        dictionaryInput: IndexInput,
        blockInput: IndexInput,
        fieldMetadataCollection: Collection<FieldMetadata>,
        fieldInfos: FieldInfos,
    ) {
        if (fieldMetadataCollection.isEmpty()) return
        val union = createUnionFieldMetadata(fieldMetadataCollection)
        val supplier = createDictionaryBrowserSupplier(state, dictionaryInput, union, blockDecoder, dictionaryOnHeap)
        for (fm in fieldMetadataCollection) {
            fieldToTermsMap[checkNotNull(fm.fieldInfo).name] =
                STUniformSplitTerms.create(blockInput, fm, union, postingsReader, blockDecoder, fieldInfos, supplier)
        }
    }

    protected fun createUnionFieldMetadata(fieldMetadataIterable: Iterable<FieldMetadata>): FieldMetadata {
        val builder = UnionFieldMetadataBuilder()
        for (fm in fieldMetadataIterable) builder.addFieldMetadata(fm)
        return builder.build()
    }
}

/**
 * [MergeState] specialization carrying the per-segment [FieldsProducer] readers required by
 * single-pass shared-terms merges in [STUniformSplitTermsWriter].
 */
public open class FieldsMergeState(
    /** Source segment [FieldsProducer]s aligned index-for-index with [docMaps] and [fieldInfos]. */
    public val fieldsProducers: Array<FieldsProducer>,
    docMaps: Array<DocMap>,
    segmentInfo: SegmentInfo,
    mergeFieldInfos: FieldInfos?,
    fieldInfos: Array<FieldInfos>,
    liveDocs: Array<Bits?>,
    maxDocs: IntArray,
    infoStream: InfoStream = InfoStream.getDefault(),
    needsIndexSort: Boolean = false,
    abortCheck: (() -> Unit)? = null,
) : MergeState(
    docMaps = docMaps,
    segmentInfo = segmentInfo,
    mergeFieldInfos = mergeFieldInfos,
    fieldInfos = fieldInfos,
    liveDocs = liveDocs,
    maxDocs = maxDocs,
    infoStream = infoStream,
    needsIndexSort = needsIndexSort,
    abortCheck = abortCheck,
)

/**
 * Combines [PostingsEnum]s for the same term in a single field across multiple segments during
 * shared-terms segment merging, matching Apache Lucene's
 * `org.apache.lucene.codecs.uniformsplit.sharedterms.STMergingTermsEnum`.
 */
public open class STMergingTermsEnum(
    protected val fieldName: String,
    numSegments: Int,
) : BaseTermsEnum() {
    protected val multiPostingsEnum: MultiSegmentsPostingsEnum = MultiSegmentsPostingsEnum(numSegments, true)
    protected var currentTerm: BytesRef? = null

    /**
     * Resets this enum to [term] and its sorted per-segment [segmentPostings] list (ordered by
     * ascending segment index).
     */
    public open fun reset(
        term: BytesRef,
        segmentPostings: List<STUniformSplitTermsWriter.SegmentPostings>,
    ) {
        this.currentTerm = term
        multiPostingsEnum.reset(segmentPostings)
    }

    override fun next(): String? = throw UnsupportedOperationException()

    override fun seekCeil(term: String): SeekStatus = throw UnsupportedOperationException()

    override fun term(): String = checkNotNull(currentTerm).bytes.decodeToString(
        checkNotNull(currentTerm).offset,
        checkNotNull(currentTerm).offset + checkNotNull(currentTerm).length,
    )

    override fun termBytes(): ByteArray {
        val t = checkNotNull(currentTerm)
        return t.bytes.copyOfRange(t.offset, t.offset + t.length)
    }

    override fun docFreq(): Int = throw UnsupportedOperationException()

    override fun totalTermFreq(): Long = throw UnsupportedOperationException()

    override fun postings(flags: Int): PostingsEnum = postings(null, flags)

    /** Returns a reusable [PostingsEnum] streaming remapped live postings across segments. */
    public open fun postings(@Suppress("UNUSED_PARAMETER") reuse: PostingsEnum?, flags: Int): PostingsEnum {
        multiPostingsEnum.setPostingFlags(flags)
        return multiPostingsEnum
    }

    /**
     * Concatenates per-segment [PostingsEnum] streams in ascending segment order while remapping
     * document IDs through each segment's [MergeState.DocMap], matching Lucene's
     * `STMergingTermsEnum.MultiSegmentsPostingsEnum`.
     */
    public open inner class MultiSegmentsPostingsEnum protected constructor(
        numSegments: Int,
    ) : PostingsEnum() {
        internal constructor(numSegments: Int, @Suppress("UNUSED_PARAMETER") internalMarker: Boolean) : this(numSegments)

        protected val reusablePostingsEnums: Array<PostingsEnum?> = arrayOfNulls(numSegments)
        protected var segmentPostingsList: List<STUniformSplitTermsWriter.SegmentPostings>? = null
        protected var segmentIndex: Int = -1
        protected var postingsEnum: PostingsEnum? = null
        protected var postingsEnumExhausted: Boolean = true
        protected var docMap: MergeState.DocMap? = null
        protected var currentDocId: Int = -1
        protected var postingsFlags: Int = 0

        /** Resets this enum to stream postings across [segmentPostingsList]. */
        public fun reset(segmentPostingsList: List<STUniformSplitTermsWriter.SegmentPostings>) {
            this.segmentPostingsList = segmentPostingsList
            segmentIndex = -1
            postingsEnumExhausted = true
            currentDocId = -1
        }

        internal fun setPostingFlags(flags: Int) {
            this.postingsFlags = flags
        }

        override fun freq(): Int = checkNotNull(postingsEnum).freq()

        override fun nextPosition(): Int = checkNotNull(postingsEnum).nextPosition()

        override fun startOffset(): Int = checkNotNull(postingsEnum).startOffset()

        override fun endOffset(): Int = checkNotNull(postingsEnum).endOffset()

        override fun payload(): ByteArray? = checkNotNull(postingsEnum).payload()

        override fun docID(): Int = currentDocId

        override fun nextDoc(): Int {
            val list = checkNotNull(segmentPostingsList) { "reset not called" }
            while (true) {
                if (postingsEnumExhausted) {
                    if (segmentIndex >= list.size - 1) {
                        currentDocId = NO_MORE_DOCS
                        return NO_MORE_DOCS
                    }
                    segmentIndex++
                    val sp = list[segmentIndex]
                    postingsEnum = acquirePostings(sp)
                    postingsEnumExhausted = false
                    docMap = sp.docMap
                }
                val rawDoc = checkNotNull(postingsEnum).nextDoc()
                if (rawDoc == NO_MORE_DOCS) {
                    postingsEnumExhausted = true
                } else {
                    val mapped = checkNotNull(docMap).get(rawDoc)
                    if (mapped != -1) {
                        currentDocId = mapped
                        return mapped
                    }
                }
            }
        }

        protected open fun acquirePostings(segmentPostings: STUniformSplitTermsWriter.SegmentPostings): PostingsEnum {
            val pe = segmentPostings.getPostings(fieldName, reusablePostingsEnums[segmentPostings.segmentIndex], postingsFlags)
            reusablePostingsEnums[segmentPostings.segmentIndex] = pe
            return pe
        }

        override fun advance(target: Int): Int = throw UnsupportedOperationException()

        override fun cost(): Long = 0L
    }
}

/**
 * Writes a shared-terms UniformSplit dictionary, where a term occurring in several fields is stored
 * once with each field's state, like Lucene's `STUniformSplitTermsWriter`.
 */
public open class STUniformSplitTermsWriter(
    postingsWriter: PostingsWriterBase,
    state: SegmentWriteState,
    targetNumBlockLines: Int = DEFAULT_TARGET_NUM_BLOCK_LINES,
    deltaNumLines: Int = DEFAULT_DELTA_NUM_LINES,
    blockEncoder: BlockEncoder?,
) : UniformSplitTermsWriter(
    postingsWriter, state, targetNumBlockLines, deltaNumLines, blockEncoder, FieldMetadata.Serializer.INSTANCE,
    STUniformSplitPostingsFormat.NAME, STUniformSplitPostingsFormat.VERSION_CURRENT,
    STUniformSplitPostingsFormat.TERMS_BLOCKS_EXTENSION, STUniformSplitPostingsFormat.TERMS_DICTIONARY_EXTENSION,
) {
    /**
     * Per-segment term state, [STMergingBlockReader], and doc-ID remapper for one field/term pair
     * during [merge], matching Lucene's `STUniformSplitTermsWriter.SegmentPostings`.
     */
    public class SegmentPostings(
        public val segmentIndex: Int,
        public val termState: BlockTermState,
        public val mergingBlockReader: STMergingBlockReader,
        public val docMap: MergeState.DocMap,
    ) {
        /** Opens a [PostingsEnum] for [fieldName] and [termState] using [flags]. */
        public fun getPostings(fieldName: String, reuse: PostingsEnum?, flags: Int): PostingsEnum =
            mergingBlockReader.postings(fieldName, termState, reuse, flags)
    }

    private sealed class TermIterator<T>(var term: BytesRef? = null) : Comparable<TermIterator<T>> {
        abstract fun nextTerm(): Boolean

        override fun compareTo(other: TermIterator<T>): Int {
            val cmp = checkNotNull(term).compareTo(checkNotNull(other.term))
            return if (cmp != 0) cmp else compareSecondary(other)
        }

        abstract fun compareSecondary(other: TermIterator<T>): Int
    }

    private open class FieldTerms(
        val fieldMetadata: FieldMetadata,
        val termsEnum: TermsEnum,
    ) : TermIterator<FieldTerms>() {
        override fun nextTerm(): Boolean {
            term = if (termsEnum.next() == null) null else BytesRef(termsEnum.termBytes())
            return term != null
        }

        override fun compareSecondary(other: TermIterator<FieldTerms>): Int =
            checkNotNull(fieldMetadata.fieldInfo).number.compareTo(
                checkNotNull((other as FieldTerms).fieldMetadata.fieldInfo).number,
            )
    }

    private class MergingFieldTerms(
        fieldMetadata: FieldMetadata,
        private val mergingTermsEnum: STMergingTermsEnum,
    ) : FieldTerms(fieldMetadata, mergingTermsEnum) {
        fun resetIterator(term: BytesRef, segmentPostingsList: List<SegmentPostings>) {
            this.term = term
            mergingTermsEnum.reset(term, segmentPostingsList)
        }
    }

    private class SegmentTerms(
        val segmentIndex: Int,
        val mergingBlockReader: STMergingBlockReader,
        val docMap: MergeState.DocMap,
    ) : TermIterator<SegmentTerms>() {
        val fieldTermStatesMap: MutableMap<String, BlockTermState> = LinkedHashMap()

        override fun nextTerm(): Boolean {
            val next = mergingBlockReader.nextBytes()
            if (next == null) {
                term = null
                return false
            }
            term = next.deepCopy()
            mergingBlockReader.readFieldTermStatesMap(fieldTermStatesMap)
            return true
        }

        override fun compareSecondary(other: TermIterator<SegmentTerms>): Int =
            segmentIndex.compareTo((other as SegmentTerms).segmentIndex)
    }

    override fun write(fields: Fields, norms: NormsProducer?) {
        writeSegment { blockWriter, dictionaryBuilder ->
            writeSingleSegment(fields, norms, blockWriter, dictionaryBuilder)
        }
    }

    override fun merge(mergeState: MergeState, norms: NormsProducer?) {
        if (mergeState is FieldsMergeState) {
            merge(mergeState, mergeState.fieldsProducers, norms)
        } else {
            super.merge(mergeState, norms)
        }
    }

    /**
     * Merges multiple segments described by [mergeState] and [fieldsProducers] into this writer.
     *
     * Uses single-pass shared-terms merging when all non-empty segments expose [STUniformSplitTerms]
     * and [MergeState.needsIndexSort] is `false`; otherwise falls back to merging via [write].
     */
    public open fun merge(
        mergeState: MergeState,
        fieldsProducers: Array<FieldsProducer>,
        norms: NormsProducer?,
    ) {
        if (mergeState.needsIndexSort) {
            fallbackMerge(mergeState, fieldsProducers, norms)
            return
        }
        val segmentTermsList = ArrayList<SegmentTerms>(fieldsProducers.size)
        for (segmentIndex in fieldsProducers.indices) {
            val producer = fieldsProducers[segmentIndex]
            for (fieldInfo in mergeState.fieldInfos[segmentIndex]) {
                val terms = producer.terms(fieldInfo.name) ?: continue
                if (terms !is STUniformSplitTerms) {
                    fallbackMerge(mergeState, fieldsProducers, norms)
                    return
                }
                segmentTermsList.add(
                    SegmentTerms(segmentIndex, terms.createMergingBlockReader(), mergeState.docMaps[segmentIndex]),
                )
                break
            }
        }
        writeSegment { blockWriter, dictionaryBuilder ->
            mergeSegments(mergeState, fieldsProducers.size, norms, segmentTermsList, blockWriter, dictionaryBuilder)
        }
    }

    private fun fallbackMerge(
        mergeState: MergeState,
        fieldsProducers: Array<FieldsProducer>,
        norms: NormsProducer?,
    ) {
        var docBase = 0
        val subs = Array<Fields>(fieldsProducers.size) { i -> fieldsProducers[i] }
        val slices = Array(fieldsProducers.size) { i ->
            val max = mergeState.maxDocs[i]
            val slice = ReaderSlice(docBase, max, i)
            docBase += max
            slice
        }
        val mergedFields = MappedMultiFields(mergeState, MultiFields(subs, slices))
        write(mergedFields, norms)
    }

    private inline fun writeSegment(
        body: (STBlockWriter, IndexDictionary.Builder) -> List<FieldMetadata>,
    ) {
        val blockWriter = STBlockWriter(blockOutput, targetNumBlockLines, deltaNumLines, blockEncoder)
        val dictionaryBuilder = FSTDictionary.Builder()
        val fieldMetadataList = body(blockWriter, dictionaryBuilder)
        blockWriter.finishLastBlock(dictionaryBuilder)
        val fieldsOutput = ByteBuffersDataOutput()
        var fieldsNumber = 0
        for (fm in fieldMetadataList) {
            if (fm.numTerms > 0) {
                fieldMetadataWriter.write(fieldsOutput, fm)
                fieldsNumber++
            }
        }
        writeFieldsMetadata(fieldsNumber, fieldsOutput)
        if (fieldsNumber > 0) writeDictionary(dictionaryBuilder)
        CodecUtil.writeFooter(dictionaryOutput)
    }

    private fun writeSingleSegment(
        fields: Fields,
        norms: NormsProducer?,
        blockWriter: STBlockWriter,
        dictionaryBuilder: IndexDictionary.Builder,
    ): List<FieldMetadata> {
        val fieldMetadataList = ArrayList<FieldMetadata>()
        for (name in fields.toList().sorted()) {
            val fieldInfo: FieldInfo = fieldInfos.fieldInfo(name) ?: continue
            val fm = FieldMetadata(fieldInfo, maxDoc)
            fm.dictionaryStartFP = dictionaryOutput.filePointer
            fieldMetadataList.add(fm)
        }
        val queue = ArrayList<FieldTerms>()
        for (fm in fieldMetadataList) {
            val terms = fields.terms(checkNotNull(fm.fieldInfo).name) ?: continue
            val ft = FieldTerms(fm, terms.iterator())
            if (ft.nextTerm()) queue.add(ft)
        }
        val grouped = ArrayList<FieldTerms>(queue.size)
        val termStates = ArrayList<FieldMetadataTermState>(queue.size)
        while (queue.isNotEmpty()) {
            val top = queue.min()
            queue.remove(top)
            val term = checkNotNull(top.term).deepCopy()
            groupByTerm(queue, top, grouped)
            writePostingLines(term, grouped, norms, termStates)
            blockWriter.addLine(term, termStates, dictionaryBuilder)
            for (ft in grouped) if (ft.nextTerm()) queue.add(ft)
        }
        return fieldMetadataList
    }

    private fun mergeSegments(
        mergeState: MergeState,
        numSegments: Int,
        norms: NormsProducer?,
        segmentTermsList: List<SegmentTerms>,
        blockWriter: STBlockWriter,
        dictionaryBuilder: IndexDictionary.Builder,
    ): List<FieldMetadata> {
        val targetFieldInfos = checkNotNull(mergeState.mergeFieldInfos) { "mergeFieldInfos must be set" }
        val targetMaxDoc = mergeState.segmentInfo.maxDoc
        val fieldMetadataList = ArrayList<FieldMetadata>()
        for (fi in targetFieldInfos) {
            val fm = FieldMetadata(fi, targetMaxDoc)
            fm.dictionaryStartFP = dictionaryOutput.filePointer
            fieldMetadataList.add(fm)
        }
        val fieldTermsMap = LinkedHashMap<String, MergingFieldTerms>(fieldMetadataList.size)
        for (fm in fieldMetadataList) {
            val fi = checkNotNull(fm.fieldInfo)
            fieldTermsMap[fi.name] = MergingFieldTerms(fm, STMergingTermsEnum(fi.name, numSegments))
        }
        val segmentTermsQueue = ArrayList<SegmentTerms>(segmentTermsList.size)
        for (st in segmentTermsList) {
            if (st.nextTerm()) segmentTermsQueue.add(st)
        }
        val groupedSegmentTerms = ArrayList<SegmentTerms>(segmentTermsQueue.size)
        val fieldPostingsMap = LinkedHashMap<String, ArrayList<SegmentPostings>>()
        val groupedFieldTerms = ArrayList<MergingFieldTerms>(fieldMetadataList.size)
        val termStates = ArrayList<FieldMetadataTermState>(fieldMetadataList.size)

        while (segmentTermsQueue.isNotEmpty()) {
            val top = segmentTermsQueue.min()
            segmentTermsQueue.remove(top)
            val term = checkNotNull(top.term).deepCopy()
            groupByTerm(segmentTermsQueue, top, groupedSegmentTerms)

            fieldPostingsMap.clear()
            for (st in groupedSegmentTerms) {
                for ((fieldName, state) in st.fieldTermStatesMap) {
                    fieldPostingsMap
                        .getOrPut(fieldName) { ArrayList(groupedSegmentTerms.size) }
                        .add(SegmentPostings(st.segmentIndex, state, st.mergingBlockReader, st.docMap))
                }
            }

            groupedFieldTerms.clear()
            for ((fieldName, segmentPostingsList) in fieldPostingsMap) {
                val fieldTerms = fieldTermsMap[fieldName] ?: continue
                fieldTerms.resetIterator(term, segmentPostingsList)
                groupedFieldTerms.add(fieldTerms)
            }
            groupedFieldTerms.sortBy { checkNotNull(it.fieldMetadata.fieldInfo).number }

            writePostingLines(term, groupedFieldTerms, norms, termStates)
            blockWriter.addLine(term, termStates, dictionaryBuilder)
            for (st in groupedSegmentTerms) if (st.nextTerm()) segmentTermsQueue.add(st)
        }
        return fieldMetadataList
    }

    private fun <T : TermIterator<T>> groupByTerm(
        queue: MutableList<T>,
        top: T,
        grouped: MutableList<T>,
    ) {
        grouped.clear()
        grouped.add(top)
        val topTerm = checkNotNull(top.term)
        while (queue.isNotEmpty()) {
            val next = queue.min()
            if (topTerm.compareTo(checkNotNull(next.term)) != 0) break
            grouped.add(next)
            queue.remove(next)
        }
    }

    private fun writePostingLines(
        term: BytesRef,
        grouped: List<FieldTerms>,
        norms: NormsProducer?,
        termStates: MutableList<FieldMetadataTermState>,
    ) {
        val termBytes = term.bytes.copyOfRange(term.offset, term.offset + term.length)
        termStates.clear()
        for (ft in grouped) {
            postingsWriter.setField(checkNotNull(ft.fieldMetadata.fieldInfo))
            val blockTermState = writePostingLine(termBytes, ft.termsEnum, ft.fieldMetadata, norms)
            if (blockTermState != null) {
                ft.fieldMetadata.lastTerm = term
                termStates.add(FieldMetadataTermState(ft.fieldMetadata, blockTermState))
            }
        }
    }
}

/**
 * The shared-terms UniformSplit postings format (`"SharedTermsUniformSplit"`), which stores a term
 * shared by several fields once, like Lucene's `STUniformSplitPostingsFormat`.
 */
public open class STUniformSplitPostingsFormat(
    targetNumBlockLines: Int = UniformSplitTermsWriter.DEFAULT_TARGET_NUM_BLOCK_LINES,
    deltaNumLines: Int = UniformSplitTermsWriter.DEFAULT_DELTA_NUM_LINES,
    blockEncoder: BlockEncoder? = null,
    blockDecoder: BlockDecoder? = null,
    dictionaryOnHeap: Boolean = false,
) : UniformSplitPostingsFormat(NAME, targetNumBlockLines, deltaNumLines, blockEncoder, blockDecoder, dictionaryOnHeap) {
    override fun createUniformSplitTermsWriter(
        postingsWriter: PostingsWriterBase,
        state: SegmentWriteState,
        targetNumBlockLines: Int,
        deltaNumLines: Int,
        blockEncoder: BlockEncoder?,
    ): FieldsConsumer = STUniformSplitTermsWriter(postingsWriter, state, targetNumBlockLines, deltaNumLines, blockEncoder)

    override fun createUniformSplitTermsReader(
        postingsReader: PostingsReaderBase,
        state: SegmentReadState,
        blockDecoder: BlockDecoder?,
    ): FieldsProducer = STUniformSplitTermsReader(postingsReader, state, blockDecoder, dictionaryOnHeap)

    public companion object {
        /** Extension of the FST dictionary file. */
        public const val TERMS_DICTIONARY_EXTENSION: String = "stustd"

        /** Extension of the terms blocks file. */
        public const val TERMS_BLOCKS_EXTENSION: String = "stustb"

        /** Current wire format version. */
        public const val VERSION_CURRENT: Int = UniformSplitPostingsFormat.VERSION_CURRENT

        /** The format's SPI name. */
        public const val NAME: String = "SharedTermsUniformSplit"
    }
}
