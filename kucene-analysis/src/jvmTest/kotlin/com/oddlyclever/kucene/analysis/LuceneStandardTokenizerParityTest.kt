package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.TypeAttribute
import org.apache.lucene.analysis.standard.StandardTokenizer as LuceneStandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute as LuceneOffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute as LucenePositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute as LuceneTypeAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneStandardTokenizerParityTest {
    private fun runLucene(text: String, maxLen: Int = LuceneStandardTokenizer.TOKEN_TYPES.size.let { 255 }): Pair<List<String>, Int> {
        val tok = LuceneStandardTokenizer().apply {
            setMaxTokenLength(maxLen)
            setReader(StringReader(text))
            reset()
        }
        val termAtt = tok.getAttribute(LuceneCharTermAttribute::class.java)
        val typeAtt = tok.getAttribute(LuceneTypeAttribute::class.java)
        val offAtt = tok.getAttribute(LuceneOffsetAttribute::class.java)
        val posAtt = tok.getAttribute(LucenePositionIncrementAttribute::class.java)
        val out = ArrayList<String>()
        while (tok.incrementToken()) {
            out.add("${termAtt}:${typeAtt.type()}[${offAtt.startOffset()},${offAtt.endOffset()}]+${posAtt.getPositionIncrement()}")
        }
        tok.end()
        val endOffset = offAtt.endOffset()
        tok.close()
        return out to endOffset
    }

    private fun runKucene(text: String, maxLen: Int = 255): Pair<List<String>, Int> {
        val tok = StandardTokenizer().apply {
            setMaxTokenLength(maxLen)
            setReader(text)
            reset()
        }
        val termAtt = tok.getAttribute<CharTermAttribute>()!!
        val typeAtt = tok.getAttribute<TypeAttribute>()!!
        val offAtt = tok.getAttribute<OffsetAttribute>()!!
        val posAtt = tok.getAttribute<PositionIncrementAttribute>()!!
        val out = ArrayList<String>()
        while (tok.incrementToken()) {
            out.add("${termAtt}:${typeAtt.type()}[${offAtt.startOffset()},${offAtt.endOffset()}]+${posAtt.getPositionIncrement()}")
        }
        tok.end()
        val endOffset = offAtt.endOffset()
        tok.close()
        return out to endOffset
    }

    @Test
    fun standardTokenizerMatchesLuceneAcrossScriptsAndMaxTokenLength() {
        val samples = listOf(
            "Don't stop 3.14 or 1,000_foo! user_name http2",
            "東京 ひらがな カタカナ 한글 😀 👨‍💻 🇺🇸",
            "สวัสดีครับ 12345 — end.",
        )
        for (sample in samples) {
            assertEquals(runLucene(sample), runKucene(sample), "Mismatch on '$sample'")
        }
        val longSample = "abcdefghij 123456 xy"
        assertEquals(runLucene(longSample, maxLen = 4), runKucene(longSample, maxLen = 4))
    }
}
