package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Default French elision prefixes matching Apache Lucene's `FrenchAnalyzer.DEFAULT_ARTICLES`.
 */
public val FrenchDefaultArticles: Set<String> = setOf(
    "l", "m", "t", "qu", "n", "s", "j", "d", "c", "jusqu", "quoiqu", "lorsqu", "puisqu",
)

/**
 * Removes French elided prefixes (e.g., `l'avion` -> `avion`) up to the first `'` or `’` (U+2019),
 * matching Apache Lucene's `ElisionFilter`. Preserves token positions and offsets.
 */
public class ElisionFilter(
    private val articles: Set<String> = FrenchDefaultArticles,
    private val ignoreCase: Boolean = true,
) : TokenFilter {
    private val normalizedArticles: Set<String> = if (ignoreCase) {
        articles.map { lowercaseLikeLucene(it) }.toSet()
    } else {
        articles
    }

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val term = token.term
        var idx = -1
        for (i in term.indices) {
            val ch = term[i]
            if (ch == '\'' || ch == '\u2019') {
                idx = i
                break
            }
        }
        if (idx >= 0) {
            val rawPrefix = term.substring(0, idx)
            val prefix = if (ignoreCase) lowercaseLikeLucene(rawPrefix) else rawPrefix
            if (prefix in normalizedArticles) {
                return@map token.copy(term = term.substring(idx + 1))
            }
        }
        token
    }
}

/**
 * Default French stop words matching Apache Lucene's `FrenchAnalyzer.getDefaultStopSet()`.
 */
public val FrenchStopWords: Set<String> = setOf(
    "au", "aux", "avec", "ce", "ces", "dans", "de", "des", "du", "elle", "en", "et", "eux",
    "il", "je", "la", "le", "leur", "lui", "ma", "mais", "me", "même", "mes", "moi", "mon",
    "ne", "nos", "notre", "nous", "on", "ou", "par", "pas", "pour", "qu", "que", "qui", "sa",
    "se", "ses", "sur", "ta", "te", "tes", "toi", "ton", "tu", "un", "une", "vos", "votre",
    "vous", "c", "d", "j", "l", "à", "m", "n", "s", "t", "y", "étée", "étées", "étant", "suis",
    "es", "êtes", "sont", "serai", "seras", "sera", "serons", "serez", "seront", "serais",
    "serait", "serions", "seriez", "seraient", "étais", "était", "étions", "étiez", "étaient",
    "fus", "fut", "fûmes", "fûtes", "furent", "sois", "soit", "soyons", "soyez", "soient",
    "fusse", "fusses", "fussions", "fussiez", "fussent", "ayant", "eu", "eue", "eues", "eus",
    "ai", "avons", "avez", "ont", "aurai", "aurons", "aurez", "auront", "aurais", "aurait",
    "aurions", "auriez", "auraient", "avais", "avait", "aviez", "avaient", "eut", "eûmes",
    "eûtes", "eurent", "aie", "aies", "ait", "ayons", "ayez", "aient", "eusse", "eusses",
    "eût", "eussions", "eussiez", "eussent", "ceci", "cela", "celà", "cet", "cette", "ici",
    "ils", "les", "leurs", "quel", "quels", "quelle", "quelles", "sans", "soi",
)

/**
 * Light stemmer filter for French matching Apache Lucene's `FrenchLightStemFilter`
 * (UniNE algorithm by Jacques Savoy).
 */
public class FrenchLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemFrenchLight(token.term))
    }

    internal fun stemFrenchLight(word: String): String {
        val s = word.toCharArray()
        var len = s.size

        if (len > 5 && s[len - 1] == 'x') {
            if (s[len - 3] == 'a' && s[len - 2] == 'u' && s[len - 4] != 'e') s[len - 2] = 'l'
            len--
        }
        if (len > 3 && s[len - 1] == 'x') len--
        if (len > 3 && s[len - 1] == 's') len--

        if (len > 9 && endsWith(s, len, "issement")) {
            len -= 6
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 8 && endsWith(s, len, "issant")) {
            len -= 4
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 6 && endsWith(s, len, "ement")) {
            len -= 4
            if (len > 3 && endsWith(s, len, "ive")) {
                len--
                s[len - 1] = 'f'
            }
            return norm(s, len)
        }
        if (len > 11 && endsWith(s, len, "ficatrice")) {
            len -= 5
            s[len - 2] = 'e'
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 10 && endsWith(s, len, "ficateur")) {
            len -= 4
            s[len - 2] = 'e'
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 9 && endsWith(s, len, "catrice")) {
            len -= 3
            s[len - 4] = 'q'
            s[len - 3] = 'u'
            s[len - 2] = 'e'
            return norm(s, len)
        }
        if (len > 8 && endsWith(s, len, "cateur")) {
            len -= 2
            s[len - 4] = 'q'
            s[len - 3] = 'u'
            s[len - 2] = 'e'
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 8 && endsWith(s, len, "atrice")) {
            len -= 4
            s[len - 2] = 'e'
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 7 && endsWith(s, len, "ateur")) {
            len -= 3
            s[len - 2] = 'e'
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 6 && endsWith(s, len, "trice")) {
            len--
            s[len - 3] = 'e'
            s[len - 2] = 'u'
            s[len - 1] = 'r'
        }
        if (len > 5 && endsWith(s, len, "ième")) return norm(s, len - 4)
        if (len > 7 && endsWith(s, len, "teuse")) {
            len -= 2
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 6 && endsWith(s, len, "teur")) {
            len--
            s[len - 1] = 'r'
            return norm(s, len)
        }
        if (len > 5 && endsWith(s, len, "euse")) return norm(s, len - 2)
        if (len > 8 && endsWith(s, len, "ère")) {
            len--
            s[len - 2] = 'e'
            return norm(s, len)
        }
        if (len > 7 && endsWith(s, len, "ive")) {
            len--
            s[len - 1] = 'f'
            return norm(s, len)
        }
        if (len > 4 && (endsWith(s, len, "folle") || endsWith(s, len, "molle"))) {
            len -= 2
            s[len - 1] = 'u'
            return norm(s, len)
        }
        if (len > 9 && endsWith(s, len, "nnelle")) return norm(s, len - 5)
        if (len > 9 && endsWith(s, len, "nnel")) return norm(s, len - 3)
        if (len > 4 && endsWith(s, len, "ète")) {
            len--
            s[len - 2] = 'e'
        }
        if (len > 8 && endsWith(s, len, "ique")) len -= 4
        if (len > 8 && endsWith(s, len, "esse")) return norm(s, len - 3)
        if (len > 7 && endsWith(s, len, "inage")) return norm(s, len - 3)
        if (len > 9 && endsWith(s, len, "isation")) {
            len -= 7
            if (len > 5 && endsWith(s, len, "ual")) s[len - 2] = 'e'
            return norm(s, len)
        }
        if (len > 9 && endsWith(s, len, "isateur")) return norm(s, len - 7)
        if (len > 8 && endsWith(s, len, "ation")) return norm(s, len - 5)
        if (len > 8 && endsWith(s, len, "ition")) return norm(s, len - 5)

        return norm(s, len)
    }

    private fun norm(s: CharArray, lenIn: Int): String {
        var len = lenIn
        if (len > 4) {
            for (i in 0 until len) {
                when (s[i]) {
                    'à', 'á', 'â' -> s[i] = 'a'
                    'ô' -> s[i] = 'o'
                    'è', 'é', 'ê' -> s[i] = 'e'
                    'ù', 'û' -> s[i] = 'u'
                    'î' -> s[i] = 'i'
                    'ç' -> s[i] = 'c'
                }
            }
            var ch = s[0]
            var i = 1
            while (i < len) {
                if (s[i] == ch && ch.isLetter()) {
                    len = deleteCharAt(s, i, len)
                } else {
                    ch = s[i]
                    i++
                }
            }
        }
        if (len > 4 && endsWith(s, len, "ie")) len -= 2
        if (len > 4) {
            if (s[len - 1] == 'r') len--
            if (s[len - 1] == 'e') len--
            if (s[len - 1] == 'e') len--
            if (s[len - 1] == s[len - 2] && s[len - 1].isLetter()) len--
        }
        return s.concatToString(0, len)
    }

    private fun endsWith(s: CharArray, len: Int, suffix: String): Boolean {
        if (len < suffix.length) return false
        val offset = len - suffix.length
        for (i in suffix.indices) {
            if (s[offset + i] != suffix[i]) return false
        }
        return true
    }

    private fun deleteCharAt(s: CharArray, pos: Int, len: Int): Int {
        if (pos < len - 1) {
            s.copyInto(s, destinationOffset = pos, startIndex = pos + 1, endIndex = len)
        }
        return len - 1
    }
}

/**
 * French [Analyzer]: [Uax29StandardTokenizer] -> [ElisionFilter] -> [LowerCaseFilter] ->
 * [StopFilter] -> [FrenchLightStemFilter], matching Apache Lucene's `FrenchAnalyzer`.
 */
public class FrenchAnalyzer(
    private val stopWords: Set<String> = FrenchStopWords,
    private val stemExclusions: Set<String> = emptySet(),
    private val articles: Set<String> = FrenchDefaultArticles,
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        ElisionFilter(articles = articles, ignoreCase = true),
        LowerCaseFilter,
        StopFilter(stopWords),
        FrenchLightStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [FrenchAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = FrenchStopWords
    }
}

/**
 * Minimal stemmer filter for French matching Apache Lucene's `FrenchMinimalStemFilter`
 * (*A Stemming procedure and stopword list for general French corpora*, Jacques Savoy).
 */
public class FrenchMinimalStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemFrenchMinimal(token.term))
    }

    internal fun stemFrenchMinimal(word: String): String {
        var len = word.length
        if (len < 6) return word
        val s = word.toCharArray()

        if (s[len - 1] == 'x') {
            if (s[len - 3] == 'a' && s[len - 2] == 'u') s[len - 2] = 'l'
            return s.concatToString(0, len - 1)
        }

        if (s[len - 1] == 's') len--
        if (s[len - 1] == 'r') len--
        if (s[len - 1] == 'e') len--
        if (s[len - 1] == 'é') len--
        if (s[len - 1] == s[len - 2] && s[len - 1].isLetter()) len--
        return s.concatToString(0, len)
    }
}
