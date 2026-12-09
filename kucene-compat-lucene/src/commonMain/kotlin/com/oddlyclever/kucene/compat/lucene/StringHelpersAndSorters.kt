package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef
import com.oddlyclever.kucene.store.BitUtil
import com.oddlyclever.kucene.store.IntroSorter
import com.oddlyclever.kucene.store.MSBRadixSorter
import com.oddlyclever.kucene.store.Sorter
import com.oddlyclever.kucene.store.StableMSBRadixSorter
import kotlin.random.Random

/**
 * Pure Kotlin Multiplatform byte-slice comparison, hashing, and ID utilities matching Apache Lucene's
 * `org.apache.lucene.util.StringHelper`.
 */
public object StringHelper {
    /** Byte length of IDs produced by [randomId] (`16` bytes / 128 bits). */
    public const val ID_LENGTH: Int = 16

    private const val HEX_DIGITS: String = "0123456789abcdef"

    // 128-bit monotonic ID state scattered with xorshift128 at startup so multiplatform IDs do not collide.
    private var nextIdHi: ULong = 0UL
    private var nextIdLo: ULong = 0UL

    init {
        var x0 = Random.Default.nextLong()
        var x1 = Random.Default.nextLong()
        for (i in 0 until 10) {
            val s1 = x0
            val s0 = x1
            x0 = s0
            val shifted = s1 xor (s1 shl 23)
            x1 = shifted xor s0 xor (shifted ushr 17) xor (s0 ushr 26)
        }
        nextIdHi = x0.toULong()
        nextIdLo = x1.toULong()
    }

    /**
     * Compares [priorTerm] and [currentTerm] element-by-element and returns the number of leading
     * shared bytes. Assumes [currentTerm] strictly follows [priorTerm].
     *
     * @throws IllegalArgumentException if [currentTerm] does not come after [priorTerm].
     */
    public fun bytesDifference(priorTerm: BytesRef, currentTerm: BytesRef): Int {
        val minLen = minOf(priorTerm.length, currentTerm.length)
        var mismatch = -1
        for (i in 0 until minLen) {
            if (priorTerm.bytes[priorTerm.offset + i] != currentTerm.bytes[currentTerm.offset + i]) {
                mismatch = i
                break
            }
        }
        if (mismatch < 0) {
            if (priorTerm.length != currentTerm.length) {
                return minLen
            }
            throw IllegalArgumentException(
                "terms out of order: priorTerm=$priorTerm,currentTerm=$currentTerm",
            )
        }
        return mismatch
    }

    /**
     * Returns the prefix length of [currentTerm] needed as a sort key so that comparison with
     * [priorTerm] preserves sort order.
     */
    public fun sortKeyLength(priorTerm: BytesRef, currentTerm: BytesRef): Int =
        bytesDifference(priorTerm, currentTerm) + 1

    /** Returns `true` if [ref] starts with [prefix]. */
    public fun startsWith(ref: ByteArray, prefix: BytesRef): Boolean {
        if (ref.size < prefix.length) return false
        for (i in 0 until prefix.length) {
            if (ref[i] != prefix.bytes[prefix.offset + i]) return false
        }
        return true
    }

    /** Returns `true` if [ref] starts with [prefix]. */
    public fun startsWith(ref: BytesRef, prefix: BytesRef): Boolean = ref.startsWith(prefix)

    /** Returns `true` if [ref] ends with [suffix]. */
    public fun endsWith(ref: BytesRef, suffix: BytesRef): Boolean {
        val startAt = ref.length - suffix.length
        if (startAt < 0) return false
        for (i in 0 until suffix.length) {
            if (ref.bytes[ref.offset + startAt + i] != suffix.bytes[suffix.offset + i]) return false
        }
        return true
    }

    /** Computes the 32-bit MurmurHash3 (`x86_32`) digest of [data]`[offset, offset + len)` with [seed]. */
    public fun murmurhash3_x86_32(data: ByteArray, offset: Int, len: Int, seed: Int): Int {
        val c1 = 0xcc9e2d51u.toInt()
        val c2 = 0x1b873593

        var h1 = seed
        val roundedEnd = offset + (len and -4)

        var i = offset
        while (i < roundedEnd) {
            var k1 = BitUtil.readIntLE(data, i)
            k1 *= c1
            k1 = k1.rotateLeft(15)
            k1 *= c2

            h1 = h1 xor k1
            h1 = h1.rotateLeft(13)
            h1 = h1 * 5 + 0xe6546b64u.toInt()
            i += 4
        }

        val rem = len and 0x03
        if (rem > 0) {
            var k1 = 0
            if (rem == 3) {
                k1 = (data[roundedEnd + 2].toInt() and 0xFF) shl 16
            }
            if (rem >= 2) {
                k1 = k1 or ((data[roundedEnd + 1].toInt() and 0xFF) shl 8)
            }
            k1 = k1 or (data[roundedEnd].toInt() and 0xFF)
            k1 *= c1
            k1 = k1.rotateLeft(15)
            k1 *= c2
            h1 = h1 xor k1
        }

        h1 = h1 xor len
        h1 = h1 xor (h1 ushr 16)
        h1 *= 0x85ebca6bu.toInt()
        h1 = h1 xor (h1 ushr 13)
        h1 *= 0xc2b2ae35u.toInt()
        h1 = h1 xor (h1 ushr 16)
        return h1
    }

    /** Computes the 32-bit MurmurHash3 (`x86_32`) digest of [bytes] with [seed]. */
    public fun murmurhash3_x86_32(bytes: BytesRef, seed: Int): Int =
        murmurhash3_x86_32(bytes.bytes, bytes.offset, bytes.length, seed)

    /**
     * Computes the 128-bit MurmurHash3 (`x64_128`) digest of [data]`[offset, offset + length)` with
     * [seed] (zero-extended as an unsigned 32-bit value), returning a 2-element `LongArray`.
     */
    public fun murmurhash3_x64_128(data: ByteArray, offset: Int, length: Int, seed: Int): LongArray =
        murmurhash3X64128(data, offset, length, seed.toLong() and 0xFFFFFFFFL)

    /**
     * Computes the 128-bit MurmurHash3 (`x64_128`) digest of [data] using Lucene's default seed
     * (`104729`), returning a 2-element `LongArray`.
     */
    public fun murmurhash3_x64_128(data: BytesRef): LongArray =
        murmurhash3_x64_128(data.bytes, data.offset, data.length, 104729)

    private fun murmurhash3X64128(data: ByteArray, offset: Int, length: Int, seed: Long): LongArray {
        var h1 = seed
        var h2 = seed
        val nblocks = length shr 4

        val c1 = 0x87c37b91114253d5UL.toLong()
        val c2 = 0x4cf5ad432745937fL
        val r1 = 31
        val r2 = 27
        val r3 = 33
        val m = 5
        val n1 = 0x52dce729
        val n2 = 0x38495ab5

        for (i in 0 until nblocks) {
            val index = offset + (i shl 4)
            var k1 = BitUtil.readLongLE(data, index)
            var k2 = BitUtil.readLongLE(data, index + 8)

            k1 *= c1
            k1 = k1.rotateLeft(r1)
            k1 *= c2
            h1 = h1 xor k1
            h1 = h1.rotateLeft(r2)
            h1 += h2
            h1 = h1 * m + n1

            k2 *= c2
            k2 = k2.rotateLeft(r3)
            k2 *= c1
            h2 = h2 xor k2
            h2 = h2.rotateLeft(r1)
            h2 += h1
            h2 = h2 * m + n2
        }

        val rem = length and 0x0F
        if (rem > 0) {
            var k1 = 0L
            var k2 = 0L
            val index = offset + (nblocks shl 4)
            if (rem >= 9) {
                if (rem >= 15) k2 = k2 xor ((data[index + 14].toLong() and 0xFFL) shl 48)
                if (rem >= 14) k2 = k2 xor ((data[index + 13].toLong() and 0xFFL) shl 40)
                if (rem >= 13) k2 = k2 xor ((data[index + 12].toLong() and 0xFFL) shl 32)
                if (rem >= 12) k2 = k2 xor ((data[index + 11].toLong() and 0xFFL) shl 24)
                if (rem >= 11) k2 = k2 xor ((data[index + 10].toLong() and 0xFFL) shl 16)
                if (rem >= 10) k2 = k2 xor ((data[index + 9].toLong() and 0xFFL) shl 8)
                k2 = k2 xor (data[index + 8].toLong() and 0xFFL)
                k2 *= c2
                k2 = k2.rotateLeft(r3)
                k2 *= c1
                h2 = h2 xor k2
            }
            if (rem >= 8) k1 = k1 xor ((data[index + 7].toLong() and 0xFFL) shl 56)
            if (rem >= 7) k1 = k1 xor ((data[index + 6].toLong() and 0xFFL) shl 48)
            if (rem >= 6) k1 = k1 xor ((data[index + 5].toLong() and 0xFFL) shl 40)
            if (rem >= 5) k1 = k1 xor ((data[index + 4].toLong() and 0xFFL) shl 32)
            if (rem >= 4) k1 = k1 xor ((data[index + 3].toLong() and 0xFFL) shl 24)
            if (rem >= 3) k1 = k1 xor ((data[index + 2].toLong() and 0xFFL) shl 16)
            if (rem >= 2) k1 = k1 xor ((data[index + 1].toLong() and 0xFFL) shl 8)
            k1 = k1 xor (data[index].toLong() and 0xFFL)
            k1 *= c1
            k1 = k1.rotateLeft(r1)
            k1 *= c2
            h1 = h1 xor k1
        }

        h1 = h1 xor length.toLong()
        h2 = h2 xor length.toLong()

        h1 += h2
        h2 += h1

        h1 = fmix64(h1)
        h2 = fmix64(h2)

        h1 += h2
        h2 += h1

        return longArrayOf(h1, h2)
    }

    private fun fmix64(hash: Long): Long {
        var h = hash
        h = h xor (h ushr 33)
        h *= 0xff51afd7ed558ccdUL.toLong()
        h = h xor (h ushr 33)
        h *= 0xc4ceb9fe1a85ec53UL.toLong()
        h = h xor (h ushr 33)
        return h
    }

    /** Generates a non-cryptographic 16-byte ([ID_LENGTH]) segment/commit ID. */
    public fun randomId(): ByteArray {
        val lo = nextIdLo + 1UL
        val hi = if (lo == 0UL) nextIdHi + 1UL else nextIdHi
        nextIdLo = lo
        nextIdHi = hi
        val result = ByteArray(ID_LENGTH)
        BitUtil.writeLongBE(result, 0, hi.toLong())
        BitUtil.writeLongBE(result, 8, lo.toLong())
        return result
    }

    /**
     * Renders an ID [ByteArray] as a lowercase hex string for diagnostics, matching Lucene's
     * `StringHelper.idToString`. Returns `"(null)"` for `null` and appends `" (INVALID FORMAT)"`
     * when `id.size != ID_LENGTH`.
     */
    public fun idToString(id: ByteArray?): String {
        if (id == null) return "(null)"
        val sb = StringBuilder(id.size * 2 + 20)
        for (b in id) {
            val v = b.toInt() and 0xFF
            sb.append(HEX_DIGITS[v ushr 4])
            sb.append(HEX_DIGITS[v and 0x0F])
        }
        if (id.size != ID_LENGTH) {
            sb.append(" (INVALID FORMAT)")
        }
        return sb.toString()
    }

    /**
     * Converts each integer element of [ints] to an unsigned byte (`0..255`) in a [BytesRef].
     *
     * @throws IllegalArgumentException if any element is outside `0..255`.
     */
    public fun intsRefToBytesRef(ints: IntsRef): BytesRef {
        val bytes = ByteArray(ints.length)
        for (i in 0 until ints.length) {
            val x = ints.ints[ints.offset + i]
            if (x < 0 || x > 255) {
                throw IllegalArgumentException("int at pos=$i with value=$x is out-of-bounds for byte")
            }
            bytes[i] = x.toByte()
        }
        return BytesRef(bytes)
    }
}

/**
 * Specialized [Comparator] for [BytesRef] keys that allows [StringSorter] and [StableStringSorter]
 * to switch to MSB radix sorting via [byteAt].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.BytesRefComparator`.
 */
public abstract class BytesRefComparator protected constructor(
    /** Maximum number of bytes to inspect when ordering two [BytesRef] instances. */
    public val comparedBytesCount: Int,
) : Comparator<BytesRef> {

    /**
     * Returns the unsigned byte (`0..255`) to compare at byte index [i], or `-1` if no more bytes
     * are available in [ref] for comparison.
     */
    protected abstract fun byteAt(ref: BytesRef, i: Int): Int

    internal fun byteAtInternal(ref: BytesRef, i: Int): Int = byteAt(ref, i)

    final override fun compare(a: BytesRef, b: BytesRef): Int = compare(a, b, 0)

    /**
     * Compares [o1] and [o2] assuming bytes at indices `0 until k` have already compared equal.
     */
    public open fun compare(o1: BytesRef, o2: BytesRef, k: Int): Int {
        for (i in k until comparedBytesCount) {
            val b1 = byteAt(o1, i)
            val b2 = byteAt(o2, i)
            if (b1 != b2) {
                return b1 - b2
            } else if (b1 == -1) {
                break
            }
        }
        return 0
    }

    public companion object {
        /** Unsigned lexicographical [BytesRefComparator]. */
        public val NATURAL: BytesRefComparator = object : BytesRefComparator(Int.MAX_VALUE) {
            override fun byteAt(ref: BytesRef, i: Int): Int =
                if (ref.length <= i) -1 else ref.bytes[ref.offset + i].toInt() and 0xFF

            override fun compare(o1: BytesRef, o2: BytesRef, k: Int): Int {
                val len1 = o1.length - k
                val len2 = o2.length - k
                if (len1 <= 0 && len2 <= 0) return 0
                if (len1 <= 0) return -1
                if (len2 <= 0) return 1
                val minLen = minOf(len1, len2)
                val base1 = o1.offset + k
                val base2 = o2.offset + k
                for (i in 0 until minLen) {
                    val b1 = o1.bytes[base1 + i].toInt() and 0xFF
                    val b2 = o2.bytes[base2 + i].toInt() and 0xFF
                    if (b1 != b2) return b1 - b2
                }
                return len1 - len2
            }
        }
    }
}

/**
 * [BytesRef]-keyed [Sorter] that uses an MSB radix sort when constructed with a
 * [BytesRefComparator], and falls back to [IntroSorter] otherwise.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.StringSorter`.
 */
public abstract class StringSorter protected constructor(
    private val cmp: Comparator<BytesRef>,
) : Sorter() {

    /** Reusable scratch builder available to [get] implementations for slot `i`. */
    protected val scratch1: BytesRefBuilder = BytesRefBuilder()

    /** Second reusable scratch builder available to [get] implementations for slot `j`. */
    protected val scratch2: BytesRefBuilder = BytesRefBuilder()

    /** Reusable scratch builder holding the pivot bytes in [fallbackSorter]. */
    protected val pivotBuilder: BytesRefBuilder = BytesRefBuilder()

    /** Returns the [BytesRef] key for slot [i], optionally materializing into [builder]. */
    protected abstract fun get(builder: BytesRefBuilder, i: Int): BytesRef

    override fun compare(i: Int, j: Int): Int {
        val left = get(scratch1, i)
        val right = get(scratch2, j)
        return cmp.compare(left, right)
    }

    override fun sort(from: Int, to: Int) {
        if (cmp is BytesRefComparator) {
            radixSorter(cmp).sort(from, to)
        } else {
            fallbackSorter(cmp).sort(from, to)
        }
    }

    /** MSB radix [Sorter] delegating swaps and byte extraction back to this [StringSorter]. */
    protected open inner class MSBStringRadixSorter(
        private val bytesComparator: BytesRefComparator,
    ) : MSBRadixSorter(bytesComparator.comparedBytesCount) {

        override fun swap(i: Int, j: Int) {
            this@StringSorter.swap(i, j)
        }

        override fun byteAt(i: Int, k: Int): Int {
            val ref = get(scratch1, i)
            return bytesComparator.byteAtInternal(ref, k)
        }

        override fun getFallbackSorter(k: Int): Sorter =
            fallbackSorter(Comparator { o1, o2 -> bytesComparator.compare(o1, o2, k) })
    }

    /** Returns the radix [Sorter] used when `cmp` is a [BytesRefComparator]. */
    protected open fun radixSorter(cmp: BytesRefComparator): Sorter = MSBStringRadixSorter(cmp)

    /** Returns the comparison [Sorter] used as a fallback or below the radix bucket threshold. */
    protected open fun fallbackSorter(cmp: Comparator<BytesRef>): Sorter = object : IntroSorter() {
        private var pivot: BytesRef = BytesRef.EMPTY

        override fun swap(i: Int, j: Int) {
            this@StringSorter.swap(i, j)
        }

        override fun compare(i: Int, j: Int): Int {
            val left = get(scratch1, i)
            val right = get(scratch2, j)
            return cmp.compare(left, right)
        }

        override fun setPivot(i: Int) {
            pivot = get(pivotBuilder, i)
        }

        override fun comparePivot(j: Int): Int {
            val right = get(scratch1, j)
            return cmp.compare(pivot, right)
        }
    }
}

/**
 * Stable [StringSorter] variant that preserves the relative order of equal keys via subclass
 * [save]/[restore] temporary storage hooks, matching Apache Lucene's `StableStringSorter`.
 */
public abstract class StableStringSorter protected constructor(
    cmp: Comparator<BytesRef>,
) : StringSorter(cmp) {

    /** Saves the entry at primary slot [i] into temporary storage slot [j]. */
    protected abstract fun save(i: Int, j: Int)

    /** Restores entries from temporary storage slice `[i, j)` back into primary slice `[i, j)`. */
    protected abstract fun restore(i: Int, j: Int)

    override fun radixSorter(cmp: BytesRefComparator): Sorter =
        object : StableMSBRadixSorter(cmp.comparedBytesCount) {
            override fun save(i: Int, j: Int) {
                this@StableStringSorter.save(i, j)
            }

            override fun restore(i: Int, j: Int) {
                this@StableStringSorter.restore(i, j)
            }

            override fun swap(i: Int, j: Int) {
                this@StableStringSorter.swap(i, j)
            }

            override fun byteAt(i: Int, k: Int): Int {
                val ref = get(scratch1, i)
                return cmp.byteAtInternal(ref, k)
            }

            override fun getFallbackSorter(k: Int): Sorter =
                fallbackSorter(Comparator { o1, o2 -> cmp.compare(o1, o2, k) })
        }

    override fun fallbackSorter(cmp: Comparator<BytesRef>): Sorter = object : StableMSBRadixSorter.MergeSorter() {
        override fun save(i: Int, j: Int) {
            this@StableStringSorter.save(i, j)
        }

        override fun restore(i: Int, j: Int) {
            this@StableStringSorter.restore(i, j)
        }

        override fun compare(i: Int, j: Int): Int {
            val left = get(scratch1, i)
            val right = get(scratch2, j)
            return cmp.compare(left, right)
        }

        override fun swap(i: Int, j: Int) {
            this@StableStringSorter.swap(i, j)
        }
    }
}
