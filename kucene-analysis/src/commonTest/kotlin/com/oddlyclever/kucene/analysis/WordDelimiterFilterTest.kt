package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals

class WordDelimiterFilterTest {
    @Test
    fun splitsCatenatesPreservesAndHandlesProtectedKeywords() {
        val defaultFilter = WordDelimiterFilter()
        assertEquals(
            listOf(
                Token("Power", 0, 0, 5),
                Token("Shot", 1, 5, 9),
                Token("SD", 2, 10, 12),
                Token("500", 3, 12, 15),
                Token("O", 4, 16, 17),
                Token("Neil", 5, 18, 22),
            ),
            defaultFilter.filter(UnicodeWhitespaceTokenizer.tokenize("f", "PowerShot SD500 O'Neil's")),
        )

        val catWords = WordDelimiterFilter(
            WordDelimiterFilter.GENERATE_WORD_PARTS or
                WordDelimiterFilter.GENERATE_NUMBER_PARTS or
                WordDelimiterFilter.SPLIT_ON_CASE_CHANGE or
                WordDelimiterFilter.SPLIT_ON_NUMERICS or
                WordDelimiterFilter.CATENATE_WORDS,
        )
        assertEquals(
            listOf(
                Token("Super", 0, 0, 5),
                Token("SuperDuperXL", 0, 0, 14),
                Token("Duper", 1, 6, 11),
                Token("XL", 2, 12, 14),
                Token("500", 3, 14, 17),
                Token("42", 4, 18, 20),
                Token("Auto", 5, 21, 25),
                Token("AutoCoder", 5, 21, 30),
                Token("Coder", 6, 25, 30),
            ),
            catWords.filter(UnicodeWhitespaceTokenizer.tokenize("f", "Super-Duper-XL500-42-AutoCoder!")),
        )

        val preserveOrig = WordDelimiterFilter(
            WordDelimiterFilter.DEFAULT_CONFIGURATION_FLAGS or WordDelimiterFilter.PRESERVE_ORIGINAL,
            protectedWords = setOf("Wi-Fi"),
        )
        assertEquals(
            listOf(
                Token("Wi-Fi", 0, 0, 5),
                Token("foo-bar", 1, 6, 13),
                Token("foo", 1, 6, 9),
                Token("bar", 2, 10, 13),
            ),
            preserveOrig.filter(UnicodeWhitespaceTokenizer.tokenize("f", "Wi-Fi foo-bar")),
        )

        val kwAware = WordDelimiterFilter(
            WordDelimiterFilter.DEFAULT_CONFIGURATION_FLAGS or WordDelimiterFilter.IGNORE_KEYWORDS,
        )
        val kwOut = kwAware.filterAttributed(
            listOf(
                AttributedToken(Token("Power-Shot", 0, 0, 10), keyword = true),
                AttributedToken(Token("Power-Shot", 1, 11, 21), keyword = false),
            ),
        )
        assertEquals(
            listOf("Power-Shot", "Power", "Shot"),
            kwOut.map { it.token.term },
        )

        val custom = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("worddelimiter")
            .addTokenFilter("lowercase")
            .build()
        assertEquals(listOf("wi", "fi"), custom.tokenize("f", "Wi-Fi").map { it.term })
    }
}
