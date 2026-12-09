package com.oddlyclever.kucene.store.index

/**
 * Read-only bitset used for live-document tombstones and filter masks.
 */
public interface Bits {
    /** Total number of addressable bits (`0 until length`). */
    public val length: Int

    /** Returns `true` if bit [index] is set. */
    public fun get(index: Int): Boolean

    /** [Bits] instance where every bit in `0 until length` is set. */
    public class MatchAllBits(override val length: Int) : Bits {
        override fun get(index: Int): Boolean = true
    }
}

/**
 * Mutable [Bits] abstraction exposing bit iteration and bulk OR operations, matching Apache
 * Lucene's `org.apache.lucene.util.BitSet`.
 */
public abstract class BitSet : Bits {
    /** Sets bit [index] to `1`. */
    public abstract fun set(index: Int)

    /** Sets bit [index] to `1`, returning `true` if it was previously set. */
    public abstract fun getAndSet(index: Int): Boolean

    /** Clears bit [index] to `0`. */
    public abstract fun clear(index: Int)

    /** Clears bits in `[startIndex, endIndex)` (`startIndex` inclusive, `endIndex` exclusive). */
    public abstract fun clear(startIndex: Int, endIndex: Int)

    /** Clears all bits in `0 until length`. */
    public open fun clear() {
        clear(0, length)
    }

    /** Returns the exact count of set bits in this bitset. */
    public abstract fun cardinality(): Int

    /** Returns an estimate of [cardinality], trading accuracy for speed when supported. */
    public open fun approximateCardinality(): Int = cardinality()

    /**
     * Returns the highest set bit index `<= index`, or `-1` if [index] is negative or no bit is set
     * at or before [index].
     */
    public abstract fun prevSetBit(index: Int): Int

    /** Returns the lowest set bit index `>= startIndex`, or `-1` if none exist. */
    public abstract fun nextSetBit(startIndex: Int): Int

    /**
     * Returns the lowest set bit index in `[startIndex, upperBound)`, or
     * [DocIdSetIterator.NO_MORE_DOCS] if no bit is set in that range.
     */
    public abstract fun nextSetBit(startIndex: Int, upperBound: Int): Int

    /**
     * Sets every document ID produced by the unpositioned [iter] into this bitset.
     *
     * @throws IllegalStateException if [iter] has already been positioned (`docID() != -1`).
     */
    public open fun or(iter: DocIdSetIterator) {
        check(iter.docID() == -1) {
            "This method only works with an unpositioned iterator (got docID=${iter.docID()})"
        }
        while (true) {
            val doc = iter.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            set(doc)
        }
    }

    /**
     * Clears bits in [bitSet] whose corresponding index `offset + i` is absent or clear in this
     * [BitSet], matching Apache Lucene's `BitSet.applyMask`.
     *
     * @throws IllegalArgumentException if [bitSet] contains set bits at or beyond `length - offset`.
     */
    public open fun applyMask(bitSet: FixedBitSet, offset: Int) {
        var i = bitSet.nextSetBit(0)
        while (i >= 0) {
            val target = offset + i
            if (target < 0 || target >= length) {
                throw IllegalArgumentException("Some bits are set beyond the end of live docs")
            }
            if (!get(target)) {
                bitSet.clear(i)
            }
            i = if (i + 1 >= bitSet.length) -1 else bitSet.nextSetBit(i + 1)
        }
    }

    public companion object {
        /**
         * Builds a [BitSet] populated from all document IDs emitted by [iter] in `0 until maxDoc`,
         * choosing [SparseFixedBitSet] when `iter.cost() < (maxDoc ushr 7)` and [FixedBitSet]
         * otherwise, matching Lucene's `BitSet.of`.
         */
        public fun of(iter: DocIdSetIterator, maxDoc: Int): BitSet {
            require(maxDoc >= 0) { "maxDoc must be >= 0 (got: $maxDoc)" }
            val threshold = maxDoc ushr 7
            val set: BitSet = if (maxDoc > 0 && iter.cost() < threshold) {
                SparseFixedBitSet(maxDoc)
            } else {
                FixedBitSet(maxDoc)
            }
            set.or(iter)
            return set
        }
    }
}

/**
 * Compact mutable bitset backed by a `LongArray`, matching Apache Lucene's `FixedBitSet`.
 */
public class FixedBitSet : BitSet {
    /** Total number of addressable bits (`0 until numBits`). */
    public val numBits: Int

    private val words: LongArray

    /** Creates an empty [FixedBitSet] holding [numBits] bits (`0 until numBits`). */
    public constructor(numBits: Int) {
        require(numBits >= 0) { "numBits must be non-negative: $numBits" }
        this.numBits = numBits
        this.words = LongArray((numBits + 63) ushr 6)
    }

    /**
     * Wraps an existing [storedBits] array for [numBits] addressable bits, matching Lucene's
     * `FixedBitSet(long[] storedBits, int numBits)`. Any unused bits past [numBits] must be clear.
     */
    public constructor(storedBits: LongArray, numBits: Int) {
        require(numBits >= 0) { "numBits must be non-negative: $numBits" }
        val minWords = (numBits + 63) ushr 6
        require(storedBits.size >= minWords) {
            "The given long array is too small to hold $numBits bits (words=${storedBits.size}, needed=$minWords)"
        }
        for (i in minWords until storedBits.size) {
            require(storedBits[i] == 0L) { "Ghost word at index $i must be zero" }
        }
        val extra = numBits and 63
        if (extra != 0 && minWords > 0) {
            val mask = -1L shl extra
            require((storedBits[minWords - 1] and mask) == 0L) { "Ghost bits past numBits=$numBits must be clear" }
        }
        this.numBits = numBits
        this.words = storedBits
    }

    /** Returns the backing 64-bit word array. */
    public fun getBits(): LongArray = words

    override val length: Int get() = numBits

    override fun get(index: Int): Boolean {
        checkIndex(index)
        val wordIdx = index ushr 6
        val bitMask = 1L shl (index and 63)
        return (words[wordIdx] and bitMask) != 0L
    }

    /** Sets bit [index] to `1`. */
    override fun set(index: Int) {
        checkIndex(index)
        words[index ushr 6] = words[index ushr 6] or (1L shl (index and 63))
    }

    override fun getAndSet(index: Int): Boolean {
        checkIndex(index)
        val wordIdx = index ushr 6
        val bitMask = 1L shl (index and 63)
        val prev = (words[wordIdx] and bitMask) != 0L
        words[wordIdx] = words[wordIdx] or bitMask
        return prev
    }

    /** Sets all bits in `[startIndex, endIndex)`. */
    public fun set(startIndex: Int, endIndex: Int) {
        require(startIndex in 0..numBits) { "startIndex out of bounds: $startIndex (numBits=$numBits)" }
        require(endIndex in 0..numBits) { "endIndex out of bounds: $endIndex (numBits=$numBits)" }
        if (endIndex <= startIndex) return

        val startWord = startIndex ushr 6
        val endWord = (endIndex - 1) ushr 6
        val startMask = -1L shl (startIndex and 63)
        val endMask = -1L ushr (-endIndex and 63)
        if (startWord == endWord) {
            words[startWord] = words[startWord] or (startMask and endMask)
            return
        }
        words[startWord] = words[startWord] or startMask
        for (i in startWord + 1 until endWord) {
            words[i] = -1L
        }
        words[endWord] = words[endWord] or endMask
    }

    /** Sets all bits in `0 until numBits` to `1`. */
    public fun setAll() {
        words.fill(-1L)
        val extra = numBits and 63
        if (extra != 0 && words.isNotEmpty()) {
            words[words.lastIndex] = (1L shl extra) - 1L
        }
    }

    /** Clears bit [index] to `0`. */
    override fun clear(index: Int) {
        checkIndex(index)
        words[index ushr 6] = words[index ushr 6] and (1L shl (index and 63)).inv()
    }

    override fun clear(startIndex: Int, endIndex: Int) {
        require(startIndex in 0..numBits) { "startIndex out of bounds: $startIndex (numBits=$numBits)" }
        require(endIndex in 0..numBits) { "endIndex out of bounds: $endIndex (numBits=$numBits)" }
        if (endIndex <= startIndex) return

        val startWord = startIndex ushr 6
        val endWord = (endIndex - 1) ushr 6
        val startMask = (-1L shl (startIndex and 63)).inv()
        val endMask = (-1L ushr (-endIndex and 63)).inv()
        if (startWord == endWord) {
            words[startWord] = words[startWord] and (startMask or endMask)
            return
        }
        words[startWord] = words[startWord] and startMask
        for (i in startWord + 1 until endWord) {
            words[i] = 0L
        }
        words[endWord] = words[endWord] and endMask
    }

    override fun clear() {
        words.fill(0L)
    }

    /** Flips (inverts) all bits in `[startIndex, endIndex)`. */
    public fun flip(startIndex: Int, endIndex: Int) {
        require(startIndex in 0..numBits) { "startIndex out of bounds: $startIndex (numBits=$numBits)" }
        require(endIndex in 0..numBits) { "endIndex out of bounds: $endIndex (numBits=$numBits)" }
        if (endIndex <= startIndex) return

        val startWord = startIndex ushr 6
        val endWord = (endIndex - 1) ushr 6
        val startMask = -1L shl (startIndex and 63)
        val endMask = -1L ushr (-endIndex and 63)
        if (startWord == endWord) {
            words[startWord] = words[startWord] xor (startMask and endMask)
            return
        }
        words[startWord] = words[startWord] xor startMask
        for (i in startWord + 1 until endWord) {
            words[i] = words[i].inv()
        }
        words[endWord] = words[endWord] xor endMask
    }

    /** Returns the number of set bits. */
    override fun cardinality(): Int {
        var count = 0
        for (w in words) {
            count += w.countOneBits()
        }
        return count
    }

    /** Returns the lowest set bit index `>= startIndex`, or `-1` if none exist. */
    override fun nextSetBit(startIndex: Int): Int {
        if (startIndex >= numBits) return -1
        val start = startIndex.coerceAtLeast(0)
        var wordIdx = start ushr 6
        var word = words[wordIdx] and (-1L shl (start and 63))
        while (true) {
            if (word != 0L) {
                val bit = (wordIdx shl 6) + word.countTrailingZeroBits()
                return if (bit < numBits) bit else -1
            }
            wordIdx++
            if (wordIdx >= words.size) return -1
            word = words[wordIdx]
        }
    }

    /**
     * Returns the lowest set bit index in `[startIndex, upperBound)` (clamped to `[0, numBits)`),
     * or [DocIdSetIterator.NO_MORE_DOCS] if no bit is set in that range.
     */
    override fun nextSetBit(startIndex: Int, upperBound: Int): Int {
        if (upperBound <= 0 || startIndex >= upperBound || startIndex >= numBits) {
            return DocIdSetIterator.NO_MORE_DOCS
        }
        val start = startIndex.coerceAtLeast(0)
        val limit = upperBound.coerceAtMost(numBits)
        if (start >= limit) return DocIdSetIterator.NO_MORE_DOCS
        var wordIdx = start ushr 6
        val maxWordIdx = (limit - 1) ushr 6
        var word = words[wordIdx] and (-1L shl (start and 63))
        while (true) {
            if (word != 0L) {
                val bit = (wordIdx shl 6) + word.countTrailingZeroBits()
                return if (bit < limit) bit else DocIdSetIterator.NO_MORE_DOCS
            }
            wordIdx++
            if (wordIdx > maxWordIdx) return DocIdSetIterator.NO_MORE_DOCS
            word = words[wordIdx]
        }
    }

    /**
     * Returns the highest set bit index `<= index`, or `-1` if [index] is negative or no bit is set
     * at or before [index].
     */
    override fun prevSetBit(index: Int): Int {
        if (index < 0 || numBits == 0) return -1
        val clamped = index.coerceAtMost(numBits - 1)
        var wordIdx = clamped ushr 6
        val mask = -1L ushr (63 - (clamped and 63))
        var word = words[wordIdx] and mask
        while (true) {
            if (word != 0L) {
                return (wordIdx shl 6) + 63 - word.countLeadingZeroBits()
            }
            wordIdx--
            if (wordIdx < 0) return -1
            word = words[wordIdx]
        }
    }

    /** Returns a copy of the underlying 64-bit word array. */
    public fun toLongArray(): LongArray = words.copyOf()

    /** Bitwise OR in place (`this = this or other`), matching Lucene's `FixedBitSet.or(FixedBitSet)`. */
    public fun or(other: FixedBitSet) {
        val otherWords = other.words
        require(other.numBits <= numBits && otherWords.size <= words.size) {
            "Cannot OR FixedBitSet of size ${other.numBits} into size $numBits"
        }
        for (i in otherWords.indices) {
            words[i] = words[i] or otherWords[i]
        }
    }

    /** Bitwise AND in place (`this = this and other`), matching Lucene's `FixedBitSet.and(FixedBitSet)`. */
    public fun and(other: FixedBitSet) {
        val otherWords = other.words
        val common = minOf(words.size, otherWords.size)
        for (i in 0 until common) {
            words[i] = words[i] and otherWords[i]
        }
        for (i in common until words.size) {
            words[i] = 0L
        }
    }

    /** Bitwise XOR in place (`this = this xor other`), matching Lucene's `FixedBitSet.xor(FixedBitSet)`. */
    public fun xor(other: FixedBitSet) {
        val otherWords = other.words
        require(otherWords.size <= words.size) {
            "Cannot XOR FixedBitSet of ${otherWords.size} words into ${words.size} words"
        }
        for (i in otherWords.indices) {
            words[i] = words[i] xor otherWords[i]
        }
    }

    override fun applyMask(bitSet: FixedBitSet, offset: Int) {
        val len = minOf(bitSet.length, numBits - offset)
        if (len >= 0) {
            andRange(this, offset, bitSet, 0, len)
        }
        if (len < bitSet.length && bitSet.nextSetBit(maxOf(0, len)) >= 0) {
            throw IllegalArgumentException("Some bits are set beyond the end of live docs")
        }
    }

    /**
     * Invokes [consumer] with `base + bitIndex` for every set bit in `[from, to)` in ascending
     * order, matching Lucene's `FixedBitSet.forEach`.
     */
    public fun forEach(from: Int, to: Int, base: Int, consumer: (Int) -> Unit) {
        require(from in 0..to && to <= numBits) {
            "Range [$from, $to) out of bounds for length $numBits"
        }
        var cur = from
        if ((cur and 0x3F) != 0) {
            var bits = words[cur ushr 6] ushr (cur and 0x3F)
            val numBitsTilNextWord = (-cur) and 0x3F
            if (to - cur < numBitsTilNextWord) {
                bits = bits and ((1L shl (to - cur)) - 1L)
                forEachWord(bits, cur + base, consumer)
                return
            }
            forEachWord(bits, cur + base, consumer)
            cur += numBitsTilNextWord
        }
        val startWord = cur ushr 6
        val endWord = to ushr 6
        for (i in startWord until endWord) {
            forEachWord(words[i], base + (i shl 6), consumer)
        }
        if ((to and 0x3F) != 0) {
            val bits = words[to ushr 6] and ((1L shl (to and 0x3F)) - 1L)
            forEachWord(bits, base + (to and 0x3F.inv()), consumer)
        }
    }

    /**
     * Copies up to `array.size` set bits from `[from, to)` into [array], adding [base] to each bit
     * index, and returns the number of entries written, matching Lucene's `FixedBitSet.intoArray`.
     */
    public fun intoArray(from: Int, to: Int, base: Int, array: IntArray): Int {
        require(from in 0..to && to <= numBits) {
            "Range [$from, $to) out of bounds for length $numBits"
        }
        var offset = 0
        var cur = from
        if ((cur and 0x3F) != 0) {
            var word = words[cur ushr 6] ushr (cur and 0x3F)
            val numBitsTilNextWord = (-cur) and 0x3F
            if (to - cur < numBitsTilNextWord) {
                word = word and ((1L shl (to - cur)) - 1L)
                return word2Array(word, cur + base, array, offset)
            }
            offset = word2Array(word, cur + base, array, offset)
            cur += numBitsTilNextWord
        }
        val startWord = cur ushr 6
        val endWord = to ushr 6
        for (i in startWord until endWord) {
            offset = word2Array(words[i], base + (i shl 6), array, offset)
        }
        if ((to and 0x3F) != 0) {
            val word = words[to ushr 6] and ((1L shl (to and 0x3F)) - 1L)
            offset = word2Array(word, base + (to and 0x3F.inv()), array, offset)
        }
        return offset
    }

    private fun checkIndex(index: Int) {
        require(index in 0 until numBits) { "Bit index out of bounds: $index (numBits=$numBits)" }
    }

    private companion object {
        private fun forEachWord(wordBits: Long, base: Int, consumer: (Int) -> Unit) {
            var bits = wordBits
            while (bits != 0L) {
                val ntz = bits.countTrailingZeroBits()
                consumer(base + ntz)
                bits = bits xor (1L shl ntz)
            }
        }

        private fun word2Array(wordBits: Long, base: Int, docs: IntArray, offset: Int): Int {
            var word = wordBits
            val bitCount = word.countOneBits()
            val numBitsToCopy = minOf(bitCount, docs.size - offset)
            for (i in 0 until numBitsToCopy) {
                val ntz = word.countTrailingZeroBits()
                docs[offset + i] = base + ntz
                word = word xor (1L shl ntz)
            }
            return offset + numBitsToCopy
        }

        private fun readNBits(bits: LongArray, from: Int, length: Int): Long {
            val wordIndex = from ushr 6
            val bitOffset = from and 0x3F
            var result = bits[wordIndex] ushr bitOffset
            if (bitOffset + length > 64) {
                result = result or (bits[wordIndex + 1] shl (64 - bitOffset))
            }
            return result
        }

        private fun andRange(
            source: FixedBitSet,
            sourceFromInitial: Int,
            dest: FixedBitSet,
            destFromInitial: Int,
            lengthInitial: Int,
        ) {
            var sourceFrom = sourceFromInitial
            var destFrom = destFromInitial
            var len = lengthInitial
            if (len == 0) return
            if (sourceFrom < 0 || sourceFrom + len > source.numBits) {
                throw IndexOutOfBoundsException("sourceFrom=$sourceFrom len=$len out of ${source.numBits}")
            }
            if (destFrom < 0 || destFrom + len > dest.numBits) {
                throw IndexOutOfBoundsException("destFrom=$destFrom len=$len out of ${dest.numBits}")
            }
            val sourceBits = source.words
            val destBits = dest.words

            if ((destFrom and 0x3F) != 0) {
                val numBitsNeeded = minOf((-destFrom) and 0x3F, len)
                var bits = readNBits(sourceBits, sourceFrom, numBitsNeeded) shl (destFrom and 0x3F)
                bits = bits or (((1L shl numBitsNeeded) - 1L) shl (destFrom and 0x3F)).inv()
                destBits[destFrom ushr 6] = destBits[destFrom ushr 6] and bits
                sourceFrom += numBitsNeeded
                destFrom += numBitsNeeded
                len -= numBitsNeeded
            }
            if (len == 0) return

            val numFullWords = len ushr 6
            val sourceWordFrom = sourceFrom ushr 6
            val destWordFrom = destFrom ushr 6
            if ((sourceFrom and 0x3F) == 0) {
                for (i in 0 until numFullWords) {
                    destBits[destWordFrom + i] = destBits[destWordFrom + i] and sourceBits[sourceWordFrom + i]
                }
            } else {
                val rShift = sourceFrom and 0x3F
                val lShift = (-sourceFrom) and 0x3F
                for (i in 0 until numFullWords) {
                    val word = (sourceBits[sourceWordFrom + i] ushr rShift) or
                        (sourceBits[sourceWordFrom + i + 1] shl lShift)
                    destBits[destWordFrom + i] = destBits[destWordFrom + i] and word
                }
            }
            sourceFrom += numFullWords shl 6
            destFrom += numFullWords shl 6
            len -= numFullWords shl 6
            if (len > 0) {
                var bits = readNBits(sourceBits, sourceFrom, len)
                bits = bits or (-1L shl len)
                destBits[destFrom ushr 6] = destBits[destFrom ushr 6] and bits
            }
        }
    }
}

/**
 * [DocIdSetIterator] iterating set bit indices of a [BitSet] in ascending order, matching Apache
 * Lucene's `org.apache.lucene.util.BitSetIterator`.
 */
public class BitSetIterator(
    /** Underlying bitset iterated by this cursor. */
    public val bitSet: BitSet,
    private val costValue: Long = bitSet.cardinality().toLong(),
) : DocIdSetIterator() {
    init {
        require(costValue >= 0L) { "cost must be >= 0 (got: $costValue)" }
    }

    private var doc: Int = -1

    override fun docID(): Int = doc

    /** Updates the current document ID directly (for bulk conjunction wrappers), matching Lucene's `BitSetIterator.setDocId`. */
    public fun setDocId(docId: Int) {
        doc = docId
    }

    override fun nextDoc(): Int = if (doc == NO_MORE_DOCS) NO_MORE_DOCS else advance(doc + 1)

    override fun advance(target: Int): Int {
        if (doc == NO_MORE_DOCS || target >= bitSet.length) {
            doc = NO_MORE_DOCS
            return NO_MORE_DOCS
        }
        val next = bitSet.nextSetBit(target)
        doc = if (next < 0) NO_MORE_DOCS else next
        return doc
    }

    override fun cost(): Long = costValue
}

/**
 * Abstract set of ordered non-negative document IDs exposing a [DocIdSetIterator] and optional
 * random-access [Bits] view, matching Apache Lucene's `org.apache.lucene.search.DocIdSet`.
 */
public abstract class DocIdSet {
    /** Returns a [DocIdSetIterator] over documents in this set, or `null` if empty. */
    public abstract fun iterator(): DocIdSetIterator?

    /** Returns an optional random-access [Bits] view over this set, or `null` if unsupported. */
    public open fun bits(): Bits? = null

    public companion object {
        /** Empty [DocIdSet] matching no documents. */
        public val EMPTY: DocIdSet = object : DocIdSet() {
            override fun iterator(): DocIdSetIterator = DocIdSetIterator.empty()
        }

        /** Returns a [DocIdSet] containing every document ID in `0 until maxDoc`. */
        public fun all(maxDoc: Int): DocIdSet {
            require(maxDoc >= 0) { "maxDoc must be >= 0 (got: $maxDoc)" }
            return object : DocIdSet() {
                override fun iterator(): DocIdSetIterator = DocIdSetIterator.all(maxDoc)
                override fun bits(): Bits = Bits.MatchAllBits(maxDoc)
            }
        }
    }
}

/**
 * [DocIdSet] backed directly by a [BitSet], matching Apache Lucene's
 * `org.apache.lucene.util.BitDocIdSet`.
 */
public open class BitDocIdSet(
    private val set: BitSet,
    private val cost: Long = set.cardinality().toLong(),
) : DocIdSet() {
    init {
        require(cost >= 0L) { "cost must be >= 0 (got: $cost)" }
    }

    override fun iterator(): DocIdSetIterator = BitSetIterator(set, cost)

    override fun bits(): Bits = set
}
