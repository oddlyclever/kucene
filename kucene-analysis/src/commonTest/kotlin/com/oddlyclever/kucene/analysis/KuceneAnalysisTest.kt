package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals

class KuceneAnalysisTest {
    @Test
    fun whitespaceKeywordAndSimpleAnalyzersProduceExpectedTokens() {
        assertEquals(
            listOf("HTTP-504:", "Timeout"),
            WhitespaceAnalyzer.tokenize("body", "HTTP-504: Timeout").map { it.term },
        )
        assertEquals(
            listOf("HTTP-504: Timeout"),
            KeywordAnalyzer.tokenize("id", "HTTP-504: Timeout").map { it.term },
        )
        assertEquals(
            listOf(Token("", 0, 0, 0)),
            KeywordAnalyzer.tokenize("id", ""),
        )
        assertEquals(
            listOf("http", "timeout"),
            SimpleAnalyzer.tokenize("body", "HTTP-504: Timeout").map { it.term },
        )
    }

    @Test
    fun lowerCaseFilterAndStopFilterPreservePositions() {
        val chain = AnalyzerChain(WhitespaceAnalyzer, LowerCaseFilter, StopFilter())
        val tokens = chain.tokenize("body", "Socket and Timeout")
        assertEquals(listOf("socket", "timeout"), tokens.map { it.term })
        assertEquals(listOf(0, 2), tokens.map { it.position })

        val index = InMemoryIndex(analyzer = chain)
        index.addDocument(
            Document.of(
                StringField("id", "doc-1"),
                TextField("body", "socket and timeout"),
            ),
        )
        assertEquals(0, index.search(PhraseQuery("body", listOf("socket", "timeout"), slop = 0)).totalHits)
        assertEquals(1, index.search(PhraseQuery("body", listOf("socket", "timeout"), slop = 1)).totalHits)
    }

    @Test
    fun codeAnalyzerSplitsCamelCaseAcronymsSnakeCaseAndPaths() {
        val camel = CodeAnalyzer.tokenize("code", "parseHTTPRequest")
        assertEquals(listOf("parse", "http", "request"), camel.map { it.term })
        assertEquals(listOf(0 to 5, 5 to 9, 9 to 16), camel.map { it.startOffset to it.endOffset })

        val snakePath = CodeAnalyzer.tokenize("path", "src/net/socket_timeout_ms.kt")
        assertEquals(listOf("src", "net", "socket", "timeout", "ms", "kt"), snakePath.map { it.term })
    }

    @Test
    fun standardAnalyzerWithStopFilterDropsStopWords() {
        val analyzer = AnalyzerChain(StandardAnalyzer, StopFilter())
        val tokens = analyzer.tokenize("body", "the socket is in timeout")
        assertEquals(listOf("socket", "timeout"), tokens.map { it.term })
        assertEquals(listOf(1, 4), tokens.map { it.position })
    }
}
