package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.LowerCaseFilter as LuceneLowerCaseFilter
import org.apache.lucene.analysis.StopFilter as LuceneStopFilter
import org.apache.lucene.analysis.core.KeywordAnalyzer as LuceneKeywordAnalyzer
import org.apache.lucene.analysis.core.SimpleAnalyzer as LuceneSimpleAnalyzer
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.analysis.en.EnglishAnalyzer
import org.apache.lucene.analysis.standard.StandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneAnalysisCompatibilityTest {
    private val samples = listOf(
        "The quick brown fox jumps over the lazy dog.",
        "ERROR 504: socket timeout on retry during handshake",
        "camelCase snake_case_123 /var/log/app.log",
        "   leading and trailing   spaces  ",
        "",
    )

    @Test
    fun whitespaceAnalyzerMatchesLucene() {
        LuceneWhitespaceAnalyzer().use { lucene ->
            for (text in samples) {
                assertEquals(
                    tokenizeWithLucene(lucene, "body", text),
                    WhitespaceAnalyzer.tokenize("body", text),
                    "WhitespaceAnalyzer mismatch for <$text>",
                )
            }
        }
    }

    @Test
    fun keywordAnalyzerMatchesLucene() {
        LuceneKeywordAnalyzer().use { lucene ->
            for (text in samples.filter { it.isNotEmpty() }) {
                assertEquals(
                    tokenizeWithLucene(lucene, "id", text),
                    KeywordAnalyzer.tokenize("id", text),
                    "KeywordAnalyzer mismatch for <$text>",
                )
            }
        }
    }

    @Test
    fun simpleAnalyzerMatchesLucene() {
        LuceneSimpleAnalyzer().use { lucene ->
            for (text in samples) {
                assertEquals(
                    tokenizeWithLucene(lucene, "body", text),
                    SimpleAnalyzer.tokenize("body", text),
                    "SimpleAnalyzer mismatch for <$text>",
                )
            }
        }
    }

    @Test
    fun standardWithEnglishStopWordsMatchesLucene() {
        val kucene = AnalyzerChain(StandardAnalyzer, StopFilter())
        val lucene = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val tokenizer = StandardTokenizer()
                var stream = LuceneLowerCaseFilter(tokenizer)
                val stopStream = LuceneStopFilter(stream, EnglishAnalyzer.ENGLISH_STOP_WORDS_SET)
                return TokenStreamComponents(tokenizer, stopStream)
            }
        }
        val stopSamples = listOf(
            "The quick brown fox jumps over the lazy dog.",
            "ERROR 504: socket timeout on retry during handshake",
            "the socket is in timeout and will not retry",
            "   leading and trailing   spaces  ",
            "",
        )
        lucene.use {
            for (text in stopSamples) {
                assertEquals(
                    tokenizeWithLucene(it, "body", text),
                    kucene.tokenize("body", text),
                    "Standard+StopFilter mismatch for <$text>",
                )
            }
        }
    }

    private fun tokenizeWithLucene(
        analyzer: LuceneAnalyzer,
        field: String,
        text: String,
    ): List<Token> {
        val tokens = mutableListOf<Token>()
        analyzer.tokenStream(field, text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var position = -1
            while (ts.incrementToken()) {
                position += posIncAttr.positionIncrement
                tokens.add(
                    Token(
                        term = termAttr.toString(),
                        position = position,
                        startOffset = offsetAttr.startOffset(),
                        endOffset = offsetAttr.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return tokens
    }
}
