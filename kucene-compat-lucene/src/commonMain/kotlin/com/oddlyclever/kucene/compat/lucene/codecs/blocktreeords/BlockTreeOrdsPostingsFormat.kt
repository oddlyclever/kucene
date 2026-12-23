package com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.compat.lucene.codecs.BlockTermState
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsConsumer
import com.oddlyclever.kucene.compat.lucene.codecs.FieldsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.NormsProducer
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.PostingsWriterBase
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.BytesRefFstEnum
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.FstUtil
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.Outputs
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import kotlin.jvm.JvmOverloads

/**
 * Custom FST [Outputs] encoding block metadata ([bytes]) along with an ordinal interval
 * ([startOrd], inverted [endOrd]), matching Apache Lucene's
 * `org.apache.lucene.codecs.blocktreeords.FSTOrdsOutputs`.
 */
internal class FSTOrdsOutputs : Outputs<FSTOrdsOutputs.Output>() {

    /**
     * FST arc/final payload carrying [bytes] and inclusive term ordinal bounds.
     *
     * [endOrd] stores `Long.MAX_VALUE - maxOrd` so prefix/common-output monotonic arithmetic stays
     * non-negative across FST arc sharing.
     */
    internal class Output(
        val bytes: BytesRef,
        val startOrd: Long,
        val endOrd: Long,
    ) {
        init {
            require(startOrd >= 0L) { "startOrd=$startOrd" }
            require(endOrd >= 0L) { "endOrd=$endOrd" }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Output) return false
            return startOrd == other.startOrd && endOrd == other.endOrd && bytes == other.bytes
        }

        override fun hashCode(): Int {
            var h = bytes.hashCode()
            h = 31 * h + startOrd.hashCode()
            h = 31 * h + endOrd.hashCode()
            return h
        }

        override fun toString(): String {
            val x = if (endOrd > Long.MAX_VALUE / 2L) Long.MAX_VALUE - endOrd else -endOrd
            return "$startOrd to $x"
        }
    }

    override val noOutput: Output = NO_OUTPUT

    override fun common(output1: Output, output2: Output): Output {
        val bytes1 = output1.bytes
        val bytes2 = output2.bytes
        var pos1 = bytes1.offset
        var pos2 = bytes2.offset
        val stopAt1 = pos1 + minOf(bytes1.length, bytes2.length)
        while (pos1 < stopAt1) {
            if (bytes1.bytes[pos1] != bytes2.bytes[pos2]) {
                break
            }
            pos1++
            pos2++
        }
        val prefixBytes = when {
            pos1 == bytes1.offset -> BytesRef.EMPTY
            pos1 == bytes1.offset + bytes1.length -> bytes1
            pos2 == bytes2.offset + bytes2.length -> bytes2
            else -> BytesRef(bytes1.bytes, bytes1.offset, pos1 - bytes1.offset)
        }
        return newOutput(
            prefixBytes,
            minOf(output1.startOrd, output2.startOrd),
            minOf(output1.endOrd, output2.endOrd),
        )
    }

    override fun subtract(output: Output, inc: Output): Output {
        if (inc === NO_OUTPUT) return output
        require(output.bytes.startsWith(inc.bytes)) { "output.bytes must start with inc.bytes" }
        val suffix = when {
            inc.bytes.length == output.bytes.length -> BytesRef.EMPTY
            inc.bytes.length == 0 -> output.bytes
            else -> BytesRef(
                output.bytes.bytes,
                output.bytes.offset + inc.bytes.length,
                output.bytes.length - inc.bytes.length,
            )
        }
        require(output.startOrd >= inc.startOrd) {
            "output.startOrd=${output.startOrd} < inc.startOrd=${inc.startOrd}"
        }
        require(output.endOrd >= inc.endOrd) {
            "output.endOrd=${output.endOrd} < inc.endOrd=${inc.endOrd}"
        }
        return newOutput(suffix, output.startOrd - inc.startOrd, output.endOrd - inc.endOrd)
    }

    override fun add(prefix: Output, output: Output): Output {
        if (prefix === NO_OUTPUT) return output
        if (output === NO_OUTPUT) return prefix
        val combined = ByteArray(prefix.bytes.length + output.bytes.length)
        if (prefix.bytes.length > 0) {
            prefix.bytes.bytes.copyInto(
                combined,
                destinationOffset = 0,
                startIndex = prefix.bytes.offset,
                endIndex = prefix.bytes.offset + prefix.bytes.length,
            )
        }
        if (output.bytes.length > 0) {
            output.bytes.bytes.copyInto(
                combined,
                destinationOffset = prefix.bytes.length,
                startIndex = output.bytes.offset,
                endIndex = output.bytes.offset + output.bytes.length,
            )
        }
        return newOutput(
            BytesRef(combined),
            prefix.startOrd + output.startOrd,
            prefix.endOrd + output.endOrd,
        )
    }

    override fun write(output: Output, out: DataOutput) {
        out.writeVInt(output.bytes.length)
        if (output.bytes.length > 0) {
            out.writeBytes(output.bytes.bytes, output.bytes.offset, output.bytes.length)
        }
        out.writeVLong(output.startOrd)
        out.writeVLong(output.endOrd)
    }

    override fun read(input: DataInput): Output {
        val len = input.readVInt()
        val bytes = if (len == 0) {
            BytesRef.EMPTY
        } else {
            val arr = ByteArray(len)
            input.readBytes(arr, 0, len)
            BytesRef(arr)
        }
        val startOrd = input.readVLong()
        val endOrd = input.readVLong()
        return newOutput(bytes, startOrd, endOrd)
    }

    override fun skipOutput(input: DataInput) {
        val len = input.readVInt()
        if (len > 0) input.skipBytes(len.toLong())
        input.readVLong()
        input.readVLong()
    }

    override fun skipFinalOutput(input: DataInput) {
        skipOutput(input)
    }

    override fun outputToString(output: Output): String =
        if ((output.endOrd == 0L || output.endOrd == Long.MAX_VALUE) && output.startOrd == 0L) {
            ""
        } else {
            output.toString()
        }

    fun newOutput(bytes: BytesRef, startOrd: Long, endOrd: Long): Output =
        if (bytes.length == 0 && startOrd == 0L && endOrd == 0L) NO_OUTPUT else Output(bytes, startOrd, endOrd)

    companion object {
        val NO_OUTPUT: Output = Output(BytesRef.EMPTY, 0L, 0L)
    }
}

/**
 * Ordinal-indexed block-tree [PostingsFormat] (`"BlockTreeOrds"`) pairing
 * [OrdsBlockTreeTermsWriter]/[OrdsBlockTreeTermsReader] with `Lucene104` postings lists, matching
 * Apache Lucene's `org.apache.lucene.codecs.blocktreeords.BlockTreeOrdsPostingsFormat`.
 */
public open class BlockTreeOrdsPostingsFormat @JvmOverloads constructor(
    private val minTermBlockSize: Int = OrdsBlockTreeTermsWriter.DEFAULT_MIN_BLOCK_SIZE,
    private val maxTermBlockSize: Int = OrdsBlockTreeTermsWriter.DEFAULT_MAX_BLOCK_SIZE,
) : PostingsFormat("BlockTreeOrds") {

    init {
        OrdsBlockTreeTermsWriter.validateSettings(minTermBlockSize, maxTermBlockSize)
    }

    override fun toString(): String = "${getName()}(blocksize=$BLOCK_SIZE)"

    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
        val postingsWriter = PostingsFormat.newPostingsWriter("Lucene104", state)
        return try {
            OrdsBlockTreeTermsWriter(state, postingsWriter, minTermBlockSize, maxTermBlockSize)
        } catch (t: Throwable) {
            runCatching { postingsWriter.close() }
            throw t
        }
    }

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val postingsReader = PostingsFormat.newPostingsReader("Lucene104", state)
        return try {
            OrdsBlockTreeTermsReader(postingsReader, state)
        } catch (t: Throwable) {
            runCatching { postingsReader.close() }
            throw t
        }
    }

    public companion object {
        /** Fixed packed block size matching Lucene's `BlockTreeOrdsPostingsFormat.BLOCK_SIZE`. */
        public const val BLOCK_SIZE: Int = 128
    }
}

/**
 * Block-tree terms dictionary writer emitting `.tio` term blocks and `.tipo` ordinal-indexed FST
 * headers, matching Apache Lucene's
 * `org.apache.lucene.codecs.blocktreeords.OrdsBlockTreeTermsWriter`.
 */
public class OrdsBlockTreeTermsWriter(
    state: SegmentWriteState,
    internal val postingsWriter: PostingsWriterBase,
    internal val minItemsInBlock: Int,
    internal val maxItemsInBlock: Int,
) : FieldsConsumer() {
    internal val maxDoc: Int = state.segmentInfo.maxDoc
    internal val fieldInfos: FieldInfos = state.fieldInfos

    private val out: IndexOutput
    private val indexOut: IndexOutput
    private val scratchBytes = ByteBuffersDataOutput()
    private val scratchIntsRef = IntsRefBuilder()
    private val fields = ArrayList<FieldMetaData>()
    private var closed = false

    init {
        validateSettings(minItemsInBlock, maxItemsInBlock)
        val termsFileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            TERMS_EXTENSION,
        )
        val termsOut = state.directory.createOutput(termsFileName, state.context)
        var idxOut: IndexOutput? = null
        try {
            CodecUtil.writeIndexHeader(
                termsOut,
                TERMS_CODEC_NAME,
                VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            val termsIndexFileName = IndexFileNames.segmentFileName(
                state.segmentInfo.name,
                state.segmentSuffix,
                TERMS_INDEX_EXTENSION,
            )
            idxOut = state.directory.createOutput(termsIndexFileName, state.context)
            CodecUtil.writeIndexHeader(
                idxOut,
                TERMS_INDEX_CODEC_NAME,
                VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            postingsWriter.init(termsOut, state)
            out = termsOut
            indexOut = idxOut
        } catch (t: Throwable) {
            runCatching { idxOut?.close() }
            runCatching { termsOut.close() }
            throw t
        }
    }

    override fun write(fields: Fields, norms: NormsProducer?) {
        var lastField: String? = null
        for (field in fields) {
            check(lastField == null || lastField < field) {
                "Fields out of sorted order: '$lastField' vs '$field'"
            }
            lastField = field

            val terms = fields.terms(field) ?: continue
            val fieldInfo = fieldInfos.fieldInfo(field)
                ?: throw IllegalArgumentException("Unknown field '$field'")
            val termsEnum = terms.iterator()
            val termsWriter = TermsWriter(fieldInfo)
            while (termsEnum.next() != null) {
                val term = BytesRef(termsEnum.termBytes())
                termsWriter.write(term, termsEnum, norms)
            }
            termsWriter.finish()
        }
    }

    private class FieldMetaData(
        val fieldInfo: FieldInfo,
        val rootCode: FSTOrdsOutputs.Output,
        val numTerms: Long,
        val indexStartFP: Long,
        val sumTotalTermFreq: Long,
        val sumDocFreq: Long,
        val docCount: Int,
        val minTerm: BytesRef,
        val maxTerm: BytesRef,
    )

    private open class PendingEntry(val isTerm: Boolean)

    private class PendingTerm(
        term: BytesRef,
        val state: BlockTermState,
    ) : PendingEntry(true) {
        val termBytes: ByteArray = term.toByteArray()
    }

    private class SubIndex(
        val index: Fst<FSTOrdsOutputs.Output>,
        val termOrdStart: Long,
    )

    private class PendingBlock(
        val prefix: BytesRef,
        val fp: Long,
        val hasTerms: Boolean,
        val totalTermCount: Long,
        val isFloor: Boolean,
        val floorLeadByte: Int,
        var subIndices: MutableList<SubIndex>?,
    ) : PendingEntry(false) {
        lateinit var index: Fst<FSTOrdsOutputs.Output>
        var totFloorTermCount: Long = 0L

        fun compileIndex(
            blocks: List<PendingBlock>,
            scratchBytes: ByteBuffersDataOutput,
            scratchIntsRef: IntsRefBuilder,
        ) {
            var lastSumTotalTermCount = 0L
            var sumTotalTermCount = totalTermCount
            scratchBytes.writeVLong(encodeOutput(fp, hasTerms, isFloor))
            if (isFloor) {
                scratchBytes.writeVInt(blocks.size - 1)
                for (i in 1 until blocks.size) {
                    val sub = blocks[i]
                    scratchBytes.writeByte(sub.floorLeadByte.toByte())
                    scratchBytes.writeVLong(sumTotalTermCount - lastSumTotalTermCount)
                    lastSumTotalTermCount = sumTotalTermCount
                    sumTotalTermCount += sub.totalTermCount
                    scratchBytes.writeVLong(((sub.fp - fp) shl 1) or if (sub.hasTerms) 1L else 0L)
                }
            }

            val fstCompiler = FstCompiler(InputType.Byte1, FST_OUTPUTS)
            val bytes = scratchBytes.toArrayCopy()
            scratchBytes.reset()

            val prefixInts = FstUtil.toIntsRef(prefix, scratchIntsRef)
            fstCompiler.add(
                input = prefixInts.ints,
                offset = prefixInts.offset,
                length = prefixInts.length,
                output = FST_OUTPUTS.newOutput(
                    BytesRef(bytes),
                    0L,
                    Long.MAX_VALUE - (sumTotalTermCount - 1L),
                ),
            )

            var termOrdOffset = 0L
            for (block in blocks) {
                val subs = block.subIndices
                if (subs != null) {
                    for (subIndex in subs) {
                        append(fstCompiler, subIndex.index, termOrdOffset + subIndex.termOrdStart, scratchIntsRef)
                    }
                    block.subIndices = null
                }
                termOrdOffset += block.totalTermCount
            }
            totFloorTermCount = termOrdOffset
            check(sumTotalTermCount == totFloorTermCount) {
                "sumTotalTermCount=$sumTotalTermCount != totFloorTermCount=$totFloorTermCount"
            }

            index = requireNotNull(fstCompiler.compileToFst()) { "Empty FST compiled for prefix" }
        }

        private fun append(
            fstCompiler: FstCompiler<FSTOrdsOutputs.Output>,
            subIndex: Fst<FSTOrdsOutputs.Output>,
            termOrdOffset: Long,
            scratchIntsRef: IntsRefBuilder,
        ) {
            val subIndexEnum = BytesRefFstEnum(subIndex)
            while (true) {
                val ent = subIndexEnum.next() ?: break
                val outVal = ent.output
                val newOutput = FST_OUTPUTS.newOutput(
                    outVal.bytes,
                    termOrdOffset + outVal.startOrd,
                    outVal.endOrd - termOrdOffset,
                )
                val keyInts = FstUtil.toIntsRef(ent.input, scratchIntsRef)
                fstCompiler.add(
                    input = keyInts.ints,
                    offset = keyInts.offset,
                    length = keyInts.length,
                    output = newOutput,
                )
            }
        }
    }

    private inner class TermsWriter(
        private val fieldInfo: FieldInfo,
    ) {
        private var numTerms: Long = 0L
        private val docsSeen = FixedBitSet(maxDoc)
        private var sumTotalTermFreq: Long = 0L
        private var sumDocFreq: Long = 0L
        private var indexStartFP: Long = 0L
        private val lastTerm = BytesRefBuilder()
        private var prefixStarts = IntArray(8)
        private val pending = ArrayList<PendingEntry>()
        private val newBlocks = ArrayList<PendingBlock>()
        private var firstPendingTerm: PendingTerm? = null
        private var lastPendingTerm: PendingTerm? = null
        private val suffixWriter = ByteBuffersDataOutput()
        private val statsWriter = ByteBuffersDataOutput()
        private val metaWriter = ByteBuffersDataOutput()

        init {
            postingsWriter.setField(fieldInfo)
        }

        fun write(
            text: BytesRef,
            termsEnum: com.oddlyclever.kucene.store.index.TermsEnum,
            norms: NormsProducer?,
        ) {
            val termBytes = text.toByteArray()
            val state = postingsWriter.writeTerm(termBytes, termsEnum, docsSeen, norms)
            if (state != null) {
                sumDocFreq += state.docFreq.toLong()
                sumTotalTermFreq += state.totalTermFreq
                pushTerm(text)

                val pTerm = PendingTerm(text, state)
                pending.add(pTerm)
                numTerms++
                if (firstPendingTerm == null) firstPendingTerm = pTerm
                lastPendingTerm = pTerm
            }
        }

        private fun pushTerm(text: BytesRef) {
            val limit = minOf(lastTerm.length(), text.length)
            var pos = 0
            while (pos < limit && lastTerm.byteAt(pos) == text.bytes[text.offset + pos]) {
                pos++
            }
            for (i in lastTerm.length() - 1 downTo pos) {
                val prefixTopSize = pending.size - prefixStarts[i]
                if (prefixTopSize >= minItemsInBlock) {
                    writeBlocks(i + 1, prefixTopSize)
                    prefixStarts[i] -= prefixTopSize - 1
                }
            }
            if (prefixStarts.size < text.length) {
                prefixStarts = prefixStarts.copyOf(maxOf(text.length, prefixStarts.size * 2))
            }
            for (i in pos until text.length) {
                prefixStarts[i] = pending.size
            }
            lastTerm.copyBytes(text)
        }

        private fun writeBlocks(prefixLength: Int, count: Int) {
            var lastSuffixLeadLabel = -1
            var hasTerms = false
            var hasSubBlocks = false
            val start = pending.size - count
            val end = pending.size
            var nextBlockStart = start
            var nextFloorLeadLabel = -1

            for (i in start until end) {
                val ent = pending[i]
                val suffixLeadLabel = if (ent.isTerm) {
                    val t = ent as PendingTerm
                    if (t.termBytes.size == prefixLength) -1 else t.termBytes[prefixLength].toInt() and 0xFF
                } else {
                    val b = ent as PendingBlock
                    b.prefix.bytes[b.prefix.offset + prefixLength].toInt() and 0xFF
                }

                if (suffixLeadLabel != lastSuffixLeadLabel) {
                    val itemsInBlock = i - nextBlockStart
                    if (itemsInBlock >= minItemsInBlock && end - nextBlockStart > maxItemsInBlock) {
                        val isFloor = itemsInBlock < count
                        newBlocks.add(
                            writeBlock(
                                prefixLength = prefixLength,
                                isFloor = isFloor,
                                floorLeadLabel = nextFloorLeadLabel,
                                start = nextBlockStart,
                                end = i,
                                hasTerms = hasTerms,
                                hasSubBlocks = hasSubBlocks,
                            ),
                        )
                        hasTerms = false
                        hasSubBlocks = false
                        nextFloorLeadLabel = suffixLeadLabel
                        nextBlockStart = i
                    }
                    lastSuffixLeadLabel = suffixLeadLabel
                }
                if (ent.isTerm) hasTerms = true else hasSubBlocks = true
            }

            if (nextBlockStart < end) {
                val itemsInBlock = end - nextBlockStart
                val isFloor = itemsInBlock < count
                newBlocks.add(
                    writeBlock(
                        prefixLength = prefixLength,
                        isFloor = isFloor,
                        floorLeadLabel = nextFloorLeadLabel,
                        start = nextBlockStart,
                        end = end,
                        hasTerms = hasTerms,
                        hasSubBlocks = hasSubBlocks,
                    ),
                )
            }

            val firstBlock = newBlocks[0]
            firstBlock.compileIndex(newBlocks, scratchBytes, scratchIntsRef)
            pending.subList(pending.size - count, pending.size).clear()
            pending.add(firstBlock)
            newBlocks.clear()
        }

        private fun writeBlock(
            prefixLength: Int,
            isFloor: Boolean,
            floorLeadLabel: Int,
            start: Int,
            end: Int,
            hasTerms: Boolean,
            hasSubBlocks: Boolean,
        ): PendingBlock {
            val startFP = out.filePointer
            val hasFloorLeadLabel = isFloor && floorLeadLabel != -1
            val prefixBytes = ByteArray(prefixLength + if (hasFloorLeadLabel) 1 else 0)
            if (prefixLength > 0) {
                lastTerm.bytes().copyInto(prefixBytes, destinationOffset = 0, startIndex = 0, endIndex = prefixLength)
            }

            val numEntries = end - start
            var code = numEntries shl 1
            if (end == pending.size) code = code or 1
            out.writeVInt(code)

            val subIndices: MutableList<SubIndex>?
            val isLeafBlock = !hasSubBlocks
            var totalTermCount: Long
            var absolute = true

            if (isLeafBlock) {
                subIndices = null
                for (i in start until end) {
                    val term = pending[i] as PendingTerm
                    val state = term.state
                    val suffix = term.termBytes.size - prefixLength
                    suffixWriter.writeVInt(suffix)
                    if (suffix > 0) {
                        suffixWriter.writeBytes(term.termBytes, prefixLength, suffix)
                    }
                    statsWriter.writeVInt(state.docFreq)
                    if (fieldInfo.indexOptions != IndexOptions.DOCS) {
                        statsWriter.writeVLong(state.totalTermFreq - state.docFreq.toLong())
                    }
                    postingsWriter.encodeTerm(metaWriter, fieldInfo, state, absolute)
                    absolute = false
                }
                totalTermCount = (end - start).toLong()
            } else {
                subIndices = ArrayList()
                totalTermCount = 0L
                for (i in start until end) {
                    val ent = pending[i]
                    if (ent.isTerm) {
                        val term = ent as PendingTerm
                        val state = term.state
                        val suffix = term.termBytes.size - prefixLength
                        suffixWriter.writeVInt(suffix shl 1)
                        if (suffix > 0) {
                            suffixWriter.writeBytes(term.termBytes, prefixLength, suffix)
                        }
                        statsWriter.writeVInt(state.docFreq)
                        if (fieldInfo.indexOptions != IndexOptions.DOCS) {
                            statsWriter.writeVLong(state.totalTermFreq - state.docFreq.toLong())
                        }
                        postingsWriter.encodeTerm(metaWriter, fieldInfo, state, absolute)
                        absolute = false
                        totalTermCount++
                    } else {
                        val block = ent as PendingBlock
                        val suffix = block.prefix.length - prefixLength
                        suffixWriter.writeVInt((suffix shl 1) or 1)
                        suffixWriter.writeBytes(block.prefix.bytes, block.prefix.offset + prefixLength, suffix)
                        suffixWriter.writeVLong(startFP - block.fp)
                        suffixWriter.writeVLong(block.totFloorTermCount)
                        subIndices.add(SubIndex(block.index, totalTermCount))
                        totalTermCount += block.totFloorTermCount
                    }
                }
            }

            out.writeVInt((suffixWriter.size().toInt() shl 1) or if (isLeafBlock) 1 else 0)
            suffixWriter.copyTo(out)
            suffixWriter.reset()

            out.writeVInt(statsWriter.size().toInt())
            statsWriter.copyTo(out)
            statsWriter.reset()

            out.writeVInt(metaWriter.size().toInt())
            metaWriter.copyTo(out)
            metaWriter.reset()

            val fullPrefix = if (hasFloorLeadLabel) {
                prefixBytes[prefixLength] = floorLeadLabel.toByte()
                BytesRef(prefixBytes)
            } else {
                BytesRef(prefixBytes, 0, prefixLength)
            }

            return PendingBlock(
                prefix = fullPrefix,
                fp = startFP,
                hasTerms = hasTerms,
                totalTermCount = totalTermCount,
                isFloor = isFloor,
                floorLeadByte = floorLeadLabel,
                subIndices = subIndices,
            )
        }

        fun finish() {
            if (numTerms > 0L) {
                writeBlocks(0, pending.size)
                val root = pending[0] as PendingBlock
                indexStartFP = indexOut.filePointer
                root.index.save(indexOut, indexOut)
                val first = requireNotNull(firstPendingTerm)
                val last = requireNotNull(lastPendingTerm)
                fields.add(
                    FieldMetaData(
                        fieldInfo = fieldInfo,
                        rootCode = requireNotNull(root.index.emptyOutput),
                        numTerms = numTerms,
                        indexStartFP = indexStartFP,
                        sumTotalTermFreq = sumTotalTermFreq,
                        sumDocFreq = sumDocFreq,
                        docCount = docsSeen.cardinality(),
                        minTerm = BytesRef(first.termBytes),
                        maxTerm = BytesRef(last.termBytes),
                    ),
                )
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            out.use { termsOut ->
                indexOut.use { idxOut ->
                    postingsWriter.use {
                        val dirStart = termsOut.filePointer
                        val indexDirStart = idxOut.filePointer
                        termsOut.writeVInt(fields.size)
                        for (field in fields) {
                            termsOut.writeVInt(field.fieldInfo.number)
                            termsOut.writeVLong(field.numTerms)
                            termsOut.writeVInt(field.rootCode.bytes.length)
                            termsOut.writeBytes(
                                field.rootCode.bytes.bytes,
                                field.rootCode.bytes.offset,
                                field.rootCode.bytes.length,
                            )
                            if (field.fieldInfo.indexOptions != IndexOptions.DOCS) {
                                termsOut.writeVLong(field.sumTotalTermFreq)
                            }
                            termsOut.writeVLong(field.sumDocFreq)
                            termsOut.writeVInt(field.docCount)
                            idxOut.writeVLong(field.indexStartFP)
                            writeBytesRef(termsOut, field.minTerm)
                            writeBytesRef(termsOut, field.maxTerm)
                        }
                        termsOut.writeLong(dirStart)
                        CodecUtil.writeFooter(termsOut)
                        idxOut.writeLong(indexDirStart)
                        CodecUtil.writeFooter(idxOut)
                    }
                }
            }
        } catch (t: Throwable) {
            throw t
        }
    }

    public companion object {
        internal val FST_OUTPUTS: FSTOrdsOutputs = FSTOrdsOutputs()
        internal val NO_OUTPUT: FSTOrdsOutputs.Output = FST_OUTPUTS.noOutput

        /** Suggested minimum entries per block (`25`). */
        public const val DEFAULT_MIN_BLOCK_SIZE: Int = 25

        /** Suggested maximum entries per block (`48`). */
        public const val DEFAULT_MAX_BLOCK_SIZE: Int = 48

        internal const val OUTPUT_FLAGS_NUM_BITS: Int = 2
        internal const val OUTPUT_FLAGS_MASK: Int = 0x3
        internal const val OUTPUT_FLAG_IS_FLOOR: Int = 0x1
        internal const val OUTPUT_FLAG_HAS_TERMS: Int = 0x2

        internal const val TERMS_EXTENSION: String = "tio"
        internal const val TERMS_CODEC_NAME: String = "OrdsBlockTreeTerms"

        /** Initial `.tio`/`.tipo` format version (`1`). */
        public const val VERSION_START: Int = 1

        /** Current `.tio`/`.tipo` format version (`1`). */
        public const val VERSION_CURRENT: Int = VERSION_START

        internal const val TERMS_INDEX_EXTENSION: String = "tipo"
        internal const val TERMS_INDEX_CODEC_NAME: String = "OrdsBlockTreeIndex"

        internal fun encodeOutput(fp: Long, hasTerms: Boolean, isFloor: Boolean): Long {
            require(fp < (1L shl 62)) { "fp too large: $fp" }
            return (fp shl 2) or
                (if (hasTerms) OUTPUT_FLAG_HAS_TERMS.toLong() else 0L) or
                (if (isFloor) OUTPUT_FLAG_IS_FLOOR.toLong() else 0L)
        }

        internal fun validateSettings(minItemsInBlock: Int, maxItemsInBlock: Int) {
            require(minItemsInBlock > 1) { "minItemsInBlock must be >= 2 (got: $minItemsInBlock)" }
            require(minItemsInBlock <= maxItemsInBlock) {
                "minItemsInBlock ($minItemsInBlock) must be <= maxItemsInBlock ($maxItemsInBlock)"
            }
            require(2 * (minItemsInBlock - 1) <= maxItemsInBlock) {
                "maxItemsInBlock ($maxItemsInBlock) must be >= 2*(minItemsInBlock-1) (${2 * (minItemsInBlock - 1)})"
            }
        }

        private fun writeBytesRef(out: IndexOutput, bytes: BytesRef) {
            out.writeVInt(bytes.length)
            if (bytes.length > 0) {
                out.writeBytes(bytes.bytes, bytes.offset, bytes.length)
            }
        }
    }
}
