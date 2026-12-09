package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.miscellaneous.WordDelimiterFilter as LuceneWordDelimiterFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneWordDelimiterFilterParityTest {
    private fun collectStream(ts: TokenStream): List<Token> {
        val termAttr = ts.addAttribute(CharTermAttribute::class.java)
        val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
        val offAttr = ts.addAttribute(OffsetAttribute::class.java)
        ts.reset()
        val out = ArrayList<Token>()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncAttr.positionIncrement
            out.add(Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()))
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    @Suppress("DEPRECATION")
    fun wordDelimiterFilterMatchesLucene106() {
        val inputs = listOf(
            "PowerShot SD500 O'Neil's",
            "Super-Duper-XL500-42-AutoCoder!",
            "A's+B's&C's --- wi-fi",
            "//hello---there, 'dude'",
            "Wi-Fi 42-43 foo---bar",
        )
        val flagConfigs = listOf(
            WordDelimiterFilter.DEFAULT_CONFIGURATION_FLAGS,
            WordDelimiterFilter.DEFAULT_CONFIGURATION_FLAGS or WordDelimiterFilter.CATENATE_WORDS,
            WordDelimiterFilter.DEFAULT_CONFIGURATION_FLAGS or WordDelimiterFilter.CATENATE_NUMBERS,
            WordDelimiterFilter.DEFAULT_CONFIGURATION_FLAGS or WordDelimiterFilter.CATENATE_ALL,
            WordDelimiterFilter.DEFAULT_CONFIGURATION_FLAGS or WordDelimiterFilter.PRESERVE_ORIGINAL or WordDelimiterFilter.CATENATE_WORDS,
        )
        val protectedSet = setOf("Wi-Fi")
        val lProtected = CharArraySet(protectedSet, false)

        for (flags in flagConfigs) {
            val kFilter = WordDelimiterFilter(flags, protectedSet)
            for (text in inputs) {
                val lWs = WhitespaceTokenizer().apply { setReader(StringReader(text)) }
                val lFilter = LuceneWordDelimiterFilter(lWs, flags, lProtected)
                val lTokens = collectStream(lFilter)
                val kTokens = kFilter.filter(UnicodeWhitespaceTokenizer.tokenize("f", text))
                assertEquals(lTokens, kTokens, "WordDelimiterFilter parity mismatch for flags=$flags text='$text'")
            }
        }
    }
}
