package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArrayMap
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.WordlistLoader as LuceneWordlistLoader
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.minhash.MinHashFilter as LuceneMinHashFilter
import org.apache.lucene.analysis.shingle.ShingleFilter as LuceneShingleFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.util.Version
import java.io.ByteArrayInputStream
import java.io.StringReader
import java.nio.charset.StandardCharsets
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMinHashAndWordlistParityTest {
    private data class RichToken(
        val term: String,
        val position: Int,
        val positionLength: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private fun toRich(tokens: List<Token>): List<RichToken> =
        tokens.map { RichToken(it.term, it.position, it.positionLength, it.startOffset, it.endOffset) }

    private fun tokenizeRichLucene(analyzer: LuceneAnalyzer, field: String, text: String): List<RichToken> {
        val out = ArrayList<RichToken>()
        analyzer.tokenStream(field, text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val posLenAttr = ts.addAttribute(PositionLengthAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            while (ts.incrementToken()) {
                pos += posIncAttr.positionIncrement
                out.add(
                    RichToken(
                        term = termAttr.toString(),
                        position = pos,
                        positionLength = posLenAttr.positionLength,
                        startOffset = offsetAttr.startOffset(),
                        endOffset = offsetAttr.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return out
    }

    @Test
    fun minHashFilterMatchesLuceneBitForBit() {
        val configs = listOf(
            MinHashFilter(hashCount = 1, bucketCount = 512, hashSetSize = 1, withRotation = true),
            MinHashFilter(hashCount = 1, bucketCount = 16, hashSetSize = 1, withRotation = false),
            MinHashFilter(hashCount = 4, bucketCount = 8, hashSetSize = 1, withRotation = true),
            MinHashFilter(hashCount = 2, bucketCount = 4, hashSetSize = 3, withRotation = false),
        )
        val inputs = listOf(
            "the quick brown fox jumps over the lazy dog in the park today",
            "caf\u00E9 r\u00E9sum\u00E9 na\u00EFve alpha beta gamma delta epsilon zeta eta",
            "single",
            "",
        )

        for (cfg in configs) {
            val lAnalyzer = object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src = LuceneWhitespaceTokenizer()
                    val sf = LuceneShingleFilter(src, 2, 3)
                    val mh = LuceneMinHashFilter(
                        sf,
                        cfg.hashCount,
                        cfg.bucketCount,
                        cfg.hashSetSize,
                        cfg.withRotation,
                    )
                    return TokenStreamComponents(src, mh)
                }
            }
            val kAnalyzer = AnalyzerChain(
                WhitespaceAnalyzer,
                ShingleFilter(minShingleSize = 2, maxShingleSize = 3),
                cfg,
            )

            for (text in inputs) {
                assertEquals(
                    tokenizeRichLucene(lAnalyzer, "f", text),
                    toRich(kAnalyzer.tokenize("f", text)),
                    "MinHash parity mismatch (${cfg.hashCount},${cfg.bucketCount},${cfg.hashSetSize},${cfg.withRotation}) on '$text'",
                )
            }
        }
    }

    @Test
    fun wordlistLoaderMatchesLucene() {
        val rawWords = "  alpha \n\n beta\r\n  gamma  \n"
        val lWords = LuceneWordlistLoader.getWordSet(StringReader(rawWords), CharArraySet(16, false))
            .map { String(it as CharArray) }.toSet()
        assertEquals(lWords, WordlistLoader.getWordSet(rawWords))

        val commented = "# header\nalpha\n  # indented\nbeta\n\ngamma\n"
        val lCommented = LuceneWordlistLoader.getWordSet(StringReader(commented), "#", CharArraySet(16, false))
            .map { String(it as CharArray) }.toSet()
        assertEquals(lCommented, WordlistLoader.getWordSet(commented, "#"))

        val snowball = " | comment\nle la les | articles\nde   du\n"
        val lSnowball = LuceneWordlistLoader.getSnowballWordSet(StringReader(snowball), CharArraySet(16, false))
            .map { String(it as CharArray) }.toSet()
        assertEquals(lSnowball, WordlistLoader.getSnowballWordSet(snowball))

        val stemText = "running\trun\nclasses\tclass\nwalks\twalk\n"
        val lStemMap = LuceneWordlistLoader.getStemDict(
            StringReader(stemText),
            CharArrayMap<String>(16, false),
        )
        val lStems = LinkedHashMap<String, String>().apply {
            for (k in lStemMap.keys) {
                put(String(k as CharArray), lStemMap.get(k)!!)
            }
        }
        assertEquals(lStems, WordlistLoader.getStemDict(stemText))

        val linesText = "\uFEFF# bom header\n\n  alpha  \n# skip\nbeta\ngamma\n"
        val lLines = LuceneWordlistLoader.getLines(
            ByteArrayInputStream(linesText.toByteArray(StandardCharsets.UTF_8)),
            StandardCharsets.UTF_8,
        )
        assertEquals(lLines, WordlistLoader.getLines(linesText))
    }
}
