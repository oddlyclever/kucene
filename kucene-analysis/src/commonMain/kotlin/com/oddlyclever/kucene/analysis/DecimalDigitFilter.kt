package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt

/**
 * Folds all Unicode decimal digits (`General_Category=Decimal_Number`) outside Basic Latin to
 * ASCII digits (`0`-`9`), matching Apache Lucene's `DecimalDigitFilter`.
 */
public object DecimalDigitFilter : TokenFilter {
    // Base code point ('0' equivalent) for every contiguous 10-digit Decimal_Number block > 0x7F.
    private val DECIMAL_ZERO_BASES = intArrayOf(
        0x0660, 0x06F0, 0x07C0, 0x0966, 0x09E6, 0x0A66, 0x0AE6, 0x0B66,
        0x0BE6, 0x0C66, 0x0CE6, 0x0D66, 0x0DE6, 0x0E50, 0x0ED0, 0x0F20,
        0x1040, 0x1090, 0x17E0, 0x1810, 0x1946, 0x19D0, 0x1A80, 0x1A90,
        0x1B50, 0x1BB0, 0x1C40, 0x1C50, 0xA620, 0xA8D0, 0xA900, 0xA9D0,
        0xA9F0, 0xAA50, 0xABF0, 0xFF10, 0x104A0, 0x10D30, 0x10D40, 0x11066,
        0x110F0, 0x11136, 0x111D0, 0x112F0, 0x11450, 0x114D0, 0x11650, 0x116C0,
        0x116D0, 0x116DA, 0x11730, 0x118E0, 0x11950, 0x11BF0, 0x11C50, 0x11D50,
        0x11DA0, 0x11DE0, 0x11F50, 0x16130, 0x16A60, 0x16AC0, 0x16B50, 0x16D70,
        0x1CCF0, 0x1D7CE, 0x1D7D8, 0x1D7E2, 0x1D7EC, 0x1D7F6, 0x1E140, 0x1E2F0,
        0x1E4F0, 0x1E5F1, 0x1E950, 0x1FBF0,
    )

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val folded = foldDigits(token.term)
        if (folded === token.term) token else token.copy(term = folded)
    }

    internal fun foldDigits(text: String): String {
        val len = text.length
        var i = 0
        var out: StringBuilder? = null
        while (i < len) {
            val cp = codePointAt(text, i)
            val step = charCount(cp)
            val ascii = foldDecimalCodePoint(cp)
            if (ascii != 0.toChar()) {
                val sb = out ?: StringBuilder(len).also {
                    it.append(text, 0, i)
                    out = it
                }
                sb.append(ascii)
            } else {
                out?.append(text, i, i + step)
            }
            i += step
        }
        return out?.toString() ?: text
    }

    private fun foldDecimalCodePoint(cp: Int): Char {
        if (cp < 0x0660) return 0.toChar()
        var lo = 0
        var hi = DECIMAL_ZERO_BASES.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val base = DECIMAL_ZERO_BASES[mid]
            if (cp < base) {
                hi = mid - 1
            } else if (cp >= base + 10) {
                lo = mid + 1
            } else {
                return ('0'.code + (cp - base)).toChar()
            }
        }
        return 0.toChar()
    }
}
