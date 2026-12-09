package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.cjk.CJKWidthCharFilter as LuceneCJKWidthCharFilter
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.miscellaneous.DateRecognizerFilter as LuceneDateRecognizerFilter
import org.apache.lucene.analysis.standard.StandardTokenizer as LuceneStandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCJKCharAndDateParityTest {

    @Test
    fun cjkWidthCharFilterMatchesLucene106TextAndCorrectOffsets() {
        val inputs = listOf(
            "",
            "\uFF21\uFF22\uFF23\uFF11\uFF12\uFF13",
            "\uFF76\uFF9E\uFF77\uFF9E \uFF8A\uFF9F\uFF8B\uFF9F \uFF71\uFF9E\uFF9F",
            "plain \uFF73\uFF9E\uFF9C\uFF9E\uFF65\uFF9D\uFF9E text \uFF01\uFF5E",
        )
        for (raw in inputs) {
            val lcf = LuceneCJKWidthCharFilter(StringReader(raw))
            val lBuf = StringBuilder()
            var c = lcf.read()
            while (c != -1) {
                lBuf.append(c.toChar())
                c = lcf.read()
            }
            val expectedText = lBuf.toString()
            val expectedMap = (0..expectedText.length).map { lcf.correctOffset(it) }

            val actual = CJKWidthCharFilter.filter(raw)
            assertEquals(expectedText, actual.text)
            assertEquals(expectedMap, (0..actual.text.length).map { actual.correctOffset(it) })

            // Verify end-to-end tokenized offsets after StandardTokenizer match Lucene 10.6.
            val lt = LuceneStandardTokenizer().apply {
                setReader(LuceneCJKWidthCharFilter(StringReader(raw)))
            }
            val lTerm = lt.addAttribute(CharTermAttribute::class.java)
            val lOff = lt.addAttribute(OffsetAttribute::class.java)
            val expectedTokens = ArrayList<Triple<String, Int, Int>>()
            lt.reset()
            while (lt.incrementToken()) {
                expectedTokens.add(Triple(lTerm.toString(), lOff.startOffset(), lOff.endOffset()))
            }
            lt.end()
            lt.close()

            val kChain = AnalyzerChain(
                charFilters = listOf(CJKWidthCharFilter),
                base = Uax29StandardTokenizer(),
            )
            val actualTokens = kChain.tokenize("f", raw).map {
                Triple(it.term, it.startOffset, it.endOffset)
            }
            assertEquals(expectedTokens, actualTokens)
        }
    }

    @Test
    fun dateRecognizerFilterMatchesLucene106() {
        val cases = listOf(
            "MM/dd/yyyy" to "The red fox jumped over the lazy dogs on 7/11/2006 The dogs finally reacted on 7/12/2006",
            "yyyy-MM-dd" to "release 2024-02-29 invalid foo-bar-baz next 2026-12-07 done",
        )
        for ((pattern, text) in cases) {
            val sdf = SimpleDateFormat(pattern, Locale.ENGLISH).apply { isLenient = false }
            val lSrc = LuceneWhitespaceTokenizer().apply { setReader(StringReader(text)) }
            val lf = LuceneDateRecognizerFilter(lSrc, sdf)
            val termAtt = lf.addAttribute(CharTermAttribute::class.java)
            val posAtt = lf.addAttribute(PositionIncrementAttribute::class.java)
            val offAtt = lf.addAttribute(OffsetAttribute::class.java)
            val expected = ArrayList<List<Any>>()
            lf.reset()
            var pos = -1
            while (lf.incrementToken()) {
                pos += posAtt.positionIncrement
                expected.add(listOf(termAtt.toString(), pos, offAtt.startOffset(), offAtt.endOffset()))
            }
            lf.end()
            lf.close()

            val actual = DateRecognizerFilter(pattern).filter(WhitespaceAnalyzer.tokenize("f", text)).map {
                listOf<Any>(it.term, it.position, it.startOffset, it.endOffset)
            }
            assertEquals(expected, actual, "Mismatch for pattern=$pattern")
        }
    }
}
