package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Norwegian stop words matching Apache Lucene's `NorwegianAnalyzer.getDefaultStopSet()`.
 */
public val NorwegianStopWords: Set<String> = setOf(
    "og", "i", "jeg", "det", "at", "en", "et", "den", "til", "er", "som", "på", "de", "med",
    "han", "av", "ikke", "ikkje", "der", "så", "var", "meg", "seg", "men", "ett", "har", "om",
    "vi", "min", "mitt", "ha", "hadde", "hun", "nå", "over", "da", "ved", "fra", "du", "ut",
    "sin", "dem", "oss", "opp", "man", "kan", "hans", "hvor", "eller", "hva", "skal", "selv",
    "sjøl", "her", "alle", "vil", "bli", "ble", "blei", "blitt", "kunne", "inn", "når", "være",
    "kom", "noen", "noe", "ville", "dere", "deres", "kun", "ja", "etter", "ned", "skulle",
    "denne", "for", "deg", "si", "sine", "sitt", "mot", "å", "meget", "hvorfor", "dette",
    "disse", "uten", "hvordan", "ingen", "din", "ditt", "blir", "samme", "hvilken", "hvilke",
    "sånn", "inni", "mellom", "vår", "hver", "hvem", "vors", "hvis", "både", "bare", "enn",
    "fordi", "før", "mange", "også", "slik", "vært", "båe", "begge", "siden", "dykk", "dykkar",
    "dei", "deira", "deires", "deim", "di", "då", "eg", "ein", "eit", "eitt", "elles", "honom",
    "hjå", "ho", "hoe", "henne", "hennar", "hennes", "hoss", "hossen", "ingi", "inkje",
    "korleis", "korso", "kva", "kvar", "kvarhelst", "kven", "kvi", "kvifor", "me", "medan",
    "mi", "mine", "mykje", "no", "nokon", "noka", "nokor", "noko", "nokre", "sia", "sidan",
    "so", "somt", "somme", "um", "upp", "vere", "vore", "verte", "vort", "varte", "vart",
)

internal class NorwegianSnowballStemmer : SnowballProgram() {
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
            if (inGrouping(G_V, 97, 248)) {
                cursor = v2
                break
            }
            cursor = v2
            if (cursor >= limit) return false
            cursor++
        }
        while (true) {
            if (outGrouping(G_V, 97, 248)) break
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
                val v3 = limit - cursor
                if (!inGroupingB(G_S_ENDING, 98, 122)) {
                    cursor = limit - v3
                    if (!eqSB("k")) return false
                    if (!outGroupingB(G_V, 97, 248)) return false
                }
                sliceDel()
            }
            3 -> sliceFrom("er")
        }
        return true
    }

    private fun consonantPair(): Boolean {
        val v1 = limit - cursor
        if (cursor < p1) return false
        val v3 = limitBackward
        limitBackward = p1
        ket = cursor
        if (findAmongB(A_1) == 0) {
            limitBackward = v3
            return false
        }
        bra = cursor
        limitBackward = v3
        cursor = limit - v1
        if (cursor <= limitBackward) return false
        cursor--
        bra = cursor
        sliceDel()
        return true
    }

    private fun otherSuffix(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        ket = cursor
        if (findAmongB(A_2) == 0) {
            limitBackward = v2
            return false
        }
        bra = cursor
        limitBackward = v2
        sliceDel()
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
            Among("e", -1, 1),
            Among("ede", 1, 1),
            Among("ande", 1, 1),
            Among("ende", 1, 1),
            Among("ane", 1, 1),
            Among("ene", 1, 1),
            Among("hetene", 6, 1),
            Among("erte", 1, 3),
            Among("en", -1, 1),
            Among("heten", 9, 1),
            Among("ar", -1, 1),
            Among("er", -1, 1),
            Among("heter", 12, 1),
            Among("s", -1, 2),
            Among("as", 14, 1),
            Among("es", 14, 1),
            Among("edes", 16, 1),
            Among("endes", 16, 1),
            Among("enes", 16, 1),
            Among("hetenes", 19, 1),
            Among("ens", 14, 1),
            Among("hetens", 21, 1),
            Among("ers", 14, 1),
            Among("ets", 14, 1),
            Among("et", -1, 1),
            Among("het", 25, 1),
            Among("ert", -1, 3),
            Among("ast", -1, 1),
        )

        val A_1 = arrayOf(
            Among("dt", -1, -1),
            Among("vt", -1, -1),
        )

        val A_2 = arrayOf(
            Among("leg", -1, 1),
            Among("eleg", 0, 1),
            Among("ig", -1, 1),
            Among("eig", 2, 1),
            Among("lig", 2, 1),
            Among("elig", 4, 1),
            Among("els", -1, 1),
            Among("lov", -1, 1),
            Among("elov", 7, 1),
            Among("slov", 7, 1),
            Among("hetslov", 9, 1),
        )

        val G_V = charArrayOf(17.toChar(), 65.toChar(), 16.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 48.toChar(), 0.toChar(), 128.toChar())
        val G_S_ENDING = charArrayOf(119.toChar(), 125.toChar(), 149.toChar(), 1.toChar())
    }
}

/**
 * Snowball stemmer filter for Norwegian matching Apache Lucene's `SnowballFilter(NorwegianStemmer)`.
 */
public class NorwegianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = NorwegianSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Norwegian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [NorwegianStemFilter], matching Apache Lucene's `NorwegianAnalyzer`.
 */
public class NorwegianAnalyzer(
    private val stopWords: Set<String> = NorwegianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        NorwegianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [NorwegianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = NorwegianStopWords
    }
}

/**
 * Light stemmer filter for Norwegian Bokmål and/or Nynorsk matching Apache Lucene's
 * `NorwegianLightStemFilter`.
 *
 * @property flags Bitmask of [BOKMAAL] (`1`) and/or [NYNORSK] (`2`).
 */
public class NorwegianLightStemFilter(
    public val flags: Int = BOKMAAL,
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    init {
        require(flags > 0 && flags <= BOKMAAL + NYNORSK) { "invalid flags: $flags" }
    }

    private val useBokmaal: Boolean = (flags and BOKMAAL) != 0
    private val useNynorsk: Boolean = (flags and NYNORSK) != 0

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemNorwegianLight(token.term))
    }

    internal fun stemNorwegianLight(word: String): String {
        var len = word.length
        if (len > 4 && word[len - 1] == 's') len--

        if (len > 7 && (
                (useBokmaal && endsWithNo(word, len, "heter")) ||
                    (useBokmaal && endsWithNo(word, len, "heten")) ||
                    (useNynorsk && endsWithNo(word, len, "heita"))
                )
        ) {
            return word.substring(0, len - 5)
        }
        if (len > 8 && useNynorsk && (
                endsWithNo(word, len, "heiter") ||
                    endsWithNo(word, len, "leiken") ||
                    endsWithNo(word, len, "leikar")
                )
        ) {
            return word.substring(0, len - 6)
        }
        if (len > 5 && (
                endsWithNo(word, len, "dom") ||
                    (useBokmaal && endsWithNo(word, len, "het"))
                )
        ) {
            return word.substring(0, len - 3)
        }
        if (len > 6 && useNynorsk && (
                endsWithNo(word, len, "heit") ||
                    endsWithNo(word, len, "semd") ||
                    endsWithNo(word, len, "leik")
                )
        ) {
            return word.substring(0, len - 4)
        }
        if (len > 7 && (endsWithNo(word, len, "elser") || endsWithNo(word, len, "elsen"))) {
            return word.substring(0, len - 5)
        }
        if (len > 6 && (
                (useBokmaal && endsWithNo(word, len, "ende")) ||
                    (useNynorsk && endsWithNo(word, len, "ande")) ||
                    endsWithNo(word, len, "else") ||
                    (useBokmaal && endsWithNo(word, len, "este")) ||
                    (useNynorsk && endsWithNo(word, len, "aste")) ||
                    (useBokmaal && endsWithNo(word, len, "eren")) ||
                    (useNynorsk && endsWithNo(word, len, "aren"))
                )
        ) {
            return word.substring(0, len - 4)
        }
        if (len > 5 && (
                (useBokmaal && endsWithNo(word, len, "ere")) ||
                    (useNynorsk && endsWithNo(word, len, "are")) ||
                    (useBokmaal && endsWithNo(word, len, "est")) ||
                    (useNynorsk && endsWithNo(word, len, "ast")) ||
                    endsWithNo(word, len, "ene") ||
                    (useNynorsk && endsWithNo(word, len, "ane"))
                )
        ) {
            return word.substring(0, len - 3)
        }
        if (len > 4 && (
                endsWithNo(word, len, "er") ||
                    endsWithNo(word, len, "en") ||
                    endsWithNo(word, len, "et") ||
                    (useNynorsk && endsWithNo(word, len, "ar")) ||
                    (useBokmaal && endsWithNo(word, len, "st")) ||
                    endsWithNo(word, len, "te")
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

    public companion object {
        /** Constant to strip Bokmål-specific endings (`"nb"`). */
        public const val BOKMAAL: Int = 1

        /** Constant to strip Nynorsk-specific endings (`"nn"`). */
        public const val NYNORSK: Int = 2
    }
}

/**
 * Minimal stemmer filter for Norwegian Bokmål and/or Nynorsk matching Apache Lucene's
 * `NorwegianMinimalStemFilter`.
 *
 * @property flags Bitmask of [BOKMAAL] (`1`) and/or [NYNORSK] (`2`).
 */
public class NorwegianMinimalStemFilter(
    public val flags: Int = BOKMAAL,
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    init {
        require(flags > 0 && flags <= BOKMAAL + NYNORSK) { "invalid flags: $flags" }
    }

    private val useBokmaal: Boolean = (flags and BOKMAAL) != 0
    private val useNynorsk: Boolean = (flags and NYNORSK) != 0

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemNorwegianMinimal(token.term))
    }

    internal fun stemNorwegianMinimal(word: String): String {
        var len = word.length
        if (len > 4 && word[len - 1] == 's') len--

        if (len > 5 && (endsWithNo(word, len, "ene") || (useNynorsk && endsWithNo(word, len, "ane")))) {
            return word.substring(0, len - 3)
        }
        if (len > 4 && (
                endsWithNo(word, len, "er") ||
                    endsWithNo(word, len, "en") ||
                    endsWithNo(word, len, "et") ||
                    (useNynorsk && endsWithNo(word, len, "ar"))
                )
        ) {
            return word.substring(0, len - 2)
        }
        if (len > 3) {
            when (word[len - 1]) {
                'a', 'e' -> return word.substring(0, len - 1)
            }
        }
        return word.substring(0, len)
    }

    public companion object {
        /** Constant to strip Bokmål-specific endings (`"nb"`). */
        public const val BOKMAAL: Int = 1

        /** Constant to strip Nynorsk-specific endings (`"nn"`). */
        public const val NYNORSK: Int = 2
    }
}

/**
 * Normalizes interchangeable Scandinavian characters (`äÄöÖ` and folded `ae`/`oe`/`aa` variants
 * into `åÅæÆøØ`) using Norwegian-specific folding rules (`blåbærsyltetøj == blåbärsyltetöj ==
 * blaabaersyltetoej`), matching Apache Lucene's `NorwegianNormalizationFilter`.
 */
public object NorwegianNormalizationFilter : TokenFilter {
    private val delegate = ScandinavianNormalizationFilter(
        setOf(
            ScandinavianFolding.AE,
            ScandinavianFolding.OE,
            ScandinavianFolding.AA,
        ),
    )

    override fun filter(tokens: List<Token>): List<Token> = delegate.filter(tokens)
}

private fun endsWithNo(word: String, len: Int, suffix: String): Boolean =
    len >= suffix.length && word.regionMatches(len - suffix.length, suffix, 0, suffix.length, ignoreCase = false)
