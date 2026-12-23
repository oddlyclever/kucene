package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Arabic stop words matching Apache Lucene's `ArabicAnalyzer.getDefaultStopSet()`.
 */
public val ArabicStopWords: Set<String> = setOf(
    "من", "ومن", "منها", "منه", "في", "وفي", "فيها", "فيه", "و", "ف", "ثم", "او", "أو", "ب",
    "بها", "به", "ا", "أ", "اى", "اي", "أي", "أى", "لا", "ولا", "الا", "ألا", "إلا", "لكن", "ما",
    "وما", "كما", "فما", "عن", "مع", "اذا", "إذا", "ان", "أن", "إن", "انها", "أنها", "إنها",
    "انه", "أنه", "إنه", "بان", "بأن", "فان", "فأن", "وان", "وأن", "وإن", "التى", "التي", "الذى",
    "الذي", "الذين", "الى", "الي", "إلى", "إلي", "على", "عليها", "عليه", "اما", "أما", "إما",
    "ايضا", "أيضا", "كل", "وكل", "لم", "ولم", "لن", "ولن", "هى", "هي", "هو", "وهى", "وهي",
    "وهو", "فهى", "فهي", "فهو", "انت", "أنت", "لك", "لها", "له", "هذه", "هذا", "تلك", "ذلك",
    "هناك", "كانت", "كان", "يكون", "تكون", "وكانت", "وكان", "غير", "بعض", "قد", "نحو", "بين",
    "بينما", "منذ", "ضمن", "حيث", "الان", "الآن", "خلال", "بعد", "قبل", "حتى", "عند", "عندما",
    "لدى", "جميع",
)

/**
 * Normalizes Arabic text matching Apache Lucene's `ArabicNormalizationFilter`: normalizes alef
 * forms, dotless yeh (`ى` -> `ي`), and teh marbuta (`ة` -> `ه`), and removes tatweel and Arabic
 * diacritics (harakat).
 */
public object ArabicNormalizationFilter : TokenFilter {
    private const val ALEF = '\u0627'
    private const val ALEF_MADDA = '\u0622'
    private const val ALEF_HAMZA_ABOVE = '\u0623'
    private const val ALEF_HAMZA_BELOW = '\u0625'
    private const val YEH = '\u064A'
    private const val DOTLESS_YEH = '\u0649'
    private const val TEH_MARBUTA = '\u0629'
    private const val HEH = '\u0647'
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
        if (normalized === token.term) token else token.copy(term = normalized)
    }

    internal fun normalize(word: String): String {
        val len = word.length
        var out: StringBuilder? = null
        for (i in 0 until len) {
            val ch = word[i]
            when (ch) {
                ALEF_MADDA, ALEF_HAMZA_ABOVE, ALEF_HAMZA_BELOW -> {
                    val sb = out ?: StringBuilder(len).also {
                        it.append(word, 0, i)
                        out = it
                    }
                    sb.append(ALEF)
                }
                DOTLESS_YEH -> {
                    val sb = out ?: StringBuilder(len).also {
                        it.append(word, 0, i)
                        out = it
                    }
                    sb.append(YEH)
                }
                TEH_MARBUTA -> {
                    val sb = out ?: StringBuilder(len).also {
                        it.append(word, 0, i)
                        out = it
                    }
                    sb.append(HEH)
                }
                TATWEEL, KASRATAN, DAMMATAN, FATHATAN, FATHA, DAMMA, KASRA, SHADDA, SUKUN -> {
                    if (out == null) {
                        out = StringBuilder(len).also { it.append(word, 0, i) }
                    }
                }
                else -> out?.append(ch)
            }
        }
        return out?.toString() ?: word
    }
}

/**
 * Light stemmer filter for Arabic matching Apache Lucene's `ArabicStemFilter`.
 */
public class ArabicStemFilter(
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
        if (word.isEmpty()) return word
        val s = word.toCharArray()
        var len = stemPrefix(s, s.size)
        len = stemSuffix(s, len)
        return s.concatToString(0, len)
    }

    private fun stemPrefix(s: CharArray, len: Int): Int {
        for (prefix in PREFIXES) {
            if (startsWithCheckLength(s, len, prefix)) {
                val n = prefix.size
                if (len > n) {
                    s.copyInto(s, destinationOffset = 0, startIndex = n, endIndex = len)
                }
                return len - n
            }
        }
        return len
    }

    private fun stemSuffix(s: CharArray, len: Int): Int {
        var curLen = len
        for (suffix in SUFFIXES) {
            if (endsWithCheckLength(s, curLen, suffix)) {
                curLen -= suffix.size
            }
        }
        return curLen
    }

    private fun startsWithCheckLength(s: CharArray, len: Int, prefix: CharArray): Boolean {
        if (prefix.size == 1 && len < 4) return false
        if (len < prefix.size + 2) return false
        for (i in prefix.indices) {
            if (s[i] != prefix[i]) return false
        }
        return true
    }

    private fun endsWithCheckLength(s: CharArray, len: Int, suffix: CharArray): Boolean {
        if (len < suffix.size + 2) return false
        val off = len - suffix.size
        for (i in suffix.indices) {
            if (s[off + i] != suffix[i]) return false
        }
        return true
    }

    private companion object {
        const val ALEF = '\u0627'
        const val BEH = '\u0628'
        const val TEH_MARBUTA = '\u0629'
        const val TEH = '\u062A'
        const val FEH = '\u0641'
        const val KAF = '\u0643'
        const val LAM = '\u0644'
        const val NOON = '\u0646'
        const val HEH = '\u0647'
        const val WAW = '\u0648'
        const val YEH = '\u064A'

        val PREFIXES = arrayOf(
            charArrayOf(ALEF, LAM),
            charArrayOf(WAW, ALEF, LAM),
            charArrayOf(BEH, ALEF, LAM),
            charArrayOf(KAF, ALEF, LAM),
            charArrayOf(FEH, ALEF, LAM),
            charArrayOf(LAM, LAM),
            charArrayOf(WAW),
        )

        val SUFFIXES = arrayOf(
            charArrayOf(HEH, ALEF),
            charArrayOf(ALEF, NOON),
            charArrayOf(ALEF, TEH),
            charArrayOf(WAW, NOON),
            charArrayOf(YEH, NOON),
            charArrayOf(YEH, HEH),
            charArrayOf(YEH, TEH_MARBUTA),
            charArrayOf(HEH),
            charArrayOf(TEH_MARBUTA),
            charArrayOf(YEH),
        )
    }
}

/**
 * Arabic [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [DecimalDigitFilter] ->
 * [StopFilter] -> [ArabicNormalizationFilter] -> [ArabicStemFilter], matching Apache Lucene's
 * `ArabicAnalyzer` (stopword filtering precedes normalization).
 */
public class ArabicAnalyzer(
    private val stopWords: Set<String> = ArabicStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        DecimalDigitFilter,
        StopFilter(stopWords),
        ArabicNormalizationFilter,
        ArabicStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [ArabicAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = ArabicStopWords
    }
}
