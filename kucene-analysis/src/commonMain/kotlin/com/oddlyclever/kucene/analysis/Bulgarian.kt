package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Bulgarian stop words matching Apache Lucene's `BulgarianAnalyzer.getDefaultStopSet()`.
 */
public val BulgarianStopWords: Set<String> = setOf(
    "а", "аз", "ако", "ала", "бе", "без", "беше", "би", "бил", "била", "били", "било", "близо",
    "бъдат", "бъде", "бяха", "в", "вас", "ваш", "ваша", "вероятно", "вече", "взема", "ви",
    "вие", "винаги", "все", "всеки", "всички", "всичко", "всяка", "във", "въпреки", "върху", "г",
    "ги", "главно", "го", "д", "да", "дали", "до", "докато", "докога", "дори", "досега", "доста",
    "е", "едва", "един", "ето", "за", "зад", "заедно", "заради", "засега", "затова", "защо",
    "защото", "и", "из", "или", "им", "има", "имат", "иска", "й", "каза", "как", "каква",
    "какво", "както", "какъв", "като", "кога", "когато", "което", "които", "кой", "който",
    "колко", "която", "къде", "където", "към", "ли", "м", "ме", "между", "мен", "ми",
    "мнозина", "мога", "могат", "може", "моля", "момента", "му", "н", "на", "над", "назад",
    "най", "направи", "напред", "например", "нас", "не", "него", "нея", "ни", "ние", "никой",
    "нито", "но", "някои", "някой", "няма", "обаче", "около", "освен", "особено", "от", "отгоре",
    "отново", "още", "пак", "по", "повече", "повечето", "под", "поне", "поради", "после",
    "почти", "прави", "пред", "преди", "през", "при", "пък", "първо", "с", "са", "само", "се",
    "сега", "си", "скоро", "след", "сме", "според", "сред", "срещу", "сте", "съм", "със",
    "също", "т", "тази", "така", "такива", "такъв", "там", "твой", "те", "тези", "ти", "тн",
    "то", "това", "тогава", "този", "той", "толкова", "точно", "трябва", "тук", "тъй", "тя",
    "тях", "у", "харесва", "ч", "че", "често", "чрез", "ще", "щом", "я",
)

/**
 * Light stemmer filter for Bulgarian matching Apache Lucene's `BulgarianStemFilter`.
 */
public class BulgarianStemFilter(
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
        if (word.length < 4) return word
        val s = word.toCharArray()
        var len = s.size
        if (len > 5 && endsWith(s, len, "ища")) {
            return s.concatToString(0, len - 3)
        }
        len = removeArticle(s, len)
        len = removePlural(s, len)
        if (len > 3) {
            if (endsWith(s, len, "я")) len--
            if (endsWith(s, len, "а") || endsWith(s, len, "о") || endsWith(s, len, "е")) len--
        }
        if (len > 4 && endsWith(s, len, "ен")) {
            s[len - 2] = 'н'
            len--
        }
        if (len > 5 && s[len - 2] == 'ъ') {
            s[len - 2] = s[len - 1]
            len--
        }
        return s.concatToString(0, len)
    }

    private fun removeArticle(s: CharArray, len: Int): Int {
        if (len > 6 && endsWith(s, len, "ият")) return len - 3
        if (len > 5) {
            if (endsWith(s, len, "ът") ||
                endsWith(s, len, "то") ||
                endsWith(s, len, "те") ||
                endsWith(s, len, "та") ||
                endsWith(s, len, "ия")
            ) {
                return len - 2
            }
        }
        if (len > 4 && endsWith(s, len, "ят")) return len - 2
        return len
    }

    private fun removePlural(s: CharArray, len: Int): Int {
        if (len > 6) {
            if (endsWith(s, len, "овци")) return len - 3
            if (endsWith(s, len, "ове")) return len - 3
            if (endsWith(s, len, "еве")) {
                s[len - 3] = 'й'
                return len - 2
            }
        }
        if (len > 5) {
            if (endsWith(s, len, "ища")) return len - 3
            if (endsWith(s, len, "та")) return len - 2
            if (endsWith(s, len, "ци")) {
                s[len - 2] = 'к'
                return len - 1
            }
            if (endsWith(s, len, "зи")) {
                s[len - 2] = 'г'
                return len - 1
            }
            if (s[len - 3] == 'е' && s[len - 1] == 'и') {
                s[len - 3] = 'я'
                return len - 1
            }
        }
        if (len > 4) {
            if (endsWith(s, len, "си")) {
                s[len - 2] = 'х'
                return len - 1
            }
            if (endsWith(s, len, "и")) return len - 1
        }
        return len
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
}

/**
 * Bulgarian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [BulgarianStemFilter], matching Apache Lucene's `BulgarianAnalyzer`.
 *
 * Note: Lucene's `createComponents(String)` lifecycle hook is omitted because Kucene's analysis
 * pipeline is list-based ([tokenize]).
 */
public class BulgarianAnalyzer(
    private val stopWords: Set<String> = BulgarianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        BulgarianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [BulgarianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = BulgarianStopWords
    }
}
