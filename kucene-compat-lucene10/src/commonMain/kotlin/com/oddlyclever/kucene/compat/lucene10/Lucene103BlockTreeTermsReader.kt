package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LZ4
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.TrieReader
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput

/** Constants of the Lucene 10.3+ block-tree terms dictionary. */
public object Lucene103BlockTree {
    public const val TERMS_EXTENSION: String = "tim"
    public const val TERMS_INDEX_EXTENSION: String = "tip"
    public const val TERMS_META_EXTENSION: String = "tmd"
    internal const val TERMS_CODEC_NAME = "BlockTreeTermsDict"
    internal const val TERMS_INDEX_CODEC_NAME = "BlockTreeTermsIndex"
    internal const val TERMS_META_CODEC_NAME = "BlockTreeTermsMeta"
    internal const val VERSION_CURRENT = 0
}

/** A term with its statistics and postings metadata, as the dictionary lists it. */
public class TermEntry(public val term: ByteArray, public val state: IntBlockTermState)

/** One field's terms: statistics, the term range, and where its trie lives in the `.tip` file. */
public class FieldTerms internal constructor(
    public val field: FieldInfo,
    public val numTerms: Long,
    public val sumTotalTermFreq: Long,
    public val sumDocFreq: Long,
    public val docCount: Int,
    public val minTerm: ByteArray,
    public val maxTerm: ByteArray,
    internal val indexStart: Long,
    internal val rootFp: Long,
    internal val indexEnd: Long,
)

/**
 * Reads a Lucene 10.3+ block-tree terms dictionary (`.tim`, `.tip`, `.tmd`), compatible with Lucene's
 * `Lucene103BlockTreeTermsReader`, delegating per-term postings metadata to [postings].
 *
 * Terms sit in blocks grouped by shared prefix; a block lists terms and pointers to sub-blocks, with
 * suffixes optionally compressed (LZ4 or a lowercase-ASCII packing). The prefix trie in `.tip` maps each
 * block prefix to its block, so [seekExact] reads a single block.
 */
public class Lucene103BlockTreeTermsReader(
    dir: Directory,
    segment: SegmentInfo,
    fieldInfos: FieldInfos,
    private val segmentSuffix: String,
    public val postings: Lucene104PostingsReader,
) : AutoCloseable {
    private val termsIn: IndexInput
    private val indexIn: IndexInput
    private val fields = LinkedHashMap<String, FieldTerms>()

    init {
        termsIn = dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene103BlockTree.TERMS_EXTENSION))
        val version = CodecUtil.checkIndexHeader(termsIn, Lucene103BlockTree.TERMS_CODEC_NAME, 0, Lucene103BlockTree.VERSION_CURRENT, segment.id, segmentSuffix)
        indexIn = dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene103BlockTree.TERMS_INDEX_EXTENSION))
        CodecUtil.checkIndexHeader(indexIn, Lucene103BlockTree.TERMS_INDEX_CODEC_NAME, version, version, segment.id, segmentSuffix)
        var indexLength = -1L
        var termsLength = -1L
        dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, Lucene103BlockTree.TERMS_META_EXTENSION)).use { meta ->
            CodecUtil.checkIndexHeader(meta, Lucene103BlockTree.TERMS_META_CODEC_NAME, version, version, segment.id, segmentSuffix)
            postings.init(meta)
            val numFields = meta.readVInt()
            if (numFields < 0) throw CorruptIndexException("invalid numFields: $numFields")
            repeat(numFields) {
                val number = meta.readVInt()
                val numTerms = meta.readVLong()
                if (numTerms <= 0) throw CorruptIndexException("Illegal numTerms for field number: $number")
                val info = fieldInfos.byNumber(number) ?: throw CorruptIndexException("invalid field number: $number")
                val sumTotalTermFreq = meta.readVLong()
                val sumDocFreq = if (info.indexOptions == IndexOptions.Docs) sumTotalTermFreq else meta.readVLong()
                val docCount = meta.readVInt()
                val minTerm = readBytes(meta)
                val maxTerm = readBytes(meta)
                if (docCount < 0 || docCount > segment.maxDoc) throw CorruptIndexException("invalid docCount: $docCount maxDoc: ${segment.maxDoc}")
                val indexStart = meta.readVLong()
                val rootFp = meta.readVLong()
                val indexEnd = meta.readVLong()
                if (fields.put(info.name, FieldTerms(info, numTerms, sumTotalTermFreq, sumDocFreq, docCount, minTerm, maxTerm, indexStart, rootFp, indexEnd)) != null) {
                    throw CorruptIndexException("duplicate field: ${info.name}")
                }
            }
            indexLength = meta.readLong()
            termsLength = meta.readLong()
            CodecUtil.checkFooter(meta)
        }
        if (indexIn.length != indexLength) throw CorruptIndexException("tip length should be $indexLength bytes, but is ${indexIn.length}")
        if (termsIn.length != termsLength) throw CorruptIndexException("tim length should be $termsLength bytes, but is ${termsIn.length}")
        CodecUtil.retrieveChecksum(indexIn)
        CodecUtil.retrieveChecksum(termsIn)
    }

    /** Fields that have terms, by name. */
    public val fieldNames: Set<String> get() = fields.keys

    /** Iterates indexed field names in dictionary order, matching Lucene's `FieldsProducer.iterator`. */
    public fun iterator(): Iterator<String> = fields.keys.iterator()

    /** Returns the number of indexed fields in this terms dictionary, matching Lucene's `FieldsProducer.size`. */
    public fun size(): Int = fields.size

    /**
     * Verifies CRC-32 checksum integrity of `.tim`, `.tip`, and postings files, matching Lucene's
     * `Lucene103BlockTreeTermsReader.checkIntegrity`.
     */
    public fun checkIntegrity() {
        CodecUtil.checksumEntireFile(termsIn)
        CodecUtil.checksumEntireFile(indexIn)
        postings.checkIntegrity()
    }

    /** Returns the terms of [field], or null if it has none. */
    public fun terms(field: String): FieldTerms? = fields[field]

    /** Returns every term of [terms] in order, with its statistics and postings metadata. */
    public fun allTerms(terms: FieldTerms): List<TermEntry> {
        val out = ArrayList<TermEntry>()
        val root = TrieReader(indexIn.slice("trie index", terms.indexStart, terms.indexEnd - terms.indexStart), terms.rootFp).root
        readBlockFamily(terms.field, root.outputFp, ByteArray(0), out)
        return out
    }

    /** Returns [term]'s entry in [terms], or null if the field does not contain it. */
    public fun seekExact(terms: FieldTerms, term: ByteArray): TermEntry? {
        val trie = TrieReader(indexIn.slice("trie index", terms.indexStart, terms.indexEnd - terms.indexStart), terms.rootFp)
        var node = trie.root
        var best = node
        var depth = 0
        var bestDepth = 0
        while (depth < term.size) {
            node = trie.child(node, term[depth].toInt() and 0xFF) ?: break
            depth++
            if (node.hasOutput) {
                best = node
                bestDepth = depth
            }
        }
        var fp = best.outputFp
        if (best.floorDataFp != -1L && term.size > bestDepth) {
            val floor = trie.seekToFloorData(best)
            var numFollow = floor.readVInt()
            var nextLabel = floor.readByte().toInt() and 0xFF
            val target = term[bestDepth].toInt() and 0xFF
            val base = fp
            while (target >= nextLabel) {
                val code = floor.readVLong()
                fp = base + (code ushr 1)
                numFollow--
                nextLabel = if (numFollow == 0) 256 else floor.readByte().toInt() and 0xFF
            }
        }
        val prefix = term.copyOf(bestDepth)
        val block = loadBlock(fp, terms.field)
        for (entry in block.entries) {
            if (entry.subBlockFp == -1L) {
                val full = prefix + entry.suffix
                if (full.contentEquals(term)) return TermEntry(full, entry.state!!)
            }
        }
        return null
    }

    private class Entry(val suffix: ByteArray, val subBlockFp: Long, val state: IntBlockTermState?)

    private class Block(val entries: List<Entry>, val isLastInFloor: Boolean, val endFp: Long)

    /** Reads the block at [fp] and its following floor blocks, recursing into sub-blocks in order. */
    private fun readBlockFamily(field: FieldInfo, fp: Long, prefix: ByteArray, out: MutableList<TermEntry>) {
        var blockFp = fp
        while (true) {
            val block = loadBlock(blockFp, field)
            for (entry in block.entries) {
                val term = prefix + entry.suffix
                if (entry.subBlockFp == -1L) out += TermEntry(term, entry.state!!) else readBlockFamily(field, entry.subBlockFp, term, out)
            }
            if (block.isLastInFloor) return
            blockFp = block.endFp
        }
    }

    private fun loadBlock(fp: Long, field: FieldInfo): Block {
        val input = termsIn
        input.seek(fp)
        val code = input.readVInt()
        val entCount = code ushr 1
        val isLastInFloor = code and 1 != 0
        val codeL = input.readVLong()
        val isLeaf = codeL and 0x04L != 0L
        val numSuffixBytes = (codeL ushr 3).toInt()
        val suffixBytes = ByteArray(numSuffixBytes)
        when (val alg = (codeL and 0x03L).toInt()) {
            0 -> input.readBytes(suffixBytes, 0, numSuffixBytes)
            1 -> decompressLowercaseAscii(input, suffixBytes, numSuffixBytes)
            2 -> LZ4.decompress(input, numSuffixBytes, suffixBytes, 0)
            else -> throw CorruptIndexException("Illegal code for a compression algorithm: $alg")
        }
        var numSuffixLengthBytes = input.readVInt()
        val allEqual = numSuffixLengthBytes and 1 != 0
        numSuffixLengthBytes = numSuffixLengthBytes ushr 1
        val suffixLengthBytes = ByteArray(numSuffixLengthBytes)
        if (allEqual) suffixLengthBytes.fill(input.readByte()) else input.readBytes(suffixLengthBytes, 0, numSuffixLengthBytes)
        val statBytes = ByteArray(input.readVInt()).also { input.readBytes(it, 0, it.size) }
        val metaBytes = ByteArray(input.readVInt()).also { input.readBytes(it, 0, it.size) }
        val endFp = input.filePointer

        val suffixes = ByteArrayDataInput(suffixBytes)
        val lengths = ByteArrayDataInput(suffixLengthBytes)
        val stats = ByteArrayDataInput(statBytes)
        val metadata = ByteArrayDataInput(metaBytes)
        val entries = ArrayList<Entry>(entCount)
        var singletonRun = 0
        var absolute = true
        var state = IntBlockTermState()
        repeat(entCount) {
            val subBlock: Boolean
            val suffixLength: Int
            var subCode = 0L
            if (isLeaf) {
                suffixLength = lengths.readVInt()
                subBlock = false
            } else {
                val c = lengths.readVInt()
                suffixLength = c ushr 1
                subBlock = c and 1 != 0
            }
            val suffix = ByteArray(suffixLength).also { suffixes.readBytes(it, 0, suffixLength) }
            if (subBlock) {
                subCode = lengths.readVLong()
                entries += Entry(suffix, fp - subCode, null)
            } else {
                val next = state.copy()
                if (singletonRun > 0) {
                    next.docFreq = 1
                    next.totalTermFreq = 1
                    singletonRun--
                } else {
                    val token = stats.readVInt()
                    if (token and 1 == 1) {
                        next.docFreq = 1
                        next.totalTermFreq = 1
                        singletonRun = token ushr 1
                    } else {
                        next.docFreq = token ushr 1
                        next.totalTermFreq = if (field.indexOptions == IndexOptions.Docs) next.docFreq.toLong() else next.docFreq + stats.readVLong()
                    }
                }
                postings.decodeTerm(metadata, field, next, absolute)
                absolute = false
                state = next
                entries += Entry(suffix, -1, next)
            }
        }
        return Block(entries, isLastInFloor, endFp)
    }

    override fun close() {
        termsIn.close()
        indexIn.close()
        postings.close()
    }

    internal companion object {
        fun readBytes(input: DataInput): ByteArray {
            val n = input.readVInt()
            if (n < 0) throw CorruptIndexException("invalid bytes length: $n")
            return ByteArray(n).also { input.readBytes(it, 0, n) }
        }

        fun decompressLowercaseAscii(input: DataInput, out: ByteArray, len: Int) {
            val saved = len ushr 2
            val compressedLen = len - saved
            input.readBytes(out, 0, compressedLen)
            for (i in 0 until saved) {
                out[compressedLen + i] = (((out[i].toInt() and 0xC0) ushr 2) or ((out[saved + i].toInt() and 0xC0) ushr 4) or
                    ((out[(saved shl 1) + i].toInt() and 0xC0) ushr 6)).toByte()
            }
            for (i in 0 until len) {
                val b = out[i].toInt()
                out[i] = (((b and 0x1F) or 0x20 or ((b and 0x20) shl 1)) - 1).toByte()
            }
            var i = 0
            repeat(input.readVInt()) {
                i += input.readByte().toInt() and 0xFF
                out[i] = input.readByte()
            }
        }
    }
}
