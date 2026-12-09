package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals

class Uax29AndLanguagesTest {
    @Test
    fun uax29StandardTokenizerHandlesContractionsNumbersIdentifiersCjkThaiAndEmoji() {
        assertEquals(
            listOf("don't", "dog's", "3.14", "1,000.50", "http_v2", "snake_case_123"),
            Uax29StandardTokenizer.tokenize("body", "don't dog's 3.14 1,000.50 http_v2 snake_case_123").map { it.term },
        )

        // Trailing punctuation is not part of tokens; abbreviations keep internal dots.
        assertEquals(
            listOf("U.S.A", "test"),
            Uax29StandardTokenizer.tokenize("body", "U.S.A. test.").map { it.term },
        )

        // Han & Hiragana split per char; Katakana & Hangul group runs; Thai complex context groups runs.
        assertEquals(
            listOf("東", "京", "タワー", "こ", "ん", "に", "ち", "は", "한국어", "ภาษาไทย"),
            Uax29StandardTokenizer.tokenize("body", "東京タワー こんにちは 한국어 ภาษาไทย").map { it.term },
        )

        // Emoji ZWJ sequence & flag pair
        assertEquals(
            listOf("🚀", "🇺🇸", "👨‍👩‍👧‍👦"),
            Uax29StandardTokenizer.tokenize("body", "🚀 🇺🇸 👨‍👩‍👧‍👦").map { it.term },
        )

        // UnicodeStandardAnalyzer folds case & preserves UAX#29 segmentation
        assertEquals(
            listOf("o'brien's", "3.14", "http_v2"),
            UnicodeStandardAnalyzer.tokenize("body", "O'Brien's 3.14 HTTP_v2").map { it.term },
        )
    }

    @Test
    fun englishAnalyzerPreservesContractionsAndStripsPossessives() {
        val analyzer = EnglishAnalyzer()
        val tokens = analyzer.tokenize("body", "The dog's bone doesn't belong to cats")
        assertEquals(listOf("dog", "bone", "doesn't", "belong", "cat"), tokens.map { it.term })
        // 'the' at 0 and 'to' at 5 removed -> positions [1, 2, 3, 4, 6]
        assertEquals(listOf(1, 2, 3, 4, 6), tokens.map { it.position })
    }

    @Test
    fun frenchGermanAndSpanishAnalyzersStripStopsElideNormalizeAndStem() {
        val fr = FrenchAnalyzer()
        val frTerms = fr.tokenize("body", "L'arbre d'eau et les maisons blanches").map { it.term }
        assertEquals(listOf("arbr", "eau", "maison", "blanch"), frTerms)

        val de = GermanAnalyzer()
        val deTerms = de.tokenize("body", "Die großen Häuser in der Straße").map { it.term }
        assertEquals(listOf("gross", "haus", "strass"), deTerms)

        val es = SpanishAnalyzer()
        val esTerms = es.tokenize("body", "Los árboles rápidos y las luces claras").map { it.term }
        assertEquals(listOf("arbol", "rapid", "luz", "clar"), esTerms)

        // Exclusions skip stemming
        assertEquals(listOf("maisons"), FrenchAnalyzer(stemExclusions = setOf("maisons")).tokenize("b", "maisons").map { it.term })
        assertEquals(listOf("hauser"), GermanAnalyzer(stemExclusions = setOf("hauser")).tokenize("b", "Häuser").map { it.term })
        assertEquals(listOf("luces"), SpanishAnalyzer(stemExclusions = setOf("luces")).tokenize("b", "luces").map { it.term })
    }
}
