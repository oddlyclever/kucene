package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.charCount
import com.oddlyclever.kucene.codePointAt
import com.oddlyclever.kucene.lowercaseLikeLucene

/**
 * Default Irish elision prefixes matching Apache Lucene's `IrishAnalyzer.DEFAULT_ARTICLES`.
 */
public val IrishDefaultArticles: Set<String> = setOf("d", "m", "b")

/**
 * Default Irish hyphenation prefixes stripped before elision and lowercasing, matching Apache
 * Lucene's `IrishAnalyzer.HYPHENATIONS`.
 */
public val IrishHyphenations: Set<String> = setOf("h", "n", "t")

/**
 * Default Irish stop words matching Apache Lucene's `IrishAnalyzer.getDefaultStopSet()`.
 */
public val IrishStopWords: Set<String> = setOf(
    "a", "ach", "ag", "agus", "an", "aon", "ar", "arna", "as", "b'", "ba", "beirt", "bhúr",
    "caoga", "ceathair", "ceathrar", "chomh", "chtó", "chuig", "chun", "cois", "céad", "cúig",
    "cúigear", "d'", "daichead", "dar", "de", "deich", "deichniúr", "den", "dhá", "do", "don",
    "dtí", "dá", "dár", "dó", "faoi", "faoin", "faoina", "faoinár", "fara", "fiche", "gach",
    "gan", "go", "gur", "haon", "hocht", "i", "iad", "idir", "in", "ina", "ins", "inár", "is",
    "le", "leis", "lena", "lenár", "m'", "mar", "mo", "mé", "na", "nach", "naoi", "naonúr",
    "ná", "ní", "níor", "nó", "nócha", "ocht", "ochtar", "os", "roimh", "sa", "seacht",
    "seachtar", "seachtó", "seasca", "seisear", "siad", "sibh", "sinn", "sna", "sé", "sí", "tar",
    "thar", "thú", "triúr", "trí", "trína", "trínár", "tríocha", "tú", "um", "ár", "é", "éis",
    "í", "ó", "ón", "óna", "ónár",
)

/**
 * Lowercases Irish tokens while inserting a hyphen after initial `n` or `t` followed by an
 * uppercase vowel (e.g., `nAthair` -> `n-athair`), matching Apache Lucene's
 * `IrishLowerCaseFilter`.
 */
public object IrishLowerCaseFilter : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        val term = token.term
        if (term.isEmpty()) return@map token
        val out = StringBuilder(term.length + 1)
        var i = 0
        if (term.length > 1 && (term[0] == 'n' || term[0] == 't') && isUpperVowel(term[1])) {
            out.append(term[0])
            out.append('-')
            i = 1
        }
        while (i < term.length) {
            val cp = codePointAt(term, i)
            val step = charCount(cp)
            out.append(lowercaseLikeLucene(term.substring(i, i + step)))
            i += step
        }
        val folded = out.toString()
        if (folded == term) token else token.copy(term = folded)
    }

    private fun isUpperVowel(ch: Char): Boolean = when (ch) {
        'A', 'E', 'I', 'O', 'U', '\u00C1', '\u00C9', '\u00CD', '\u00D3', '\u00DA' -> true
        else -> false
    }
}

internal class IrishSnowballStemmer : SnowballProgram() {
    private var p2 = 0
    private var p1 = 0
    private var pV = 0

    private fun markRegions(): Boolean {
        pV = limit
        p1 = limit
        p2 = limit
        val v1 = cursor
        run lab0@{
            while (true) {
                if (inGrouping(G_V, 97, 250)) break
                if (cursor >= limit) return@lab0
                cursor++
            }
            pV = cursor
            while (true) {
                if (outGrouping(G_V, 97, 250)) break
                if (cursor >= limit) return@lab0
                cursor++
            }
            p1 = cursor
            while (true) {
                if (inGrouping(G_V, 97, 250)) break
                if (cursor >= limit) return@lab0
                cursor++
            }
            while (true) {
                if (outGrouping(G_V, 97, 250)) break
                if (cursor >= limit) return@lab0
                cursor++
            }
            p2 = cursor
        }
        cursor = v1
        return true
    }

    private fun initialMorph(): Boolean {
        bra = cursor
        val amongVar = findAmong(A_0)
        if (amongVar == 0) return false
        ket = cursor
        when (amongVar) {
            1 -> sliceDel()
            2 -> sliceFrom("f")
            3 -> sliceFrom("s")
            4 -> sliceFrom("b")
            5 -> sliceFrom("c")
            6 -> sliceFrom("d")
            7 -> sliceFrom("g")
            8 -> sliceFrom("p")
            9 -> sliceFrom("t")
            10 -> sliceFrom("m")
        }
        return true
    }

    private fun rv(): Boolean = pV <= cursor
    private fun r1(): Boolean = p1 <= cursor
    private fun r2(): Boolean = p2 <= cursor

    private fun nounSfx(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_1)
        if (amongVar == 0) return false
        bra = cursor
        when (amongVar) {
            1 -> {
                if (!r1()) return false
                sliceDel()
            }
            2 -> {
                if (!r2()) return false
                sliceDel()
            }
        }
        return true
    }

    private fun deriv(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_2)
        if (amongVar == 0) return false
        bra = cursor
        when (amongVar) {
            1 -> {
                if (!r2()) return false
                sliceDel()
            }
            2 -> sliceFrom("arc")
            3 -> sliceFrom("gin")
            4 -> sliceFrom("graf")
            5 -> sliceFrom("paite")
            6 -> sliceFrom("\u00F3id")
        }
        return true
    }

    private fun verbSfx(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_3)
        if (amongVar == 0) return false
        bra = cursor
        when (amongVar) {
            1 -> {
                if (!rv()) return false
                sliceDel()
            }
            2 -> {
                if (!r1()) return false
                sliceDel()
            }
        }
        return true
    }

    override fun stem(): Boolean {
        val v1 = cursor
        initialMorph()
        cursor = v1
        markRegions()
        limitBackward = cursor
        cursor = limit
        val v3 = limit - cursor
        nounSfx()
        cursor = limit - v3
        val v4 = limit - cursor
        deriv()
        cursor = limit - v4
        val v5 = limit - cursor
        verbSfx()
        cursor = limit - v5
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("b'", -1, 1),
            Among("bh", -1, 4),
            Among("bhf", 1, 2),
            Among("bp", -1, 8),
            Among("ch", -1, 5),
            Among("d'", -1, 1),
            Among("d'fh", 5, 2),
            Among("dh", -1, 6),
            Among("dt", -1, 9),
            Among("fh", -1, 2),
            Among("gc", -1, 5),
            Among("gh", -1, 7),
            Among("h-", -1, 1),
            Among("m'", -1, 1),
            Among("mb", -1, 4),
            Among("mh", -1, 10),
            Among("n-", -1, 1),
            Among("nd", -1, 6),
            Among("ng", -1, 7),
            Among("ph", -1, 8),
            Among("sh", -1, 3),
            Among("t-", -1, 1),
            Among("th", -1, 9),
            Among("ts", -1, 3),
        )

        val A_1 = arrayOf(
            Among("\u00EDochta", -1, 1),
            Among("a\u00EDochta", 0, 1),
            Among("ire", -1, 2),
            Among("aire", 2, 2),
            Among("abh", -1, 1),
            Among("eabh", 4, 1),
            Among("ibh", -1, 1),
            Among("aibh", 6, 1),
            Among("amh", -1, 1),
            Among("eamh", 8, 1),
            Among("imh", -1, 1),
            Among("aimh", 10, 1),
            Among("\u00EDocht", -1, 1),
            Among("a\u00EDocht", 12, 1),
            Among("ir\u00ED", -1, 2),
            Among("air\u00ED", 14, 2),
        )

        val A_2 = arrayOf(
            Among("\u00F3ideacha", -1, 6),
            Among("patacha", -1, 5),
            Among("achta", -1, 1),
            Among("arcachta", 2, 2),
            Among("eachta", 2, 1),
            Among("grafa\u00EDochta", -1, 4),
            Among("paite", -1, 5),
            Among("ach", -1, 1),
            Among("each", 7, 1),
            Among("\u00F3ideach", 8, 6),
            Among("gineach", 8, 3),
            Among("patach", 7, 5),
            Among("grafa\u00EDoch", -1, 4),
            Among("pataigh", -1, 5),
            Among("\u00F3idigh", -1, 6),
            Among("acht\u00FAil", -1, 1),
            Among("eacht\u00FAil", 15, 1),
            Among("gineas", -1, 3),
            Among("ginis", -1, 3),
            Among("acht", -1, 1),
            Among("arcacht", 19, 2),
            Among("eacht", 19, 1),
            Among("grafa\u00EDocht", -1, 4),
            Among("arcachta\u00ED", -1, 2),
            Among("grafa\u00EDochta\u00ED", -1, 4),
        )

        val A_3 = arrayOf(
            Among("imid", -1, 1),
            Among("aimid", 0, 1),
            Among("\u00EDmid", -1, 1),
            Among("a\u00EDmid", 2, 1),
            Among("adh", -1, 2),
            Among("eadh", 4, 2),
            Among("faidh", -1, 1),
            Among("fidh", -1, 1),
            Among("\u00E1il", -1, 2),
            Among("ain", -1, 2),
            Among("tear", -1, 2),
            Among("tar", -1, 2),
        )

        val G_V = charArrayOf(
            17.toChar(), 65.toChar(), 16.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(),
            0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(),
            0.toChar(), 0.toChar(), 1.toChar(), 17.toChar(), 4.toChar(), 2.toChar(),
        )
    }
}

/**
 * Snowball stemmer filter for Irish matching Apache Lucene's `SnowballFilter(IrishStemmer)`.
 */
public class IrishStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = IrishSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Irish [Analyzer]: [Uax29StandardTokenizer] -> case-insensitive [StopFilter] for hyphenations ->
 * [ElisionFilter] -> [IrishLowerCaseFilter] -> [StopFilter] -> [IrishStemFilter], matching Apache
 * Lucene's `IrishAnalyzer`.
 */
public class IrishAnalyzer(
    private val stopWords: Set<String> = IrishStopWords,
    private val stemExclusions: Set<String> = emptySet(),
    private val articles: Set<String> = IrishDefaultArticles,
    private val hyphenations: Set<String> = IrishHyphenations,
) : Analyzer {
    private val lowerHyphenations = hyphenations.map { lowercaseLikeLucene(it) }.toSet()

    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        TokenFilter { tokens -> tokens.filter { lowercaseLikeLucene(it.term) !in lowerHyphenations } },
        ElisionFilter(articles),
        IrishLowerCaseFilter,
        StopFilter(stopWords),
        IrishStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [IrishAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = IrishStopWords
    }
}
