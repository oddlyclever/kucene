package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Removes a trailing possessive `'s` (also with `’` U+2019 or `＇` U+FF07, and `S` in either case)
 * from each token, matching Apache Lucene's `EnglishPossessiveFilter`. Positions and offsets are kept.
 */
public object EnglishPossessiveFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val term = token.term
        val n = term.length
        if (n >= 2 && term[n - 2].isApostrophe() && (term[n - 1] == 's' || term[n - 1] == 'S')) {
            token.copy(term = term.substring(0, n - 2))
        } else {
            token
        }
    }

    private fun Char.isApostrophe(): Boolean = this == '\'' || this == '’' || this == '＇'
}

/**
 * English [Analyzer]: [Uax29StandardTokenizer], [EnglishPossessiveFilter], [LowerCaseFilter],
 * [StopFilter], and [PorterStemFilter], in the order Apache Lucene's `EnglishAnalyzer` applies them.
 *
 * @property stopWords terms removed before stemming; their positions stay as gaps.
 * @property stemExclusions terms passed through without stemming.
 */
public class EnglishAnalyzer(
    private val stopWords: Set<String> = EnglishStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        EnglishPossessiveFilter,
        LowerCaseFilter,
        StopFilter(stopWords),
        PorterStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [EnglishAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = EnglishStopWords
    }
}
