package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PhoneticAnalysisTest {
    @Test
    fun encodersProduceStandardPhoneticCodes() {
        val soundex = Soundex()
        assertEquals("R163", soundex.encode("Robert"))
        assertEquals("R163", soundex.encode("Rupert"))
        assertEquals("A261", soundex.encode("Ashcraft"))
        assertEquals("T522", soundex.encode("Tymczak"))
        assertEquals("", soundex.encode("12345"))

        val refined = RefinedSoundex()
        assertEquals("B190507083", refined.encode("Brazilians"))
        assertEquals("", refined.encode(""))

        val metaphone = Metaphone()
        assertEquals("NT", metaphone.encode("knight"))
        assertEquals("FNTK", metaphone.encode("phonetic"))
        assertEquals("KRK", metaphone.encode("quirk"))

        val dm = DoubleMetaphone()
        assertEquals("XMT", dm.doubleMetaphone("Schmidt", alternate = false))
        assertEquals("SMT", dm.doubleMetaphone("Schmidt", alternate = true))
        assertEquals("AKS", dm.doubleMetaphone("uccee", alternate = false))

        val cologne = ColognePhonetic()
        assertEquals("657", cologne.encode("Müller-Lüdenscheidt").take(3))
        assertEquals("47823", cologne.encode("Christoph"))

        val nysiis = Nysiis()
        assertEquals("WATANA", nysiis.encode("Watanabe"))
        assertEquals("MCARTN", nysiis.encode("MacCartney"))
    }

    @Test
    fun phoneticAndDoubleMetaphoneFiltersMatchInjectionSemantics() {
        val chainInject = AnalyzerChain(
            WhitespaceAnalyzer,
            PhoneticFilter(Soundex(), inject = true),
        )
        val injected = chainInject.tokenize("body", "Robert Rupert 123")
        assertEquals(
            listOf("R163", "Robert", "R163", "Rupert", "123"),
            injected.map { it.term },
        )
        assertEquals(listOf(0, 0, 1, 1, 2), injected.map { it.position })

        val chainReplace = AnalyzerChain(
            WhitespaceAnalyzer,
            PhoneticFilter(Soundex(), inject = false),
        )
        assertEquals(
            listOf("R163", "R163", "123"),
            chainReplace.tokenize("body", "Robert Rupert 123").map { it.term },
        )

        val dmInject = AnalyzerChain(
            WhitespaceAnalyzer,
            DoubleMetaphoneFilter(maxCodeLength = 4, inject = true),
        )
        val dmTokens = dmInject.tokenize("body", "Schmidt")
        assertEquals(listOf("Schmidt", "XMT", "SMT"), dmTokens.map { it.term })
        assertEquals(listOf(0, 0, 0), dmTokens.map { it.position })

        val dmReplace = AnalyzerChain(
            WhitespaceAnalyzer,
            DoubleMetaphoneFilter(maxCodeLength = 4, inject = false),
        )
        assertEquals(
            listOf("XMT", "SMT"),
            dmReplace.tokenize("body", "Schmidt").map { it.term },
        )

        // CustomAnalyzer integration
        val custom = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("phonetic", "encoder" to "nysiis", "inject" to "false")
            .build()
        assertEquals(listOf("WATANA"), custom.tokenize("body", "Watanabe").map { it.term })

        assertFailsWith<IllegalArgumentException> {
            DoubleMetaphoneFilter(maxCodeLength = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            CustomAnalyzer.builder().withTokenizer("whitespace").addTokenFilter("phonetic", "encoder" to "unknown")
        }
    }
}
