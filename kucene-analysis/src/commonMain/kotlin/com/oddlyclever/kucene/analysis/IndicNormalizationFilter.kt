package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Normalizes Unicode representations across Indic scripts (Devanagari, Bengali, Gurmukhi,
 * Gujarati, Oriya, Tamil, Telugu, Kannada, and Malayalam) by composing canonically equivalent or
 * decomposed multi-code-point sequences into single characters, matching Apache Lucene's
 * `IndicNormalizationFilter`.
 */
public object IndicNormalizationFilter : TokenFilter {
    private const val DEVANAGARI = 1
    private const val BENGALI = 2
    private const val GURMUKHI = 4
    private const val GUJARATI = 8
    private const val ORIYA = 16
    private const val TAMIL = 32
    private const val TELUGU = 64
    private const val KANNADA = 128
    private const val MALAYALAM = 256

    private val SCRIPT_BASES = intArrayOf(
        0x0900, 0x0980, 0x0A00, 0x0A80, 0x0B00, 0x0B80, 0x0C00, 0x0C80, 0x0D00,
    )

    private val DECOMPOSITIONS = arrayOf(
        intArrayOf(0x05, 0x3E, 0x45, 0x11, DEVANAGARI or GUJARATI),
        intArrayOf(0x05, 0x3E, 0x46, 0x12, DEVANAGARI),
        intArrayOf(0x05, 0x3E, 0x47, 0x13, DEVANAGARI or GUJARATI),
        intArrayOf(0x05, 0x3E, 0x48, 0x14, DEVANAGARI or GUJARATI),
        intArrayOf(0x05, 0x3E, -1, 0x06, DEVANAGARI or BENGALI or GURMUKHI or GUJARATI or ORIYA),
        intArrayOf(0x05, 0x45, -1, 0x72, DEVANAGARI),
        intArrayOf(0x05, 0x45, -1, 0x0D, GUJARATI),
        intArrayOf(0x05, 0x46, -1, 0x04, DEVANAGARI),
        intArrayOf(0x05, 0x47, -1, 0x0F, GUJARATI),
        intArrayOf(0x05, 0x48, -1, 0x10, GURMUKHI or GUJARATI),
        intArrayOf(0x05, 0x49, -1, 0x11, DEVANAGARI or GUJARATI),
        intArrayOf(0x05, 0x4A, -1, 0x12, DEVANAGARI),
        intArrayOf(0x05, 0x4B, -1, 0x13, DEVANAGARI or GUJARATI),
        intArrayOf(0x05, 0x4C, -1, 0x14, DEVANAGARI or GURMUKHI or GUJARATI),
        intArrayOf(0x06, 0x45, -1, 0x11, DEVANAGARI or GUJARATI),
        intArrayOf(0x06, 0x46, -1, 0x12, DEVANAGARI),
        intArrayOf(0x06, 0x47, -1, 0x13, DEVANAGARI or GUJARATI),
        intArrayOf(0x06, 0x48, -1, 0x14, DEVANAGARI or GUJARATI),
        intArrayOf(0x07, 0x57, -1, 0x08, MALAYALAM),
        intArrayOf(0x09, 0x41, -1, 0x0A, DEVANAGARI),
        intArrayOf(0x09, 0x57, -1, 0x0A, TAMIL or MALAYALAM),
        intArrayOf(0x0E, 0x46, -1, 0x10, MALAYALAM),
        intArrayOf(0x0F, 0x45, -1, 0x0D, DEVANAGARI),
        intArrayOf(0x0F, 0x46, -1, 0x0E, DEVANAGARI),
        intArrayOf(0x0F, 0x47, -1, 0x10, DEVANAGARI),
        intArrayOf(0x0F, 0x57, -1, 0x10, ORIYA),
        intArrayOf(0x12, 0x3E, -1, 0x13, MALAYALAM),
        intArrayOf(0x12, 0x4C, -1, 0x14, TELUGU or KANNADA),
        intArrayOf(0x12, 0x55, -1, 0x13, TELUGU),
        intArrayOf(0x12, 0x57, -1, 0x14, TAMIL or MALAYALAM),
        intArrayOf(0x13, 0x57, -1, 0x14, ORIYA),
        intArrayOf(0x15, 0x3C, -1, 0x58, DEVANAGARI),
        intArrayOf(0x16, 0x3C, -1, 0x59, DEVANAGARI or GURMUKHI),
        intArrayOf(0x17, 0x3C, -1, 0x5A, DEVANAGARI or GURMUKHI),
        intArrayOf(0x1C, 0x3C, -1, 0x5B, DEVANAGARI or GURMUKHI),
        intArrayOf(0x21, 0x3C, -1, 0x5C, DEVANAGARI or BENGALI or ORIYA),
        intArrayOf(0x22, 0x3C, -1, 0x5D, DEVANAGARI or BENGALI or ORIYA),
        intArrayOf(0x23, 0x4D, 0xFF, 0x7A, MALAYALAM),
        intArrayOf(0x24, 0x4D, 0xFF, 0x4E, BENGALI),
        intArrayOf(0x28, 0x3C, -1, 0x29, DEVANAGARI),
        intArrayOf(0x28, 0x4D, 0xFF, 0x7B, MALAYALAM),
        intArrayOf(0x2B, 0x3C, -1, 0x5E, DEVANAGARI or GURMUKHI),
        intArrayOf(0x2F, 0x3C, -1, 0x5F, DEVANAGARI or BENGALI),
        intArrayOf(0x2C, 0x41, 0x41, 0x0B, TELUGU),
        intArrayOf(0x30, 0x3C, -1, 0x31, DEVANAGARI),
        intArrayOf(0x30, 0x4D, 0xFF, 0x7C, MALAYALAM),
        intArrayOf(0x32, 0x4D, 0xFF, 0x7D, MALAYALAM),
        intArrayOf(0x33, 0x3C, -1, 0x34, DEVANAGARI),
        intArrayOf(0x33, 0x4D, 0xFF, 0x7E, MALAYALAM),
        intArrayOf(0x35, 0x41, -1, 0x2E, TELUGU),
        intArrayOf(0x3E, 0x45, -1, 0x49, DEVANAGARI or GUJARATI),
        intArrayOf(0x3E, 0x46, -1, 0x4A, DEVANAGARI),
        intArrayOf(0x3E, 0x47, -1, 0x4B, DEVANAGARI or GUJARATI),
        intArrayOf(0x3E, 0x48, -1, 0x4C, DEVANAGARI or GUJARATI),
        intArrayOf(0x3F, 0x55, -1, 0x40, KANNADA),
        intArrayOf(0x41, 0x41, -1, 0x42, GURMUKHI),
        intArrayOf(0x46, 0x3E, -1, 0x4A, TAMIL or MALAYALAM),
        intArrayOf(0x46, 0x42, 0x55, 0x4B, KANNADA),
        intArrayOf(0x46, 0x42, -1, 0x4A, KANNADA),
        intArrayOf(0x46, 0x46, -1, 0x48, MALAYALAM),
        intArrayOf(0x46, 0x55, -1, 0x47, TELUGU or KANNADA),
        intArrayOf(0x46, 0x56, -1, 0x48, TELUGU or KANNADA),
        intArrayOf(0x46, 0x57, -1, 0x4C, TAMIL or MALAYALAM),
        intArrayOf(0x47, 0x3E, -1, 0x4B, BENGALI or ORIYA or TAMIL or MALAYALAM),
        intArrayOf(0x47, 0x57, -1, 0x4C, BENGALI or ORIYA),
        intArrayOf(0x4A, 0x55, -1, 0x4B, KANNADA),
        intArrayOf(0x72, 0x3F, -1, 0x07, GURMUKHI),
        intArrayOf(0x72, 0x40, -1, 0x08, GURMUKHI),
        intArrayOf(0x72, 0x47, -1, 0x0F, GURMUKHI),
        intArrayOf(0x73, 0x41, -1, 0x09, GURMUKHI),
        intArrayOf(0x73, 0x42, -1, 0x0A, GURMUKHI),
        intArrayOf(0x73, 0x4B, -1, 0x13, GURMUKHI),
    )

    // Precompute per-script first-code-point offset masks (0..0x7F) across the 9 Indic blocks.
    private val DECOMP_MASKS = Array(9) { scriptIdx ->
        val flag = 1 shl scriptIdx
        val mask = BooleanArray(0x80)
        for (d in DECOMPOSITIONS) {
            if ((d[4] and flag) != 0) mask[d[0]] = true
        }
        mask
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalize(token.term)
        if (normalized == token.term) token else token.copy(term = normalized)
    }

    internal fun normalize(word: String): String {
        if (word.length < 2) return word
        val text = word.toCharArray()
        var len = text.size
        var i = 0
        while (i < len) {
            val block = scriptIndex(text[i])
            if (block >= 0) {
                val ch = text[i].code - SCRIPT_BASES[block]
                if (DECOMP_MASKS[block][ch]) {
                    len = compose(ch, block, text, i, len)
                }
            }
            i++
        }
        return if (len == word.length) word else text.concatToString(0, len)
    }

    private fun scriptIndex(ch: Char): Int {
        val code = ch.code
        return if (code in 0x0900..0x0D7F) (code - 0x0900) ushr 7 else -1
    }

    private fun compose(ch0: Int, block0: Int, text: CharArray, pos: Int, curLen: Int): Int {
        if (pos + 1 >= curLen) return curLen
        val base = SCRIPT_BASES[block0]
        val flag = 1 shl block0
        val block1 = scriptIndex(text[pos + 1])
        if (block1 != block0) return curLen
        val ch1 = text[pos + 1].code - base

        var ch2 = -1
        if (pos + 2 < curLen) {
            val c2 = text[pos + 2]
            ch2 = when {
                c2 == '\u200D' -> 0xFF
                scriptIndex(c2) != block1 -> -1
                else -> c2.code - base
            }
        }

        for (d in DECOMPOSITIONS) {
            if (d[0] == ch0 && (d[4] and flag) != 0 && d[1] == ch1 && (d[2] < 0 || d[2] == ch2)) {
                var len = curLen
                text[pos] = (base + d[3]).toChar()
                len = deleteChar(text, pos + 1, len)
                if (d[2] >= 0) len = deleteChar(text, pos + 1, len)
                return len
            }
        }
        return curLen
    }

    private fun deleteChar(text: CharArray, pos: Int, len: Int): Int {
        if (pos + 1 < len) {
            text.copyInto(text, destinationOffset = pos, startIndex = pos + 1, endIndex = len)
        }
        return len - 1
    }
}
