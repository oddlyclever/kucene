package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals

class NordicEasternArabicTest {
    @Test
    fun decimalDigitFilterFoldsBmpAndSupplementaryDigits() {
        val chain = AnalyzerChain(
            base = WhitespaceAnalyzer,
            filters = listOf(DecimalDigitFilter),
        )
        assertEquals(
            listOf("0123", "456", "789", "012"),
            chain.tokenize("body", "٠١٢٣ ४५६ ７８９ 𝟎𝟏𝟐").map { it.term },
        )
    }

    @Test
    fun nordicAndHungarianAnalyzersStripStopsAndStem() {
        assertEquals(
            listOf("stor", "hus", "svensk", "träd"),
            SwedishAnalyzer().tokenize("body", "De stora husen och de svenska träden").map { it.term },
        )
        assertEquals(
            listOf("husen"),
            SwedishAnalyzer(stemExclusions = setOf("husen")).tokenize("b", "husen").map { it.term },
        )

        assertEquals(
            listOf("stor", "hus", "norsk", "fjell"),
            NorwegianAnalyzer().tokenize("body", "De store husene og norske fjellene").map { it.term },
        )
        assertEquals(
            listOf("husene"),
            NorwegianAnalyzer(stemExclusions = setOf("husene")).tokenize("b", "husene").map { it.term },
        )

        assertEquals(
            listOf("stor", "hus", "dansk", "byer"),
            DanishAnalyzer().tokenize("body", "De store huse og danske byer").map { it.term },
        )
        assertEquals(
            listOf("danske"),
            DanishAnalyzer(stemExclusions = setOf("danske")).tokenize("b", "danske").map { it.term },
        )

        assertEquals(
            listOf("suure", "talo", "kauni", "puut"),
            FinnishAnalyzer().tokenize("body", "Suuret talot ja kauniit puut").map { it.term },
        )
        assertEquals(
            listOf("taloissa"),
            FinnishAnalyzer(stemExclusions = setOf("taloissa")).tokenize("b", "taloissa").map { it.term },
        )

        assertEquals(
            listOf("magyar", "könyv", "ház"),
            HungarianAnalyzer().tokenize("body", "A magyar könyvek és a házak").map { it.term },
        )
        assertEquals(
            listOf("házak"),
            HungarianAnalyzer(stemExclusions = setOf("házak")).tokenize("b", "házak").map { it.term },
        )
    }

    @Test
    fun czechGreekAndArabicAnalyzersNormalizeStopsAndStem() {
        assertEquals(
            listOf("krásn", "česk", "měst", "star", "knih"),
            CzechAnalyzer().tokenize("body", "Krásné české město a staré knihy").map { it.term },
        )
        assertEquals(
            listOf("knihy"),
            CzechAnalyzer(stemExclusions = setOf("knihy")).tokenize("b", "knihy").map { it.term },
        )

        // Greek final sigma and tonos are normalized by GreekLowerCaseFilter before stemming
        assertEquals(
            listOf("σ", "α", "ε", "η", "ι", "υ", "ο", "ω"),
            listOf("ς", "Ά", "Έ", "Ή", "Ί", "Ύ", "Ό", "Ώ").map { GreekLowerCaseFilter.lowerCase(it) },
        )
        val greekTokens = GreekAnalyzer().tokenize("body", "Ο μέγας κόσμος και οι πόλεις")
        assertEquals(listOf(1, 2, 5), greekTokens.map { it.position })

        // Arabic strips diacritics/tatweel, folds Alef/Teh Marbuta/digits, and stems prefixes/suffixes
        val arTokens = ArabicAnalyzer().tokenize("body", "الْمَكْتَبَةُ الكَبيرَةُ ١٢٣ في البيت")
        assertEquals("123", arTokens.firstOrNull { it.term == "123" }?.term)
        assertEquals(
            listOf("البيت"),
            ArabicAnalyzer(stemExclusions = setOf("البيت")).tokenize("b", "البيت").map { it.term },
        )
    }
}
