package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals

class CatalanToHindiTest {
    @Test
    fun catalanIrishAndRomanianAnalyzersNormalizeElideAndStem() {
        val ca = CatalanAnalyzer()
        val caTerms = ca.tokenize("body", "L'arbre de la ciutat i els llibres grans").map { it.term }
        assertEquals("arb", caTerms.first())
        assertEquals(listOf("llibres"), CatalanAnalyzer(stemExclusions = setOf("llibres")).tokenize("b", "llibres").map { it.term })

        // Irish handles h-/n-/t- hyphenation stops, d'/m'/b' elisions, and tAthair -> t-athair
        val gaLower = IrishLowerCaseFilter.filter(WhitespaceAnalyzer.tokenize("b", "nAthair tAthair Árd"))
        assertEquals(listOf("n-athair", "t-athair", "árd"), gaLower.map { it.term })
        val gaTokens = IrishAnalyzer().tokenize("b", "d'fhág an t-athair agus h-éireann")
        assertEquals(listOf("fág", "athair", "éireann"), gaTokens.map { it.term })
        assertEquals(listOf("athair"), IrishAnalyzer(stemExclusions = setOf("athair")).tokenize("b", "athair").map { it.term })

        // Romanian normalizes cedilla forms before Snowball stemming
        assertEquals("școală", RomanianNormalizationFilter.normalize("şcoală"))
        assertEquals("țară", RomanianNormalizationFilter.normalize("ţară"))
        assertEquals(listOf("școală"), RomanianAnalyzer(stemExclusions = setOf("școală")).tokenize("b", "şcoală").map { it.term })
    }

    @Test
    fun bulgarianLatvianAndIndonesianAnalyzersStemAndRespectExclusions() {
        assertEquals("учил", BulgarianStemFilter().stem("училища"))
        assertEquals(listOf("книгите"), BulgarianAnalyzer(stemExclusions = setOf("книгите")).tokenize("b", "книгите").map { it.term })

        assertEquals("grāmat", LatvianStemFilter().stem("grāmatām"))
        assertEquals(listOf("grāmatām"), LatvianAnalyzer(stemExclusions = setOf("grāmatām")).tokenize("b", "grāmatām").map { it.term })

        assertEquals("ajar", IndonesianStemFilter().stem("belajar"))
        assertEquals(listOf("belajar"), IndonesianAnalyzer(stemExclusions = setOf("belajar")).tokenize("b", "belajar").map { it.term })
    }

    @Test
    fun persianIndicAndHindiAnalyzersNormalizeAndStem() {
        // Persian splits on ZWNJ (U+200C), folds Farsi yeh/keheh, digits, and strips suffixes
        val faTokens = PersianAnalyzer().tokenize("body", "می‌خواهم کتاب‌ها ۱۲۳")
        assertEquals("123", faTokens.last().term)
        // ZWNJ splits "کتاب‌ها" into ["كتاب", "ها"] and "ها" is a stopword; non-ZWNJ "کتابها" tests stemExclusions
        assertEquals(listOf("كتابها"), PersianAnalyzer(stemExclusions = setOf("كتابها")).tokenize("b", "کتابها").map { it.term })

        // IndicNormalizationFilter composes decomposed Devanagari nukta / vowels
        assertEquals("\u0958", IndicNormalizationFilter.normalize("\u0915\u093C"))

        // Hindi folds Devanagari digits, normalizes nukta/virama, and stems
        val hiTokens = HindiAnalyzer().tokenize("body", "१२३ किताबें और विद्यालय")
        assertEquals("123", hiTokens.first().term)
        assertEquals(
            listOf("किताबें"),
            HindiAnalyzer(stemExclusions = setOf("किताबें")).tokenize("b", "किताबें").map { it.term },
        )
    }
}
