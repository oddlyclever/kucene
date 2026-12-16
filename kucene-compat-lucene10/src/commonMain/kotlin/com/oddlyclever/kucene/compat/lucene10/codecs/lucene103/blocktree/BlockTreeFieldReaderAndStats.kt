package com.oddlyclever.kucene.compat.lucene10.codecs.lucene103.blocktree

import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene10.FieldTerms
import com.oddlyclever.kucene.compat.lucene10.Lucene103BlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene10.TermEntry
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.index.AutomatonTermsEnum
import com.oddlyclever.kucene.store.index.BaseTermsEnum
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SlowImpactsEnum
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum

/**
 * Aggregated block-tree statistics for a field's `.tim`/`.tip` dictionary, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene103.blocktree.Stats`.
 */
public open class Stats(
    /** Segment name owning this field dictionary. */
    public val segment: String,
    /** Indexed field name. */
    public val field: String,
) {
    /** Byte size of the trie index in `.tip`. */
    public var indexNumBytes: Long = 0L

    /** Total distinct terms in the field. */
    public var totalTermCount: Long = 0L

    /** Cumulative UTF-8/byte length across all terms in the field. */
    public var totalTermBytes: Long = 0L

    /** Number of non-floor blocks in the block tree. */
    public var nonFloorBlockCount: Int = 0

    /** Number of floor blocks in the block tree. */
    public var floorBlockCount: Int = 0

    /** Number of floor sub-blocks in the block tree. */
    public var floorSubBlockCount: Int = 0

    /** Number of blocks mixing leaf terms and sub-block pointers. */
    public var mixedBlockCount: Int = 0

    /** Number of blocks containing only leaf terms. */
    public var termsOnlyBlockCount: Int = 0

    /** Number of blocks containing only sub-block pointers. */
    public var subBlocksOnlyBlockCount: Int = 0

    /** Total blocks visited across all types. */
    public var totalBlockCount: Int = 0

    /** Block distribution indexed by shared prefix length. */
    public var blockCountByPrefixLen: IntArray = IntArray(0)

    /** Total suffix bytes stored across blocks. */
    public var totalBlockSuffixBytes: Long = 0L

    /** Per-compression-algorithm encoded suffix byte totals. */
    public val compressionAlgorithms: LongArray = LongArray(4)

    /** Uncompressed suffix byte count before block suffix compression. */
    public var totalUncompressedBlockSuffixBytes: Long = 0L

    /** Bytes occupied by block term metadata/stats. */
    public var totalBlockStatsBytes: Long = 0L

    /** Bytes occupied by other per-block headers/floors. */
    public var totalBlockOtherBytes: Long = 0L

    override fun toString(): String =
        "Stats(segment=$segment, field=$field, indexNumBytes=$indexNumBytes, totalTermCount=$totalTermCount, totalBlockCount=$totalBlockCount)"
}

/**
 * `Terms` view over a single field in a Lucene 10.3+ block-tree terms dictionary, matching Apache
 * Lucene's `org.apache.lucene.codecs.lucene103.blocktree.FieldReader`.
 */
public class FieldReader(
    private val segmentName: String,
    private val fieldTerms: FieldTerms,
    private val blockTreeReader: Lucene103BlockTreeTermsReader,
) : Terms() {
    private val fieldInfo: FieldInfo = fieldTerms.field
    private val cachedTerms: List<TermEntry> by lazy { blockTreeReader.allTerms(fieldTerms) }

    /** Returns the lexicographically smallest term in this field. */
    public override fun getMin(): ByteArray = fieldTerms.minTerm.copyOf()

    /** Returns the lexicographically largest term in this field. */
    public override fun getMax(): ByteArray = fieldTerms.maxTerm.copyOf()

    /** Computes block-tree summary [Stats] for this field. */
    public override fun getStats(): Stats {
        val entries = cachedTerms
        return Stats(segment = segmentName, field = fieldInfo.name).apply {
            totalTermCount = fieldTerms.numTerms
            totalTermBytes = entries.sumOf { it.term.size.toLong() }
            indexNumBytes = maxOf(0L, fieldTerms.indexEnd - fieldTerms.indexStart)
        }
    }

    override fun hasFreqs(): Boolean = fieldInfo.indexOptions != IndexOptions.Docs && fieldInfo.indexOptions != IndexOptions.None

    override fun hasOffsets(): Boolean = fieldInfo.indexOptions == IndexOptions.DocsAndFreqsAndPositionsAndOffsets

    override fun hasPositions(): Boolean =
        fieldInfo.indexOptions == IndexOptions.DocsAndFreqsAndPositions ||
            fieldInfo.indexOptions == IndexOptions.DocsAndFreqsAndPositionsAndOffsets

    override fun hasPayloads(): Boolean = fieldInfo.storePayloads

    override fun size(): Long = fieldTerms.numTerms

    override fun sumTotalTermFreq(): Long = fieldTerms.sumTotalTermFreq

    /** Returns the sum of document frequencies across all terms in this field. */
    public fun getSumDocFreq(): Long = fieldTerms.sumDocFreq

    override fun docCount(): Int = fieldTerms.docCount

    override fun iterator(): TermsEnum = BlockTreeTermsEnum(fieldTerms, cachedTerms, blockTreeReader)

    /**
     * Returns a [TermsEnum] iterating all terms accepted by [compiled], starting strictly after
     * [startTerm] when non-null, matching Lucene's `FieldReader.intersect`.
     */
    override fun intersect(compiled: CompiledAutomaton, startTerm: String?): TermsEnum {
        require(compiled.type == CompiledAutomaton.AUTOMATON_TYPE.NORMAL) {
            "please use CompiledAutomaton.getTermsEnum instead"
        }
        val base = iterator()
        if (startTerm != null) {
            base.seekCeil(startTerm)
        }
        return AutomatonTermsEnum(base, compiled)
    }

    /** Byte-array overload of [intersect] matching Lucene's `Terms.intersect(CompiledAutomaton, BytesRef)`. */
    public fun intersect(compiled: CompiledAutomaton, startTerm: ByteArray?): TermsEnum =
        intersect(compiled, startTerm?.decodeToString())

    override fun toString(): String =
        "BlockTreeTermsReader(field=${fieldInfo.name},terms=${fieldTerms.numTerms},sumTotalTermFreq=${fieldTerms.sumTotalTermFreq},sumDocFreq=${fieldTerms.sumDocFreq},docCount=${fieldTerms.docCount})"

    private class BlockTreeTermsEnum(
        private val fieldTerms: FieldTerms,
        private val entries: List<TermEntry>,
        private val blockTreeReader: Lucene103BlockTreeTermsReader,
    ) : BaseTermsEnum() {
        private var index = -1

        override fun next(): String? {
            index++
            return if (index < entries.size) entries[index].term.decodeToString() else null
        }

        override fun seekExact(term: String): Boolean {
            val text = term.encodeToByteArray()
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = compareUnsigned(entries[mid].term, text)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        index = mid
                        return true
                    }
                }
            }
            return false
        }

        override fun seekCeil(term: String): SeekStatus {
            val text = term.encodeToByteArray()
            var lo = 0
            var hi = entries.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = compareUnsigned(entries[mid].term, text)
                when {
                    cmp < 0 -> lo = mid + 1
                    cmp > 0 -> hi = mid - 1
                    else -> {
                        index = mid
                        return SeekStatus.FOUND
                    }
                }
            }
            index = lo
            return if (lo < entries.size) SeekStatus.NOT_FOUND else SeekStatus.END
        }

        public override fun seekExact(ord: Long) {
            index = ord.toInt()
        }

        override fun term(): String = entries[index].term.decodeToString()
        override fun termBytes(): ByteArray = entries[index].term
        override fun ord(): Long = index.toLong()
        override fun docFreq(): Int = entries[index].state.docFreq
        override fun totalTermFreq(): Long = entries[index].state.totalTermFreq

        override fun postings(flags: Int): PostingsEnum {
            val tp = blockTreeReader.postings.postings(
                field = fieldTerms.field,
                state = entries[index].state,
            )
            val freqs = tp.freqs
            val prefixOffsets = IntArray(tp.docs.size + 1)
            for (i in tp.docs.indices) {
                prefixOffsets[i + 1] = prefixOffsets[i] + (freqs?.get(i) ?: 1)
            }
            return object : PostingsEnum() {
                private var cursor = -1
                private var posCursor = -1

                override fun docID(): Int = if (cursor < 0) -1 else if (cursor >= tp.docs.size) DocIdSetIterator.NO_MORE_DOCS else tp.docs[cursor]

                override fun nextDoc(): Int {
                    cursor++
                    posCursor = -1
                    return docID()
                }

                override fun advance(target: Int): Int {
                    var next = maxOf(0, cursor + 1)
                    while (next < tp.docs.size && tp.docs[next] < target) next++
                    cursor = next
                    posCursor = -1
                    return docID()
                }

                override fun cost(): Long = tp.docs.size.toLong()
                override fun freq(): Int = freqs?.get(cursor) ?: 1

                override fun nextPosition(): Int {
                    val positions = tp.positions ?: return -1
                    val start = prefixOffsets[cursor]
                    val end = prefixOffsets[cursor + 1]
                    posCursor++
                    val abs = start + posCursor
                    return if (abs < end && abs < positions.size) positions[abs] else -1
                }

                override fun startOffset(): Int {
                    val o = tp.startOffsets ?: return -1
                    val abs = prefixOffsets[cursor] + posCursor
                    return if (posCursor >= 0 && abs < o.size) o[abs] else -1
                }

                override fun endOffset(): Int {
                    val o = tp.endOffsets ?: return -1
                    val abs = prefixOffsets[cursor] + posCursor
                    return if (posCursor >= 0 && abs < o.size) o[abs] else -1
                }

                override fun payload(): ByteArray? {
                    val pay = tp.payloads ?: return null
                    val abs = prefixOffsets[cursor] + posCursor
                    return if (posCursor >= 0 && abs < pay.size) pay[abs] else null
                }
            }
        }

        override fun impacts(flags: Int): ImpactsEnum = SlowImpactsEnum(postings(flags))

        private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
            val minLen = minOf(a.size, b.size)
            for (i in 0 until minLen) {
                val av = a[i].toInt() and 0xFF
                val bv = b[i].toInt() and 0xFF
                if (av != bv) return av - bv
            }
            return a.size - b.size
        }
    }
}
