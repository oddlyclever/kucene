package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Persian stop words matching Apache Lucene's `PersianAnalyzer.getDefaultStopSet()`.
 */
public val PersianStopWords: Set<String> = setOf(
    "انان", "نداشته", "سراسر", "خياه", "ايشان", "وي", "تاكنون", "بيشتري", "دوم", "پس", "ناشي",
    "وگو", "يا", "داشتند", "سپس", "هنگام", "هرگز", "پنج", "نشان", "امسال", "ديگر", "گروهي",
    "شدند", "چطور", "ده", "و", "دو", "نخستين", "ولي", "چرا", "چه", "وسط", "ه", "كدام", "قابل",
    "يك", "رفت", "هفت", "همچنين", "در", "هزار", "بله", "بلي", "شايد", "اما", "شناسي",
    "گرفته", "دهد", "داشته", "دانست", "داشتن", "خواهيم", "ميليارد", "وقتيكه", "امد", "خواهد",
    "جز", "اورده", "شده", "بلكه", "خدمات", "شدن", "برخي", "نبود", "بسياري", "جلوگيري", "حق",
    "كردند", "نوعي", "بعري", "نكرده", "نظير", "نبايد", "بوده", "بودن", "داد", "اورد", "هست",
    "جايي", "شود", "دنبال", "داده", "بايد", "سابق", "هيچ", "همان", "انجا", "كمتر", "كجاست",
    "گردد", "كسي", "تر", "مردم", "تان", "دادن", "بودند", "سري", "جدا", "ندارند", "مگر",
    "يكديگر", "دارد", "دهند", "بنابراين", "هنگامي", "سمت", "جا", "انچه", "خود", "دادند", "زياد",
    "دارند", "اثر", "بدون", "بهترين", "بيشتر", "البته", "به", "براساس", "بيرون", "كرد", "بعضي",
    "گرفت", "توي", "اي", "ميليون", "او", "جريان", "تول", "بر", "مانند", "برابر", "باشيم",
    "مدتي", "گويند", "اكنون", "تا", "تنها", "جديد", "چند", "بي", "نشده", "كردن", "كردم", "گويد",
    "كرده", "كنيم", "نمي", "نزد", "روي", "قصد", "فقط", "بالاي", "ديگران", "اين", "ديروز",
    "توسط", "سوم", "ايم", "دانند", "سوي", "استفاده", "شما", "كنار", "داريم", "ساخته", "طور",
    "امده", "رفته", "نخست", "بيست", "نزديك", "طي", "كنيد", "از", "انها", "تمامي", "داشت",
    "يكي", "طريق", "اش", "چيست", "روب", "نمايد", "گفت", "چندين", "چيزي", "تواند", "ام", "ايا",
    "با", "ان", "ايد", "ترين", "اينكه", "ديگري", "راه", "هايي", "بروز", "همچنان", "پاعين",
    "كس", "حدود", "مختلف", "مقابل", "چيز", "گيرد", "ندارد", "ضد", "همچون", "سازي", "شان",
    "مورد", "باره", "مرسي", "خويش", "برخوردار", "چون", "خارج", "شش", "هنوز", "تحت", "ضمن",
    "هستيم", "گفته", "فكر", "بسيار", "پيش", "براي", "روزهاي", "انكه", "نخواهد", "بالا", "كل",
    "وقتي", "كي", "چنين", "كه", "گيري", "نيست", "است", "كجا", "كند", "نيز", "يابد", "بندي",
    "حتي", "توانند", "عقب", "خواست", "كنند", "بين", "تمام", "همه", "ما", "باشند", "مثل", "شد",
    "اري", "باشد", "اره", "طبق", "بعد", "اگر", "صورت", "غير", "جاي", "بيش", "ريزي", "اند",
    "زيرا", "چگونه", "بار", "لطفا", "مي", "درباره", "من", "ديده", "همين", "گذاري", "برداري",
    "علت", "گذاشته", "هم", "فوق", "نه", "ها", "شوند", "اباد", "همواره", "هر", "اول", "خواهند",
    "چهار", "نام", "امروز", "مان", "هاي", "قبل", "كنم", "سعي", "تازه", "را", "هستند", "زير",
    "جلوي", "عنوان", "بود",
)

/**
 * Normalizes Persian text matching Apache Lucene's `PersianNormalizationFilter`: folds Farsi
 * yeh / yeh barree to Arabic yeh (`ي`), keheh to Arabic kaf (`ك`), heh+hamza / heh goal to
 * heh (`ه`), and strips U+0654 hamza above.
 */
public object PersianNormalizationFilter : TokenFilter {
    private const val YEH = '\u064A'
    private const val FARSI_YEH = '\u06CC'
    private const val YEH_BARREE = '\u06D2'
    private const val KEHEH = '\u06A9'
    private const val KAF = '\u0643'
    private const val HAMZA_ABOVE = '\u0654'
    private const val HEH_YEH = '\u06C0'
    private const val HEH_GOAL = '\u06C1'
    private const val HEH = '\u0647'

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalize(token.term)
        if (normalized === token.term) token else token.copy(term = normalized)
    }

    internal fun normalize(word: String): String {
        val len = word.length
        var out: StringBuilder? = null
        for (i in 0 until len) {
            when (val ch = word[i]) {
                FARSI_YEH, YEH_BARREE -> {
                    val sb = out ?: StringBuilder(len).also {
                        it.append(word, 0, i)
                        out = it
                    }
                    sb.append(YEH)
                }
                KEHEH -> {
                    val sb = out ?: StringBuilder(len).also {
                        it.append(word, 0, i)
                        out = it
                    }
                    sb.append(KAF)
                }
                HEH_YEH, HEH_GOAL -> {
                    val sb = out ?: StringBuilder(len).also {
                        it.append(word, 0, i)
                        out = it
                    }
                    sb.append(HEH)
                }
                HAMZA_ABOVE -> {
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
 * Light stemmer filter for Persian matching Apache Lucene's `PersianStemFilter`.
 */
public class PersianStemFilter(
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
        var len = word.length
        for (suffix in SUFFIXES) {
            if (len >= suffix.length + 2 && endsWith(word, len, suffix)) {
                len -= suffix.length
            }
        }
        return if (len == word.length) word else word.substring(0, len)
    }

    private fun endsWith(s: String, len: Int, suffix: String): Boolean {
        val sl = suffix.length
        if (len < sl) return false
        val off = len - sl
        for (i in 0 until sl) {
            if (s[off + i] != suffix[i]) return false
        }
        return true
    }

    private companion object {
        const val ALEF = '\u0627'
        const val TEH = '\u062A'
        const val REH = '\u0631'
        const val NOON = '\u0646'
        const val HEH = '\u0647'
        const val YEH = '\u064A'
        const val ZWNJ = '\u200C'

        val SUFFIXES = arrayOf(
            "$ALEF$TEH",
            "$ALEF$NOON",
            "$TEH$REH$YEH$NOON",
            "$TEH$REH",
            "$YEH$YEH",
            "$YEH",
            "$HEH$ALEF",
            "$ZWNJ",
        )
    }
}

/**
 * Character filter replacing zero-width non-joiner (`U+200C`) characters with ordinary spaces while
 * preserving 1-to-1 character offsets, matching Apache Lucene's `PersianCharFilter`.
 *
 * Lucene's `java.io.Reader` `read(char[], int, int)` streaming API is intentionally omitted because
 * Kucene filters [String] inputs via [filter] (RAD-0002).
 */
public object PersianCharFilter : CharFilter {
    override fun filter(input: String): FilteredText =
        if ('\u200C' in input) FilteredText(input.replace('\u200C', ' ')) else FilteredText(input)
}

/**
 * Persian [Analyzer]: runs [PersianCharFilter] before [Uax29StandardTokenizer], then applies
 * [LowerCaseFilter] -> [DecimalDigitFilter] -> [ArabicNormalizationFilter] ->
 * [PersianNormalizationFilter] -> [StopFilter] -> [PersianStemFilter], matching Apache Lucene's
 * `PersianAnalyzer`.
 */
public class PersianAnalyzer(
    private val stopWords: Set<String> = PersianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val postFilters = listOf(
        LowerCaseFilter,
        DecimalDigitFilter,
        ArabicNormalizationFilter,
        PersianNormalizationFilter,
        StopFilter(stopWords),
        PersianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> {
        val prefiltered = PersianCharFilter.filter(text).text
        var tokens = Uax29StandardTokenizer.tokenize(fieldName, prefiltered)
        for (filter in postFilters) {
            tokens = filter.filter(tokens)
        }
        return tokens
    }

    public companion object {
        /** Returns the default stopword set for [PersianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = PersianStopWords
    }
}
