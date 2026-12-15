package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Hungarian stop words matching Apache Lucene's `HungarianAnalyzer.getDefaultStopSet()`.
 */
public val HungarianStopWords: Set<String> = setOf(
    "a", "ahogy", "ahol", "aki", "akik", "akkor", "alatt", "által", "általában", "amely",
    "amelyek", "amelyekben", "amelyeket", "amelyet", "amelynek", "ami", "amit", "amolyan", "amíg",
    "amikor", "át", "abban", "ahhoz", "annak", "arra", "arról", "az", "azok", "azon", "azt",
    "azzal", "azért", "aztán", "azután", "azonban", "bár", "be", "belül", "benne", "cikk",
    "cikkek", "cikkeket", "csak", "de", "e", "eddig", "egész", "egy", "egyes", "egyetlen",
    "egyéb", "egyik", "egyre", "ekkor", "el", "elég", "ellen", "elő", "először", "előtt", "első",
    "én", "éppen", "ebben", "ehhez", "emilyen", "ennek", "erre", "ez", "ezt", "ezek", "ezen",
    "ezzel", "ezért", "és", "fel", "felé", "hanem", "hiszen", "hogy", "hogyan", "igen", "így",
    "illetve", "ill.", "ill", "ilyen", "ilyenkor", "ison", "ismét", "itt", "jó", "jól", "jobban",
    "kell", "kellett", "keresztül", "keressünk", "ki", "kívül", "között", "közül", "legalább",
    "lehet", "lehetett", "legyen", "lenne", "lenni", "lesz", "lett", "maga", "magát", "majd",
    "már", "más", "másik", "meg", "még", "mellett", "mert", "mely", "melyek", "mi", "mit",
    "míg", "miért", "milyen", "mikor", "minden", "mindent", "mindenki", "mindig", "mint",
    "mintha", "mivel", "most", "nagy", "nagyobb", "nagyon", "ne", "néha", "nekem", "neki",
    "nem", "néhány", "nélkül", "nincs", "olyan", "ott", "össze", "ő", "ők", "őket", "pedig",
    "persze", "rá", "s", "saját", "sem", "semmi", "sok", "sokat", "sokkal", "számára", "szemben",
    "szerint", "szinte", "talán", "tehát", "teljes", "tovább", "továbbá", "több", "úgy",
    "ugyanis", "új", "újabb", "újra", "után", "utána", "utolsó", "vagy", "vagyis", "valaki",
    "valami", "valamint", "való", "vagyok", "van", "vannak", "volt", "voltam", "voltak",
    "voltunk", "vissza", "vele", "viszont", "volna",
)

internal class HungarianSnowballStemmer : SnowballProgram() {
    private var p1 = 0

    private fun markRegions(): Boolean {
        p1 = limit
        val v1 = cursor
        var inLab0 = false
        run lab1@{
            if (!inGrouping(G_V, 97, 369)) return@lab1
            while (true) {
                val v2 = cursor
                if (outGrouping(G_V, 97, 369)) {
                    cursor = v2
                    break
                }
                cursor = v2
                if (cursor >= limit) return@lab1
                cursor++
            }
            val v3 = cursor
            if (findAmong(A_0) == 0) {
                cursor = v3
                if (cursor >= limit) return@lab1
                cursor++
            }
            p1 = cursor
            inLab0 = true
        }
        if (!inLab0) {
            cursor = v1
            if (!outGrouping(G_V, 97, 369)) return false
            while (true) {
                if (inGrouping(G_V, 97, 369)) break
                if (cursor >= limit) return false
                cursor++
            }
            p1 = cursor
        }
        return true
    }

    private fun r1(): Boolean = p1 <= cursor

    private fun vEnding(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_1)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceFrom("a")
            2 -> sliceFrom("e")
        }
        return true
    }

    private fun doubleConsonant(): Boolean {
        val v1 = limit - cursor
        if (findAmongB(A_2) == 0) return false
        cursor = limit - v1
        return true
    }

    private fun undouble(): Boolean {
        if (cursor <= limitBackward) return false
        cursor--
        ket = cursor
        val c = cursor - 1
        if (c < limitBackward) return false
        cursor = c
        bra = cursor
        sliceDel()
        return true
    }

    private fun instrum(): Boolean {
        ket = cursor
        if (findAmongB(A_3) == 0) return false
        bra = cursor
        if (!r1()) return false
        if (!doubleConsonant()) return false
        sliceDel()
        return undouble()
    }

    private fun caseSuffix(): Boolean {
        ket = cursor
        if (findAmongB(A_4) == 0) return false
        bra = cursor
        if (!r1()) return false
        sliceDel()
        return vEnding()
    }

    private fun caseSpecial(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_5)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceFrom("e")
            2 -> sliceFrom("a")
        }
        return true
    }

    private fun caseOther(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_6)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceDel()
            2 -> sliceFrom("a")
            3 -> sliceFrom("e")
        }
        return true
    }

    private fun factive(): Boolean {
        ket = cursor
        if (findAmongB(A_7) == 0) return false
        bra = cursor
        if (!r1()) return false
        if (!doubleConsonant()) return false
        sliceDel()
        return undouble()
    }

    private fun plural(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_8)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceFrom("a")
            2 -> sliceFrom("e")
            3 -> sliceDel()
        }
        return true
    }

    private fun owned(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_9)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceDel()
            2 -> sliceFrom("e")
            3 -> sliceFrom("a")
        }
        return true
    }

    private fun singOwner(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_10)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceDel()
            2 -> sliceFrom("a")
            3 -> sliceFrom("e")
        }
        return true
    }

    private fun plurOwner(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_11)
        if (amongVar == 0) return false
        bra = cursor
        if (!r1()) return false
        when (amongVar) {
            1 -> sliceDel()
            2 -> sliceFrom("a")
            3 -> sliceFrom("e")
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
        instrum()
        cursor = limit - v2
        val v3 = limit - cursor
        caseSuffix()
        cursor = limit - v3
        val v4 = limit - cursor
        caseSpecial()
        cursor = limit - v4
        val v5 = limit - cursor
        caseOther()
        cursor = limit - v5
        val v6 = limit - cursor
        factive()
        cursor = limit - v6
        val v7 = limit - cursor
        owned()
        cursor = limit - v7
        val v8 = limit - cursor
        singOwner()
        cursor = limit - v8
        val v9 = limit - cursor
        plurOwner()
        cursor = limit - v9
        val v10 = limit - cursor
        plural()
        cursor = limit - v10
        cursor = limitBackward
        return true
    }

    private companion object {
        val A_0 = arrayOf(
            Among("cs", -1, -1),
            Among("dzs", -1, -1),
            Among("gy", -1, -1),
            Among("ly", -1, -1),
            Among("ny", -1, -1),
            Among("sz", -1, -1),
            Among("ty", -1, -1),
            Among("zs", -1, -1),
        )

        val A_1 = arrayOf(
            Among("\u00E1", -1, 1),
            Among("\u00E9", -1, 2),
        )

        val A_2 = arrayOf(
            Among("bb", -1, -1),
            Among("cc", -1, -1),
            Among("dd", -1, -1),
            Among("ff", -1, -1),
            Among("gg", -1, -1),
            Among("jj", -1, -1),
            Among("kk", -1, -1),
            Among("ll", -1, -1),
            Among("mm", -1, -1),
            Among("nn", -1, -1),
            Among("pp", -1, -1),
            Among("rr", -1, -1),
            Among("ccs", -1, -1),
            Among("ss", -1, -1),
            Among("zzs", -1, -1),
            Among("tt", -1, -1),
            Among("vv", -1, -1),
            Among("ggy", -1, -1),
            Among("lly", -1, -1),
            Among("nny", -1, -1),
            Among("tty", -1, -1),
            Among("ssz", -1, -1),
            Among("zz", -1, -1),
        )

        val A_3 = arrayOf(
            Among("al", -1, 1),
            Among("el", -1, 1),
        )

        val A_4 = arrayOf(
            Among("ba", -1, -1),
            Among("ra", -1, -1),
            Among("be", -1, -1),
            Among("re", -1, -1),
            Among("ig", -1, -1),
            Among("nak", -1, -1),
            Among("nek", -1, -1),
            Among("val", -1, -1),
            Among("vel", -1, -1),
            Among("ul", -1, -1),
            Among("n\u00E1l", -1, -1),
            Among("n\u00E9l", -1, -1),
            Among("b\u00F3l", -1, -1),
            Among("r\u00F3l", -1, -1),
            Among("t\u00F3l", -1, -1),
            Among("\u00FCl", -1, -1),
            Among("b\u0151l", -1, -1),
            Among("r\u0151l", -1, -1),
            Among("t\u0151l", -1, -1),
            Among("n", -1, -1),
            Among("an", 19, -1),
            Among("ban", 20, -1),
            Among("en", 19, -1),
            Among("ben", 22, -1),
            Among("k\u00E9ppen", 22, -1),
            Among("on", 19, -1),
            Among("\u00F6n", 19, -1),
            Among("k\u00E9pp", -1, -1),
            Among("kor", -1, -1),
            Among("t", -1, -1),
            Among("at", 29, -1),
            Among("et", 29, -1),
            Among("k\u00E9nt", 29, -1),
            Among("ank\u00E9nt", 32, -1),
            Among("enk\u00E9nt", 32, -1),
            Among("onk\u00E9nt", 32, -1),
            Among("ot", 29, -1),
            Among("\u00E9rt", 29, -1),
            Among("\u00F6t", 29, -1),
            Among("hez", -1, -1),
            Among("hoz", -1, -1),
            Among("h\u00F6z", -1, -1),
            Among("v\u00E1", -1, -1),
            Among("v\u00E9", -1, -1),
        )

        val A_5 = arrayOf(
            Among("\u00E1n", -1, 2),
            Among("\u00E9n", -1, 1),
            Among("\u00E1nk\u00E9nt", -1, 2),
        )

        val A_6 = arrayOf(
            Among("stul", -1, 1),
            Among("astul", 0, 1),
            Among("\u00E1stul", 0, 2),
            Among("st\u00FCl", -1, 1),
            Among("est\u00FCl", 3, 1),
            Among("\u00E9st\u00FCl", 3, 3),
        )

        val A_7 = arrayOf(
            Among("\u00E1", -1, 1),
            Among("\u00E9", -1, 1),
        )

        val A_8 = arrayOf(
            Among("k", -1, 3),
            Among("ak", 0, 3),
            Among("ek", 0, 3),
            Among("ok", 0, 3),
            Among("\u00E1k", 0, 1),
            Among("\u00E9k", 0, 2),
            Among("\u00F6k", 0, 3),
        )

        val A_9 = arrayOf(
            Among("\u00E9i", -1, 1),
            Among("\u00E1\u00E9i", 0, 3),
            Among("\u00E9\u00E9i", 0, 2),
            Among("\u00E9", -1, 1),
            Among("k\u00E9", 3, 1),
            Among("ak\u00E9", 4, 1),
            Among("ek\u00E9", 4, 1),
            Among("ok\u00E9", 4, 1),
            Among("\u00E1k\u00E9", 4, 3),
            Among("\u00E9k\u00E9", 4, 2),
            Among("\u00F6k\u00E9", 4, 1),
            Among("\u00E9\u00E9", 3, 2),
        )

        val A_10 = arrayOf(
            Among("a", -1, 1),
            Among("ja", 0, 1),
            Among("d", -1, 1),
            Among("ad", 2, 1),
            Among("ed", 2, 1),
            Among("od", 2, 1),
            Among("\u00E1d", 2, 2),
            Among("\u00E9d", 2, 3),
            Among("\u00F6d", 2, 1),
            Among("e", -1, 1),
            Among("je", 9, 1),
            Among("nk", -1, 1),
            Among("unk", 11, 1),
            Among("\u00E1nk", 11, 2),
            Among("\u00E9nk", 11, 3),
            Among("\u00FCnk", 11, 1),
            Among("uk", -1, 1),
            Among("juk", 16, 1),
            Among("\u00E1juk", 17, 2),
            Among("\u00FCk", -1, 1),
            Among("j\u00FCk", 19, 1),
            Among("\u00E9j\u00FCk", 20, 3),
            Among("m", -1, 1),
            Among("am", 22, 1),
            Among("em", 22, 1),
            Among("om", 22, 1),
            Among("\u00E1m", 22, 2),
            Among("\u00E9m", 22, 3),
            Among("o", -1, 1),
            Among("\u00E1", -1, 2),
            Among("\u00E9", -1, 3),
        )

        val A_11 = arrayOf(
            Among("id", -1, 1),
            Among("aid", 0, 1),
            Among("jaid", 1, 1),
            Among("eid", 0, 1),
            Among("jeid", 3, 1),
            Among("\u00E1id", 0, 2),
            Among("\u00E9id", 0, 3),
            Among("i", -1, 1),
            Among("ai", 7, 1),
            Among("jai", 8, 1),
            Among("ei", 7, 1),
            Among("jei", 10, 1),
            Among("\u00E1i", 7, 2),
            Among("\u00E9i", 7, 3),
            Among("itek", -1, 1),
            Among("eitek", 14, 1),
            Among("jeitek", 15, 1),
            Among("\u00E9itek", 14, 3),
            Among("ik", -1, 1),
            Among("aik", 18, 1),
            Among("jaik", 19, 1),
            Among("eik", 18, 1),
            Among("jeik", 21, 1),
            Among("\u00E1ik", 18, 2),
            Among("\u00E9ik", 18, 3),
            Among("ink", -1, 1),
            Among("aink", 25, 1),
            Among("jaink", 26, 1),
            Among("eink", 25, 1),
            Among("jeink", 28, 1),
            Among("\u00E1ink", 25, 2),
            Among("\u00E9ink", 25, 3),
            Among("aitok", -1, 1),
            Among("jaitok", 32, 1),
            Among("\u00E1itok", -1, 2),
            Among("im", -1, 1),
            Among("aim", 35, 1),
            Among("jaim", 36, 1),
            Among("eim", 35, 1),
            Among("jeim", 38, 1),
            Among("\u00E1im", 35, 2),
            Among("\u00E9im", 35, 3),
        )

        val G_V = charArrayOf(
            17.toChar(), 65.toChar(), 16.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(),
            0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(),
            0.toChar(), 0.toChar(), 1.toChar(), 17.toChar(), 36.toChar(), 10.toChar(), 0.toChar(),
            0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 0.toChar(),
            0.toChar(), 0.toChar(), 1.toChar(), 0.toChar(), 0.toChar(), 0.toChar(), 1.toChar(),
        )
    }
}

/**
 * Snowball stemmer filter for Hungarian matching Apache Lucene's
 * `SnowballFilter(HungarianStemmer)`.
 */
public class HungarianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = HungarianSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Hungarian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [HungarianStemFilter], matching Apache Lucene's `HungarianAnalyzer`.
 */
public class HungarianAnalyzer(
    private val stopWords: Set<String> = HungarianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        HungarianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [HungarianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = HungarianStopWords
    }
}

/**
 * Light stemmer filter for Hungarian matching Apache Lucene's `HungarianLightStemFilter`
 * (UniNE algorithm by Jacques Savoy).
 */
public class HungarianLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemHungarianLight(token.term))
    }

    internal fun stemHungarianLight(word: String): String {
        val s = word.toCharArray()
        var len = s.size
        for (i in 0 until len) {
            s[i] = when (s[i]) {
                'á' -> 'a'
                'ë', 'é' -> 'e'
                'í' -> 'i'
                'ó', 'ő', 'õ', 'ö' -> 'o'
                'ú', 'ű', 'ũ', 'û', 'ü' -> 'u'
                else -> s[i]
            }
        }
        len = removeCase(s, len)
        len = removePossessive(s, len)
        len = removePlural(s, len)
        len = normalize(s, len)
        return s.concatToString(0, len)
    }

    private fun removeCase(s: CharArray, len: Int): Int {
        if (len > 6 && endsWithHu(s, len, "kent")) return len - 4
        if (len > 5) {
            if (endsWithHu(s, len, "nak") ||
                endsWithHu(s, len, "nek") ||
                endsWithHu(s, len, "val") ||
                endsWithHu(s, len, "vel") ||
                endsWithHu(s, len, "ert") ||
                endsWithHu(s, len, "rol") ||
                endsWithHu(s, len, "ban") ||
                endsWithHu(s, len, "ben") ||
                endsWithHu(s, len, "bol") ||
                endsWithHu(s, len, "nal") ||
                endsWithHu(s, len, "nel") ||
                endsWithHu(s, len, "hoz") ||
                endsWithHu(s, len, "hez") ||
                endsWithHu(s, len, "tol")
            ) {
                return len - 3
            }
            if (endsWithHu(s, len, "al") || endsWithHu(s, len, "el")) {
                if (!isVowel(s[len - 3]) && s[len - 3] == s[len - 4]) return len - 3
            }
        }
        if (len > 4) {
            if (endsWithHu(s, len, "at") ||
                endsWithHu(s, len, "et") ||
                endsWithHu(s, len, "ot") ||
                endsWithHu(s, len, "va") ||
                endsWithHu(s, len, "ve") ||
                endsWithHu(s, len, "ra") ||
                endsWithHu(s, len, "re") ||
                endsWithHu(s, len, "ba") ||
                endsWithHu(s, len, "be") ||
                endsWithHu(s, len, "ul") ||
                endsWithHu(s, len, "ig")
            ) {
                return len - 2
            }
            if ((endsWithHu(s, len, "on") || endsWithHu(s, len, "en")) && !isVowel(s[len - 3])) {
                return len - 2
            }
            when (s[len - 1]) {
                't', 'n' -> return len - 1
                'a', 'e' -> if (s[len - 2] == s[len - 3] && !isVowel(s[len - 2])) return len - 2
            }
        }
        return len
    }

    private fun removePossessive(s: CharArray, len: Int): Int {
        if (len > 6) {
            if (!isVowel(s[len - 5]) && (
                    endsWithHu(s, len, "atok") ||
                        endsWithHu(s, len, "otok") ||
                        endsWithHu(s, len, "etek")
                    )
            ) {
                return len - 4
            }
            if (endsWithHu(s, len, "itek") || endsWithHu(s, len, "itok")) return len - 4
        }
        if (len > 5) {
            if (!isVowel(s[len - 4]) && (
                    endsWithHu(s, len, "unk") ||
                        endsWithHu(s, len, "tok") ||
                        endsWithHu(s, len, "tek")
                    )
            ) {
                return len - 3
            }
            if (isVowel(s[len - 4]) && endsWithHu(s, len, "juk")) return len - 3
            if (endsWithHu(s, len, "ink")) return len - 3
        }
        if (len > 4) {
            if (!isVowel(s[len - 3]) && (
                    endsWithHu(s, len, "am") ||
                        endsWithHu(s, len, "em") ||
                        endsWithHu(s, len, "om") ||
                        endsWithHu(s, len, "ad") ||
                        endsWithHu(s, len, "ed") ||
                        endsWithHu(s, len, "od") ||
                        endsWithHu(s, len, "uk")
                    )
            ) {
                return len - 2
            }
            if (isVowel(s[len - 3]) && (
                    endsWithHu(s, len, "nk") ||
                        endsWithHu(s, len, "ja") ||
                        endsWithHu(s, len, "je")
                    )
            ) {
                return len - 2
            }
            if (endsWithHu(s, len, "im") || endsWithHu(s, len, "id") || endsWithHu(s, len, "ik")) {
                return len - 2
            }
        }
        if (len > 3) {
            when (s[len - 1]) {
                'a', 'e' -> if (!isVowel(s[len - 2])) return len - 1
                'm', 'd' -> if (isVowel(s[len - 2])) return len - 1
                'i' -> return len - 1
            }
        }
        return len
    }

    private fun removePlural(s: CharArray, len: Int): Int {
        if (len > 3 && s[len - 1] == 'k') {
            return when (s[len - 2]) {
                'a', 'o', 'e' -> if (len > 4) len - 2 else len - 1
                else -> len - 1
            }
        }
        return len
    }

    private fun normalize(s: CharArray, len: Int): Int {
        if (len > 3) {
            when (s[len - 1]) {
                'a', 'e', 'i', 'o' -> return len - 1
            }
        }
        return len
    }

    private fun isVowel(ch: Char): Boolean =
        ch == 'a' || ch == 'e' || ch == 'i' || ch == 'o' || ch == 'u' || ch == 'y'

    private fun endsWithHu(s: CharArray, len: Int, suffix: String): Boolean {
        if (len < suffix.length) return false
        val offset = len - suffix.length
        for (i in suffix.indices) {
            if (s[offset + i] != suffix[i]) return false
        }
        return true
    }
}
