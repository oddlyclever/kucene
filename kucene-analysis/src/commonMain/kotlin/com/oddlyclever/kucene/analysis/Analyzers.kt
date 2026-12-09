package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt
import com.oddlyclever.kucene.isLetterCodePoint
import com.oddlyclever.kucene.isLetterOrDigitCodePoint
import com.oddlyclever.kucene.isLuceneWhitespace
import com.oddlyclever.kucene.lowercaseLikeLucene
import com.oddlyclever.kucene.splitCodePoints

/**
 * Splits text on whitespace boundaries while preserving case and character offsets,
 * matching Apache Lucene's `WhitespaceAnalyzer`. No-break spaces (U+00A0, U+2007, U+202F) are not
 * whitespace here, as in Lucene; see [isLuceneWhitespace].
 */
public object WhitespaceAnalyzer : Analyzer {
    override fun tokenize(fieldName: String, text: String): List<Token> =
        splitCodePoints(text, { it >= 0x10000 || !isLuceneWhitespace(it.toChar()) })
}

/**
 * Emits the entire field value as a single un-tokenized term at position `0`, matching Apache
 * Lucene's `KeywordAnalyzer`. Empty text gives one empty term, as it does in Lucene.
 */
public object KeywordAnalyzer : Analyzer {
    override fun tokenize(fieldName: String, text: String): List<Token> =
        listOf(Token(term = text, position = 0, startOffset = 0, endOffset = text.length))
}

/**
 * Splits text on non-letter code points and folds tokens to lowercase one code point at a time,
 * matching Apache Lucene's `SimpleAnalyzer`. Letters outside the Basic Multilingual Plane stay
 * inside their token.
 */
public object SimpleAnalyzer : Analyzer {
    override fun tokenize(fieldName: String, text: String): List<Token> =
        splitCodePoints(text, ::isLetterCodePoint, ::lowercaseLikeLucene)
}

/**
 * Code and log-friendly [Analyzer] that splits on non-alphanumeric separators (`_`, `-`, `/`, `.`,
 * `:`, whitespace, etc.) as well as camelCase and acronym transitions (e.g. `parseHTTPRequest` ->
 * `parse`, `http`, `request`) and digit-to-letter transitions (`http2Server` -> `http2`, `server`),
 * folding terms to lowercase and preserving character offsets.
 */
public object CodeAnalyzer : Analyzer {
    override fun tokenize(fieldName: String, text: String): List<Token> {
        val tokens = mutableListOf<Token>()
        var start = -1
        var position = 0
        var i = 0

        while (i < text.length) {
            val cp = codePointAt(text, i)
            val width = charCount(cp)
            if (!isLetterOrDigitCodePoint(cp)) {
                if (start != -1) {
                    tokens.add(Token(lowercaseLikeLucene(text.substring(start, i)), position++, start, i))
                    start = -1
                }
            } else if (start == -1) {
                start = i
            } else if (width == 1 && isCamelBoundary(text, i)) {
                tokens.add(Token(lowercaseLikeLucene(text.substring(start, i)), position++, start, i))
                start = i
            }
            i += width
        }

        if (start != -1) {
            tokens.add(Token(lowercaseLikeLucene(text.substring(start)), position, start, text.length))
        }
        return tokens
    }

    private fun isCamelBoundary(text: String, i: Int): Boolean {
        val ch = text[i]
        val prev = text[i - 1]
        val next = if (i + 1 < text.length) text[i + 1] else null
        return (prev.isLowerCase() && ch.isUpperCase()) ||
            (prev.isDigit() && ch.isLetter()) ||
            (prev.isUpperCase() && ch.isUpperCase() && next != null && next.isLowerCase())
    }
}
