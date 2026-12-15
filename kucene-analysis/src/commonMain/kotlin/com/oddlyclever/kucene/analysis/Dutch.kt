package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Dutch stop words matching Apache Lucene's `DutchAnalyzer.getDefaultStopSet()`.
 */
public val DutchStopWords: Set<String> = setOf(
    "de", "en", "van", "ik", "te", "dat", "die", "in", "een", "hij", "het", "niet", "zijn", "is",
    "was", "op", "aan", "met", "als", "voor", "had", "er", "maar", "om", "hem", "dan", "zou", "of",
    "wat", "mijn", "men", "dit", "zo", "door", "over", "ze", "zich", "bij", "ook", "tot", "je",
    "mij", "uit", "der", "daar", "haar", "naar", "heb", "hoe", "heeft", "hebben", "deze", "u",
    "want", "nog", "zal", "me", "zij", "nu", "ge", "geen", "omdat", "iets", "worden", "toch", "al",
    "waren", "veel", "meer", "doen", "toen", "moet", "ben", "zonder", "kan", "hun", "dus", "alles",
    "onder", "ja", "eens", "hier", "wie", "werd", "altijd", "doch", "wordt", "wezen", "kunnen",
    "ons", "zelf", "tegen", "na", "reeds", "wil", "kon", "niets", "uw", "iemand", "geweest",
    "andere",
)

/**
 * Default Dutch stem override dictionary matching Apache Lucene's `DutchAnalyzer` default stem dict.
 */
public val DutchDefaultStemDict: Map<String, String> = mapOf(
    "fiets" to "fiets",
    "bromfiets" to "bromfiets",
    "ei" to "eier",
    "kind" to "kinder",
)

internal class DutchSnowballStemmer : SnowballProgram() {
    private var p2 = 0
    private var p1 = 0
    private var eFound = false

    private fun prelude(): Boolean {
        val v1 = cursor
        while (true) {
            val v2 = cursor
            bra = cursor
            val amongVar = findAmong(A_0)
            ket = cursor
            var done = false
            when (amongVar) {
                1 -> sliceFrom("a")
                2 -> sliceFrom("e")
                3 -> sliceFrom("i")
                4 -> sliceFrom("o")
                5 -> sliceFrom("u")
                6 -> {
                    if (cursor >= limit) {
                        done = true
                    } else {
                        cursor++
                    }
                }
                else -> done = true
            }
            if (done) {
                cursor = v2
                break
            }
        }
        cursor = v1
        val v3 = cursor
        bra = cursor
        if (!eqS("y")) {
            cursor = v3
        } else {
            ket = cursor
            sliceFrom("Y")
        }
        while (true) {
            val v4 = cursor
            var outerMatched = false
            while (true) {
                val v5 = cursor
                var innerMatched = false
                if (inGrouping(G_V, 97, 232)) {
                    bra = cursor
                    val v6 = cursor
                    if (eqS("i")) {
                        ket = cursor
                        if (inGrouping(G_V, 97, 232)) {
                            sliceFrom("I")
                            innerMatched = true
                        }
                    }
                    if (!innerMatched) {
                        cursor = v6
                        if (eqS("y")) {
                            ket = cursor
                            sliceFrom("Y")
                            innerMatched = true
                        }
                    }
                }
                if (innerMatched) {
                    cursor = v5
                    outerMatched = true
                    break
                }
                cursor = v5
                if (cursor >= limit) break
                cursor++
            }
            if (!outerMatched) {
                cursor = v4
                break
            }
        }
        return true
    }

    private fun markRegions(): Boolean {
        p1 = limit
        p2 = limit
        while (true) {
            if (inGrouping(G_V, 97, 232)) break
            if (cursor >= limit) return false
            cursor++
        }
        while (true) {
            if (outGrouping(G_V, 97, 232)) break
            if (cursor >= limit) return false
            cursor++
        }
        p1 = cursor
        if (p1 < 3) p1 = 3
        while (true) {
            if (inGrouping(G_V, 97, 232)) break
            if (cursor >= limit) return false
            cursor++
        }
        while (true) {
            if (outGrouping(G_V, 97, 232)) break
            if (cursor >= limit) return false
            cursor++
        }
        p2 = cursor
        return true
    }

    private fun postlude(): Boolean {
        while (true) {
            val v1 = cursor
            bra = cursor
            val amongVar = findAmong(A_1)
            ket = cursor
            var done = false
            when (amongVar) {
                1 -> sliceFrom("y")
                2 -> sliceFrom("i")
                3 -> {
                    if (cursor >= limit) {
                        done = true
                    } else {
                        cursor++
                    }
                }
                else -> done = true
            }
            if (done) {
                cursor = v1
                break
            }
        }
        return true
    }

    private fun r1(): Boolean = p1 <= cursor
    private fun r2(): Boolean = p2 <= cursor

    private fun undouble(): Boolean {
        val v1 = limit - cursor
        if (findAmongB(A_2) == 0) return false
        cursor = limit - v1
        ket = cursor
        if (cursor <= limitBackward) return false
        cursor--
        bra = cursor
        sliceDel()
        return true
    }

    private fun eEnding(): Boolean {
        eFound = false
        ket = cursor
        if (!eqSB("e")) return false
        bra = cursor
        if (!r1()) return false
        val v1 = limit - cursor
        if (!outGroupingB(G_V, 97, 232)) return false
        cursor = limit - v1
        sliceDel()
        eFound = true
        return undouble()
    }

    private fun enEnding(): Boolean {
        if (!r1()) return false
        val v1 = limit - cursor
        if (!outGroupingB(G_V, 97, 232)) return false
        cursor = limit - v1
        val v2 = limit - cursor
        if (eqSB("gem")) return false
        cursor = limit - v2
        sliceDel()
        return undouble()
    }

    private fun standardSuffix(): Boolean {
        val v1 = limit - cursor
        run lab0@{
            ket = cursor
            val amongVar = findAmongB(A_3)
            if (amongVar == 0) return@lab0
            bra = cursor
            when (amongVar) {
                1 -> {
                    if (!r1()) return@lab0
                    sliceFrom("heid")
                }
                2 -> enEnding()
                3 -> {
                    if (!r1()) return@lab0
                    if (!outGroupingB(G_V_J, 97, 232)) return@lab0
                    sliceDel()
                }
            }
        }
        cursor = limit - v1
        val v2 = limit - cursor
        eEnding()
        cursor = limit - v2
        val v3 = limit - cursor
        run lab1@{
            ket = cursor
            if (!eqSB("heid")) return@lab1
            bra = cursor
            if (!r2()) return@lab1
            val v4 = limit - cursor
            if (eqSB("c")) return@lab1
            cursor = limit - v4
            sliceDel()
            ket = cursor
            if (!eqSB("en")) return@lab1
            bra = cursor
            enEnding()
        }
        cursor = limit - v3
        val v5 = limit - cursor
        run lab3@{
            ket = cursor
            val amongVar = findAmongB(A_4)
            if (amongVar == 0) return@lab3
            bra = cursor
            when (amongVar) {
                1 -> {
                    if (!r2()) return@lab3
                    sliceDel()
                    run lab4@{
                        val v6 = limit - cursor
                        run lab5@{
                            ket = cursor
                            if (!eqSB("ig")) return@lab5
                            bra = cursor
                            if (!r2()) return@lab5
                            val v7 = limit - cursor
                            if (eqSB("e")) return@lab5
                            cursor = limit - v7
                            sliceDel()
                            return@lab4
                        }
                        cursor = limit - v6
                        undouble()
                    }
                }
                2 -> {
                    if (!r2()) return@lab3
                    val v8 = limit - cursor
                    if (eqSB("e")) return@lab3
                    cursor = limit - v8
                    sliceDel()
                }
                3 -> {
                    if (!r2()) return@lab3
                    sliceDel()
                    eEnding()
                }
                4 -> {
                    if (!r2()) return@lab3
                    sliceDel()
                }
                5 -> {
                    if (!r2()) return@lab3
                    if (!eFound) return@lab3
                    sliceDel()
                }
            }
        }
        cursor = limit - v5
        val v9 = limit - cursor
        run lab8@{
            if (!outGroupingB(G_V_I, 73, 232)) return@lab8
            val v10 = limit - cursor
            if (findAmongB(A_5) == 0) return@lab8
            if (!outGroupingB(G_V, 97, 232)) return@lab8
            cursor = limit - v10
            ket = cursor
            if (cursor <= limitBackward) return@lab8
            cursor--
            bra = cursor
            sliceDel()
        }
        cursor = limit - v9
        return true
    }

    override fun stem(): Boolean {
        val v1 = cursor
        prelude()
        cursor = v1
        val v2 = cursor
        markRegions()
        cursor = v2
        limitBackward = cursor
        cursor = limit
        standardSuffix()
        cursor = limitBackward
        val v4 = cursor
        postlude()
        cursor = v4
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("", -1, 6),
            Among("\u00E1", 0, 1),
            Among("\u00E4", 0, 1),
            Among("\u00E9", 0, 2),
            Among("\u00EB", 0, 2),
            Among("\u00ED", 0, 3),
            Among("\u00EF", 0, 3),
            Among("\u00F3", 0, 4),
            Among("\u00F6", 0, 4),
            Among("\u00FA", 0, 5),
            Among("\u00FC", 0, 5),
        )

        val A_1 = arrayOf(
            Among("", -1, 3),
            Among("I", 0, 2),
            Among("Y", 0, 1),
        )

        val A_2 = arrayOf(
            Among("dd", -1, -1),
            Among("kk", -1, -1),
            Among("tt", -1, -1),
        )

        val A_3 = arrayOf(
            Among("ene", -1, 2),
            Among("se", -1, 3),
            Among("en", -1, 2),
            Among("heden", 2, 1),
            Among("s", -1, 3),
        )

        val A_4 = arrayOf(
            Among("end", -1, 1),
            Among("ig", -1, 2),
            Among("ing", -1, 1),
            Among("lijk", -1, 3),
            Among("baar", -1, 4),
            Among("bar", -1, 5),
        )

        val A_5 = arrayOf(
            Among("aa", -1, -1),
            Among("ee", -1, -1),
            Among("oo", -1, -1),
            Among("uu", -1, -1),
        )

        val G_V = charArrayOf(17.toChar(), 65.toChar(), 16.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 128.toChar())
        val G_V_I = charArrayOf(1.toChar(), 0.toChar(), 0.toChar(), 17.toChar(), 65.toChar(), 16.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 128.toChar())
        val G_V_J = charArrayOf(17.toChar(), 67.toChar(), 16.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 128.toChar())
    }
}

/**
 * Snowball stemmer filter for Dutch matching Apache Lucene's `StemmerOverrideFilter` +
 * `SnowballFilter(DutchStemmer)`.
 */
public class DutchStemFilter(
    private val exclusions: Set<String> = emptySet(),
    private val stemOverrideDict: Map<String, String> = DutchDefaultStemDict,
) : TokenFilter {
    private val stemmer = DutchSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val term = token.term
        when {
            term in exclusions -> token
            term in stemOverrideDict -> token.copy(term = stemOverrideDict.getValue(term))
            else -> token.copy(term = stemmer.stemWord(term))
        }
    }
}

/**
 * Dutch [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [DutchStemFilter], matching Apache Lucene's `DutchAnalyzer`.
 */
public class DutchAnalyzer(
    private val stopWords: Set<String> = DutchStopWords,
    private val stemExclusions: Set<String> = emptySet(),
    private val stemOverrideDict: Map<String, String> = DutchDefaultStemDict,
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        DutchStemFilter(stemExclusions, stemOverrideDict),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [DutchAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = DutchStopWords
    }
}
