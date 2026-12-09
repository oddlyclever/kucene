package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Commonly used in-place character-buffer utilities for stemmers, matching Apache Lucene's
 * `org.apache.lucene.analysis.util.StemmerUtil`.
 */
public object StemmerUtil {
    /** Returns `true` if `s[0 until len]` begins with [prefix]. */
    public fun startsWith(s: CharArray, len: Int, prefix: String): Boolean {
        val prefixLen = prefix.length
        if (prefixLen > len) return false
        for (i in 0 until prefixLen) {
            if (s[i] != prefix[i]) return false
        }
        return true
    }

    /** Returns `true` if `s[0 until len]` ends with [suffix]. */
    public fun endsWith(s: CharArray, len: Int, suffix: String): Boolean {
        val suffixLen = suffix.length
        if (suffixLen > len) return false
        for (i in suffixLen - 1 downTo 0) {
            if (s[len - (suffixLen - i)] != suffix[i]) return false
        }
        return true
    }

    /** Returns `true` if `s[0 until len]` ends with [suffix]. */
    public fun endsWith(s: CharArray, len: Int, suffix: CharArray): Boolean {
        val suffixLen = suffix.size
        if (suffixLen > len) return false
        for (i in suffixLen - 1 downTo 0) {
            if (s[len - (suffixLen - i)] != suffix[i]) return false
        }
        return true
    }

    /** Deletes a single character at [pos] within `s[0 until len]` in place and returns `len - 1`. */
    public fun delete(s: CharArray, pos: Int, len: Int): Int {
        require(pos in 0 until len) { "Index $pos out of bounds for length $len" }
        if (pos < len - 1) {
            s.copyInto(s, destinationOffset = pos, startIndex = pos + 1, endIndex = len)
        }
        return len - 1
    }

    /** Deletes [nChars] characters starting at [pos] within `s[0 until len]` and returns `len - nChars`. */
    public fun deleteN(s: CharArray, pos: Int, len: Int, nChars: Int): Int {
        require(pos >= 0 && nChars >= 0 && pos + nChars <= len) {
            "Invalid deleteN range [$pos, ${pos + nChars}) for length $len"
        }
        if (pos + nChars < len) {
            s.copyInto(s, destinationOffset = pos, startIndex = pos + nChars, endIndex = len)
        }
        return len - nChars
    }
}

/**
 * Unicode properties matching Apache Lucene's `org.apache.lucene.analysis.util.UnicodeProps`
 * (Unicode `16.0.0.0`).
 */
public object UnicodeProps {
    /** Unicode version from which Lucene's property table was generated. */
    public const val UNICODE_VERSION: String = "16.0.0.0"

    /** All 25 Unicode `White_Space` code points defined in Lucene 10.6.0's `UnicodeProps.WHITESPACE`. */
    public val WHITESPACE_CODE_POINTS: IntArray = intArrayOf(
        0x0009, 0x000A, 0x000B, 0x000C, 0x000D, 0x0020, 0x0085, 0x00A0, 0x1680,
        0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008,
        0x2009, 0x200A, 0x2028, 0x2029, 0x202F, 0x205F, 0x3000,
    )

    /** Returns `true` iff [codePoint] is present in Lucene's `UnicodeProps.WHITESPACE`. */
    public fun isWhitespace(codePoint: Int): Boolean = when (codePoint) {
        in 0x0009..0x000D,
        0x0020,
        0x0085,
        0x00A0,
        0x1680,
        in 0x2000..0x200A,
        0x2028,
        0x2029,
        0x202F,
        0x205F,
        0x3000,
        -> true
        else -> false
    }
}

/**
 * Abstract base class for simple character-predicate tokenizers, handling UTF-16 supplementary code
 * points and [maxTokenLen] splitting, matching Apache Lucene's
 * `org.apache.lucene.analysis.util.CharTokenizer`.
 */
public abstract class CharTokenizer(
    public val maxTokenLen: Int = DEFAULT_MAX_WORD_LEN,
) : Analyzer {
    init {
        require(maxTokenLen in 1..MAX_TOKEN_LENGTH_LIMIT) {
            "maxTokenLen must be greater than 0 and less than or equal to $MAX_TOKEN_LENGTH_LIMIT passed: $maxTokenLen"
        }
    }

    /** Returns `true` iff Unicode code point [c] should be included in a token. */
    protected abstract fun isTokenChar(c: Int): Boolean

    override fun tokenize(fieldName: String, text: String): List<Token> {
        if (text.isEmpty()) return emptyList()
        val out = ArrayList<Token>()
        val n = text.length
        var i = 0
        var position = 0
        var start = -1
        val sb = StringBuilder()

        while (i < n) {
            val ch = text[i]
            val cp: Int
            val charCount: Int
            if (ch.isHighSurrogate() && i + 1 < n && text[i + 1].isLowSurrogate()) {
                val hi = ch.code
                val lo = text[i + 1].code
                cp = 0x10000 + ((hi - 0xD800) shl 10) + (lo - 0xDC00)
                charCount = 2
            } else {
                cp = ch.code
                charCount = 1
            }

            if (isTokenChar(cp)) {
                if (sb.isEmpty()) {
                    start = i
                }
                if (charCount == 2) {
                    sb.append(ch)
                    sb.append(text[i + 1])
                } else {
                    sb.append(ch)
                }
                i += charCount
                if (sb.length >= maxTokenLen) {
                    out.add(Token(sb.toString(), position++, start, i))
                    sb.clear()
                    start = -1
                }
            } else {
                if (sb.isNotEmpty()) {
                    out.add(Token(sb.toString(), position++, start, i))
                    sb.clear()
                    start = -1
                }
                i += charCount
            }
        }

        if (sb.isNotEmpty()) {
            out.add(Token(sb.toString(), position, start, n))
        }
        return out
    }

    public companion object {
        /** Default maximum token length (`255`). */
        public const val DEFAULT_MAX_WORD_LEN: Int = 255

        /** Hard upper bound matching `StandardTokenizer.MAX_TOKEN_LENGTH_LIMIT` (`1024 * 1024`). */
        public const val MAX_TOKEN_LENGTH_LIMIT: Int = 1024 * 1024

        /** Creates a [CharTokenizer] keeping code points satisfying [tokenCharPredicate]. */
        public fun fromTokenCharPredicate(
            maxTokenLen: Int = DEFAULT_MAX_WORD_LEN,
            tokenCharPredicate: (Int) -> Boolean,
        ): CharTokenizer = object : CharTokenizer(maxTokenLen) {
            override fun isTokenChar(c: Int): Boolean = tokenCharPredicate(c)
        }

        /** Creates a [CharTokenizer] splitting on code points satisfying [separatorCharPredicate]. */
        public fun fromSeparatorCharPredicate(
            maxTokenLen: Int = DEFAULT_MAX_WORD_LEN,
            separatorCharPredicate: (Int) -> Boolean,
        ): CharTokenizer = object : CharTokenizer(maxTokenLen) {
            override fun isTokenChar(c: Int): Boolean = !separatorCharPredicate(c)
        }
    }
}
