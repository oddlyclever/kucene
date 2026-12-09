package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.cjk.CJKWidthCharFilter
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.ja.JapaneseCompletionFilter as LuceneJapaneseCompletionFilter
import org.apache.lucene.analysis.ja.JapaneseTokenizer
import org.apache.lucene.analysis.ja.tokenattributes.ReadingAttribute
import org.apache.lucene.analysis.ko.KoreanPartOfSpeechStopFilter as LuceneKoreanPosStopFilter
import org.apache.lucene.analysis.ko.POS as LucenePOS
import org.apache.lucene.analysis.miscellaneous.ConcatenatingTokenStream as LuceneConcatenatingTokenStream
import org.apache.lucene.analysis.miscellaneous.EmptyTokenStream as LuceneEmptyTokenStream
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.util.OpenStringBuilder as LuceneOpenStringBuilder
import org.apache.lucene.analysis.util.RollingCharBuffer as LuceneRollingCharBuffer
import java.io.Reader
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCompletionKoreanPosAndStreamUtilsParityTest {
    private fun collectStream(ts: TokenStream): List<Token> {
        val termAttr = ts.addAttribute(CharTermAttribute::class.java)
        val posIncrAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
        val offAttr = ts.addAttribute(OffsetAttribute::class.java)
        ts.reset()
        val out = ArrayList<Token>()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncrAttr.positionIncrement
            out.add(Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()))
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    fun japaneseCompletionFilterMatchesLucene106() {
        val samples = listOf("東京", "東京都", "ドラえもん", "ソースコード", "反社会的勢力", "是々の", "東京ｔ", "サッｋ", "々")
        for (mode in listOf(false to JapaneseCompletionFilter.Mode.INDEX, true to JapaneseCompletionFilter.Mode.QUERY)) {
            val lMode = if (mode.first) LuceneJapaneseCompletionFilter.Mode.QUERY else LuceneJapaneseCompletionFilter.Mode.INDEX
            val luceneAnalyzer = object : Analyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val tok = JapaneseTokenizer(null, true, JapaneseTokenizer.Mode.NORMAL)
                    return TokenStreamComponents(tok, LuceneJapaneseCompletionFilter(tok, lMode))
                }

                override fun initReader(fieldName: String, reader: Reader): Reader = CJKWidthCharFilter(reader)
                override fun initReaderForNormalization(fieldName: String, reader: Reader): Reader = CJKWidthCharFilter(reader)
            }
            val rawTokenizer = JapaneseTokenizer(null, true, JapaneseTokenizer.Mode.NORMAL)
            val kFilter = JapaneseCompletionFilter(mode.second)

            luceneAnalyzer.use {
                for (sample in samples) {
                    val expected = collectStream(luceneAnalyzer.tokenStream("f", sample))

                    rawTokenizer.setReader(CJKWidthCharFilter(StringReader(sample)))
                    val termAttr = rawTokenizer.addAttribute(CharTermAttribute::class.java)
                    val readingAttr = rawTokenizer.addAttribute(ReadingAttribute::class.java)
                    val offAttr = rawTokenizer.addAttribute(OffsetAttribute::class.java)
                    rawTokenizer.reset()
                    val inputs = ArrayList<JapaneseCompletionInput>()
                    while (rawTokenizer.incrementToken()) {
                        inputs.add(
                            JapaneseCompletionInput(
                                surface = termAttr.toString(),
                                reading = readingAttr.reading,
                                startOffset = offAttr.startOffset(),
                                endOffset = offAttr.endOffset(),
                            ),
                        )
                    }
                    rawTokenizer.end()
                    rawTokenizer.close()

                    assertEquals(
                        expected,
                        kFilter.filterWithReadings(inputs),
                        "Completion parity mismatch for '$sample' (mode=${mode.second})",
                    )
                }
            }
        }
    }

    @Test
    fun koreanPosAndStopTagsMatchLucene106() {
        val luceneTags = LucenePOS.Tag.entries
        val kuceneTags = KoreanPOS.Tag.entries
        assertEquals(luceneTags.map { it.name }, kuceneTags.map { it.name })
        for (i in luceneTags.indices) {
            assertEquals(luceneTags[i].code(), kuceneTags[i].code())
            assertEquals(luceneTags[i].description(), kuceneTags[i].description)
            assertEquals(luceneTags[i].name, KoreanPOS.resolveTag(i.toByte()).name)
        }
        assertEquals(
            LucenePOS.Type.entries.map { it.name },
            KoreanPOS.Type.entries.map { it.name },
        )
        assertEquals(
            LuceneKoreanPosStopFilter.DEFAULT_STOP_TAGS.map { it.name }.toSet(),
            KoreanPartOfSpeechStopFilter.DEFAULT_STOP_TAGS.map { it.name }.toSet(),
        )
    }

    @Test
    fun concatenatingEmptyRollingBufferAndOpenStringBuilderMatchLucene106() {
        assertEquals(emptyList(), collectStream(LuceneEmptyTokenStream()))
        assertEquals(emptyList(), EmptyTokenStream.tokenize("f", "ignored"))

        val texts = listOf("first second", "third fourth fifth")
        val lConcat = LuceneConcatenatingTokenStream(
            LuceneWhitespaceTokenizer().apply { setReader(StringReader(texts[0])) },
            LuceneWhitespaceTokenizer().apply { setReader(StringReader(texts[1])) },
        )
        val kConcat = ConcatenatingTokenStream(
            WhitespaceAnalyzer.tokenize("f", texts[0]),
            WhitespaceAnalyzer.tokenize("f", texts[1]),
        ).toList()
        assertEquals(collectStream(lConcat), kConcat)

        val payload = (0 until 1500).map { ('a'.code + (it % 26)).toChar() }.joinToString("")
        val lRcb = LuceneRollingCharBuffer().apply { reset(StringReader(payload)) }
        val kRcb = RollingCharBuffer().apply { reset(payload) }
        for (i in payload.indices) {
            assertEquals(lRcb.get(i), kRcb.get(i), "char mismatch at $i")
            if (i >= 50 && i % 50 == 0) {
                assertEquals(lRcb.get(i - 20, 21).concatToString(), kRcb.get(i - 20, 21).concatToString())
                lRcb.freeBefore(i - 10)
                kRcb.freeBefore(i - 10)
            }
        }
        assertEquals(lRcb.get(payload.length), kRcb.get(payload.length))

        val lOsb = LuceneOpenStringBuilder()
        val kOsb = OpenStringBuilder()
        lOsb.write("alpha")
        kOsb.write("alpha")
        lOsb.append('-')
        kOsb.append('-')
        lOsb.append("xyzbeta", 3, 7)
        kOsb.append("xyzbeta", 3, 7)
        lOsb.setCharAt(2, 'P')
        kOsb.setCharAt(2, 'P')
        assertEquals(lOsb.toString(), kOsb.toString())
        assertEquals(lOsb.toCharArray().toList(), kOsb.toCharArray().toList())
        assertEquals(lOsb.size(), kOsb.size())
    }
}
