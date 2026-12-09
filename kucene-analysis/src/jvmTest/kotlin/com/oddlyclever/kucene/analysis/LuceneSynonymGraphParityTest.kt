package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.FlattenGraphFilter as LuceneFlattenGraphFilter
import org.apache.lucene.analysis.core.StopFilter as LuceneStopFilter
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.analysis.synonym.SolrSynonymParser as LuceneSolrSynonymParser
import org.apache.lucene.analysis.synonym.SynonymGraphFilter as LuceneSynonymGraphFilter
import org.apache.lucene.analysis.synonym.SynonymMap as LuceneSynonymMap
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneSynonymGraphParityTest {

    private data class TokenTuple(
        val term: String,
        val position: Int,
        val positionLength: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private fun buildLuceneMap(rules: String, dedup: Boolean, expand: Boolean): LuceneSynonymMap {
        val parser = LuceneSolrSynonymParser(dedup, expand, LuceneWhitespaceAnalyzer())
        parser.parse(StringReader(rules))
        return parser.build()
    }

    private fun collectLuceneTokens(stream: TokenStream): List<TokenTuple> {
        val out = ArrayList<TokenTuple>()
        stream.use { ts ->
            val termAtt = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAtt = ts.addAttribute(PositionIncrementAttribute::class.java)
            val posLenAtt = ts.addAttribute(PositionLengthAttribute::class.java)
            val offsetAtt = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            while (ts.incrementToken()) {
                pos += posIncAtt.positionIncrement
                out.add(
                    TokenTuple(
                        term = termAtt.toString(),
                        position = pos,
                        positionLength = posLenAtt.positionLength,
                        startOffset = offsetAtt.startOffset(),
                        endOffset = offsetAtt.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return out
    }

    @Test
    fun synonymGraphAndFlattenMatchLucene10() {
        val rules = """
            # Sample rules covering single, multi, explicit, and greedy overlaps
            fast, quick, rapid
            wifi, wireless network, wi fi
            new york city => nyc
            united states of america, usa, u s a
            a b => x
            a b c => y
            b c => z
            cavy, guinea pig
        """.trimIndent()

        val inputs = listOf(
            "fast car",
            "wifi router",
            "visit new york city today",
            "in united states of america now",
            "u s a team",
            "a b c d",
            "a b d",
            "small cavy pet",
            "rapid wireless network",
            "unrelated words only",
        )

        for (expand in listOf(true, false)) {
            for (ignoreCase in listOf(false, true)) {
                val luceneMap = buildLuceneMap(rules, dedup = true, expand = expand)
                val kuceneMap = SynonymMap.SolrSynonymParser(
                    dedup = true,
                    expand = expand,
                    analyzer = WhitespaceAnalyzer,
                ).parse(rules)

                val luceneAnalyzer = LuceneWhitespaceAnalyzer()
                val kuceneGraphChain = AnalyzerChain(
                    WhitespaceAnalyzer,
                    SynonymGraphFilter(kuceneMap, ignoreCase = ignoreCase),
                )
                val kuceneFlatChain = AnalyzerChain(
                    WhitespaceAnalyzer,
                    SynonymGraphFilter(kuceneMap, ignoreCase = ignoreCase),
                    FlattenGraphFilter(),
                )

                val testInputs =
                    if (ignoreCase) {
                        inputs + listOf("FAST Car", "WiFi Router", "A B C d")
                    } else {
                        inputs
                    }

                for (text in testInputs) {
                    val expectedGraph = collectLuceneTokens(
                        LuceneSynonymGraphFilter(luceneAnalyzer.tokenStream("", text), luceneMap, ignoreCase),
                    )
                    val actualGraph = kuceneGraphChain.tokenize("", text).map {
                        TokenTuple(it.term, it.position, it.positionLength, it.startOffset, it.endOffset)
                    }
                    assertEquals(
                        expectedGraph,
                        actualGraph,
                        "SynonymGraph mismatch for expand=$expand ignoreCase=$ignoreCase text='$text'",
                    )

                    val expectedFlat = collectLuceneTokens(
                        LuceneFlattenGraphFilter(
                            LuceneSynonymGraphFilter(luceneAnalyzer.tokenStream("", text), luceneMap, ignoreCase),
                        ),
                    )
                    val actualFlat = kuceneFlatChain.tokenize("", text).map {
                        TokenTuple(it.term, it.position, it.positionLength, it.startOffset, it.endOffset)
                    }
                    assertEquals(
                        expectedFlat,
                        actualFlat,
                        "FlattenGraph mismatch for expand=$expand ignoreCase=$ignoreCase text='$text'",
                    )
                }
            }
        }
    }

    @Test
    fun flattenGraphWithStopWordHolesMatchesLucene10() {
        val rules = """
            guinea pig, cavy
            wifi, wireless network
        """.trimIndent()
        val luceneMap = buildLuceneMap(rules, dedup = true, expand = true)
        val kuceneMap = SynonymMap.SolrSynonymParser(dedup = true, expand = true, analyzer = WhitespaceAnalyzer).parse(rules)

        val stopWords = setOf("and", "the")
        val luceneStopSet = CharArraySet(stopWords, false)
        val luceneAnalyzer = LuceneWhitespaceAnalyzer()
        val kuceneChain = AnalyzerChain(
            WhitespaceAnalyzer,
            SynonymGraphFilter(kuceneMap),
            StopFilter(stopWords),
            FlattenGraphFilter(),
        )

        for (text in listOf("guinea pig and cat", "the wifi and network")) {
            val luceneStream = LuceneFlattenGraphFilter(
                LuceneStopFilter(
                    LuceneSynonymGraphFilter(luceneAnalyzer.tokenStream("", text), luceneMap, false),
                    luceneStopSet,
                ),
            )
            val expected = collectLuceneTokens(luceneStream)
            val actual = kuceneChain.tokenize("", text).map {
                TokenTuple(it.term, it.position, it.positionLength, it.startOffset, it.endOffset)
            }
            assertEquals(expected, actual, "Hole flatten mismatch for '$text'")
        }
    }
}
