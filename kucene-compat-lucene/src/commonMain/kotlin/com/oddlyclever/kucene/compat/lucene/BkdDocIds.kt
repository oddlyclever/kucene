package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput

/**
 * Encodes and decodes leaf-block document IDs in Apache Lucene's BKD wire format
 * (`org.apache.lucene.util.bkd.DocIdsWriter`).
 */
internal class BkdDocIds(
    maxPointsInLeafNode: Int,
    private val bkdVersion: Int = BkdConfig.VERSION_CURRENT,
) {
    private val scratch = IntArray(maxPointsInLeafNode)

    /** Writes [count] document IDs from [docIds] starting at [start] into [out]. */
    fun writeDocIds(docIds: IntArray, start: Int, count: Int, out: DataOutput) {
        require(count > 0) { "count must be positive: $count" }
        var strictlySorted = true
        var min = docIds[start]
        var max = docIds[start]
        for (i in 1 until count) {
            val prev = docIds[start + i - 1]
            val cur = docIds[start + i]
            if (prev >= cur) {
                strictlySorted = false
            }
            if (cur < min) min = cur
            if (cur > max) max = cur
        }

        val min2max = max.toLong() - min.toLong() + 1L
        if (strictlySorted) {
            if (min2max == count.toLong()) {
                out.writeByte(CONTINUOUS_IDS)
                out.writeVInt(docIds[start])
                return
            } else if (min2max <= (count.toLong() shl 4)) {
                out.writeByte(BITSET_IDS)
                writeIdsAsBitSet(docIds, start, count, out)
                return
            }
        }

        if (min2max <= 0xFFFFL) {
            out.writeByte(DELTA_BPV_16)
            for (i in 0 until count) {
                scratch[i] = docIds[start + i] - min
            }
            out.writeVInt(min)
            val halfLen = count ushr 1
            for (i in 0 until halfLen) {
                scratch[i] = scratch[halfLen + i] or (scratch[i] shl 16)
            }
            for (i in 0 until halfLen) {
                out.writeInt(scratch[i])
            }
            if ((count and 1) == 1) {
                out.writeShort(scratch[count - 1].toShort())
            }
        } else if (max <= 0x1FFFFF && bkdVersion >= BkdConfig.VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21) {
            out.writeByte(BPV_21)
            val oneThird = (count / 3) and 0xFFFFFFF0.toInt()
            val numInts = oneThird * 2
            for (i in 0 until numInts) {
                scratch[i] = docIds[start + i] shl 11
            }
            for (i in 0 until oneThird) {
                val doc = docIds[start + numInts + i]
                scratch[i] = scratch[i] or (doc and 0x7FF)
                scratch[i + oneThird] = scratch[i + oneThird] or ((doc ushr 11) and 0x7FF)
            }
            for (i in 0 until numInts) {
                out.writeInt(scratch[i])
            }
            var i = oneThird * 3
            while (i < count - 2) {
                out.writeLong(
                    docIds[start + i].toLong() or
                        (docIds[start + i + 1].toLong() shl 21) or
                        (docIds[start + i + 2].toLong() shl 42),
                )
                i += 3
            }
            while (i < count) {
                val doc = docIds[start + i]
                out.writeShort(doc.toShort())
                out.writeByte((doc ushr 16).toByte())
                i++
            }
        } else if (max <= 0xFFFFFF) {
            out.writeByte(BPV_24)
            if (bkdVersion < BkdConfig.VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21) {
                writeScalarInts24(docIds, start, count, out)
            } else {
                val quarter = count ushr 2
                val numInts = quarter * 3
                for (i in 0 until numInts) {
                    scratch[i] = docIds[start + i] shl 8
                }
                for (i in 0 until quarter) {
                    val doc = docIds[start + numInts + i]
                    scratch[i] = scratch[i] or (doc and 0xFF)
                    scratch[i + quarter] = scratch[i + quarter] or ((doc ushr 8) and 0xFF)
                    scratch[i + quarter * 2] = scratch[i + quarter * 2] or (doc ushr 16)
                }
                for (i in 0 until numInts) {
                    out.writeInt(scratch[i])
                }
                for (i in (quarter shl 2) until count) {
                    val doc = docIds[start + i]
                    out.writeShort(doc.toShort())
                    out.writeByte((doc ushr 16).toByte())
                }
            }
        } else {
            out.writeByte(BPV_32)
            for (i in 0 until count) {
                out.writeInt(docIds[start + i])
            }
        }
    }

    private fun writeScalarInts24(docIds: IntArray, start: Int, count: Int, out: DataOutput) {
        var i = 0
        while (i < count - 7) {
            val doc1 = docIds[start + i]
            val doc2 = docIds[start + i + 1]
            val doc3 = docIds[start + i + 2]
            val doc4 = docIds[start + i + 3]
            val doc5 = docIds[start + i + 4]
            val doc6 = docIds[start + i + 5]
            val doc7 = docIds[start + i + 6]
            val doc8 = docIds[start + i + 7]
            val l1 = ((doc1.toLong() and 0xFFFFFFL) shl 40) or
                ((doc2.toLong() and 0xFFFFFFL) shl 16) or
                ((doc3 ushr 8).toLong() and 0xFFFFL)
            val l2 = ((doc3.toLong() and 0xFFL) shl 56) or
                ((doc4.toLong() and 0xFFFFFFL) shl 32) or
                ((doc5.toLong() and 0xFFFFFFL) shl 8) or
                ((doc6 ushr 16).toLong() and 0xFFL)
            val l3 = ((doc6.toLong() and 0xFFFFL) shl 48) or
                ((doc7.toLong() and 0xFFFFFFL) shl 24) or
                (doc8.toLong() and 0xFFFFFFL)
            out.writeLong(l1)
            out.writeLong(l2)
            out.writeLong(l3)
            i += 8
        }
        while (i < count) {
            val doc = docIds[start + i]
            out.writeShort((doc ushr 8).toShort())
            out.writeByte(doc.toByte())
            i++
        }
    }

    private fun writeIdsAsBitSet(docIds: IntArray, start: Int, count: Int, out: DataOutput) {
        val min = docIds[start]
        val max = docIds[start + count - 1]
        val offsetWords = min ushr 6
        val offsetBits = offsetWords shl 6
        val numBits = max - offsetBits + 1
        val totalWordCount = ((numBits - 1) ushr 6) + 1
        var currentWord = 0L
        var currentWordIndex = 0

        out.writeVInt(offsetWords)
        out.writeVInt(totalWordCount)
        for (i in 0 until count) {
            val index = docIds[start + i] - offsetBits
            val nextWordIndex = index ushr 6
            if (currentWordIndex < nextWordIndex) {
                out.writeLong(currentWord)
                currentWord = 0L
                currentWordIndex++
                while (currentWordIndex < nextWordIndex) {
                    currentWordIndex++
                    out.writeLong(0L)
                }
            }
            currentWord = currentWord or (1L shl (index and 63))
        }
        out.writeLong(currentWord)
    }

    /** Reads [count] document IDs from [input] into `docIds[0 until count]`. */
    fun readInts(input: IndexInput, count: Int, docIds: IntArray) {
        when (val bpv = input.readByte()) {
            CONTINUOUS_IDS -> readContinuousIds(input, count, docIds)
            BITSET_IDS -> readBitSet(input, count, docIds)
            DELTA_BPV_16 -> readDelta16(input, count, docIds)
            BPV_21 -> readInts21(input, count, docIds)
            BPV_24 -> {
                if (bkdVersion < BkdConfig.VERSION_VECTORIZE_BPV24_AND_INTRODUCE_BPV21) {
                    readScalarInts24(input, count, docIds)
                } else {
                    readInts24(input, count, docIds)
                }
            }
            BPV_32 -> {
                for (i in 0 until count) {
                    docIds[i] = input.readInt()
                }
            }
            LEGACY_DELTA_VINT -> readLegacyDeltaVInts(input, count, docIds)
            else -> throw CorruptIndexException("Unsupported BKD docIds encoding: $bpv")
        }
    }

    private fun readContinuousIds(input: IndexInput, count: Int, docIds: IntArray) {
        val start = input.readVInt()
        for (i in 0 until count) {
            docIds[i] = start + i
        }
    }

    private fun readLegacyDeltaVInts(input: IndexInput, count: Int, docIds: IntArray) {
        var doc = 0
        for (i in 0 until count) {
            doc += input.readVInt()
            docIds[i] = doc
        }
    }

    private fun readBitSet(input: IndexInput, count: Int, docIds: IntArray) {
        val offsetWords = input.readVInt()
        val longLen = input.readVInt()
        val baseDoc = offsetWords shl 6
        var pos = 0
        for (w in 0 until longLen) {
            var word = input.readLong()
            val wordBase = baseDoc + (w shl 6)
            while (word != 0L) {
                val bit = word.countTrailingZeroBits()
                docIds[pos++] = wordBase + bit
                word = word and (word - 1L)
            }
        }
        if (pos != count) {
            throw CorruptIndexException("BitSet doc count mismatch: expected=$count actual=$pos")
        }
    }

    private fun readDelta16(input: IndexInput, count: Int, docIds: IntArray) {
        val min = input.readVInt()
        val half = count ushr 1
        for (i in 0 until half) {
            docIds[i] = input.readInt()
        }
        for (i in 0 until half) {
            val l = docIds[i]
            docIds[i] = (l ushr 16) + min
            docIds[i + half] = (l and 0xFFFF) + min
        }
        for (i in (half shl 1) until count) {
            docIds[i] = (input.readShort().toInt() and 0xFFFF) + min
        }
    }

    private fun readInts21(input: IndexInput, count: Int, docIds: IntArray) {
        val oneThird = (count / 3) and 0xFFFFFFF0.toInt()
        val numInts = oneThird shl 1
        for (i in 0 until numInts) {
            scratch[i] = input.readInt()
            docIds[i] = scratch[i] ushr 11
        }
        for (i in 0 until oneThird) {
            docIds[i + numInts] = (scratch[i] and 0x7FF) or ((scratch[i + oneThird] and 0x7FF) shl 11)
        }
        var i = oneThird * 3
        while (i < count - 2) {
            val l = input.readLong()
            docIds[i] = (l and 0x1FFFFFL).toInt()
            docIds[i + 1] = ((l ushr 21) and 0x1FFFFFL).toInt()
            docIds[i + 2] = (l ushr 42).toInt()
            i += 3
        }
        while (i < count) {
            val lo = input.readShort().toInt() and 0xFFFF
            val hi = input.readByte().toInt() and 0xFF
            docIds[i] = lo or (hi shl 16)
            i++
        }
    }

    private fun readInts24(input: IndexInput, count: Int, docIds: IntArray) {
        val quarter = count ushr 2
        val numInts = quarter * 3
        for (i in 0 until numInts) {
            scratch[i] = input.readInt()
            docIds[i] = scratch[i] ushr 8
        }
        for (i in 0 until quarter) {
            docIds[i + numInts] = (scratch[i] and 0xFF) or
                ((scratch[i + quarter] and 0xFF) shl 8) or
                ((scratch[i + quarter * 2] and 0xFF) shl 16)
        }
        for (i in (quarter shl 2) until count) {
            val lo = input.readShort().toInt() and 0xFFFF
            val hi = input.readByte().toInt() and 0xFF
            docIds[i] = lo or (hi shl 16)
        }
    }

    private fun readScalarInts24(input: IndexInput, count: Int, docIds: IntArray) {
        var i = 0
        while (i < count - 7) {
            val l1 = input.readLong()
            val l2 = input.readLong()
            val l3 = input.readLong()
            docIds[i] = (l1 ushr 40).toInt()
            docIds[i + 1] = (l1 ushr 16).toInt() and 0xFFFFFF
            docIds[i + 2] = (((l1 and 0xFFFFL) shl 8) or (l2 ushr 56)).toInt()
            docIds[i + 3] = (l2 ushr 32).toInt() and 0xFFFFFF
            docIds[i + 4] = (l2 ushr 8).toInt() and 0xFFFFFF
            docIds[i + 5] = (((l2 and 0xFFL) shl 16) or (l3 ushr 48)).toInt()
            docIds[i + 6] = (l3 ushr 24).toInt() and 0xFFFFFF
            docIds[i + 7] = l3.toInt() and 0xFFFFFF
            i += 8
        }
        while (i < count) {
            val hi = input.readShort().toInt() and 0xFFFF
            val lo = input.readByte().toInt() and 0xFF
            docIds[i] = (hi shl 8) or lo
            i++
        }
    }

    private companion object {
        const val CONTINUOUS_IDS: Byte = -2
        const val BITSET_IDS: Byte = -1
        const val LEGACY_DELTA_VINT: Byte = 0
        const val DELTA_BPV_16: Byte = 16
        const val BPV_21: Byte = 21
        const val BPV_24: Byte = 24
        const val BPV_32: Byte = 32
    }
}
