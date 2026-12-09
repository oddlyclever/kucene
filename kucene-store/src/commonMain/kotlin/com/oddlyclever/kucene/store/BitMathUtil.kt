package com.oddlyclever.kucene.store

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Bitset of fixed 64-bit-indexed length (`numBits`), backed by a `LongArray` so more than
 * `Int.MAX_VALUE` bits can be addressed.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.LongBitSet`.
 */
public class LongBitSet {

    private val bits: LongArray
    private val numBits: Long
    private val numWords: Int

    /**
     * Creates a new [LongBitSet] with storage sized to hold [numBits] bits (`0 until numBits`).
     *
     * @throws IllegalArgumentException if [numBits] is negative or exceeds [MAX_NUM_BITS].
     */
    public constructor(numBits: Long) {
        this.numBits = numBits
        this.bits = LongArray(bits2words(numBits))
        this.numWords = bits.size
    }

    /**
     * Creates a new [LongBitSet] backed directly by [storedBits] for [numBits] addressable bits.
     * Any trailing words or unused high bits past [numBits] must be clear.
     *
     * @throws IllegalArgumentException if [numBits] is invalid, [storedBits] is too small, or ghost bits are set.
     */
    public constructor(storedBits: LongArray, numBits: Long) {
        this.numWords = bits2words(numBits)
        require(numWords <= storedBits.size) {
            "The given long array is too small to hold $numBits bits"
        }
        this.numBits = numBits
        this.bits = storedBits
        require(verifyGhostBitsClear()) {
            "Ghost bits past numBits=$numBits must be clear"
        }
    }

    private fun verifyGhostBitsClear(): Boolean {
        for (i in numWords until bits.size) {
            if (bits[i] != 0L) return false
        }
        if ((numBits and 0x3fL) == 0L) return true
        val mask = -1L shl numBits.toInt()
        return (bits[numWords - 1] and mask) == 0L
    }

    private fun checkIndex(index: Long) {
        require(index >= 0L && index < numBits) {
            "index=$index, numBits=$numBits"
        }
    }

    /** Returns the number of addressable bits in this bitset. */
    public fun length(): Long = numBits

    /** Returns the backing 64-bit word array. */
    public fun getBits(): LongArray = bits

    /** Returns the total number of set bits across `0 until length()`. */
    public fun cardinality(): Long {
        var total = 0L
        for (i in 0 until numWords) {
            total += bits[i].countOneBits()
        }
        return total
    }

    /** Returns `true` if bit [index] is set. */
    public fun get(index: Long): Boolean {
        checkIndex(index)
        val i = (index shr 6).toInt()
        val bitmask = 1L shl index.toInt()
        return (bits[i] and bitmask) != 0L
    }

    /** Sets bit [index] to `1`. */
    public fun set(index: Long) {
        checkIndex(index)
        val wordNum = (index shr 6).toInt()
        val bitmask = 1L shl index.toInt()
        bits[wordNum] = bits[wordNum] or bitmask
    }

    /** Sets bit [index] to `1` and returns its previous boolean value. */
    public fun getAndSet(index: Long): Boolean {
        checkIndex(index)
        val wordNum = (index shr 6).toInt()
        val bitmask = 1L shl index.toInt()
        val previous = (bits[wordNum] and bitmask) != 0L
        bits[wordNum] = bits[wordNum] or bitmask
        return previous
    }

    /** Clears bit [index] to `0`. */
    public fun clear(index: Long) {
        checkIndex(index)
        val wordNum = (index shr 6).toInt()
        val bitmask = 1L shl index.toInt()
        bits[wordNum] = bits[wordNum] and bitmask.inv()
    }

    /** Clears bit [index] to `0` and returns its previous boolean value. */
    public fun getAndClear(index: Long): Boolean {
        checkIndex(index)
        val wordNum = (index shr 6).toInt()
        val bitmask = 1L shl index.toInt()
        val previous = (bits[wordNum] and bitmask) != 0L
        bits[wordNum] = bits[wordNum] and bitmask.inv()
        return previous
    }

    /**
     * Returns the lowest set bit index `>= index`, or `-1` if no more bits are set.
     */
    public fun nextSetBit(index: Long): Long {
        checkIndex(index)
        var i = (index shr 6).toInt()
        var word = bits[i] ushr index.toInt()
        if (word != 0L) {
            return index + word.countTrailingZeroBits()
        }
        while (++i < numWords) {
            word = bits[i]
            if (word != 0L) {
                return (i.toLong() shl 6) + word.countTrailingZeroBits()
            }
        }
        return -1L
    }

    /**
     * Returns the highest set bit index `<= index`, or `-1` if no set bits exist at or before [index].
     */
    public fun prevSetBit(index: Long): Long {
        checkIndex(index)
        var i = (index shr 6).toInt()
        val subIndex = (index and 0x3fL).toInt()
        var word = bits[i] shl (63 - subIndex)
        if (word != 0L) {
            return (i.toLong() shl 6) + subIndex - word.countLeadingZeroBits()
        }
        while (--i >= 0) {
            word = bits[i]
            if (word != 0L) {
                return (i.toLong() shl 6) + 63 - word.countLeadingZeroBits()
            }
        }
        return -1L
    }

    /** Computes `this = this OR other`. Requires `other.length() <= this.length()` word count. */
    public fun or(other: LongBitSet) {
        require(other.numWords <= numWords) {
            "numWords=$numWords, other.numWords=${other.numWords}"
        }
        var pos = minOf(numWords, other.numWords)
        while (--pos >= 0) {
            bits[pos] = bits[pos] or other.bits[pos]
        }
    }

    /** Computes `this = this XOR other`. Requires `other.length() <= this.length()` word count. */
    public fun xor(other: LongBitSet) {
        require(other.numWords <= numWords) {
            "numWords=$numWords, other.numWords=${other.numWords}"
        }
        var pos = minOf(numWords, other.numWords)
        while (--pos >= 0) {
            bits[pos] = bits[pos] xor other.bits[pos]
        }
    }

    /** Returns `true` if `this` and [other] share at least one set bit. */
    public fun intersects(other: LongBitSet): Boolean {
        var pos = minOf(numWords, other.numWords)
        while (--pos >= 0) {
            if ((bits[pos] and other.bits[pos]) != 0L) return true
        }
        return false
    }

    /** Computes `this = this AND other`. */
    public fun and(other: LongBitSet) {
        var pos = minOf(numWords, other.numWords)
        while (--pos >= 0) {
            bits[pos] = bits[pos] and other.bits[pos]
        }
        if (numWords > other.numWords) {
            bits.fill(0L, fromIndex = other.numWords, toIndex = numWords)
        }
    }

    /** Computes `this = this AND NOT other`. */
    public fun andNot(other: LongBitSet) {
        var pos = minOf(numWords, other.numWords)
        while (--pos >= 0) {
            bits[pos] = bits[pos] and other.bits[pos].inv()
        }
    }

    /** Scans the backing words and returns `true` if all bits are clear. */
    public fun scanIsEmpty(): Boolean {
        for (i in 0 until numWords) {
            if (bits[i] != 0L) return false
        }
        return true
    }

    /** Flips all bits in `[startIndex, endIndex)` (`startIndex` inclusive, `endIndex` exclusive). */
    public fun flip(startIndex: Long, endIndex: Long) {
        require(startIndex >= 0L && startIndex < numBits) { "startIndex=$startIndex, numBits=$numBits" }
        require(endIndex >= 0L && endIndex <= numBits) { "endIndex=$endIndex, numBits=$numBits" }
        if (endIndex <= startIndex) return

        val startWord = (startIndex shr 6).toInt()
        val endWord = ((endIndex - 1L) shr 6).toInt()
        val startmask = -1L shl startIndex.toInt()
        val endmask = -1L ushr (-endIndex).toInt()

        if (startWord == endWord) {
            bits[startWord] = bits[startWord] xor (startmask and endmask)
            return
        }

        bits[startWord] = bits[startWord] xor startmask
        for (i in (startWord + 1) until endWord) {
            bits[i] = bits[i].inv()
        }
        bits[endWord] = bits[endWord] xor endmask
    }

    /** Flips bit [index]. */
    public fun flip(index: Long) {
        checkIndex(index)
        val wordNum = (index shr 6).toInt()
        val bitmask = 1L shl index.toInt()
        bits[wordNum] = bits[wordNum] xor bitmask
    }

    /** Sets all bits in `[startIndex, endIndex)` (`startIndex` inclusive, `endIndex` exclusive). */
    public fun set(startIndex: Long, endIndex: Long) {
        require(startIndex >= 0L && startIndex < numBits) { "startIndex=$startIndex, numBits=$numBits" }
        require(endIndex >= 0L && endIndex <= numBits) { "endIndex=$endIndex, numBits=$numBits" }
        if (endIndex <= startIndex) return

        val startWord = (startIndex shr 6).toInt()
        val endWord = ((endIndex - 1L) shr 6).toInt()
        val startmask = -1L shl startIndex.toInt()
        val endmask = -1L ushr (-endIndex).toInt()

        if (startWord == endWord) {
            bits[startWord] = bits[startWord] or (startmask and endmask)
            return
        }

        bits[startWord] = bits[startWord] or startmask
        bits.fill(-1L, fromIndex = startWord + 1, toIndex = endWord)
        bits[endWord] = bits[endWord] or endmask
    }

    /** Clears all bits in `[startIndex, endIndex)` (`startIndex` inclusive, `endIndex` exclusive). */
    public fun clear(startIndex: Long, endIndex: Long) {
        require(startIndex >= 0L && startIndex < numBits) { "startIndex=$startIndex, numBits=$numBits" }
        require(endIndex >= 0L && endIndex <= numBits) { "endIndex=$endIndex, numBits=$numBits" }
        if (endIndex <= startIndex) return

        val startWord = (startIndex shr 6).toInt()
        val endWord = ((endIndex - 1L) shr 6).toInt()
        val startmask = (-1L shl startIndex.toInt()).inv()
        val endmask = (-1L ushr (-endIndex).toInt()).inv()

        if (startWord == endWord) {
            bits[startWord] = bits[startWord] and (startmask or endmask)
            return
        }

        bits[startWord] = bits[startWord] and startmask
        bits.fill(0L, fromIndex = startWord + 1, toIndex = endWord)
        bits[endWord] = bits[endWord] and endmask
    }

    /** Returns an independent copy of this [LongBitSet]. */
    public fun clone(): LongBitSet {
        val copy = LongArray(bits.size)
        bits.copyInto(copy, destinationOffset = 0, startIndex = 0, endIndex = numWords)
        return LongBitSet(copy, numBits)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LongBitSet) return false
        if (numBits != other.numBits) return false
        return bits.contentEquals(other.bits)
    }

    override fun hashCode(): Int {
        var h = 0L
        var i = numWords
        while (--i >= 0) {
            h = h xor bits[i]
            h = (h shl 1) or (h ushr 63)
        }
        return ((h shr 32) xor h).toInt() + 0x98761234u.toInt()
    }

    public companion object {
        private const val MAX_ARRAY_LENGTH: Int = Int.MAX_VALUE - 16

        /** Maximum `numBits` value supported by [LongBitSet]. */
        public const val MAX_NUM_BITS: Long = 64L * MAX_ARRAY_LENGTH.toLong()

        /**
         * Returns the number of 64-bit words required to store [numBits] bits.
         *
         * @throws IllegalArgumentException if [numBits] is negative or exceeds [MAX_NUM_BITS].
         */
        public fun bits2words(numBits: Long): Int {
            if (numBits < 0L || numBits > MAX_NUM_BITS) {
                throw IllegalArgumentException("numBits must be 0 .. $MAX_NUM_BITS; got: $numBits")
            }
            return ((numBits - 1L) shr 6).toInt() + 1
        }

        /**
         * Returns [bits] if it already accommodates bit index [numBits], otherwise grows its backing
         * array and returns a new [LongBitSet] covering the expanded capacity.
         */
        public fun ensureCapacity(bits: LongBitSet, numBits: Long): LongBitSet {
            if (numBits < bits.numBits) {
                return bits
            }
            val numWords = bits2words(numBits)
            var arr = bits.getBits()
            if (numWords >= arr.size) {
                val minCapacity = numWords + 1
                val newSize = maxOf(minCapacity, minOf(MAX_ARRAY_LENGTH, (arr.size * 3 + 1) ushr 1))
                arr = arr.copyOf(newSize)
            }
            return LongBitSet(arr, arr.size.toLong() shl 6)
        }
    }
}

/**
 * Pure Kotlin Multiplatform math utility functions matching Apache Lucene's
 * `org.apache.lucene.util.MathUtil`.
 */
public object MathUtil {
    // IEEE-754 binary64 unit roundoff u = 2^-52
    private const val UNIT_ROUNDOFF_BITS: Long = 0x3CB0_0000_0000_0000L

    /**
     * Returns `0` if `x <= 0`, otherwise `floor(log_base(x))`.
     *
     * @throws IllegalArgumentException if `base <= 1`.
     */
    public fun log(x: Long, base: Int): Int {
        if (base == 2) {
            return if (x <= 0L) 0 else 63 - x.countLeadingZeroBits()
        } else if (base <= 1) {
            throw IllegalArgumentException("base must be > 1")
        }
        var v = x
        var ret = 0
        while (v >= base) {
            v /= base
            ret++
        }
        return ret
    }

    /** Returns `ln(x) / ln(base)`. */
    public fun log(base: Double, x: Double): Double = ln(x) / ln(base)

    /**
     * Returns the greatest common divisor of [a] and [b], matching Lucene's `MathUtil.gcd`
     * (including `gcd(Long.MIN_VALUE, 0) == Long.MIN_VALUE` and `gcd(Long.MIN_VALUE, Long.MIN_VALUE) == Long.MIN_VALUE`).
     */
    public fun gcd(a: Long, b: Long): Long {
        var av = abs(a)
        var bv = abs(b)
        if (av == 0L) {
            return bv
        } else if (bv == 0L) {
            return av
        }
        val commonTrailingZeros = (av or bv).countTrailingZeroBits()
        av = av ushr av.countTrailingZeroBits()
        while (true) {
            bv = bv ushr bv.countTrailingZeroBits()
            if (av == bv) {
                break
            } else if (av > bv || av == Long.MIN_VALUE) {
                val tmp = av
                av = bv
                bv = tmp
            }
            if (av == 1L) {
                break
            }
            bv -= av
        }
        return av shl commonTrailingZeros
    }

    /** Calculates the inverse hyperbolic sine of [a], preserving `-0.0` and infinities. */
    public fun asinh(a: Double): Double {
        val sign: Double
        var magnitude = a
        if (a.toRawBits() < 0L) {
            magnitude = abs(a)
            sign = -1.0
        } else {
            sign = 1.0
        }
        return sign * ln(sqrt(magnitude * magnitude + 1.0) + magnitude)
    }

    /** Calculates the inverse hyperbolic cosine of [a]. */
    public fun acosh(a: Double): Double = ln(sqrt(a * a - 1.0) + a)

    /** Calculates the inverse hyperbolic tangent of [a], preserving `-0.0` and boundary infinities. */
    public fun atanh(a: Double): Double {
        val mult: Double
        var magnitude = a
        if (a.toRawBits() < 0L) {
            magnitude = abs(a)
            mult = -0.5
        } else {
            mult = 0.5
        }
        return mult * ln((1.0 + magnitude) / (1.0 - magnitude))
    }

    /**
     * Returns the relative error bound for recursive summation of [numValues] positive doubles:
     * `(numValues - 1) * 2^-52` when `numValues > 1`, or `0.0` otherwise.
     */
    public fun sumRelativeErrorBound(numValues: Int): Double {
        if (numValues <= 1) return 0.0
        val u = Double.fromBits(UNIT_ROUNDOFF_BITS)
        return (numValues - 1) * u
    }

    /**
     * Returns the maximum possible sum across [numValues] non-negative doubles given one
     * summation order yielded [sum].
     */
    public fun sumUpperBound(sum: Double, numValues: Int): Double {
        if (numValues <= 2) return sum
        val b = sumRelativeErrorBound(numValues)
        return (1.0 + 2.0 * b) * sum
    }

    /** Returns the unsigned minimum of [a] and [b]. */
    public fun unsignedMin(a: Int, b: Int): Int = if (a.toUInt() < b.toUInt()) a else b
}

/**
 * Pure Kotlin Multiplatform bit manipulation and endian-explicit primitive byte-array codecs.
 *
 * Ports the bit-twiddling and encoding routines of Apache Lucene's `org.apache.lucene.util.BitUtil`.
 */
public object BitUtil {
    private const val MAGIC0: Long = 0x5555555555555555L
    private const val MAGIC1: Long = 0x3333333333333333L
    private const val MAGIC2: Long = 0x0F0F0F0F0F0F0F0FL
    private const val MAGIC3: Long = 0x00FF00FF00FF00FFL
    private const val MAGIC4: Long = 0x0000FFFF0000FFFFL
    private const val MAGIC5: Long = 0x00000000FFFFFFFFL
    private const val MAGIC6: Long = 0xAAAAAAAAAAAAAAAAUL.toLong()

    private const val SHIFT0: Int = 1
    private const val SHIFT1: Int = 2
    private const val SHIFT2: Int = 4
    private const val SHIFT3: Int = 8
    private const val SHIFT4: Int = 16

    /** Returns the next highest power of two for [v], or [v] if already a power of two or zero. */
    public fun nextHighestPowerOfTwo(v: Int): Int {
        var n = v - 1
        n = n or (n shr 1)
        n = n or (n shr 2)
        n = n or (n shr 4)
        n = n or (n shr 8)
        n = n or (n shr 16)
        return n + 1
    }

    /** Returns the next highest power of two for [v], or [v] if already a power of two or zero. */
    public fun nextHighestPowerOfTwo(v: Long): Long {
        var n = v - 1L
        n = n or (n shr 1)
        n = n or (n shr 2)
        n = n or (n shr 4)
        n = n or (n shr 8)
        n = n or (n shr 16)
        n = n or (n shr 32)
        return n + 1L
    }

    /**
     * Morton-interleaves the lower 32 bits of [even] (even bit positions) and [odd] (odd bit positions).
     */
    public fun interleave(even: Int, odd: Int): Long {
        var v1 = 0x00000000FFFFFFFFL and even.toLong()
        var v2 = 0x00000000FFFFFFFFL and odd.toLong()
        v1 = (v1 or (v1 shl SHIFT4)) and MAGIC4
        v1 = (v1 or (v1 shl SHIFT3)) and MAGIC3
        v1 = (v1 or (v1 shl SHIFT2)) and MAGIC2
        v1 = (v1 or (v1 shl SHIFT1)) and MAGIC1
        v1 = (v1 or (v1 shl SHIFT0)) and MAGIC0
        v2 = (v2 or (v2 shl SHIFT4)) and MAGIC4
        v2 = (v2 or (v2 shl SHIFT3)) and MAGIC3
        v2 = (v2 or (v2 shl SHIFT2)) and MAGIC2
        v2 = (v2 or (v2 shl SHIFT1)) and MAGIC1
        v2 = (v2 or (v2 shl SHIFT0)) and MAGIC0
        return (v2 shl 1) or v1
    }

    /** Extracts the even bits from Morton-interleaved [b] into the lower 32 bits of the result. */
    public fun deinterleave(b: Long): Long {
        var v = b and MAGIC0
        v = (v xor (v ushr SHIFT0)) and MAGIC1
        v = (v xor (v ushr SHIFT1)) and MAGIC2
        v = (v xor (v ushr SHIFT2)) and MAGIC3
        v = (v xor (v ushr SHIFT3)) and MAGIC4
        v = (v xor (v ushr SHIFT4)) and MAGIC5
        return v
    }

    /** Swaps adjacent even/odd bit pairs in [b]. */
    public fun flipFlop(b: Long): Long = ((b and MAGIC6) ushr 1) or ((b and MAGIC0) shl 1)

    /** Zig-zag encodes signed 32-bit integer [i] so small-magnitude integers encode as small unsigned ints. */
    public fun zigZagEncode(i: Int): Int = (i shr 31) xor (i shl 1)

    /** Zig-zag encodes signed 64-bit integer [l] so small-magnitude integers encode as small unsigned longs. */
    public fun zigZagEncode(l: Long): Long = (l shr 63) xor (l shl 1)

    /** Decodes a 32-bit integer previously encoded with [zigZagEncode]. */
    public fun zigZagDecode(i: Int): Int = (i ushr 1) xor -(i and 1)

    /** Decodes a 64-bit integer previously encoded with [zigZagEncode]. */
    public fun zigZagDecode(l: Long): Long = (l ushr 1) xor -(l and 1L)

    /** Returns `true` if [x] (interpreted as unsigned 32-bit) is zero or a power of two. */
    public fun isZeroOrPowerOfTwo(x: Int): Boolean = (x and (x - 1)) == 0

    /** Reads a little-endian signed 16-bit `Short` from [arr] at [ofs]. */
    public fun readShortLE(arr: ByteArray, ofs: Int): Short =
        ((arr[ofs].toInt() and 0xFF) or ((arr[ofs + 1].toInt() and 0xFF) shl 8)).toShort()

    /** Writes a little-endian signed 16-bit `Short` [v] into [arr] at [ofs]. */
    public fun writeShortLE(arr: ByteArray, ofs: Int, v: Short) {
        val bits = v.toInt()
        arr[ofs] = bits.toByte()
        arr[ofs + 1] = (bits ushr 8).toByte()
    }

    /** Reads a little-endian 32-bit `Int` from [arr] at [ofs]. */
    public fun readIntLE(arr: ByteArray, ofs: Int): Int =
        (arr[ofs].toInt() and 0xFF) or
            ((arr[ofs + 1].toInt() and 0xFF) shl 8) or
            ((arr[ofs + 2].toInt() and 0xFF) shl 16) or
            ((arr[ofs + 3].toInt() and 0xFF) shl 24)

    /** Writes a little-endian 32-bit `Int` [v] into [arr] at [ofs]. */
    public fun writeIntLE(arr: ByteArray, ofs: Int, v: Int) {
        arr[ofs] = v.toByte()
        arr[ofs + 1] = (v ushr 8).toByte()
        arr[ofs + 2] = (v ushr 16).toByte()
        arr[ofs + 3] = (v ushr 24).toByte()
    }

    /** Reads a little-endian 64-bit `Long` from [arr] at [ofs]. */
    public fun readLongLE(arr: ByteArray, ofs: Int): Long =
        (arr[ofs].toLong() and 0xFFL) or
            ((arr[ofs + 1].toLong() and 0xFFL) shl 8) or
            ((arr[ofs + 2].toLong() and 0xFFL) shl 16) or
            ((arr[ofs + 3].toLong() and 0xFFL) shl 24) or
            ((arr[ofs + 4].toLong() and 0xFFL) shl 32) or
            ((arr[ofs + 5].toLong() and 0xFFL) shl 40) or
            ((arr[ofs + 6].toLong() and 0xFFL) shl 48) or
            ((arr[ofs + 7].toLong() and 0xFFL) shl 56)

    /** Writes a little-endian 64-bit `Long` [v] into [arr] at [ofs]. */
    public fun writeLongLE(arr: ByteArray, ofs: Int, v: Long) {
        arr[ofs] = v.toByte()
        arr[ofs + 1] = (v ushr 8).toByte()
        arr[ofs + 2] = (v ushr 16).toByte()
        arr[ofs + 3] = (v ushr 24).toByte()
        arr[ofs + 4] = (v ushr 32).toByte()
        arr[ofs + 5] = (v ushr 40).toByte()
        arr[ofs + 6] = (v ushr 48).toByte()
        arr[ofs + 7] = (v ushr 56).toByte()
    }

    /** Reads a little-endian IEEE-754 `Float` from [arr] at [ofs]. */
    public fun readFloatLE(arr: ByteArray, ofs: Int): Float = Float.fromBits(readIntLE(arr, ofs))

    /** Writes a little-endian IEEE-754 `Float` [v] into [arr] at [ofs]. */
    public fun writeFloatLE(arr: ByteArray, ofs: Int, v: Float) {
        writeIntLE(arr, ofs, v.toRawBits())
    }

    /** Reads a little-endian IEEE-754 `Double` from [arr] at [ofs]. */
    public fun readDoubleLE(arr: ByteArray, ofs: Int): Double = Double.fromBits(readLongLE(arr, ofs))

    /** Writes a little-endian IEEE-754 `Double` [v] into [arr] at [ofs]. */
    public fun writeDoubleLE(arr: ByteArray, ofs: Int, v: Double) {
        writeLongLE(arr, ofs, v.toRawBits())
    }

    /** Reads a big-endian signed 16-bit `Short` from [arr] at [ofs]. */
    public fun readShortBE(arr: ByteArray, ofs: Int): Short =
        (((arr[ofs].toInt() and 0xFF) shl 8) or (arr[ofs + 1].toInt() and 0xFF)).toShort()

    /** Writes a big-endian signed 16-bit `Short` [v] into [arr] at [ofs]. */
    public fun writeShortBE(arr: ByteArray, ofs: Int, v: Short) {
        val bits = v.toInt()
        arr[ofs] = (bits ushr 8).toByte()
        arr[ofs + 1] = bits.toByte()
    }

    /** Reads a big-endian 32-bit `Int` from [arr] at [ofs]. */
    public fun readIntBE(arr: ByteArray, ofs: Int): Int =
        ((arr[ofs].toInt() and 0xFF) shl 24) or
            ((arr[ofs + 1].toInt() and 0xFF) shl 16) or
            ((arr[ofs + 2].toInt() and 0xFF) shl 8) or
            (arr[ofs + 3].toInt() and 0xFF)

    /** Writes a big-endian 32-bit `Int` [v] into [arr] at [ofs]. */
    public fun writeIntBE(arr: ByteArray, ofs: Int, v: Int) {
        arr[ofs] = (v ushr 24).toByte()
        arr[ofs + 1] = (v ushr 16).toByte()
        arr[ofs + 2] = (v ushr 8).toByte()
        arr[ofs + 3] = v.toByte()
    }

    /** Reads a big-endian 64-bit `Long` from [arr] at [ofs]. */
    public fun readLongBE(arr: ByteArray, ofs: Int): Long =
        ((arr[ofs].toLong() and 0xFFL) shl 56) or
            ((arr[ofs + 1].toLong() and 0xFFL) shl 48) or
            ((arr[ofs + 2].toLong() and 0xFFL) shl 40) or
            ((arr[ofs + 3].toLong() and 0xFFL) shl 32) or
            ((arr[ofs + 4].toLong() and 0xFFL) shl 24) or
            ((arr[ofs + 5].toLong() and 0xFFL) shl 16) or
            ((arr[ofs + 6].toLong() and 0xFFL) shl 8) or
            (arr[ofs + 7].toLong() and 0xFFL)

    /** Writes a big-endian 64-bit `Long` [v] into [arr] at [ofs]. */
    public fun writeLongBE(arr: ByteArray, ofs: Int, v: Long) {
        arr[ofs] = (v ushr 56).toByte()
        arr[ofs + 1] = (v ushr 48).toByte()
        arr[ofs + 2] = (v ushr 40).toByte()
        arr[ofs + 3] = (v ushr 32).toByte()
        arr[ofs + 4] = (v ushr 24).toByte()
        arr[ofs + 5] = (v ushr 16).toByte()
        arr[ofs + 6] = (v ushr 8).toByte()
        arr[ofs + 7] = v.toByte()
    }

    /** Reads a big-endian IEEE-754 `Float` from [arr] at [ofs]. */
    public fun readFloatBE(arr: ByteArray, ofs: Int): Float = Float.fromBits(readIntBE(arr, ofs))

    /** Writes a big-endian IEEE-754 `Float` [v] into [arr] at [ofs]. */
    public fun writeFloatBE(arr: ByteArray, ofs: Int, v: Float) {
        writeIntBE(arr, ofs, v.toRawBits())
    }

    /** Reads a big-endian IEEE-754 `Double` from [arr] at [ofs]. */
    public fun readDoubleBE(arr: ByteArray, ofs: Int): Double = Double.fromBits(readLongBE(arr, ofs))

    /** Writes a big-endian IEEE-754 `Double` [v] into [arr] at [ofs]. */
    public fun writeDoubleBE(arr: ByteArray, ofs: Int, v: Double) {
        writeLongBE(arr, ofs, v.toRawBits())
    }
}
