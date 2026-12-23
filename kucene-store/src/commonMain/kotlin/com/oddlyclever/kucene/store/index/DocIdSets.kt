package com.oddlyclever.kucene.store.index

import kotlin.math.ln
import kotlin.math.min
import kotlin.math.round

/**
 * Memory-efficient sparse [BitSet] partitioning the bit space into 4096-bit blocks, each backed by
 * a 64-bit occupancy index mask and a compact array of only non-zero 64-bit words, matching Apache
 * Lucene's `org.apache.lucene.util.SparseFixedBitSet`.
 */
public class SparseFixedBitSet(
    override val length: Int,
) : BitSet() {
    init {
        require(length >= 1) { "length needs to be >= 1 (got: $length)" }
    }

    private val indices = LongArray(blockCount(length))
    private val bits: Array<LongArray?> = arrayOfNulls(indices.size)
    private var nonZeroLongCount: Int = 0

    override fun get(index: Int): Boolean {
        checkIndex(index)
        val i4096 = index ushr 12
        val idxMask = indices[i4096]
        val i64 = index ushr 6
        val i64bit = 1L shl i64
        if ((idxMask and i64bit) == 0L) return false
        val wordOffset = (idxMask and (i64bit - 1L)).countOneBits()
        return (bits[i4096]!![wordOffset] and (1L shl index)) != 0L
    }

    override fun set(index: Int) {
        checkIndex(index)
        val i4096 = index ushr 12
        val idxMask = indices[i4096]
        val i64 = index ushr 6
        val i64bit = 1L shl i64
        if ((idxMask and i64bit) != 0L) {
            bits[i4096]!![(idxMask and (i64bit - 1L)).countOneBits()] =
                bits[i4096]!![(idxMask and (i64bit - 1L)).countOneBits()] or (1L shl index)
        } else if (idxMask == 0L) {
            insertBlock(i4096, i64bit, index)
        } else {
            insertLongValue(i4096, i64bit, 1L shl index, idxMask)
        }
    }

    override fun getAndSet(index: Int): Boolean {
        checkIndex(index)
        val i4096 = index ushr 12
        val idxMask = indices[i4096]
        val i64 = index ushr 6
        val i64bit = 1L shl i64
        if ((idxMask and i64bit) != 0L) {
            val location = (idxMask and (i64bit - 1L)).countOneBits()
            val bit = 1L shl index
            val wordArr = bits[i4096]!!
            val prev = (wordArr[location] and bit) != 0L
            wordArr[location] = wordArr[location] or bit
            return prev
        } else if (idxMask == 0L) {
            insertBlock(i4096, i64bit, index)
            return false
        } else {
            insertLongValue(i4096, i64bit, 1L shl index, idxMask)
            return false
        }
    }

    /** Sets all bits in `[startIndex, endIndex)`. */
    public fun set(startIndex: Int, endIndex: Int) {
        require(startIndex in 0..length) { "startIndex out of bounds: $startIndex (length=$length)" }
        require(endIndex in 0..length) { "endIndex out of bounds: $endIndex (length=$length)" }
        if (endIndex <= startIndex) return

        val firstBlock = startIndex ushr 12
        val lastBlock = (endIndex - 1) ushr 12
        if (firstBlock == lastBlock) {
            setWithinBlock(firstBlock, startIndex and MASK_4096, (endIndex - 1) and MASK_4096)
        } else {
            setWithinBlock(firstBlock, startIndex and MASK_4096, MASK_4096)
            for (b in firstBlock + 1 until lastBlock) {
                setWithinBlock(b, 0, MASK_4096)
            }
            setWithinBlock(lastBlock, 0, (endIndex - 1) and MASK_4096)
        }
    }

    override fun clear(index: Int) {
        checkIndex(index)
        andWord(index ushr 12, index ushr 6, (1L shl index).inv())
    }

    override fun clear(startIndex: Int, endIndex: Int) {
        require(startIndex in 0..length) { "startIndex out of bounds: $startIndex (length=$length)" }
        require(endIndex in 0..length) { "endIndex out of bounds: $endIndex (length=$length)" }
        if (endIndex <= startIndex) return

        val firstBlock = startIndex ushr 12
        val lastBlock = (endIndex - 1) ushr 12
        if (firstBlock == lastBlock) {
            clearWithinBlock(firstBlock, startIndex and MASK_4096, (endIndex - 1) and MASK_4096)
        } else {
            clearWithinBlock(firstBlock, startIndex and MASK_4096, MASK_4096)
            for (b in firstBlock + 1 until lastBlock) {
                nonZeroLongCount -= indices[b].countOneBits()
                indices[b] = 0L
                bits[b] = null
            }
            clearWithinBlock(lastBlock, 0, (endIndex - 1) and MASK_4096)
        }
    }

    override fun clear() {
        indices.fill(0L)
        bits.fill(null)
        nonZeroLongCount = 0
    }

    override fun cardinality(): Int {
        var card = 0
        for (block in bits) {
            if (block != null) {
                for (word in block) {
                    card += word.countOneBits()
                }
            }
        }
        return card
    }

    override fun approximateCardinality(): Int {
        val totalLongs = (length + 63) ushr 6
        val zeroLongs = totalLongs - nonZeroLongCount
        if (zeroLongs <= 0) return length
        val estimate = round(totalLongs.toDouble() * ln(totalLongs.toDouble() / zeroLongs.toDouble())).toLong()
        return min(length.toLong(), estimate).toInt()
    }

    override fun nextSetBit(startIndex: Int): Int {
        if (startIndex >= length) return -1
        val start = startIndex.coerceAtLeast(0)
        val res = nextSetBitInRange(start, length)
        return if (res == DocIdSetIterator.NO_MORE_DOCS || res >= length) -1 else res
    }

    override fun nextSetBit(startIndex: Int, upperBound: Int): Int {
        if (upperBound <= 0 || startIndex >= upperBound || startIndex >= length) {
            return DocIdSetIterator.NO_MORE_DOCS
        }
        val start = startIndex.coerceAtLeast(0)
        val limit = upperBound.coerceAtMost(length)
        if (start >= limit) return DocIdSetIterator.NO_MORE_DOCS
        val res = nextSetBitInRange(start, limit)
        return if (res < limit) res else DocIdSetIterator.NO_MORE_DOCS
    }

    override fun prevSetBit(index: Int): Int {
        if (index < 0) return -1
        val i = index.coerceAtMost(length - 1)
        val i4096 = i ushr 12
        val idxMask = indices[i4096]
        val bitArray = bits[i4096]
        var i64 = i ushr 6
        val indexBits = idxMask and ((1L shl i64) - 1L)
        val o = indexBits.countOneBits()
        if ((idxMask and (1L shl i64)) != 0L && bitArray != null) {
            val word = bitArray[o] and ((1L shl i shl 1) - 1L)
            if (word != 0L) {
                return (i64 shl 6) or (63 - word.countLeadingZeroBits())
            }
        }
        if (indexBits == 0L) {
            return lastDoc(i4096 - 1)
        }
        i64 = 63 - indexBits.countLeadingZeroBits()
        val word = bitArray!![o - 1]
        return (i4096 shl 12) or (i64 shl 6) or (63 - word.countLeadingZeroBits())
    }

    private fun checkIndex(index: Int) {
        require(index in 0 until length) { "Bit index out of bounds: $index (length=$length)" }
    }

    private fun insertBlock(i4096: Int, i64bit: Long, index: Int) {
        indices[i4096] = i64bit
        bits[i4096] = longArrayOf(1L shl index)
        nonZeroLongCount++
    }

    private fun insertLongValue(i4096: Int, i64bit: Long, value: Long, idxMask: Long) {
        indices[i4096] = idxMask or i64bit
        val o = (idxMask and (i64bit - 1L)).countOneBits()
        val bitArray = bits[i4096]!!
        if (bitArray[bitArray.lastIndex] == 0L) {
            bitArray.copyInto(bitArray, destinationOffset = o + 1, startIndex = o, endIndex = bitArray.size - 1)
            bitArray[o] = value
        } else {
            val newSize = oversize(bitArray.size + 1)
            val newBitArray = LongArray(newSize)
            bitArray.copyInto(newBitArray, destinationOffset = 0, startIndex = 0, endIndex = o)
            newBitArray[o] = value
            bitArray.copyInto(newBitArray, destinationOffset = o + 1, startIndex = o, endIndex = bitArray.size)
            bits[i4096] = newBitArray
        }
        nonZeroLongCount++
    }

    private fun andWord(i4096: Int, i64: Int, mask: Long) {
        val idxMask = indices[i4096]
        val i64bit = 1L shl i64
        if ((idxMask and i64bit) != 0L) {
            val o = (idxMask and (i64bit - 1L)).countOneBits()
            val wordArr = bits[i4096]!!
            val updated = wordArr[o] and mask
            if (updated == 0L) {
                removeLong(i4096, i64bit, idxMask, o)
            } else {
                wordArr[o] = updated
            }
        }
    }

    private fun orLong(i4096: Int, i64: Int, newBits: Long) {
        if (newBits == 0L) return
        val idxMask = indices[i4096]
        val i64bit = 1L shl i64
        if ((idxMask and i64bit) != 0L) {
            val o = (idxMask and (i64bit - 1L)).countOneBits()
            val wordArr = bits[i4096]!!
            wordArr[o] = wordArr[o] or newBits
        } else if (idxMask == 0L) {
            indices[i4096] = i64bit
            bits[i4096] = longArrayOf(newBits)
            nonZeroLongCount++
        } else {
            insertLongValue(i4096, i64bit, newBits, idxMask)
        }
    }

    private fun removeLong(i4096: Int, i64bit: Long, idxMask: Long, o: Int) {
        val remainingMask = idxMask and i64bit.inv()
        indices[i4096] = remainingMask
        if (remainingMask == 0L) {
            bits[i4096] = null
        } else {
            val remLen = remainingMask.countOneBits()
            val bitArray = bits[i4096]!!
            bitArray.copyInto(bitArray, destinationOffset = o, startIndex = o + 1, endIndex = remLen + 1)
            bitArray[remLen] = 0L
        }
        nonZeroLongCount--
    }

    private fun clearWithinBlock(i4096: Int, from: Int, to: Int) {
        val firstLong = from ushr 6
        val lastLong = to ushr 6
        if (firstLong == lastLong) {
            andWord(i4096, firstLong, maskRange(from, to).inv())
        } else {
            andWord(i4096, lastLong, maskRange(0, to).inv())
            for (i in lastLong - 1 downTo firstLong + 1) {
                andWord(i4096, i, 0L)
            }
            andWord(i4096, firstLong, maskRange(from, 63).inv())
        }
    }

    private fun setWithinBlock(i4096: Int, from: Int, to: Int) {
        val firstLong = from ushr 6
        val lastLong = to ushr 6
        if (firstLong == lastLong) {
            orLong(i4096, firstLong, maskRange(from, to))
        } else {
            orLong(i4096, lastLong, maskRange(0, to))
            for (i in firstLong + 1 until lastLong) {
                orLong(i4096, i, -1L)
            }
            orLong(i4096, firstLong, maskRange(from, 63))
        }
    }

    private fun nextSetBitInRange(start: Int, upperBound: Int): Int {
        val i4096 = start ushr 12
        val idxMask = indices[i4096]
        val bitArray = bits[i4096]
        var i64 = start ushr 6
        val i64bit = 1L shl i64
        var o = (idxMask and (i64bit - 1L)).countOneBits()
        if ((idxMask and i64bit) != 0L && bitArray != null) {
            val word = bitArray[o] ushr start
            if (word != 0L) {
                return start + word.countTrailingZeroBits()
            }
            o += 1
        }
        val indexBits = (idxMask ushr i64) ushr 1
        if (indexBits == 0L) {
            val i4096upper = if (upperBound == length) indices.size else blockCount(upperBound)
            return firstDoc(i4096 + 1, i4096upper)
        }
        i64 += 1 + indexBits.countTrailingZeroBits()
        val word = bitArray!![o]
        return (i64 shl 6) or word.countTrailingZeroBits()
    }

    private fun firstDoc(startBlock: Int, upperBlock: Int): Int {
        var i4096 = startBlock
        while (i4096 < upperBlock) {
            val idxMask = indices[i4096]
            if (idxMask != 0L) {
                val i64 = idxMask.countTrailingZeroBits()
                return (i4096 shl 12) or (i64 shl 6) or bits[i4096]!![0].countTrailingZeroBits()
            }
            i4096++
        }
        return DocIdSetIterator.NO_MORE_DOCS
    }

    private fun lastDoc(startBlock: Int): Int {
        var i4096 = startBlock
        while (i4096 >= 0) {
            val idxMask = indices[i4096]
            if (idxMask != 0L) {
                val i64 = 63 - idxMask.countLeadingZeroBits()
                val word = bits[i4096]!![idxMask.countOneBits() - 1]
                return (i4096 shl 12) or (i64 shl 6) or (63 - word.countLeadingZeroBits())
            }
            i4096--
        }
        return -1
    }

    override fun nextClearBit(index: Int): Int {
        if (index >= length) return DocIdSetIterator.NO_MORE_DOCS
        val res = nextClearBitInRange(index.coerceAtLeast(0), length)
        return if (res < length) res else DocIdSetIterator.NO_MORE_DOCS
    }

    override fun nextClearBit(start: Int, upperBound: Int): Int {
        val cappedUpper = minOf(upperBound, length)
        val clampedStart = start.coerceAtLeast(0)
        if (clampedStart >= cappedUpper) return DocIdSetIterator.NO_MORE_DOCS
        val res = nextClearBitInRange(clampedStart, cappedUpper)
        return if (res < cappedUpper) res else DocIdSetIterator.NO_MORE_DOCS
    }

    /** Merges all set bits of [other] into this bitset. */
    public fun or(other: SparseFixedBitSet) {
        val limit = minOf(indices.size, other.indices.size)
        for (i in 0 until limit) {
            val index = other.indices[i]
            if (index != 0L) {
                val otherBits = other.bits[i] ?: continue
                orBlock(i, index, otherBits, index.countOneBits())
            }
        }
        if (other.length > length && other.indices.size > indices.size) {
            throw IndexOutOfBoundsException("other.length (${other.length}) exceeds length ($length)")
        }
    }

    override fun or(iter: DocIdSetIterator) {
        val other = BitSetIterator.getSparseFixedBitSetOrNull(iter)
        if (other != null) {
            check(iter.docID() == -1) {
                "This method only works with an unpositioned iterator (got docID=${iter.docID()})"
            }
            or(other)
            return
        }
        if (iter.cost() < indices.size.toLong()) {
            super.or(iter)
        } else {
            orDense(iter)
        }
    }

    private fun longBits(index: Long, blockBits: LongArray, i64: Int): Long {
        val bit = 1L shl i64
        return if ((index and bit) == 0L) 0L else blockBits[(index and (bit - 1L)).countOneBits()]
    }

    private fun orBlock(i4096: Int, index: Long, otherBits: LongArray, otherNonZeroCount: Int) {
        val currentIndex = indices[i4096]
        if (currentIndex == 0L) {
            indices[i4096] = index
            bits[i4096] = otherBits.copyOfRange(0, otherNonZeroCount)
            nonZeroLongCount += otherNonZeroCount
            return
        }
        val currentBits = bits[i4096]!!
        val newIndex = currentIndex or index
        val requiredCapacity = newIndex.countOneBits()
        val newBits = if (currentBits.size >= requiredCapacity) {
            currentBits
        } else {
            LongArray(oversize(requiredCapacity))
        }
        var remaining = newIndex
        var newO = requiredCapacity - 1
        while (remaining != 0L) {
            val bitIndex = 63 - remaining.countLeadingZeroBits()
            newBits[newO] = longBits(currentIndex, currentBits, bitIndex) or longBits(index, otherBits, bitIndex)
            remaining = remaining and (1L shl bitIndex).inv()
            newO--
        }
        indices[i4096] = newIndex
        bits[i4096] = newBits
        nonZeroLongCount += otherNonZeroCount - (currentIndex and index).countOneBits()
    }

    private fun orDense(iter: DocIdSetIterator) {
        check(iter.docID() == -1) {
            "This method only works with an unpositioned iterator (got docID=${iter.docID()})"
        }
        val firstDoc = iter.nextDoc()
        if (firstDoc == DocIdSetIterator.NO_MORE_DOCS) return
        var i4096 = firstDoc ushr 12
        var i64 = firstDoc ushr 6
        var index = 1L shl (i64 and 63)
        var currentLong = 1L shl (firstDoc and 63)
        val longs = LongArray(64)
        var numLongs = 0
        while (true) {
            val doc = iter.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            val doc64 = doc ushr 6
            if (doc64 == i64) {
                currentLong = currentLong or (1L shl (doc and 63))
            } else {
                longs[numLongs++] = currentLong
                val doc4096 = doc ushr 12
                if (doc4096 == i4096) {
                    index = index or (1L shl (doc64 and 63))
                } else {
                    orBlock(i4096, index, longs, numLongs)
                    i4096 = doc4096
                    index = 1L shl (doc64 and 63)
                    numLongs = 0
                }
                i64 = doc64
                currentLong = 1L shl (doc and 63)
            }
        }
        longs[numLongs++] = currentLong
        orBlock(i4096, index, longs, numLongs)
    }

    private fun firstClearInBlock(i4096: Int, fromGlobal: Int, upperBound: Int): Int {
        val blockBase = i4096 shl 12
        val blockEnd = min(blockBase + 4096, length)
        val from = maxOf(fromGlobal, blockBase)
        val blockCap = min(upperBound, blockEnd)
        if (from >= blockCap) return DocIdSetIterator.NO_MORE_DOCS
        val index = indices[i4096]
        if (index == 0L) return from
        val bitArray = bits[i4096] ?: return from
        var pos = from
        while (pos < blockCap) {
            val i64 = pos ushr 6
            val i64bit = 1L shl (i64 and 63)
            val wStart = i64 shl 6
            if (wStart >= blockEnd) break
            if ((index and i64bit) == 0L) {
                return pos
            }
            val o = (index and (i64bit - 1L)).countOneBits()
            val wordBits = bitArray[o]
            val sub = pos - wStart
            val tail = wordBits ushr sub
            val span = 64 - sub
            val spanMask = if (sub == 0) -1L else (1L shl span) - 1L
            val inv = tail.inv() and spanMask
            if (inv != 0L) {
                val cand = pos + inv.countTrailingZeroBits()
                if (cand < blockCap) return cand
            }
            pos = wStart + 64
        }
        return DocIdSetIterator.NO_MORE_DOCS
    }

    private fun nextClearBitInRange(start: Int, upperBound: Int): Int {
        var i4096 = start ushr 12
        val i4096Upper = if (upperBound == length) indices.size else blockCount(upperBound)
        var from = start
        while (i4096 < i4096Upper) {
            val res = firstClearInBlock(i4096, from, upperBound)
            if (res != DocIdSetIterator.NO_MORE_DOCS) return res
            i4096++
            from = i4096 shl 12
        }
        return DocIdSetIterator.NO_MORE_DOCS
    }

    public companion object {
        private const val MASK_4096: Int = (1 shl 12) - 1

        private fun blockCount(length: Int): Int {
            var bc = length ushr 12
            if ((bc shl 12) < length) bc++
            return bc
        }

        private fun oversize(s: Int): Int {
            var newSize = s + (s ushr 1)
            if (newSize > 50) newSize = 64
            return newSize
        }

        private fun maskRange(from: Int, to: Int): Long =
            ((1L shl (to - from) shl 1) - 1L) shl from

        /**
         * Clears bits of [dest] wherever [source] has a set bit over the aligned range
         * `[sourceFrom, sourceFrom + length)` -> `[destFrom, destFrom + length)`, matching Lucene's
         * `SparseFixedBitSet.andNotRange`.
         */
        public fun andNotRange(
            source: SparseFixedBitSet,
            sourceFrom: Int,
            dest: FixedBitSet,
            destFrom: Int,
            length: Int,
        ) {
            require(length >= 0) { "length must be >= 0 (got: $length)" }
            if (sourceFrom < 0 || sourceFrom.toLong() + length.toLong() > source.length.toLong()) {
                throw IndexOutOfBoundsException("sourceFrom=$sourceFrom, length=$length, source.length=${source.length}")
            }
            if (destFrom < 0 || destFrom.toLong() + length.toLong() > dest.length.toLong()) {
                throw IndexOutOfBoundsException("destFrom=$destFrom, length=$length, dest.length=${dest.length}")
            }
            if (length == 0) return

            val destBits = dest.getBits()
            val sourceTo = sourceFrom + length
            val firstLong = sourceFrom ushr 6
            val lastLong = (sourceTo - 1) ushr 6
            val firstBlock = sourceFrom ushr 12
            val lastBlock = (sourceTo - 1) ushr 12
            val delta = destFrom - sourceFrom
            val destLongDelta = delta shr 6
            val shift = delta and 0x3F

            for (i4096 in firstBlock..lastBlock) {
                val index = source.indices[i4096]
                if (index == 0L) continue
                val bitArray = source.bits[i4096] ?: continue
                var inRange = index
                if (i4096 == firstBlock) {
                    inRange = inRange and (-1L shl firstLong)
                }
                if (i4096 == lastBlock) {
                    inRange = inRange and (-1L ushr -(lastLong + 1))
                }
                var remaining = inRange
                while (remaining != 0L) {
                    val i = remaining.countTrailingZeroBits()
                    remaining = remaining and (remaining - 1L)
                    val i64 = (i4096 shl 6) or i
                    var word = bitArray[(index and ((1L shl i) - 1L)).countOneBits()]
                    if (i64 == firstLong) {
                        word = word and (-1L shl sourceFrom)
                    }
                    if (i64 == lastLong) {
                        word = word and (-1L ushr -sourceTo)
                    }
                    if (word == 0L) continue

                    val destLong = i64 + destLongDelta
                    val lowBits = word shl shift
                    if (destLong >= 0 && destLong < destBits.size) {
                        destBits[destLong] = destBits[destLong] and lowBits.inv()
                    }
                    if (shift != 0) {
                        val highBits = word ushr -shift
                        if (destLong + 1 in destBits.indices) {
                            destBits[destLong + 1] = destBits[destLong + 1] and highBits.inv()
                        }
                    }
                }
            }
        }
    }
}

/**
 * [DocIdSet] backed by a sorted `IntArray` sentinel-terminated with
 * [DocIdSetIterator.NO_MORE_DOCS], matching Apache Lucene's
 * `org.apache.lucene.util.IntArrayDocIdSet`.
 */
public class IntArrayDocIdSet(
    private val docs: IntArray,
    private val length: Int,
) : DocIdSet() {
    init {
        require(length >= 0 && length < docs.size) {
            "length must be in 0 until docs.size (length=$length, size=${docs.size})"
        }
        require(docs[length] == DocIdSetIterator.NO_MORE_DOCS) {
            "docs[length] must equal DocIdSetIterator.NO_MORE_DOCS"
        }
        for (i in 1 until length) {
            require(docs[i] >= docs[i - 1]) {
                "docs must be sorted in non-decreasing order at index $i"
            }
        }
    }

    override fun iterator(): DocIdSetIterator = Iterator(docs, length)

    private class Iterator(
        private val docs: IntArray,
        private val length: Int,
    ) : DocIdSetIterator() {
        private var doc: Int = -1
        private var i: Int = 0

        override fun docID(): Int = doc

        override fun nextDoc(): Int {
            doc = docs[i++]
            return doc
        }

        override fun advance(target: Int): Int {
            if (i >= length) {
                doc = docs[length]
                return doc
            }
            var bound = 1
            while (i + bound < length && docs[i + bound] < target) {
                bound = bound shl 1
            }
            val lo = i + (bound ushr 1)
            val hi = min(i + bound + 1, length) - 1
            var l = lo
            var r = hi
            while (l <= r) {
                val mid = (l + r) ushr 1
                val v = docs[mid]
                when {
                    v < target -> l = mid + 1
                    v > target -> r = mid - 1
                    else -> {
                        l = mid
                        break
                    }
                }
            }
            i = l
            doc = docs[i++]
            return doc
        }

        override fun cost(): Long = length.toLong()
    }
}

/**
 * [DocIdSet] representing the logical complement of [inSet] over `0 until maxDoc`, matching Apache
 * Lucene's `org.apache.lucene.util.NotDocIdSet`.
 */
public class NotDocIdSet(
    private val maxDoc: Int,
    private val inSet: DocIdSet,
) : DocIdSet() {
    init {
        require(maxDoc >= 0) { "maxDoc must be >= 0 (got: $maxDoc)" }
    }

    override fun bits(): Bits? {
        val innerBits = inSet.bits() ?: return null
        return object : Bits {
            override val length: Int get() = maxDoc
            override fun get(index: Int): Boolean = !innerBits.get(index)
        }
    }

    override fun iterator(): DocIdSetIterator {
        val inIterator = inSet.iterator() ?: return DocIdSetIterator.all(maxDoc)
        return object : DocIdSetIterator() {
            private var doc: Int = -1
            private var nextSkippedDoc: Int = -1

            override fun docID(): Int = doc

            override fun nextDoc(): Int = if (doc == NO_MORE_DOCS) NO_MORE_DOCS else advance(doc + 1)

            override fun advance(target: Int): Int {
                doc = target
                if (doc > nextSkippedDoc) {
                    nextSkippedDoc = inIterator.advance(doc)
                }
                while (true) {
                    if (doc >= maxDoc) {
                        doc = NO_MORE_DOCS
                        return NO_MORE_DOCS
                    }
                    if (doc != nextSkippedDoc) {
                        return doc
                    }
                    doc += 1
                    nextSkippedDoc = inIterator.nextDoc()
                }
            }

            override fun cost(): Long = maxDoc.toLong()
        }
    }
}

/**
 * Compressed [DocIdSet] partitioning document IDs into 65,536-doc blocks and selecting per-block
 * sparse (`ShortArray`), dense (`FixedBitSet`), contiguous-range, inverted-dense (`NotDocIdSet`),
 * or full-block encodings, matching Apache Lucene's `org.apache.lucene.util.RoaringDocIdSet`.
 */
public class RoaringDocIdSet private constructor(
    private val docIdSets: Array<DocIdSet?>,
    private val cardinalityValue: Int,
) : DocIdSet() {

    /** Returns the exact number of documents contained in this set. */
    public fun cardinality(): Int = cardinalityValue

    override fun iterator(): DocIdSetIterator? =
        if (cardinalityValue == 0) null else RoaringIterator(docIdSets, cardinalityValue)

    override fun toString(): String = "RoaringDocIdSet(cardinality=$cardinalityValue)"

    /** Accumulates strictly increasing document IDs into a [RoaringDocIdSet]. */
    public class Builder(
        private val maxDoc: Int,
    ) {
        init {
            require(maxDoc >= 0) { "maxDoc must be >= 0 (got: $maxDoc)" }
        }

        private val sets: Array<DocIdSet?> = arrayOfNulls((maxDoc + BLOCK_SIZE - 1) ushr 16)
        private var cardinality: Int = 0
        private var firstDocId: Int = 0
        private var lastDocId: Int = -1
        private var currentBlock: Int = -1
        private var currentBlockCardinality: Int = 0
        private val buffer: ShortArray = ShortArray(MAX_ARRAY_LENGTH)
        private var denseBuffer: FixedBitSet? = null

        /** Adds [docId], which must be strictly greater than any previously added document ID. */
        public fun add(docId: Int): Builder {
            require(docId > lastDocId) {
                "Doc ids must be added in-order, got $docId which is <= lastDocId=$lastDocId"
            }
            require(docId < maxDoc) { "docId ($docId) must be < maxDoc ($maxDoc)" }
            val block = docId ushr 16
            if (block != currentBlock) {
                flush()
                currentBlock = block
                firstDocId = docId
            }
            appendDocInCurrentBlock(docId, block)
            return this
        }

        /** Adds the contiguous half-open range `[min, max)` of document IDs. */
        public fun add(min: Int, max: Int): Builder {
            require(min >= 0 && min <= max) { "min must satisfy 0 <= min <= max (min=$min, max=$max)" }
            if (min == max) return this
            require(min > lastDocId) {
                "Doc ids must be added in-order, got range starting at $min <= lastDocId=$lastDocId"
            }
            require(max <= maxDoc) { "max must be <= maxDoc ($maxDoc), got max=$max" }
            var doc = min
            while (doc < max) {
                val block = doc ushr 16
                val blockEnd = min(max, (block + 1) shl 16)
                if (block != currentBlock) {
                    flush()
                    currentBlock = block
                    firstDocId = doc
                }
                appendRangeInCurrentBlock(doc, blockEnd, block)
                doc = blockEnd
            }
            return this
        }

        /** Adds all document IDs yielded by [disi]. */
        public fun add(disi: DocIdSetIterator): Builder {
            while (true) {
                val doc = disi.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                add(doc)
            }
            return this
        }

        /** Builds the final immutable [RoaringDocIdSet]. */
        public fun build(): RoaringDocIdSet {
            flush()
            return RoaringDocIdSet(sets.copyOf(), cardinality)
        }

        private fun appendDocInCurrentBlock(docId: Int, block: Int) {
            if (currentBlockCardinality < MAX_ARRAY_LENGTH) {
                buffer[currentBlockCardinality] = docId.toShort()
            } else {
                var dense = denseBuffer
                if (dense == null) {
                    val numBits = min(BLOCK_SIZE, maxDoc - (block shl 16))
                    dense = FixedBitSet(numBits)
                    for (doc in buffer) {
                        dense.set(doc.toInt() and 0xFFFF)
                    }
                    denseBuffer = dense
                }
                dense.set(docId - (block shl 16))
            }
            lastDocId = docId
            currentBlockCardinality += 1
        }

        private fun appendRangeInCurrentBlock(fromDoc: Int, toDocExclusive: Int, block: Int) {
            val span = toDocExclusive - fromDoc
            if (currentBlockCardinality + span <= MAX_ARRAY_LENGTH) {
                for (d in fromDoc until toDocExclusive) {
                    buffer[currentBlockCardinality++] = d.toShort()
                }
                lastDocId = toDocExclusive - 1
            } else {
                val offset = block shl 16
                var dense = denseBuffer
                if (dense == null) {
                    val numBits = min(BLOCK_SIZE, maxDoc - offset)
                    dense = FixedBitSet(numBits)
                    for (i in 0 until currentBlockCardinality) {
                        dense.set(buffer[i].toInt() and 0xFFFF)
                    }
                    denseBuffer = dense
                }
                dense.set(fromDoc - offset, toDocExclusive - offset)
                lastDocId = toDocExclusive - 1
                currentBlockCardinality += span
            }
        }

        private fun flush() {
            if (currentBlock < 0 || currentBlockCardinality == 0) {
                denseBuffer = null
                currentBlockCardinality = 0
                return
            }
            val blockSet: DocIdSet = when {
                currentBlockCardinality == BLOCK_SIZE -> AllBlockDocIdSet
                currentBlockCardinality == lastDocId - firstDocId + 1 ->
                    RangeDocIdSet(firstDocId.toShort(), lastDocId.toShort())
                currentBlockCardinality <= MAX_ARRAY_LENGTH ->
                    ShortArrayDocIdSet(buffer.copyOf(currentBlockCardinality))
                else -> {
                    val dense = denseBuffer!!
                    if (dense.length == BLOCK_SIZE && BLOCK_SIZE - currentBlockCardinality < MAX_ARRAY_LENGTH) {
                        val excludedDocs = ShortArray(BLOCK_SIZE - currentBlockCardinality)
                        dense.flip(0, dense.length)
                        var excludedDoc = -1
                        for (i in excludedDocs.indices) {
                            excludedDoc = dense.nextSetBit(excludedDoc + 1)
                            excludedDocs[i] = excludedDoc.toShort()
                        }
                        NotDocIdSet(BLOCK_SIZE, ShortArrayDocIdSet(excludedDocs))
                    } else {
                        BitDocIdSet(dense, currentBlockCardinality.toLong())
                    }
                }
            }
            sets[currentBlock] = blockSet
            cardinality += currentBlockCardinality
            denseBuffer = null
            currentBlockCardinality = 0
        }
    }

    private object AllBlockDocIdSet : DocIdSet() {
        override fun iterator(): DocIdSetIterator = DocIdSetIterator.range(0, BLOCK_SIZE)
    }

    private class RangeDocIdSet(
        private val minDocId: Short,
        private val maxDocId: Short,
    ) : DocIdSet() {
        override fun iterator(): DocIdSetIterator =
            DocIdSetIterator.range(minDocId.toInt() and 0xFFFF, (maxDocId.toInt() and 0xFFFF) + 1)
    }

    private class ShortArrayDocIdSet(
        private val docIds: ShortArray,
    ) : DocIdSet() {
        override fun iterator(): DocIdSetIterator = object : DocIdSetIterator() {
            private var doc: Int = -1
            private var i: Int = -1

            override fun docID(): Int = doc

            override fun nextDoc(): Int {
                i++
                if (i >= docIds.size) {
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                doc = docIds[i].toInt() and 0xFFFF
                return doc
            }

            override fun advance(target: Int): Int {
                var lo = i + 1
                var hi = docIds.size - 1
                while (lo <= hi) {
                    val mid = (lo + hi) ushr 1
                    val midDoc = docIds[mid].toInt() and 0xFFFF
                    if (midDoc < target) lo = mid + 1 else hi = mid - 1
                }
                return if (lo == docIds.size) {
                    i = docIds.size
                    doc = NO_MORE_DOCS
                    NO_MORE_DOCS
                } else {
                    i = lo
                    doc = docIds[i].toInt() and 0xFFFF
                    doc
                }
            }

            override fun cost(): Long = docIds.size.toLong()
        }
    }

    private class RoaringIterator(
        private val docIdSets: Array<DocIdSet?>,
        private val cardinality: Int,
    ) : DocIdSetIterator() {
        private var doc: Int = -1
        private var block: Int = -1
        private var sub: DocIdSetIterator? = DocIdSetIterator.empty()

        override fun docID(): Int = doc

        override fun nextDoc(): Int {
            val s = sub ?: return NO_MORE_DOCS
            val subNext = s.nextDoc()
            if (subNext == NO_MORE_DOCS) {
                return firstDocFromNextBlock()
            }
            doc = (block shl 16) or subNext
            return doc
        }

        override fun advance(target: Int): Int {
            if (target < 0) return nextDoc()
            val targetBlock = target ushr 16
            if (targetBlock != block) {
                block = targetBlock
                if (block >= docIdSets.size) {
                    sub = null
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                val blockSet = docIdSets[block] ?: return firstDocFromNextBlock()
                sub = blockSet.iterator()
            }
            val s = sub ?: return NO_MORE_DOCS
            val subNext = s.advance(target and 0xFFFF)
            if (subNext == NO_MORE_DOCS) {
                return firstDocFromNextBlock()
            }
            doc = (block shl 16) or subNext
            return doc
        }

        private fun firstDocFromNextBlock(): Int {
            while (true) {
                block += 1
                if (block >= docIdSets.size) {
                    sub = null
                    doc = NO_MORE_DOCS
                    return NO_MORE_DOCS
                }
                val blockSet = docIdSets[block]
                if (blockSet != null) {
                    val nextSub = blockSet.iterator()!!
                    sub = nextSub
                    val subNext = nextSub.nextDoc()
                    doc = (block shl 16) or subNext
                    return doc
                }
            }
        }

        override fun cost(): Long = cardinality.toLong()
    }

    private companion object {
        private const val BLOCK_SIZE: Int = 1 shl 16
        private const val MAX_ARRAY_LENGTH: Int = 1 shl 12
    }
}

/**
 * Adaptive builder for [DocIdSet] instances over `0 until maxDoc`, accumulating sparse doc IDs in
 * integer buffers and upgrading automatically to [FixedBitSet] once capacity crosses `maxDoc ushr 7`,
 * matching Apache Lucene's `org.apache.lucene.util.DocIdSetBuilder`.
 */
public class DocIdSetBuilder(
    private val maxDoc: Int,
) {
    init {
        require(maxDoc >= 0) { "maxDoc must be >= 0 (got: $maxDoc)" }
    }

    /** Batch appender returned by [grow] for writing up to the reserved document count. */
    public interface BulkAdder {
        /** Appends a single document ID [doc]. */
        public fun add(doc: Int)

        /** Appends `length` document IDs starting at `offset` in [docs]. */
        public fun add(docs: IntArray, offset: Int = 0, length: Int = docs.size) {
            for (i in offset until offset + length) {
                add(docs[i])
            }
        }

        /** Drains all remaining document IDs from [iterator]. */
        public fun add(iterator: DocIdSetIterator) {
            while (true) {
                val doc = iterator.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                add(doc)
            }
        }
    }

    private class Buffer(capacity: Int) {
        var array: IntArray = IntArray(capacity)
        var length: Int = 0
    }

    private class BufferAdder(private val buffer: Buffer) : BulkAdder {
        override fun add(doc: Int) {
            buffer.array[buffer.length++] = doc
        }
    }

    private class FixedBitSetAdder(private val bitSet: FixedBitSet) : BulkAdder {
        override fun add(doc: Int) {
            bitSet.set(doc)
        }
    }

    private val threshold: Int = maxDoc ushr 7
    private var buffers: MutableList<Buffer>? = ArrayList()
    private var totalAllocated: Int = 0
    private var bitSet: FixedBitSet? = null
    private var adder: BulkAdder? = null

    /**
     * Hints that at least [expectedDocs] additional documents may follow, eagerly upgrading to a
     * dense [FixedBitSet] when sparse buffering would exceed [threshold].
     */
    public fun expectMore(expectedDocs: Long) {
        if (bitSet == null && expectedDocs > 0L && totalAllocated.toLong() + expectedDocs > threshold.toLong()) {
            upgradeToBitSet()
        }
    }

    /** Reserves capacity for [numDocs] more document IDs and returns a [BulkAdder]. */
    public fun grow(numDocs: Int): BulkAdder {
        require(numDocs >= 0) { "numDocs must be >= 0 (got: $numDocs)" }
        if (bitSet == null) {
            if (totalAllocated.toLong() + numDocs <= threshold.toLong()) {
                ensureBufferCapacity(numDocs)
            } else {
                upgradeToBitSet()
            }
        }
        return checkNotNull(adder)
    }

    /** Adds every document ID emitted by [iter] to this builder. */
    public fun add(iter: DocIdSetIterator) {
        val cost = min(Int.MAX_VALUE.toLong(), iter.cost().coerceAtLeast(0L)).toInt()
        val batchAdder = grow(cost)
        val bs = bitSet
        if (bs != null) {
            bs.or(iter)
            return
        }
        for (i in 0 until cost) {
            val doc = iter.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) return
            batchAdder.add(doc)
        }
        while (true) {
            val doc = iter.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            grow(1).add(doc)
        }
    }

    /** Finalizes and returns the built [DocIdSet]. */
    public fun build(): DocIdSet {
        return try {
            val bs = bitSet
            if (bs != null) {
                val card = bs.cardinality()
                if (card == 0) DocIdSet.EMPTY else BitDocIdSet(bs, card.toLong())
            } else {
                val bufs = buffers ?: return DocIdSet.EMPTY
                var total = 0
                for (b in bufs) total += b.length
                if (total == 0) {
                    return DocIdSet.EMPTY
                }
                val combined = IntArray(total + 1)
                var pos = 0
                for (b in bufs) {
                    b.array.copyInto(combined, destinationOffset = pos, startIndex = 0, endIndex = b.length)
                    pos += b.length
                }
                combined.sort(0, total)
                val dedupLen = dedup(combined, total)
                combined[dedupLen] = DocIdSetIterator.NO_MORE_DOCS
                IntArrayDocIdSet(combined, dedupLen)
            }
        } finally {
            buffers = null
            bitSet = null
            adder = null
        }
    }

    private fun ensureBufferCapacity(numDocs: Int) {
        val bufs = checkNotNull(buffers)
        if (bufs.isEmpty()) {
            addBuffer(additionalCapacity(numDocs))
            return
        }
        val current = bufs.last()
        if (current.array.size - current.length >= numDocs) {
            return
        }
        val cap = additionalCapacity(numDocs)
        if (current.length < current.array.size - (current.array.size ushr 3)) {
            current.array = current.array.copyOf(current.array.size + cap)
            totalAllocated += cap
        } else {
            addBuffer(cap)
        }
    }

    private fun additionalCapacity(numDocs: Int): Int {
        var c = maxOf(numDocs + 1, totalAllocated, 32)
        c = min(threshold - totalAllocated, c)
        return c.coerceAtLeast(1)
    }

    private fun addBuffer(len: Int) {
        val buffer = Buffer(len)
        checkNotNull(buffers).add(buffer)
        adder = BufferAdder(buffer)
        totalAllocated += len
    }

    private fun upgradeToBitSet() {
        val bs = FixedBitSet(maxDoc)
        for (buffer in checkNotNull(buffers)) {
            for (i in 0 until buffer.length) {
                bs.set(buffer.array[i])
            }
        }
        bitSet = bs
        buffers = null
        adder = FixedBitSetAdder(bs)
    }

    private companion object {
        private fun dedup(arr: IntArray, length: Int): Int {
            if (length == 0) return 0
            var l = 1
            var prev = arr[0]
            for (i in 1 until length) {
                val v = arr[i]
                if (v != prev) {
                    arr[l++] = v
                    prev = v
                }
            }
            return l
        }
    }
}
