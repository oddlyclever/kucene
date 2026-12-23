package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Hindi stop words matching Apache Lucene's `HindiAnalyzer.getDefaultStopSet()`.
 */
public val HindiStopWords: Set<String> = setOf(
    "अंदर", "अत", "अपना", "अपनी", "अपने", "अभी", "आदि", "आप", "इत्यादि", "इन", "इनका",
    "इन्हीं", "इन्हें", "इन्हों", "इस", "इसका", "इसकी", "इसके", "इसमें", "इसी", "इसे", "उन",
    "उनका", "उनकी", "उनके", "उनको", "उन्हीं", "उन्हें", "उन्हों", "उस", "उसके", "उसी", "उसे",
    "एक", "एवं", "एस", "ऐसे", "और", "कई", "कर", "करता", "करते", "करना", "करने", "करें",
    "कहते", "कहा", "का", "काफ़ी", "कि", "कितना", "किन्हें", "किन्हों", "किया", "किर", "किस",
    "किसी", "किसे", "की", "कुछ", "कुल", "के", "को", "कोई", "कौन", "कौनसा", "गया", "घर",
    "जब", "जहाँ", "जा", "जितना", "जिन", "जिन्हें", "जिन्हों", "जिस", "जिसे", "जीधर", "जैसा",
    "जैसे", "जो", "तक", "तब", "तरह", "तिन", "तिन्हें", "तिन्हों", "तिस", "तिसे", "तो", "था",
    "थी", "थे", "दबारा", "दिया", "दुसरा", "दूसरे", "दो", "द्वारा", "न", "नहीं", "ना",
    "निहायत", "नीचे", "ने", "पर", "पहले", "पूरा", "पे", "फिर", "बनी", "बही", "बहुत", "बाद",
    "बाला", "बिलकुल", "भी", "भीतर", "मगर", "मानो", "मे", "में", "यदि", "यह", "यहाँ", "यही",
    "या", "यिह", "ये", "रखें", "रहा", "रहे", "ऱ्वासा", "लिए", "लिये", "लेकिन", "व", "वर्ग",
    "वह", "वहाँ", "वहीं", "वाले", "वुह", "वे", "वग़ैरह", "संग", "सकता", "सकते", "सबसे",
    "सभी", "साथ", "साबुत", "साभ", "सारा", "से", "सो", "ही", "हुआ", "हुई", "हुए", "है",
    "हैं", "हो", "होता", "होती", "होते", "होना", "होने", "अपनि", "जेसे", "होति", "सभि",
    "तिंहों", "इंहों", "दवारा", "इसि", "किंहें", "थि", "उंहों", "ओर", "जिंहें", "वहिं",
    "अभि", "बनि", "हि", "उंहिं", "उंहें", "हें", "वगेरह", "एसे", "रवासा", "कोन", "निचे",
    "काफि", "उसि", "पुरा", "भितर", "हे", "बहि", "वहां", "कोइ", "यहां", "जिंहों", "तिंहें",
    "किसि", "कइ", "यहि", "इंहिं", "जिधर", "इंहें", "अदि", "इतयादि", "हुइ", "कोनसा",
    "इसकि", "दुसरे", "जहां", "अप", "किंहों", "उनकि", "भि", "वरग", "हुअ", "जेसा", "नहिं",
)

/**
 * Normalizes Devanagari Hindi spelling variations matching Apache Lucene's
 * `HindiNormalizationFilter`: folds nukta letters, long/short vowels, chandrabindu and NA+halant
 * to anusvara, and deletes standalone nuktas, virama, ZWJ, and ZWNJ.
 */
public object HindiNormalizationFilter : TokenFilter {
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
                '\u0928' -> {
                    if (i + 1 < len && s[i + 1] == '\u094D') {
                        s[i] = '\u0902'
                        len = deleteChar(s, i + 1, len)
                    }
                }
                '\u0901' -> s[i] = '\u0902'
                '\u093C', '\u200D', '\u200C', '\u094D' -> {
                    len = deleteChar(s, i, len)
                    i--
                }
                '\u0929' -> s[i] = '\u0928'
                '\u0931' -> s[i] = '\u0930'
                '\u0934' -> s[i] = '\u0933'
                '\u0958' -> s[i] = '\u0915'
                '\u0959' -> s[i] = '\u0916'
                '\u095A' -> s[i] = '\u0917'
                '\u095B' -> s[i] = '\u091C'
                '\u095C' -> s[i] = '\u0921'
                '\u095D' -> s[i] = '\u0922'
                '\u095E' -> s[i] = '\u092B'
                '\u095F' -> s[i] = '\u092F'
                '\u0945', '\u0946' -> s[i] = '\u0947'
                '\u0949', '\u094A' -> s[i] = '\u094B'
                '\u090D', '\u090E' -> s[i] = '\u090F'
                '\u0911', '\u0912' -> s[i] = '\u0913'
                '\u0972' -> s[i] = '\u0905'
                '\u0906' -> s[i] = '\u0905'
                '\u0908' -> s[i] = '\u0907'
                '\u090A' -> s[i] = '\u0909'
                '\u0960' -> s[i] = '\u090B'
                '\u0961' -> s[i] = '\u090C'
                '\u0910' -> s[i] = '\u090F'
                '\u0914' -> s[i] = '\u0913'
                '\u0940' -> s[i] = '\u093F'
                '\u0942' -> s[i] = '\u0941'
                '\u0944' -> s[i] = '\u0943'
                '\u0963' -> s[i] = '\u0962'
                '\u0948' -> s[i] = '\u0947'
                '\u094C' -> s[i] = '\u094B'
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
 * Light stemmer filter for Hindi matching Apache Lucene's `HindiStemFilter`.
 */
public class HindiStemFilter(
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
        if (len > 6 && (
                word.endsWith("ाएंगी") ||
                    word.endsWith("ाएंगे") ||
                    word.endsWith("ाऊंगी") ||
                    word.endsWith("ाऊंगा") ||
                    word.endsWith("ाइयाँ") ||
                    word.endsWith("ाइयों") ||
                    word.endsWith("ाइयां")
                )
        ) {
            return word.substring(0, len - 5)
        }
        if (len > 5 && (
                word.endsWith("ाएगी") ||
                    word.endsWith("ाएगा") ||
                    word.endsWith("ाओगी") ||
                    word.endsWith("ाओगे") ||
                    word.endsWith("एंगी") ||
                    word.endsWith("ेंगी") ||
                    word.endsWith("एंगे") ||
                    word.endsWith("ेंगे") ||
                    word.endsWith("ूंगी") ||
                    word.endsWith("ूंगा") ||
                    word.endsWith("ातीं") ||
                    word.endsWith("नाओं") ||
                    word.endsWith("नाएं") ||
                    word.endsWith("ताओं") ||
                    word.endsWith("ताएं") ||
                    word.endsWith("ियाँ") ||
                    word.endsWith("ियों") ||
                    word.endsWith("ियां")
                )
        ) {
            return word.substring(0, len - 4)
        }
        if (len > 4 && (
                word.endsWith("ाकर") ||
                    word.endsWith("ाइए") ||
                    word.endsWith("ाईं") ||
                    word.endsWith("ाया") ||
                    word.endsWith("ेगी") ||
                    word.endsWith("ेगा") ||
                    word.endsWith("ोगी") ||
                    word.endsWith("ोगे") ||
                    word.endsWith("ाने") ||
                    word.endsWith("ाना") ||
                    word.endsWith("ाते") ||
                    word.endsWith("ाती") ||
                    word.endsWith("ाता") ||
                    word.endsWith("तीं") ||
                    word.endsWith("ाओं") ||
                    word.endsWith("ाएं") ||
                    word.endsWith("ुओं") ||
                    word.endsWith("ुएं") ||
                    word.endsWith("ुआं")
                )
        ) {
            return word.substring(0, len - 3)
        }
        if (len > 3 && (
                word.endsWith("कर") ||
                    word.endsWith("ाओ") ||
                    word.endsWith("िए") ||
                    word.endsWith("ाई") ||
                    word.endsWith("ाए") ||
                    word.endsWith("ने") ||
                    word.endsWith("नी") ||
                    word.endsWith("ना") ||
                    word.endsWith("ते") ||
                    word.endsWith("ीं") ||
                    word.endsWith("ती") ||
                    word.endsWith("ता") ||
                    word.endsWith("ाँ") ||
                    word.endsWith("ां") ||
                    word.endsWith("ों") ||
                    word.endsWith("ें")
                )
        ) {
            return word.substring(0, len - 2)
        }
        if (len > 2 && (
                word.endsWith("ो") ||
                    word.endsWith("े") ||
                    word.endsWith("ू") ||
                    word.endsWith("ु") ||
                    word.endsWith("ी") ||
                    word.endsWith("ि") ||
                    word.endsWith("ा")
                )
        ) {
            return word.substring(0, len - 1)
        }
        return word
    }
}

/**
 * Hindi [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [DecimalDigitFilter] ->
 * [IndicNormalizationFilter] -> [HindiNormalizationFilter] -> [StopFilter] -> [HindiStemFilter],
 * matching Apache Lucene's `HindiAnalyzer` (checking stem exclusions after digit folding and before
 * Indic/Hindi normalization).
 */
public class HindiAnalyzer(
    private val stopWords: Set<String> = HindiStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val stemmer = HindiStemFilter()

    override fun tokenize(fieldName: String, text: String): List<Token> {
        var tokens = Uax29StandardTokenizer.tokenize(fieldName, text)
        tokens = LowerCaseFilter.filter(tokens)
        tokens = DecimalDigitFilter.filter(tokens)
        val excluded = if (stemExclusions.isEmpty()) {
            null
        } else {
            BooleanArray(tokens.size) { tokens[it].term in stemExclusions }
        }
        tokens = IndicNormalizationFilter.filter(tokens)
        tokens = HindiNormalizationFilter.filter(tokens)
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
        /** Returns the default stopword set for [HindiAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = HindiStopWords
    }
}
