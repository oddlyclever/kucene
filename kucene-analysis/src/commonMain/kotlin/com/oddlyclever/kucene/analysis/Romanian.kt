package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Romanian stop words matching Apache Lucene's `RomanianAnalyzer.getDefaultStopSet()`.
 */
public val RomanianStopWords: Set<String> = setOf(
    "acea", "aceasta", "această", "aceea", "acei", "aceia", "acel", "acela", "acele", "acelea",
    "acest", "acesta", "aceste", "acestea", "acești", "aceşti", "aceștia", "aceştia", "acolo",
    "acum", "ai", "aia", "aibă", "aici", "al", "ăla", "ale", "alea", "ălea", "altceva",
    "altcineva", "am", "ar", "are", "aș", "aş", "așadar", "aşadar", "asemenea", "asta", "ăsta",
    "astăzi", "astea", "ăstea", "ăștia", "ăştia", "asupra", "ați", "aţi", "au", "avea", "avem",
    "aveți", "aveţi", "azi", "bine", "bucur", "bună", "ca", "că", "căci", "când", "care",
    "cărei", "căror", "cărui", "cât", "câte", "câți", "câţi", "către", "câtva", "ce", "cel",
    "ceva", "chiar", "cînd", "cine", "cineva", "cît", "cîte", "cîți", "cîţi", "cîtva", "contra",
    "cu", "cum", "cumva", "curând", "curînd", "da", "dă", "dacă", "dar", "datorită", "de",
    "deci", "deja", "deoarece", "departe", "deși", "deşi", "din", "dinaintea", "dintr", "dintre",
    "drept", "după", "ea", "ei", "el", "ele", "eram", "este", "ești", "eşti", "eu", "face",
    "fără", "fi", "fie", "fiecare", "fii", "fim", "fiți", "fiţi", "iar", "ieri", "îi", "îl",
    "îmi", "împotriva", "în", "înainte", "înaintea", "încât", "încît", "încotro", "între",
    "întrucât", "întrucît", "îți", "îţi", "la", "lângă", "le", "li", "lîngă", "lor", "lui",
    "mă", "mâine", "mea", "mei", "mele", "mereu", "meu", "mi", "mine", "mult", "multă", "mulți",
    "mulţi", "ne", "nicăieri", "nici", "nimeni", "niște", "nişte", "noastră", "noastre", "noi",
    "noștri", "noştri", "nostru", "nu", "ori", "oricând", "oricare", "oricât", "orice", "oricînd",
    "oricine", "oricît", "oricum", "oriunde", "până", "pe", "pentru", "peste", "pînă", "poate",
    "pot", "prea", "prima", "primul", "prin", "printr", "sa", "să", "săi", "sale", "sau", "său",
    "se", "și", "şi", "sînt", "sîntem", "sînteți", "sînteţi", "spre", "sub", "sunt", "suntem",
    "sunteți", "sunteţi", "ta", "tăi", "tale", "tău", "te", "ți", "ţi", "ție", "ţie", "tine",
    "toată", "toate", "tot", "toți", "toţi", "totuși", "totuşi", "tu", "un", "una", "unde",
    "undeva", "unei", "unele", "uneori", "unor", "vă", "vi", "voastră", "voastre", "voi",
    "voștri", "voştri", "vostru", "vouă", "vreo", "vreun",
)

/**
 * Normalizes Romanian cedilla forms (`Ş`, `ş`, `Ţ`, `ţ`) to comma-below forms (`Ș`, `ș`, `Ț`, `ț`),
 * matching Apache Lucene's `RomanianNormalizationFilter`.
 */
public object RomanianNormalizationFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val normalized = normalize(token.term)
        if (normalized === token.term) token else token.copy(term = normalized)
    }

    internal fun normalize(word: String): String {
        var out: StringBuilder? = null
        for (i in word.indices) {
            val mapped = when (word[i]) {
                '\u015E' -> '\u0218'
                '\u015F' -> '\u0219'
                '\u0162' -> '\u021A'
                '\u0163' -> '\u021B'
                else -> 0.toChar()
            }
            if (mapped != 0.toChar()) {
                val sb = out ?: StringBuilder(word.length).also {
                    it.append(word, 0, i)
                    out = it
                }
                sb.append(mapped)
            } else {
                out?.append(word[i])
            }
        }
        return out?.toString() ?: word
    }
}

internal class RomanianSnowballStemmer : SnowballProgram() {
    private var standardSuffixRemoved = false
    private var p2 = 0
    private var p1 = 0
    private var pV = 0

    private fun norm(): Boolean {
        val v1 = cursor
        while (true) {
            val v2 = cursor
            var matched = false
            while (true) {
                val v3 = cursor
                bra = cursor
                val amongVar = findAmong(A_0)
                if (amongVar != 0) {
                    ket = cursor
                    when (amongVar) {
                        1 -> sliceFrom("\u0219")
                        2 -> sliceFrom("\u021B")
                    }
                    cursor = v3
                    matched = true
                    break
                }
                cursor = v3
                if (cursor >= limit) break
                cursor++
            }
            if (!matched) {
                cursor = v2
                break
            }
        }
        cursor = v1
        return true
    }

    private fun prelude(): Boolean {
        while (true) {
            val v1 = cursor
            var matched = false
            while (true) {
                val v2 = cursor
                var innerMatched = false
                if (inGrouping(G_V, 97, 259)) {
                    bra = cursor
                    val v3 = cursor
                    if (eqS("u")) {
                        ket = cursor
                        if (inGrouping(G_V, 97, 259)) {
                            sliceFrom("U")
                            innerMatched = true
                        }
                    }
                    if (!innerMatched) {
                        cursor = v3
                        if (eqS("i")) {
                            ket = cursor
                            if (inGrouping(G_V, 97, 259)) {
                                sliceFrom("I")
                                innerMatched = true
                            }
                        }
                    }
                }
                if (innerMatched) {
                    cursor = v2
                    matched = true
                    break
                }
                cursor = v2
                if (cursor >= limit) break
                cursor++
            }
            if (!matched) {
                cursor = v1
                break
            }
        }
        return true
    }

    private fun markRegions(): Boolean {
        pV = limit
        p1 = limit
        p2 = limit
        val v1 = cursor
        run lab0@{
            val v2 = cursor
            var lab1Matched = false
            run lab2@{
                if (!inGrouping(G_V, 97, 259)) return@lab2
                val v3 = cursor
                var lab3Matched = false
                run lab4@{
                    if (!outGrouping(G_V, 97, 259)) return@lab4
                    while (true) {
                        if (inGrouping(G_V, 97, 259)) {
                            lab3Matched = true
                            break
                        }
                        if (cursor >= limit) break
                        cursor++
                    }
                }
                if (!lab3Matched) {
                    cursor = v3
                    if (!inGrouping(G_V, 97, 259)) return@lab2
                    while (true) {
                        if (outGrouping(G_V, 97, 259)) {
                            lab1Matched = true
                            break
                        }
                        if (cursor >= limit) return@lab2
                        cursor++
                    }
                } else {
                    lab1Matched = true
                }
            }
            if (!lab1Matched) {
                cursor = v2
                if (!outGrouping(G_V, 97, 259)) return@lab0
                val v6 = cursor
                var lab9Matched = false
                run lab10@{
                    if (!outGrouping(G_V, 97, 259)) return@lab10
                    while (true) {
                        if (inGrouping(G_V, 97, 259)) {
                            lab9Matched = true
                            break
                        }
                        if (cursor >= limit) break
                        cursor++
                    }
                }
                if (!lab9Matched) {
                    cursor = v6
                    if (!inGrouping(G_V, 97, 259)) return@lab0
                    if (cursor >= limit) return@lab0
                    cursor++
                }
            }
            pV = cursor
        }
        cursor = v1
        val v8 = cursor
        run lab13@{
            while (true) {
                if (inGrouping(G_V, 97, 259)) break
                if (cursor >= limit) return@lab13
                cursor++
            }
            while (true) {
                if (outGrouping(G_V, 97, 259)) break
                if (cursor >= limit) return@lab13
                cursor++
            }
            p1 = cursor
            while (true) {
                if (inGrouping(G_V, 97, 259)) break
                if (cursor >= limit) return@lab13
                cursor++
            }
            while (true) {
                if (outGrouping(G_V, 97, 259)) break
                if (cursor >= limit) return@lab13
                cursor++
            }
            p2 = cursor
        }
        cursor = v8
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
                1 -> sliceFrom("i")
                2 -> sliceFrom("u")
                3 -> {
                    if (cursor >= limit) done = true else cursor++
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

    private fun rv(): Boolean = pV <= cursor
    private fun r1(): Boolean = p1 <= cursor
    private fun r2(): Boolean = p2 <= cursor

    private fun step0(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_2)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceDel()
            2 -> sliceFrom("a")
            3 -> sliceFrom("e")
            4 -> sliceFrom("i")
            5 -> {
                val v1 = limit - cursor
                if (eqSB("ab")) return false
                cursor = limit - v1
                sliceFrom("i")
            }
            6 -> sliceFrom("at")
            7 -> sliceFrom("a\u021Bi")
        }
        return true
    }

    private fun comboSuffix(): Boolean {
        val v1 = limit - cursor
        ket = cursor
        val amongVar = findAmongB(A_3)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceFrom("abil")
            2 -> sliceFrom("ibil")
            3 -> sliceFrom("iv")
            4 -> sliceFrom("ic")
            5 -> sliceFrom("at")
            6 -> sliceFrom("it")
        }
        standardSuffixRemoved = true
        cursor = limit - v1
        return true
    }

    private fun standardSuffix(): Boolean {
        standardSuffixRemoved = false
        while (true) {
            val v1 = limit - cursor
            if (!comboSuffix()) {
                cursor = limit - v1
                break
            }
        }
        ket = cursor
        val amongVar = findAmongB(A_4)
        if (amongVar == 0) return false
        bra = cursor
        if (!r2()) return false
        when (amongVar) {
            1 -> sliceDel()
            2 -> {
                if (!eqSB("\u021B")) return false
                bra = cursor
                sliceFrom("t")
            }
            3 -> sliceFrom("ist")
        }
        standardSuffixRemoved = true
        return true
    }

    private fun verbSuffix(): Boolean {
        if (cursor < pV) return false
        val v2 = limitBackward
        limitBackward = pV
        ket = cursor
        val amongVar = findAmongB(A_5)
        if (amongVar == 0) {
            limitBackward = v2
            return false
        }
        bra = cursor
        when (amongVar) {
            1 -> {
                val v3 = limit - cursor
                if (!outGroupingB(G_V, 97, 259)) {
                    cursor = limit - v3
                    if (!eqSB("u")) {
                        limitBackward = v2
                        return false
                    }
                }
                sliceDel()
            }
            2 -> sliceDel()
        }
        limitBackward = v2
        return true
    }

    private fun vowelSuffix(): Boolean {
        ket = cursor
        if (findAmongB(A_6) == 0) return false
        bra = cursor
        if (!rv()) return false
        sliceDel()
        return true
    }

    override fun stem(): Boolean {
        norm()
        val v2 = cursor
        prelude()
        cursor = v2
        markRegions()
        limitBackward = cursor
        cursor = limit
        val v4 = limit - cursor
        step0()
        cursor = limit - v4
        val v5 = limit - cursor
        standardSuffix()
        cursor = limit - v5
        val v6 = limit - cursor
        if (!standardSuffixRemoved) {
            verbSuffix()
        }
        cursor = limit - v6
        val v8 = limit - cursor
        vowelSuffix()
        cursor = limit - v8
        cursor = limitBackward
        val v9 = cursor
        postlude()
        cursor = v9
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("\u015F", -1, 1),
            Among("\u0163", -1, 2),
        )

        val A_1 = arrayOf(
            Among("", -1, 3),
            Among("I", 0, 1),
            Among("U", 0, 2),
        )

        val A_2 = arrayOf(
            Among("ea", -1, 3),
            Among("a\u021Bia", -1, 7),
            Among("aua", -1, 2),
            Among("iua", -1, 4),
            Among("a\u021Bie", -1, 7),
            Among("ele", -1, 3),
            Among("ile", -1, 5),
            Among("iile", 6, 4),
            Among("iei", -1, 4),
            Among("atei", -1, 6),
            Among("ii", -1, 4),
            Among("ului", -1, 1),
            Among("ul", -1, 1),
            Among("elor", -1, 3),
            Among("ilor", -1, 4),
            Among("iilor", 14, 4),
        )

        val A_3 = arrayOf(
            Among("icala", -1, 4),
            Among("iciva", -1, 4),
            Among("ativa", -1, 5),
            Among("itiva", -1, 6),
            Among("icale", -1, 4),
            Among("a\u021Biune", -1, 5),
            Among("i\u021Biune", -1, 6),
            Among("atoare", -1, 5),
            Among("itoare", -1, 6),
            Among("\u0103toare", -1, 5),
            Among("icitate", -1, 4),
            Among("abilitate", -1, 1),
            Among("ibilitate", -1, 2),
            Among("ivitate", -1, 3),
            Among("icive", -1, 4),
            Among("ative", -1, 5),
            Among("itive", -1, 6),
            Among("icali", -1, 4),
            Among("atori", -1, 5),
            Among("icatori", 18, 4),
            Among("itori", -1, 6),
            Among("\u0103tori", -1, 5),
            Among("icitati", -1, 4),
            Among("abilitati", -1, 1),
            Among("ivitati", -1, 3),
            Among("icivi", -1, 4),
            Among("ativi", -1, 5),
            Among("itivi", -1, 6),
            Among("icit\u0103i", -1, 4),
            Among("abilit\u0103i", -1, 1),
            Among("ivit\u0103i", -1, 3),
            Among("icit\u0103\u021Bi", -1, 4),
            Among("abilit\u0103\u021Bi", -1, 1),
            Among("ivit\u0103\u021Bi", -1, 3),
            Among("ical", -1, 4),
            Among("ator", -1, 5),
            Among("icator", 35, 4),
            Among("itor", -1, 6),
            Among("\u0103tor", -1, 5),
            Among("iciv", -1, 4),
            Among("ativ", -1, 5),
            Among("itiv", -1, 6),
            Among("ical\u0103", -1, 4),
            Among("iciv\u0103", -1, 4),
            Among("ativ\u0103", -1, 5),
            Among("itiv\u0103", -1, 6),
        )

        val A_4 = arrayOf(
            Among("ica", -1, 1),
            Among("abila", -1, 1),
            Among("ibila", -1, 1),
            Among("oasa", -1, 1),
            Among("ata", -1, 1),
            Among("ita", -1, 1),
            Among("anta", -1, 1),
            Among("ista", -1, 3),
            Among("uta", -1, 1),
            Among("iva", -1, 1),
            Among("ic", -1, 1),
            Among("ice", -1, 1),
            Among("abile", -1, 1),
            Among("ibile", -1, 1),
            Among("isme", -1, 3),
            Among("iune", -1, 2),
            Among("oase", -1, 1),
            Among("ate", -1, 1),
            Among("itate", 17, 1),
            Among("ite", -1, 1),
            Among("ante", -1, 1),
            Among("iste", -1, 3),
            Among("ute", -1, 1),
            Among("ive", -1, 1),
            Among("ici", -1, 1),
            Among("abili", -1, 1),
            Among("ibili", -1, 1),
            Among("iuni", -1, 2),
            Among("atori", -1, 1),
            Among("osi", -1, 1),
            Among("ati", -1, 1),
            Among("itati", 30, 1),
            Among("iti", -1, 1),
            Among("anti", -1, 1),
            Among("isti", -1, 3),
            Among("uti", -1, 1),
            Among("i\u0219ti", -1, 3),
            Among("ivi", -1, 1),
            Among("it\u0103i", -1, 1),
            Among("o\u0219i", -1, 1),
            Among("it\u0103\u021Bi", -1, 1),
            Among("abil", -1, 1),
            Among("ibil", -1, 1),
            Among("ism", -1, 3),
            Among("ator", -1, 1),
            Among("os", -1, 1),
            Among("at", -1, 1),
            Among("it", -1, 1),
            Among("ant", -1, 1),
            Among("ist", -1, 3),
            Among("ut", -1, 1),
            Among("iv", -1, 1),
            Among("ic\u0103", -1, 1),
            Among("abil\u0103", -1, 1),
            Among("ibil\u0103", -1, 1),
            Among("oas\u0103", -1, 1),
            Among("at\u0103", -1, 1),
            Among("it\u0103", -1, 1),
            Among("ant\u0103", -1, 1),
            Among("ist\u0103", -1, 3),
            Among("ut\u0103", -1, 1),
            Among("iv\u0103", -1, 1),
        )

        val A_5 = arrayOf(
            Among("ea", -1, 1),
            Among("ia", -1, 1),
            Among("esc", -1, 1),
            Among("\u0103sc", -1, 1),
            Among("ind", -1, 1),
            Among("\u00E2nd", -1, 1),
            Among("are", -1, 1),
            Among("ere", -1, 1),
            Among("ire", -1, 1),
            Among("\u00E2re", -1, 1),
            Among("se", -1, 2),
            Among("ase", 10, 1),
            Among("sese", 10, 2),
            Among("ise", 10, 1),
            Among("use", 10, 1),
            Among("\u00E2se", 10, 1),
            Among("e\u0219te", -1, 1),
            Among("\u0103\u0219te", -1, 1),
            Among("eze", -1, 1),
            Among("ai", -1, 1),
            Among("eai", 19, 1),
            Among("iai", 19, 1),
            Among("sei", -1, 2),
            Among("e\u0219ti", -1, 1),
            Among("\u0103\u0219ti", -1, 1),
            Among("ui", -1, 1),
            Among("ezi", -1, 1),
            Among("\u00E2i", -1, 1),
            Among("a\u0219i", -1, 1),
            Among("se\u0219i", -1, 2),
            Among("ase\u0219i", 29, 1),
            Among("sese\u0219i", 29, 2),
            Among("ise\u0219i", 29, 1),
            Among("use\u0219i", 29, 1),
            Among("\u00E2se\u0219i", 29, 1),
            Among("i\u0219i", -1, 1),
            Among("u\u0219i", -1, 1),
            Among("\u00E2\u0219i", -1, 1),
            Among("a\u021Bi", -1, 2),
            Among("ea\u021Bi", 38, 1),
            Among("ia\u021Bi", 38, 1),
            Among("e\u021Bi", -1, 2),
            Among("i\u021Bi", -1, 2),
            Among("\u00E2\u021Bi", -1, 2),
            Among("ar\u0103\u021Bi", -1, 1),
            Among("ser\u0103\u021Bi", -1, 2),
            Among("aser\u0103\u021Bi", 45, 1),
            Among("seser\u0103\u021Bi", 45, 2),
            Among("iser\u0103\u021Bi", 45, 1),
            Among("user\u0103\u021Bi", 45, 1),
            Among("\u00E2ser\u0103\u021Bi", 45, 1),
            Among("ir\u0103\u021Bi", -1, 1),
            Among("ur\u0103\u021Bi", -1, 1),
            Among("\u00E2r\u0103\u021Bi", -1, 1),
            Among("am", -1, 1),
            Among("eam", 54, 1),
            Among("iam", 54, 1),
            Among("em", -1, 2),
            Among("asem", 57, 1),
            Among("sesem", 57, 2),
            Among("isem", 57, 1),
            Among("usem", 57, 1),
            Among("\u00E2sem", 57, 1),
            Among("im", -1, 2),
            Among("\u00E2m", -1, 2),
            Among("\u0103m", -1, 2),
            Among("ar\u0103m", 65, 1),
            Among("ser\u0103m", 65, 2),
            Among("aser\u0103m", 67, 1),
            Among("seser\u0103m", 67, 2),
            Among("iser\u0103m", 67, 1),
            Among("user\u0103m", 67, 1),
            Among("\u00E2ser\u0103m", 67, 1),
            Among("ir\u0103m", 65, 1),
            Among("ur\u0103m", 65, 1),
            Among("\u00E2r\u0103m", 65, 1),
            Among("au", -1, 1),
            Among("eau", 76, 1),
            Among("iau", 76, 1),
            Among("indu", -1, 1),
            Among("\u00E2ndu", -1, 1),
            Among("ez", -1, 1),
            Among("easc\u0103", -1, 1),
            Among("ar\u0103", -1, 1),
            Among("ser\u0103", -1, 2),
            Among("aser\u0103", 84, 1),
            Among("seser\u0103", 84, 2),
            Among("iser\u0103", 84, 1),
            Among("user\u0103", 84, 1),
            Among("\u00E2ser\u0103", 84, 1),
            Among("ir\u0103", -1, 1),
            Among("ur\u0103", -1, 1),
            Among("\u00E2r\u0103", -1, 1),
            Among("eaz\u0103", -1, 1),
        )

        val A_6 = arrayOf(
            Among("a", -1, 1),
            Among("e", -1, 1),
            Among("ie", 1, 1),
            Among("i", -1, 1),
            Among("\u0103", -1, 1),
        )

        val G_V = charArrayOf(
            17.toChar(), 65.toChar(), 16.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(),
            0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(),
            0.toChar(), 0.toChar(), 2.toChar(), 32.toChar(), 0.toChar(), 0.toChar(), 4.toChar(),
        )
    }
}

/**
 * Snowball stemmer filter for Romanian matching Apache Lucene's
 * `SnowballFilter(RomanianStemmer)`.
 */
public class RomanianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = RomanianSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Romanian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [RomanianNormalizationFilter] -> [RomanianStemFilter], matching Apache Lucene's
 * `RomanianAnalyzer`.
 */
public class RomanianAnalyzer(
    private val stopWords: Set<String> = RomanianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        RomanianNormalizationFilter,
        RomanianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [RomanianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = RomanianStopWords
    }
}
