package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals

class EasternAndPortugueseStemmersTest {

    private fun stemSingle(filter: TokenFilter, word: String): String =
        filter.filter(listOf(Token(word, 0, 0, word.length))).single().term

    @Test
    fun finnishHungarianRussianLightAndPortugueseRslpStemmersWorkWithExclusions() {
        assertEquals("kirjasto", stemSingle(FinnishLightStemFilter(), "kirjastossa"))
        assertEquals("talo", stemSingle(FinnishLightStemFilter(), "talolle"))
        assertEquals("kirjastossa", stemSingle(FinnishLightStemFilter(setOf("kirjastossa")), "kirjastossa"))

        assertEquals("haz", stemSingle(HungarianLightStemFilter(), "házakban"))
        assertEquals("konyv", stemSingle(HungarianLightStemFilter(), "könyveink"))

        assertEquals("компьютер", stemSingle(RussianLightStemFilter(), "компьютерами"))
        assertEquals("книг", stemSingle(RussianLightStemFilter(), "книгах"))

        assertEquals("bom", stemSingle(PortugueseMinimalStemFilter(), "bons"))
        assertEquals("balão", stemSingle(PortugueseMinimalStemFilter(), "balões"))
        assertEquals("feliz", stemSingle(PortugueseStemFilter(), "felizmente"))
        assertEquals("cant", stemSingle(PortugueseStemFilter(), "cantaríamos"))

        val factories = listOf(
            "finnishlightstem",
            "hungarianlightstem",
            "russianlightstem",
            "portugueseminimalstem",
            "portuguesestem",
        )
        for (name in factories) {
            val analyzer = CustomAnalyzer.builder()
                .withTokenizer("whitespace")
                .addTokenFilter(name)
                .build()
            assertEquals(1, analyzer.tokenize("f", "example").size)
        }
    }
}
