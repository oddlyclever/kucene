package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Sorani stop words matching Apache Lucene's `SoraniAnalyzer.getDefaultStopSet()`.
 */
public val SoraniStopWords: Set<String> = setOf(
    "# set of kurdish stopwords",
    "# note these have been normalized with our scheme (e represented with U+06D5, etc)",
    "# constructed from:",
    "# * Fig 5 of \"Building A Test Collection For Sorani Kurdish\" (Esmaili et al)",
    "# * \"Sorani Kurdish: A Reference Grammar with selected readings\" (Thackston)",
    "# * Corpus-based analysis of 77M word Sorani collection: wikipedia, news, blogs, etc", "# and",
    "و", "# which", "کە", "# of", "ی", "# made/did", "کرد", "# that/which", "ئەوەی", "# on/head",
    "سەر", "# two", "دوو", "# also", "هەروەها", "# from/that", "لەو", "# makes/does", "دەکات",
    "# some", "چەند", "# every", "هەر", "# demonstratives", "# that", "ئەو", "# this", "ئەم",
    "# personal pronouns", "# I", "من", "# we", "ئێمە", "# you", "تۆ", "# you", "ئێوە",
    "# he/she/it", "ئەو", "# they", "ئەوان", "# prepositions", "# to/with/by", "بە", "پێ",
    "# without", "بەبێ", "# along with/while/during", "بەدەم", "# in the opinion of", "بەلای",
    "# according to", "بەپێی", "# before", "بەرلە", "# in the direction of", "بەرەوی",
    "# in front of/toward", "بەرەوە", "# before/in the face of", "بەردەم", "# without", "بێ",
    "# except for", "بێجگە", "# for", "بۆ", "# on/in", "دە", "تێ", "# with", "دەگەڵ", "# after",
    "دوای", "# except for/aside from", "جگە", "# in/from", "لە", "لێ",
    "# in front of/before/because of", "لەبەر", "# between/among", "لەبەینی", "# concerning/about",
    "لەبابەت", "# concerning", "لەبارەی", "# instead of", "لەباتی", "# beside", "لەبن",
    "# instead of", "لەبرێتی", "# behind", "لەدەم", "# with/together with", "لەگەڵ", "# by",
    "لەلایەن", "# within", "لەناو", "# between/among", "لەنێو", "# for the sake of", "لەپێناوی",
    "# with respect to", "لەرەوی", "# by means of/for", "لەرێ", "# for the sake of", "لەرێگا",
    "# on/on top of/according to", "لەسەر", "# under", "لەژێر", "# between/among", "ناو",
    "# between/among", "نێوان", "# after", "پاش", "# before", "پێش", "# like", "وەک",
)

/**
 * Normalizes Sorani Kurdish Unicode text matching Apache Lucene's `SoraniNormalizationFilter`:
 * normalizes alternate forms of `y`, `k`, `e`, `h`, `rr`, and strips harakat, tatweel, and Unicode
 * format characters.
 */
public object SoraniNormalizationFilter : TokenFilter {
    private const val YEH = '\u064A'
    private const val DOTLESS_YEH = '\u0649'
    private const val FARSI_YEH = '\u06CC'
    private const val KAF = '\u0643'
    private const val KEHEH = '\u06A9'
    private const val HEH = '\u0647'
    private const val AE = '\u06D5'
    private const val ZWNJ = '\u200C'
    private const val HEH_DOACHASHMEE = '\u06BE'
    private const val TEH_MARBUTA = '\u0629'
    private const val REH = '\u0631'
    private const val RREH = '\u0695'
    private const val RREH_ABOVE = '\u0692'
    private const val TATWEEL = '\u0640'
    private const val FATHATAN = '\u064B'
    private const val DAMMATAN = '\u064C'
    private const val KASRATAN = '\u064D'
    private const val FATHA = '\u064E'
    private const val DAMMA = '\u064F'
    private const val KASRA = '\u0650'
    private const val SHADDA = '\u0651'
    private const val SUKUN = '\u0652'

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
                YEH, DOTLESS_YEH -> s[i] = FARSI_YEH
                KAF -> s[i] = KEHEH
                ZWNJ -> {
                    if (i > 0 && s[i - 1] == HEH) {
                        s[i - 1] = AE
                    }
                    len = deleteChar(s, i, len)
                    i--
                }
                HEH -> {
                    if (i == len - 1) s[i] = AE
                }
                TEH_MARBUTA -> s[i] = AE
                HEH_DOACHASHMEE -> s[i] = HEH
                REH -> {
                    if (i == 0) s[i] = RREH
                }
                RREH_ABOVE -> s[i] = RREH
                TATWEEL, KASRATAN, DAMMATAN, FATHATAN, FATHA, DAMMA, KASRA, SHADDA, SUKUN -> {
                    len = deleteChar(s, i, len)
                    i--
                }
                else -> {
                    if (s[i].category == CharCategory.FORMAT) {
                        len = deleteChar(s, i, len)
                        i--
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
 * Light stemmer filter for Sorani Kurdish matching Apache Lucene's `SoraniStemFilter`.
 */
public class SoraniStemFilter(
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
        var len = word.length
        if (len > 5 && word.endsWith("دا")) {
            len -= 2
        } else if (len > 4 && word.endsWith("نا")) {
            len--
        } else if (len > 6 && word.endsWith("ەوە")) {
            len -= 3
        }

        val current = if (len == word.length) word else word.substring(0, len)
        if (len > 6 && (current.endsWith("مان") || current.endsWith("یان") || current.endsWith("تان"))) {
            len -= 3
        }

        val s = if (len == current.length) current else current.substring(0, len)
        return when {
            len > 6 && s.endsWith("ێکی") -> s.substring(0, len - 3)
            len > 7 && s.endsWith("یەکی") -> s.substring(0, len - 4)
            len > 5 && s.endsWith("ێک") -> s.substring(0, len - 2)
            len > 6 && s.endsWith("یەک") -> s.substring(0, len - 3)
            len > 6 && s.endsWith("ەکە") -> s.substring(0, len - 3)
            len > 5 && s.endsWith("کە") -> s.substring(0, len - 2)
            len > 7 && s.endsWith("ەکان") -> s.substring(0, len - 4)
            len > 6 && s.endsWith("کان") -> s.substring(0, len - 3)
            len > 7 && s.endsWith("یانی") -> s.substring(0, len - 4)
            len > 6 && s.endsWith("انی") -> s.substring(0, len - 3)
            len > 6 && s.endsWith("یان") -> s.substring(0, len - 3)
            len > 5 && s.endsWith("ان") -> s.substring(0, len - 2)
            len > 7 && s.endsWith("یانە") -> s.substring(0, len - 4)
            len > 6 && s.endsWith("انە") -> s.substring(0, len - 3)
            len > 5 && (s.endsWith("ایە") || s.endsWith("ەیە")) -> s.substring(0, len - 2)
            len > 4 && s.endsWith("ە") -> s.substring(0, len - 1)
            len > 4 && s.endsWith("ی") -> s.substring(0, len - 1)
            else -> s
        }
    }
}

/**
 * Sorani Kurdish [Analyzer]: [Uax29StandardTokenizer] -> [SoraniNormalizationFilter] ->
 * [LowerCaseFilter] -> [DecimalDigitFilter] -> [StopFilter] -> [SoraniStemFilter], matching Apache
 * Lucene's `SoraniAnalyzer`.
 */
public class SoraniAnalyzer(
    private val stopWords: Set<String> = SoraniStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        SoraniNormalizationFilter,
        LowerCaseFilter,
        DecimalDigitFilter,
        StopFilter(stopWords),
        SoraniStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [SoraniAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = SoraniStopWords
    }
}
