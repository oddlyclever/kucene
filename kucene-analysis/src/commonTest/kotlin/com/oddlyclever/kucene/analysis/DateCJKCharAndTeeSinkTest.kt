package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals

class DateCJKCharAndTeeSinkTest {

    @Test
    fun cjkWidthCharFilterNormalizesAndTracksOffsets() {
        // Fullwidth ASCII + halfwidth Katakana + voiced/semi-voiced combining marks
        val raw = "\uFF21\uFF22\uFF23 \uFF76\uFF9E\uFF8A\uFF9F\uFF71\uFF9E"
        val filtered = CJKWidthCharFilter.filter(raw)
        assertEquals("ABC \u30AC\u30D1\u30A2\u3099", filtered.text)
        assertEquals(0, filtered.correctOffset(0))
        assertEquals(4, filtered.correctOffset(4))
        assertEquals(6, filtered.correctOffset(5)) // after first combined mark (カﾞ -> ガ)
        assertEquals(8, filtered.correctOffset(6)) // after second combined mark (ハﾟ -> パ)
        assertEquals(raw.length, filtered.correctOffset(filtered.text.length))

        val analyzer = CustomAnalyzer.builder()
            .addCharFilter("cjkwidth")
            .withTokenizer("whitespace")
            .build()
        val tokens = analyzer.tokenize("f", "\uFF28\uFF49 \uFF76\uFF9E")
        assertEquals(listOf("Hi", "\u30AC"), tokens.map { it.term })
        assertEquals(listOf(0 to 2, 3 to 5), tokens.map { it.startOffset to it.endOffset })
    }

    @Test
    fun dateRecognizerFilterRecognizesPatternsAndCustomAnalyzer() {
        val text = "The fox jumped on 7/11/2006 and reacted on 7/12/2006 not 02/30/2024 or 13/01/2024 or 2024-02-29"
        val slashTokens = WhitespaceAnalyzer.tokenize("f", text)
        val slashFiltered = DateRecognizerFilter("MM/dd/yyyy").filter(slashTokens)
        assertEquals(listOf("7/11/2006", "7/12/2006"), slashFiltered.map { it.term })
        assertEquals(listOf(4, 8), slashFiltered.map { it.position })

        val lenientSlash = DateRecognizerFilter("MM/dd/yyyy", lenient = true).filter(slashTokens)
        assertEquals(
            listOf("7/11/2006", "7/12/2006", "02/30/2024", "13/01/2024"),
            lenientSlash.map { it.term },
        )

        val isoTokens = WhitespaceAnalyzer.tokenize("f", "2024-02-29 2023-02-29 hello")
        assertEquals(listOf("2024-02-29"), DateRecognizerFilter("yyyy-MM-dd").filter(isoTokens).map { it.term })

        val customDefault = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("daterecognizer", "datePattern" to "yyyy-MM-dd")
            .build()
        assertEquals(listOf("2026-12-07"), customDefault.tokenize("f", "date 2026-12-07 ok").map { it.term })

        // Default English pattern: "MMM d, yyyy"
        val defaultFilter = DateRecognizerFilter()
        val defaultTokens = listOf(Token("Jan 5, 2026", 0, 0, 11), Token("not-a-date", 1, 12, 22))
        assertEquals(listOf("Jan 5, 2026"), defaultFilter.filter(defaultTokens).map { it.term })

        val attrIn = defaultTokens.map { AttributedToken(it, type = DateRecognizerFilter.DATE_TYPE) }
        val attrOut = defaultFilter.filterAttributed(attrIn)
        assertEquals(listOf("Jan 5, 2026"), attrOut.map { it.token.term })
        assertEquals(listOf("date"), attrOut.map { it.type })

        val predFilter = DateRecognizerFilter { it.startsWith("202") }
        assertEquals(listOf("2024-02-29", "2023-02-29"), predFilter.filter(isoTokens).map { it.term })
    }

    @Test
    fun teeSinkTokenFilterFeedsMultipleIndependentSinks() {
        val tee = TeeSinkTokenFilter()
        val sinkLower = tee.newSinkTokenStream()
        val sinkUpper = tee.newSinkTokenStream()
        val attrSink = tee.newAttributedSink()

        val source = WhitespaceAnalyzer.tokenize("f", "Alpha Beta")
        assertEquals(source, tee.filter(source))
        assertEquals(listOf("alpha", "beta"), sinkLower.filterWith(LowerCaseFilter).map { it.term })
        assertEquals(listOf("ALPHA", "BETA"), sinkUpper.filterWith(UpperCaseFilter).map { it.term })

        val attrSource = listOf(
            AttributedToken(Token("keep", 0, 0, 4), type = "WORD"),
            AttributedToken(Token("drop", 1, 5, 9), type = "STOP"),
        )
        tee.filterAttributed(attrSource)
        val retained = attrSink.filterWith(TypeTokenFilter(setOf("STOP")))
        assertEquals(listOf("keep"), retained.map { it.token.term })

        tee.reset()
        assertEquals(emptyList(), sinkLower.tokens())
        assertEquals(emptyList(), attrSink.tokens())
    }
}
