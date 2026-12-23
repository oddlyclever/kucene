package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Telugu stop words matching Apache Lucene's `TeluguAnalyzer.getDefaultStopSet()`.
 */
public val TeluguStopWords: Set<String> = setOf(
    "చేయగలిగింది", "గురించి", "పై", "ప్రకారం", "అనుగుణంగా", "అడ్డంగా", "నిజంగా", "తర్వాత", "తర్వాత",
    "మళ్ళీ", "వ్యతిరేకంగా", "కాదు", "అందరూ", "అనుమతించు", "అనుమతిస్తుంది", "దాదాపు", "మాత్రమే",
    "వెంట", "ఇప్పటికే", "కూడా", "అయితే", "ఎప్పుడు", "వద్ద", "మధ్య", "మధ్య", "ఒక", "మరియు", "మరొక",
    "ఏ", "ఎవరో ఒకరు", "ఏమైనప్పటికి", "ఎవరైనా", "ఏదైనా", "ఏమైనప్పటికి", "ఎక్కడైనా", "వేరుగా",
    "కనిపిస్తాయి", "మెచ్చుకో", "తగిన", "ఉన్నారు", "కాదు", "చుట్టూ", "గా", "ఒక ప్రక్కన", "అడగండి",
    "అడగడం", "సంబంధం", "వద్ద", "అందుబాటులో", "దూరంగా",
)

/**
 * Normalizes Telugu spelling variations matching Apache Lucene's `TeluguNormalizationFilter`:
 * folds candrabindu to bindu, deletes visarga/ZWJ/ZWNJ, shortens long vowels and vowel signs,
 * and composes decomposed diphthongs and `oo`/`au` sequences.
 */
public object TeluguNormalizationFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalize(token.term)
        if (normalized == token.term) token else token.copy(term = normalized)
    }

    internal fun normalize(word: String): String {
        if (word.isEmpty()) return word
        val s = word.toCharArray()
        var len = s.size
        var i = 0
        while (i < len) {
            when (s[i]) {
                '\u0C00', '\u0C01' -> s[i] = '\u0C02'
                '\u0C03', '\u200D', '\u200C' -> {
                    len = deleteChar(s, i, len)
                    i--
                }
                '\u0C14' -> s[i] = '\u0C13'
                '\u0C10' -> s[i] = '\u0C0F'
                '\u0C06' -> s[i] = '\u0C05'
                '\u0C08' -> s[i] = '\u0C07'
                '\u0C0A' -> s[i] = '\u0C09'
                '\u0C40' -> s[i] = '\u0C3F'
                '\u0C42' -> s[i] = '\u0C41'
                '\u0C47' -> s[i] = '\u0C46'
                '\u0C4B' -> s[i] = '\u0C4A'
                '\u0C46' -> {
                    if (i + 1 < len && s[i + 1] == '\u0C56') {
                        s[i] = '\u0C48'
                        len = deleteChar(s, i + 1, len)
                    }
                }
                '\u0C12' -> {
                    if (i + 1 < len && s[i + 1] == '\u0C55') {
                        s[i] = '\u0C13'
                        len = deleteChar(s, i + 1, len)
                    } else if (i + 1 < len && s[i + 1] == '\u0C4C') {
                        s[i] = '\u0C14'
                        len = deleteChar(s, i + 1, len)
                    }
                }
            }
            i++
        }
        return s.concatToString(0, len)
    }

    private fun deleteChar(s: CharArray, pos: Int, len: Int): Int {
        if (pos + 1 < len) {
            s.copyInto(s, destinationOffset = pos, startIndex = pos + 1, endIndex = len)
        }
        return len - 1
    }
}

/**
 * Light stemmer filter for Telugu matching Apache Lucene's `TeluguStemFilter`.
 */
public class TeluguStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) {
            token
        } else {
            val stemmed = stem(token.term)
            if (stemmed == token.term) token else token.copy(term = stemmed)
        }
    }

    internal fun stem(word: String): String {
        val len = word.length
        if (len > 5 && (word.endsWith("ళ్ళు") || word.endsWith("డ్లు"))) {
            return word.substring(0, len - 4)
        }
        if (len > 3 && (
                word.endsWith("డు") ||
                    word.endsWith("ము") ||
                    word.endsWith("వు") ||
                    word.endsWith("లు") ||
                    word.endsWith("ని") ||
                    word.endsWith("ను") ||
                    word.endsWith("చే") ||
                    word.endsWith("కై") ||
                    word.endsWith("లో") ||
                    word.endsWith("ది") ||
                    word.endsWith("కి") ||
                    word.endsWith("సు") ||
                    word.endsWith("వై") ||
                    word.endsWith("పై")
                )
        ) {
            return word.substring(0, len - 2)
        }
        if (len > 2 && (
                word.endsWith("ి") ||
                    word.endsWith("ీ") ||
                    word.endsWith("ు") ||
                    word.endsWith("ూ") ||
                    word.endsWith("ె") ||
                    word.endsWith("ే") ||
                    word.endsWith("ొ") ||
                    word.endsWith("ో") ||
                    word.endsWith("ా")
                )
        ) {
            return word.substring(0, len - 1)
        }
        return word
    }
}

/**
 * Telugu [Analyzer]: [Uax29StandardTokenizer] -> [DecimalDigitFilter] ->
 * [IndicNormalizationFilter] -> [TeluguNormalizationFilter] -> [StopFilter] -> [TeluguStemFilter],
 * matching Apache Lucene's `TeluguAnalyzer` (no lowercasing, and checking stem exclusions after digit
 * folding and before Indic/Telugu normalization).
 */
public class TeluguAnalyzer(
    private val stopWords: Set<String> = TeluguStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val stemmer = TeluguStemFilter()

    override fun tokenize(fieldName: String, text: String): List<Token> {
        var tokens = Uax29StandardTokenizer.tokenize(fieldName, text)
        tokens = DecimalDigitFilter.filter(tokens)
        val excluded = if (stemExclusions.isEmpty()) {
            null
        } else {
            BooleanArray(tokens.size) { tokens[it].term in stemExclusions }
        }
        tokens = IndicNormalizationFilter.filter(tokens)
        tokens = TeluguNormalizationFilter.filter(tokens)
        val out = ArrayList<Token>(tokens.size)
        for (i in tokens.indices) {
            val token = tokens[i]
            if (token.term in stopWords) continue
            val isExcluded = excluded != null && excluded[i]
            out.add(if (isExcluded) token else token.copy(term = stemmer.stem(token.term)))
        }
        return out
    }

    public companion object {
        /** Returns the default stopword set for [TeluguAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = TeluguStopWords
    }
}
