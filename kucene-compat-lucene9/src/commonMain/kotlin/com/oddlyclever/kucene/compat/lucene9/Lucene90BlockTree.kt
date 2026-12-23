package com.oddlyclever.kucene.compat.lucene9

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldNorms
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.compat.lucene.LZ4
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesReader
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as FstBytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.OffHeapFstStore
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentTermPosting
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum

internal object Lucene90BlockTreeConstants {
    const val TERMS_EXTENSION = "tim"
    const val TERMS_CODEC_NAME = "BlockTreeTermsDict"
    const val TERMS_INDEX_EXTENSION = "tip"
    const val TERMS_INDEX_CODEC_NAME = "BlockTreeTermsIndex"
    const val TERMS_META_EXTENSION = "tmd"
    const val TERMS_META_CODEC_NAME = "BlockTreeTermsMeta"

    const val VERSION_START = 0
    const val VERSION_MSB_VLONG_OUTPUT = 1
    const val VERSION_FST_CONTINUOUS_ARCS = 2
    const val VERSION_CURRENT = VERSION_FST_CONTINUOUS_ARCS

    const val OUTPUT_FLAGS_NUM_BITS = 2
    const val OUTPUT_FLAG_IS_FLOOR = 1
    const val OUTPUT_FLAG_HAS_TERMS = 2

    const val DEFAULT_MIN_BLOCK_SIZE = 25
    const val DEFAULT_MAX_BLOCK_SIZE = 48

    const val COMPRESSION_NONE = 0
    const val COMPRESSION_LOWERCASE_ASCII = 1
    const val COMPRESSION_LZ4 = 2

    fun writeMSBVLong(out: DataOutput, v: Long) {
        require(v >= 0L)
        if (v == 0L) {
            out.writeByte(0)
            return
        }
        val numBytes = (64 - v.countLeadingZeroBits() + 6) / 7
        for (i in (numBytes - 1) downTo 1) {
            out.writeByte((((v ushr (7 * i)) and 0x7FL) or 0x80L).toByte())
        }
        out.writeByte((v and 0x7FL).toByte())
    }

    fun readMSBVLong(input: DataInput): Long {
        var l = 0L
        while (true) {
            val b = input.readByte().toInt()
            l = (l shl 7) or (b.toLong() and 0x7FL)
            if ((b and 0x80) == 0) break
        }
        return l
    }

    fun readBytesRef(input: DataInput): ByteArray {
        val len = input.readVInt()
        if (len < 0) throw CorruptIndexException("invalid bytes length: $len")
        val bytes = ByteArray(len)
        if (len > 0) input.readBytes(bytes, 0, len)
        return bytes
    }

    fun writeBytesRef(out: DataOutput, bytes: ByteArray) {
        out.writeVInt(bytes.size)
        if (bytes.isNotEmpty()) out.writeBytes(bytes, 0, bytes.size)
    }
}

/**
 * Writes Lucene 9 BlockTree term dictionaries (`.tim`, `.tip`, `.tmd`) paired with
 * [Lucene912PostingsWriter].
 */
internal class Lucene90BlockTreeTermsWriter(
    directory: Directory,
    private val segment: ApacheSegmentInfo,
    private val fieldInfos: ApacheFieldInfos,
    private val postingsWriter: Lucene912PostingsWriter,
    private val segmentSuffix: String,
    private val minItemsInBlock: Int = Lucene90BlockTreeConstants.DEFAULT_MIN_BLOCK_SIZE,
    private val maxItemsInBlock: Int = Lucene90BlockTreeConstants.DEFAULT_MAX_BLOCK_SIZE,
) : AutoCloseable {
    private val termsFileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene90BlockTreeConstants.TERMS_EXTENSION)
    private val indexFileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene90BlockTreeConstants.TERMS_INDEX_EXTENSION)
    private val metaFileName = IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene90BlockTreeConstants.TERMS_META_EXTENSION)

    val createdFiles: List<String> = listOf(termsFileName, indexFileName, metaFileName)

    private var termsOut: IndexOutput? = null
    private var indexOut: IndexOutput? = null
    private var metaOut: IndexOutput? = null
    private val fieldMetas = ArrayList<ByteArray>()
    private var lz4HashTable: LZ4.HashTable? = null

    init {
        var success = false
        try {
            val tOut = directory.createOutput(termsFileName).also {
                CodecUtil.writeIndexHeader(it, Lucene90BlockTreeConstants.TERMS_CODEC_NAME, Lucene90BlockTreeConstants.VERSION_CURRENT, segment.id, segmentSuffix)
            }
            val iOut = directory.createOutput(indexFileName).also {
                CodecUtil.writeIndexHeader(it, Lucene90BlockTreeConstants.TERMS_INDEX_CODEC_NAME, Lucene90BlockTreeConstants.VERSION_CURRENT, segment.id, segmentSuffix)
            }
            val mOut = directory.createOutput(metaFileName).also {
                CodecUtil.writeIndexHeader(it, Lucene90BlockTreeConstants.TERMS_META_CODEC_NAME, Lucene90BlockTreeConstants.VERSION_CURRENT, segment.id, segmentSuffix)
            }
            postingsWriter.init(mOut)
            termsOut = tOut
            indexOut = iOut
            metaOut = mOut
            success = true
        } finally {
            if (!success) {
                runCatching { termsOut?.close() }
                runCatching { indexOut?.close() }
                runCatching { metaOut?.close() }
            }
        }
    }

    private sealed class PendingEntry
    private class PendingTerm(val termBytes: ByteArray, val state: IntBlockTermState) : PendingEntry()
    private class PendingBlock(
        val prefix: ByteArray,
        val fp: Long,
        val hasTerms: Boolean,
        val isFloor: Boolean,
        val floorLeadByte: Int,
        var fstEntries: List<Pair<ByteArray, ByteArray>>,
        var rootOutput: ByteArray = ByteArray(0),
    ) : PendingEntry()

    fun write(
        termsByField: Map<String, Map<String, List<SegmentTermPosting>>>,
        normsByField: Map<Int, FieldNorms>,
    ) {
        val sortedFieldNames = termsByField.keys.sorted()
        for (fieldName in sortedFieldNames) {
            val rawTerms = termsByField[fieldName] ?: continue
            if (rawTerms.isEmpty()) continue
            val fieldInfo = fieldInfos[fieldName]
                ?: throw IllegalArgumentException("Unknown field in terms: $fieldName")
            require(fieldInfo.indexOptions != ApacheIndexOptions.None) {
                "Field $fieldName has IndexOptions.None"
            }

            val encodedTerms = rawTerms.entries
                .map { (termStr, postings) -> termStr.encodeToByteArray() to postings }
                .sortedWith { a, b -> compareUnsignedBytes(a.first, 0, a.first.size, b.first, 0, b.first.size) }

            writeField(fieldInfo, encodedTerms, normsByField[fieldInfo.number])
        }
    }

    private fun writeField(
        fieldInfo: ApacheFieldInfo,
        sortedTerms: List<Pair<ByteArray, List<SegmentTermPosting>>>,
        norms: FieldNorms?,
    ) {
        postingsWriter.setField(fieldInfo, norms)
        val writeFreqs = fieldInfo.indexOptions.hasFreqs()
        val writePositions = fieldInfo.indexOptions.hasPositions()
        val writeOffsets = fieldInfo.indexOptions.hasOffsets()
        val docsSeen = BooleanArray(segment.maxDoc)

        val pending = ArrayList<PendingEntry>()
        var prefixStarts = IntArray(8)
        var lastTerm = ByteArray(0)
        var numTerms = 0L
        var sumTotalTermFreq = 0L
        var sumDocFreq = 0L
        var firstTerm: ByteArray? = null
        var lastTermWritten: ByteArray? = null

        val suffixLengthsOut = BufferDataOutput()
        val suffixOut = BufferDataOutput()
        val statsOut = BufferDataOutput()
        val metaTermOut = BufferDataOutput()
        val spareOut = BufferDataOutput()

        fun writeBlock(
            prefixBytes: ByteArray,
            prefixLen: Int,
            isFloor: Boolean,
            floorLeadLabel: Int,
            start: Int,
            end: Int,
            hasTerms: Boolean,
            hasSubBlocks: Boolean,
        ): PendingBlock {
            val out = termsOut!!
            val startFP = out.filePointer
            val blockPrefix = if (isFloor && floorLeadLabel != -1) {
                prefixBytes.copyOf(prefixLen + 1).also { it[prefixLen] = floorLeadLabel.toByte() }
            } else {
                prefixBytes.copyOf(prefixLen)
            }
            val numEntries = end - start
            var headerCode = numEntries shl 1
            if (end == pending.size) headerCode = headerCode or 1
            out.writeVInt(headerCode)

            val isLeafBlock = !hasSubBlocks
            val childFstEntries = ArrayList<Pair<ByteArray, ByteArray>>()
            suffixOut.reset()
            suffixLengthsOut.reset()
            statsOut.reset()
            metaTermOut.reset()

            var singletonRun = 0
            fun addStat(df: Int, ttf: Long) {
                if (df == 1 && (!writeFreqs || ttf == 1L)) {
                    singletonRun++
                } else {
                    if (singletonRun > 0) {
                        statsOut.writeVInt(((singletonRun - 1) shl 1) or 1)
                        singletonRun = 0
                    }
                    statsOut.writeVInt(df shl 1)
                    if (writeFreqs) {
                        statsOut.writeVLong(ttf - df)
                    }
                }
            }
            fun finishStats() {
                if (singletonRun > 0) {
                    statsOut.writeVInt(((singletonRun - 1) shl 1) or 1)
                    singletonRun = 0
                }
            }

            var absolute = true
            for (i in start until end) {
                val ent = pending[i]
                if (ent is PendingTerm) {
                    val suffixLen = ent.termBytes.size - prefixLen
                    if (isLeafBlock) {
                        suffixLengthsOut.writeVInt(suffixLen)
                    } else {
                        suffixLengthsOut.writeVInt(suffixLen shl 1)
                    }
                    suffixOut.writeBytes(ent.termBytes, prefixLen, suffixLen)
                    addStat(ent.state.docFreq, ent.state.totalTermFreq)
                    postingsWriter.encodeTerm(metaTermOut, ent.state, absolute)
                    absolute = false
                } else {
                    val block = ent as PendingBlock
                    val suffixLen = block.prefix.size - prefixLen
                    suffixLengthsOut.writeVInt((suffixLen shl 1) or 1)
                    suffixOut.writeBytes(block.prefix, prefixLen, suffixLen)
                    suffixLengthsOut.writeVLong(startFP - block.fp)
                    childFstEntries.addAll(block.fstEntries)
                    block.fstEntries = emptyList()
                }
            }
            finishStats()

            var compressionAlg = Lucene90BlockTreeConstants.COMPRESSION_NONE
            if (suffixOut.size > 2 * numEntries && prefixLen > 2) {
                if (suffixOut.size > 6 * numEntries) {
                    val ht = lz4HashTable ?: LZ4.FastCompressionHashTable().also { lz4HashTable = it }
                    spareOut.reset()
                    LZ4.compressWithDictionary(suffixOut.buffer, 0, 0, suffixOut.size, spareOut, ht)
                    if (spareOut.size < suffixOut.size - (suffixOut.size ushr 2)) {
                        compressionAlg = Lucene90BlockTreeConstants.COMPRESSION_LZ4
                    }
                }
                if (compressionAlg == Lucene90BlockTreeConstants.COMPRESSION_NONE) {
                    spareOut.reset()
                    if (LowercaseAsciiCompression.compress(suffixOut.buffer, suffixOut.size, spareOut)) {
                        compressionAlg = Lucene90BlockTreeConstants.COMPRESSION_LOWERCASE_ASCII
                    }
                }
            }

            var token = suffixOut.size.toLong() shl 3
            if (isLeafBlock) token = token or 0x04L
            token = token or compressionAlg.toLong()
            out.writeVLong(token)
            if (compressionAlg == Lucene90BlockTreeConstants.COMPRESSION_NONE) {
                suffixOut.copyTo(out)
            } else {
                spareOut.copyTo(out)
            }

            val numSuffixLenBytes = suffixLengthsOut.size
            val lenBuf = suffixLengthsOut.buffer
            val allEqual = (1 until numSuffixLenBytes).all { lenBuf[it] == lenBuf[0] }
            if (allEqual) {
                out.writeVInt((numSuffixLenBytes shl 1) or 1)
                out.writeByte(lenBuf[0])
            } else {
                out.writeVInt(numSuffixLenBytes shl 1)
                suffixLengthsOut.copyTo(out)
            }

            out.writeVInt(statsOut.size)
            statsOut.copyTo(out)

            out.writeVInt(metaTermOut.size)
            metaTermOut.copyTo(out)

            return PendingBlock(blockPrefix, startFP, hasTerms, isFloor, floorLeadLabel, childFstEntries)
        }

        fun writeBlocks(prefixLen: Int, count: Int) {
            val start = pending.size - count
            val end = pending.size
            val blocks = ArrayList<PendingBlock>()
            var lastSuffixLeadLabel = -1
            var hasTerms = false
            var hasSubBlocks = false
            var nextBlockStart = start
            var nextFloorLeadLabel = -1

            for (i in start until end) {
                val ent = pending[i]
                val suffixLeadLabel = when (ent) {
                    is PendingTerm -> if (ent.termBytes.size == prefixLen) -1 else ent.termBytes[prefixLen].toInt() and 0xFF
                    is PendingBlock -> ent.prefix[prefixLen].toInt() and 0xFF
                }
                if (suffixLeadLabel != lastSuffixLeadLabel) {
                    val itemsInBlock = i - nextBlockStart
                    if (itemsInBlock >= minItemsInBlock && end - nextBlockStart > maxItemsInBlock) {
                        val isFloor = itemsInBlock < count
                        blocks += writeBlock(lastTerm, prefixLen, isFloor, nextFloorLeadLabel, nextBlockStart, i, hasTerms, hasSubBlocks)
                        hasTerms = false
                        hasSubBlocks = false
                        nextFloorLeadLabel = suffixLeadLabel
                        nextBlockStart = i
                    }
                    lastSuffixLeadLabel = suffixLeadLabel
                }
                if (ent is PendingTerm) hasTerms = true else hasSubBlocks = true
            }
            if (nextBlockStart < end) {
                val itemsInBlock = end - nextBlockStart
                val isFloor = itemsInBlock < count
                blocks += writeBlock(lastTerm, prefixLen, isFloor, nextFloorLeadLabel, nextBlockStart, end, hasTerms, hasSubBlocks)
            }

            val firstBlock = blocks[0]
            val blockPrefix = lastTerm.copyOf(prefixLen)
            val codeOut = BufferDataOutput()
            val code = (firstBlock.fp shl Lucene90BlockTreeConstants.OUTPUT_FLAGS_NUM_BITS) or
                (if (firstBlock.hasTerms) Lucene90BlockTreeConstants.OUTPUT_FLAG_HAS_TERMS.toLong() else 0L) or
                (if (firstBlock.isFloor) Lucene90BlockTreeConstants.OUTPUT_FLAG_IS_FLOOR.toLong() else 0L)
            Lucene90BlockTreeConstants.writeMSBVLong(codeOut, code)
            if (firstBlock.isFloor) {
                codeOut.writeVInt(blocks.size - 1)
                for (i in 1 until blocks.size) {
                    val sub = blocks[i]
                    codeOut.writeByte(sub.floorLeadByte.toByte())
                    val subCode = ((sub.fp - firstBlock.fp) shl 1) or (if (sub.hasTerms) 1L else 0L)
                    codeOut.writeVLong(subCode)
                }
            }
            val encodedRootOutput = codeOut.toByteArray()
            val combinedEntries = ArrayList<Pair<ByteArray, ByteArray>>()
            combinedEntries += blockPrefix to encodedRootOutput
            for (b in blocks) {
                combinedEntries.addAll(b.fstEntries)
                b.fstEntries = emptyList()
            }

            firstBlock.rootOutput = encodedRootOutput
            firstBlock.fstEntries = combinedEntries

            repeat(count) { pending.removeAt(pending.size - 1) }
            pending.add(PendingBlock(blockPrefix, firstBlock.fp, firstBlock.hasTerms, firstBlock.isFloor, firstBlock.floorLeadByte, combinedEntries, encodedRootOutput))
        }

        fun pushTerm(termBytes: ByteArray) {
            val limit = minOf(lastTerm.size, termBytes.size)
            var prefixLength = 0
            while (prefixLength < limit && lastTerm[prefixLength] == termBytes[prefixLength]) {
                prefixLength++
            }
            for (i in (lastTerm.size - 1) downTo prefixLength) {
                val prefixTopSize = pending.size - prefixStarts[i]
                if (prefixTopSize >= minItemsInBlock) {
                    writeBlocks(i + 1, prefixTopSize)
                    prefixStarts[i] -= prefixTopSize - 1
                }
            }
            if (prefixStarts.size < termBytes.size) {
                prefixStarts = prefixStarts.copyOf(maxOf(termBytes.size, prefixStarts.size * 2))
            }
            for (i in prefixLength until termBytes.size) {
                prefixStarts[i] = pending.size
            }
            lastTerm = termBytes
        }

        for ((termBytes, postings) in sortedTerms) {
            if (postings.isEmpty()) continue
            postingsWriter.startTerm()
            var docFreq = 0
            var totalTermFreq = 0L
            for (p in postings) {
                val freq = if (writeFreqs) p.freq else 1
                postingsWriter.startDoc(p.docId, freq)
                docsSeen[p.docId] = true
                docFreq++
                totalTermFreq += freq
                if (writePositions) {
                    for (posIdx in 0 until p.positions.size) {
                        val sOff = if (writeOffsets && posIdx < p.startOffsets.size) p.startOffsets[posIdx] else -1
                        val eOff = if (writeOffsets && posIdx < p.endOffsets.size) p.endOffsets[posIdx] else -1
                        postingsWriter.addPosition(p.positions[posIdx], sOff, eOff)
                    }
                }
                postingsWriter.finishDoc()
            }
            val termState = postingsWriter.finishTerm(docFreq, totalTermFreq)
            pushTerm(termBytes)
            pending += PendingTerm(termBytes, termState)
            sumDocFreq += termState.docFreq
            sumTotalTermFreq += termState.totalTermFreq
            numTerms++
            if (firstTerm == null) firstTerm = termBytes
            lastTermWritten = termBytes
        }

        if (numTerms == 0L) return

        pushTerm(ByteArray(0))
        writeBlocks(0, pending.size)
        val root = pending.single() as PendingBlock

        val compiler = FstCompiler(InputType.Byte1, ByteSequenceOutputs, version = Fst.VERSION_CURRENT)
        val intScratch = IntArray(root.fstEntries.maxOf { it.first.size })
        for ((keyBytes, outBytes) in root.fstEntries) {
            for (k in keyBytes.indices) {
                intScratch[k] = keyBytes[k].toInt() and 0xFF
            }
            compiler.add(intScratch, FstBytesRef(outBytes), 0, keyBytes.size)
        }
        val fstMeta = checkNotNull(compiler.compile()) { "Empty FST for field ${fieldInfo.name}" }

        val fieldMetaOut = BufferDataOutput()
        fieldMetaOut.writeVInt(fieldInfo.number)
        fieldMetaOut.writeVLong(numTerms)
        Lucene90BlockTreeConstants.writeBytesRef(fieldMetaOut, root.rootOutput)
        fieldMetaOut.writeVLong(sumTotalTermFreq)
        if (fieldInfo.indexOptions != ApacheIndexOptions.Docs) {
            fieldMetaOut.writeVLong(sumDocFreq)
        }
        fieldMetaOut.writeVInt(docsSeen.count { it })
        Lucene90BlockTreeConstants.writeBytesRef(fieldMetaOut, firstTerm!!)
        Lucene90BlockTreeConstants.writeBytesRef(fieldMetaOut, lastTermWritten!!)
        val iOut = indexOut!!
        fieldMetaOut.writeVLong(iOut.filePointer)
        fstMeta.save(fieldMetaOut)
        compiler.getFstReader().writeTo(iOut)
        fieldMetas += fieldMetaOut.toByteArray()
    }

    override fun close() {
        try {
            val mOut = metaOut
            val tOut = termsOut
            val iOut = indexOut
            if (mOut != null && tOut != null && iOut != null) {
                mOut.writeVInt(fieldMetas.size)
                for (fm in fieldMetas) {
                    mOut.writeBytes(fm, 0, fm.size)
                }
                CodecUtil.writeFooter(iOut)
                mOut.writeLong(iOut.filePointer)
                CodecUtil.writeFooter(tOut)
                mOut.writeLong(tOut.filePointer)
                CodecUtil.writeFooter(mOut)
            }
        } finally {
            runCatching { metaOut?.close() }
            runCatching { termsOut?.close() }
            runCatching { indexOut?.close() }
            runCatching { postingsWriter.close() }
            metaOut = null
            termsOut = null
            indexOut = null
        }
    }
}

/**
 * Reads Lucene 9 BlockTree term dictionaries (`.tim`, `.tip`, `.tmd`), supporting all format
 * versions from Lucene 9.0 through Lucene 9.12 (`VERSION_START..VERSION_CURRENT`).
 */
public class Lucene90BlockTreeTermsReader(
    directory: Directory,
    segment: ApacheSegmentInfo,
    private val fieldInfos: ApacheFieldInfos,
    public val postingsReader: PostingsReaderContract,
    segmentSuffix: String,
) : AutoCloseable {
    internal val termsIn: IndexInput
    private val indexIn: IndexInput
    internal val version: Int
    private val fieldsByName: Map<String, BlockTreeFieldTerms>

    init {
        var tIn: IndexInput? = null
        var iIn: IndexInput? = null
        var success = false
        try {
            tIn = directory.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene90BlockTreeConstants.TERMS_EXTENSION))
            val ver = CodecUtil.checkIndexHeader(
                tIn,
                Lucene90BlockTreeConstants.TERMS_CODEC_NAME,
                Lucene90BlockTreeConstants.VERSION_START,
                Lucene90BlockTreeConstants.VERSION_CURRENT,
                segment.id,
                segmentSuffix,
            )
            this.version = ver

            iIn = directory.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene90BlockTreeConstants.TERMS_INDEX_EXTENSION))
            CodecUtil.checkIndexHeader(
                iIn,
                Lucene90BlockTreeConstants.TERMS_INDEX_CODEC_NAME,
                ver,
                ver,
                segment.id,
                segmentSuffix,
            )

            val map = LinkedHashMap<String, BlockTreeFieldTerms>()
            val expectedIndexLength: Long
            val expectedTermsLength: Long
            directory.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene90BlockTreeConstants.TERMS_META_EXTENSION)).use { metaIn ->
                CodecUtil.checkIndexHeader(
                    metaIn,
                    Lucene90BlockTreeConstants.TERMS_META_CODEC_NAME,
                    ver,
                    ver,
                    segment.id,
                    segmentSuffix,
                )
                postingsReader.init(metaIn, segment, segmentSuffix)
                val numFields = metaIn.readVInt()
                if (numFields < 0) throw CorruptIndexException("invalid numFields: $numFields")
                repeat(numFields) {
                    val fieldNum = metaIn.readVInt()
                    val numTerms = metaIn.readVLong()
                    val rootCode = Lucene90BlockTreeConstants.readBytesRef(metaIn)
                    val fieldInfo = fieldInfos.byNumber(fieldNum)
                        ?: throw CorruptIndexException("invalid field number: $fieldNum")
                    val sumTotalTermFreq = metaIn.readVLong()
                    val sumDocFreq = if (fieldInfo.indexOptions == ApacheIndexOptions.Docs) sumTotalTermFreq else metaIn.readVLong()
                    val docCount = metaIn.readVInt()
                    val minTerm = Lucene90BlockTreeConstants.readBytesRef(metaIn)
                    val maxTerm = Lucene90BlockTreeConstants.readBytesRef(metaIn)
                    val indexStartFP = metaIn.readVLong()
                    val fstMeta = Fst.readMetadata(metaIn, ByteSequenceOutputs)
                    val fst = Fst(fstMeta, OffHeapFstStore(iIn, indexStartFP, fstMeta.numBytes))
                    map[fieldInfo.name] = BlockTreeFieldTerms(
                        this,
                        fieldInfo,
                        numTerms,
                        rootCode,
                        sumTotalTermFreq,
                        sumDocFreq,
                        docCount,
                        minTerm,
                        maxTerm,
                        fst,
                    )
                }
                expectedIndexLength = metaIn.readLong()
                expectedTermsLength = metaIn.readLong()
                CodecUtil.checkFooter(metaIn)
            }
            CodecUtil.retrieveChecksum(iIn)
            CodecUtil.retrieveChecksum(tIn)
            if (iIn.length != expectedIndexLength) {
                throw CorruptIndexException(".tip length mismatch: ${iIn.length} vs $expectedIndexLength")
            }
            if (tIn.length != expectedTermsLength) {
                throw CorruptIndexException(".tim length mismatch: ${tIn.length} vs $expectedTermsLength")
            }
            this.termsIn = tIn
            this.indexIn = iIn
            this.fieldsByName = map
            success = true
        } finally {
            if (!success) {
                runCatching { tIn?.close() }
                runCatching { iIn?.close() }
            }
        }
    }

    /** Returns the indexed [Terms] for [field], or `null` if [field] has no BlockTree entries. */
    public fun terms(field: String): Terms? = fieldsByName[field]

    /** Returns the set of field names present in this BlockTree dictionary. */
    public fun fieldNames(): Set<String> = fieldsByName.keys

    public override fun close() {
        var err: Throwable? = null
        for (c in listOf(indexIn, termsIn, postingsReader)) {
            try {
                c.close()
            } catch (t: Throwable) {
                if (err == null) err = t else err.addSuppressed(t)
            }
        }
        if (err != null) throw err
    }
}

internal class BlockTreeFieldTerms(
    val reader: Lucene90BlockTreeTermsReader,
    val fieldInfo: ApacheFieldInfo,
    private val numTerms: Long,
    val rootCode: ByteArray,
    private val sumTotalTermFreq: Long,
    val sumDocFreq: Long,
    private val docCount: Int,
    val minTerm: ByteArray,
    val maxTerm: ByteArray,
    val index: Fst<FstBytesRef>,
) : Terms() {
    override fun size(): Long = numTerms
    override fun docCount(): Int = docCount
    override fun sumTotalTermFreq(): Long = sumTotalTermFreq
    override fun iterator(): TermsEnum = BlockTreeTermsEnum(this)

    fun readVLongOutput(input: DataInput): Long =
        if (reader.version >= Lucene90BlockTreeConstants.VERSION_MSB_VLONG_OUTPUT) {
            Lucene90BlockTreeConstants.readMSBVLong(input)
        } else {
            input.readVLong()
        }
}

private class BlockTreeTermsEnum(private val field: BlockTreeFieldTerms) : TermsEnum() {
    private var termsIn: IndexInput? = null
    private val fstReader: BytesReader = field.index.getBytesReader()
    private val outputBuf = BufferDataOutput()

    private var stack = arrayOfNulls<Frame>(8)
    private var arcs = Array(16) { Fst.Arc<FstBytesRef>() }
    private val staticFrame = Frame(this, -1)
    private var currentFrame: Frame = staticFrame

    private var termBytes = ByteArray(64)
    private var termLength = 0
    private var termExists = false
    private var validIndexPrefix = 0
    private var targetBeforeCurrentLength = -1

    private fun ensureInput(): IndexInput =
        termsIn ?: field.reader.termsIn.clone().also { termsIn = it }

    private fun getFrame(ord: Int): Frame {
        if (ord >= stack.size) {
            stack = stack.copyOf(maxOf(ord + 1, stack.size * 2))
        }
        return stack[ord] ?: Frame(this, ord).also { stack[ord] = it }
    }

    private fun getArc(ord: Int): Fst.Arc<FstBytesRef> {
        if (ord >= arcs.size) {
            arcs = Array(maxOf(ord + 1, arcs.size * 2)) { i -> if (i < arcs.size) arcs[i] else Fst.Arc() }
        }
        return arcs[ord]
    }

    private fun growTerm(needed: Int) {
        if (needed > termBytes.size) {
            termBytes = termBytes.copyOf(maxOf(needed, termBytes.size * 2))
        }
    }

    private fun pushAccumulatedOutput(chunks: List<FstBytesRef>, arc: Fst.Arc<FstBytesRef>?, prefixLen: Int): Frame {
        outputBuf.reset()
        var lastChunk = FstBytesRef.EMPTY
        for (c in chunks) {
            if (c.length > 0) {
                outputBuf.writeBytes(c.bytes, c.offset, c.length)
                lastChunk = c
            }
        }
        val combined = ByteArrayDataInput(outputBuf.buffer, 0, outputBuf.size)
        val code = field.readVLongOutput(combined)
        val fpSeek = code ushr Lucene90BlockTreeConstants.OUTPUT_FLAGS_NUM_BITS
        val f = getFrame(1 + currentFrame.ord)
        f.hasTerms = (code.toInt() and Lucene90BlockTreeConstants.OUTPUT_FLAG_HAS_TERMS) != 0
        f.hasTermsOrig = f.hasTerms
        f.isFloor = (code.toInt() and Lucene90BlockTreeConstants.OUTPUT_FLAG_IS_FLOOR) != 0
        if (f.isFloor) {
            val floorStart = combined.position
            val floorBytes = outputBuf.buffer.copyOfRange(floorStart, outputBuf.size)
            f.setFloorData(floorBytes, lastChunk)
        }
        pushFrame(arc, fpSeek, prefixLen)
        return f
    }

    private fun pushRootFrame(): Frame {
        val codeIn = ByteArrayDataInput(field.rootCode, 0, field.rootCode.size)
        val code = field.readVLongOutput(codeIn)
        val fpSeek = code ushr Lucene90BlockTreeConstants.OUTPUT_FLAGS_NUM_BITS
        val f = getFrame(0)
        f.hasTerms = (code.toInt() and Lucene90BlockTreeConstants.OUTPUT_FLAG_HAS_TERMS) != 0
        f.hasTermsOrig = f.hasTerms
        f.isFloor = (code.toInt() and Lucene90BlockTreeConstants.OUTPUT_FLAG_IS_FLOOR) != 0
        if (f.isFloor) {
            f.setFloorData(field.rootCode.copyOfRange(codeIn.position, field.rootCode.size), FstBytesRef(field.rootCode))
        }
        pushFrame(arcs[0], fpSeek, 0)
        return f
    }

    private fun pushFrame(arc: Fst.Arc<FstBytesRef>?, fp: Long, prefixLen: Int): Frame {
        val f = getFrame(1 + currentFrame.ord)
        f.arc = arc
        if (f.fpOrig == fp && f.nextEnt != -1) {
            if (f.ord > targetBeforeCurrentLength) {
                f.rewind()
            }
        } else {
            f.nextEnt = -1
            f.prefixLength = prefixLen
            f.state.totalTermFreq = -1L
            f.fpOrig = fp
            f.fp = fp
            f.lastSubFP = -1L
        }
        return f
    }

    override fun next(): String? {
        if (termsIn == null) {
            field.index.getFirstArc(arcs[0])
            currentFrame = staticFrame
            currentFrame = pushRootFrame()
            currentFrame.loadBlock()
        }

        targetBeforeCurrentLength = currentFrame.ord

        if (currentFrame == staticFrame) {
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
                    currentFrame.scanToFloorFrame(termBytes, termLength)
                    currentFrame.loadBlock()
                    currentFrame.scanToSubBlock(lastFP)
                }
                validIndexPrefix = minOf(validIndexPrefix, currentFrame.prefixLength)
            }
        }

        while (true) {
            if (currentFrame.next()) {
                currentFrame = pushFrame(null, currentFrame.lastSubFP, termLength)
                currentFrame.loadBlock()
            } else {
                return termBytes.decodeToString(0, termLength)
            }
        }
    }

    override fun seekExact(term: String): Boolean = seekExactBytes(term.encodeToByteArray())

    private fun seekExactBytes(target: ByteArray): Boolean {
        if (field.size() > 0L) {
            if (compareUnsignedBytes(target, 0, target.size, field.minTerm, 0, field.minTerm.size) < 0 ||
                compareUnsignedBytes(target, 0, target.size, field.maxTerm, 0, field.maxTerm.size) > 0
            ) {
                return false
            }
        }
        growTerm(target.size + 1)
        targetBeforeCurrentLength = currentFrame.ord
        val outputs = ArrayList<FstBytesRef>()
        var arc: Fst.Arc<FstBytesRef>
        var targetUpto: Int

        if (currentFrame != staticFrame) {
            arc = arcs[0]
            arc.output?.let { if (it.length > 0) outputs += it }
            targetUpto = 0
            var lastFrame = stack[0]!!
            val targetLimit = minOf(target.size, validIndexPrefix)
            var cmp = 0
            while (targetUpto < targetLimit) {
                cmp = (termBytes[targetUpto].toInt() and 0xFF) - (target[targetUpto].toInt() and 0xFF)
                if (cmp != 0) break
                arc = arcs[1 + targetUpto]
                arc.output?.let { if (it.length > 0) outputs += it }
                if (arc.isFinal) {
                    lastFrame = stack[1 + lastFrame.ord]!!
                }
                targetUpto++
            }
            if (cmp == 0) {
                cmp = compareUnsignedBytes(termBytes, targetUpto, termLength, target, targetUpto, target.size)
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
            arc = field.index.getFirstArc(getArc(0))
            arc.output?.let { if (it.length > 0) outputs += it }
            currentFrame = staticFrame
            targetUpto = 0
            val nfo = arc.nextFinalOutput
            if (nfo != null && nfo.length > 0) outputs += nfo
            currentFrame = pushAccumulatedOutput(outputs, arc, 0)
            if (nfo != null && nfo.length > 0) outputs.removeAt(outputs.lastIndex)
        }

        while (targetUpto < target.size) {
            val targetLabel = target[targetUpto].toInt() and 0xFF
            val nextArc = field.index.findTargetArc(targetLabel, arc, getArc(1 + targetUpto), fstReader)
            if (nextArc == null) {
                validIndexPrefix = currentFrame.prefixLength
                currentFrame.scanToFloorFrame(target, target.size)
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
                arc.output?.let { if (it.length > 0) outputs += it }
                targetUpto++
                if (arc.isFinal) {
                    val nfo = arc.nextFinalOutput
                    if (nfo != null && nfo.length > 0) outputs += nfo
                    currentFrame = pushAccumulatedOutput(outputs, arc, targetUpto)
                    if (nfo != null && nfo.length > 0) outputs.removeAt(outputs.lastIndex)
                }
            }
        }

        validIndexPrefix = currentFrame.prefixLength
        currentFrame.scanToFloorFrame(target, target.size)
        if (!currentFrame.hasTerms) {
            termExists = false
            termLength = targetUpto
            return false
        }
        currentFrame.loadBlock()
        return currentFrame.scanToTerm(target, exactOnly = true) == SeekStatus.FOUND
    }

    override fun seekCeil(term: String): SeekStatus {
        val target = term.encodeToByteArray()
        growTerm(target.size + 1)
        targetBeforeCurrentLength = currentFrame.ord
        val outputs = ArrayList<FstBytesRef>()
        var arc: Fst.Arc<FstBytesRef>
        var targetUpto: Int

        if (currentFrame != staticFrame) {
            arc = arcs[0]
            arc.output?.let { if (it.length > 0) outputs += it }
            targetUpto = 0
            var lastFrame = stack[0]!!
            val targetLimit = minOf(target.size, validIndexPrefix)
            var cmp = 0
            while (targetUpto < targetLimit) {
                cmp = (termBytes[targetUpto].toInt() and 0xFF) - (target[targetUpto].toInt() and 0xFF)
                if (cmp != 0) break
                arc = arcs[1 + targetUpto]
                arc.output?.let { if (it.length > 0) outputs += it }
                if (arc.isFinal) {
                    lastFrame = stack[1 + lastFrame.ord]!!
                }
                targetUpto++
            }
            if (cmp == 0) {
                cmp = compareUnsignedBytes(termBytes, targetUpto, termLength, target, targetUpto, target.size)
            }
            when {
                cmp < 0 -> currentFrame = lastFrame
                cmp > 0 -> {
                    targetBeforeCurrentLength = 0
                    currentFrame = lastFrame
                    currentFrame.rewind()
                }
                else -> if (termExists) return SeekStatus.FOUND
            }
        } else {
            targetBeforeCurrentLength = -1
            arc = field.index.getFirstArc(getArc(0))
            arc.output?.let { if (it.length > 0) outputs += it }
            currentFrame = staticFrame
            targetUpto = 0
            val nfo = arc.nextFinalOutput
            if (nfo != null && nfo.length > 0) outputs += nfo
            currentFrame = pushAccumulatedOutput(outputs, arc, 0)
            if (nfo != null && nfo.length > 0) outputs.removeAt(outputs.lastIndex)
        }

        while (targetUpto < target.size) {
            val targetLabel = target[targetUpto].toInt() and 0xFF
            val nextArc = field.index.findTargetArc(targetLabel, arc, getArc(1 + targetUpto), fstReader)
            if (nextArc == null) {
                validIndexPrefix = currentFrame.prefixLength
                currentFrame.scanToFloorFrame(target, target.size)
                currentFrame.loadBlock()
                val res = currentFrame.scanToTerm(target, exactOnly = false)
                if (res == SeekStatus.END) {
                    target.copyInto(termBytes)
                    termLength = target.size
                    termExists = false
                    return if (next() != null) SeekStatus.NOT_FOUND else SeekStatus.END
                }
                return res
            } else {
                termBytes[targetUpto] = targetLabel.toByte()
                arc = nextArc
                arc.output?.let { if (it.length > 0) outputs += it }
                targetUpto++
                if (arc.isFinal) {
                    val nfo = arc.nextFinalOutput
                    if (nfo != null && nfo.length > 0) outputs += nfo
                    currentFrame = pushAccumulatedOutput(outputs, arc, targetUpto)
                    if (nfo != null && nfo.length > 0) outputs.removeAt(outputs.lastIndex)
                }
            }
        }

        validIndexPrefix = currentFrame.prefixLength
        currentFrame.scanToFloorFrame(target, target.size)
        currentFrame.loadBlock()
        val res = currentFrame.scanToTerm(target, exactOnly = false)
        if (res == SeekStatus.END) {
            target.copyInto(termBytes)
            termLength = target.size
            termExists = false
            return if (next() != null) SeekStatus.NOT_FOUND else SeekStatus.END
        }
        return res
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
        return field.reader.postingsReader.postings(field.fieldInfo, currentFrame.state, flags)
    }

    private class Frame(private val ste: BlockTreeTermsEnum, val ord: Int) {
        var hasTerms = false
        var hasTermsOrig = false
        var isFloor = false
        var arc: Fst.Arc<FstBytesRef>? = null

        var fp = 0L
        var fpOrig = 0L
        var fpEnd = 0L

        var suffixBytes = ByteArray(128)
        val suffixesReader = MutableByteArrayDataInput()

        var suffixLengthBytes = ByteArray(32)
        val suffixLengthsReader = MutableByteArrayDataInput()

        var statBytes = ByteArray(64)
        var statsSingletonRunLength = 0
        val statsReader = MutableByteArrayDataInput()

        var metaBytes = ByteArray(32)
        val metaReader = MutableByteArrayDataInput()
        var metaDataUpto = 0

        var floorBytes = ByteArray(0)
        val floorDataReader = MutableByteArrayDataInput()
        var numFollowFloorBlocks = 0
        var nextFloorLabel = 0

        var prefixLength = 0
        var entCount = 0
        var nextEnt = -1
        var isLastInFloor = false
        var isLeafBlock = false
        var allEqual = false
        var lastSubFP = -1L
        var termBlockOrd = 0

        var startBytePos = 0
        var suffixLength = 0

        val state = IntBlockTermState()

        fun setFloorData(bytes: ByteArray, @Suppress("UNUSED_PARAMETER") lastChunk: FstBytesRef) {
            floorBytes = bytes
            floorDataReader.reset(floorBytes, 0, floorBytes.size)
            numFollowFloorBlocks = floorDataReader.readVInt()
            nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
        }

        fun currentTermBlockOrd(): Int = if (isLeafBlock) nextEnt else termBlockOrd

        fun loadNextFloorBlock() {
            fp = fpEnd
            nextEnt = -1
            loadBlock()
        }

        fun loadBlock() {
            val input = ste.ensureInput()
            if (nextEnt != -1) return
            input.seek(fp)
            val code = input.readVInt()
            entCount = code ushr 1
            isLastInFloor = (code and 1) != 0

            val codeL = input.readVLong()
            isLeafBlock = (codeL and 0x04L) != 0L
            val numSuffixBytes = (codeL ushr 3).toInt()
            if (suffixBytes.size < numSuffixBytes) {
                suffixBytes = ByteArray(maxOf(numSuffixBytes, suffixBytes.size * 2))
            }
            when ((codeL and 0x03L).toInt()) {
                Lucene90BlockTreeConstants.COMPRESSION_NONE -> input.readBytes(suffixBytes, 0, numSuffixBytes)
                Lucene90BlockTreeConstants.COMPRESSION_LOWERCASE_ASCII -> LowercaseAsciiCompression.decompress(input, suffixBytes, numSuffixBytes)
                Lucene90BlockTreeConstants.COMPRESSION_LZ4 -> LZ4.decompress(input, numSuffixBytes, suffixBytes, 0)
                else -> throw CorruptIndexException("Unknown BlockTree compression algorithm: ${codeL and 0x03L}")
            }
            suffixesReader.reset(suffixBytes, 0, numSuffixBytes)

            var numSuffixLenBytes = input.readVInt()
            allEqual = (numSuffixLenBytes and 1) != 0
            numSuffixLenBytes = numSuffixLenBytes ushr 1
            if (suffixLengthBytes.size < numSuffixLenBytes) {
                suffixLengthBytes = ByteArray(maxOf(numSuffixLenBytes, suffixLengthBytes.size * 2))
            }
            if (allEqual) {
                val b = input.readByte()
                for (i in 0 until numSuffixLenBytes) suffixLengthBytes[i] = b
            } else {
                input.readBytes(suffixLengthBytes, 0, numSuffixLenBytes)
            }
            suffixLengthsReader.reset(suffixLengthBytes, 0, numSuffixLenBytes)

            val numStatsBytes = input.readVInt()
            if (statBytes.size < numStatsBytes) {
                statBytes = ByteArray(maxOf(numStatsBytes, statBytes.size * 2))
            }
            input.readBytes(statBytes, 0, numStatsBytes)
            statsReader.reset(statBytes, 0, numStatsBytes)
            statsSingletonRunLength = 0
            metaDataUpto = 0

            termBlockOrd = 0
            nextEnt = 0
            lastSubFP = -1L

            val numMetaBytes = input.readVInt()
            if (metaBytes.size < numMetaBytes) {
                metaBytes = ByteArray(maxOf(numMetaBytes, metaBytes.size * 2))
            }
            input.readBytes(metaBytes, 0, numMetaBytes)
            metaReader.reset(metaBytes, 0, numMetaBytes)

            fpEnd = input.filePointer
        }

        fun rewind() {
            fp = fpOrig
            nextEnt = -1
            hasTerms = hasTermsOrig
            if (isFloor) {
                floorDataReader.reset(floorBytes, 0, floorBytes.size)
                numFollowFloorBlocks = floorDataReader.readVInt()
                nextFloorLabel = floorDataReader.readByte().toInt() and 0xFF
            }
        }

        fun next(): Boolean {
            return if (isLeafBlock) {
                nextLeaf()
                false
            } else {
                nextNonLeaf()
            }
        }

        private fun nextLeaf() {
            nextEnt++
            suffixLength = suffixLengthsReader.readVInt()
            startBytePos = suffixesReader.position
            suffixesReader.skipBytes(suffixLength.toLong())
            ste.termExists = true
            fillTerm()
        }

        private fun nextNonLeaf(): Boolean {
            while (true) {
                if (nextEnt == entCount) {
                    loadNextFloorBlock()
                }
                nextEnt++
                val code = suffixLengthsReader.readVInt()
                suffixLength = code ushr 1
                startBytePos = suffixesReader.position
                suffixesReader.skipBytes(suffixLength.toLong())
                if ((code and 1) == 0) {
                    ste.termExists = true
                    termBlockOrd++
                    fillTerm()
                    return false
                } else {
                    ste.termExists = false
                    lastSubFP = fp - suffixLengthsReader.readVLong()
                    fillTerm()
                    return true
                }
            }
        }

        fun scanToFloorFrame(target: ByteArray, targetLen: Int) {
            if (!isFloor || targetLen <= prefixLength) return
            val targetLabel = target[prefixLength].toInt() and 0xFF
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

        fun scanToSubBlock(subFP: Long) {
            if (lastSubFP == subFP) return
            val targetSubCode = fp - subFP
            while (true) {
                nextEnt++
                val code = suffixLengthsReader.readVInt()
                suffixesReader.skipBytes((code ushr 1).toLong())
                if ((code and 1) != 0) {
                    val subCode = suffixLengthsReader.readVLong()
                    if (subCode == targetSubCode) {
                        lastSubFP = subFP
                        return
                    }
                } else {
                    termBlockOrd++
                }
            }
        }

        fun scanToTerm(target: ByteArray, exactOnly: Boolean): SeekStatus {
            return if (isLeafBlock) {
                if (allEqual) binarySearchTermLeaf(target, exactOnly) else scanToTermLeaf(target, exactOnly)
            } else {
                scanToTermNonLeaf(target, exactOnly)
            }
        }

        private fun scanToTermLeaf(target: ByteArray, exactOnly: Boolean): SeekStatus {
            ste.termExists = true
            if (nextEnt == entCount) {
                if (exactOnly) fillTerm()
                return SeekStatus.END
            }
            do {
                nextEnt++
                suffixLength = suffixLengthsReader.readVInt()
                startBytePos = suffixesReader.position
                suffixesReader.skipBytes(suffixLength.toLong())
                val cmp = compareUnsignedBytes(
                    suffixBytes,
                    startBytePos,
                    startBytePos + suffixLength,
                    target,
                    prefixLength,
                    target.size,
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

        private fun binarySearchTermLeaf(target: ByteArray, exactOnly: Boolean): SeekStatus {
            ste.termExists = true
            if (nextEnt == entCount) {
                if (exactOnly) fillTerm()
                return SeekStatus.END
            }
            suffixLength = suffixLengthsReader.readVInt()
            var start = nextEnt
            var end = entCount - 1
            var cmp = 0
            while (start <= end) {
                val mid = (start + end) ushr 1
                nextEnt = mid + 1
                startBytePos = mid * suffixLength
                cmp = compareUnsignedBytes(
                    suffixBytes,
                    startBytePos,
                    startBytePos + suffixLength,
                    target,
                    prefixLength,
                    target.size,
                )
                if (cmp < 0) {
                    start = mid + 1
                } else if (cmp > 0) {
                    end = mid - 1
                } else {
                    suffixesReader.position = startBytePos + suffixLength
                    fillTerm()
                    return SeekStatus.FOUND
                }
            }
            return if (end < entCount - 1) {
                if (cmp < 0) {
                    startBytePos += suffixLength
                    nextEnt++
                }
                suffixesReader.position = startBytePos + suffixLength
                fillTerm()
                SeekStatus.NOT_FOUND
            } else {
                suffixesReader.position = startBytePos + suffixLength
                if (exactOnly) fillTerm()
                SeekStatus.END
            }
        }

        private fun scanToTermNonLeaf(target: ByteArray, exactOnly: Boolean): SeekStatus {
            if (nextEnt == entCount) {
                if (exactOnly) fillTerm()
                return SeekStatus.END
            }
            while (nextEnt < entCount) {
                nextEnt++
                val code = suffixLengthsReader.readVInt()
                suffixLength = code ushr 1
                startBytePos = suffixesReader.position
                suffixesReader.skipBytes(suffixLength.toLong())
                ste.termExists = (code and 1) == 0
                if (ste.termExists) {
                    termBlockOrd++
                } else {
                    lastSubFP = fp - suffixLengthsReader.readVLong()
                }
                val cmp = compareUnsignedBytes(
                    suffixBytes,
                    startBytePos,
                    startBytePos + suffixLength,
                    target,
                    prefixLength,
                    target.size,
                )
                if (cmp > 0) {
                    fillTerm()
                    if (!exactOnly && !ste.termExists) {
                        ste.currentFrame = ste.pushFrame(null, lastSubFP, prefixLength + suffixLength)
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

        fun decodeMetaData() {
            val limit = currentTermBlockOrd()
            var absolute = metaDataUpto == 0
            while (metaDataUpto < limit) {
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
                        state.totalTermFreq = if (ste.field.fieldInfo.indexOptions == ApacheIndexOptions.Docs) {
                            state.docFreq.toLong()
                        } else {
                            state.docFreq.toLong() + statsReader.readVLong()
                        }
                    }
                }
                ste.field.reader.postingsReader.decodeTerm(metaReader, ste.field.fieldInfo, state, absolute)
                metaDataUpto++
                absolute = false
            }
            termBlockOrd = metaDataUpto
        }

        private fun fillTerm() {
            val len = prefixLength + suffixLength
            ste.termLength = len
            ste.growTerm(len)
            if (suffixLength > 0) {
                suffixBytes.copyInto(ste.termBytes, destinationOffset = prefixLength, startIndex = startBytePos, endIndex = startBytePos + suffixLength)
            }
        }
    }
}
