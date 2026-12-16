package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LZ4
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.TrieOutput
import com.oddlyclever.kucene.compat.lucene.TrieWriter
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexOutput

/**
 * Writes a Lucene 10.3+ block-tree terms dictionary, byte-compatible with Lucene's
 * `Lucene103BlockTreeTermsWriter` using [Lucene104PostingsWriter] for the postings.
 *
 * Terms are fed in sorted order per field. Whenever 25 or more pending entries share a prefix that the
 * next term no longer shares, they are written as one block (or several "floor" blocks keyed by the
 * next byte, when more than 48), and replaced by a single pending pointer to that block. Each block's
 * suffixes may be LZ4- or lowercase-ASCII-compressed when that saves space. The prefix of every block
 * goes into a trie in `.tip`, written with [TrieWriter].
 */
public class Lucene103BlockTreeTermsWriter(
    dir: Directory,
    segment: SegmentInfo,
    segmentSuffix: String,
    private val postingsWriter: Lucene104PostingsWriter,
    private val minItemsInBlock: Int = 25,
    private val maxItemsInBlock: Int = 48,
) : AutoCloseable {
    private val maxDoc = segment.maxDoc
    private val termsOut: IndexOutput = dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene103BlockTree.TERMS_EXTENSION))
    private val indexOut: IndexOutput = dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene103BlockTree.TERMS_INDEX_EXTENSION))
    private val metaOut: IndexOutput = dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene103BlockTree.TERMS_META_EXTENSION))
    private val fieldMetas = ArrayList<ByteArray>()

    init {
        require(minItemsInBlock > 1 && minItemsInBlock <= maxItemsInBlock && 2 * (minItemsInBlock - 1) <= maxItemsInBlock) { "invalid block sizes" }
        val version = Lucene103BlockTree.VERSION_CURRENT
        CodecUtil.writeIndexHeader(termsOut, Lucene103BlockTree.TERMS_CODEC_NAME, version, segment.id, segmentSuffix)
        CodecUtil.writeIndexHeader(indexOut, Lucene103BlockTree.TERMS_INDEX_CODEC_NAME, version, segment.id, segmentSuffix)
        CodecUtil.writeIndexHeader(metaOut, Lucene103BlockTree.TERMS_META_CODEC_NAME, version, segment.id, segmentSuffix)
        postingsWriter.init(metaOut)
    }

    /**
     * Writes [terms] of [field], in strictly increasing unsigned byte order, each with its postings.
     * [norms] returns a document's norm for impact computation, or null if it has none.
     */
    public fun writeField(field: FieldInfo, terms: Sequence<Pair<ByteArray, TermPostings>>, norms: ((Int) -> Long?)? = null) {
        val writer = TermsWriter(field)
        for ((term, postings) in terms) writer.write(term, postings, norms)
        writer.finish()
    }

    private open class PendingEntry(val isTerm: Boolean)

    private class PendingTerm(val termBytes: ByteArray, val state: IntBlockTermState) : PendingEntry(true)

    private class PendingBlock(
        val prefix: ByteArray,
        val fp: Long,
        val hasTerms: Boolean,
        val isFloor: Boolean,
        val floorLeadByte: Int,
        var subIndices: MutableList<List<Pair<ByteArray, TrieOutput>>>?,
    ) : PendingEntry(false) {
        var index: List<Pair<ByteArray, TrieOutput>> = emptyList()

        fun compileIndex(blocks: List<PendingBlock>) {
            var floorData: ByteArray? = null
            if (isFloor) {
                val scratch = ByteArrayDataOutput()
                scratch.writeVInt(blocks.size - 1)
                for (i in 1 until blocks.size) {
                    val sub = blocks[i]
                    scratch.writeByte(sub.floorLeadByte.toByte())
                    scratch.writeVLong(((sub.fp - fp) shl 1) or (if (sub.hasTerms) 1L else 0L))
                }
                floorData = scratch.toByteArray()
            }
            val entries = ArrayList<Pair<ByteArray, TrieOutput>>()
            entries += prefix to TrieOutput(fp, hasTerms, floorData)
            for (block in blocks) {
                block.subIndices?.forEach { entries.addAll(it) }
                block.subIndices = null
            }
            index = entries
        }
    }

    private class StatsWriter(private val out: DataOutput, private val hasFreqs: Boolean) {
        private var singletonCount = 0

        fun add(df: Int, ttf: Long) {
            if (df == 1 && (!hasFreqs || ttf == 1L)) {
                singletonCount++
            } else {
                finish()
                out.writeVInt(df shl 1)
                if (hasFreqs) out.writeVLong(ttf - df)
            }
        }

        fun finish() {
            if (singletonCount > 0) {
                out.writeVInt(((singletonCount - 1) shl 1) or 1)
                singletonCount = 0
            }
        }
    }

    private inner class TermsWriter(private val field: FieldInfo) {
        private var numTerms = 0L
        private val docsSeen = BooleanArray(maxDoc)
        private var sumTotalTermFreq = 0L
        private var sumDocFreq = 0L
        private var lastTerm = ByteArray(0)
        private var prefixStarts = IntArray(8)
        private val pending = ArrayList<PendingEntry>()
        private val newBlocks = ArrayList<PendingBlock>()
        private var firstPendingTerm: PendingTerm? = null
        private var lastPendingTerm: PendingTerm? = null
        private var compressionTable: LZ4.HighCompressionHashTable? = null

        private var suffixLengths = ByteArrayDataOutput()
        private var suffixes = ByteArrayDataOutput()
        private var stats = ByteArrayDataOutput()
        private var meta = ByteArrayDataOutput()

        init {
            postingsWriter.setField(field)
        }

        fun write(term: ByteArray, postings: TermPostings, norms: ((Int) -> Long?)?) {
            val state = writePostings(postings, norms) ?: return
            pushTerm(term)
            val pendingTerm = PendingTerm(term.copyOf(), state)
            pending += pendingTerm
            sumDocFreq += state.docFreq
            sumTotalTermFreq += state.totalTermFreq
            numTerms++
            if (firstPendingTerm == null) firstPendingTerm = pendingTerm
            lastPendingTerm = pendingTerm
        }

        private fun writePostings(postings: TermPostings, norms: ((Int) -> Long?)?): IntBlockTermState? {
            val hasFreqs = field.indexOptions.hasFreqs
            val hasPositions = field.indexOptions.hasPositions
            val hasOffsets = field.indexOptions.hasOffsets
            postingsWriter.startTerm(if (field.hasNorms) norms else null)
            var totalTermFreq = 0L
            var k = 0
            for (d in postings.docs.indices) {
                val doc = postings.docs[d]
                docsSeen[doc] = true
                val freq = if (hasFreqs) postings.freqs!![d] else -1
                if (hasFreqs) totalTermFreq += freq
                postingsWriter.startDoc(doc, freq)
                if (hasPositions) {
                    repeat(freq) {
                        postingsWriter.addPosition(
                            postings.positions!![k],
                            postings.payloads?.get(k),
                            if (hasOffsets) postings.startOffsets!![k] else -1,
                            if (hasOffsets) postings.endOffsets!![k] else -1,
                        )
                        k++
                    }
                }
                postingsWriter.finishDoc()
            }
            if (postings.docs.isEmpty()) return null
            val state = IntBlockTermState(docFreq = postings.docs.size, totalTermFreq = if (hasFreqs) totalTermFreq else -1)
            postingsWriter.finishTerm(state)
            return state
        }

        private fun pushTerm(text: ByteArray) {
            var prefixLength = 0
            val n = minOf(lastTerm.size, text.size)
            while (prefixLength < n && lastTerm[prefixLength] == text[prefixLength]) prefixLength++
            for (i in lastTerm.size - 1 downTo prefixLength) {
                val prefixTopSize = pending.size - prefixStarts[i]
                if (prefixTopSize >= minItemsInBlock) {
                    writeBlocks(i + 1, prefixTopSize)
                    prefixStarts[i] -= prefixTopSize - 1
                }
            }
            if (prefixStarts.size < text.size) prefixStarts = prefixStarts.copyOf(maxOf(text.size, prefixStarts.size * 2))
            for (i in prefixLength until text.size) prefixStarts[i] = pending.size
            lastTerm = text.copyOf()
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
                val suffixLeadLabel = if (ent is PendingTerm) {
                    if (ent.termBytes.size == prefixLength) -1 else ent.termBytes[prefixLength].toInt() and 0xFF
                } else {
                    (ent as PendingBlock).prefix[prefixLength].toInt() and 0xFF
                }
                if (suffixLeadLabel != lastSuffixLeadLabel) {
                    val itemsInBlock = i - nextBlockStart
                    if (itemsInBlock >= minItemsInBlock && end - nextBlockStart > maxItemsInBlock) {
                        val isFloor = itemsInBlock < count
                        newBlocks += writeBlock(prefixLength, isFloor, nextFloorLeadLabel, nextBlockStart, i, hasTerms, hasSubBlocks)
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
                newBlocks += writeBlock(prefixLength, isFloor, nextFloorLeadLabel, nextBlockStart, end, hasTerms, hasSubBlocks)
            }
            val firstBlock = newBlocks[0]
            firstBlock.compileIndex(newBlocks)
            repeat(count) { pending.removeAt(pending.size - 1) }
            pending += firstBlock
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
            val startFp = termsOut.filePointer
            val hasFloorLeadLabel = isFloor && floorLeadLabel != -1
            val numEntries = end - start
            var code = numEntries shl 1
            if (end == pending.size) code = code or 1
            termsOut.writeVInt(code)

            val isLeafBlock = !hasSubBlocks
            val subIndices: MutableList<List<Pair<ByteArray, TrieOutput>>>? = if (isLeafBlock) null else ArrayList()
            var absolute = true
            val statsWriter = StatsWriter(stats, field.indexOptions != IndexOptions.Docs)
            for (i in start until end) {
                val ent = pending[i]
                if (ent is PendingTerm) {
                    val suffix = ent.termBytes.size - prefixLength
                    suffixLengths.writeVInt(if (isLeafBlock) suffix else suffix shl 1)
                    suffixes.writeBytes(ent.termBytes, prefixLength, suffix)
                    statsWriter.add(ent.state.docFreq, ent.state.totalTermFreq)
                    postingsWriter.encodeTerm(meta, ent.state, absolute)
                    absolute = false
                } else {
                    val block = ent as PendingBlock
                    val suffix = block.prefix.size - prefixLength
                    suffixLengths.writeVInt((suffix shl 1) or 1)
                    suffixes.writeBytes(block.prefix, prefixLength, suffix)
                    suffixLengths.writeVLong(startFp - block.fp)
                    subIndices!!.add(block.index)
                }
            }
            statsWriter.finish()

            val suffixBytes = suffixes.toByteArray()
            var compressionCode = 0
            var compressed: ByteArray? = null
            if (suffixBytes.size > 2L * numEntries && prefixLength > 2) {
                if (suffixBytes.size > 6L * numEntries) {
                    val table = compressionTable ?: LZ4.HighCompressionHashTable().also { compressionTable = it }
                    val spare = ByteArrayDataOutput()
                    LZ4.compressWithDictionary(suffixBytes, 0, 0, suffixBytes.size, spare, table)
                    if (spare.size < suffixBytes.size - (suffixBytes.size ushr 2)) {
                        compressionCode = 2
                        compressed = spare.toByteArray()
                    }
                }
                if (compressionCode == 0) {
                    val spare = ByteArrayDataOutput()
                    if (compressLowercaseAscii(suffixBytes, spare)) {
                        compressionCode = 1
                        compressed = spare.toByteArray()
                    }
                }
            }
            var token = suffixBytes.size.toLong() shl 3
            if (isLeafBlock) token = token or 0x04
            token = token or compressionCode.toLong()
            termsOut.writeVLong(token)
            if (compressed == null) termsOut.writeBytes(suffixBytes) else termsOut.writeBytes(compressed)
            suffixes = ByteArrayDataOutput()

            val lengthBytes = suffixLengths.toByteArray()
            suffixLengths = ByteArrayDataOutput()
            if ((1 until lengthBytes.size).all { lengthBytes[it] == lengthBytes[0] }) {
                termsOut.writeVInt((lengthBytes.size shl 1) or 1)
                termsOut.writeByte(lengthBytes[0])
            } else {
                termsOut.writeVInt(lengthBytes.size shl 1)
                termsOut.writeBytes(lengthBytes)
            }
            val statBytes = stats.toByteArray()
            stats = ByteArrayDataOutput()
            termsOut.writeVInt(statBytes.size)
            termsOut.writeBytes(statBytes)
            val metaBytes = meta.toByteArray()
            meta = ByteArrayDataOutput()
            termsOut.writeVInt(metaBytes.size)
            termsOut.writeBytes(metaBytes)

            val prefix = ByteArray(prefixLength + if (hasFloorLeadLabel) 1 else 0)
            lastTerm.copyInto(prefix, 0, 0, prefixLength)
            if (hasFloorLeadLabel) prefix[prefixLength] = floorLeadLabel.toByte()
            return PendingBlock(prefix, startFp, hasTerms, isFloor, floorLeadLabel, subIndices)
        }

        fun finish() {
            if (numTerms == 0L) return
            pushTerm(ByteArray(0))
            pushTerm(ByteArray(0))
            writeBlocks(0, pending.size)
            val root = pending[0] as PendingBlock
            val out = ByteArrayDataOutput()
            out.writeVInt(field.number)
            out.writeVLong(numTerms)
            if (field.indexOptions != IndexOptions.Docs) out.writeVLong(sumTotalTermFreq)
            out.writeVLong(sumDocFreq)
            out.writeVInt(docsSeen.count { it })
            val first = firstPendingTerm!!.termBytes
            val last = lastPendingTerm!!.termBytes
            out.writeVInt(first.size)
            out.writeBytes(first)
            out.writeVInt(last.size)
            out.writeBytes(last)
            val rootEntry = root.index.first()
            TrieWriter.save(rootEntry.second, root.index.drop(1), out, indexOut)
            fieldMetas += out.toByteArray()
        }
    }

    override fun close() {
        metaOut.writeVInt(fieldMetas.size)
        for (m in fieldMetas) metaOut.writeBytes(m)
        CodecUtil.writeFooter(indexOut)
        metaOut.writeLong(indexOut.filePointer)
        CodecUtil.writeFooter(termsOut)
        metaOut.writeLong(termsOut.filePointer)
        CodecUtil.writeFooter(metaOut)
        metaOut.close()
        termsOut.close()
        indexOut.close()
        postingsWriter.close()
    }

    public companion object {
        /** Default minimum items permitted in a block-tree node (`25`). */
        public const val DEFAULT_MIN_BLOCK_SIZE: Int = 25

        /** Default maximum items permitted in a block-tree node (`48`). */
        public const val DEFAULT_MAX_BLOCK_SIZE: Int = 48

        /**
         * Validates `[minItemsInBlock, maxItemsInBlock]` constraints identically to Apache Lucene's
         * `Lucene103BlockTreeTermsWriter.validateSettings`.
         */
        public fun validateSettings(minItemsInBlock: Int, maxItemsInBlock: Int) {
            if (minItemsInBlock <= 1) {
                throw IllegalArgumentException("minItemsInBlock must be >= 2; got $minItemsInBlock")
            }
            if (minItemsInBlock > maxItemsInBlock) {
                throw IllegalArgumentException(
                    "maxItemsInBlock must be >= minItemsInBlock; got maxItemsInBlock=$maxItemsInBlock minItemsInBlock=$minItemsInBlock",
                )
            }
            if (2 * (minItemsInBlock - 1) > maxItemsInBlock) {
                throw IllegalArgumentException(
                    "maxItemsInBlock must be at least 2*(minItemsInBlock-1); got maxItemsInBlock=$maxItemsInBlock minItemsInBlock=$minItemsInBlock",
                )
            }
        }

        private fun isCompressible(b: Int): Boolean {
            val high3Bits = (b + 1) and 0x1F.inv()
            return high3Bits == 0x20 || high3Bits == 0x60
        }

        /** Lucene's `LowercaseAsciiCompression.compress`: returns false when the input does not qualify. */
        internal fun compressLowercaseAscii(input: ByteArray, out: DataOutput): Boolean {
            val len = input.size
            if (len < 8) return false
            val maxExceptions = len ushr 5
            var previousExceptionIndex = 0
            var numExceptions = 0
            for (i in 0 until len) {
                if (!isCompressible(input[i].toInt() and 0xFF)) {
                    while (i - previousExceptionIndex > 0xFF) {
                        ++numExceptions
                        previousExceptionIndex += 0xFF
                    }
                    if (++numExceptions > maxExceptions) return false
                    previousExceptionIndex = i
                }
            }
            val compressedLen = len - (len ushr 2)
            val tmp = ByteArray(len)
            for (i in 0 until len) {
                val b = (input[i].toInt() and 0xFF) + 1
                tmp[i] = ((b and 0x1F) or ((b and 0x40) ushr 1)).toByte()
            }
            var o = 0
            for (i in compressedLen until len) tmp[o] = (tmp[o++].toInt() or ((tmp[i].toInt() and 0x30) shl 2)).toByte()
            for (i in compressedLen until len) tmp[o] = (tmp[o++].toInt() or ((tmp[i].toInt() and 0x0C) shl 4)).toByte()
            for (i in compressedLen until len) tmp[o] = (tmp[o++].toInt() or ((tmp[i].toInt() and 0x03) shl 6)).toByte()
            out.writeBytes(tmp, 0, compressedLen)
            out.writeVInt(numExceptions)
            if (numExceptions > 0) {
                previousExceptionIndex = 0
                for (i in 0 until len) {
                    val b = input[i].toInt() and 0xFF
                    if (!isCompressible(b)) {
                        while (i - previousExceptionIndex > 0xFF) {
                            out.writeByte(0xFF.toByte())
                            previousExceptionIndex += 0xFF
                            out.writeByte(input[previousExceptionIndex])
                        }
                        out.writeByte((i - previousExceptionIndex).toByte())
                        previousExceptionIndex = i
                        out.writeByte(b.toByte())
                    }
                }
            }
            return true
        }
    }
}
