package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Replaces each token with its n-grams of [minGram] to [maxGram] code points, matching Apache
 * Lucene's `NGramTokenFilter`: `abc` with sizes 1 to 2 gives `a`, `ab`, `b`, `bc`, `c`.
 *
 * Grams come ordered by start, then by size. Every gram keeps its source token's position and
 * character offsets. A token too short for [minGram] produces no grams, but its position is still
 * used, so the positions of later tokens do not shift. A surrogate pair counts as one code point.
 *
 * @property preserveOriginal when true, a token shorter than [minGram] or longer than [maxGram] is
 * also emitted whole after its grams, so it stays searchable.
 * @throws IllegalArgumentException if [minGram] is below 1 or [maxGram] is below [minGram].
 */
public class NGramTokenFilter(
    private val minGram: Int,
    private val maxGram: Int,
    private val preserveOriginal: Boolean = false,
) : TokenFilter {
    init {
        require(minGram >= 1) { "minGram must be at least 1" }
        require(maxGram >= minGram) { "maxGram must be at least minGram" }
    }

    override fun filter(tokens: List<Token>): List<Token> {
        val out = ArrayList<Token>(tokens.size * 2)
        for (token in tokens) {
            val bounds = codePointBounds(token.term)
            val count = bounds.size - 1
            for (start in 0 until count) {
                var size = minGram
                while (size <= maxGram && start + size <= count) {
                    out.add(token.copy(term = token.term.substring(bounds[start], bounds[start + size])))
                    size++
                }
            }
            if (preserveOriginal && (count < minGram || count > maxGram)) out.add(token)
        }
        return out
    }
}

/**
 * Replaces each token with its leading n-grams of [minGram] to [maxGram] code points, matching
 * Apache Lucene's `EdgeNGramTokenFilter`: `abc` with sizes 1 to 2 gives `a`, `ab`. This is the
 * usual building block for prefix autocomplete.
 *
 * Every gram keeps its source token's position and character offsets. A token too short for
 * [minGram] produces no grams, and its position is still used. A surrogate pair counts as one
 * code point.
 *
 * @property preserveOriginal when true, a token shorter than [minGram] or longer than [maxGram] is
 * also emitted whole after its grams.
 * @throws IllegalArgumentException if [minGram] is below 1 or [maxGram] is below [minGram].
 */
public class EdgeNGramTokenFilter(
    private val minGram: Int,
    private val maxGram: Int,
    private val preserveOriginal: Boolean = false,
) : TokenFilter {
    init {
        require(minGram >= 1) { "minGram must be at least 1" }
        require(maxGram >= minGram) { "maxGram must be at least minGram" }
    }

    override fun filter(tokens: List<Token>): List<Token> {
        val out = ArrayList<Token>(tokens.size * 2)
        for (token in tokens) {
            val bounds = codePointBounds(token.term)
            val count = bounds.size - 1
            var size = minGram
            while (size <= maxGram && size <= count) {
                out.add(token.copy(term = token.term.substring(0, bounds[size])))
                size++
            }
            if (preserveOriginal && (count < minGram || count > maxGram)) out.add(token)
        }
        return out
    }
}

/**
 * Returns the UTF-16 index where each code point of [text] starts, followed by `text.length`, so
 * code point `i` spans `bounds[i] until bounds[i + 1]`.
 */
internal fun codePointBounds(text: String): IntArray {
    val bounds = ArrayList<Int>(text.length + 1)
    var i = 0
    while (i < text.length) {
        bounds.add(i)
        i += if (text[i].isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate()) 2 else 1
    }
    bounds.add(text.length)
    return bounds.toIntArray()
}
