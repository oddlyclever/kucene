package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.CharsRef
import com.oddlyclever.kucene.store.SimpleCaseFolding
import kotlin.math.ceil

/**
 * Pure Kotlin Multiplatform UTF-16 / UTF-8 / UTF-32 conversion and validation utilities matching
 * Apache Lucene 10.6's `org.apache.lucene.util.UnicodeUtil`.
 */
public object UnicodeUtil {
    /**
     * A binary term consisting of ten `0xFF` bytes, guaranteed greater than any valid UTF-8 term.
     */
    public val BIG_TERM: BytesRef = BytesRef(ByteArray(10) { (-1).toByte() })

    public const val UNI_SUR_HIGH_START: Int = 0xD800
    public const val UNI_SUR_HIGH_END: Int = 0xDBFF
    public const val UNI_SUR_LOW_START: Int = 0xDC00
    public const val UNI_SUR_LOW_END: Int = 0xDFFF
    public const val UNI_REPLACEMENT_CHAR: Int = 0xFFFD

    /** Maximum number of UTF-8 bytes produced per UTF-16 `Char` (`3`). */
    public const val MAX_UTF8_BYTES_PER_CHAR: Int = 3

    /** Maximum UTF-16 char count whose UTF-8 representation fits in a 1-byte VInt (`<= 127`). */
    public const val MAX_CHARS_FOR_1_BYTE_VINT: Int = 127 / MAX_UTF8_BYTES_PER_CHAR

    private const val UNI_MAX_BMP: Int = 0x0000FFFF
    private const val HALF_SHIFT: Int = 10
    private const val HALF_MASK: Int = 0x3FF
    private const val SURROGATE_OFFSET: Int =
        0x10000 - (UNI_SUR_HIGH_START shl HALF_SHIFT) - UNI_SUR_LOW_START

    private val UTF8_CODE_LENGTH: IntArray = intArrayOf(
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE,
        Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE,
        Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE,
        Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE,
        Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE,
        Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE,
        Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE,
        Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE, Int.MIN_VALUE,
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3, 3,
        4, 4, 4, 4, 4, 4, 4, 4,
    )

    /** Holds a decoded Unicode code point alongside its encoded byte length in UTF-8. */
    public class UTF8CodePoint(
        public var codePoint: Int = 0,
        public var numBytes: Int = 0,
    )

    /**
     * Encodes [length] UTF-16 `Char`s from [source] starting at [offset] into [out] starting at
     * index `0`, returning the number of UTF-8 bytes written.
     */
    public fun UTF16toUTF8(source: CharArray, offset: Int, length: Int, out: ByteArray): Int {
        var upto = 0
        var i = offset
        val end = offset + length
        while (i < end) {
            val code = source[i++].code
            if (code < 0x80) {
                out[upto++] = code.toByte()
            } else if (code < 0x800) {
                out[upto++] = (0xC0 or (code shr 6)).toByte()
                out[upto++] = (0x80 or (code and 0x3F)).toByte()
            } else if (code < UNI_SUR_HIGH_START || code > UNI_SUR_LOW_END) {
                out[upto++] = (0xE0 or (code shr 12)).toByte()
                out[upto++] = (0x80 or ((code shr 6) and 0x3F)).toByte()
                out[upto++] = (0x80 or (code and 0x3F)).toByte()
            } else {
                if (code < UNI_SUR_LOW_START && i < end) {
                    val low = source[i].code
                    if (low in UNI_SUR_LOW_START..UNI_SUR_LOW_END) {
                        val utf32 = (code shl 10) + low + SURROGATE_OFFSET
                        i++
                        out[upto++] = (0xF0 or (utf32 shr 18)).toByte()
                        out[upto++] = (0x80 or ((utf32 shr 12) and 0x3F)).toByte()
                        out[upto++] = (0x80 or ((utf32 shr 6) and 0x3F)).toByte()
                        out[upto++] = (0x80 or (utf32 and 0x3F)).toByte()
                        continue
                    }
                }
                out[upto++] = 0xEF.toByte()
                out[upto++] = 0xBF.toByte()
                out[upto++] = 0xBD.toByte()
            }
        }
        return upto
    }

    /** Encodes [length] chars from [s] starting at [offset] into [out] starting at index `0`. */
    public fun UTF16toUTF8(s: CharSequence, offset: Int, length: Int, out: ByteArray): Int =
        UTF16toUTF8(s, offset, length, out, outOffset = 0)

    /**
     * Encodes [length] chars from [s] starting at [offset] into [out] beginning at [outOffset],
     * returning the final output index (`outOffset + bytesWritten`).
     */
    public fun UTF16toUTF8(
        s: CharSequence,
        offset: Int,
        length: Int,
        out: ByteArray,
        outOffset: Int,
    ): Int {
        val end = offset + length
        var upto = outOffset
        var i = offset
        while (i < end) {
            val code = s[i].code
            if (code < 0x80) {
                out[upto++] = code.toByte()
            } else if (code < 0x800) {
                out[upto++] = (0xC0 or (code shr 6)).toByte()
                out[upto++] = (0x80 or (code and 0x3F)).toByte()
            } else if (code < UNI_SUR_HIGH_START || code > UNI_SUR_LOW_END) {
                out[upto++] = (0xE0 or (code shr 12)).toByte()
                out[upto++] = (0x80 or ((code shr 6) and 0x3F)).toByte()
                out[upto++] = (0x80 or (code and 0x3F)).toByte()
            } else {
                if (code < UNI_SUR_LOW_START && i < end - 1) {
                    val low = s[i + 1].code
                    if (low in UNI_SUR_LOW_START..UNI_SUR_LOW_END) {
                        val utf32 = (code shl 10) + low + SURROGATE_OFFSET
                        i += 2
                        out[upto++] = (0xF0 or (utf32 shr 18)).toByte()
                        out[upto++] = (0x80 or ((utf32 shr 12) and 0x3F)).toByte()
                        out[upto++] = (0x80 or ((utf32 shr 6) and 0x3F)).toByte()
                        out[upto++] = (0x80 or (utf32 and 0x3F)).toByte()
                        continue
                    }
                }
                out[upto++] = 0xEF.toByte()
                out[upto++] = 0xBF.toByte()
                out[upto++] = 0xBD.toByte()
            }
            i++
        }
        return upto
    }

    /** Calculates the exact number of UTF-8 bytes required to encode [s]`[offset, offset + len)`. */
    public fun calcUTF16toUTF8Length(s: CharSequence, offset: Int, len: Int): Int {
        val end = offset + len
        var res = 0
        var i = offset
        while (i < end) {
            val code = s[i].code
            if (code < 0x80) {
                res++
            } else if (code < 0x800) {
                res += 2
            } else if (code < UNI_SUR_HIGH_START || code > UNI_SUR_LOW_END) {
                res += 3
            } else {
                if (code < UNI_SUR_LOW_START && i < end - 1) {
                    val low = s[i + 1].code
                    if (low in UNI_SUR_LOW_START..UNI_SUR_LOW_END) {
                        i += 2
                        res += 4
                        continue
                    }
                }
                res += 3
            }
            i++
        }
        return res
    }

    /** Returns `true` if [s] contains only well-formed UTF-16 surrogate pairs. */
    public fun validUTF16String(s: CharSequence): Boolean {
        val size = s.length
        var i = 0
        while (i < size) {
            val ch = s[i].code
            if (ch in UNI_SUR_HIGH_START..UNI_SUR_HIGH_END) {
                if (i < size - 1) {
                    i++
                    val next = s[i].code
                    if (next !in UNI_SUR_LOW_START..UNI_SUR_LOW_END) return false
                } else {
                    return false
                }
            } else if (ch in UNI_SUR_LOW_START..UNI_SUR_LOW_END) {
                return false
            }
            i++
        }
        return true
    }

    /** Returns `true` if [s]`[0, size)` contains only well-formed UTF-16 surrogate pairs. */
    public fun validUTF16String(s: CharArray, size: Int): Boolean {
        var i = 0
        while (i < size) {
            val ch = s[i].code
            if (ch in UNI_SUR_HIGH_START..UNI_SUR_HIGH_END) {
                if (i < size - 1) {
                    i++
                    val next = s[i].code
                    if (next !in UNI_SUR_LOW_START..UNI_SUR_LOW_END) return false
                } else {
                    return false
                }
            } else if (ch in UNI_SUR_LOW_START..UNI_SUR_LOW_END) {
                return false
            }
            i++
        }
        return true
    }

    /**
     * Counts the number of UTF-8 code points in [utf8] (validating only lead bytes and total bounds).
     *
     * @throws IllegalArgumentException on invalid lead byte or truncated trailing sequence.
     */
    public fun codePointCount(utf8: BytesRef): Int {
        var pos = utf8.offset
        val limit = pos + utf8.length
        val bytes = utf8.bytes
        var codePointCount = 0
        while (pos < limit) {
            val v = bytes[pos].toInt() and 0xFF
            when {
                v < 0x80 -> pos += 1
                v >= 0xC0 -> when {
                    v < 0xE0 -> pos += 2
                    v < 0xF0 -> pos += 3
                    v < 0xF8 -> pos += 4
                    else -> throw IllegalArgumentException()
                }
                else -> throw IllegalArgumentException()
            }
            codePointCount++
        }
        if (pos > limit) throw IllegalArgumentException()
        return codePointCount
    }

    /** Decodes [utf8] into UTF-32 code points in [ints], returning the number of code points written. */
    public fun UTF8toUTF32(utf8: BytesRef, ints: IntArray): Int {
        var utf32Count = 0
        var utf8Upto = utf8.offset
        val bytes = utf8.bytes
        val utf8Limit = utf8.offset + utf8.length
        var reuse: UTF8CodePoint? = null
        while (utf8Upto < utf8Limit) {
            reuse = codePointAt(bytes, utf8Upto, reuse)
            ints[utf32Count++] = reuse.codePoint
            utf8Upto += reuse.numBytes
        }
        return utf32Count
    }

    /** Reads one UTF-8 code point starting at [pos] in [utf8], reusing [reuse] when non-null. */
    public fun codePointAt(utf8: ByteArray, pos: Int, reuse: UTF8CodePoint? = null): UTF8CodePoint {
        val target = reuse ?: UTF8CodePoint()
        val leadByte = utf8[pos].toInt() and 0xFF
        val numBytes = if (leadByte < UTF8_CODE_LENGTH.size) UTF8_CODE_LENGTH[leadByte] else Int.MIN_VALUE
        target.numBytes = numBytes
        var v = when (numBytes) {
            1 -> {
                target.codePoint = leadByte
                return target
            }
            2 -> leadByte and 31
            3 -> leadByte and 15
            4 -> leadByte and 7
            else -> throw IllegalArgumentException("Invalid UTF8 header byte: 0x${leadByte.toString(16)}")
        }
        var p = pos + 1
        val limit = pos + numBytes
        while (p < limit) {
            v = (v shl 6) or (utf8[p++].toInt() and 63)
        }
        target.codePoint = v
        return target
    }

    /** Creates a [String] from [count] Unicode code points in [codePoints] starting at [offset]. */
    public fun newString(codePoints: IntArray, offset: Int, count: Int): String {
        require(count >= 0) { "count must be non-negative: $count" }
        var chars = CharArray(count)
        var w = 0
        val end = offset + count
        for (r in offset until end) {
            val cp = codePoints[r]
            require(cp in 0..0x10FFFF) { "Invalid Unicode code point: $cp" }
            val needed = if (cp < 0x10000) 1 else 2
            if (w + needed > chars.size) {
                val newLen = maxOf(w + needed, ceil(codePoints.size.toDouble() * (w + 2) / (r - offset + 1)).toInt())
                chars = chars.copyOf(newLen)
            }
            if (cp < 0x10000) {
                chars[w++] = cp.toChar()
            } else {
                val chHalf = cp - 0x10000
                chars[w++] = ((chHalf shr HALF_SHIFT) + UNI_SUR_HIGH_START).toChar()
                chars[w++] = ((chHalf and HALF_MASK) + UNI_SUR_LOW_START).toChar()
            }
        }
        return chars.concatToString(0, w)
    }

    /** Formats [s] with non-ASCII characters annotated in Lucene's diagnostic hex format. */
    public fun toHexString(s: String): String {
        val sb = StringBuilder()
        for (i in s.indices) {
            val ch = s[i]
            val code = ch.code
            if (i > 0) sb.append(' ')
            if (code < 128) {
                sb.append(ch)
            } else {
                when {
                    code in UNI_SUR_HIGH_START..UNI_SUR_HIGH_END -> sb.append("H:")
                    code in UNI_SUR_LOW_START..UNI_SUR_LOW_END -> sb.append("L:")
                    code > UNI_SUR_LOW_END -> sb.append(if (code == 0xFFFF) "F:" else "E:")
                }
                sb.append("0x").append(code.toString(16))
            }
        }
        return sb.toString()
    }

    /** Decodes [length] UTF-8 bytes from [utf8] at [offset] into [out], returning the `Char` count written. */
    public fun UTF8toUTF16(utf8: ByteArray, offset: Int, length: Int, out: CharArray): Int {
        var pos = offset
        var outOffset = 0
        val limit = offset + length
        while (pos < limit) {
            val b = utf8[pos++].toInt() and 0xFF
            if (b < 0xC0) {
                out[outOffset++] = b.toChar()
            } else if (b < 0xE0) {
                out[outOffset++] = (((b and 0x1F) shl 6) + (utf8[pos++].toInt() and 0x3F)).toChar()
            } else if (b < 0xF0) {
                out[outOffset++] =
                    (((b and 0x0F) shl 12) + ((utf8[pos].toInt() and 0x3F) shl 6) + (utf8[pos + 1].toInt() and 0x3F)).toChar()
                pos += 2
            } else {
                val ch = ((b and 0x07) shl 18) +
                    ((utf8[pos].toInt() and 0x3F) shl 12) +
                    ((utf8[pos + 1].toInt() and 0x3F) shl 6) +
                    (utf8[pos + 2].toInt() and 0x3F)
                pos += 3
                if (ch < UNI_MAX_BMP) {
                    out[outOffset++] = ch.toChar()
                } else {
                    val chHalf = ch - 0x10000
                    out[outOffset++] = ((chHalf shr HALF_SHIFT) + UNI_SUR_HIGH_START).toChar()
                    out[outOffset++] = ((chHalf and HALF_MASK) + UNI_SUR_LOW_START).toChar()
                }
            }
        }
        return outOffset
    }

    /** Decodes [bytesRef] from UTF-8 into [chars], returning the `Char` count written. */
    public fun UTF8toUTF16(bytesRef: BytesRef, chars: CharArray): Int =
        UTF8toUTF16(bytesRef.bytes, bytesRef.offset, bytesRef.length, chars)

    /**
     * Returns the maximum UTF-8 byte count required for [utf16Length] UTF-16 `Char`s, checking for
     * 32-bit overflow.
     *
     * @throws ArithmeticException on `Int` overflow.
     */
    public fun maxUTF8Length(utf16Length: Int): Int {
        val product = utf16Length.toLong() * MAX_UTF8_BYTES_PER_CHAR.toLong()
        if (product > Int.MAX_VALUE || product < Int.MIN_VALUE) {
            throw ArithmeticException("integer overflow")
        }
        return product.toInt()
    }

    /**
     * Folds [codePoint] according to Unicode simple case folding (`CaseFolding.txt`), matching
     * Apache Lucene's `UnicodeUtil.foldCase`.
     */
    public fun foldCase(codePoint: Int): Int = SimpleCaseFolding.fold(codePoint)
}

/**
 * Reusable builder for [CharsRef] slices, matching Lucene's `org.apache.lucene.util.CharsRefBuilder`.
 */
public class CharsRefBuilder : Appendable {
    private val ref: CharsRef = CharsRef()

    /** Returns the backing character buffer of this builder. */
    public fun chars(): CharArray = ref.chars

    /** Returns the current character count in this builder. */
    public fun length(): Int = ref.length

    /** Sets the current character length to [length]. */
    public fun setLength(length: Int) {
        ref.length = length
    }

    /** Returns the character at [offset]. */
    public fun charAt(offset: Int): Char = ref.chars[offset]

    /** Sets the character at [offset] to [c]. */
    public fun setCharAt(offset: Int, c: Char) {
        ref.chars[offset] = c
    }

    /** Resets this builder's length to `0`. */
    public fun clear() {
        ref.length = 0
    }

    override fun append(value: CharSequence?): CharsRefBuilder {
        if (value == null) return append(NULL_STRING)
        return append(value, 0, value.length)
    }

    override fun append(value: CharSequence?, startIndex: Int, endIndex: Int): CharsRefBuilder {
        if (value == null) return append(NULL_STRING)
        grow(ref.length + endIndex - startIndex)
        for (i in startIndex until endIndex) {
            setCharAt(ref.length++, value[i])
        }
        return this
    }

    override fun append(value: Char): CharsRefBuilder {
        grow(ref.length + 1)
        setCharAt(ref.length++, value)
        return this
    }

    /** Copies the contents of [other] into this builder. */
    public fun copyChars(other: CharsRef) {
        copyChars(other.chars, other.offset, other.length)
    }

    /** Ensures capacity for at least [newLength] characters. */
    public fun grow(newLength: Int) {
        if (ref.chars.size < newLength) {
            var nextSize = maxOf(newLength, if (ref.chars.isEmpty()) 16 else ref.chars.size)
            while (nextSize < newLength) {
                nextSize = if (nextSize < 0x4000_0000) nextSize shl 1 else newLength
            }
            ref.chars = ref.chars.copyOf(nextSize)
        }
    }

    /** Replaces this builder's contents with UTF-16 decoded from [bytes]`[offset, offset + length)`. */
    public fun copyUTF8Bytes(bytes: ByteArray, offset: Int, length: Int) {
        grow(length)
        ref.length = UnicodeUtil.UTF8toUTF16(bytes, offset, length, ref.chars)
    }

    /** Replaces this builder's contents with UTF-16 decoded from [bytes]. */
    public fun copyUTF8Bytes(bytes: BytesRef) {
        copyUTF8Bytes(bytes.bytes, bytes.offset, bytes.length)
    }

    /** Replaces this builder's contents with [otherLength] chars from [otherChars] at [otherOffset]. */
    public fun copyChars(otherChars: CharArray, otherOffset: Int, otherLength: Int) {
        grow(otherLength)
        otherChars.copyInto(ref.chars, destinationOffset = 0, startIndex = otherOffset, endIndex = otherOffset + otherLength)
        ref.length = otherLength
    }

    /** Appends [otherLength] chars from [otherChars] starting at [otherOffset]. */
    public fun append(otherChars: CharArray, otherOffset: Int, otherLength: Int) {
        val newLen = ref.length + otherLength
        grow(newLen)
        otherChars.copyInto(ref.chars, destinationOffset = ref.length, startIndex = otherOffset, endIndex = otherOffset + otherLength)
        ref.length = newLen
    }

    /** Returns the internal [CharsRef] backed directly by this builder's buffer. */
    public fun get(): CharsRef {
        check(ref.offset == 0) { "Modifying the offset of the returned ref is illegal" }
        return ref
    }

    /** Returns an independent [CharsRef] copying the current characters. */
    public fun toCharsRef(): CharsRef = CharsRef(ref.chars.copyOfRange(0, ref.length), 0, ref.length)

    override fun toString(): String = get().toString()

    override fun equals(other: Any?): Boolean {
        throw UnsupportedOperationException()
    }

    override fun hashCode(): Int {
        throw UnsupportedOperationException()
    }

    private companion object {
        private const val NULL_STRING = "null"
    }
}

/**
 * Base class for reusable mutable typed values in value-source collectors, matching Apache
 * Lucene's `org.apache.lucene.util.mutable.MutableValue`.
 */
public abstract class MutableValue : Comparable<MutableValue> {
    /** Whether this value is present (`false` indicates null/missing). */
    public var exists: Boolean = true

    /** Copies value and [exists] flag from [source]. */
    public abstract fun copy(source: MutableValue)

    /** Returns an independent copy of this [MutableValue]. */
    public abstract fun duplicate(): MutableValue

    /** Compares value equality against [other] known to be of the same concrete type. */
    public abstract fun equalsSameType(other: Any): Boolean

    /** Compares ordering against [other] known to be of the same concrete type. */
    public abstract fun compareSameType(other: Any): Int

    /** Converts this value to its boxed value or `null` when [exists] is `false`. */
    public abstract fun toObject(): Any?

    /** Returns [exists]. */
    public fun exists(): Boolean = exists

    override fun compareTo(other: MutableValue): Int {
        val c1 = this::class
        val c2 = other::class
        if (c1 != c2) {
            val c = c1.hashCode() - c2.hashCode()
            return if (c != 0) c else (c1.simpleName ?: "").compareTo(c2.simpleName ?: "")
        }
        return compareSameType(other)
    }

    override fun equals(other: Any?): Boolean =
        other != null && this::class == other::class && equalsSameType(other)

    abstract override fun hashCode(): Int

    override fun toString(): String = if (exists()) toObject().toString() else "(null)"
}

/** [MutableValue] holding a [Boolean]. Callers setting `exists = false` should keep `value = false`. */
public class MutableValueBool : MutableValue() {
    /** Current boolean value (`false` when missing). */
    public var value: Boolean = false

    override fun toObject(): Any? = if (exists) value else null

    override fun copy(source: MutableValue) {
        val s = source as MutableValueBool
        value = s.value
        exists = s.exists
    }

    override fun duplicate(): MutableValue = MutableValueBool().also {
        it.value = value
        it.exists = exists
    }

    override fun equalsSameType(other: Any): Boolean {
        val b = other as MutableValueBool
        return value == b.value && exists == b.exists
    }

    override fun compareSameType(other: Any): Int {
        val b = other as MutableValueBool
        if (value != b.value) return if (value) 1 else -1
        if (exists == b.exists) return 0
        return if (exists) 1 else -1
    }

    override fun hashCode(): Int = if (value) 2 else if (exists) 1 else 0
}

/** [MutableValue] holding an [Int]. Callers setting `exists = false` should keep `value = 0`. */
public class MutableValueInt : MutableValue() {
    /** Current integer value (`0` when missing). */
    public var value: Int = 0

    override fun toObject(): Any? = if (exists) value else null

    override fun copy(source: MutableValue) {
        val s = source as MutableValueInt
        value = s.value
        exists = s.exists
    }

    override fun duplicate(): MutableValue = MutableValueInt().also {
        it.value = value
        it.exists = exists
    }

    override fun equalsSameType(other: Any): Boolean {
        val b = other as MutableValueInt
        return value == b.value && exists == b.exists
    }

    override fun compareSameType(other: Any): Int {
        val b = other as MutableValueInt
        if (value < b.value) return -1
        if (value > b.value) return 1
        if (exists == b.exists) return 0
        return if (exists) 1 else -1
    }

    override fun hashCode(): Int = (value shr 8) + (value shr 16)
}

/** [MutableValue] holding a [Long]. Callers setting `exists = false` should keep `value = 0L`. */
public open class MutableValueLong : MutableValue() {
    /** Current long value (`0L` when missing). */
    public var value: Long = 0L

    override fun toObject(): Any? = if (exists) value else null

    override fun copy(source: MutableValue) {
        val s = source as MutableValueLong
        exists = s.exists
        value = s.value
    }

    override fun duplicate(): MutableValue = MutableValueLong().also {
        it.value = value
        it.exists = exists
    }

    override fun equalsSameType(other: Any): Boolean {
        val b = other as MutableValueLong
        return value == b.value && exists == b.exists
    }

    override fun compareSameType(other: Any): Int {
        val b = other as MutableValueLong
        if (value < b.value) return -1
        if (value > b.value) return 1
        if (exists == b.exists) return 0
        return if (exists) 1 else -1
    }

    override fun hashCode(): Int = value.toInt() + (value shr 32).toInt()
}

/** [MutableValueLong] specialization representing an epoch-millisecond date/timestamp in pure KMP. */
public class MutableValueDate : MutableValueLong() {
    override fun duplicate(): MutableValue = MutableValueDate().also {
        it.value = value
        it.exists = exists
    }
}

/** [MutableValue] holding a [Float]. Callers setting `exists = false` should keep `value = 0.0f`. */
public class MutableValueFloat : MutableValue() {
    /** Current float value (`0.0f` when missing). */
    public var value: Float = 0.0f

    override fun toObject(): Any? = if (exists) value else null

    override fun copy(source: MutableValue) {
        val s = source as MutableValueFloat
        value = s.value
        exists = s.exists
    }

    override fun duplicate(): MutableValue = MutableValueFloat().also {
        it.value = value
        it.exists = exists
    }

    override fun equalsSameType(other: Any): Boolean {
        val b = other as MutableValueFloat
        return value == b.value && exists == b.exists
    }

    override fun compareSameType(other: Any): Int {
        val b = other as MutableValueFloat
        val c = value.compareTo(b.value)
        if (c != 0) return c
        if (exists == b.exists) return 0
        return if (exists) 1 else -1
    }

    override fun hashCode(): Int = value.toBits()
}

/** [MutableValue] holding a [Double]. Callers setting `exists = false` should keep `value = 0.0`. */
public class MutableValueDouble : MutableValue() {
    /** Current double value (`0.0` when missing). */
    public var value: Double = 0.0

    override fun toObject(): Any? = if (exists) value else null

    override fun copy(source: MutableValue) {
        val s = source as MutableValueDouble
        value = s.value
        exists = s.exists
    }

    override fun duplicate(): MutableValue = MutableValueDouble().also {
        it.value = value
        it.exists = exists
    }

    override fun equalsSameType(other: Any): Boolean {
        val b = other as MutableValueDouble
        return value == b.value && exists == b.exists
    }

    override fun compareSameType(other: Any): Int {
        val b = other as MutableValueDouble
        val c = value.compareTo(b.value)
        if (c != 0) return c
        if (exists == b.exists) return 0
        return if (exists) 1 else -1
    }

    override fun hashCode(): Int {
        val x = value.toBits()
        return x.toInt() + (x ushr 32).toInt()
    }
}

/** [MutableValue] holding a UTF-8 string in a [BytesRefBuilder]. Callers setting `exists = false` should keep `value.length() == 0`. */
public class MutableValueStr : MutableValue() {
    /** UTF-8 bytes of the current string value. */
    public var value: BytesRefBuilder = BytesRefBuilder()

    override fun toObject(): Any? = if (exists) value.get().utf8ToString() else null

    override fun copy(source: MutableValue) {
        val s = source as MutableValueStr
        exists = s.exists
        value.copyBytes(s.value)
    }

    override fun duplicate(): MutableValue = MutableValueStr().also {
        it.value.copyBytes(value)
        it.exists = exists
    }

    override fun equalsSameType(other: Any): Boolean {
        val b = other as MutableValueStr
        return value.get() == b.value.get() && exists == b.exists
    }

    override fun compareSameType(other: Any): Int {
        val b = other as MutableValueStr
        val c = value.get().compareTo(b.value.get())
        if (c != 0) return c
        if (exists == b.exists) return 0
        return if (exists) 1 else -1
    }

    override fun hashCode(): Int = value.get().hashCode()
}
