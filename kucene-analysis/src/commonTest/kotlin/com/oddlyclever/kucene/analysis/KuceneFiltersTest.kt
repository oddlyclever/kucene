package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KuceneFiltersTest {
    private fun terms(analyzer: AnalyzerChain, text: String) = analyzer.tokenize("body", text).map { it.term }

    @Test
    fun porterStemsCommonSuffixes() {
        assertEquals("connect", porterStem("connections"))
        assertEquals("relat", porterStem("relational"))
        assertEquals("poni", porterStem("ponies"))
        assertEquals("is", porterStem("is"))
        assertEquals(
            listOf("run", "connections"),
            terms(AnalyzerChain(WhitespaceAnalyzer, PorterStemFilter(setOf("connections"))), "running connections"),
        )
    }

    @Test
    fun asciiFoldingFoldsAndOptionallyPreserves() {
        assertEquals("cafe strasse aeroskobing", foldToAscii("café straße ærøskøbing"))
        assertEquals("plain", foldToAscii("plain"))
        val tokens = AnalyzerChain(WhitespaceAnalyzer, ASCIIFoldingFilter(preserveOriginal = true)).tokenize("b", "café x")
        assertEquals(
            listOf(Token("cafe", 0, 0, 4), Token("café", 0, 0, 4), Token("x", 1, 5, 6)),
            tokens,
        )
    }

    @Test
    fun englishAnalyzerStemsAndDropsStopWords() {
        assertEquals(
            listOf("quick", "fox", "jump"),
            EnglishAnalyzer().tokenize("body", "The quick foxes are jumping").map { it.term },
        )
        assertEquals(listOf("john", "dog"), terms(AnalyzerChain(WhitespaceAnalyzer, EnglishPossessiveFilter), "john's dog’S"))
    }

    @Test
    fun nGramsAreOrderedByStartThenSizeAndKeepTokenOffsets() {
        val tokens = AnalyzerChain(WhitespaceAnalyzer, NGramTokenFilter(1, 2)).tokenize("b", "x abc")
        assertEquals(listOf("x", "a", "ab", "b", "bc", "c"), tokens.map { it.term })
        assertEquals(setOf(1), tokens.drop(1).map { it.position }.toSet())
        assertEquals(setOf(2 to 5), tokens.drop(1).map { it.startOffset to it.endOffset }.toSet())
    }

    @Test
    fun nGramPreserveOriginalAndSurrogatePairs() {
        assertEquals(
            listOf("ab", "abc", "bc", "bcd", "cd", "abcd"),
            terms(AnalyzerChain(WhitespaceAnalyzer, NGramTokenFilter(2, 3, true)), "abcd"),
        )
        assertEquals(listOf("a"), terms(AnalyzerChain(WhitespaceAnalyzer, NGramTokenFilter(2, 3, true)), "a"))
        assertEquals(emptyList(), terms(AnalyzerChain(WhitespaceAnalyzer, NGramTokenFilter(2, 3)), "a"))
        assertEquals(listOf("😀", "x"), terms(AnalyzerChain(WhitespaceAnalyzer, NGramTokenFilter(1, 1)), "😀x"))
    }

    @Test
    fun edgeNGramsAreLeadingPrefixes() {
        assertEquals(listOf("h", "he", "hel"), terms(AnalyzerChain(WhitespaceAnalyzer, EdgeNGramTokenFilter(1, 3)), "hello"))
        assertEquals(listOf("he", "hel", "hello"), terms(AnalyzerChain(WhitespaceAnalyzer, EdgeNGramTokenFilter(2, 3, true)), "hello"))
        assertFailsWith<IllegalArgumentException> { EdgeNGramTokenFilter(0, 2) }
        assertFailsWith<IllegalArgumentException> { NGramTokenFilter(3, 2) }
    }
}
