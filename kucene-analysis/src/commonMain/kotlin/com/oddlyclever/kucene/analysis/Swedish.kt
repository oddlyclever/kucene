package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Swedish stop words matching Apache Lucene's `SwedishAnalyzer.getDefaultStopSet()`.
 */
public val SwedishStopWords: Set<String> = setOf(
    "och", "det", "att", "i", "en", "jag", "hon", "som", "han", "på", "den", "med", "var", "sig",
    "för", "så", "till", "är", "men", "ett", "om", "hade", "de", "av", "icke", "mig", "du",
    "henne", "då", "sin", "nu", "har", "inte", "hans", "honom", "skulle", "hennes", "där", "min",
    "man", "ej", "vid", "kunde", "något", "från", "ut", "när", "efter", "upp", "vi", "dem", "vara",
    "vad", "över", "än", "dig", "kan", "sina", "här", "ha", "mot", "alla", "under", "någon",
    "eller", "allt", "mycket", "sedan", "ju", "denna", "själv", "detta", "åt", "utan", "varit",
    "hur", "ingen", "mitt", "ni", "bli", "blev", "oss", "din", "dessa", "några", "deras", "blir",
    "mina", "samma", "vilken", "er", "sådan", "vår", "blivit", "dess", "inom", "mellan", "sådant",
    "varför", "varje", "vilka", "ditt", "vem", "vilket", "sitt", "sådana", "vart", "dina", "vars",
    "vårt", "våra", "ert", "era", "vilkas",
)

internal class SwedishSnowballStemmer : SnowballProgram() {
    private var x = 0
    private var p1 = 0

    private fun markRegions(): Boolean {
        p1 = limit
        val v1 = cursor
        val c = cursor + 3
        if (c > limit) return false
        cursor = c
        x = cursor
        cursor = v1
        while (true) {
            val v2 = cursor
            if (inGrouping(G_V, 97, 246)) {
                cursor = v2
                break
            }
            cursor = v2
            if (cursor >= limit) return false
            cursor++
        }
        while (true) {
            if (outGrouping(G_V, 97, 246)) break
            if (cursor >= limit) return false
            cursor++
        }
        p1 = cursor
        if (p1 < x) p1 = x
        return true
    }

    private fun mainSuffix(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        ket = cursor
        val amongVar = findAmongB(A_0)
        if (amongVar == 0) {
            limitBackward = v2
            return false
        }
        bra = cursor
        limitBackward = v2
        when (amongVar) {
            1 -> sliceDel()
            2 -> {
                if (!inGroupingB(G_S_ENDING, 98, 121)) return false
                sliceDel()
            }
        }
        return true
    }

    private fun consonantPair(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        val v3 = limit - cursor
        if (findAmongB(A_1) == 0) {
            limitBackward = v2
            return false
        }
        cursor = limit - v3
        ket = cursor
        if (cursor <= limitBackward) {
            limitBackward = v2
            return false
        }
        cursor--
        bra = cursor
        sliceDel()
        limitBackward = v2
        return true
    }

    private fun otherSuffix(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        ket = cursor
        val amongVar = findAmongB(A_2)
        if (amongVar == 0) {
            limitBackward = v2
            return false
        }
        bra = cursor
        limitBackward = v2
        when (amongVar) {
            1 -> sliceDel()
            2 -> {
                if (!inGroupingB(G_OST_ENDING, 105, 118)) return false
                sliceFrom("\u00F6s")
            }
            3 -> sliceFrom("full")
        }
        return true
    }

    override fun stem(): Boolean {
        val v1 = cursor
        markRegions()
        cursor = v1
        limitBackward = cursor
        cursor = limit
        val v2 = limit - cursor
        mainSuffix()
        cursor = limit - v2
        val v3 = limit - cursor
        consonantPair()
        cursor = limit - v3
        val v4 = limit - cursor
        otherSuffix()
        cursor = limit - v4
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("a", -1, 1),
            Among("arna", 0, 1),
            Among("erna", 0, 1),
            Among("heterna", 2, 1),
            Among("orna", 0, 1),
            Among("ad", -1, 1),
            Among("e", -1, 1),
            Among("ade", 6, 1),
            Among("ande", 6, 1),
            Among("arne", 6, 1),
            Among("are", 6, 1),
            Among("aste", 6, 1),
            Among("en", -1, 1),
            Among("anden", 12, 1),
            Among("aren", 12, 1),
            Among("heten", 12, 1),
            Among("ern", -1, 1),
            Among("ar", -1, 1),
            Among("er", -1, 1),
            Among("heter", 18, 1),
            Among("or", -1, 1),
            Among("s", -1, 2),
            Among("as", 21, 1),
            Among("arnas", 22, 1),
            Among("ernas", 22, 1),
            Among("ornas", 22, 1),
            Among("es", 21, 1),
            Among("ades", 26, 1),
            Among("andes", 26, 1),
            Among("ens", 21, 1),
            Among("arens", 29, 1),
            Among("hetens", 29, 1),
            Among("erns", 21, 1),
            Among("at", -1, 1),
            Among("andet", -1, 1),
            Among("het", -1, 1),
            Among("ast", -1, 1),
        )

        val A_1 = arrayOf(
            Among("dd", -1, -1),
            Among("gd", -1, -1),
            Among("nn", -1, -1),
            Among("dt", -1, -1),
            Among("gt", -1, -1),
            Among("kt", -1, -1),
            Among("tt", -1, -1),
        )

        val A_2 = arrayOf(
            Among("ig", -1, 1),
            Among("lig", 0, 1),
            Among("els", -1, 1),
            Among("fullt", -1, 3),
            Among("\u00F6st", -1, 2),
        )

        val G_V = charArrayOf(17.toChar(), 65.toChar(), 16.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 24.toChar(), 0.toChar(), 32.toChar())
        val G_S_ENDING = charArrayOf(119.toChar(), 127.toChar(), 149.toChar())
        val G_OST_ENDING = charArrayOf(173.toChar(), 58.toChar())
    }
}

/**
 * Snowball stemmer filter for Swedish matching Apache Lucene's `SnowballFilter(SwedishStemmer)`.
 */
public class SwedishStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = SwedishSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Swedish [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [SwedishStemFilter], matching Apache Lucene's `SwedishAnalyzer`.
 */
public class SwedishAnalyzer(
    private val stopWords: Set<String> = SwedishStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        SwedishStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [SwedishAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = SwedishStopWords
    }
}

/**
 * Light stemmer filter for Swedish matching Apache Lucene's `SwedishLightStemFilter`
 * (*Report on CLEF-2003 Monolingual Tracks*, Jacques Savoy).
 */
public class SwedishLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemSwedishLight(token.term))
    }

    internal fun stemSwedishLight(word: String): String {
        var len = word.length
        if (len > 4 && word[len - 1] == 's') len--

        if (len > 7 && (endsWithLen(word, len, "elser") || endsWithLen(word, len, "heten"))) {
            return word.substring(0, len - 5)
        }
        if (len > 6 && (
                endsWithLen(word, len, "arne") ||
                    endsWithLen(word, len, "erna") ||
                    endsWithLen(word, len, "ande") ||
                    endsWithLen(word, len, "else") ||
                    endsWithLen(word, len, "aste") ||
                    endsWithLen(word, len, "orna") ||
                    endsWithLen(word, len, "aren")
                )
        ) {
            return word.substring(0, len - 4)
        }
        if (len > 5 && (endsWithLen(word, len, "are") || endsWithLen(word, len, "ast") || endsWithLen(word, len, "het"))) {
            return word.substring(0, len - 3)
        }
        if (len > 4 && (
                endsWithLen(word, len, "ar") ||
                    endsWithLen(word, len, "er") ||
                    endsWithLen(word, len, "or") ||
                    endsWithLen(word, len, "en") ||
                    endsWithLen(word, len, "at") ||
                    endsWithLen(word, len, "te") ||
                    endsWithLen(word, len, "et")
                )
        ) {
            return word.substring(0, len - 2)
        }
        if (len > 3) {
            when (word[len - 1]) {
                't', 'a', 'e', 'n' -> return word.substring(0, len - 1)
            }
        }
        return word.substring(0, len)
    }
}

/**
 * Minimal stemmer filter for Swedish matching Apache Lucene's `SwedishMinimalStemFilter`.
 */
public class SwedishMinimalStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemSwedishMinimal(token.term))
    }

    internal fun stemSwedishMinimal(word: String): String {
        var len = word.length
        if (len > 4 && word[len - 1] == 's') len--

        if (len > 6 && (
                endsWithLen(word, len, "arne") ||
                    endsWithLen(word, len, "erna") ||
                    endsWithLen(word, len, "arna") ||
                    endsWithLen(word, len, "orna") ||
                    endsWithLen(word, len, "aren")
                )
        ) {
            return word.substring(0, len - 4)
        }
        if (len > 5 && endsWithLen(word, len, "are")) {
            return word.substring(0, len - 3)
        }
        if (len > 4 && (
                endsWithLen(word, len, "ar") ||
                    endsWithLen(word, len, "at") ||
                    endsWithLen(word, len, "er") ||
                    endsWithLen(word, len, "et") ||
                    endsWithLen(word, len, "or") ||
                    endsWithLen(word, len, "en")
                )
        ) {
            return word.substring(0, len - 2)
        }
        if (len > 3) {
            when (word[len - 1]) {
                'a', 'e', 'n' -> return word.substring(0, len - 1)
            }
        }
        return word.substring(0, len)
    }
}

private fun endsWithLen(word: String, len: Int, suffix: String): Boolean =
    len >= suffix.length && word.regionMatches(len - suffix.length, suffix, 0, suffix.length, ignoreCase = false)
