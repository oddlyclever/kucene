package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Folds alphabetic, numeric and symbolic characters outside Basic Latin to their ASCII equivalents
 * (`café` -> `cafe`, `ß` -> `ss`, `①` -> `1`), matching Apache Lucene's `ASCIIFoldingFilter`.
 *
 * Folding works one UTF-16 char at a time over the same table Lucene uses, so characters outside the
 * Basic Multilingual Plane pass through unchanged, as they do in Lucene. Positions and offsets are kept.
 *
 * @property preserveOriginal when true, a token that folding changed is followed by its original form
 * at the same position, so both spellings are searchable.
 */
public class ASCIIFoldingFilter(
    private val preserveOriginal: Boolean = false,
) : TokenFilter {
    /** Returns `true` if original tokens are preserved alongside folded forms, matching Lucene's `ASCIIFoldingFilter.isPreserveOriginal`. */
    public fun isPreserveOriginal(): Boolean = preserveOriginal

    override fun filter(tokens: List<Token>): List<Token> {
        val out = ArrayList<Token>(tokens.size)
        for (token in tokens) {
            val folded = foldToAscii(token.term)
            if (folded == token.term) {
                out.add(token)
            } else {
                out.add(token.copy(term = folded))
                if (preserveOriginal) out.add(token)
            }
        }
        return out
    }

    public companion object {
        /**
         * Folds [length] UTF-16 chars starting at `input[inputPos]` to ASCII in [output] starting at
         * [outputPos], returning the updated output write cursor, matching Apache Lucene's
         * `ASCIIFoldingFilter.foldToASCII(char[], int, char[], int, int)`.
         */
        public fun foldToASCII(
            input: CharArray,
            inputPos: Int,
            output: CharArray,
            outputPos: Int,
            length: Int,
        ): Int {
            var outIdx = outputPos
            val end = inputPos + length
            for (i in inputPos until end) {
                val ch = input[i]
                if (ch.code < 0x80) {
                    output[outIdx++] = ch
                } else {
                    val idx = foldingIndex(ch)
                    if (idx >= 0) {
                        val rep = foldingValues[idx]
                        for (j in 0 until rep.length) {
                            output[outIdx++] = rep[j]
                        }
                    } else {
                        output[outIdx++] = ch
                    }
                }
            }
            return outIdx
        }

        /** Convenience overload folding [input] to ASCII using [foldToAscii]. */
        public fun foldToASCII(input: String): String = foldToAscii(input)
    }
}

/**
 * Returns [text] with every character that [ASCIIFoldingFilter] folds replaced by its ASCII
 * equivalent, or [text] itself when nothing changes.
 */
public fun foldToAscii(text: String): String {
    var firstChange = -1
    for (i in text.indices) {
        if (text[i].code >= 0x80 && foldingIndex(text[i]) >= 0) {
            firstChange = i
            break
        }
    }
    if (firstChange == -1) return text
    val sb = StringBuilder(text.length + 8)
    sb.append(text, 0, firstChange)
    for (i in firstChange until text.length) {
        val ch = text[i]
        val index = if (ch.code >= 0x80) foldingIndex(ch) else -1
        if (index >= 0) sb.append(foldingValues[index]) else sb.append(ch)
    }
    return sb.toString()
}

private val foldingValues: List<String> by lazy { ASCII_FOLDING_VALUES.split('\u0001') }

private fun foldingIndex(ch: Char): Int {
    var lo = 0
    var hi = ASCII_FOLDING_KEYS.length - 1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val key = ASCII_FOLDING_KEYS[mid]
        when {
            key < ch -> lo = mid + 1
            key > ch -> hi = mid - 1
            else -> return mid
        }
    }
    return -1
}
