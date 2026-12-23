package com.oddlyclever.kucene.store

import kotlin.math.min

/**
 * Helper APIs to encode numeric values as sortable bytes and perform fixed-width unsigned
 * multi-byte arithmetic, matching Apache Lucene 10.6's `org.apache.lucene.util.NumericUtils`.
 */
public object NumericUtils {
    /** Converts a [Double] to a sortable signed [Long], canonicalizing `NaN` via [Double.toBits]. */
    public fun doubleToSortableLong(value: Double): Long = sortableDoubleBits(value.toBits())

    /** Converts a sortable [Long] from [doubleToSortableLong] back to a [Double]. */
    public fun sortableLongToDouble(encoded: Long): Double = Double.fromBits(sortableDoubleBits(encoded))

    /** Converts a [Float] to a sortable signed [Int], canonicalizing `NaN` via [Float.toBits]. */
    public fun floatToSortableInt(value: Float): Int = sortableFloatBits(value.toBits())

    /** Converts a sortable [Int] from [floatToSortableInt] back to a [Float]. */
    public fun sortableIntToFloat(encoded: Int): Float = Float.fromBits(sortableFloatBits(encoded))

    /** Toggles sign-magnitude bits of an IEEE-754 double to or from two's-complement sortable order. */
    public fun sortableDoubleBits(bits: Long): Long = bits xor ((bits shr 63) and 0x7fff_ffff_ffff_ffffL)

    /** Toggles sign-magnitude bits of an IEEE-754 float to or from two's-complement sortable order. */
    public fun sortableFloatBits(bits: Int): Int = bits xor ((bits shr 31) and 0x7fff_ffff)

    /**
     * Unsigned big-endian subtraction `result = a - b` over dimension slice `[dim * bytesPerDim, (dim + 1) * bytesPerDim)`.
     *
     * @throws IllegalArgumentException if unsigned slice `a < b`.
     */
    public fun subtract(bytesPerDim: Int, dim: Int, a: ByteArray, b: ByteArray, result: ByteArray) {
        val start = dim * bytesPerDim
        val end = start + bytesPerDim
        var borrow = 0
        for (i in end - 1 downTo start) {
            val diff = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF) - borrow
            borrow = if (diff < 0) 1 else 0
            result[i - start] = diff.toByte()
        }
        require(borrow == 0) { "a < b" }
    }

    /**
     * Unsigned big-endian addition `result = a + b` over dimension slice `[dim * bytesPerDim, (dim + 1) * bytesPerDim)`.
     *
     * @throws IllegalArgumentException if `a + b` overflows `bytesPerDim` unsigned bytes.
     */
    public fun add(bytesPerDim: Int, dim: Int, a: ByteArray, b: ByteArray, result: ByteArray) {
        val start = dim * bytesPerDim
        val end = start + bytesPerDim
        var carry = 0
        for (i in end - 1 downTo start) {
            val sum = (a[i].toInt() and 0xFF) + (b[i].toInt() and 0xFF) + carry
            carry = if (sum >= 256) 1 else 0
            result[i - start] = sum.toByte()
        }
        require(carry == 0) { "a + b overflows bytesPerDim=$bytesPerDim" }
    }

    /** Encodes [value] into 4 big-endian bytes in [result] at [offset] preserving signed [Int] order. */
    public fun intToSortableBytes(value: Int, result: ByteArray, offset: Int) {
        BitUtil.writeIntBE(result, offset, value xor Int.MIN_VALUE)
    }

    /** Decodes a signed [Int] previously encoded with [intToSortableBytes]. */
    public fun sortableBytesToInt(encoded: ByteArray, offset: Int): Int =
        BitUtil.readIntBE(encoded, offset) xor Int.MIN_VALUE

    /** Encodes [value] into 8 big-endian bytes in [result] at [offset] preserving signed [Long] order. */
    public fun longToSortableBytes(value: Long, result: ByteArray, offset: Int) {
        BitUtil.writeLongBE(result, offset, value xor Long.MIN_VALUE)
    }

    /** Decodes a signed [Long] previously encoded with [longToSortableBytes]. */
    public fun sortableBytesToLong(encoded: ByteArray, offset: Int): Long =
        BitUtil.readLongBE(encoded, offset) xor Long.MIN_VALUE

    /**
     * Encodes a big-endian two's-complement byte array [bigIntBytes] into fixed-width [bigIntSize]
     * sortable bytes at [result] + [offset] (matching Lucene's `bigIntToSortableBytes`).
     *
     * Lucene's `BigInteger` convenience overloads are intentionally omitted in pure-Kotlin
     * `commonMain` because `java.math.BigInteger` is JVM-only.
     *
     * @throws IllegalArgumentException if [bigIntBytes] is empty or wider than [bigIntSize].
     */
    public fun bigIntBytesToSortableBytes(
        bigIntBytes: ByteArray,
        bigIntSize: Int,
        result: ByteArray,
        offset: Int,
    ) {
        require(bigIntBytes.isNotEmpty()) { "bigIntBytes must not be empty" }
        val full = when {
            bigIntBytes.size < bigIntSize -> {
                val padByte = if ((bigIntBytes[0].toInt() and 0x80) != 0) (-1).toByte() else 0.toByte()
                ByteArray(bigIntSize).also { arr ->
                    val padLen = bigIntSize - bigIntBytes.size
                    arr.fill(padByte, fromIndex = 0, toIndex = padLen)
                    bigIntBytes.copyInto(arr, destinationOffset = padLen)
                }
            }
            bigIntBytes.size == bigIntSize -> bigIntBytes.copyOf()
            else -> throw IllegalArgumentException(
                "BigInteger requires more than $bigIntSize bytes storage (got ${bigIntBytes.size})",
            )
        }
        full[0] = (full[0].toInt() xor 0x80).toByte()
        full.copyInto(result, destinationOffset = offset)
    }

    /**
     * Decodes a fixed-width sortable byte slice of length [length] at [encoded] + [offset] back
     * into a big-endian two's-complement byte array (matching Lucene's `sortableBytesToBigInt`).
     */
    public fun sortableBytesToBigIntBytes(encoded: ByteArray, offset: Int, length: Int): ByteArray {
        require(length > 0) { "length must be positive, got $length" }
        val out = encoded.copyOfRange(offset, offset + length)
        out[0] = (out[0].toInt() xor 0x80).toByte()
        return out
    }
}

/**
 * Simple delimiter tokenizer that preserves empty tokens, matching Lucene's `StrictStringTokenizer`.
 */
public class StrictStringTokenizer(
    private val s: String,
    private val delimiter: Char,
) {
    private var pos: Int = 0

    /** Returns `true` if another token remains (including an empty trailing token). */
    public fun hasMoreTokens(): Boolean = pos >= 0

    /**
     * Returns the next token up to the next [delimiter] or end of string.
     *
     * @throws IllegalStateException if no tokens remain.
     */
    public fun nextToken(): String {
        check(pos >= 0) { "no more tokens" }
        val next = s.indexOf(delimiter, pos)
        val token = if (next >= 0) {
            val part = s.substring(pos, next)
            pos = next + 1
            part
        } else {
            val part = s.substring(pos)
            pos = -1
            part
        }
        return token
    }
}

/** Exception thrown when [Version.parse] or [Version.parseLeniently] receives an invalid version string. */
public class VersionParseException(
    message: String,
    public val errorOffset: Int = 0,
    cause: Throwable? = null,
) : IllegalArgumentException(message, cause)

/**
 * Lucene release version descriptor matching `org.apache.lucene.util.Version` through `10.6.0`.
 *
 * Lucene's JVM-only `getPackageImplementationVersion()` (which reflects on JAR package metadata) is
 * intentionally omitted in pure-Kotlin `commonMain`.
 */
public class Version private constructor(
    public val major: Int,
    public val minor: Int,
    public val bugfix: Int,
    public val prerelease: Int = 0,
) : Comparable<Version> {
    private val encodedValue: Int

    init {
        require(major in 0..255) { "Illegal major version: $major" }
        require(minor in 0..255) { "Illegal minor version: $minor" }
        require(bugfix in 0..255) { "Illegal bugfix version: $bugfix" }
        require(prerelease in 0..2) { "Illegal prerelease version: $prerelease" }
        require(prerelease == 0 || (minor == 0 && bugfix == 0)) {
            "Prerelease version only supported with major release (got prerelease: $prerelease, minor: $minor, bugfix: $bugfix)"
        }
        encodedValue = (major shl 18) or (minor shl 10) or (bugfix shl 2) or prerelease
    }

    /** Returns `true` if this version is equal to or newer than [other]. */
    public fun onOrAfter(other: Version): Boolean = encodedValue >= other.encodedValue

    override fun compareTo(other: Version): Int = encodedValue.compareTo(other.encodedValue)

    override fun equals(other: Any?): Boolean = other is Version && other.encodedValue == encodedValue

    override fun hashCode(): Int = encodedValue

    override fun toString(): String =
        if (prerelease == 0) "$major.$minor.$bugfix" else "$major.$minor.$bugfix.$prerelease"

    public companion object {
        public val LUCENE_9_0_0: Version = Version(9, 0, 0)
        public val LUCENE_9_1_0: Version = Version(9, 1, 0)
        public val LUCENE_9_2_0: Version = Version(9, 2, 0)
        public val LUCENE_9_3_0: Version = Version(9, 3, 0)
        public val LUCENE_9_4_0: Version = Version(9, 4, 0)
        public val LUCENE_9_4_1: Version = Version(9, 4, 1)
        public val LUCENE_9_4_2: Version = Version(9, 4, 2)
        public val LUCENE_9_5_0: Version = Version(9, 5, 0)
        public val LUCENE_9_6_0: Version = Version(9, 6, 0)
        public val LUCENE_9_7_0: Version = Version(9, 7, 0)
        public val LUCENE_9_8_0: Version = Version(9, 8, 0)
        public val LUCENE_9_9_0: Version = Version(9, 9, 0)
        public val LUCENE_9_9_1: Version = Version(9, 9, 1)
        public val LUCENE_9_9_2: Version = Version(9, 9, 2)
        public val LUCENE_9_10_0: Version = Version(9, 10, 0)
        public val LUCENE_9_11_0: Version = Version(9, 11, 0)
        public val LUCENE_9_11_1: Version = Version(9, 11, 1)
        public val LUCENE_9_12_0: Version = Version(9, 12, 0)
        public val LUCENE_9_12_1: Version = Version(9, 12, 1)
        public val LUCENE_9_12_2: Version = Version(9, 12, 2)
        public val LUCENE_9_12_3: Version = Version(9, 12, 3)
        public val LUCENE_9_12_4: Version = Version(9, 12, 4)
        public val LUCENE_10_0_0: Version = Version(10, 0, 0)
        public val LUCENE_10_1_0: Version = Version(10, 1, 0)
        public val LUCENE_10_2_0: Version = Version(10, 2, 0)
        public val LUCENE_10_2_1: Version = Version(10, 2, 1)
        public val LUCENE_10_2_2: Version = Version(10, 2, 2)
        public val LUCENE_10_3_0: Version = Version(10, 3, 0)
        public val LUCENE_10_3_1: Version = Version(10, 3, 1)
        public val LUCENE_10_3_2: Version = Version(10, 3, 2)
        public val LUCENE_10_4_0: Version = Version(10, 4, 0)
        public val LUCENE_10_5_0: Version = Version(10, 5, 0)
        public val LUCENE_10_5_1: Version = Version(10, 5, 1)
        public val LUCENE_10_5_2: Version = Version(10, 5, 2)
        public val LUCENE_10_6_0: Version = Version(10, 6, 0)

        /** Latest supported Lucene version (`10.6.0`). */
        public val LATEST: Version = LUCENE_10_6_0

        /** Alias for [LATEST]. */
        public val LUCENE_CURRENT: Version = LATEST

        /** Minimum supported major version (`9`). */
        public const val MIN_SUPPORTED_MAJOR: Int = 9

        private val REGEX_THREE = Regex("^LUCENE_(\\d+)_(\\d+)_(\\d+)$")
        private val REGEX_TWO = Regex("^LUCENE_(\\d+)_(\\d+)$")
        private val REGEX_COMPACT = Regex("^LUCENE_(\\d)(\\d)$")

        /** Returns a [Version] constructed directly from [major], [minor], and [bugfix]. */
        public fun fromBits(major: Int, minor: Int, bugfix: Int): Version = Version(major, minor, bugfix)

        /**
         * Parses a version string of the form `major.minor[.bugfix[.prerelease]]`.
         *
         * @throws VersionParseException if [version] cannot be parsed or is out of range.
         */
        public fun parse(version: String): Version {
            val tokens = StrictStringTokenizer(version, '.')
            if (!tokens.hasMoreTokens()) {
                throw VersionParseException(
                    "Version is not in form major.minor.bugfix(.prerelease) (got: $version)",
                )
            }
            val majorToken = tokens.nextToken()
            val major = majorToken.toIntOrNull()
                ?: throw VersionParseException("Failed to parse major version from \"$majorToken\" (got: $version)")
            if (!tokens.hasMoreTokens()) {
                throw VersionParseException(
                    "Version is not in form major.minor.bugfix(.prerelease) (got: $version)",
                )
            }
            val minorToken = tokens.nextToken()
            val minor = minorToken.toIntOrNull()
                ?: throw VersionParseException("Failed to parse minor version from \"$minorToken\" (got: $version)")

            var bugfix = 0
            var prerelease = 0
            if (tokens.hasMoreTokens()) {
                val bugfixToken = tokens.nextToken()
                bugfix = bugfixToken.toIntOrNull()
                    ?: throw VersionParseException("Failed to parse bugfix version from \"$bugfixToken\" (got: $version)")
                if (tokens.hasMoreTokens()) {
                    val prereleaseToken = tokens.nextToken()
                    prerelease = prereleaseToken.toIntOrNull()
                        ?: throw VersionParseException(
                            "Failed to parse prerelease version from \"$prereleaseToken\" (got: $version)",
                        )
                    if (prerelease == 0) {
                        throw VersionParseException(
                            "Invalid value $prerelease for prerelease; should be 1 or 2 (got: $version)",
                        )
                    }
                    if (tokens.hasMoreTokens()) {
                        throw VersionParseException(
                            "Version is not in form major.minor.bugfix(.prerelease) (got: $version)",
                        )
                    }
                }
            }
            return try {
                Version(major, minor, bugfix, prerelease)
            } catch (e: IllegalArgumentException) {
                throw VersionParseException(
                    "failed to parse version string \"$version\": ${e.message}",
                    cause = e,
                )
            }
        }

        /**
         * Parses either dotted version strings (`"10.6.0"`) or Lucene constant names (`"LUCENE_10_6_0"`,
         * `"LUCENE_10_6"`, `"LUCENE_99"`, `"LATEST"`, `"LUCENE_CURRENT"`).
         *
         * @throws VersionParseException if [version] cannot be parsed.
         */
        public fun parseLeniently(version: String): Version {
            val orig = version
            val upper = version.uppercase()
            if (upper == "LATEST" || upper == "LUCENE_CURRENT") {
                return LATEST
            }
            val normalized = REGEX_THREE.matchEntire(upper)?.let { "${it.groupValues[1]}.${it.groupValues[2]}.${it.groupValues[3]}" }
                ?: REGEX_TWO.matchEntire(upper)?.let { "${it.groupValues[1]}.${it.groupValues[2]}.0" }
                ?: REGEX_COMPACT.matchEntire(upper)?.let { "${it.groupValues[1]}.${it.groupValues[2]}.0" }
                ?: upper
            return try {
                parse(normalized)
            } catch (e: VersionParseException) {
                throw VersionParseException(
                    "failed to parse lenient version string \"$orig\": ${e.message}",
                    cause = e,
                )
            }
        }
    }
}

/**
 * Slice (`offset` + `length`) over a `LongArray`, matching Lucene's `org.apache.lucene.util.LongsRef`.
 */
public class LongsRef(
    public var longs: LongArray,
    public var offset: Int,
    public var length: Int,
) : Comparable<LongsRef> {
    init {
        isValid()
    }

    /** Creates an empty [LongsRef] referencing [EMPTY_LONGS]. */
    public constructor() : this(EMPTY_LONGS, 0, 0)

    /** Creates a [LongsRef] backed by a new array of [capacity] with zero length. */
    public constructor(capacity: Int) : this(LongArray(capacity), 0, 0)

    /** Returns a shallow clone sharing the underlying [longs] array. */
    public fun clone(): LongsRef = LongsRef(longs, offset, length)

    override fun hashCode(): Int {
        val prime = 31
        var result = 0
        val end = offset + length
        for (i in offset until end) {
            result = prime * result + (longs[i] xor (longs[i] ushr 32)).toInt()
        }
        return result
    }

    override fun equals(other: Any?): Boolean = other is LongsRef && longsEquals(other)

    /** Returns `true` if this slice and [other] contain the same sequence of `Long`s. */
    public fun longsEquals(other: LongsRef): Boolean {
        if (length != other.length) return false
        for (i in 0 until length) {
            if (longs[offset + i] != other.longs[other.offset + i]) return false
        }
        return true
    }

    override fun compareTo(other: LongsRef): Int {
        val limit = min(length, other.length)
        for (i in 0 until limit) {
            val cmp = longs[offset + i].compareTo(other.longs[other.offset + i])
            if (cmp != 0) return cmp
        }
        return length.compareTo(other.length)
    }

    override fun toString(): String {
        val sb = StringBuilder()
        sb.append('[')
        val end = offset + length
        for (i in offset until end) {
            if (i > offset) sb.append(' ')
            sb.append(longs[i].toULong().toString(16))
        }
        sb.append(']')
        return sb.toString()
    }

    /** Validates internal slice bounds, returning `true` or throwing [IllegalStateException]. */
    public fun isValid(): Boolean {
        check(length >= 0) { "length is negative: $length" }
        check(length <= longs.size) { "length is out of bounds: $length,longs.length=${longs.size}" }
        check(offset >= 0) { "offset is negative: $offset" }
        check(offset <= longs.size) { "offset out of bounds: $offset,longs.length=${longs.size}" }
        val end = offset.toLong() + length.toLong()
        check(end >= 0L) { "offset+length is negative: offset=$offset,length=$length" }
        check(end <= longs.size.toLong()) {
            "offset+length out of bounds: offset=$offset,length=$length,longs.length=${longs.size}"
        }
        return true
    }

    public companion object {
        /** Shared empty `LongArray`. */
        public val EMPTY_LONGS: LongArray = LongArray(0)

        /** Returns an independent copy of [other] with `offset = 0`. */
        public fun deepCopyOf(other: LongsRef): LongsRef =
            LongsRef(other.longs.copyOfRange(other.offset, other.offset + other.length), 0, other.length)
    }
}

/**
 * Slice (`offset` + `length`) over a `CharArray`, implementing `Comparable<CharsRef>` and
 * `CharSequence` to match Lucene's `org.apache.lucene.util.CharsRef`. Kotlin's [get] compiles to
 * `charAt(int)` on JVM.
 */
public class CharsRef(
    public var chars: CharArray,
    public var offset: Int,
    override var length: Int,
) : Comparable<CharsRef>, CharSequence {
    init {
        isValid()
    }

    /** Creates an empty [CharsRef] referencing [EMPTY_CHARS]. */
    public constructor() : this(EMPTY_CHARS, 0, 0)

    /** Creates a [CharsRef] backed by a new array of [capacity] with zero length. */
    public constructor(capacity: Int) : this(CharArray(capacity), 0, 0)

    /** Creates a [CharsRef] backed by a copy of [string]'s characters. */
    public constructor(string: String) : this(string.toCharArray(), 0, string.length)

    /** Returns a shallow clone sharing the underlying [chars] array. */
    public fun clone(): CharsRef = CharsRef(chars, offset, length)

    override fun hashCode(): Int = stringHashCode(chars, offset, length)

    override fun equals(other: Any?): Boolean = other is CharsRef && charsEquals(other)

    /** Returns `true` if this slice and [other] contain the same sequence of characters. */
    public fun charsEquals(other: CharsRef): Boolean {
        if (length != other.length) return false
        for (i in 0 until length) {
            if (chars[offset + i] != other.chars[other.offset + i]) return false
        }
        return true
    }

    override fun compareTo(other: CharsRef): Int {
        val limit = min(length, other.length)
        for (i in 0 until limit) {
            val cmp = chars[offset + i].code - other.chars[other.offset + i].code
            if (cmp != 0) return cmp
        }
        return length - other.length
    }

    override fun toString(): String = chars.concatToString(offset, offset + length)

    override operator fun get(index: Int): Char {
        if (index !in 0 until length) {
            throw IndexOutOfBoundsException("Index $index out of bounds for length $length")
        }
        return chars[offset + index]
    }

    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence {
        if (startIndex < 0 || endIndex > length || startIndex > endIndex) {
            throw IndexOutOfBoundsException("Range [$startIndex, $endIndex) out of bounds for length $length")
        }
        return CharsRef(chars, offset + startIndex, endIndex - startIndex)
    }

    /** Validates internal slice bounds, returning `true` or throwing [IllegalStateException]. */
    public fun isValid(): Boolean {
        check(length >= 0) { "length is negative: $length" }
        check(length <= chars.size) { "length is out of bounds: $length,chars.length=${chars.size}" }
        check(offset >= 0) { "offset is negative: $offset" }
        check(offset <= chars.size) { "offset out of bounds: $offset,chars.length=${chars.size}" }
        val end = offset.toLong() + length.toLong()
        check(end >= 0L) { "offset+length is negative: offset=$offset,length=$length" }
        check(end <= chars.size.toLong()) {
            "offset+length out of bounds: offset=$offset,length=$length,chars.length=${chars.size}"
        }
        return true
    }

    private object UTF16SortedAsUTF8Comparator : Comparator<CharsRef> {
        override fun compare(a: CharsRef, b: CharsRef): Int {
            val limit = min(a.length, b.length)
            for (i in 0 until limit) {
                var c1 = a.chars[a.offset + i].code
                var c2 = b.chars[b.offset + i].code
                if (c1 != c2) {
                    if (c1 >= 0xD800 && c2 >= 0xD800) {
                        c1 = if (c1 >= 0xE000) c1 - 0x800 else c1 + 0x2000
                        c2 = if (c2 >= 0xE000) c2 - 0x800 else c2 + 0x2000
                    }
                    return c1 - c2
                }
            }
            return a.length - b.length
        }
    }

    public companion object {
        /** Shared empty `CharArray`. */
        public val EMPTY_CHARS: CharArray = CharArray(0)

        /** Computes the `String.hashCode()` value of slice `[offset, offset + length)` in [chars]. */
        public fun stringHashCode(chars: CharArray, offset: Int, length: Int): Int {
            val end = offset + length
            var result = 0
            for (i in offset until end) {
                result = 31 * result + chars[i].code
            }
            return result
        }

        /** Returns an independent copy of [other] with `offset = 0`. */
        public fun deepCopyOf(other: CharsRef): CharsRef =
            CharsRef(other.chars.copyOfRange(other.offset, other.offset + other.length), 0, other.length)

        /**
         * Returns a [Comparator] sorting UTF-16 [CharsRef] slices in UTF-8 code-unit order
         * (remapping surrogates `0xD800..0xDFFF` above `0xE000..0xFFFF`).
         */
        public fun getUTF16SortedAsUTF8Comparator(): Comparator<CharsRef> = UTF16SortedAsUTF8Comparator
    }
}
