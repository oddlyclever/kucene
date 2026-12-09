package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.boost.DelimitedBoostTokenFilter as LuceneDelimitedBoostTokenFilter
import org.apache.lucene.analysis.compound.HyphenationCompoundWordTokenFilter as LuceneHyphenationCompoundWordTokenFilter
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.th.ThaiCharFilter as LuceneThaiCharFilter
import org.apache.lucene.analysis.th.ThaiNormalizationFilter as LuceneThaiNormalizationFilter
import org.apache.lucene.analysis.th.ThaiRepeatFilter as LuceneThaiRepeatFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.search.BoostAttribute
import org.xml.sax.InputSource
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneThaiHyphenationAndBoostParityTest {

    private data class RichToken(
        val term: String,
        val position: Int,
        val startOffset: Int,
        val endOffset: Int,
        val boost: Float = 1f,
    )

    private fun drainLucene(ts: TokenStream, captureBoost: Boolean = false): List<RichToken> {
        val termAtt = ts.addAttribute(CharTermAttribute::class.java)
        val posIncAtt = ts.addAttribute(PositionIncrementAttribute::class.java)
        val offAtt = ts.addAttribute(OffsetAttribute::class.java)
        val boostAtt = if (captureBoost) ts.addAttribute(BoostAttribute::class.java) else null

        val out = ArrayList<RichToken>()
        ts.reset()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncAtt.positionIncrement
            out.add(
                RichToken(
                    term = termAtt.toString(),
                    position = pos,
                    startOffset = offAtt.startOffset(),
                    endOffset = offAtt.endOffset(),
                    boost = boostAtt?.boost ?: 1f,
                ),
            )
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    fun thaiCharNormalizationAndRepeatMatchLucene106() {
        val charSamples = listOf(
            "\u0E40\u0E40\u0E01\u200B\u0E02\u0E4D\u0E48\u0E32\u0E14\u0E48\u0E35\u0E45",
            "\u0E24\u0E45 \u0E26\u0E45 \u0E01\u0E45 \u0E02\u0E4D\u0E32 \u0E04\u0E35\u0E35\u0E48\u0E48",
            "\uFEFF\u200C\u200D\u0E21\u0E32\u0E01",
        )
        for (raw in charSamples) {
            val lcf = LuceneThaiCharFilter(StringReader(raw))
            val sb = StringBuilder()
            val buf = CharArray(128)
            while (true) {
                val n = lcf.read(buf, 0, buf.size)
                if (n == -1) break
                sb.append(buf, 0, n)
            }
            val lText = sb.toString()
            val kFiltered = ThaiCharFilter.filter(raw)
            assertEquals(lText, kFiltered.text, "text mismatch for raw=$raw")
            for (i in 0..kFiltered.text.length) {
                assertEquals(lcf.correctOffset(i), kFiltered.correctOffset(i), "offset($i) mismatch for raw=$raw")
            }
        }

        val tokenSamples = listOf(
            "\u0E48\u0E01\u200B\u0E40\u0E40 \u0E02\u0E4D\u0E48\u0E32 \u0E14\u0E48\u0E35\u0E45 \u0E21\u0E32\u0E01\u0E48\u0E49",
            "\u0E46 \u0E14\u0E35 \u0E46\u0E46 \u0E21\u0E32\u0E01\u0E46 \u0E1E\u0E2D \u0E46 \u0E08\u0E1A",
        )
        for (sample in tokenSamples) {
            val lSrc = LuceneWhitespaceTokenizer().apply { setReader(sample.reader()) }
            val lStream = LuceneThaiRepeatFilter(LuceneThaiNormalizationFilter(lSrc))
            val kOut = ThaiRepeatFilter.filter(
                ThaiNormalizationFilter.filter(WhitespaceAnalyzer.tokenize("f", sample)),
            )
            assertEquals(
                drainLucene(lStream),
                kOut.map { RichToken(it.term, it.position, it.startOffset, it.endOffset) },
                "token parity mismatch for sample=$sample",
            )
        }
    }

    @Test
    fun hyphenationCompoundWordTokenFilterMatchesLucene106() {
        val xml = """
            <hyphenation-info>
              <classes>
                aA bB cC dD eE fF gG hH iI jJ kK lL mM nN oO pP qQ rR sS tT uU vV wW xX yY zZ
              </classes>
              <exceptions>
                ta-ble
              </exceptions>
              <patterns>
                .do1n
                au3da
                pf3sch
                1sch
                fa1h
                rt3ge
                ll3s
              </patterns>
            </hyphenation-info>
        """.trimIndent()

        val lTree = LuceneHyphenationCompoundWordTokenFilter.getHyphenationTree(InputSource(StringReader(xml)))
        val kTree = HyphenationTree.fromXml(xml)

        val dictWords = setOf("donau", "dampf", "schiff", "fahrts", "gesellschaft", "gesell", "schaft", "table")
        val lDict = CharArraySet(dictWords, false)
        val inputText = "donaudampfschiff table donaudampfschifffahrtsgesellschaft dampfschiff"
        val baseTokens = WhitespaceAnalyzer.tokenize("f", inputText)

        for (onlyLongest in listOf(false, true)) {
            for (noSub in listOf(false, true)) {
                for (noOverlap in listOf(false, true)) {
                    val lSrc = LuceneWhitespaceTokenizer().apply { setReader(inputText.reader()) }
                    val lFilter = LuceneHyphenationCompoundWordTokenFilter(
                        lSrc,
                        lTree,
                        lDict,
                        5,
                        2,
                        15,
                        onlyLongest,
                        noSub,
                        noOverlap,
                    )
                    val kFilter = HyphenationCompoundWordTokenFilter(
                        hyphenator = kTree,
                        dictionary = dictWords,
                        minWordSize = 5,
                        minSubwordSize = 2,
                        maxSubwordSize = 15,
                        onlyLongestMatch = onlyLongest,
                        noSubMatches = noSub,
                        noOverlappingMatches = noOverlap,
                    )
                    assertEquals(
                        drainLucene(lFilter),
                        kFilter.filter(baseTokens).map {
                            RichToken(it.term, it.position, it.startOffset, it.endOffset)
                        },
                        "onlyLongest=$onlyLongest noSub=$noSub noOverlap=$noOverlap",
                    )
                }
            }
        }
    }

    @Test
    fun delimitedBoostTokenFilterMatchesLucene106() {
        val text = "foo|0.7 bar baz|2.25 qux|0"
        val lSrc = LuceneWhitespaceTokenizer().apply { setReader(text.reader()) }
        val lBoost = LuceneDelimitedBoostTokenFilter(lSrc, '|')
        val kBoost = DelimitedBoostTokenFilter('|').filter(
            WhitespaceAnalyzer.tokenize("f", text).map { it.toAttributed() },
        )
        assertEquals(
            drainLucene(lBoost, captureBoost = true),
            kBoost.map { RichToken(it.token.term, it.token.position, it.token.startOffset, it.token.endOffset, it.boost) },
        )
    }
}
