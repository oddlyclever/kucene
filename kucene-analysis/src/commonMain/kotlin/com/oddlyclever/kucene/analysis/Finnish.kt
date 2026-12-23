package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Finnish stop words matching Apache Lucene's `FinnishAnalyzer.getDefaultStopSet()`.
 */
public val FinnishStopWords: Set<String> = setOf(
    "olla", "olen", "olet", "on", "olemme", "olette", "ovat", "ole", "oli", "olisi", "olisit",
    "olisin", "olisimme", "olisitte", "olisivat", "olit", "olin", "olimme", "olitte", "olivat",
    "ollut", "olleet", "en", "et", "ei", "emme", "ette", "eivät", "minä", "minun", "minut",
    "minua", "minussa", "minusta", "minuun", "minulla", "minulta", "minulle", "sinä", "sinun",
    "sinut", "sinua", "sinussa", "sinusta", "sinuun", "sinulla", "sinulta", "sinulle", "hän",
    "hänen", "hänet", "häntä", "hänessä", "hänestä", "häneen", "hänellä", "häneltä", "hänelle",
    "me", "meidän", "meidät", "meitä", "meissä", "meistä", "meihin", "meillä", "meiltä",
    "meille", "te", "teidän", "teidät", "teitä", "teissä", "teistä", "teihin", "teillä",
    "teiltä", "teille", "he", "heidän", "heidät", "heitä", "heissä", "heistä", "heihin",
    "heillä", "heiltä", "heille", "tämä", "tämän", "tätä", "tässä", "tästä", "tähän",
    "tällä", "tältä", "tälle", "tänä", "täksi", "tuo", "tuon", "tuota", "tuossa", "tuosta",
    "tuohon", "tuolla", "tuolta", "tuolle", "tuona", "tuoksi", "se", "sen", "sitä", "siinä",
    "siitä", "siihen", "sillä", "siltä", "sille", "sinä", "siksi", "nämä", "näiden", "näitä",
    "näissä", "näistä", "näihin", "näillä", "näiltä", "näille", "näinä", "näiksi", "nuo",
    "noiden", "noita", "noissa", "noista", "noihin", "noilla", "noilta", "noille", "noina",
    "noiksi", "ne", "niiden", "niitä", "niissä", "niistä", "niihin", "niillä", "niiltä",
    "niille", "niinä", "niiksi", "kuka", "kenen", "kenet", "ketä", "kenessä", "kenestä",
    "keneen", "kenellä", "keneltä", "kenelle", "kenenä", "keneksi", "ketkä", "keiden", "ketkä",
    "keitä", "keissä", "keistä", "keihin", "keillä", "keiltä", "keille", "keinä", "keiksi",
    "mikä", "minkä", "minkä", "mitä", "missä", "mistä", "mihin", "millä", "miltä", "mille",
    "minä", "miksi", "mitkä", "joka", "jonka", "jota", "jossa", "josta", "johon", "jolla",
    "jolta", "jolle", "jona", "joksi", "jotka", "joiden", "joita", "joissa", "joista",
    "joihin", "joilla", "joilta", "joille", "joina", "joiksi", "että", "ja", "jos", "koska",
    "kuin", "mutta", "niin", "sekä", "sillä", "tai", "vaan", "vai", "vaikka", "kanssa",
    "mukaan", "noin", "poikki", "yli", "kun", "nyt", "itse",
)

internal class FinnishSnowballStemmer : SnowballProgram() {
    private var endingRemoved = false
    private var p2 = 0
    private var p1 = 0

    private fun markRegions(): Boolean {
        p1 = limit
        p2 = limit
        while (true) {
            val v1 = cursor
            if (inGrouping(G_V1, 97, 246)) {
                cursor = v1
                break
            }
            cursor = v1
            if (cursor >= limit) return false
            cursor++
        }
        while (true) {
            if (outGrouping(G_V1, 97, 246)) break
            if (cursor >= limit) return false
            cursor++
        }
        p1 = cursor
        while (true) {
            val v3 = cursor
            if (inGrouping(G_V1, 97, 246)) {
                cursor = v3
                break
            }
            cursor = v3
            if (cursor >= limit) return false
            cursor++
        }
        while (true) {
            if (outGrouping(G_V1, 97, 246)) break
            if (cursor >= limit) return false
            cursor++
        }
        p2 = cursor
        return true
    }

    private fun r2(): Boolean = p2 <= cursor

    private fun particleEtc(): Boolean {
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
            1 -> if (!inGroupingB(G_PARTICLE_END, 97, 246)) return false
            2 -> if (!r2()) return false
        }
        sliceDel()
        return true
    }

    private fun possessive(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        ket = cursor
        val amongVar = findAmongB(A_4)
        if (amongVar == 0) {
            limitBackward = v2
            return false
        }
        bra = cursor
        limitBackward = v2
        when (amongVar) {
            1 -> {
                val v3 = limit - cursor
                if (eqSB("k")) return false
                cursor = limit - v3
                sliceDel()
            }
            2 -> {
                sliceDel()
                ket = cursor
                if (!eqSB("kse")) return false
                bra = cursor
                sliceFrom("ksi")
            }
            3 -> sliceDel()
            4 -> {
                if (findAmongB(A_1) == 0) return false
                sliceDel()
            }
            5 -> {
                if (findAmongB(A_2) == 0) return false
                sliceDel()
            }
            6 -> {
                if (findAmongB(A_3) == 0) return false
                sliceDel()
            }
        }
        return true
    }

    fun longVowel(): Boolean = findAmongB(A_5) != 0

    fun vi(): Boolean = eqSB("i") && inGroupingB(G_V2, 97, 246)

    private fun caseEnding(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        ket = cursor
        val amongVar = findAmongB(A_6)
        if (amongVar == 0) {
            limitBackward = v2
            return false
        }
        bra = cursor
        limitBackward = v2
        when (amongVar) {
            1 -> if (!eqSB("a")) return false
            2 -> if (!eqSB("e")) return false
            3 -> if (!eqSB("i")) return false
            4 -> if (!eqSB("o")) return false
            5 -> if (!eqSB("\u00E4")) return false
            6 -> if (!eqSB("\u00F6")) return false
            7 -> {
                val v3 = limit - cursor
                run lab0@{
                    val v4 = limit - cursor
                    run lab1@{
                        val v5 = limit - cursor
                        if (longVowel()) return@lab1
                        cursor = limit - v5
                        if (!eqSB("ie")) {
                            cursor = limit - v3
                            return@lab0
                        }
                    }
                    cursor = limit - v4
                    if (cursor <= limitBackward) {
                        cursor = limit - v3
                        return@lab0
                    }
                    cursor--
                    bra = cursor
                }
            }
            8 -> {
                if (!inGroupingB(G_V1, 97, 246)) return false
                if (!inGroupingB(G_C, 98, 122)) return false
            }
        }
        sliceDel()
        endingRemoved = true
        return true
    }

    private fun otherEndings(): Boolean {
        if (cursor < p2) return false
        val v2 = limitBackward
        limitBackward = p2
        ket = cursor
        val amongVar = findAmongB(A_7)
        if (amongVar == 0) {
            limitBackward = v2
            return false
        }
        bra = cursor
        limitBackward = v2
        if (amongVar == 1) {
            val v3 = limit - cursor
            if (eqSB("po")) return false
            cursor = limit - v3
        }
        sliceDel()
        return true
    }

    private fun iPlural(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        ket = cursor
        if (findAmongB(A_8) == 0) {
            limitBackward = v2
            return false
        }
        bra = cursor
        limitBackward = v2
        sliceDel()
        return true
    }

    private fun tPlural(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        ket = cursor
        if (!eqSB("t")) {
            limitBackward = v2
            return false
        }
        bra = cursor
        val v3 = limit - cursor
        if (!inGroupingB(G_V1, 97, 246)) {
            limitBackward = v2
            return false
        }
        cursor = limit - v3
        sliceDel()
        limitBackward = v2
        if (cursor < p2) return false
        val v5 = limitBackward
        limitBackward = p2
        ket = cursor
        val amongVar = findAmongB(A_9)
        if (amongVar == 0) {
            limitBackward = v5
            return false
        }
        bra = cursor
        limitBackward = v5
        if (amongVar == 1) {
            val v6 = limit - cursor
            if (eqSB("po")) return false
            cursor = limit - v6
        }
        sliceDel()
        return true
    }

    private fun tidy(): Boolean {
        if (cursor < p1) return false
        val v2 = limitBackward
        limitBackward = p1
        val v3 = limit - cursor
        run lab0@{
            val v4 = limit - cursor
            if (!longVowel()) return@lab0
            cursor = limit - v4
            ket = cursor
            if (cursor <= limitBackward) return@lab0
            cursor--
            bra = cursor
            sliceDel()
        }
        cursor = limit - v3
        val v5 = limit - cursor
        run lab1@{
            ket = cursor
            if (!inGroupingB(G_AEI, 97, 228)) return@lab1
            bra = cursor
            if (!inGroupingB(G_C, 98, 122)) return@lab1
            sliceDel()
        }
        cursor = limit - v5
        val v6 = limit - cursor
        run lab2@{
            ket = cursor
            if (!eqSB("j")) return@lab2
            bra = cursor
            val v7 = limit - cursor
            if (!eqSB("o")) {
                cursor = limit - v7
                if (!eqSB("u")) return@lab2
            }
            sliceDel()
        }
        cursor = limit - v6
        val v8 = limit - cursor
        run lab5@{
            ket = cursor
            if (!eqSB("o")) return@lab5
            bra = cursor
            if (!eqSB("j")) return@lab5
            sliceDel()
        }
        cursor = limit - v8
        limitBackward = v2
        while (true) {
            val v9 = limit - cursor
            if (outGroupingB(G_V1, 97, 246)) {
                cursor = limit - v9
                break
            }
            cursor = limit - v9
            if (cursor <= limitBackward) return false
            cursor--
        }
        ket = cursor
        if (!inGroupingB(G_C, 98, 122)) return false
        bra = cursor
        val x = current.concatToString(bra, ket)
        if (!eqSB(x)) return false
        sliceDel()
        return true
    }

    override fun stem(): Boolean {
        val v1 = cursor
        markRegions()
        cursor = v1
        endingRemoved = false
        limitBackward = cursor
        cursor = limit
        val v2 = limit - cursor
        particleEtc()
        cursor = limit - v2
        val v3 = limit - cursor
        possessive()
        cursor = limit - v3
        val v4 = limit - cursor
        caseEnding()
        cursor = limit - v4
        val v5 = limit - cursor
        otherEndings()
        cursor = limit - v5
        if (endingRemoved) {
            val v7 = limit - cursor
            iPlural()
            cursor = limit - v7
        } else {
            val v8 = limit - cursor
            tPlural()
            cursor = limit - v8
        }
        val v9 = limit - cursor
        tidy()
        cursor = limit - v9
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("pa", -1, 1),
            Among("sti", -1, 2),
            Among("kaan", -1, 1),
            Among("han", -1, 1),
            Among("kin", -1, 1),
            Among("h\u00E4n", -1, 1),
            Among("k\u00E4\u00E4n", -1, 1),
            Among("ko", -1, 1),
            Among("p\u00E4", -1, 1),
            Among("k\u00F6", -1, 1),
        )

        val A_1 = arrayOf(
            Among("lla", -1, -1),
            Among("na", -1, -1),
            Among("ssa", -1, -1),
            Among("ta", -1, -1),
            Among("lta", 3, -1),
            Among("sta", 3, -1),
        )

        val A_2 = arrayOf(
            Among("ll\u00E4", -1, -1),
            Among("n\u00E4", -1, -1),
            Among("ss\u00E4", -1, -1),
            Among("t\u00E4", -1, -1),
            Among("lt\u00E4", 3, -1),
            Among("st\u00E4", 3, -1),
        )

        val A_3 = arrayOf(
            Among("lle", -1, -1),
            Among("ine", -1, -1),
        )

        val A_4 = arrayOf(
            Among("nsa", -1, 3),
            Among("mme", -1, 3),
            Among("nne", -1, 3),
            Among("ni", -1, 2),
            Among("si", -1, 1),
            Among("an", -1, 4),
            Among("en", -1, 6),
            Among("\u00E4n", -1, 5),
            Among("ns\u00E4", -1, 3),
        )

        val A_5 = arrayOf(
            Among("aa", -1, -1),
            Among("ee", -1, -1),
            Among("ii", -1, -1),
            Among("oo", -1, -1),
            Among("uu", -1, -1),
            Among("\u00E4\u00E4", -1, -1),
            Among("\u00F6\u00F6", -1, -1),
        )

        val A_6 = arrayOf(
            Among("a", -1, 8),
            Among("lla", 0, -1),
            Among("na", 0, -1),
            Among("ssa", 0, -1),
            Among("ta", 0, -1),
            Among("lta", 4, -1),
            Among("sta", 4, -1),
            Among("tta", 4, 2),
            Among("lle", -1, -1),
            Among("ine", -1, -1),
            Among("ksi", -1, -1),
            Among("n", -1, 7),
            Among("han", 11, 1),
            Among("den", 11, -1) { (this as FinnishSnowballStemmer).vi() },
            Among("seen", 11, -1) { (this as FinnishSnowballStemmer).longVowel() },
            Among("hen", 11, 2),
            Among("tten", 11, -1) { (this as FinnishSnowballStemmer).vi() },
            Among("hin", 11, 3),
            Among("siin", 11, -1) { (this as FinnishSnowballStemmer).vi() },
            Among("hon", 11, 4),
            Among("h\u00E4n", 11, 5),
            Among("h\u00F6n", 11, 6),
            Among("\u00E4", -1, 8),
            Among("ll\u00E4", 22, -1),
            Among("n\u00E4", 22, -1),
            Among("ss\u00E4", 22, -1),
            Among("t\u00E4", 22, -1),
            Among("lt\u00E4", 26, -1),
            Among("st\u00E4", 26, -1),
            Among("tt\u00E4", 26, 2),
        )

        val A_7 = arrayOf(
            Among("eja", -1, -1),
            Among("mma", -1, 1),
            Among("imma", 1, -1),
            Among("mpa", -1, 1),
            Among("impa", 3, -1),
            Among("mmi", -1, 1),
            Among("immi", 5, -1),
            Among("mpi", -1, 1),
            Among("impi", 7, -1),
            Among("ej\u00E4", -1, -1),
            Among("mm\u00E4", -1, 1),
            Among("imm\u00E4", 10, -1),
            Among("mp\u00E4", -1, 1),
            Among("imp\u00E4", 12, -1),
        )

        val A_8 = arrayOf(
            Among("i", -1, -1),
            Among("j", -1, -1),
        )

        val A_9 = arrayOf(
            Among("mma", -1, 1),
            Among("imma", 0, -1),
        )

        val G_AEI = charArrayOf(17.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 8.toChar())
        val G_C = charArrayOf(119.toChar(), 223.toChar(), 119.toChar(), 1.toChar())
        val G_V1 = charArrayOf(17.toChar(), 65.toChar(), 16.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 8.toChar(), 0.toChar(), 32.toChar())
        val G_V2 = charArrayOf(17.toChar(), 65.toChar(), 16.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 8.toChar(), 0.toChar(), 32.toChar())
        val G_PARTICLE_END = charArrayOf(17.toChar(), 97.toChar(), 24.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 8.toChar(), 0.toChar(), 32.toChar())
    }
}

/**
 * Snowball stemmer filter for Finnish matching Apache Lucene's `SnowballFilter(FinnishStemmer)`.
 */
public class FinnishStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = FinnishSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Finnish [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [FinnishStemFilter], matching Apache Lucene's `FinnishAnalyzer`.
 */
public class FinnishAnalyzer(
    private val stopWords: Set<String> = FinnishStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        FinnishStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [FinnishAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = FinnishStopWords
    }
}

/**
 * Light stemmer filter for Finnish matching Apache Lucene's `FinnishLightStemFilter`
 * (*Report on CLEF-2003 Monolingual Tracks*, Jacques Savoy).
 */
public class FinnishLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemFinnishLight(token.term))
    }

    internal fun stemFinnishLight(word: String): String {
        var len = word.length
        if (len < 4) return word
        val s = word.toCharArray()

        for (i in 0 until len) {
            when (s[i]) {
                'ä', 'å' -> s[i] = 'a'
                'ö' -> s[i] = 'o'
            }
        }

        len = step1(s, len)
        len = step2(s, len)
        len = step3(s, len)
        len = norm1(s, len)
        len = norm2(s, len)
        return s.concatToString(0, len)
    }

    private fun step1(s: CharArray, len: Int): Int {
        if (len > 8) {
            if (endsWithFi(s, len, "kin")) return step1(s, len - 3)
            if (endsWithFi(s, len, "ko")) return step1(s, len - 2)
        }
        if (len > 11) {
            if (endsWithFi(s, len, "dellinen")) return len - 8
            if (endsWithFi(s, len, "dellisuus")) return len - 9
        }
        return len
    }

    private fun step2(s: CharArray, len: Int): Int {
        if (len > 5) {
            if (endsWithFi(s, len, "lla") || endsWithFi(s, len, "tse") || endsWithFi(s, len, "sti")) return len - 3
            if (endsWithFi(s, len, "ni")) return len - 2
            if (endsWithFi(s, len, "aa")) return len - 1
        }
        return len
    }

    private fun step3(s: CharArray, len: Int): Int {
        if (len > 8) {
            if (endsWithFi(s, len, "nnen")) {
                s[len - 4] = 's'
                return len - 3
            }
            if (endsWithFi(s, len, "ntena")) {
                s[len - 5] = 's'
                return len - 4
            }
            if (endsWithFi(s, len, "tten")) return len - 4
            if (endsWithFi(s, len, "eiden")) return len - 5
        }
        if (len > 6) {
            if (endsWithFi(s, len, "neen") ||
                endsWithFi(s, len, "niin") ||
                endsWithFi(s, len, "seen") ||
                endsWithFi(s, len, "teen") ||
                endsWithFi(s, len, "inen")
            ) {
                return len - 4
            }
            if (s[len - 3] == 'h' && isVowel(s[len - 2]) && s[len - 1] == 'n') return len - 3
            if (endsWithFi(s, len, "den")) {
                s[len - 3] = 's'
                return len - 2
            }
            if (endsWithFi(s, len, "ksen")) {
                s[len - 4] = 's'
                return len - 3
            }
            if (endsWithFi(s, len, "ssa") ||
                endsWithFi(s, len, "sta") ||
                endsWithFi(s, len, "lla") ||
                endsWithFi(s, len, "lta") ||
                endsWithFi(s, len, "tta") ||
                endsWithFi(s, len, "ksi") ||
                endsWithFi(s, len, "lle")
            ) {
                return len - 3
            }
        }
        if (len > 5) {
            if (endsWithFi(s, len, "na") || endsWithFi(s, len, "ne")) return len - 2
            if (endsWithFi(s, len, "nei")) return len - 3
        }
        if (len > 4) {
            if (endsWithFi(s, len, "ja") || endsWithFi(s, len, "ta")) return len - 2
            if (s[len - 1] == 'a') return len - 1
            if (s[len - 1] == 'n' && isVowel(s[len - 2])) return len - 2
            if (s[len - 1] == 'n') return len - 1
        }
        return len
    }

    private fun norm1(s: CharArray, len: Int): Int {
        if (len > 5 && endsWithFi(s, len, "hde")) {
            s[len - 3] = 'k'
            s[len - 2] = 's'
            s[len - 1] = 'i'
        }
        if (len > 4) {
            if (endsWithFi(s, len, "ei") || endsWithFi(s, len, "at")) return len - 2
        }
        if (len > 3) {
            when (s[len - 1]) {
                't', 's', 'j', 'e', 'a', 'i' -> return len - 1
            }
        }
        return len
    }

    private fun norm2(s: CharArray, initialLen: Int): Int {
        var len = initialLen
        if (len > 8) {
            if (s[len - 1] == 'e' || s[len - 1] == 'o' || s[len - 1] == 'u') len--
        }
        if (len > 4) {
            if (s[len - 1] == 'i') len--
            if (len > 4) {
                var ch = s[0]
                var i = 1
                while (i < len) {
                    if (s[i] == ch && (ch == 'k' || ch == 'p' || ch == 't')) {
                        if (i < len - 1) {
                            s.copyInto(s, destinationOffset = i, startIndex = i + 1, endIndex = len)
                        }
                        len--
                    } else {
                        ch = s[i]
                        i++
                    }
                }
            }
        }
        return len
    }

    private fun isVowel(ch: Char): Boolean =
        ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u' || ch == 'y'

    private fun endsWithFi(s: CharArray, len: Int, suffix: String): Boolean {
        if (len < suffix.length) return false
        val offset = len - suffix.length
        for (i in suffix.indices) {
            if (s[offset + i] != suffix[i]) return false
        }
        return true
    }
}
