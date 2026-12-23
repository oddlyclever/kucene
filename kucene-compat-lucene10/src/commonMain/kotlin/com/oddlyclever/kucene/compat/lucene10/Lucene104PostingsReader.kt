package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.GroupVInt
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.index.BlockImpacts
import com.oddlyclever.kucene.store.index.Impact as StoreImpact
import com.oddlyclever.kucene.store.index.ImpactsEnum

/**
 * One term's postings, fully decoded: its documents and, as the field indexes them, each document's
 * frequency and the positions, offsets, payloads, and per-block competitive impacts ([blockImpacts]),
 * flattened in document order.
 */
public class TermPostings(
    public val docs: IntArray,
    public val freqs: IntArray?,
    public val positions: IntArray?,
    public val startOffsets: IntArray?,
    public val endOffsets: IntArray?,
    public val payloads: List<ByteArray?>?,
    public val blockImpacts: List<BlockImpacts>? = null,
)

/**
 * The on-disk differences between the Lucene 10.x postings formats this reader handles: codec names,
 * block size, and whether packed doc blocks use the delta-tuned lane widths of `ForDeltaUtil`.
 */
public class PostingsLayout internal constructor(
    internal val termsCodec: String,
    internal val codecPrefix: String,
    internal val maxVersion: Int,
    internal val forCodec: ForCodec,
    internal val pforCodec: PForCodec,
    internal val deltaPacked: Boolean,
) {
    internal val blockSize: Int get() = forCodec.BLOCK_SIZE

    public companion object {
        /** Lucene 10.4+ (`Lucene104PostingsFormat`), 256-doc blocks. */
        public val LUCENE104: PostingsLayout = PostingsLayout("Lucene104PostingsWriterTerms", "Lucene104PostingsWriter", 0, ForUtil, PForUtil, false)

        /** Lucene 10.3 (`Lucene103PostingsFormat`), 128-doc blocks. */
        public val LUCENE103: PostingsLayout = PostingsLayout("Lucene103PostingsWriterTerms", "Lucene103PostingsWriter", 0, FOR128, PFOR128, true)

        /** Lucene 10.1 and 10.2 (`Lucene101PostingsFormat`), 128-doc blocks. */
        public val LUCENE101: PostingsLayout = PostingsLayout("Lucene90PostingsWriterTerms", "Lucene101PostingsWriter", 1, FOR128, PFOR128, true)
    }
}

/**
 * Reads postings written in the Lucene 10.4+ format (`Lucene104PostingsFormat`) or, with another
 * [layout], the Lucene 10.1-10.3 formats, which differ only in block size and doc-block packing.
 *
 * Level-0 per-block competitive impacts encoded in `.doc` are decoded into [TermPostings.blockImpacts]
 * so downstream `ImpactsEnum` consumers (such as Block-Max WAND) can bound and skip blocks.
 */
public class Lucene104PostingsReader(
    dir: Directory,
    segment: SegmentInfo,
    private val segmentSuffix: String,
    hasProx: Boolean,
    hasPayloadsOrOffsets: Boolean,
    private val layout: PostingsLayout = PostingsLayout.LUCENE104,
) : AutoCloseable {
    private val segmentId = segment.id
    private val docIn: IndexInput
    private val posIn: IndexInput?
    private val payIn: IndexInput?
    private val blockSize = layout.blockSize
    private val pfor = layout.pforCodec

    init {
        val version: Int
        val docLength: Long
        var posLength = -1L
        var payLength = -1L
        dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene104PostingsFormat.META_EXTENSION)).use { meta ->
            version = CodecUtil.checkIndexHeader(meta, layout.codecPrefix + "Meta", 0, layout.maxVersion, segmentId, segmentSuffix)
            repeat(4) { meta.readInt() } // impact statistics, only needed to size scoring buffers
            docLength = meta.readLong()
            if (hasProx) {
                posLength = meta.readLong()
                if (hasPayloadsOrOffsets) payLength = meta.readLong()
            }
            CodecUtil.checkFooter(meta)
        }
        docIn = open(dir, segment, Lucene104PostingsFormat.DOC_EXTENSION, layout.codecPrefix + "Doc", version, docLength)
        posIn = if (hasProx) open(dir, segment, Lucene104PostingsFormat.POS_EXTENSION, layout.codecPrefix + "Pos", version, posLength) else null
        payIn = if (hasProx && hasPayloadsOrOffsets) open(dir, segment, Lucene104PostingsFormat.PAY_EXTENSION, layout.codecPrefix + "Pay", version, payLength) else null
    }

    private fun open(dir: Directory, segment: SegmentInfo, ext: String, codec: String, version: Int, expectedLength: Long): IndexInput {
        val input = dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, ext))
        CodecUtil.checkIndexHeader(input, codec, version, version, segmentId, segmentSuffix)
        if (input.length != expectedLength) throw CorruptIndexException("$ext length should be $expectedLength bytes, but is ${input.length}")
        CodecUtil.retrieveChecksum(input)
        return input
    }

    /** Returns a fresh [IntBlockTermState] for decoding term dictionary entries. */
    public fun newTermState(): IntBlockTermState = IntBlockTermState()

    /** Verifies footer checksums of the open `.doc`, `.pos`, and `.pay` inputs. */
    public fun checkIntegrity() {
        CodecUtil.checksumEntireFile(docIn)
        posIn?.let { CodecUtil.checksumEntireFile(it) }
        payIn?.let { CodecUtil.checksumEntireFile(it) }
    }

    /** Checks the postings header the terms dictionary carries in its metadata file. */
    public fun init(termsIn: DataInput) {
        CodecUtil.checkIndexHeader(termsIn, layout.termsCodec, 0, layout.maxVersion, segmentId, segmentSuffix)
        val indexBlockSize = termsIn.readVInt()
        if (indexBlockSize != blockSize) throw CorruptIndexException("index-time BLOCK_SIZE ($indexBlockSize) != read-time BLOCK_SIZE ($blockSize)")
    }

    /** Decodes a term's metadata into [state], whose docFreq and totalTermFreq are already set. */
    public fun decodeTerm(input: DataInput, field: FieldInfo, state: IntBlockTermState, absolute: Boolean) {
        if (absolute) {
            state.docStartFp = 0
            state.posStartFp = 0
            state.payStartFp = 0
        }
        val l = input.readVLong()
        if (l and 1L == 0L) {
            state.docStartFp += l ushr 1
            state.singletonDocId = if (state.docFreq == 1) input.readVInt() else -1
        } else {
            val z = l ushr 1
            state.singletonDocId += ((z ushr 1) xor -(z and 1)).toInt()
        }
        if (field.indexOptions.hasPositions) {
            state.posStartFp += input.readVLong()
            if (field.indexOptions.hasOffsets || field.storePayloads) state.payStartFp += input.readVLong()
            state.lastPosBlockOffset = if (state.totalTermFreq > blockSize) input.readVLong() else -1
        }
    }

    /**
     * Decodes postings and block-level impacts for [state] as an [ImpactsEnum].
     */
    public fun impacts(
        field: FieldInfo,
        state: IntBlockTermState,
        @Suppress("UNUSED_PARAMETER") flags: Int = 0,
    ): ImpactsEnum = ArrayPostingsEnum(postings(field, state))

    /** Decodes the whole posting list of the term described by [state]. */
    public fun postings(field: FieldInfo, state: IntBlockTermState): TermPostings {
        val hasFreqs = field.indexOptions.hasFreqs
        val hasPositions = field.indexOptions.hasPositions
        val hasOffsets = field.indexOptions.hasOffsets
        val hasPayloads = field.storePayloads
        val docFreq = state.docFreq
        val docs = IntArray(docFreq)
        val freqs = if (hasFreqs) IntArray(docFreq) else null
        val blockImpacts: List<BlockImpacts>?
        if (docFreq == 1) {
            docs[0] = state.singletonDocId
            val singleFreq = if (hasFreqs) state.totalTermFreq.toInt().coerceAtLeast(1) else 1
            freqs?.set(0, singleFreq)
            blockImpacts = listOf(BlockImpacts(state.singletonDocId, listOf(StoreImpact(singleFreq, 1L))))
        } else {
            blockImpacts = readDocs(state, docs, freqs, hasFreqs, hasPositions, hasOffsets || hasPayloads)
        }
        if (!hasPositions) return TermPostings(docs, freqs, null, null, null, null, blockImpacts)
        val ttf = state.totalTermFreq.toInt()
        val posDeltas = IntArray(ttf)
        val payloadLengths = if (hasPayloads) IntArray(ttf) else null
        val payloadData = if (hasPayloads) arrayOfNulls<ByteArray>(ttf) else null
        val offsetDeltas = if (hasOffsets) IntArray(ttf) else null
        val offsetLengths = if (hasOffsets) IntArray(ttf) else null
        val pos = posIn!!
        pos.seek(state.posStartFp)
        payIn?.seek(state.payStartFp)
        val numBlocks = ttf / blockSize
        val block = IntArray(blockSize)
        for (b in 0 until numBlocks) {
            val base = b * blockSize
            pfor.decode(pos, block)
            block.copyInto(posDeltas, base)
            if (hasPayloads) {
                pfor.decode(payIn!!, block)
                block.copyInto(payloadLengths!!, base)
                val bytes = ByteArray(payIn.readVInt()).also { payIn.readBytes(it, 0, it.size) }
                var o = 0
                for (i in 0 until blockSize) {
                    val n = payloadLengths[base + i]
                    payloadData!![base + i] = if (n == 0) null else bytes.copyOfRange(o, o + n)
                    o += n
                }
            }
            if (hasOffsets) {
                pfor.decode(payIn!!, block)
                block.copyInto(offsetDeltas!!, base)
                pfor.decode(payIn, block)
                block.copyInto(offsetLengths!!, base)
            }
        }
        var payloadLength = 0
        var offsetLength = 0
        for (i in numBlocks * blockSize until ttf) {
            if (hasPayloads) {
                val code = pos.readVInt()
                if (code and 1 != 0) payloadLength = pos.readVInt()
                posDeltas[i] = code ushr 1
                payloadData!![i] = if (payloadLength == 0) null else ByteArray(payloadLength).also { pos.readBytes(it, 0, payloadLength) }
            } else {
                posDeltas[i] = pos.readVInt()
            }
            if (hasOffsets) {
                val code = pos.readVInt()
                if (code and 1 != 0) offsetLength = pos.readVInt()
                offsetDeltas!![i] = code ushr 1
                offsetLengths!![i] = offsetLength
            }
        }
        // Positions and start offsets are deltas that restart with each document.
        val positions = IntArray(ttf)
        val starts = if (hasOffsets) IntArray(ttf) else null
        val ends = if (hasOffsets) IntArray(ttf) else null
        var k = 0
        for (d in 0 until docFreq) {
            var position = 0
            var start = 0
            repeat(freqs!![d]) {
                position += posDeltas[k]
                positions[k] = position
                if (hasOffsets) {
                    start += offsetDeltas!![k]
                    starts!![k] = start
                    ends!![k] = start + offsetLengths!![k]
                }
                k++
            }
        }
        return TermPostings(docs, freqs, positions, starts, ends, payloadData?.toList(), blockImpacts)
    }

    private fun readDocs(state: IntBlockTermState, docs: IntArray, freqs: IntArray?, hasFreqs: Boolean, hasPositions: Boolean, hasPayOrOffsets: Boolean): List<BlockImpacts> {
        val input = docIn
        input.seek(state.docStartFp)
        val docFreq = state.docFreq
        val numFull = docFreq / blockSize
        var prev = -1
        var upto = 0
        val block = IntArray(blockSize)
        val blocks = ArrayList<BlockImpacts>(numFull + 1)
        for (b in 0 until numFull) {
            if (b % Lucene104PostingsFormat.LEVEL1_FACTOR == 0 && b + Lucene104PostingsFormat.LEVEL1_FACTOR <= numFull) {
                input.readVInt() // level-1 doc delta
                input.readVLong() // level-1 length
                if (hasFreqs) {
                    val skipBytes = (input.readShort().toInt() and 0xFFFF) - 2
                    input.readShort() // impact bytes
                    input.skipBytes(skipBytes.toLong())
                }
            }
            input.readVLong() // skip bytes
            readVLong15(input) // block doc delta
            readVLong15(input) // block length
            var decodedImpacts: List<StoreImpact>? = null
            if (hasFreqs) {
                val impactLen = input.readVLong().toInt()
                if (impactLen > 0) {
                    val impactBytes = ByteArray(impactLen)
                    input.readBytes(impactBytes, 0, impactLen)
                    decodedImpacts = readImpacts(impactBytes)
                }
                if (hasPositions) {
                    input.readVLong()
                    input.readByte()
                    if (hasPayOrOffsets) {
                        input.readVLong()
                        input.readVInt()
                    }
                }
            }
            val encoding = input.readByte().toInt()
            when {
                encoding == 0 -> for (i in 0 until blockSize) docs[upto + i] = prev + 1 + i
                encoding > 0 && layout.deltaPacked -> {
                    layout.forCodec.decodeDeltas(encoding, input, prev, block)
                    block.copyInto(docs, upto, 0, blockSize)
                }
                encoding > 0 -> {
                    layout.forCodec.decode(encoding, input, block)
                    var d = prev
                    for (i in 0 until blockSize) {
                        d += block[i]
                        docs[upto + i] = d
                    }
                }
                else -> {
                    val numLongs = -encoding
                    var i = 0
                    for (w in 0 until numLongs) {
                        var word = input.readLong()
                        while (word != 0L) {
                            docs[upto + i++] = prev + 1 + (w shl 6) + word.countTrailingZeroBits()
                            word = word and (word - 1)
                        }
                    }
                    if (i != blockSize) throw CorruptIndexException("bit set block holds $i docs, expected $blockSize")
                }
            }
            if (hasFreqs) {
                pfor.decode(input, block)
                block.copyInto(freqs!!, upto)
            }
            val blockEndDoc = docs[upto + blockSize - 1]
            val finalImpacts = if (!decodedImpacts.isNullOrEmpty()) {
                decodedImpacts
            } else {
                var maxFreq = 1
                if (hasFreqs) {
                    for (i in upto until upto + blockSize) {
                        if (freqs!![i] > maxFreq) maxFreq = freqs[i]
                    }
                }
                listOf(StoreImpact(maxFreq, 1L))
            }
            blocks.add(BlockImpacts(blockEndDoc, finalImpacts))
            upto += blockSize
            prev = blockEndDoc
        }
        val tail = docFreq - upto
        if (tail > 0) {
            val values = GroupVInt.read(input, tail)
            var d = prev
            var tailMaxFreq = 1
            for (i in 0 until tail) {
                if (hasFreqs) {
                    val v = values[i]
                    d += v ushr 1
                    docs[upto + i] = d
                    val f = if (v and 1 != 0) 1 else input.readVInt()
                    freqs!![upto + i] = f
                    if (f > tailMaxFreq) tailMaxFreq = f
                } else {
                    d += values[i]
                    docs[upto + i] = d
                }
            }
            blocks.add(BlockImpacts(docs[docFreq - 1], listOf(StoreImpact(tailMaxFreq, 1L))))
        }
        return blocks
    }

    private fun readImpacts(bytes: ByteArray): List<StoreImpact> {
        val inp = ByteArrayDataInput(bytes)
        val out = ArrayList<StoreImpact>()
        var freq = 0
        var norm = 0L
        while (inp.position < bytes.size) {
            val code = inp.readVInt()
            freq += 1 + (code ushr 1)
            norm += if ((code and 1) != 0) 1L + inp.readZLong() else 1L
            out.add(StoreImpact(freq, norm))
        }
        return out
    }

    override fun close() {
        docIn.close()
        posIn?.close()
        payIn?.close()
    }

    internal companion object {
        fun readVLong15(input: DataInput): Long {
            val s = input.readShort().toInt()
            return if (s >= 0) s.toLong() else (s and 0x7FFF).toLong() or (input.readVLong() shl 15)
        }
    }
}
