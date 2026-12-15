package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token

/**
 * Default Russian stop words matching Apache Lucene's `RussianAnalyzer.getDefaultStopSet()`.
 */
public val RussianStopWords: Set<String> = setOf(
    "и", "в", "во", "не", "что", "он", "на", "я", "с", "со", "как", "а", "то", "все", "она", "так",
    "его", "но", "да", "ты", "к", "у", "же", "вы", "за", "бы", "по", "только", "ее", "мне", "было",
    "вот", "от", "меня", "еще", "нет", "о", "из", "ему", "теперь", "когда", "даже", "ну", "вдруг",
    "ли", "если", "уже", "или", "ни", "быть", "был", "него", "до", "вас", "нибудь", "опять", "уж",
    "вам", "сказал", "ведь", "там", "потом", "себя", "ничего", "ей", "может", "они", "тут", "где",
    "есть", "надо", "ней", "для", "мы", "тебя", "их", "чем", "была", "сам", "чтоб", "без", "будто",
    "человек", "чего", "раз", "тоже", "себе", "под", "жизнь", "будет", "ж", "тогда", "кто", "этот",
    "говорил", "того", "потому", "этого", "какой", "совсем", "ним", "здесь", "этом", "один",
    "почти", "мой", "тем", "чтобы", "нее", "кажется", "сейчас", "были", "куда", "зачем", "сказать",
    "всех", "никогда", "сегодня", "можно", "при", "наконец", "два", "об", "другой", "хоть",
    "после", "над", "больше", "тот", "через", "эти", "нас", "про", "всего", "них", "какая",
    "много", "разве", "сказала", "три", "эту", "моя", "впрочем", "хорошо", "свою", "этой",
    "перед", "иногда", "лучше", "чуть", "том", "нельзя", "такой", "им", "более", "всегда",
    "конечно", "всю", "между",
)

internal class RussianSnowballStemmer : SnowballProgram() {
    private var p2 = 0
    private var pV = 0

    private fun markRegions() {
        pV = limit
        p2 = limit
        val v1 = cursor
        run lab0@{
            if (!goOutGrouping(G_V, 1072, 1103)) return@lab0
            cursor++
            pV = cursor
            if (!goInGrouping(G_V, 1072, 1103)) return@lab0
            cursor++
            if (!goOutGrouping(G_V, 1072, 1103)) return@lab0
            cursor++
            if (!goInGrouping(G_V, 1072, 1103)) return@lab0
            cursor++
            p2 = cursor
        }
        cursor = v1
    }

    private fun r2(): Boolean = p2 <= cursor

    private fun perfectiveGerund(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_0)
        if (amongVar == 0) return false
        bra = cursor
        when (amongVar) {
            1 -> {
                run lab0@{
                    val v1 = limit - cursor
                    run lab1@{
                        if (!eqSB("\u0430")) return@lab1
                        return@lab0
                    }
                    cursor = limit - v1
                    if (!eqSB("\u044F")) return false
                }
                sliceDel()
            }
            2 -> sliceDel()
        }
        return true
    }

    private fun adjective(): Boolean {
        ket = cursor
        if (findAmongB(A_1) == 0) return false
        bra = cursor
        sliceDel()
        return true
    }

    private fun adjectival(): Boolean {
        if (!adjective()) return false
        val v1 = limit - cursor
        run lab0@{
            ket = cursor
            val amongVar = findAmongB(A_2)
            if (amongVar == 0) {
                cursor = limit - v1
                return@lab0
            }
            bra = cursor
            when (amongVar) {
                1 -> {
                    run lab1@{
                        val v2 = limit - cursor
                        run lab2@{
                            if (!eqSB("\u0430")) return@lab2
                            return@lab1
                        }
                        cursor = limit - v2
                        if (!eqSB("\u044F")) {
                            cursor = limit - v1
                            return@lab0
                        }
                    }
                    sliceDel()
                }
                2 -> sliceDel()
            }
        }
        return true
    }

    private fun reflexive(): Boolean {
        ket = cursor
        if (findAmongB(A_3) == 0) return false
        bra = cursor
        sliceDel()
        return true
    }

    private fun verb(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_4)
        if (amongVar == 0) return false
        bra = cursor
        when (amongVar) {
            1 -> {
                run lab0@{
                    val v1 = limit - cursor
                    run lab1@{
                        if (!eqSB("\u0430")) return@lab1
                        return@lab0
                    }
                    cursor = limit - v1
                    if (!eqSB("\u044F")) return false
                }
                sliceDel()
            }
            2 -> sliceDel()
        }
        return true
    }

    private fun noun(): Boolean {
        ket = cursor
        if (findAmongB(A_5) == 0) return false
        bra = cursor
        sliceDel()
        return true
    }

    private fun derivational(): Boolean {
        ket = cursor
        if (findAmongB(A_6) == 0) return false
        bra = cursor
        if (!r2()) return false
        sliceDel()
        return true
    }

    private fun tidyUp(): Boolean {
        ket = cursor
        val amongVar = findAmongB(A_7)
        if (amongVar == 0) return false
        bra = cursor
        when (amongVar) {
            1 -> {
                sliceDel()
                ket = cursor
                if (!eqSB("\u043D")) return false
                bra = cursor
                if (!eqSB("\u043D")) return false
                sliceDel()
            }
            2 -> {
                if (!eqSB("\u043D")) return false
                sliceDel()
            }
            3 -> sliceDel()
        }
        return true
    }

    override fun stem(): Boolean {
        val v1 = cursor
        while (true) {
            val v2 = cursor
            var matchedYo = false
            while (true) {
                val v3 = cursor
                bra = cursor
                if (eqS("\u0451")) {
                    ket = cursor
                    cursor = v3
                    matchedYo = true
                    break
                }
                cursor = v3
                if (cursor >= limit) break
                cursor++
            }
            if (!matchedYo) {
                cursor = v2
                break
            }
            sliceFrom("\u0435")
        }
        cursor = v1
        markRegions()
        limitBackward = cursor
        cursor = limit
        if (cursor < pV) return false
        val v4 = limitBackward
        limitBackward = pV
        val v5 = limit - cursor
        run lab4@{
            run lab5@{
                val v6 = limit - cursor
                if (perfectiveGerund()) return@lab5
                cursor = limit - v6
                val v7 = limit - cursor
                if (!reflexive()) {
                    cursor = limit - v7
                }
                val v8 = limit - cursor
                if (adjectival()) return@lab5
                cursor = limit - v8
                if (verb()) return@lab5
                cursor = limit - v8
                if (!noun()) return@lab4
            }
        }
        cursor = limit - v5
        val v9 = limit - cursor
        ket = cursor
        if (!eqSB("\u0438")) {
            cursor = limit - v9
        } else {
            bra = cursor
            sliceDel()
        }
        val v10 = limit - cursor
        derivational()
        cursor = limit - v10
        val v11 = limit - cursor
        tidyUp()
        cursor = limit - v11
        limitBackward = v4
        cursor = limitBackward
        return true
    }

    private companion object {
        val G_V = charArrayOf(33.toChar(), 65.toChar(), 8.toChar(), 232.toChar())

        val A_0 = arrayOf(
            Among("\u0432", -1, 1),
            Among("\u0438\u0432", 0, 2),
            Among("\u044B\u0432", 0, 2),
            Among("\u0432\u0448\u0438", -1, 1),
            Among("\u0438\u0432\u0448\u0438", 3, 2),
            Among("\u044B\u0432\u0448\u0438", 3, 2),
            Among("\u0432\u0448\u0438\u0441\u044C", -1, 1),
            Among("\u0438\u0432\u0448\u0438\u0441\u044C", 6, 2),
            Among("\u044B\u0432\u0448\u0438\u0441\u044C", 6, 2),
        )

        val A_1 = arrayOf(
            Among("\u0435\u0435", -1, 1),
            Among("\u0438\u0435", -1, 1),
            Among("\u043E\u0435", -1, 1),
            Among("\u044B\u0435", -1, 1),
            Among("\u0438\u043C\u0438", -1, 1),
            Among("\u044B\u043C\u0438", -1, 1),
            Among("\u0435\u0439", -1, 1),
            Among("\u0438\u0439", -1, 1),
            Among("\u043E\u0439", -1, 1),
            Among("\u044B\u0439", -1, 1),
            Among("\u0435\u043C", -1, 1),
            Among("\u0438\u043C", -1, 1),
            Among("\u043E\u043C", -1, 1),
            Among("\u044B\u043C", -1, 1),
            Among("\u0435\u0433\u043E", -1, 1),
            Among("\u043E\u0433\u043E", -1, 1),
            Among("\u0435\u043C\u0443", -1, 1),
            Among("\u043E\u043C\u0443", -1, 1),
            Among("\u0438\u0445", -1, 1),
            Among("\u044B\u0445", -1, 1),
            Among("\u0435\u044E", -1, 1),
            Among("\u043E\u044E", -1, 1),
            Among("\u0443\u044E", -1, 1),
            Among("\u044E\u044E", -1, 1),
            Among("\u0430\u044F", -1, 1),
            Among("\u044F\u044F", -1, 1),
        )

        val A_2 = arrayOf(
            Among("\u0435\u043C", -1, 1),
            Among("\u043D\u043D", -1, 1),
            Among("\u0432\u0448", -1, 1),
            Among("\u0438\u0432\u0448", 2, 2),
            Among("\u044B\u0432\u0448", 2, 2),
            Among("\u0449", -1, 1),
            Among("\u044E\u0449", 5, 1),
            Among("\u0443\u044E\u0449", 6, 2),
        )

        val A_3 = arrayOf(
            Among("\u0441\u044C", -1, 1),
            Among("\u0441\u044F", -1, 1),
        )

        val A_4 = arrayOf(
            Among("\u043B\u0430", -1, 1),
            Among("\u0438\u043B\u0430", 0, 2),
            Among("\u044B\u043B\u0430", 0, 2),
            Among("\u043D\u0430", -1, 1),
            Among("\u0435\u043D\u0430", 3, 2),
            Among("\u0435\u0442\u0435", -1, 1),
            Among("\u0438\u0442\u0435", -1, 2),
            Among("\u0439\u0442\u0435", -1, 1),
            Among("\u0435\u0439\u0442\u0435", 7, 2),
            Among("\u0443\u0439\u0442\u0435", 7, 2),
            Among("\u043B\u0438", -1, 1),
            Among("\u0438\u043B\u0438", 10, 2),
            Among("\u044B\u043B\u0438", 10, 2),
            Among("\u0439", -1, 1),
            Among("\u0435\u0439", 13, 2),
            Among("\u0443\u0439", 13, 2),
            Among("\u043B", -1, 1),
            Among("\u0438\u043B", 16, 2),
            Among("\u044B\u043B", 16, 2),
            Among("\u0435\u043C", -1, 1),
            Among("\u0438\u043C", -1, 2),
            Among("\u044B\u043C", -1, 2),
            Among("\u043D", -1, 1),
            Among("\u0435\u043D", 22, 2),
            Among("\u043B\u043E", -1, 1),
            Among("\u0438\u043B\u043E", 24, 2),
            Among("\u044B\u043B\u043E", 24, 2),
            Among("\u043D\u043E", -1, 1),
            Among("\u0435\u043D\u043E", 27, 2),
            Among("\u043D\u043D\u043E", 27, 1),
            Among("\u0435\u0442", -1, 1),
            Among("\u0443\u0435\u0442", 30, 2),
            Among("\u0438\u0442", -1, 2),
            Among("\u044B\u0442", -1, 2),
            Among("\u044E\u0442", -1, 1),
            Among("\u0443\u044E\u0442", 34, 2),
            Among("\u044F\u0442", -1, 2),
            Among("\u043D\u044B", -1, 1),
            Among("\u0435\u043D\u044B", 37, 2),
            Among("\u0442\u044C", -1, 1),
            Among("\u0438\u0442\u044C", 39, 2),
            Among("\u044B\u0442\u044C", 39, 2),
            Among("\u0435\u0448\u044C", -1, 1),
            Among("\u0438\u0448\u044C", -1, 2),
            Among("\u044E", -1, 2),
            Among("\u0443\u044E", 44, 2),
        )

        val A_5 = arrayOf(
            Among("\u0430", -1, 1),
            Among("\u0435\u0432", -1, 1),
            Among("\u043E\u0432", -1, 1),
            Among("\u0435", -1, 1),
            Among("\u0438\u0435", 3, 1),
            Among("\u044C\u0435", 3, 1),
            Among("\u0438", -1, 1),
            Among("\u0435\u0438", 6, 1),
            Among("\u0438\u0438", 6, 1),
            Among("\u0430\u043C\u0438", 6, 1),
            Among("\u044F\u043C\u0438", 6, 1),
            Among("\u0438\u044F\u043C\u0438", 10, 1),
            Among("\u0439", -1, 1),
            Among("\u0435\u0439", 12, 1),
            Among("\u0438\u0435\u0439", 13, 1),
            Among("\u0438\u0439", 12, 1),
            Among("\u043E\u0439", 12, 1),
            Among("\u0430\u043C", -1, 1),
            Among("\u0435\u043C", -1, 1),
            Among("\u0438\u0435\u043C", 18, 1),
            Among("\u043E\u043C", -1, 1),
            Among("\u044F\u043C", -1, 1),
            Among("\u0438\u044F\u043C", 21, 1),
            Among("\u043E", -1, 1),
            Among("\u0443", -1, 1),
            Among("\u0430\u0445", -1, 1),
            Among("\u044F\u0445", -1, 1),
            Among("\u0438\u044F\u0445", 26, 1),
            Among("\u044B", -1, 1),
            Among("\u044C", -1, 1),
            Among("\u044E", -1, 1),
            Among("\u0438\u044E", 30, 1),
            Among("\u044C\u044E", 30, 1),
            Among("\u044F", -1, 1),
            Among("\u0438\u044F", 33, 1),
            Among("\u044C\u044F", 33, 1),
        )

        val A_6 = arrayOf(
            Among("\u043E\u0441\u0442", -1, 1),
            Among("\u043E\u0441\u0442\u044C", -1, 1),
        )

        val A_7 = arrayOf(
            Among("\u0435\u0439\u0448\u0435", -1, 1),
            Among("\u043D", -1, 2),
            Among("\u0435\u0439\u0448", -1, 1),
            Among("\u044C", -1, 3),
        )
    }
}

/**
 * Snowball stemmer filter for Russian matching Apache Lucene's `SnowballFilter(RussianStemmer)`.
 */
public class RussianStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    private val stemmer = RussianSnowballStemmer()

    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemmer.stemWord(token.term))
    }
}

/**
 * Russian [Analyzer]: [Uax29StandardTokenizer] -> [LowerCaseFilter] -> [StopFilter] ->
 * [RussianStemFilter], matching Apache Lucene's `RussianAnalyzer`.
 */
public class RussianAnalyzer(
    private val stopWords: Set<String> = RussianStopWords,
    private val stemExclusions: Set<String> = emptySet(),
) : Analyzer {
    private val chain = AnalyzerChain(
        Uax29StandardTokenizer,
        LowerCaseFilter,
        StopFilter(stopWords),
        RussianStemFilter(stemExclusions),
    )

    override fun tokenize(fieldName: String, text: String): List<Token> = chain.tokenize(fieldName, text)

    public companion object {
        /** Returns the default stopword set for [RussianAnalyzer]. */
        public fun getDefaultStopSet(): Set<String> = RussianStopWords
    }
}

/**
 * Light stemmer filter for Russian matching Apache Lucene's `RussianLightStemFilter`
 * (*Indexing and Searching Strategies for the Russian Language*, Dolamic and Savoy).
 */
public class RussianLightStemFilter(
    private val exclusions: Set<String> = emptySet(),
) : TokenFilter {
    override fun filter(tokens: List<Token>): List<Token> = tokens.map { token ->
        if (token.term in exclusions) token else token.copy(term = stemRussianLight(token.term))
    }

    internal fun stemRussianLight(word: String): String {
        var len = removeCase(word, word.length)
        len = normalize(word, len)
        return word.substring(0, len)
    }

    private fun normalize(s: String, len: Int): Int {
        if (len > 3) {
            when (s[len - 1]) {
                'ь', 'и' -> return len - 1
                'н' -> if (s[len - 2] == 'н') return len - 1
            }
        }
        return len
    }

    private fun removeCase(s: String, len: Int): Int {
        if (len > 6 && (endsWithRu(s, len, "иями") || endsWithRu(s, len, "оями"))) return len - 4
        if (len > 5 && (
                endsWithRu(s, len, "иям") ||
                    endsWithRu(s, len, "иях") ||
                    endsWithRu(s, len, "оях") ||
                    endsWithRu(s, len, "ями") ||
                    endsWithRu(s, len, "оям") ||
                    endsWithRu(s, len, "оьв") ||
                    endsWithRu(s, len, "ами") ||
                    endsWithRu(s, len, "его") ||
                    endsWithRu(s, len, "ему") ||
                    endsWithRu(s, len, "ери") ||
                    endsWithRu(s, len, "ими") ||
                    endsWithRu(s, len, "ого") ||
                    endsWithRu(s, len, "ому") ||
                    endsWithRu(s, len, "ыми") ||
                    endsWithRu(s, len, "оев")
                )
        ) {
            return len - 3
        }
        if (len > 4 && (
                endsWithRu(s, len, "ая") ||
                    endsWithRu(s, len, "яя") ||
                    endsWithRu(s, len, "ях") ||
                    endsWithRu(s, len, "юю") ||
                    endsWithRu(s, len, "ах") ||
                    endsWithRu(s, len, "ею") ||
                    endsWithRu(s, len, "их") ||
                    endsWithRu(s, len, "ия") ||
                    endsWithRu(s, len, "ию") ||
                    endsWithRu(s, len, "ьв") ||
                    endsWithRu(s, len, "ою") ||
                    endsWithRu(s, len, "ую") ||
                    endsWithRu(s, len, "ям") ||
                    endsWithRu(s, len, "ых") ||
                    endsWithRu(s, len, "ея") ||
                    endsWithRu(s, len, "ам") ||
                    endsWithRu(s, len, "ем") ||
                    endsWithRu(s, len, "ей") ||
                    endsWithRu(s, len, "ём") ||
                    endsWithRu(s, len, "ев") ||
                    endsWithRu(s, len, "ий") ||
                    endsWithRu(s, len, "им") ||
                    endsWithRu(s, len, "ое") ||
                    endsWithRu(s, len, "ой") ||
                    endsWithRu(s, len, "ом") ||
                    endsWithRu(s, len, "ов") ||
                    endsWithRu(s, len, "ые") ||
                    endsWithRu(s, len, "ый") ||
                    endsWithRu(s, len, "ым") ||
                    endsWithRu(s, len, "ми")
                )
        ) {
            return len - 2
        }
        if (len > 3) {
            when (s[len - 1]) {
                'а', 'е', 'и', 'о', 'у', 'й', 'ы', 'я', 'ь' -> return len - 1
            }
        }
        return len
    }

    private fun endsWithRu(s: String, len: Int, suffix: String): Boolean =
        len >= suffix.length && s.regionMatches(len - suffix.length, suffix, 0, suffix.length, ignoreCase = false)
}
