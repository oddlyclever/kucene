package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * The set of documents that have a value, in the block layout of Lucene's `IndexedDISI`, used by sparse
 * norms and doc values.
 *
 * Doc ids are grouped in blocks of 65536. Each non-empty block is written as ALL (every doc present),
 * DENSE (a 65536-bit set, preceded by a rank table) or SPARSE (the low 16 bits of each doc), followed by
 * a sentinel block for `Int.MAX_VALUE` and an optional jump table. The writer produces the same bytes
 * as Lucene's; the reader decodes the block list and ignores the jump table and rank tables, which only
 * speed up seeking.
 */
public object IndexedDisi {
    /** Rank table granularity Lucene uses by default: one entry per 512 docs. */
    public const val DEFAULT_DENSE_RANK_POWER: Byte = 9

    private const val BLOCK_SIZE = 65536
    private const val DENSE_BLOCK_LONGS = BLOCK_SIZE / 64
    private const val MAX_ARRAY_LENGTH = (1 shl 12) - 1
    private const val NO_MORE_DOCS = Int.MAX_VALUE

    /**
     * Writes the strictly increasing [docs] and returns the jump-table entry count to record alongside
     * the offset and length.
     *
     * @throws IllegalArgumentException if [denseRankPower] is not -1 or 7..15.
     */
    public fun write(docs: IntArray, out: IndexOutput, denseRankPower: Byte = DEFAULT_DENSE_RANK_POWER): Short {
        require(denseRankPower.toInt() == -1 || denseRankPower in 7..15) { "Acceptable values for denseRankPower are 7-15, or -1" }
        val origin = out.filePointer
        var jumps = IntArray(16)
        var totalCardinality = 0
        var lastBlock = 0
        var i = 0
        while (i < docs.size) {
            val block = docs[i] ushr 16
            var end = i
            while (end < docs.size && docs[end] ushr 16 == block) end++
            jumps = addJumps(jumps, out.filePointer - origin, totalCardinality, lastBlock, block + 1)
            lastBlock = block + 1
            flush(block, docs, i, end, denseRankPower, out)
            totalCardinality += end - i
            i = end
        }
        jumps = addJumps(jumps, out.filePointer - origin, totalCardinality, lastBlock, lastBlock + 1)
        flush(NO_MORE_DOCS ushr 16, intArrayOf(NO_MORE_DOCS), 0, 1, denseRankPower, out)
        var blockCount = lastBlock + 1
        if (blockCount == 2) blockCount = 0 // one real block plus the sentinel needs no jump table
        for (b in 0 until blockCount) {
            out.writeInt(jumps[b * 2])
            out.writeInt(jumps[b * 2 + 1])
        }
        return blockCount.toShort()
    }

    /**
     * Decodes the documents stored at [offset] in [input], [length] bytes long including the jump table.
     *
     * @throws CorruptIndexException if the blocks are malformed.
     */
    public fun read(input: IndexInput, offset: Long, length: Long, denseRankPower: Byte): IntArray {
        val slice = input.slice("docs", offset, length)
        val docs = ArrayList<Int>()
        while (true) {
            val block = slice.readShort().toInt() and 0xFFFF
            val cardinality = (slice.readShort().toInt() and 0xFFFF) + 1
            val base = block shl 16
            when {
                cardinality == BLOCK_SIZE -> for (d in 0 until BLOCK_SIZE) docs.add(base or d)
                cardinality > MAX_ARRAY_LENGTH -> {
                    if (denseRankPower.toInt() != -1) slice.skipBytes((DENSE_BLOCK_LONGS shr (denseRankPower - 7)).toLong())
                    for (w in 0 until DENSE_BLOCK_LONGS) {
                        var word = slice.readLong()
                        while (word != 0L) {
                            docs.add(base or (w shl 6) or word.countTrailingZeroBits())
                            word = word and (word - 1)
                        }
                    }
                }
                else -> repeat(cardinality) {
                    val doc = base or (slice.readShort().toInt() and 0xFFFF)
                    if (doc == NO_MORE_DOCS) return docs.toIntArray()
                    docs.add(doc)
                }
            }
            if (block == NO_MORE_DOCS ushr 16 && cardinality != 1) throw CorruptIndexException("malformed IndexedDISI sentinel block")
        }
    }

    private fun flush(block: Int, docs: IntArray, from: Int, to: Int, denseRankPower: Byte, out: IndexOutput) {
        val cardinality = to - from
        out.writeShort(block.toShort())
        out.writeShort((cardinality - 1).toShort())
        if (cardinality > MAX_ARRAY_LENGTH) {
            if (cardinality != BLOCK_SIZE) {
                val words = LongArray(DENSE_BLOCK_LONGS)
                for (k in from until to) {
                    val low = docs[k] and 0xFFFF
                    words[low ushr 6] = words[low ushr 6] or (1L shl (low and 63))
                }
                if (denseRankPower.toInt() != -1) {
                    val rank = createRank(words, denseRankPower.toInt())
                    out.writeBytes(rank, 0, rank.size)
                }
                for (word in words) out.writeLong(word)
            }
        } else {
            for (k in from until to) out.writeShort((docs[k] and 0xFFFF).toShort())
        }
    }

    private fun createRank(words: LongArray, denseRankPower: Int): ByteArray {
        val longsPerRank = 1 shl (denseRankPower - 6)
        val rankMark = longsPerRank - 1
        val rankIndexShift = denseRankPower - 7
        val rank = ByteArray(DENSE_BLOCK_LONGS shr rankIndexShift)
        var bitCount = 0
        for (w in 0 until DENSE_BLOCK_LONGS) {
            if (w and rankMark == 0) {
                rank[w shr rankIndexShift] = (bitCount shr 8).toByte()
                rank[(w shr rankIndexShift) + 1] = (bitCount and 0xFF).toByte()
            }
            bitCount += words[w].countOneBits()
        }
        return rank
    }

    private fun addJumps(jumps: IntArray, offset: Long, index: Int, startBlock: Int, endBlock: Int): IntArray {
        val grown = if (jumps.size < (endBlock + 1) * 2) jumps.copyOf(maxOf((endBlock + 1) * 2, jumps.size * 2)) else jumps
        for (b in startBlock until endBlock) {
            grown[b * 2] = index
            grown[b * 2 + 1] = offset.toInt()
        }
        return grown
    }
}
