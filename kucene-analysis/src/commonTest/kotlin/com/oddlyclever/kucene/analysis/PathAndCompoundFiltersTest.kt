package com.oddlyclever.kucene.analysis

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PathAndCompoundFiltersTest {
    @Test
    fun pathHierarchyAndReversePathHierarchyTokenizeCorrectly() {
        val path = PathHierarchyTokenizer()
        val toks = path.tokenize("p", "/a/b/c")
        assertEquals(listOf("/a", "/a/b", "/a/b/c"), toks.map { it.term })
        assertEquals(listOf(0, 0, 0), toks.map { it.startOffset })
        assertEquals(listOf(2, 4, 6), toks.map { it.endOffset })

        val skipped = PathHierarchyTokenizer(delimiter = '.', replacement = '/', skip = 1)
        val skippedToks = skipped.tokenize("p", "a.b.c")
        assertEquals(listOf("/b", "/b/c"), skippedToks.map { it.term })
        assertEquals(listOf(1, 1), skippedToks.map { it.startOffset })
        assertEquals(listOf(3, 5), skippedToks.map { it.endOffset })

        val rev = ReversePathHierarchyTokenizer(delimiter = '.')
        val revToks = rev.tokenize("p", "www.site.co.uk")
        assertEquals(listOf("www.site.co.uk", "site.co.uk", "co.uk", "uk"), revToks.map { it.term })
        assertEquals(listOf(0, 4, 9, 12), revToks.map { it.startOffset })
        assertEquals(listOf(14, 14, 14, 14), revToks.map { it.endOffset })

        val revSkip = ReversePathHierarchyTokenizer(delimiter = '.', skip = 1)
        assertEquals(listOf("www.site.co.", "site.co.", "co."), revSkip.tokenize("p", "www.site.co.uk").map { it.term })

        assertFailsWith<IllegalArgumentException> { PathHierarchyTokenizer(skip = -1) }
        assertFailsWith<IllegalArgumentException> { ReversePathHierarchyTokenizer(skip = -1) }
    }

    @Test
    fun compoundWordCapitalizationCaptureGroupAndStemFiltersWork() {
        val dict = setOf("Donau", "Dampf", "Schiff", "Fahrt", "donau", "dampf", "schiff")
        val compound = AnalyzerChain(
            WhitespaceAnalyzer,
            DictionaryCompoundWordTokenFilter(dict, minWordSize = 5, minSubwordSize = 4, maxSubwordSize = 15, onlyLongestMatchIgnoreSubwords = true, ignoreCase = true),
        )
        assertEquals(
            listOf("Donaudampfschiff", "Donau", "dampf", "schiff"),
            compound.tokenize("f", "Donaudampfschiff").map { it.term },
        )

        val cap = AnalyzerChain(
            KeywordAnalyzer,
            CapitalizationFilter(
                onlyFirstWord = false,
                keep = setOf("and", "of"),
                forceFirstLetter = false,
                okPrefix = listOf("Mc"),
                minWordLength = 3,
                maxWordCount = 6,
                maxTokenLength = 50,
            ),
        )
        assertEquals(
            listOf("The Lord of or McDuck"),
            cap.tokenize("f", "the lord of or McDuck").map { it.term },
        )

        val urlCap = AnalyzerChain(
            WhitespaceAnalyzer,
            PatternCaptureGroupTokenFilter(
                preserveOriginal = true,
                Regex("(https?://([a-zA-Z0-9.-]+))"),
            ),
        )
        assertEquals(
            listOf("http://www.foo.com/index", "http://www.foo.com", "www.foo.com"),
            urlCap.tokenize("f", "http://www.foo.com/index").map { it.term },
        )

        val minimal = AnalyzerChain(WhitespaceAnalyzer, EnglishMinimalStemFilter)
        assertEquals(
            listOf("dog", "party", "py", "status", "class"),
            minimal.tokenize("f", "dogs parties pies status class").map { it.term },
        )

        val overridden = AnalyzerChain(
            WhitespaceAnalyzer,
            StemmerOverrideFilter(
                overrides = mapOf("running" to "runn", "Classes" to "klass"),
                fallback = PorterStemFilter(),
                ignoreCase = true,
            ),
        )
        assertEquals(
            listOf("runn", "klass", "jump"),
            overridden.tokenize("f", "running Classes jumping").map { it.term },
        )
    }
}
