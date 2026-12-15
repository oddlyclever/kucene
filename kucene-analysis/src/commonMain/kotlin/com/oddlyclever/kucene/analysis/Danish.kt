package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Danish stop words matching Apache Lucene's `DanishAnalyzer.getDefaultStopSet()`.
 */
public val DanishStopWords: Set<String> = setOf(
    "og", "i", "jeg", "det", "at", "en", "den", "til", "er", "som", "på", "de", "med", "han",
    "af", "for", "ikke", "der", "var", "mig", "sig", "men", "et", "har", "om", "vi", "min",
    "havde", "ham", "hun", "nu", "over", "da", "fra", "du", "ud", "sin", "dem", "os", "op",
    "man", "hans", "hvor", "eller", "hvad", "skal", "selv", "her", "alle", "vil", "blev",
    "kunne", "ind", "når", "være", "dog", "noget", "ville", "jo", "deres", "efter", "ned",
    "skulle", "denne", "end", "dette", "mit", "også", "under", "have", "dig", "anden", "hende",
    "mine", "alt", "meget", "sit", "sine", "vor", "mod", "disse", "hvis", "din", "nogle", "hos",
    "blive", "mange", "ad", "bliver", "hendes", "været", "thi", "jer", "sådan",
)

internal class DanishSnowballStemmer : SnowballProgram() {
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
                if (!inGroupingB(G_S_ENDING, 97, 229)) return false
                sliceDel()
            }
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
        val v1 = limit - cursor
        run lab0@{
            ket = cursor
            if (!eqSB("st")) return@lab0
            bra = cursor
            if (!eqSB("ig")) return@lab0
            sliceDel()
        }
        cursor = limit - v1
        if (cursor < p1) return false
        val v3 = limitBackward
        limitBackward = p1
        ket = cursor
        val amongVar = findAmongB(A_2)
        if (amongVar == 0) {
            limitBackward = v3
            return false
        }
        bra = cursor
        limitBackward = v3
        when (amongVar) {
            1 -> {
                sliceDel()
                val v4 = limit - cursor
                consonantPair()
                cursor = limit - v4
            }
            2 -> sliceFrom("l\u00F8s")
        }
        return true
    }

    private fun undouble(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        ket = cursor
        if (!inGroupingB(G_C, 98, 122)) {
            limitBackward = v2
            return false
        }
        bra = cursor
        val ch = current.concatToString(bra, ket)
        limitBackward = v2
        if (!eqSB(ch)) return false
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
        val v5 = limit - cursor
        undouble()
        cursor = limit - v5
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("hed", -1, 1),
            Among("ethed", 0, 1),
            Among("ered", -1, 1),
            Among("e", -1, 1),
            Among("erede", 3, 1),
            Among("ende", 3, 1),
            Among("erende", 5, 1),
            Among("ene", 3, 1),
            Among("erne", 3, 1),
            Among("ere", 3, 1),
            Among("en", -1, 1),
            Among("heden", 10, 1),
            Among("eren", 10, 1),
            Among("er", -1, 1),
            Among("heder", 13, 1),
            Among("erer", 13, 1),
            Among("s", -1, 2),
            Among("heds", 16, 1),
            Among("es", 16, 1),
            Among("endes", 18, 1),
            Among("erendes", 19, 1),
            Among("enes", 18, 1),
            Among("ernes", 18, 1),
            Among("eres", 18, 1),
            Among("ens", 16, 1),
            Among("hedens", 24, 1),
            Among("erens", 24, 1),
            Among("ers", 16, 1),
            Among("ets", 16, 1),
            Among("erets", 28, 1),
            Among("et", -1, 1),
            Among("eret", 30, 1),
        )

        val A_1 = arrayOf(
            Among("gd", -1, -1),
            Among("dt", -1, -1),
            Among("gt", -1, -1),
            Among("kt", -1, -1),
        )

        val A_2 = arrayOf(
            Among("ig", -1, 1),
            Among("lig", 0, 1),
            Among("elig", 1, 1),
            Among("els", -1, 1),
            Among("l\u00F8st", -1, 2),
        )

        val G_C = charArrayOf(119.toChar(), 223.toChar(), 119.toChar(), 1.toChar())
        val G_V = charArrayOf(17.toChar(), 65.toChar(), 16.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 48.toChar(), 0.toChar(), 128.toChar())
        val G_S_ENDING = charArrayOf(239.toChar(), 254.toChar(), 42.toChar(), 3.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 16.toChar())
    }
}

/**
 * Snowball stemmer filter for Danish matching Apache Lucene's `SnowballFilter(DanishStemmer)`.
 */
public class DanishStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = DanishSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Danish [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [DanishStemFilter], matching Apache Lucene's `DanishAnalyzer`.
 */
public class DanishAnalyzer(
    private val stopWords: Set<String> = DanishStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        DanishStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [DanishAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = DanishStopWords
    }
}
