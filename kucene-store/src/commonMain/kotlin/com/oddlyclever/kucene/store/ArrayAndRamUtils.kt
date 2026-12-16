package com.oddlyclever.kucene.store

import kotlin.math.floor

/**
 * Contract for structures capable of reporting approximate heap memory usage and child resources,
 * matching Apache Lucene 10.6's `org.apache.lucene.util.Accountable`.
 */
public interface Accountable {
    /** Returns the memory usage of this object and its owned resources in bytes. */
    public fun ramBytesUsed(): Long

    /** Returns nested child [Accountable] resources contributing to [ramBytesUsed]. */
    public fun getChildResources(): Collection<Accountable> = emptyList()

    public companion object {
        /** Empty [Accountable] reporting `0` bytes and no child resources. */
        public val NULL_ACCOUNTABLE: Accountable = object : Accountable {
            override fun ramBytesUsed(): Long = 0L
        }
    }
}

/**
 * Multiplatform object-size constants, alignment helpers, and human-readable byte formatting
 * matching Apache Lucene 10.6's `org.apache.lucene.util.RamUsageEstimator`.
 *
 * Lucene's JVM reflection-based object-graph sizing helpers (`shallowSizeOf(Object)` /
 * `sizeOfObject`) are intentionally omitted in pure-Kotlin `commonMain`; use [Accountable] and the
 * `shallowSizeOf*` array/constant helpers instead.
 */
public object RamUsageEstimator {
    /** Bytes in one kibibyte (`1024`). */
    public const val ONE_KB: Long = 1024L

    /** Bytes in one mebibyte (`1024 * 1024`). */
    public const val ONE_MB: Long = ONE_KB * ONE_KB

    /** Bytes in one gibibyte (`1024 * 1024 * 1024`). */
    public const val ONE_GB: Long = ONE_KB * ONE_MB

    /** Object alignment boundary in bytes (`8`). */
    public const val NUM_BYTES_OBJECT_ALIGNMENT: Int = 8

    /** Compressed 64-bit JVM object reference size in bytes (`4`). */
    public const val NUM_BYTES_OBJECT_REF: Int = 4

    /** Compressed 64-bit JVM object header size in bytes (`12`). */
    public const val NUM_BYTES_OBJECT_HEADER: Int = 8 + NUM_BYTES_OBJECT_REF

    /** Aligned 64-bit JVM array header size in bytes (`16`). */
    public const val NUM_BYTES_ARRAY_HEADER: Int = 16

    /** Default RAM usage estimate assigned to unknown queries (`1024`). */
    public const val QUERY_DEFAULT_RAM_BYTES_USED: Int = 1024

    /** Default RAM usage estimate assigned to unknown objects (`256`). */
    public const val UNKNOWN_DEFAULT_RAM_BYTES_USED: Int = 256

    /** Approximate per-entry overhead for hash map / hash set tables (`16`). */
    public const val HASHTABLE_RAM_BYTES_PER_ENTRY: Long = (2L * NUM_BYTES_OBJECT_REF) * 2L

    /** Approximate per-entry overhead for linked hash tables (`24`). */
    public const val LINKED_HASHTABLE_RAM_BYTES_PER_ENTRY: Long =
        HASHTABLE_RAM_BYTES_PER_ENTRY + 2L * NUM_BYTES_OBJECT_REF

    /** Aligns [size] up to the next multiple of [NUM_BYTES_OBJECT_ALIGNMENT]. */
    public fun alignObjectSize(size: Long): Long {
        val padded = size + NUM_BYTES_OBJECT_ALIGNMENT - 1L
        return padded - (padded % NUM_BYTES_OBJECT_ALIGNMENT)
    }

    /** Returns the estimated size in bytes of [arr]. */
    public fun sizeOf(arr: ByteArray): Long = alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + arr.size)

    /** Returns the estimated size in bytes of [arr]. */
    public fun sizeOf(arr: BooleanArray): Long = alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + arr.size)

    /** Returns the estimated size in bytes of [arr]. */
    public fun sizeOf(arr: CharArray): Long =
        alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + Char.SIZE_BYTES.toLong() * arr.size)

    /** Returns the estimated size in bytes of [arr]. */
    public fun sizeOf(arr: ShortArray): Long =
        alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + Short.SIZE_BYTES.toLong() * arr.size)

    /** Returns the estimated size in bytes of [arr]. */
    public fun sizeOf(arr: IntArray): Long =
        alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + Int.SIZE_BYTES.toLong() * arr.size)

    /** Returns the estimated size in bytes of [arr]. */
    public fun sizeOf(arr: FloatArray): Long =
        alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + Float.SIZE_BYTES.toLong() * arr.size)

    /** Returns the estimated size in bytes of [arr]. */
    public fun sizeOf(arr: LongArray): Long =
        alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + Long.SIZE_BYTES.toLong() * arr.size)

    /** Returns the estimated size in bytes of [arr]. */
    public fun sizeOf(arr: DoubleArray): Long =
        alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + Double.SIZE_BYTES.toLong() * arr.size)

    /** Returns the shallow size in bytes of reference array [arr]. */
    public fun shallowSizeOf(arr: Array<out Any?>): Long =
        alignObjectSize(NUM_BYTES_ARRAY_HEADER.toLong() + NUM_BYTES_OBJECT_REF.toLong() * arr.size)

    /** Shallow alias for [sizeOf]. */
    public fun shallowSizeOf(arr: ByteArray): Long = sizeOf(arr)

    /** Shallow alias for [sizeOf]. */
    public fun shallowSizeOf(arr: BooleanArray): Long = sizeOf(arr)

    /** Shallow alias for [sizeOf]. */
    public fun shallowSizeOf(arr: CharArray): Long = sizeOf(arr)

    /** Shallow alias for [sizeOf]. */
    public fun shallowSizeOf(arr: ShortArray): Long = sizeOf(arr)

    /** Shallow alias for [sizeOf]. */
    public fun shallowSizeOf(arr: IntArray): Long = sizeOf(arr)

    /** Shallow alias for [sizeOf]. */
    public fun shallowSizeOf(arr: FloatArray): Long = sizeOf(arr)

    /** Shallow alias for [sizeOf]. */
    public fun shallowSizeOf(arr: LongArray): Long = sizeOf(arr)

    /** Shallow alias for [sizeOf]. */
    public fun shallowSizeOf(arr: DoubleArray): Long = sizeOf(arr)

    /** Returns the estimated size in bytes of [s] (`0` when `null`). */
    public fun sizeOf(s: String?): Long {
        if (s == null) return 0L
        val stringHeader = alignObjectSize(NUM_BYTES_OBJECT_HEADER.toLong() + NUM_BYTES_OBJECT_REF + Int.SIZE_BYTES + 1L)
        return alignObjectSize(stringHeader + NUM_BYTES_ARRAY_HEADER.toLong() + Char.SIZE_BYTES.toLong() * s.length)
    }

    /** Returns the estimated size in bytes of string array [arr] including non-null elements. */
    public fun sizeOf(arr: Array<String?>): Long {
        var size = shallowSizeOf(arr)
        for (s in arr) {
            if (s != null) size += sizeOf(s)
        }
        return size
    }

    /** Returns [accountable.ramBytesUsed] or `0` when [accountable] is `null`. */
    public fun sizeOf(accountable: Accountable?): Long = accountable?.ramBytesUsed() ?: 0L

    /** Returns shallow array size plus summed [Accountable.ramBytesUsed] of non-null elements. */
    public fun sizeOf(accountables: Array<out Accountable?>): Long {
        var size = shallowSizeOf(accountables)
        for (accountable in accountables) {
            if (accountable != null) size += accountable.ramBytesUsed()
        }
        return size
    }

    /** Formats [bytes] in human-readable units (`GB`, `MB`, `KB`, or `bytes`) matching Lucene 10.6. */
    public fun humanReadableUnits(bytes: Long): String = when {
        bytes / ONE_GB > 0 -> formatOneDecimal(bytes.toFloat() / ONE_GB) + " GB"
        bytes / ONE_MB > 0 -> formatOneDecimal(bytes.toFloat() / ONE_MB) + " MB"
        bytes / ONE_KB > 0 -> formatOneDecimal(bytes.toFloat() / ONE_KB) + " KB"
        else -> "$bytes bytes"
    }

    private fun formatOneDecimal(v: Float): String {
        val tenths = roundHalfEven(v.toDouble() * 10.0)
        val whole = tenths / 10L
        val frac = tenths % 10L
        return if (frac == 0L) whole.toString() else "$whole.$frac"
    }

    private fun roundHalfEven(x: Double): Long {
        val f = floor(x)
        val diff = x - f
        return when {
            diff > 0.5 -> f.toLong() + 1L
            diff < 0.5 -> f.toLong()
            else -> {
                val base = f.toLong()
                if ((base and 1L) == 0L) base else base + 1L
            }
        }
    }
}

/**
 * Formatting and snapshot wrapper helpers for [Accountable] trees, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.Accountables`.
 */
public object Accountables {
    /** Formats [a] and its nested [Accountable.getChildResources] tree for debugging. */
    public fun toString(a: Accountable): String {
        val sb = StringBuilder()
        toString(sb, a, 0)
        return sb.toString()
    }

    private fun toString(dest: StringBuilder, a: Accountable, depth: Int) {
        for (i in 1 until depth) {
            dest.append("    ")
        }
        if (depth > 0) {
            dest.append("|-- ")
        }
        dest.append(a.toString())
        dest.append(": ")
        dest.append(RamUsageEstimator.humanReadableUnits(a.ramBytesUsed()))
        dest.append('\n')
        for (child in a.getChildResources()) {
            toString(dest, child, depth + 1)
        }
    }

    /** Returns an immutable snapshot wrapping [input] with `"$description [$input]"`. */
    public fun namedAccountable(description: String, input: Accountable): Accountable =
        namedAccountable("$description [$input]", input.getChildResources(), input.ramBytesUsed())

    /** Returns an immutable leaf [Accountable] with [description] and [bytes]. */
    public fun namedAccountable(description: String, bytes: Long): Accountable =
        namedAccountable(description, emptyList(), bytes)

    /** Returns an immutable snapshot list from [map], named `"$prefix '$key' [...]"`, sorted by description. */
    public fun namedAccountables(prefix: String, map: Map<*, Accountable>): List<Accountable> {
        val resources = ArrayList<Accountable>(map.size)
        for ((k, v) in map) {
            resources += namedAccountable("$prefix '$k'", v)
        }
        resources.sortBy { it.toString() }
        return resources.toList()
    }

    /** Returns an immutable snapshot [Accountable] holding [description], [children], and [bytes]. */
    public fun namedAccountable(
        description: String,
        children: Collection<Accountable>,
        bytes: Long,
    ): Accountable = object : Accountable {
        override fun ramBytesUsed(): Long = bytes
        override fun getChildResources(): Collection<Accountable> = children
        override fun toString(): String = description
    }
}

/**
 * Array resizing, parsing, copying, sorting, selection, and unsigned-byte comparison utilities
 * matching Apache Lucene 10.6's `org.apache.lucene.util.ArrayUtil`.
 */
public object ArrayUtil {
    private const val PARSING_EXCEPTION_MESSAGE: String = "Unable to parse"

    /** Maximum array length (`Int.MAX_VALUE - RamUsageEstimator.NUM_BYTES_ARRAY_HEADER`). */
    public const val MAX_ARRAY_LENGTH: Int = Int.MAX_VALUE - RamUsageEstimator.NUM_BYTES_ARRAY_HEADER

    /** Parses integer characters in `chars[offset until offset + len]` in base [radix] (default `10`). */
    public fun parseInt(chars: CharArray, offset: Int, len: Int, radix: Int = 10): Int {
        if (radix !in 2..36) {
            throw NumberFormatException("Invalid radix: $radix")
        }
        if (len == 0) {
            throw NumberFormatException("chars length is 0")
        }
        var curOffset = offset
        var curLen = len
        val negative = chars[curOffset] == '-'
        if (negative && 1 >= curLen) {
            throw NumberFormatException("can't convert to an int")
        }
        if (negative) {
            curOffset++
            curLen--
        }
        return parseDigits(chars, curOffset, curLen, radix, negative)
    }

    private fun parseDigits(
        chars: CharArray,
        offset: Int,
        len: Int,
        radix: Int,
        negative: Boolean,
    ): Int {
        val max = Int.MIN_VALUE / radix
        var result = 0
        for (i in 0 until len) {
            val digit = chars[i + offset].digitToIntOrNull(radix)
                ?: throw NumberFormatException(PARSING_EXCEPTION_MESSAGE)
            if (max > result) {
                throw NumberFormatException(PARSING_EXCEPTION_MESSAGE)
            }
            val next = result * radix - digit
            if (next > result) {
                throw NumberFormatException(PARSING_EXCEPTION_MESSAGE)
            }
            result = next
        }
        if (!negative) {
            result = -result
            if (result < 0) {
                throw NumberFormatException(PARSING_EXCEPTION_MESSAGE)
            }
        }
        return result
    }

    /**
     * Returns an 8-byte-aligned capacity `>= minTargetSize` with amortized exponential growth,
     * matching Lucene 10.6's 64-bit `ArrayUtil.oversize`.
     */
    public fun oversize(minTargetSize: Int, bytesPerElement: Int): Int {
        require(minTargetSize >= 0) { "invalid array size $minTargetSize" }
        if (minTargetSize == 0) return 0
        require(minTargetSize <= MAX_ARRAY_LENGTH) {
            "requested array size $minTargetSize exceeds maximum array ($MAX_ARRAY_LENGTH)"
        }
        var extra = minTargetSize shr 3
        if (extra < 3) extra = 3
        val newSize = minTargetSize + extra
        if (newSize + 7 < 0 || newSize + 7 > MAX_ARRAY_LENGTH) {
            return MAX_ARRAY_LENGTH
        }
        return when (bytesPerElement) {
            4 -> (newSize + 1) and 0x7ffffffe
            2 -> (newSize + 3) and 0x7ffffffc
            1 -> (newSize + 7) and 0x7ffffff8
            8 -> newSize
            else -> newSize
        }
    }

    /** Returns a copy of [array] sized to [newLength]. */
    public fun <T> growExact(array: Array<T?>, newLength: Int): Array<T?> =
        array.copyOf(newLength)

    /** Returns [array] if length `>= minSize`, otherwise grows via [oversize]. */
    public fun <T> grow(array: Array<T?>, minSize: Int = 1 + array.size): Array<T?> {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) {
            growExact(array, oversize(minSize, RamUsageEstimator.NUM_BYTES_OBJECT_REF))
        } else {
            array
        }
    }

    /** Returns a copy of [array] sized to [newLength]. */
    public fun growExact(array: ShortArray, newLength: Int): ShortArray = array.copyOf(newLength)

    /** Grows [array] to at least [minSize] (default `1 + array.size`) via [oversize]. */
    public fun grow(array: ShortArray, minSize: Int = 1 + array.size): ShortArray {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) growExact(array, oversize(minSize, Short.SIZE_BYTES)) else array
    }

    /** Returns a copy of [array] sized to [newLength]. */
    public fun growExact(array: FloatArray, newLength: Int): FloatArray = array.copyOf(newLength)

    /** Grows [array] to at least [minSize] without exceeding [maxLength]. */
    public fun growInRange(array: FloatArray, minLength: Int, maxLength: Int): FloatArray {
        require(minLength >= 0) { "minLength must be positive (got $minLength)" }
        require(minLength <= maxLength) {
            "requested minimum array length $minLength is larger than requested maximum array length $maxLength"
        }
        if (array.size >= minLength) return array
        return growExact(array, minOf(maxLength, oversize(minLength, Float.SIZE_BYTES)))
    }

    /** Grows [array] to at least [minSize] (default `1 + array.size`) via [oversize]. */
    public fun grow(array: FloatArray, minSize: Int = 1 + array.size): FloatArray =
        growInRange(array, minSize, Int.MAX_VALUE)

    /** Returns a copy of [array] sized to [newLength]. */
    public fun growExact(array: DoubleArray, newLength: Int): DoubleArray = array.copyOf(newLength)

    /** Grows [array] to at least [minSize] (default `1 + array.size`) via [oversize]. */
    public fun grow(array: DoubleArray, minSize: Int = 1 + array.size): DoubleArray {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) growExact(array, oversize(minSize, Double.SIZE_BYTES)) else array
    }

    /** Returns a copy of [array] sized to [newLength]. */
    public fun growExact(array: IntArray, newLength: Int): IntArray = array.copyOf(newLength)

    /** Grows [array] to at least [minLength] without exceeding [maxLength]. */
    public fun growInRange(array: IntArray, minLength: Int, maxLength: Int): IntArray {
        require(minLength >= 0) { "length must be positive (got $minLength)" }
        require(minLength <= maxLength) {
            "requested minimum array length $minLength is larger than requested maximum array length $maxLength"
        }
        if (array.size >= minLength) return array
        return growExact(array, minOf(maxLength, oversize(minLength, Int.SIZE_BYTES)))
    }

    /** Grows [array] to at least [minSize] (default `1 + array.size`) via [oversize]. */
    public fun grow(array: IntArray, minSize: Int = 1 + array.size): IntArray =
        growInRange(array, minSize, Int.MAX_VALUE)

    /** Returns an oversized `IntArray` of at least [minSize] without copying existing elements. */
    public fun growNoCopy(array: IntArray, minSize: Int): IntArray {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) IntArray(oversize(minSize, Int.SIZE_BYTES)) else array
    }

    /** Returns a copy of [array] sized to [newLength]. */
    public fun growExact(array: LongArray, newLength: Int): LongArray = array.copyOf(newLength)

    /** Grows [array] to at least [minSize] (default `1 + array.size`) via [oversize]. */
    public fun grow(array: LongArray, minSize: Int = 1 + array.size): LongArray {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) growExact(array, oversize(minSize, Long.SIZE_BYTES)) else array
    }

    /** Returns an oversized `LongArray` of at least [minSize] without copying existing elements. */
    public fun growNoCopy(array: LongArray, minSize: Int): LongArray {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) LongArray(oversize(minSize, Long.SIZE_BYTES)) else array
    }

    /** Returns a copy of [array] sized to [newLength]. */
    public fun growExact(array: ByteArray, newLength: Int): ByteArray = array.copyOf(newLength)

    /** Grows [array] to at least [minSize] (default `1 + array.size`) via [oversize]. */
    public fun grow(array: ByteArray, minSize: Int = 1 + array.size): ByteArray {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) growExact(array, oversize(minSize, Byte.SIZE_BYTES)) else array
    }

    /** Returns an oversized `ByteArray` of at least [minSize] without copying existing elements. */
    public fun growNoCopy(array: ByteArray, minSize: Int): ByteArray {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) ByteArray(oversize(minSize, Byte.SIZE_BYTES)) else array
    }

    /** Returns a copy of [array] sized to [newLength]. */
    public fun growExact(array: CharArray, newLength: Int): CharArray = array.copyOf(newLength)

    /** Grows [array] to at least [minSize] (default `1 + array.size`) via [oversize]. */
    public fun grow(array: CharArray, minSize: Int = 1 + array.size): CharArray {
        require(minSize >= 0) { "size must be positive (got $minSize)" }
        return if (array.size < minSize) growExact(array, oversize(minSize, Char.SIZE_BYTES)) else array
    }

    /** Computes the reverse-order hash code over `array[start until end]` matching Lucene's `ArrayUtil.hashCode`. */
    public fun hashCode(array: CharArray, start: Int, end: Int): Int {
        var code = 0
        for (i in end - 1 downTo start) {
            code = code * 31 + array[i].code
        }
        return code
    }

    /** Swaps elements [i] and [j] in [arr]. */
    public fun <T> swap(arr: Array<T>, i: Int, j: Int) {
        val tmp = arr[i]
        arr[i] = arr[j]
        arr[j] = tmp
    }

    /** Sorts `a[fromIndex until toIndex]` using introsort with [comp]. */
    public fun <T> introSort(a: Array<T>, fromIndex: Int, toIndex: Int, comp: Comparator<in T>) {
        if (toIndex - fromIndex <= 1) return
        ArrayIntroSorter(a, comp).sort(fromIndex, toIndex)
    }

    /** Sorts [a] in place using introsort with [comp]. */
    public fun <T> introSort(a: Array<T>, comp: Comparator<in T>): Unit =
        introSort(a, 0, a.size, comp)

    /** Sorts `a[fromIndex until toIndex]` in natural order using introsort. */
    public fun <T : Comparable<T>> introSort(a: Array<T>, fromIndex: Int = 0, toIndex: Int = a.size) {
        if (toIndex - fromIndex <= 1) return
        introSort(a, fromIndex, toIndex, naturalOrder())
    }

    /** Sorts `a[fromIndex until toIndex]` using timsort with [comp]. */
    public fun <T> timSort(a: Array<T>, fromIndex: Int, toIndex: Int, comp: Comparator<in T>) {
        if (toIndex - fromIndex <= 1) return
        ArrayTimSorter(a, comp, a.size / 64).sort(fromIndex, toIndex)
    }

    /** Sorts [a] in place using timsort with [comp]. */
    public fun <T> timSort(a: Array<T>, comp: Comparator<in T>): Unit =
        timSort(a, 0, a.size, comp)

    /** Sorts `a[fromIndex until toIndex]` in natural order using timsort. */
    public fun <T : Comparable<T>> timSort(a: Array<T>, fromIndex: Int = 0, toIndex: Int = a.size) {
        if (toIndex - fromIndex <= 1) return
        timSort(a, fromIndex, toIndex, naturalOrder())
    }

    /** Partitions `arr[from until to)` so the element at [k] matches sorted position per [comparator]. */
    public fun <T> select(arr: Array<T>, from: Int, to: Int, k: Int, comparator: Comparator<in T>) {
        object : IntroSelector() {
            private var pivot: Any? = null

            override fun swap(i: Int, j: Int) {
                ArrayUtil.swap(arr, i, j)
            }

            override fun setPivot(i: Int) {
                pivot = arr[i]
            }

            @Suppress("UNCHECKED_CAST")
            override fun comparePivot(j: Int): Int = comparator.compare(pivot as T, arr[j])
        }.select(from, to, k)
    }

    /** Copies [array] into a new array. */
    public fun copyArray(array: ByteArray): ByteArray = array.copyOf()

    /** Copies range `[from, to)` of [array] into a new array. */
    public fun copyOfSubArray(array: ByteArray, from: Int, to: Int): ByteArray = array.copyOfRange(from, to)

    /** Copies [array] into a new array. */
    public fun copyArray(array: CharArray): CharArray = array.copyOf()

    /** Copies range `[from, to)` of [array] into a new array. */
    public fun copyOfSubArray(array: CharArray, from: Int, to: Int): CharArray = array.copyOfRange(from, to)

    /** Copies [array] into a new array. */
    public fun copyArray(array: ShortArray): ShortArray = array.copyOf()

    /** Copies range `[from, to)` of [array] into a new array. */
    public fun copyOfSubArray(array: ShortArray, from: Int, to: Int): ShortArray = array.copyOfRange(from, to)

    /** Copies [array] into a new array. */
    public fun copyArray(array: IntArray): IntArray = array.copyOf()

    /** Copies range `[from, to)` of [array] into a new array. */
    public fun copyOfSubArray(array: IntArray, from: Int, to: Int): IntArray = array.copyOfRange(from, to)

    /** Copies [array] into a new array. */
    public fun copyArray(array: LongArray): LongArray = array.copyOf()

    /** Copies range `[from, to)` of [array] into a new array. */
    public fun copyOfSubArray(array: LongArray, from: Int, to: Int): LongArray = array.copyOfRange(from, to)

    /** Copies [array] into a new array. */
    public fun copyArray(array: FloatArray): FloatArray = array.copyOf()

    /** Copies range `[from, to)` of [array] into a new array. */
    public fun copyOfSubArray(array: FloatArray, from: Int, to: Int): FloatArray = array.copyOfRange(from, to)

    /** Copies [array] into a new array. */
    public fun copyArray(array: DoubleArray): DoubleArray = array.copyOf()

    /** Copies range `[from, to)` of [array] into a new array. */
    public fun copyOfSubArray(array: DoubleArray, from: Int, to: Int): DoubleArray = array.copyOfRange(from, to)

    /** Copies [array] into a new array. */
    public fun <T> copyArray(array: Array<T>): Array<T> = array.copyOf()

    /** Copies range `[from, to)` of [array] into a new array. */
    public fun <T> copyOfSubArray(array: Array<T>, from: Int, to: Int): Array<T> = array.copyOfRange(from, to)

    /** Fixed-width byte-slice comparator matching `ArrayUtil.ByteArrayComparator`. */
    public fun interface ByteArrayComparator {
        /** Compares `a[aOffset until aOffset + n]` and `b[bOffset until bOffset + n]` as unsigned bytes. */
        public fun compare(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int): Int
    }

    /** Returns an unsigned lexicographical comparator for slices of length [numBytes]. */
    public fun getUnsignedComparator(numBytes: Int): ByteArrayComparator = when (numBytes) {
        Long.SIZE_BYTES -> ByteArrayComparator(::compareUnsigned8)
        Int.SIZE_BYTES -> ByteArrayComparator(::compareUnsigned4)
        else -> ByteArrayComparator { a, aOffset, b, bOffset ->
            for (i in 0 until numBytes) {
                val ai = a[aOffset + i].toInt() and 0xFF
                val bi = b[bOffset + i].toInt() and 0xFF
                if (ai != bi) return@ByteArrayComparator ai - bi
            }
            0
        }
    }

    /** Compares 8 big-endian unsigned bytes from [a] at [aOffset] and [b] at [bOffset]. */
    public fun compareUnsigned8(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int): Int {
        val av = ((a[aOffset].toLong() and 0xFFL) shl 56) or
            ((a[aOffset + 1].toLong() and 0xFFL) shl 48) or
            ((a[aOffset + 2].toLong() and 0xFFL) shl 40) or
            ((a[aOffset + 3].toLong() and 0xFFL) shl 32) or
            ((a[aOffset + 4].toLong() and 0xFFL) shl 24) or
            ((a[aOffset + 5].toLong() and 0xFFL) shl 16) or
            ((a[aOffset + 6].toLong() and 0xFFL) shl 8) or
            (a[aOffset + 7].toLong() and 0xFFL)
        val bv = ((b[bOffset].toLong() and 0xFFL) shl 56) or
            ((b[bOffset + 1].toLong() and 0xFFL) shl 48) or
            ((b[bOffset + 2].toLong() and 0xFFL) shl 40) or
            ((b[bOffset + 3].toLong() and 0xFFL) shl 32) or
            ((b[bOffset + 4].toLong() and 0xFFL) shl 24) or
            ((b[bOffset + 5].toLong() and 0xFFL) shl 16) or
            ((b[bOffset + 6].toLong() and 0xFFL) shl 8) or
            (b[bOffset + 7].toLong() and 0xFFL)
        return av.toULong().compareTo(bv.toULong())
    }

    /** Compares 4 big-endian unsigned bytes from [a] at [aOffset] and [b] at [bOffset]. */
    public fun compareUnsigned4(a: ByteArray, aOffset: Int, b: ByteArray, bOffset: Int): Int {
        val av = ((a[aOffset].toInt() and 0xFF) shl 24) or
            ((a[aOffset + 1].toInt() and 0xFF) shl 16) or
            ((a[aOffset + 2].toInt() and 0xFF) shl 8) or
            (a[aOffset + 3].toInt() and 0xFF)
        val bv = ((b[bOffset].toInt() and 0xFF) shl 24) or
            ((b[bOffset + 1].toInt() and 0xFF) shl 16) or
            ((b[bOffset + 2].toInt() and 0xFF) shl 8) or
            (b[bOffset + 3].toInt() and 0xFF)
        return av.toUInt().compareTo(bv.toUInt())
    }
}

/**
 * Unicode simple case folding across the 225 exceptions where case-folding differs from
 * `lowercase` in Apache Lucene 10.6 (`org.apache.lucene.util.SimpleCaseFolding`), plus BMP and
 * supplementary Unicode lowercase fallback.
 */
public object SimpleCaseFolding {
    /** Returns the simple case-folded code point for [codePoint]. */
    public fun fold(codePoint: Int): Int = when (codePoint) {
        0x00B5 -> 0x03BC
        0x0130 -> 0x0130
        0x017F -> 0x0073
        0x0345 -> 0x03B9
        0x03C2 -> 0x03C3
        0x03D0 -> 0x03B2
        0x03D1 -> 0x03B8
        0x03D5 -> 0x03C6
        0x03D6 -> 0x03C0
        0x03F0 -> 0x03BA
        0x03F1 -> 0x03C1
        0x03F5 -> 0x03B5
        in 0x13A0..0x13F5 -> codePoint
        in 0x13F8..0x13FD -> codePoint - 8
        0x1C80 -> 0x0432
        0x1C81 -> 0x0434
        0x1C82 -> 0x043E
        0x1C83 -> 0x0441
        0x1C84 -> 0x0442
        0x1C85 -> 0x0442
        0x1C86 -> 0x044A
        0x1C87 -> 0x0463
        0x1C88 -> 0xA64B
        0x1C89 -> 0x1C8A
        0x1E9B -> 0x1E61
        0x1FBE -> 0x03B9
        0x1FD3 -> 0x0390
        0x1FE3 -> 0x03B0
        0xA7CB -> 0x0264
        0xA7CC -> 0xA7CD
        0xA7DA -> 0xA7DB
        0xA7DC -> 0x019B
        in 0xAB70..0xABBF -> codePoint - 0x97D0
        0xFB05 -> 0xFB06
        in 0x10D50..0x10D65 -> codePoint + 0x20
        in 0..0xFFFF -> codePoint.toChar().lowercaseChar().code
        in 0x10400..0x10427 -> codePoint + 0x28
        in 0x104B0..0x104D3 -> codePoint + 0x28
        in 0x10570..0x1057A,
        in 0x1057C..0x1058A,
        in 0x1058C..0x10592,
        in 0x10594..0x10595 -> codePoint + 0x27
        in 0x10C80..0x10CB2 -> codePoint + 0x40
        in 0x118A0..0x118BF -> codePoint + 0x20
        in 0x16E40..0x16E5F -> codePoint + 0x20
        in 0x1E900..0x1E921 -> codePoint + 0x22
        else -> codePoint
    }
}
