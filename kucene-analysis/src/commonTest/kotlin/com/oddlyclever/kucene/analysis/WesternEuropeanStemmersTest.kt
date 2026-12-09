package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WesternEuropeanStemmersTest {

    private fun stemSingle(filter: TokenFilter, word: String): String =
        filter.filter(listOf(Token(word, 0, 0, word.length))).single().term

    @Test
    fun germanFrenchAndSpanishMinimalPluralStemmersWorkWithExclusions() {
        assertEquals("haus", stemSingle(GermanMinimalStemFilter(), "häuser"))
        assertEquals("schulen", stemSingle(GermanMinimalStemFilter(setOf("schulen")), "schulen"))
        assertEquals("kind", stemSingle(GermanStemFilter(), "Kindern"))
        assertEquals("gross", stemSingle(GermanStemFilter(), "Großen"))
        assertEquals("matrix", stemSingle(GermanStemFilter(), "Matrizen"))
        assertEquals("geglaub", stemSingle(GermanStemFilter(), "geglaubt"))
        assertEquals("ausgeb", stemSingle(GermanStemFilter(), "ausgegeben"))

        assertEquals("cheval", stemSingle(FrenchMinimalStemFilter(), "chevaux"))
        assertEquals("pom", stemSingle(FrenchMinimalStemFilter(), "pommes"))
        assertEquals("chats", stemSingle(FrenchMinimalStemFilter(), "chats"))

        assertEquals("casa", stemSingle(SpanishMinimalStemFilter(), "casas"))
        assertEquals("vez", stemSingle(SpanishMinimalStemFilter(), "veces"))
        assertEquals("pais", stemSingle(SpanishPluralStemFilter(), "países"))
        assertEquals("club", stemSingle(SpanishPluralStemFilter(), "clubes"))
        assertEquals("jersei", stemSingle(SpanishMinimalStemFilter(), "jerséis"))
        assertEquals("jersey", stemSingle(SpanishPluralStemFilter(), "jerséis"))
    }

    @Test
    fun swedishNorwegianStemmersAndCustomAnalyzerFactoriesWork() {
        assertEquals("flick", stemSingle(SwedishLightStemFilter(), "flickorna"))
        assertEquals("nyhet", stemSingle(SwedishLightStemFilter(), "nyheter"))
        assertEquals("flick", stemSingle(SwedishMinimalStemFilter(), "flickorna"))
        assertEquals("bil", stemSingle(SwedishMinimalStemFilter(), "bilarna"))

        assertFailsWith<IllegalArgumentException> { NorwegianLightStemFilter(flags = 0) }
        assertFailsWith<IllegalArgumentException> { NorwegianMinimalStemFilter(flags = 4) }

        val noBothLight = NorwegianLightStemFilter(NorwegianLightStemFilter.BOKMAAL or NorwegianLightStemFilter.NYNORSK)
        assertEquals("hemmelig", stemSingle(NorwegianLightStemFilter(), "hemmeligheten"))
        assertEquals("hemmeleg", stemSingle(noBothLight, "hemmelegheiter"))
        assertEquals("hus", stemSingle(NorwegianMinimalStemFilter(), "husene"))
        assertEquals(
            "gut",
            stemSingle(NorwegianMinimalStemFilter(NorwegianMinimalStemFilter.NYNORSK), "gutane"),
        )

        val factories = listOf(
            "germanminimalstem" to emptyList<Pair<String, String>>(),
            "germanstem" to emptyList(),
            "frenchminimalstem" to emptyList(),
            "spanishminimalstem" to emptyList(),
            "spanishpluralstem" to emptyList(),
            "swedishlightstem" to emptyList(),
            "swedishminimalstem" to emptyList(),
            "norwegianlightstem" to listOf("variant" to "no"),
            "norwegianminimalstem" to listOf("variant" to "nn"),
        )
        for ((name, params) in factories) {
            val analyzer = CustomAnalyzer.builder()
                .withTokenizer("whitespace")
                .addTokenFilter(name, *params.toTypedArray())
                .build()
            assertEquals(1, analyzer.tokenize("f", "exampleword").size)
        }
    }
}
