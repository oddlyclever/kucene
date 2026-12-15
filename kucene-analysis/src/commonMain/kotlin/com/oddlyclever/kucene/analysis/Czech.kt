package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Czech stop words matching Apache Lucene's `CzechAnalyzer.getDefaultStopSet()`.
 */
public val CzechStopWords: Set<String> = setOf(
    "a", "s", "k", "o", "i", "u", "v", "z", "dnes", "cz", "tímto", "budeš", "budem", "byli",
    "jseš", "můj", "svým", "ta", "tomto", "tohle", "tuto", "tyto", "jej", "zda", "proč", "máte",
    "tato", "kam", "tohoto", "kdo", "kteří", "mi", "nám", "tom", "tomuto", "mít", "nic", "proto",
    "kterou", "byla", "toho", "protože", "asi", "ho", "naši", "napište", "re", "což", "tím",
    "takže", "svých", "její", "svými", "jste", "aj", "tu", "tedy", "teto", "bylo", "kde", "ke",
    "pravé", "ji", "nad", "nejsou", "či", "pod", "téma", "mezi", "přes", "ty", "pak", "vám",
    "ani", "když", "však", "neg", "jsem", "tento", "článku", "články", "aby", "jsme", "před",
    "pta", "jejich", "byl", "ještě", "až", "bez", "také", "pouze", "první", "vaše", "která",
    "nás", "nový", "tipy", "pokud", "může", "strana", "jeho", "své", "jiné", "zprávy", "nové",
    "není", "vás", "jen", "podle", "zde", "už", "být", "více", "bude", "již", "než", "který",
    "by", "které", "co", "nebo", "ten", "tak", "má", "při", "od", "po", "jsou", "jak", "další",
    "ale", "si", "se", "ve", "to", "jako", "za", "zpět", "ze", "do", "pro", "je", "na", "atd",
    "atp", "jakmile", "přičemž", "já", "on", "ona", "ono", "oni", "ony", "my", "vy", "jí", "ji",
    "mě", "mne", "jemu", "tomu", "těm", "těmu", "němu", "němuž", "jehož", "jíž", "jelikož",
    "jež", "jakož", "načež",
)

/**
 * Light stemmer filter for Czech matching Apache Lucene's `CzechStemFilter`.
 */
public class CzechStemFilter(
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
        var len = removeCase(s, s.size)
        len = removePossessives(s, len)
        if (len > 0) {
            len = normalize(s, len)
        }
        return s.concatToString(0, len)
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

    private fun removeCase(s: CharArray, len: Int): Int {
        if (len > 7 && endsWith(s, len, "atech")) return len - 5
        if (len > 6 && (endsWith(s, len, "ětem") || endsWith(s, len, "etem") || endsWith(s, len, "atům"))) {
            return len - 4
        }
        if (len > 5 && (
                endsWith(s, len, "ech") ||
                    endsWith(s, len, "ich") ||
                    endsWith(s, len, "ích") ||
                    endsWith(s, len, "ého") ||
                    endsWith(s, len, "ěmi") ||
                    endsWith(s, len, "emi") ||
                    endsWith(s, len, "ému") ||
                    endsWith(s, len, "ěte") ||
                    endsWith(s, len, "ete") ||
                    endsWith(s, len, "ěti") ||
                    endsWith(s, len, "eti") ||
                    endsWith(s, len, "ího") ||
                    endsWith(s, len, "iho") ||
                    endsWith(s, len, "ími") ||
                    endsWith(s, len, "ímu") ||
                    endsWith(s, len, "imu") ||
                    endsWith(s, len, "ách") ||
                    endsWith(s, len, "ata") ||
                    endsWith(s, len, "aty") ||
                    endsWith(s, len, "ých") ||
                    endsWith(s, len, "ama") ||
                    endsWith(s, len, "ami") ||
                    endsWith(s, len, "ové") ||
                    endsWith(s, len, "ovi") ||
                    endsWith(s, len, "ými")
                )
        ) {
            return len - 3
        }
        if (len > 4 && (
                endsWith(s, len, "em") ||
                    endsWith(s, len, "es") ||
                    endsWith(s, len, "ém") ||
                    endsWith(s, len, "ím") ||
                    endsWith(s, len, "ům") ||
                    endsWith(s, len, "at") ||
                    endsWith(s, len, "ám") ||
                    endsWith(s, len, "os") ||
                    endsWith(s, len, "us") ||
                    endsWith(s, len, "ým") ||
                    endsWith(s, len, "mi") ||
                    endsWith(s, len, "ou")
                )
        ) {
            return len - 2
        }
        if (len > 3) {
            when (s[len - 1]) {
                'a', 'e', 'i', 'o', 'u', 'ů', 'y', 'á', 'é', 'í', 'ý', 'ě' -> return len - 1
            }
        }
        return len
    }

    private fun removePossessives(s: CharArray, len: Int): Int {
        if (len > 5 && (endsWith(s, len, "ov") || endsWith(s, len, "in") || endsWith(s, len, "ův"))) {
            return len - 2
        }
        return len
    }

    private fun normalize(s: CharArray, len: Int): Int {
        if (endsWith(s, len, "čt")) {
            s[len - 2] = 'c'
            s[len - 1] = 'k'
            return len
        }
        if (endsWith(s, len, "št")) {
            s[len - 2] = 's'
            s[len - 1] = 'k'
            return len
        }
        when (s[len - 1]) {
            'c', 'č' -> {
                s[len - 1] = 'k'
                return len
            }
            'z', 'ž' -> {
                s[len - 1] = 'h'
                return len
            }
        }
        if (len > 1 && s[len - 2] == 'e') {
            s[len - 2] = s[len - 1]
            return len - 1
        }
        if (len > 2 && s[len - 2] == 'ů') {
            s[len - 2] = 'o'
            return len
        }
        return len
    }
}

/**
 * Czech [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [CzechStemFilter], matching Apache Lucene's `CzechAnalyzer`.
 */
public class CzechAnalyzer(
    private val stopWords: Set<String> = CzechStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        CzechStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [CzechAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = CzechStopWords
    }
}
