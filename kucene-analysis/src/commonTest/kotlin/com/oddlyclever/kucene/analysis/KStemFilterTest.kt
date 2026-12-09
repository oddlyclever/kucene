package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals

class KStemFilterTest {
    @Test
    fun stemsInflectionsDerivationsConflationsAndExceptions() {
        val stemmer = KStemmer()

        // Direct conflations & exceptions
        assertEquals("age", stemmer.stem("aging"))
        assertEquals("matrice", stemmer.stem("matrices"))
        assertEquals("italy", stemmer.stem("italian"))
        assertEquals("italy", stemmer.stem("italians"))
        assertEquals("aide", stemmer.stem("aide"))
        assertEquals("aide", stemmer.stem("aides"))
        assertEquals("aid", stemmer.stem("aided"))

        // Inflectional and derivational rules
        assertEquals("calorie", stemmer.stem("calories"))
        assertEquals("backfill", stemmer.stem("backfilled"))
        assertEquals("microcode", stemmer.stem("microcoded"))
        assertEquals("microcode", stemmer.stem("microcoding"))
        assertEquals("definition", stemmer.stem("definition"))
        assertEquals("canonical", stemmer.stem("canonic"))

        // Short / too long / non-alpha passthrough
        assertEquals("ab", stemmer.stem("ab"))
        val fiftyChars = "a".repeat(50)
        assertEquals(fiftyChars, stemmer.stem(fiftyChars))
        assertEquals("abc123", stemmer.stem("abc123"))
        assertEquals("Running", stemmer.stem("Running"))
    }

    @Test
    fun filterRespectsExclusionsAndCustomAnalyzer() {
        val tokens = WhitespaceAnalyzer.tokenize("body", "organizing databases for microcoding")
        val filtered = KStemFilter(exclusions = setOf("databases")).filter(tokens)
        assertEquals(listOf("organize", "databases", "for", "microcode"), filtered.map { it.term })

        val custom = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("lowercase")
            .addTokenFilter("kstem")
            .build()
        assertEquals(listOf("organize", "database"), custom.tokenize("body", "Organizing Databases").map { it.term })
    }
}
