package com.oddlyclever.kucene

/**
 * A single indexed token produced by an [Analyzer], recording its normalised [term], its 0-based
 * [position] in the token stream (for phrase matching), its character offsets in the source text,
 * and its graph span [positionLength] (defaulting to `1` for linear tokens, matching Lucene's
 * `PositionLengthAttribute`).
 */
public data class Token(
    public val term: String,
    public val position: Int,
    public val startOffset: Int,
    public val endOffset: Int,
    public val positionLength: Int = 1,
)

/**
 * Turns field text into a stream of indexed [Token]s.
 */
public fun interface Analyzer {
    /** Analyses [text] for [fieldName] and returns its tokens in position order. */
    public fun tokenize(fieldName: String, text: String): List<Token>
}

/**
 * Minimal default [Analyzer]: splits on code points that are neither letters nor digits and folds
 * terms to lowercase one code point at a time, as Lucene's `LowerCaseFilter` does.
 *
 * This is not Lucene's UAX#29 `StandardTokenizer`: it splits `don't` and `3.14` in two and keeps a
 * run of ideographs as one token, where Lucene emits one token per ideograph. Text of plain words,
 * numbers and punctuation tokenizes the same way. Richer stemmers, stop-word filters, and code/log
 * tokenisers belong in `:kucene-analysis`.
 */
public object StandardAnalyzer : Analyzer {
    override fun tokenize(fieldName: String, text: String): List<Token> =
        splitCodePoints(text, ::isLetterOrDigitCodePoint, ::lowercaseLikeLucene)
}
