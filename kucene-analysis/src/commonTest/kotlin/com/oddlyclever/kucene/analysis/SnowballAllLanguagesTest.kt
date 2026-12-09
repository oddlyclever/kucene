package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SnowballAllLanguagesTest {
    @Test
    fun supportsAllThirtyLuceneSnowballLanguages() {
        val expected = setOf(
            "Arabic",
            "Armenian",
            "Basque",
            "Catalan",
            "Danish",
            "Dutch",
            "English",
            "Estonian",
            "Finnish",
            "French",
            "German",
            "Greek",
            "Hindi",
            "Hungarian",
            "Indonesian",
            "Irish",
            "Italian",
            "Lithuanian",
            "Nepali",
            "Norwegian",
            "Porter",
            "Portuguese",
            "Romanian",
            "Russian",
            "Serbian",
            "Spanish",
            "Swedish",
            "Tamil",
            "Turkish",
            "Yiddish",
        )
        assertEquals(30, SnowballFilter.SUPPORTED_LANGUAGES.size)
        assertEquals(expected, SnowballFilter.SUPPORTED_LANGUAGES)

        for (lang in expected) {
            assertEquals(
                SnowballFilter.stem(lang, "running"),
                SnowballFilter("${lang.lowercase()}stemmer")
                    .filter(WhitespaceAnalyzer.tokenize("f", "running"))
                    .single()
                    .term,
                "Alias resolution mismatch for $lang",
            )
        }
    }

    @Test
    fun newlyAddedEightLanguagesStemAndRespectExclusions() {
        val samplePairs = listOf(
            "Italian" to listOf("nazionali", "giornali", "abbiamo", "casa"),
            "Spanish" to listOf("corriendo", "nacional", "ciudades", "trabajar"),
            "Portuguese" to listOf("nacionalidades", "cidades", "fazendo", "livros"),
            "Yiddish" to listOf("ביכער", "קינדער", "שענסטע", "ווערטער"),
            "Arabic" to listOf("المكتبات", "والعلم", "يكتبون", "مدارسهم"),
            "Greek" to listOf("ανθρωπους", "πολεις", "γραμματων", "ελληνικα"),
            "Hindi" to listOf("किताबें", "लड़कों", "जाएगा", "करती"),
            "Indonesian" to listOf("mempermainkan", "berlari", "pekerjaan", "makanan"),
        )

        for ((lang, words) in samplePairs) {
            val analyzer = CustomAnalyzer.builder()
                .withTokenizer("whitespace")
                .addTokenFilter("snowball", mapOf("language" to lang))
                .build()
            val tokens = analyzer.tokenize("body", words.joinToString(" "))
            assertEquals(words.size, tokens.size, "Token count mismatch for $lang")
            assertTrue(
                words.zip(tokens).any { (orig, tok) -> tok.term != orig },
                "Expected at least one stemmed change for $lang",
            )

            val filter = SnowballFilter(lang, exclusions = setOf(words.first()))
            assertEquals(emptyList(), filter.filter(emptyList()))
            val filtered = filter.filter(WhitespaceAnalyzer.tokenize("f", words.joinToString(" ")))
            assertEquals(words.first(), filtered.first().term, "Exclusion failed for $lang")
        }
    }
}
