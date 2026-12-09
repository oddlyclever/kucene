package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ClassicEmailAndCustomAnalyzerTest {
    @Test
    fun classicTokenizerFilterAndAnalyzerNormalizeExpectedForms() {
        val sample = "U.S.A. O'Reilly's AT&T 1,234.56 alice@example.com sub.domain.org 中文 A1.B2."
        val typed = ClassicTokenizer().tokenizeWithTypes("body", sample)
        assertEquals(
            listOf("U.S.A.", "O'Reilly's", "AT&T", "1,234.56", "alice@example.com", "sub.domain.org", "中", "文", "A1.B2"),
            typed.map { it.token.term },
        )
        assertEquals(
            listOf("<ACRONYM>", "<APOSTROPHE>", "<COMPANY>", "<NUM>", "<EMAIL>", "<HOST>", "<CJ>", "<CJ>", "<HOST>"),
            typed.map { it.type },
        )

        val filtered = ClassicFilter.filterTyped(typed)
        assertEquals("USA", filtered[0].term)
        assertEquals("O'Reilly", filtered[1].term)

        val analyzed = ClassicAnalyzer().tokenize("body", "The U.S.A. and O'Reilly's books at AT&T")
        assertEquals(listOf("usa", "o'reilly", "books", "at&t"), analyzed.map { it.term })
        assertEquals(listOf(1, 3, 4, 6), analyzed.map { it.position })

        // Tokens over maxTokenLength leave position gaps
        val capped = ClassicTokenizer(maxTokenLength = 4).tokenize("body", "toolong ok")
        assertEquals(listOf(Token("ok", position = 1, startOffset = 8, endOffset = 10)), capped)
    }

    @Test
    fun uax29UrlEmailTokenizerAndAnalyzerRecognizeUrlsAndEmails() {
        val text = "Visit https://example.com/docs?q=1#top or www.example.org, " +
            "ftp://user@files.example.com/archive.tar.gz; " +
            "contact mailto:alice.smith+tag@example.com or bob@[127.0.0.1]."

        val typed = UAX29URLEmailTokenizer().tokenizeWithTypes("body", text)
        val byType = typed.map { it.token.term to it.type }
        assertTrue(("https://example.com/docs?q=1#top" to "<URL>") in byType)
        assertTrue(("www.example.org" to "<URL>") in byType)
        assertTrue(("ftp://user@files.example.com/archive.tar.gz" to "<URL>") in byType)
        assertTrue(("mailto" to "<ALPHANUM>") in byType)
        assertTrue(("alice.smith+tag@example.com" to "<EMAIL>") in byType)
        assertTrue(("bob@[127.0.0.1]" to "<EMAIL>") in byType)

        val analyzed = UAX29URLEmailAnalyzer().tokenize(
            "body",
            "The link is HTTPS://Example.COM/Path and mail to Alice@Example.ORG.",
        )
        assertEquals(
            listOf("link", "https://example.com/path", "mail", "alice@example.org"),
            analyzed.map { it.term },
        )
    }

    @Test
    fun customAnalyzerBuildsAndRunsConditionalChains() {
        val analyzer = CustomAnalyzer.builder()
            .addCharFilter("htmlStrip")
            .addCharFilter("patternReplace", "pattern" to "_", "replacement" to " ")
            .withTokenizer("standard")
            .addTokenFilter("lowercase")
            .addTokenFilter("asciiFolding")
            .whenTerm { it.length > 5 }
            .addTokenFilter("reverseString")
            .endwhen()
            .addTokenFilter("stop", "words" to "the,and")
            .withPositionIncrementGap(10)
            .withOffsetGap(2)
            .build()

        assertEquals(10, analyzer.positionIncrementGap)
        assertEquals(2, analyzer.offsetGap)

        val tokens = analyzer.tokenize("body", "<p>The café_search</p>")
        assertEquals(listOf("cafe", "hcraes"), tokens.map { it.term })

        assertFailsWith<IllegalStateException> {
            CustomAnalyzer.builder().addTokenFilter("lowercase").build()
        }
        assertFailsWith<IllegalArgumentException> {
            CustomAnalyzer.builder().withTokenizer("nonexistent")
        }
        assertFailsWith<IllegalArgumentException> {
            CustomAnalyzer.builder().addTokenFilter("unknownFilter")
        }
    }
}
