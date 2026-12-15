package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Bengali stop words matching Apache Lucene's `BengaliAnalyzer.getDefaultStopSet()`.
 */
public val BengaliStopWords: Set<String> = setOf(
    "এই", "ও", "থেকে", "করে", "এ", "না", "ওই", "এক্", "নিয়ে", "করা", "বলেন", "সঙ্গে", "যে", "এব",
    "তা", "আর", "কোনো", "বলে", "সেই", "দিন", "হয়", "কি", "দু", "পরে", "সব", "দেওয়া", "মধ্যে", "এর",
    "সি", "শুরু", "কাজ", "কিছু", "কাছে", "সে", "তবে", "বা", "বন", "আগে", "জ্নজন", "পি", "পর", "তো",
    "ছিল", "এখন", "আমরা", "প্রায়", "দুই", "আমাদের", "তাই", "অন্য", "গিয়ে", "প্রযন্ত", "মনে", "নতুন",
    "মতো", "কেখা", "প্রথম", "আজ", "টি", "ধামার", "অনেক", "বিভিন্ন", "র", "হাজার", "জানা", "নয়",
    "অবশ্য", "বেশি", "এস", "করে", "কে", "হতে", "বি", "কয়েক", "সহ", "বেশ", "এমন", "এমনি", "কেন",
    "কেউ", "নেওয়া", "চেষ্টা", "লক্ষ", "বলা", "কারণ", "আছে", "শুধু", "তখন", "যা", "এসে", "চার",
    "ছিল", "যদি", "আবার", "কোটি", "উত্তর", "সামনে", "উপর", "বক্তব্য", "এত", "প্রাথমিক", "উপরে",
    "আছে", "প্রতি", "কাজে", "যখন", "খুব", "বহু", "গেল", "পেয়্র্", "চালু", "ই", "নাগাদ", "থাকা",
    "পাচ", "যাওয়া", "রকম", "সাধারণ", "কমনে",
)

/**
 * Normalizes Bengali spelling variations matching Apache Lucene's `BengaliNormalizationFilter`:
 * deletes chandrabindu, shortens long vowel signs, normalizes khio, nga -> anusvara, ja-phala,
 * ba-phalaa, visarga, sibilants, na, ra, and khanda-ta.
 */
public object BengaliNormalizationFilter : TokenFilter {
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
                '\u0981' -> {
                    len = deleteChar(s, i, len)
                    i--
                }
                '\u09C0' -> s[i] = '\u09BF'
                '\u09C2' -> s[i] = '\u09C1'
                '\u0995' -> {
                    if (i + 2 < len && s[i + 1] == '\u09CD' && s[i + 2] == '\u09BF') {
                        if (i == 0) {
                            s[i] = '\u0996'
                            len = deleteChar(s, i + 2, len)
                            len = deleteChar(s, i + 1, len)
                        } else {
                            s[i + 1] = '\u0996'
                            len = deleteChar(s, i + 2, len)
                        }
                    }
                }
                '\u0999' -> s[i] = '\u0982'
                '\u09AF' -> {
                    if (i - 2 == 0 && s[i - 1] == '\u09CD') {
                        s[i - 1] = '\u09C7'
                        if (i + 1 < len && s[i + 1] == '\u09BE') {
                            len = deleteChar(s, i + 1, len)
                        }
                        len = deleteChar(s, i, len)
                        i--
                    } else if (i - 1 >= 0 && s[i - 1] == '\u09CD') {
                        len = deleteChar(s, i, len)
                        len = deleteChar(s, i - 1, len)
                        i -= 2
                    }
                }
                '\u09AC' -> {
                    if ((i >= 1 && s[i - 1] == '\u09CD') && i != 0) {
                        when {
                            i - 2 == 0 -> {
                                len = deleteChar(s, i, len)
                                len = deleteChar(s, i - 1, len)
                                i -= 2
                            }
                            i - 5 >= 0 && s[i - 3] == '\u09CD' -> {
                                len = deleteChar(s, i, len)
                                len = deleteChar(s, i - 1, len)
                                i -= 2
                            }
                            i - 2 >= 0 -> {
                                s[i - 1] = s[i - 2]
                                len = deleteChar(s, i, len)
                                i--
                            }
                        }
                    }
                }
                '\u0983' -> {
                    if (i == len - 1) {
                        if (len <= 3) {
                            s[i] = '\u09B9'
                        } else {
                            len = deleteChar(s, i, len)
                        }
                    } else {
                        s[i] = s[i + 1]
                    }
                }
                '\u09B6', '\u09B7' -> s[i] = '\u09B8'
                '\u09A3' -> s[i] = '\u09A8'
                '\u09DC', '\u09DD' -> s[i] = '\u09B0'
                '\u09CE' -> s[i] = '\u09A4'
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
 * Light stemmer filter for Bengali matching Apache Lucene's `BengaliStemFilter`.
 */
public class BengaliStemFilter(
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
        if (len > 9 && (
                word.endsWith("িয়াছিলাম") ||
                    word.endsWith("িতেছিলাম") ||
                    word.endsWith("িতেছিলেন") ||
                    word.endsWith("ইতেছিলেন") ||
                    word.endsWith("িয়াছিলেন") ||
                    word.endsWith("ইয়াছিলেন")
                )
        ) {
            return word.substring(0, len - 8)
        }
        if (len > 8 && (
                word.endsWith("িতেছিলি") ||
                    word.endsWith("িতেছিলে") ||
                    word.endsWith("িয়াছিলা") ||
                    word.endsWith("িয়াছিলে") ||
                    word.endsWith("িতেছিলা") ||
                    word.endsWith("িয়াছিলি") ||
                    word.endsWith("য়েদেরকে")
                )
        ) {
            return word.substring(0, len - 7)
        }
        if (len > 7 && (
                word.endsWith("িতেছিস") ||
                    word.endsWith("িতেছেন") ||
                    word.endsWith("িয়াছিস") ||
                    word.endsWith("িয়াছেন") ||
                    word.endsWith("েছিলাম") ||
                    word.endsWith("েছিলেন") ||
                    word.endsWith("েদেরকে")
                )
        ) {
            return word.substring(0, len - 6)
        }
        if (len > 6 && (
                word.endsWith("িতেছি") ||
                    word.endsWith("িতেছা") ||
                    word.endsWith("িতেছে") ||
                    word.endsWith("ছিলাম") ||
                    word.endsWith("ছিলেন") ||
                    word.endsWith("িয়াছি") ||
                    word.endsWith("িয়াছা") ||
                    word.endsWith("িয়াছে") ||
                    word.endsWith("েছিলে") ||
                    word.endsWith("েছিলা") ||
                    word.endsWith("য়েদের") ||
                    word.endsWith("দেরকে")
                )
        ) {
            return word.substring(0, len - 5)
        }
        if (len > 5 && (
                word.endsWith("িলাম") ||
                    word.endsWith("িলেন") ||
                    word.endsWith("িতাম") ||
                    word.endsWith("িতেন") ||
                    word.endsWith("িবেন") ||
                    word.endsWith("ছিলি") ||
                    word.endsWith("ছিলে") ||
                    word.endsWith("ছিলা") ||
                    word.endsWith("তেছে") ||
                    word.endsWith("িতেছ") ||
                    word.endsWith("খানা") ||
                    word.endsWith("খানি") ||
                    word.endsWith("গুলো") ||
                    word.endsWith("গুলি") ||
                    word.endsWith("য়েরা") ||
                    word.endsWith("েদের")
                )
        ) {
            return word.substring(0, len - 4)
        }
        if (len > 4 && (
                word.endsWith("লাম") ||
                    word.endsWith("িলি") ||
                    word.endsWith("ইলি") ||
                    word.endsWith("িলে") ||
                    word.endsWith("ইলে") ||
                    word.endsWith("লেন") ||
                    word.endsWith("িলা") ||
                    word.endsWith("ইলা") ||
                    word.endsWith("তাম") ||
                    word.endsWith("িতি") ||
                    word.endsWith("ইতি") ||
                    word.endsWith("িতে") ||
                    word.endsWith("ইতে") ||
                    word.endsWith("তেন") ||
                    word.endsWith("িতা") ||
                    word.endsWith("িবা") ||
                    word.endsWith("ইবা") ||
                    word.endsWith("িবি") ||
                    word.endsWith("ইবি") ||
                    word.endsWith("বেন") ||
                    word.endsWith("িবে") ||
                    word.endsWith("ইবে") ||
                    word.endsWith("ছেন") ||
                    word.endsWith("য়োন") ||
                    word.endsWith("য়ের") ||
                    word.endsWith("েরা") ||
                    word.endsWith("দের")
                )
        ) {
            return word.substring(0, len - 3)
        }
        if (len > 3 && (
                word.endsWith("িস") ||
                    word.endsWith("েন") ||
                    word.endsWith("লি") ||
                    word.endsWith("লে") ||
                    word.endsWith("লা") ||
                    word.endsWith("তি") ||
                    word.endsWith("তে") ||
                    word.endsWith("তা") ||
                    word.endsWith("বি") ||
                    word.endsWith("বে") ||
                    word.endsWith("বা") ||
                    word.endsWith("ছি") ||
                    word.endsWith("ছা") ||
                    word.endsWith("ছে") ||
                    word.endsWith("ুন") ||
                    word.endsWith("ুক") ||
                    word.endsWith("টা") ||
                    word.endsWith("টি") ||
                    word.endsWith("নি") ||
                    word.endsWith("ের") ||
                    word.endsWith("তে") ||
                    word.endsWith("রা") ||
                    word.endsWith("কে")
                )
        ) {
            return word.substring(0, len - 2)
        }
        if (len > 2 && (
                word.endsWith("ি") ||
                    word.endsWith("ী") ||
                    word.endsWith("া") ||
                    word.endsWith("ো") ||
                    word.endsWith("ে") ||
                    word.endsWith("ব") ||
                    word.endsWith("ত")
                )
        ) {
            return word.substring(0, len - 1)
        }
        return word
    }
}

/**
 * Bengali [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [DecimalDigitFilter] ->
 * [IndicNormalizationFilter] -> [BengaliNormalizationFilter] -> [StopFilter] ->
 * [BengaliStemFilter], matching Apache Lucene's `BengaliAnalyzer` (checking stem exclusions after
 * digit folding and before Indic/Bengali normalization).
 */
public class BengaliAnalyzer(
    private val stopWords: Set<String> = BengaliStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val stemmer = BengaliStemFilter()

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
        tokens = BengaliNormalizationFilter.filter(tokens)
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
        /** Returns the default stopword set for [BengaliAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = BengaliStopWords
    }
}
