package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Post-processes a stream of [Token]s produced by an [Analyzer] or preceding [TokenFilter].
 */
public fun interface TokenFilter {
    /** Transforms [tokens] and returns the resulting token list. */
    public fun filter(tokens: List<Token>): List<Token>
}

/**
 * Folds every token's [Token.term] to lowercase one code point at a time, as Apache Lucene's
 * `LowerCaseFilter` does (see [lowercaseLikeLucene]), preserving positions and character offsets.
 */
public object LowerCaseFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val lower = lowercaseLikeLucene(token.term)
        if (lower == token.term) token else token.copy(term = lower)
    }
}

/**
 * Default English stop words matching Apache Lucene's `EnglishAnalyzer.ENGLISH_STOP_WORDS_SET`.
 */
public val EnglishStopWords: Set<String> = setOf(
    "a", "an", "and", "are", "as", "at", "be", "but", "by", "for", "if",
    "in", "into", "is", "it", "no", "not", "of", "on", "or", "such", "that",
    "the", "their", "then", "there", "these", "they", "this", "to", "was",
    "will", "with",
)

/**
 * Removes tokens whose [Token.term] appears in [stopWords], preserving original [Token.position]
 * values so phrase queries see the same position gaps as Apache Lucene's `StopFilter`.
 */
public class StopFilter(
    private val stopWords: Set<String> = EnglishStopWords,
) : TokenFilter {
    private var charStopWords: CharArraySet? = null

    /** Creates a [StopFilter] using case-sensitive or case-insensitive [stopWords]. */
    public constructor(stopWords: CharArraySet) : this(emptySet()) {
        this.charStopWords = stopWords
    }

    override fun filter(tokens: List<Token>): List<Token> {
        val charSet = charStopWords
        return if (charSet != null) {
            tokens.filter { !charSet.contains(it.term) }
        } else {
            tokens.filter { it.term !in stopWords }
        }
    }

    public companion object {
        /** Builds a case-sensitive [CharArraySet] from [stopWords], matching `StopFilter.makeStopSet(String...)`. */
        public fun makeStopSet(vararg stopWords: String): CharArraySet =
            makeStopSet(stopWords.toList(), ignoreCase = false)

        /** Builds a case-sensitive [CharArraySet] from [stopWords], matching `StopFilter.makeStopSet(List<?>)`. */
        public fun makeStopSet(stopWords: List<*>): CharArraySet =
            makeStopSet(stopWords, ignoreCase = false)

        /** Builds a [CharArraySet] from [stopWords] with case sensitivity [ignoreCase]. */
        public fun makeStopSet(stopWords: Array<String>, ignoreCase: Boolean): CharArraySet =
            makeStopSet(stopWords.toList(), ignoreCase)

        /** Builds a [CharArraySet] from [stopWords] with case sensitivity [ignoreCase]. */
        public fun makeStopSet(stopWords: List<*>, ignoreCase: Boolean): CharArraySet {
            val stopSet = CharArraySet(stopWords.size, ignoreCase)
            for (word in stopWords) {
                requireNotNull(word) { "stopWords must not contain null elements" }
                stopSet.add(word)
            }
            return stopSet
        }
    }
}

/**
 * Composes zero or more pre-tokenization [charFilters], a [base] [Analyzer], and zero or more
 * sequential post-tokenization [filters]. When [charFilters] are supplied, token offsets are mapped
 * back through each [CharFilter]'s offset-correction function in reverse order.
 */
public class AnalyzerChain(
    private val charFilters: List<CharFilter>,
    private val base: Analyzer,
    private val filters: List<TokenFilter>,
) : Analyzer {
    /** Creates an [AnalyzerChain] applying [filters] in order after [base]. */
    public constructor(base: Analyzer, filters: List<TokenFilter>) : this(emptyList(), base, filters)

    /** Creates an [AnalyzerChain] applying [filters] in order after [base]. */
    public constructor(base: Analyzer, vararg filters: TokenFilter) : this(emptyList(), base, filters.toList())

    /** Creates an [AnalyzerChain] applying [charFilters], [base], and [filters] in order. */
    public constructor(
        charFilters: List<CharFilter>,
        base: Analyzer,
        vararg filters: TokenFilter,
    ) : this(charFilters, base, filters.toList())

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val applied = if (charFilters.isEmpty()) {
            null
        } else {
            val stages = ArrayList<FilteredText>(charFilters.size)
            var s = text
            for (cf in charFilters) {
                val ft = cf.filter(s)
                stages.add(ft)
                s = ft.text
            }
            stages
        }
        val inputText = applied?.lastOrNull()?.text ?: text
        var current = base.tokenize(fieldName, inputText)
        for (filter in filters) {
            current = filter.filter(current)
        }
        if (applied == null || current.isEmpty()) {
            return current
        }
        return current.map { token ->
            var start = token.startOffset
            var end = token.endOffset
            for (idx in applied.size - 1 downTo 0) {
                val stage = applied[idx]
                start = stage.correctOffset(start)
                end = stage.correctOffset(end)
            }
            token.copy(startOffset = start, endOffset = end)
        }
    }
}
