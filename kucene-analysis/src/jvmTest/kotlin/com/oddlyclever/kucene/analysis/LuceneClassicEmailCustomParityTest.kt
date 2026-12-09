package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.Tokenizer as LuceneTokenizer
import org.apache.lucene.analysis.classic.ClassicAnalyzer as LuceneClassicAnalyzer
import org.apache.lucene.analysis.classic.ClassicTokenizer as LuceneClassicTokenizer
import org.apache.lucene.analysis.custom.CustomAnalyzer as LuceneCustomAnalyzer
import org.apache.lucene.analysis.email.UAX29URLEmailAnalyzer as LuceneUAX29URLEmailAnalyzer
import org.apache.lucene.analysis.email.UAX29URLEmailTokenizer as LuceneUAX29URLEmailTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneClassicEmailCustomParityTest {
    private data class RecordedToken(
        val term: String,
        val position: Int,
        val startOffset: Int,
        val endOffset: Int,
        val type: String?,
    )

    private fun runLuceneTokenizer(tokenizer: LuceneTokenizer, text: String): List<RecordedToken> {
        val out = ArrayList<RecordedToken>()
        tokenizer.setReader(StringReader(text))
        val termAttr = tokenizer.addAttribute(CharTermAttribute::class.java)
        val posIncAttr = tokenizer.addAttribute(PositionIncrementAttribute::class.java)
        val offsetAttr = tokenizer.addAttribute(OffsetAttribute::class.java)
        val typeAttr = tokenizer.addAttribute(TypeAttribute::class.java)
        tokenizer.reset()
        var pos = -1
        while (tokenizer.incrementToken()) {
            pos += posIncAttr.positionIncrement
            out.add(
                RecordedToken(
                    term = termAttr.toString(),
                    position = pos,
                    startOffset = offsetAttr.startOffset(),
                    endOffset = offsetAttr.endOffset(),
                    type = typeAttr.type(),
                ),
            )
        }
        tokenizer.end()
        tokenizer.close()
        return out
    }

    private fun runLuceneAnalyzer(analyzer: LuceneAnalyzer, text: String): List<Token> {
        val out = ArrayList<Token>()
        analyzer.tokenStream("body", text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            while (ts.incrementToken()) {
                pos += posIncAttr.positionIncrement
                out.add(Token(termAttr.toString(), pos, offsetAttr.startOffset(), offsetAttr.endOffset()))
            }
            ts.end()
        }
        return out
    }

    @Test
    fun classicTokenizerAndClassicAnalyzerMatchLucene106() {
        val samples = listOf(
            "U.S.A. O'Reilly's AT&T 1,234.56 alice@example.com 192.0.2.1 A-12-B 日本語 A1.B2.",
            "I.B.M. dog's and cats in 2026/04/15; Excite@Home foo_1_bar",
            "toolongword ok",
        )

        for (text in samples) {
            val expectedTokens = runLuceneTokenizer(LuceneClassicTokenizer(), text)
            val actualTokens = ClassicTokenizer().tokenizeWithTypes("body", text).map {
                RecordedToken(it.token.term, it.token.position, it.token.startOffset, it.token.endOffset, it.type)
            }
            assertEquals(expectedTokens, actualTokens, "ClassicTokenizer mismatch on: $text")
        }

        val cappedExpected = runLuceneTokenizer(
            LuceneClassicTokenizer().apply { maxTokenLength = 4 },
            "toolong ok",
        ).map { Token(it.term, it.position, it.startOffset, it.endOffset) }
        val cappedActual = ClassicTokenizer(maxTokenLength = 4).tokenize("body", "toolong ok")
        assertEquals(cappedExpected, cappedActual)

        LuceneClassicAnalyzer(CharArraySet.EMPTY_SET).use { luceneCa ->
            val kuceneCa = ClassicAnalyzer(stopWords = emptySet())
            for (text in samples) {
                assertEquals(runLuceneAnalyzer(luceneCa, text), kuceneCa.tokenize("body", text))
            }
        }
    }

    @Test
    fun uax29UrlEmailTokenizerAndAnalyzerMatchLucene106() {
        val samples = listOf(
            "Visit https://example.com/docs?q=1#top or www.example.org, " +
                "mailto:alice.smith+tag@example.com!",
            "Email user.name@sub.example.com and http://127.0.0.1:8080/health or ftp://files.example.net/dir/f.gz",
            "Regular words café 1,000.50 don't 🚀",
        )

        for (text in samples) {
            val expected = runLuceneTokenizer(LuceneUAX29URLEmailTokenizer(), text)
                .map { Token(it.term, it.position, it.startOffset, it.endOffset) }
            val actual = UAX29URLEmailTokenizer().tokenize("body", text)
            assertEquals(expected, actual, "UAX29URLEmailTokenizer mismatch on: $text")
        }

        LuceneUAX29URLEmailAnalyzer(CharArraySet.EMPTY_SET).use { luceneEa ->
            val kuceneEa = UAX29URLEmailAnalyzer(stopWords = emptySet())
            for (text in samples) {
                assertEquals(runLuceneAnalyzer(luceneEa, text), kuceneEa.tokenize("body", text))
            }
        }
    }

    @Test
    fun customAnalyzerMatchesLucene106() {
        val luceneCustom = LuceneCustomAnalyzer.builder()
            .addCharFilter("htmlStrip")
            .withTokenizer("standard")
            .addTokenFilter("lowercase")
            .addTokenFilter("asciiFolding")
            .addTokenFilter("reverseString")
            .build()

        val kuceneCustom = CustomAnalyzer.builder()
            .addCharFilter("htmlStrip")
            .withTokenizer("standard")
            .addTokenFilter("lowercase")
            .addTokenFilter("asciiFolding")
            .addTokenFilter("reverseString")
            .build()

        val sample = "<p>Café crème and naïve</p>"
        luceneCustom.use {
            assertEquals(runLuceneAnalyzer(it, sample), kuceneCustom.tokenize("body", sample))
        }
    }
}
