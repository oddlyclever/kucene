package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Latvian stop words matching Apache Lucene's `LatvianAnalyzer.getDefaultStopSet()`.
 */
public val LatvianStopWords: Set<String> = setOf(
    "aiz", "ap", "ar", "apakš", "ārpus", "augšpus", "bez", "caur", "dēļ", "gar", "iekš", "iz",
    "kopš", "labad", "lejpus", "līdz", "no", "otrpus", "pa", "par", "pār", "pēc", "pie", "pirms",
    "pret", "priekš", "starp", "šaipus", "uz", "viņpus", "virs", "virspus", "zem", "apakšpus",
    "un", "bet", "jo", "ja", "ka", "lai", "tomēr", "tikko", "turpretī", "arī", "kaut", "gan",
    "tādēļ", "tā", "ne", "tikvien", "vien", "kā", "ir", "te", "vai", "kamēr", "ar", "diezin",
    "droši", "diemžēl", "nebūt", "ik", "it", "taču", "nu", "pat", "tiklab", "iekšpus", "nedz",
    "tik", "nevis", "turpretim", "jeb", "iekam", "iekām", "iekāms", "kolīdz", "līdzko",
    "tiklīdz", "jebšu", "tālab", "tāpēc", "nekā", "itin", "jā", "jau", "jel", "nē", "nezin",
    "tad", "tikai", "vis", "tak", "iekams", "vien", "būt", "biju", "biji", "bija", "bijām",
    "bijāt", "esmu", "esi", "esam", "esat", "būšu", "būsi", "būs", "būsim", "būsiet", "tikt",
    "tiku", "tiki", "tika", "tikām", "tikāt", "tieku", "tiec", "tiek", "tiekam", "tiekat",
    "tikšu", "tiks", "tiksim", "tiksiet", "tapt", "tapi", "tapāt", "topat", "tapšu", "tapsi",
    "taps", "tapsim", "tapsiet", "kļūt", "kļuvu", "kļuvi", "kļuva", "kļuvām", "kļuvāt", "kļūstu",
    "kļūsti", "kļūst", "kļūstam", "kļūstat", "kļūšu", "kļūsi", "kļūs", "kļūsim", "kļūsiet",
    "varēt", "varēju", "varējām", "varēšu", "varēsim", "var", "varēji", "varējāt", "varēsi",
    "varēsiet", "varat", "varēja", "varēs",
)

/**
 * Light stemmer filter for Latvian matching Apache Lucene's `LatvianStemFilter`.
 */
public class LatvianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private class Affix(
        val affix: CharArray,
        val vc: Int,
        val palatalizes: Boolean,
    )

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
        var len = s.size
        val vowels = numVowels(s, len)
        for (affix in AFFIXES) {
            if (vowels > affix.vc && len >= affix.affix.size + 3 && endsWith(s, len, affix.affix)) {
                len -= affix.affix.size
                val finalLen = if (affix.palatalizes) unpalatalize(s, len) else len
                return s.concatToString(0, finalLen)
            }
        }
        return word
    }

    private fun unpalatalize(s: CharArray, curLen: Int): Int {
        var len = curLen
        if (s[len] == 'u') {
            if (endsWith(s, len, "kš")) {
                len++
                s[len - 2] = 's'
                s[len - 1] = 't'
                return len
            }
            if (endsWith(s, len, "ņņ")) {
                s[len - 2] = 'n'
                s[len - 1] = 'n'
                return len
            }
        }
        return when {
            endsWith(s, len, "pj") ||
                endsWith(s, len, "bj") ||
                endsWith(s, len, "mj") ||
                endsWith(s, len, "vj") -> len - 1
            endsWith(s, len, "šņ") -> {
                s[len - 2] = 's'
                s[len - 1] = 'n'
                len
            }
            endsWith(s, len, "žņ") -> {
                s[len - 2] = 'z'
                s[len - 1] = 'n'
                len
            }
            endsWith(s, len, "šļ") -> {
                s[len - 2] = 's'
                s[len - 1] = 'l'
                len
            }
            endsWith(s, len, "žļ") -> {
                s[len - 2] = 'z'
                s[len - 1] = 'l'
                len
            }
            endsWith(s, len, "ļņ") -> {
                s[len - 2] = 'l'
                s[len - 1] = 'n'
                len
            }
            endsWith(s, len, "ļļ") -> {
                s[len - 2] = 'l'
                s[len - 1] = 'l'
                len
            }
            s[len - 1] == 'č' -> {
                s[len - 1] = 'c'
                len
            }
            s[len - 1] == 'ļ' -> {
                s[len - 1] = 'l'
                len
            }
            s[len - 1] == 'ņ' -> {
                s[len - 1] = 'n'
                len
            }
            else -> len
        }
    }

    private fun numVowels(s: CharArray, len: Int): Int {
        var n = 0
        for (i in 0 until len) {
            when (s[i]) {
                'a', 'e', 'i', 'o', 'u', 'ā', 'ī', 'ē', 'ū' -> n++
            }
        }
        return n
    }

    private fun endsWith(s: CharArray, len: Int, suffix: CharArray): Boolean {
        if (len < suffix.size) return false
        val off = len - suffix.size
        for (i in suffix.indices) {
            if (s[off + i] != suffix[i]) return false
        }
        return true
    }

    private fun endsWith(s: CharArray, len: Int, suffix: String): Boolean {
        val sl = suffix.length
        if (len < sl) return false
        val off = len - sl
        for (i in 0 until sl) {
            if (s[off + i] != suffix[i]) return false
        }
        return true
    }

    private companion object {
        fun af(s: String, vc: Int, pal: Boolean) = Affix(s.toCharArray(), vc, pal)

        val AFFIXES = arrayOf(
            af("ajiem", 3, false), af("ajai", 3, false),
            af("ajam", 2, false), af("ajām", 2, false),
            af("ajos", 2, false), af("ajās", 2, false),
            af("iem", 2, true), af("ajā", 2, false),
            af("ais", 2, false), af("ai", 2, false),
            af("ei", 2, false), af("ām", 1, false),
            af("am", 1, false), af("ēm", 1, false),
            af("īm", 1, false), af("im", 1, false),
            af("um", 1, false), af("us", 1, true),
            af("as", 1, false), af("ās", 1, false),
            af("es", 1, false), af("os", 1, true),
            af("ij", 1, false), af("īs", 1, false),
            af("ēs", 1, false), af("is", 1, false),
            af("ie", 1, false), af("u", 1, true),
            af("a", 1, true), af("i", 1, true),
            af("e", 1, false), af("ā", 1, false),
            af("ē", 1, false), af("ī", 1, false),
            af("ū", 1, false), af("o", 1, false),
            af("s", 0, false), af("š", 0, false),
        )
    }
}

/**
 * Latvian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [LatvianStemFilter], matching Apache Lucene's `LatvianAnalyzer`.
 */
public class LatvianAnalyzer(
    private val stopWords: Set<String> = LatvianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        LatvianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [LatvianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = LatvianStopWords
    }
}
