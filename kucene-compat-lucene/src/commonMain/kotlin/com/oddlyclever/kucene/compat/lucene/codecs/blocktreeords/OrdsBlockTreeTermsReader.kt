package com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.codecs.BlockTermState
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsReaderBase
import com.oddlyclever.kucene.compat.lucene.fst.BytesReader
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.automaton.ByteRunnable
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.Transition
import com.oddlyclever.kucene.store.automaton.TransitionAccessor
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.TermState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum

/**
 * Ordinal-indexed block-tree terms dictionary reader decoding `.tio` term blocks and `.tipo` FST
 * indices, matching Apache Lucene's
 * `org.apache.lucene.codecs.blocktreeords.OrdsBlockTreeTermsReader`.
 */
public class OrdsBlockTreeTermsReader(
    internal val postingsReader: PostingsReaderBase,
    state: SegmentReadState,
) : FieldsProducer() {
    internal val inStream: IndexInput
    private val fields = LinkedHashMap<String, OrdsFieldReader>()
    private val fieldNamesSorted: List<String>

    init {
        val termsFile = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            OrdsBlockTreeTermsWriter.TERMS_EXTENSION,
        )
        inStream = state.directory.openInput(termsFile, state.context)
        var indexIn: IndexInput? = null
        try {
            val version = CodecUtil.checkIndexHeader(
                inStream,
                OrdsBlockTreeTermsWriter.TERMS_CODEC_NAME,
                OrdsBlockTreeTermsWriter.VERSION_START,
                OrdsBlockTreeTermsWriter.VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            val indexFile = IndexFileNames.segmentFileName(
                state.segmentInfo.name,
                state.segmentSuffix,
                OrdsBlockTreeTermsWriter.TERMS_INDEX_EXTENSION,
            )
            indexIn = state.directory.openInput(indexFile, state.context)
            val indexVersion = CodecUtil.checkIndexHeader(
                indexIn,
                OrdsBlockTreeTermsWriter.TERMS_INDEX_CODEC_NAME,
                OrdsBlockTreeTermsWriter.VERSION_START,
                OrdsBlockTreeTermsWriter.VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            if (indexVersion != version) {
                throw CorruptIndexException("mixmatched version files: $inStream=$version, $indexIn=$indexVersion")
            }

            CodecUtil.checksumEntireFile(indexIn)
            postingsReader.init(inStream, state)
            CodecUtil.retrieveChecksum(inStream)

            seekDir(inStream)
            seekDir(indexIn)

            val numFields = inStream.readVInt()
            if (numFields < 0) {
                throw CorruptIndexException("invalid numFields: $numFields")
            }

            val unsorted = ArrayList<Pair<String, OrdsFieldReader>>(numFields)
            for (i in 0 until numFields) {
                val fieldNumber = inStream.readVInt()
                val numTerms = inStream.readVLong()
                if (numTerms <= 0L || numTerms > Int.MAX_VALUE.toLong()) {
                    throw CorruptIndexException("invalid numTerms: $numTerms")
                }
                val numBytes = inStream.readVInt()
                val codeBytes = ByteArray(numBytes)
                if (numBytes > 0) {
                    inStream.readBytes(codeBytes, 0, numBytes)
                }
                val rootCode = OrdsBlockTreeTermsWriter.FST_OUTPUTS.newOutput(
                    BytesRef(codeBytes),
                    0L,
                    numTerms,
                )
                val fieldInfo = state.fieldInfos.fieldInfo(fieldNumber)
                    ?: throw CorruptIndexException("invalid field number: $fieldNumber")
                val sumTotalTermFreq = inStream.readVLong()
                val sumDocFreq = if (fieldInfo.indexOptions == IndexOptions.DOCS) {
                    sumTotalTermFreq
                } else {
                    inStream.readVLong()
                }
                val docCount = inStream.readVInt()
                val minTerm = readBytesRef(inStream)
                val maxTerm = readBytesRef(inStream)
                if (docCount < 0 || docCount > state.segmentInfo.maxDoc) {
                    throw CorruptIndexException("invalid docCount: $docCount maxDoc: ${state.segmentInfo.maxDoc}")
                }
                if (sumDocFreq < docCount.toLong()) {
                    throw CorruptIndexException("invalid sumDocFreq: $sumDocFreq docCount: $docCount")
                }
                if (sumTotalTermFreq < sumDocFreq) {
                    throw CorruptIndexException("invalid sumTotalTermFreq: $sumTotalTermFreq sumDocFreq: $sumDocFreq")
                }
                val indexStartFP = indexIn.readVLong()
                val reader = OrdsFieldReader(
                    parent = this,
                    fieldInfo = fieldInfo,
                    numTerms = numTerms,
                    rootCode = rootCode,
                    sumTotalTermFreqValue = sumTotalTermFreq,
                    sumDocFreqValue = sumDocFreq,
                    docCountValue = docCount,
                    indexStartFP = indexStartFP,
                    indexIn = indexIn,
                    minTerm = minTerm,
                    maxTerm = maxTerm,
                )
                unsorted.add(fieldInfo.name to reader)
            }
            unsorted.sortBy { it.first }
            for ((name, reader) in unsorted) {
                if (fields.containsKey(name)) {
                    throw CorruptIndexException("duplicate field: $name")
                }
                fields[name] = reader
            }
            fieldNamesSorted = unsorted.map { it.first }
            indexIn.close()
            indexIn = null
        } catch (t: Throwable) {
            runCatching { indexIn?.close() }
            runCatching { close() }
            throw t
        }
    }

    private fun readBytesRef(input: IndexInput): BytesRef {
        val len = input.readVInt()
        if (len == 0) return BytesRef.EMPTY
        val bytes = ByteArray(len)
        input.readBytes(bytes, 0, len)
        return BytesRef(bytes)
    }

    private fun seekDir(input: IndexInput) {
        input.seek(input.length - CodecUtil.FOOTER_LENGTH - 8L)
        val dirOffset = input.readLong()
        input.seek(dirOffset)
    }

    override fun iterator(): Iterator<String> = fieldNamesSorted.iterator()

    override fun terms(field: String): Terms? = fields[field]

    override fun size(): Int = fields.size

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(inStream)
        postingsReader.checkIntegrity()
    }

    override fun close() {
        try {
            inStream.use {
                postingsReader.close()
            }
        } finally {
            fields.clear()
        }
    }

    override fun toString(): String = "OrdsBlockTreeTermsReader(fields=${fields.size},delegate=$postingsReader)"
}

internal class OrdsFieldReader(
    val parent: OrdsBlockTreeTermsReader,
    val fieldInfo: FieldInfo,
    val numTerms: Long,
    val rootCode: FSTOrdsOutputs.Output,
    private val sumTotalTermFreqValue: Long,
    private val sumDocFreqValue: Long,
    private val docCountValue: Int,
    val indexStartFP: Long,
    indexIn: IndexInput?,
    val minTerm: BytesRef?,
    val maxTerm: BytesRef?,
) : Terms() {
    val rootBlockFP: Long =
        ByteArrayDataInput(rootCode.bytes.bytes, rootCode.bytes.offset, rootCode.bytes.length)
            .readVLong() ushr OrdsBlockTreeTermsWriter.OUTPUT_FLAGS_NUM_BITS

    val index: Fst<FSTOrdsOutputs.Output>? = if (indexIn != null) {
        val clone = indexIn.clone()
        clone.seek(indexStartFP)
        Fst.read(clone, clone, OrdsBlockTreeTermsWriter.FST_OUTPUTS)
    } else {
        null
    }

    override fun getMin(): ByteArray? = minTerm?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }

    override fun getMax(): ByteArray? = maxTerm?.let { it.bytes.copyOfRange(it.offset, it.offset + it.length) }

    fun getSumDocFreq(): Long = sumDocFreqValue

    override fun hasFreqs(): Boolean = fieldInfo.indexOptions != IndexOptions.NONE && fieldInfo.indexOptions != IndexOptions.DOCS

    override fun hasPositions(): Boolean =
        fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS ||
            fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

    override fun hasOffsets(): Boolean =
        fieldInfo.indexOptions == IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS

    override fun hasPayloads(): Boolean = fieldInfo.storePayloads

    override fun iterator(): OrdsSegmentTermsEnum = OrdsSegmentTermsEnum(this)

    override fun size(): Long = numTerms

    override fun sumTotalTermFreq(): Long = sumTotalTermFreqValue

    override fun docCount(): Int = docCountValue

    override fun intersect(compiled: CompiledAutomaton, startTerm: String?): TermsEnum =

        intersect(compiled, startTerm?.let { BytesRef.fromUtf8(it) })


    fun intersect(compiled: CompiledAutomaton, startTerm: BytesRef?): TermsEnum {
        require(compiled.type == CompiledAutomaton.AUTOMATON_TYPE.NORMAL) {
            "please use CompiledAutomaton.getTermsEnum instead"
        }
        return OrdsIntersectTermsEnum(this, compiled, startTerm)
    }

    override fun toString(): String =
        "OrdsBlockTreeTerms(terms=$numTerms,postings=$sumDocFreqValue,positions=$sumTotalTermFreqValue,docs=$docCountValue)"
}

/**
 * Ordinal-capable [TermsEnum] traversing `.tio`/`.tipo` blocks in sorted order and seeking by
 * term bytes, [TermState], or zero-based term ordinal, matching Apache Lucene's
 * `org.apache.lucene.codecs.blocktreeords.OrdsSegmentTermsEnum`.
 */
public class OrdsSegmentTermsEnum internal constructor(
    internal val fr: OrdsFieldReader,
) : TermsEnum() {
    internal var inStream: IndexInput? = null
    private var stack: Array<OrdsSegmentTermsEnumFrame?> = emptyArray()
    private val staticFrame: OrdsSegmentTermsEnumFrame = OrdsSegmentTermsEnumFrame(this, -1)
    internal var currentFrame: OrdsSegmentTermsEnumFrame = staticFrame
    internal var termExists: Boolean = false
    private var targetBeforeCurrentLength: Int = 0
    private val scratchReader = ByteArrayDataInput()
    private var validIndexPrefix: Int = 0
    private var eof: Boolean = false
    internal val termBuilder: BytesRefBuilder = BytesRefBuilder()
    private val fstReader: BytesReader? = fr.index?.getBytesReader()
    private var arcs: Array<Fst.Arc<FSTOrdsOutputs.Output>> = Array(1) { Fst.Arc() }
    internal var positioned: Boolean = false
    private val seekOrdArc: Fst.Arc<FSTOrdsOutputs.Output> = Fst.Arc()

    init {
        if (fr.index != null) {
            fr.index.getFirstArc(arcs[0])
        }
    }

    internal fun initIndexInput(): IndexInput {
        val cur = inStream
        if (cur != null) return cur
        val opened = fr.parent.inStream.clone()
        inStream = opened
        return opened
    }

    private fun getFrame(ord: Int): OrdsSegmentTermsEnumFrame {
        if (ord >= stack.size) {
            val nextSize = maxOf(ord + 1, (stack.size * 3 + 1) ushr 1)
            val next = stack.copyOf(nextSize)
            for (stackOrd in stack.size until nextSize) {
                next[stackOrd] = OrdsSegmentTermsEnumFrame(this, stackOrd)
            }
            stack = next
        }
        return stack[ord]!!
    }

    private fun getArc(ord: Int): Fst.Arc<FSTOrdsOutputs.Output> {
        if (ord >= arcs.size) {
            val nextSize = maxOf(ord + 1, (arcs.size * 3 + 1) ushr 1)
            arcs = Array(nextSize) { i -> if (i < arcs.size) arcs[i] else Fst.Arc() }
        }
        return arcs[ord]
    }

    internal fun pushFrame(
        arc: Fst.Arc<FSTOrdsOutputs.Output>?,
        frameData: FSTOrdsOutputs.Output,
        length: Int,
    ): OrdsSegmentTermsEnumFrame {
        scratchReader.reset(frameData.bytes.bytes, frameData.bytes.offset, frameData.bytes.length)
        val code = scratchReader.readVLong()
        val fpSeek = code ushr OrdsBlockTreeTermsWriter.OUTPUT_FLAGS_NUM_BITS
        val f = getFrame(1 + currentFrame.ord)
        f.hasTerms = (code and OrdsBlockTreeTermsWriter.OUTPUT_FLAG_HAS_TERMS.toLong()) != 0L
        f.hasTermsOrig = f.hasTerms
        f.isFloor = (code and OrdsBlockTreeTermsWriter.OUTPUT_FLAG_IS_FLOOR.toLong()) != 0L
        if (f.isFloor) {
            f.termOrdOrig = frameData.startOrd
            f.setFloorData(scratchReader, frameData.bytes)
        }
        pushFrame(arc, fpSeek, length, frameData.startOrd)
        return f
    }

    internal fun pushFrame(
        arc: Fst.Arc<FSTOrdsOutputs.Output>?,
        fp: Long,
        length: Int,
        termOrd: Long,
    ): OrdsSegmentTermsEnumFrame {
        val f = getFrame(1 + currentFrame.ord)
        f.arc = arc
        if (f.fpOrig == fp && f.nextEnt != -1) {
            if (f.prefixLength > targetBeforeCurrentLength) {
                f.rewind()
            }
        } else {
            f.nextEnt = -1
            f.prefixLength = length
            f.state.termBlockOrd = 0
            f.termOrdOrig = termOrd
            f.termOrd = termOrd
            f.fpOrig = fp
            f.fp = fp
            f.lastSubFP = -1L
        }
        return f
    }

    override fun seekExact(term: String): Boolean = seekExact(BytesRef.fromUtf8(term))

    /** Seeks to exact term bytes [target], returning `true` if found. */
    public fun seekExact(target: BytesRef): Boolean {
        val index = fr.index ?: throw IllegalStateException("terms index was not loaded")
        val reader = requireNotNull(fstReader)
        termBuilder.grow(1 + target.length)
        eof = false

        var arc: Fst.Arc<FSTOrdsOutputs.Output>
        var targetUpto: Int
        var output: FSTOrdsOutputs.Output
        targetBeforeCurrentLength = currentFrame.ord

        if (positioned && currentFrame !== staticFrame) {
            arc = arcs[0]
            output = arc.output ?: OrdsBlockTreeTermsWriter.NO_OUTPUT
            targetUpto = 0
            var lastFrame = stack[0]!!
            val targetLimit = minOf(target.length, validIndexPrefix)
            var cmp = 0
            while (targetUpto < targetLimit) {
                cmp = (termBuilder.byteAt(targetUpto).toInt() and 0xFF) -
                    (target.bytes[target.offset + targetUpto].toInt() and 0xFF)
                if (cmp != 0) break
                arc = arcs[1 + targetUpto]
                val arcOut = arc.output
                if (arcOut != null && arcOut !== OrdsBlockTreeTermsWriter.NO_OUTPUT) {
                    output = OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(output, arcOut)
                }
                if (arc.isFinal) {
                    lastFrame = stack[1 + lastFrame.ord]!!
                }
                targetUpto++
            }
            if (cmp == 0) {
                cmp = compareUnsignedSlices(
                    termBuilder.bytes(),
                    targetUpto,
                    termBuilder.length(),
                    target.bytes,
                    target.offset + targetUpto,
                    target.offset + target.length,
                )
            }
            if (cmp < 0) {
                currentFrame = lastFrame
            } else if (cmp > 0) {
                targetBeforeCurrentLength = lastFrame.ord
                currentFrame = lastFrame
                currentFrame.rewind()
            } else if (termExists) {
                return true
            }
        } else {
            targetBeforeCurrentLength = -1
            arc = index.getFirstArc(arcs[0])
            output = arc.output ?: OrdsBlockTreeTermsWriter.NO_OUTPUT
            currentFrame = staticFrame
            targetUpto = 0
            currentFrame = pushFrame(
                arc,
                OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                    output,
                    arc.nextFinalOutput ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
                ),
                0,
            )
        }

        positioned = true

        while (targetUpto < target.length) {
            val targetLabel = target.bytes[target.offset + targetUpto].toInt() and 0xFF
            val nextArc = index.findTargetArc(targetLabel, arc, getArc(1 + targetUpto), reader)
            if (nextArc == null) {
                validIndexPrefix = currentFrame.prefixLength
                currentFrame.scanToFloorFrame(target)
                if (!currentFrame.hasTerms) {
                    termExists = false
                    termBuilder.setByteAt(targetUpto, targetLabel.toByte())
                    termBuilder.setLength(1 + targetUpto)
                    return false
                }
                currentFrame.loadBlock()
                return currentFrame.scanToTerm(target, exactOnly = true) == SeekStatus.FOUND
            } else {
                arc = nextArc
                termBuilder.setByteAt(targetUpto, targetLabel.toByte())
                val arcOut = arc.output
                if (arcOut != null && arcOut !== OrdsBlockTreeTermsWriter.NO_OUTPUT) {
                    output = OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(output, arcOut)
                }
                targetUpto++
                if (arc.isFinal) {
                    currentFrame = pushFrame(
                        arc,
                        OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                            output,
                            arc.nextFinalOutput ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
                        ),
                        targetUpto,
                    )
                }
            }
        }

        validIndexPrefix = currentFrame.prefixLength
        currentFrame.scanToFloorFrame(target)
        if (!currentFrame.hasTerms) {
            termExists = false
            termBuilder.setLength(targetUpto)
            return false
        }
        currentFrame.loadBlock()
        return currentFrame.scanToTerm(target, exactOnly = true) == SeekStatus.FOUND
    }

    override fun seekCeil(term: String): SeekStatus = seekCeil(BytesRef.fromUtf8(term))

    /** Seeks to exact term [target] or the nearest greater term, returning [SeekStatus]. */
    public fun seekCeil(target: BytesRef): SeekStatus {
        val index = fr.index ?: throw IllegalStateException("terms index was not loaded")
        val reader = requireNotNull(fstReader)
        termBuilder.grow(1 + target.length)
        eof = false

        var arc: Fst.Arc<FSTOrdsOutputs.Output>
        var targetUpto: Int
        var output: FSTOrdsOutputs.Output
        targetBeforeCurrentLength = currentFrame.ord

        if (positioned && currentFrame !== staticFrame) {
            arc = arcs[0]
            output = arc.output ?: OrdsBlockTreeTermsWriter.NO_OUTPUT
            targetUpto = 0
            var lastFrame = stack[0]!!
            val targetLimit = minOf(target.length, validIndexPrefix)
            var cmp = 0
            while (targetUpto < targetLimit) {
                cmp = (termBuilder.byteAt(targetUpto).toInt() and 0xFF) -
                    (target.bytes[target.offset + targetUpto].toInt() and 0xFF)
                if (cmp != 0) break
                arc = arcs[1 + targetUpto]
                val arcOut = arc.output
                if (arcOut != null && arcOut !== OrdsBlockTreeTermsWriter.NO_OUTPUT) {
                    output = OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(output, arcOut)
                }
                if (arc.isFinal) {
                    lastFrame = stack[1 + lastFrame.ord]!!
                }
                targetUpto++
            }
            if (cmp == 0) {
                cmp = compareUnsignedSlices(
                    termBuilder.bytes(),
                    targetUpto,
                    termBuilder.length(),
                    target.bytes,
                    target.offset + targetUpto,
                    target.offset + target.length,
                )
            }
            if (cmp < 0) {
                currentFrame = lastFrame
            } else if (cmp > 0) {
                targetBeforeCurrentLength = 0
                currentFrame = lastFrame
                currentFrame.rewind()
            } else if (termExists) {
                return SeekStatus.FOUND
            }
        } else {
            targetBeforeCurrentLength = -1
            arc = index.getFirstArc(arcs[0])
            output = arc.output ?: OrdsBlockTreeTermsWriter.NO_OUTPUT
            currentFrame = staticFrame
            targetUpto = 0
            currentFrame = pushFrame(
                arc,
                OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                    output,
                    arc.nextFinalOutput ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
                ),
                0,
            )
        }

        positioned = true

        while (targetUpto < target.length) {
            val targetLabel = target.bytes[target.offset + targetUpto].toInt() and 0xFF
            val nextArc = index.findTargetArc(targetLabel, arc, getArc(1 + targetUpto), reader)
            if (nextArc == null) {
                validIndexPrefix = currentFrame.prefixLength
                currentFrame.scanToFloorFrame(target)
                currentFrame.loadBlock()
                val result = currentFrame.scanToTerm(target, exactOnly = false)
                return if (result == SeekStatus.END) {
                    termBuilder.copyBytes(target)
                    termExists = false
                    if (nextBytes() != null) SeekStatus.NOT_FOUND else SeekStatus.END
                } else {
                    result
                }
            } else {
                termBuilder.setByteAt(targetUpto, targetLabel.toByte())
                arc = nextArc
                val arcOut = arc.output
                if (arcOut != null && arcOut !== OrdsBlockTreeTermsWriter.NO_OUTPUT) {
                    output = OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(output, arcOut)
                }
                targetUpto++
                if (arc.isFinal) {
                    currentFrame = pushFrame(
                        arc,
                        OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                            output,
                            arc.nextFinalOutput ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
                        ),
                        targetUpto,
                    )
                }
            }
        }

        validIndexPrefix = currentFrame.prefixLength
        currentFrame.scanToFloorFrame(target)
        currentFrame.loadBlock()
        val result = currentFrame.scanToTerm(target, exactOnly = false)
        return if (result == SeekStatus.END) {
            termBuilder.copyBytes(target)
            termExists = false
            if (nextBytes() != null) SeekStatus.NOT_FOUND else SeekStatus.END
        } else {
            result
        }
    }

    override fun next(): String? = nextBytes()?.utf8ToString()

    /** Advances to the next term and returns a view of its bytes, or `null` at EOF. */
    public fun nextBytes(): BytesRef? {
        if (inStream == null) {
            val arc = fr.index?.getFirstArc(arcs[0])
            currentFrame = pushFrame(arc, fr.rootCode, 0)
            currentFrame.loadBlock()
            positioned = true
        }
        targetBeforeCurrentLength = currentFrame.ord

        if (currentFrame === staticFrame || !positioned) {
            val result = seekExact(termBuilder.get())
            check(result) { "Expected cached term to exist" }
        }

        while (currentFrame.nextEnt == currentFrame.entCount) {
            if (!currentFrame.isLastInFloor) {
                currentFrame.loadNextFloorBlock()
            } else {
                if (currentFrame.ord == 0) {
                    eof = true
                    termBuilder.setLength(0)
                    validIndexPrefix = 0
                    currentFrame.rewind()
                    termExists = false
                    positioned = false
                    return null
                }
                val lastFP = currentFrame.fpOrig
                currentFrame = stack[currentFrame.ord - 1]!!
                if (currentFrame.nextEnt == -1 || currentFrame.lastSubFP != lastFP) {
                    currentFrame.scanToFloorFrame(termBuilder.get())
                    currentFrame.loadBlock()
                    currentFrame.scanToSubBlock(lastFP)
                }
                validIndexPrefix = minOf(validIndexPrefix, currentFrame.prefixLength)
            }
        }

        while (true) {
            val prevTermOrd = currentFrame.termOrd
            if (currentFrame.next()) {
                currentFrame = pushFrame(null, currentFrame.lastSubFP, termBuilder.length(), prevTermOrd)
                currentFrame.isFloor = false
                currentFrame.loadBlock()
            } else {
                positioned = true
                return termBuilder.get()
            }
        }
    }

    override fun term(): String = termBuilder.get().utf8ToString()

    override fun termBytes(): ByteArray = termBuilder.get().toByteArray()

    /** Returns a view over the current term bytes without allocating. */
    public fun termBytesRef(): BytesRef = termBuilder.get()

    /** Returns the zero-based ordinal of the current term. */
    public override fun ord(): Long {
        check(!eof && currentFrame.termOrd > 0L) { "Enum not positioned on a valid term" }
        return currentFrame.termOrd - 1L
    }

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
        return fr.parent.postingsReader.postings(fr.fieldInfo, currentFrame.state, null, flags)
    }

    /** Returns a [PostingsEnum] over documents matching the current term, reusing [reuse] if compatible. */
    public fun postings(reuse: PostingsEnum?, flags: Int): PostingsEnum {
        currentFrame.decodeMetaData()
        return fr.parent.postingsReader.postings(fr.fieldInfo, currentFrame.state, reuse, flags)
    }

    override fun impacts(flags: Int): ImpactsEnum {
        currentFrame.decodeMetaData()
        return fr.parent.postingsReader.impacts(fr.fieldInfo, currentFrame.state, flags)
    }

    /** Positions directly at a previously captured [TermState] without immediate index seeking. */
    public fun seekExact(target: BytesRef, otherState: TermState) {
        eof = false
        val currentRef = termBuilder.get()
        if (currentRef != target || !termExists) {
            val blockState = otherState as BlockTermState
            currentFrame = staticFrame
            currentFrame.state.copyFrom(blockState)
            termBuilder.copyBytes(target)
            currentFrame.metaDataUpto = currentFrame.getTermBlockOrd()
            currentFrame.termOrd = blockState.ord + 1L
            validIndexPrefix = 0
        }
        positioned = true
    }

    /** Captures a reusable [TermState] (with ordinal) for the current term. */
    public override fun termState(): TermState {
        currentFrame.decodeMetaData()
        val ts = currentFrame.state.clone()
        ts.ord = currentFrame.termOrd - 1L
        return ts
    }

    /** Seeks directly to the term at zero-based ordinal [targetOrd]. */
    public override fun seekExact(targetOrd: Long) {
        if (targetOrd < 0L || targetOrd >= fr.numTerms) {
            throw IllegalArgumentException(
                "targetOrd out of bounds (got: $targetOrd, numTerms=${fr.numTerms})",
            )
        }
        eof = false

        val io = getByOutput(targetOrd)
        termBuilder.grow(io.input.length)
        termBuilder.clear()
        for (i in 0 until io.input.length) {
            termBuilder.append(io.input.ints[io.input.offset + i].toByte())
        }
        currentFrame = if (io.input.length == 0) staticFrame else getFrame(io.input.length - 1)
        val arc = getArc(io.input.length)
        targetBeforeCurrentLength = Int.MAX_VALUE
        currentFrame = pushFrame(arc, io.output, io.input.length)
        if (currentFrame.termOrd > targetOrd) {
            currentFrame.rewind()
        }
        currentFrame.scanToFloorFrame(targetOrd)
        currentFrame.loadBlock()
        while (currentFrame.termOrd <= targetOrd) {
            currentFrame.next()
        }
        validIndexPrefix = 0
        positioned = false
    }

    override fun toString(): String = "OrdsSegmentTermsEnum(seg=${fr.parent})"

    private class InputOutput(
        val input: IntsRef,
        val output: FSTOrdsOutputs.Output,
    )

    private fun getByOutput(targetOrd: Long): InputOutput {
        val index = fr.index ?: throw IllegalStateException("terms index was not loaded")
        val reader = requireNotNull(fstReader)
        val result = IntsRefBuilder()
        index.getFirstArc(seekOrdArc)
        var output = seekOrdArc.output ?: OrdsBlockTreeTermsWriter.NO_OUTPUT
        var upto = 0
        var bestUpto = 0
        var bestOutput: FSTOrdsOutputs.Output? = null

        while (true) {
            if (seekOrdArc.isFinal) {
                val finalOut = OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                    output,
                    seekOrdArc.nextFinalOutput ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
                )
                if (targetOrd >= finalOut.startOrd && targetOrd <= Long.MAX_VALUE - finalOut.endOrd) {
                    bestOutput = finalOut
                    bestUpto = upto
                }
            }

            if (Fst.targetHasArcs(seekOrdArc)) {
                result.grow(1 + upto)
                index.readFirstRealTargetArc(seekOrdArc.target, seekOrdArc, reader)
                if (seekOrdArc.bytesPerArc != 0 && seekOrdArc.nodeFlags == Fst.ARCS_FOR_BINARY_SEARCH) {
                    var low = 0
                    var high = seekOrdArc.numArcs - 1
                    var mid = 0
                    var found = false
                    while (low <= high) {
                        mid = (low + high) ushr 1
                        reader.position = seekOrdArc.posArcsStart
                        reader.skipBytes(seekOrdArc.bytesPerArc.toLong() * mid.toLong())
                        val flags = reader.readByte().toInt() and 0xFF
                        index.readLabel(reader)
                        val minArcOut = if ((flags and Fst.BIT_ARC_HAS_OUTPUT) != 0) {
                            OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                                output,
                                OrdsBlockTreeTermsWriter.FST_OUTPUTS.read(reader),
                            )
                        } else {
                            output
                        }
                        if (targetOrd > Long.MAX_VALUE - minArcOut.endOrd) {
                            low = mid + 1
                        } else if (targetOrd < minArcOut.startOrd) {
                            high = mid - 1
                        } else {
                            found = true
                            break
                        }
                    }
                    if (!found) {
                        result.setLength(bestUpto)
                        return InputOutput(result.toIntsRef(), requireNotNull(bestOutput))
                    }
                    index.readArcByIndex(seekOrdArc, reader, mid)
                    result.setIntAt(upto++, seekOrdArc.label)
                    output = OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                        output,
                        seekOrdArc.output ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
                    )
                } else {
                    while (true) {
                        val minArcOut = OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                            output,
                            seekOrdArc.output ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
                        )
                        val endOrd = Long.MAX_VALUE - minArcOut.endOrd
                        if (targetOrd >= minArcOut.startOrd && targetOrd <= endOrd) {
                            output = minArcOut
                            result.setIntAt(upto++, seekOrdArc.label)
                            break
                        } else if (targetOrd < endOrd || seekOrdArc.isLast) {
                            result.setLength(bestUpto)
                            return InputOutput(result.toIntsRef(), requireNotNull(bestOutput))
                        } else {
                            index.readNextRealArc(seekOrdArc, reader)
                        }
                    }
                }
            } else {
                result.setLength(bestUpto)
                return InputOutput(result.toIntsRef(), requireNotNull(bestOutput))
            }
        }
    }
}

internal class OrdsSegmentTermsEnumFrame(
    private val ste: OrdsSegmentTermsEnum,
    val ord: Int,
) {
    var hasTerms: Boolean = false
    var hasTermsOrig: Boolean = false
    var isFloor: Boolean = false
    var arc: Fst.Arc<FSTOrdsOutputs.Output>? = null
    var fp: Long = 0L
    var fpOrig: Long = 0L
    var fpEnd: Long = 0L
    var prefixLength: Int = 0
    var entCount: Int = 0
    var nextEnt: Int = -1
    var termOrdOrig: Long = 0L
    var termOrd: Long = 0L
    var isLastInFloor: Boolean = false
    var isLeafBlock: Boolean = false
    var lastSubFP: Long = -1L
    var nextFloorLabel: Int = 0
    var nextFloorTermOrd: Long = 0L
    var numFollowFloorBlocks: Int = 0
    var metaDataUpto: Int = 0
    val state: BlockTermState = ste.fr.parent.postingsReader.newTermState().also { it.totalTermFreq = -1L }

    private var suffixBytes = ByteArray(128)
    private val suffixesReader = ByteArrayDataInput()
    private var statBytes = ByteArray(64)
    private val statsReader = ByteArrayDataInput()
    private var floorData = ByteArray(32)
    private val floorDataReader = ByteArrayDataInput()
    private var bytes: ByteArray? = null
    private var bytesReader: ByteArrayDataInput? = null
    private var startBytePos: Int = 0
    private var suffixLength: Int = 0
    private var subCode: Long = 0L

    fun setFloorData(input: ByteArrayDataInput, source: BytesRef) {
        val numBytes = source.length - (input.position - source.offset)
        if (numBytes > floorData.size) {
            floorData = ByteArray(maxOf(numBytes, floorData.size * 2))
        }
        source.bytes.copyInto(
            floorData,
            destinationOffset = 0,
            startIndex = source.offset + input.position,
            endIndex = source.offset + input.position + numBytes,
        )
        floorDataReader.reset(floorData, 0, numBytes)
        numFollowFloorBlocks = floorDataReader.readVInt()
        nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
        nextFloorTermOrd = termOrdOrig + floorDataReader.readVLong()
    }

    fun getTermBlockOrd(): Int = if (isLeafBlock) nextEnt else state.termBlockOrd

    fun loadNextFloorBlock() {
        fp = fpEnd
        nextEnt = -1
        loadBlock()
    }

    fun loadBlock() {
        val inp = ste.initIndexInput()
        if (nextEnt != -1) return

        inp.seek(fp)
        var code = inp.readVInt()
        entCount = code ushr 1
        isLastInFloor = (code and 1) != 0

        code = inp.readVInt()
        isLeafBlock = (code and 1) != 0
        var numBytes = code ushr 1
        if (suffixBytes.size < numBytes) {
            suffixBytes = ByteArray(maxOf(numBytes, suffixBytes.size * 2))
        }
        if (numBytes > 0) inp.readBytes(suffixBytes, 0, numBytes)
        suffixesReader.reset(suffixBytes, 0, numBytes)

        numBytes = inp.readVInt()
        if (statBytes.size < numBytes) {
            statBytes = ByteArray(maxOf(numBytes, statBytes.size * 2))
        }
        if (numBytes > 0) inp.readBytes(statBytes, 0, numBytes)
        statsReader.reset(statBytes, 0, numBytes)
        metaDataUpto = 0
        state.termBlockOrd = 0
        nextEnt = 0
        lastSubFP = -1L

        numBytes = inp.readVInt()
        var metaArr = bytes
        if (metaArr == null) {
            metaArr = ByteArray(maxOf(numBytes, 32))
            bytes = metaArr
            bytesReader = ByteArrayDataInput()
        } else if (metaArr.size < numBytes) {
            metaArr = ByteArray(maxOf(numBytes, metaArr.size * 2))
            bytes = metaArr
        }
        if (numBytes > 0) inp.readBytes(metaArr, 0, numBytes)
        bytesReader!!.reset(metaArr, 0, numBytes)

        fpEnd = inp.filePointer
    }

    fun rewind() {
        fp = fpOrig
        termOrd = termOrdOrig
        nextEnt = -1
        hasTerms = hasTermsOrig
        if (isFloor) {
            floorDataReader.rewind()
            numFollowFloorBlocks = floorDataReader.readVInt()
            nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
            nextFloorTermOrd = termOrdOrig + floorDataReader.readVLong()
        }
    }

    fun next(): Boolean = if (isLeafBlock) nextLeaf() else nextNonLeaf()

    private fun nextLeaf(): Boolean {
        nextEnt++
        termOrd++
        suffixLength = suffixesReader.readVInt()
        startBytePos = suffixesReader.position
        ste.termBuilder.grow(prefixLength + suffixLength)
        ste.termBuilder.setLength(prefixLength + suffixLength)
        if (suffixLength > 0) {
            suffixesReader.readBytes(ste.termBuilder.bytes(), prefixLength, suffixLength)
        }
        ste.termExists = true
        return false
    }

    private fun nextNonLeaf(): Boolean {
        nextEnt++
        val code = suffixesReader.readVInt()
        suffixLength = code ushr 1
        startBytePos = suffixesReader.position
        ste.termBuilder.grow(prefixLength + suffixLength)
        ste.termBuilder.setLength(prefixLength + suffixLength)
        if (suffixLength > 0) {
            suffixesReader.readBytes(ste.termBuilder.bytes(), prefixLength, suffixLength)
        }
        return if ((code and 1) == 0) {
            ste.termExists = true
            subCode = 0L
            state.termBlockOrd++
            termOrd++
            false
        } else {
            ste.termExists = false
            subCode = suffixesReader.readVLong()
            termOrd += suffixesReader.readVLong()
            lastSubFP = fp - subCode
            true
        }
    }

    fun scanToFloorFrame(target: BytesRef) {
        if (!isFloor || target.length <= prefixLength) return
        val targetLabel = target.bytes[target.offset + prefixLength].toInt() and 0xFF
        if (targetLabel < nextFloorLabel) return

        var newFP = fpOrig
        var lastFloorTermOrd = nextFloorTermOrd
        while (true) {
            val code = floorDataReader.readVLong()
            newFP = fpOrig + (code ushr 1)
            hasTerms = (code and 1L) != 0L
            isLastInFloor = numFollowFloorBlocks == 1
            numFollowFloorBlocks--
            lastFloorTermOrd = nextFloorTermOrd
            if (isLastInFloor) {
                nextFloorLabel = 256
                nextFloorTermOrd = Long.MAX_VALUE
                break
            } else {
                nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
                nextFloorTermOrd += floorDataReader.readVLong()
                if (targetLabel < nextFloorLabel) break
            }
        }
        if (newFP != fp) {
            nextEnt = -1
            termOrd = lastFloorTermOrd
            fp = newFP
        }
    }

    fun scanToFloorFrame(targetOrd: Long) {
        if (!isFloor || targetOrd < nextFloorTermOrd) return
        var lastFloorTermOrd = nextFloorTermOrd
        var newFP = fpOrig
        while (true) {
            val code = floorDataReader.readVLong()
            newFP = fpOrig + (code ushr 1)
            hasTerms = (code and 1L) != 0L
            isLastInFloor = numFollowFloorBlocks == 1
            numFollowFloorBlocks--
            lastFloorTermOrd = nextFloorTermOrd
            if (isLastInFloor) {
                nextFloorLabel = 256
                nextFloorTermOrd = Long.MAX_VALUE
                break
            } else {
                nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
                nextFloorTermOrd += floorDataReader.readVLong()
                if (targetOrd < nextFloorTermOrd) break
            }
        }
        if (newFP != fp) {
            nextEnt = -1
            termOrd = lastFloorTermOrd
            fp = newFP
        }
    }

    fun decodeMetaData() {
        val limit = getTermBlockOrd()
        var absolute = metaDataUpto == 0
        while (metaDataUpto < limit) {
            state.docFreq = statsReader.readVInt()
            state.totalTermFreq = if (ste.fr.fieldInfo.indexOptions == IndexOptions.DOCS) {
                state.docFreq.toLong()
            } else {
                state.docFreq.toLong() + statsReader.readVLong()
            }
            ste.fr.parent.postingsReader.decodeTerm(checkNotNull(bytesReader) { "term block not loaded" }, ste.fr.fieldInfo, state, absolute)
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
            val code = suffixesReader.readVInt()
            suffixesReader.skipBytes((code ushr 1).toLong())
            if ((code and 1) != 0) {
                val sc = suffixesReader.readVLong()
                termOrd += suffixesReader.readVLong()
                if (targetSubCode == sc) {
                    lastSubFP = subFP
                    return
                }
            } else {
                state.termBlockOrd++
                termOrd++
            }
        }
    }

    fun scanToTerm(target: BytesRef, exactOnly: Boolean): SeekStatus =
        if (isLeafBlock) scanToTermLeaf(target, exactOnly) else scanToTermNonLeaf(target, exactOnly)

    private fun scanToTermLeaf(target: BytesRef, exactOnly: Boolean): SeekStatus {
        ste.termExists = true
        subCode = 0L
        if (nextEnt == entCount) {
            if (exactOnly) fillTerm()
            return SeekStatus.END
        }
        do {
            nextEnt++
            termOrd++
            suffixLength = suffixesReader.readVInt()
            startBytePos = suffixesReader.position
            suffixesReader.skipBytes(suffixLength.toLong())
            val cmp = compareUnsignedSlices(
                suffixBytes,
                startBytePos,
                startBytePos + suffixLength,
                target.bytes,
                target.offset + prefixLength,
                target.offset + target.length,
            )
            if (cmp > 0) {
                fillTerm()
                return SeekStatus.NOT_FOUND
            } else if (cmp == 0) {
                fillTerm()
                return SeekStatus.FOUND
            }
        } while (nextEnt < entCount)

        if (exactOnly) fillTerm()
        return SeekStatus.END
    }

    private fun scanToTermNonLeaf(target: BytesRef, exactOnly: Boolean): SeekStatus {
        if (nextEnt == entCount) {
            if (exactOnly) {
                fillTerm()
                ste.termExists = subCode == 0L
            }
            return SeekStatus.END
        }
        while (nextEnt < entCount) {
            nextEnt++
            val code = suffixesReader.readVInt()
            suffixLength = code ushr 1
            ste.termExists = (code and 1) == 0
            startBytePos = suffixesReader.position
            suffixesReader.skipBytes(suffixLength.toLong())
            val prevTermOrd = termOrd
            if (ste.termExists) {
                state.termBlockOrd++
                termOrd++
                subCode = 0L
            } else {
                subCode = suffixesReader.readVLong()
                termOrd += suffixesReader.readVLong()
                lastSubFP = fp - subCode
            }
            val cmp = compareUnsignedSlices(
                suffixBytes,
                startBytePos,
                startBytePos + suffixLength,
                target.bytes,
                target.offset + prefixLength,
                target.offset + target.length,
            )
            if (cmp > 0) {
                fillTerm()
                if (!exactOnly && !ste.termExists) {
                    ste.currentFrame = ste.pushFrame(
                        null,
                        ste.currentFrame.lastSubFP,
                        prefixLength + suffixLength,
                        prevTermOrd,
                    )
                    ste.currentFrame.loadBlock()
                    while (ste.currentFrame.next()) {
                        ste.currentFrame = ste.pushFrame(
                            null,
                            ste.currentFrame.lastSubFP,
                            ste.termBuilder.length(),
                            prevTermOrd,
                        )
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
        val termLength = prefixLength + suffixLength
        ste.termBuilder.grow(termLength)
        ste.termBuilder.setLength(termLength)
        if (suffixLength > 0) {
            suffixBytes.copyInto(
                ste.termBuilder.bytes(),
                destinationOffset = prefixLength,
                startIndex = startBytePos,
                endIndex = startBytePos + suffixLength,
            )
        }
    }
}

internal class OrdsIntersectTermsEnum(
    val fr: OrdsFieldReader,
    compiled: CompiledAutomaton,
    startTerm: BytesRef?,
) : TermsEnum() {
    val inStream: IndexInput = fr.parent.inStream.clone()
    val byteRunnable: ByteRunnable = requireNotNull(compiled.getByteRunnable()) {
        "CompiledAutomaton has no ByteRunnable"
    }
    val transitionAccessor: TransitionAccessor = requireNotNull(compiled.getTransitionAccessor()) {
        "CompiledAutomaton has no TransitionAccessor"
    }
    private val commonSuffixBytes: ByteArray? = compiled.commonSuffixBytes
    private var stack: Array<OrdsIntersectTermsEnumFrame?> = arrayOfNulls(5)
    private var arcs: Array<Fst.Arc<FSTOrdsOutputs.Output>> = Array(5) { Fst.Arc() }
    private var currentFrame: OrdsIntersectTermsEnumFrame
    private val termBuilder = BytesRefBuilder()
    private val fstReader: BytesReader? = fr.index?.getBytesReader()

    init {
        for (i in stack.indices) {
            stack[i] = OrdsIntersectTermsEnumFrame(this, i)
        }
        val firstArc = requireNotNull(fr.index).getFirstArc(arcs[0])
        val f = stack[0]!!
        f.fp = fr.rootBlockFP
        f.fpOrig = fr.rootBlockFP
        f.prefix = 0
        f.moveToState(0)
        f.arc = firstArc
        f.outputPrefix = firstArc.output
        f.load(fr.rootCode)
        currentFrame = f
        if (startTerm != null) {
            seekToStartTerm(startTerm)
        }
    }

    private fun getFrame(ord: Int): OrdsIntersectTermsEnumFrame {
        if (ord >= stack.size) {
            val nextSize = maxOf(ord + 1, (stack.size * 3 + 1) ushr 1)
            val next = stack.copyOf(nextSize)
            for (i in stack.size until nextSize) {
                next[i] = OrdsIntersectTermsEnumFrame(this, i)
            }
            stack = next
        }
        return stack[ord]!!
    }

    private fun getArc(ord: Int): Fst.Arc<FSTOrdsOutputs.Output> {
        if (ord >= arcs.size) {
            val nextSize = maxOf(ord + 1, (arcs.size * 3 + 1) ushr 1)
            arcs = Array(nextSize) { i -> if (i < arcs.size) arcs[i] else Fst.Arc() }
        }
        return arcs[ord]
    }

    private fun pushFrame(state: Int): OrdsIntersectTermsEnumFrame {
        val f = getFrame(1 + currentFrame.ord)
        f.fp = currentFrame.lastSubFP
        f.fpOrig = currentFrame.lastSubFP
        f.prefix = currentFrame.prefix + currentFrame.suffix
        f.moveToState(state)

        var arc = requireNotNull(currentFrame.arc)
        var idx = currentFrame.prefix
        var output = currentFrame.outputPrefix ?: OrdsBlockTreeTermsWriter.NO_OUTPUT
        val index = requireNotNull(fr.index)
        val reader = requireNotNull(fstReader)
        while (idx < f.prefix) {
            val target = termBuilder.byteAt(idx).toInt() and 0xFF
            arc = requireNotNull(index.findTargetArc(target, arc, getArc(1 + idx), reader))
            output = OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                output,
                arc.output ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
            )
            idx++
        }
        f.arc = arc
        f.outputPrefix = output
        f.load(
            OrdsBlockTreeTermsWriter.FST_OUTPUTS.add(
                output,
                arc.nextFinalOutput ?: OrdsBlockTreeTermsWriter.NO_OUTPUT,
            ),
        )
        return f
    }

    private fun getState(): Int {
        var state = currentFrame.state
        for (idx in 0 until currentFrame.suffix) {
            state = byteRunnable.step(state, currentFrame.suffixBytes[currentFrame.startBytePos + idx].toInt() and 0xFF)
        }
        return state
    }

    private fun seekToStartTerm(target: BytesRef) {
        termBuilder.grow(target.length)
        for (idx in 0..target.length) {
            while (true) {
                val savePos = currentFrame.suffixesReader.position
                val saveStartBytePos = currentFrame.startBytePos
                val saveSuffix = currentFrame.suffix
                val saveLastSubFP = currentFrame.lastSubFP
                val saveTermBlockOrd = currentFrame.termState.termBlockOrd

                val isSubBlock = currentFrame.next()
                val newLen = currentFrame.prefix + currentFrame.suffix
                termBuilder.grow(newLen)
                termBuilder.setLength(newLen)
                if (currentFrame.suffix > 0) {
                    currentFrame.suffixBytes.copyInto(
                        termBuilder.bytes(),
                        destinationOffset = currentFrame.prefix,
                        startIndex = currentFrame.startBytePos,
                        endIndex = currentFrame.startBytePos + currentFrame.suffix,
                    )
                }

                if (isSubBlock && target.startsWith(termBuilder.get())) {
                    currentFrame = pushFrame(getState())
                    break
                } else {
                    val cmp = termBuilder.get().compareTo(target)
                    if (cmp < 0) {
                        if (currentFrame.nextEnt == currentFrame.entCount) {
                            if (!currentFrame.isLastInFloor) {
                                currentFrame.loadNextFloorBlock()
                                continue
                            } else {
                                return
                            }
                        }
                        continue
                    } else if (cmp == 0) {
                        return
                    } else {
                        currentFrame.nextEnt--
                        currentFrame.lastSubFP = saveLastSubFP
                        currentFrame.startBytePos = saveStartBytePos
                        currentFrame.suffix = saveSuffix
                        currentFrame.suffixesReader.position = savePos
                        currentFrame.termState.termBlockOrd = saveTermBlockOrd
                        val revertedLen = currentFrame.prefix + currentFrame.suffix
                        termBuilder.setLength(revertedLen)
                        if (currentFrame.suffix > 0) {
                            currentFrame.suffixBytes.copyInto(
                                termBuilder.bytes(),
                                destinationOffset = currentFrame.prefix,
                                startIndex = currentFrame.startBytePos,
                                endIndex = currentFrame.startBytePos + currentFrame.suffix,
                            )
                        }
                        return
                    }
                }
            }
        }
    }

    override fun next(): String? = nextBytes()?.utf8ToString()

    fun nextBytes(): BytesRef? {
        nextTerm@ while (true) {
            while (currentFrame.nextEnt == currentFrame.entCount) {
                if (!currentFrame.isLastInFloor) {
                    currentFrame.loadNextFloorBlock()
                } else {
                    if (currentFrame.ord == 0) {
                        return null
                    }
                    currentFrame = stack[currentFrame.ord - 1]!!
                }
            }

            val isSubBlock = currentFrame.next()
            if (currentFrame.suffix != 0) {
                val label = currentFrame.suffixBytes[currentFrame.startBytePos].toInt() and 0xFF
                while (label > currentFrame.curTransitionMax) {
                    if (currentFrame.transitionIndex >= currentFrame.transitionCount - 1) {
                        currentFrame.isLastInFloor = true
                        currentFrame.nextEnt = currentFrame.entCount
                        continue@nextTerm
                    }
                    currentFrame.transitionIndex++
                    transitionAccessor.getNextTransition(currentFrame.transition)
                    currentFrame.curTransitionMax = currentFrame.transition.max
                }
            }

            val commonSuffix = commonSuffixBytes
            if (commonSuffix != null && !isSubBlock) {
                val termLen = currentFrame.prefix + currentFrame.suffix
                if (termLen < commonSuffix.size) {
                    continue@nextTerm
                }
                val lenInPrefix = commonSuffix.size - currentFrame.suffix
                var suffixBytesPos: Int
                var commonPos = 0
                if (lenInPrefix > 0) {
                    val termBytes = termBuilder.bytes()
                    var termPos = currentFrame.prefix - lenInPrefix
                    val termEnd = currentFrame.prefix
                    while (termPos < termEnd) {
                        if (termBytes[termPos++] != commonSuffix[commonPos++]) {
                            continue@nextTerm
                        }
                    }
                    suffixBytesPos = currentFrame.startBytePos
                } else {
                    suffixBytesPos = currentFrame.startBytePos + currentFrame.suffix - commonSuffix.size
                }
                while (commonPos < commonSuffix.size) {
                    if (currentFrame.suffixBytes[suffixBytesPos++] != commonSuffix[commonPos++]) {
                        continue@nextTerm
                    }
                }
            }

            var state = currentFrame.state
            for (idx in 0 until currentFrame.suffix) {
                state = byteRunnable.step(
                    state,
                    currentFrame.suffixBytes[currentFrame.startBytePos + idx].toInt() and 0xFF,
                )
                if (state == -1) continue@nextTerm
            }

            if (isSubBlock) {
                copyTerm()
                currentFrame = pushFrame(state)
            } else if (byteRunnable.isAccept(state)) {
                copyTerm()
                return termBuilder.get()
            }
        }
    }

    private fun copyTerm() {
        val len = currentFrame.prefix + currentFrame.suffix
        termBuilder.grow(len)
        termBuilder.setLength(len)
        if (currentFrame.suffix > 0) {
            currentFrame.suffixBytes.copyInto(
                termBuilder.bytes(),
                destinationOffset = currentFrame.prefix,
                startIndex = currentFrame.startBytePos,
                endIndex = currentFrame.startBytePos + currentFrame.suffix,
            )
        }
    }

    override fun term(): String = termBuilder.get().utf8ToString()

    override fun termBytes(): ByteArray = termBuilder.get().toByteArray()

    override fun docFreq(): Int {
        currentFrame.decodeMetaData()
        return currentFrame.termState.docFreq
    }

    override fun totalTermFreq(): Long {
        currentFrame.decodeMetaData()
        return currentFrame.termState.totalTermFreq
    }

    override fun postings(flags: Int): PostingsEnum {
        currentFrame.decodeMetaData()
        return fr.parent.postingsReader.postings(fr.fieldInfo, currentFrame.termState, null, flags)
    }

    override fun impacts(flags: Int): ImpactsEnum {
        currentFrame.decodeMetaData()
        return fr.parent.postingsReader.impacts(fr.fieldInfo, currentFrame.termState, flags)
    }

    override fun seekCeil(term: String): SeekStatus = throw UnsupportedOperationException()

    override fun seekExact(term: String): Boolean = throw UnsupportedOperationException()
}

internal class OrdsIntersectTermsEnumFrame(
    private val ite: OrdsIntersectTermsEnum,
    val ord: Int,
) {
    var fp: Long = 0L
    var fpOrig: Long = 0L
    var fpEnd: Long = 0L
    var lastSubFP: Long = -1L
    var state: Int = 0
    var metaDataUpto: Int = 0
    var suffixBytes = ByteArray(128)
    val suffixesReader = ByteArrayDataInput()
    private var statBytes = ByteArray(64)
    private val statsReader = ByteArrayDataInput()
    private var floorData = ByteArray(32)
    private val floorDataReader = ByteArrayDataInput()
    var prefix: Int = 0
    var entCount: Int = 0
    var nextEnt: Int = 0
    var isLastInFloor: Boolean = false
    var isLeafBlock: Boolean = false
    var numFollowFloorBlocks: Int = 0
    var nextFloorLabel: Int = 0
    val transition: Transition = Transition()
    var curTransitionMax: Int = -1
    var transitionIndex: Int = 0
    var transitionCount: Int = 0
    var arc: Fst.Arc<FSTOrdsOutputs.Output>? = null
    val termState: BlockTermState = ite.fr.parent.postingsReader.newTermState().also { it.totalTermFreq = -1L }
    private var bytes: ByteArray? = null
    private var bytesReader: ByteArrayDataInput? = null
    var outputPrefix: FSTOrdsOutputs.Output? = null
    var startBytePos: Int = 0
    var suffix: Int = 0

    fun moveToState(state: Int) {
        this.state = state
        transitionIndex = 0
        transitionCount = ite.transitionAccessor.getNumTransitions(state)
        if (transitionCount != 0) {
            ite.transitionAccessor.initTransition(state, transition)
            ite.transitionAccessor.getNextTransition(transition)
            curTransitionMax = transition.max
        } else {
            curTransitionMax = -1
        }
    }

    fun loadNextFloorBlock() {
        do {
            fp = fpOrig + (floorDataReader.readVLong() ushr 1)
            numFollowFloorBlocks--
            if (numFollowFloorBlocks != 0) {
                nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
                floorDataReader.readVLong()
            } else {
                nextFloorLabel = 256
            }
        } while (numFollowFloorBlocks != 0 && nextFloorLabel <= transition.min)
        load(null)
    }

    fun load(output: FSTOrdsOutputs.Output?) {
        if (output != null && transitionCount != 0) {
            val frameIndexData = output.bytes
            if (floorData.size < frameIndexData.length) {
                floorData = ByteArray(maxOf(frameIndexData.length, floorData.size * 2))
            }
            if (frameIndexData.length > 0) {
                frameIndexData.bytes.copyInto(
                    floorData,
                    destinationOffset = 0,
                    startIndex = frameIndexData.offset,
                    endIndex = frameIndexData.offset + frameIndexData.length,
                )
            }
            floorDataReader.reset(floorData, 0, frameIndexData.length)
            val code = floorDataReader.readVLong()
            if ((code and OrdsBlockTreeTermsWriter.OUTPUT_FLAG_IS_FLOOR.toLong()) != 0L) {
                numFollowFloorBlocks = floorDataReader.readVInt()
                nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
                floorDataReader.readVLong()
                if (!ite.byteRunnable.isAccept(state)) {
                    while (numFollowFloorBlocks != 0 && nextFloorLabel <= transition.min) {
                        fp = fpOrig + (floorDataReader.readVLong() ushr 1)
                        numFollowFloorBlocks--
                        if (numFollowFloorBlocks != 0) {
                            nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
                            floorDataReader.readVLong()
                        } else {
                            nextFloorLabel = 256
                        }
                    }
                }
            }
        }

        ite.inStream.seek(fp)
        var code = ite.inStream.readVInt()
        entCount = code ushr 1
        isLastInFloor = (code and 1) != 0

        code = ite.inStream.readVInt()
        isLeafBlock = (code and 1) != 0
        var numBytes = code ushr 1
        if (suffixBytes.size < numBytes) {
            suffixBytes = ByteArray(maxOf(numBytes, suffixBytes.size * 2))
        }
        if (numBytes > 0) ite.inStream.readBytes(suffixBytes, 0, numBytes)
        suffixesReader.reset(suffixBytes, 0, numBytes)

        numBytes = ite.inStream.readVInt()
        if (statBytes.size < numBytes) {
            statBytes = ByteArray(maxOf(numBytes, statBytes.size * 2))
        }
        if (numBytes > 0) ite.inStream.readBytes(statBytes, 0, numBytes)
        statsReader.reset(statBytes, 0, numBytes)
        metaDataUpto = 0
        termState.termBlockOrd = 0
        nextEnt = 0

        numBytes = ite.inStream.readVInt()
        var metaArr = bytes
        if (metaArr == null) {
            metaArr = ByteArray(maxOf(numBytes, 32))
            bytes = metaArr
            bytesReader = ByteArrayDataInput()
        } else if (metaArr.size < numBytes) {
            metaArr = ByteArray(maxOf(numBytes, metaArr.size * 2))
            bytes = metaArr
        }
        if (numBytes > 0) ite.inStream.readBytes(metaArr, 0, numBytes)
        bytesReader!!.reset(metaArr, 0, numBytes)

        if (!isLastInFloor) {
            fpEnd = ite.inStream.filePointer
        }
    }

    fun next(): Boolean = if (isLeafBlock) nextLeaf() else nextNonLeaf()

    private fun nextLeaf(): Boolean {
        nextEnt++
        suffix = suffixesReader.readVInt()
        startBytePos = suffixesReader.position
        suffixesReader.skipBytes(suffix.toLong())
        return false
    }

    private fun nextNonLeaf(): Boolean {
        nextEnt++
        val code = suffixesReader.readVInt()
        suffix = code ushr 1
        startBytePos = suffixesReader.position
        suffixesReader.skipBytes(suffix.toLong())
        return if ((code and 1) == 0) {
            termState.termBlockOrd++
            false
        } else {
            lastSubFP = fp - suffixesReader.readVLong()
            suffixesReader.readVLong()
            true
        }
    }

    private fun getTermBlockOrd(): Int = if (isLeafBlock) nextEnt else termState.termBlockOrd

    fun decodeMetaData() {
        val limit = getTermBlockOrd()
        var absolute = metaDataUpto == 0
        while (metaDataUpto < limit) {
            termState.docFreq = statsReader.readVInt()
            termState.totalTermFreq = if (ite.fr.fieldInfo.indexOptions == IndexOptions.DOCS) {
                termState.docFreq.toLong()
            } else {
                termState.docFreq.toLong() + statsReader.readVLong()
            }
            ite.fr.parent.postingsReader.decodeTerm(checkNotNull(bytesReader) { "term block not loaded" }, ite.fr.fieldInfo, termState, absolute)
            metaDataUpto++
            absolute = false
        }
        termState.termBlockOrd = metaDataUpto
    }
}

private fun compareUnsignedSlices(
    a: ByteArray,
    aFrom: Int,
    aTo: Int,
    b: ByteArray,
    bFrom: Int,
    bTo: Int,
): Int {
    val lenA = aTo - aFrom
    val lenB = bTo - bFrom
    val limit = minOf(lenA, lenB)
    for (i in 0 until limit) {
        val av = a[aFrom + i].toInt() and 0xFF
        val bv = b[bFrom + i].toInt() and 0xFF
        if (av != bv) return av - bv
    }
    return lenA - lenB
}
