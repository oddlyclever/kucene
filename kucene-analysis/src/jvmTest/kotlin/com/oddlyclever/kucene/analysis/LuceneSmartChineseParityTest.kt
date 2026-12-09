package com.oddlyclever.kucene.analysis.cn.smart

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.cn.smart.HMMChineseTokenizer as LuceneHMMChineseTokenizer
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer as LuceneSmartChineseAnalyzer
import org.apache.lucene.analysis.cn.smart.Utility as LuceneUtility
import org.apache.lucene.analysis.cn.smart.hhmm.LuceneSmartCnDictBridge
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneSmartChineseParityTest {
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
    fun utilityCharTypesComparisonsAndStopWordsMatchLucene106() {
        for (code in 0..0xFFFF) {
            val ch = Char(code)
            assertEquals(
                LuceneUtility.getCharType(ch),
                SmartChineseUtility.getCharType(ch),
                "getCharType mismatch at U+${code.toString(16)}",
            )
        }

        val arrays = listOf(null, charArrayOf(), "a".toCharArray(), "ab".toCharArray(), "abc".toCharArray(), "abd".toCharArray())
        for (a in arrays) {
            for (b in arrays) {
                assertEquals(LuceneUtility.compareArray(a, 0, b, 0), SmartChineseUtility.compareArray(a, 0, b, 0))
                assertEquals(
                    LuceneUtility.compareArrayByPrefix(a, 0, b, 0),
                    SmartChineseUtility.compareArrayByPrefix(a, 0, b, 0),
                )
            }
        }

        val luceneStopWords = LuceneSmartChineseAnalyzer.getDefaultStopSet().map { String(it as CharArray) }.toSet()
        assertEquals(luceneStopWords, SmartChineseStopWords)
    }

    @Test
    fun hhmmTokenizerAndSmartChineseAnalyzerMatchLucene106() {
        val kTokenizer = HMMChineseTokenizer(
            LuceneSmartCnDictBridge.wordDictionary,
            LuceneSmartCnDictBridge.bigramDictionary,
        )
        val kAnalyzer = SmartChineseAnalyzer(
            LuceneSmartCnDictBridge.wordDictionary,
            LuceneSmartCnDictBridge.bigramDictionary,
        )

        val sentences = listOf(
            "我购买了道具和服装。",
            "北京大学图书馆是一座现代化的建筑！",
            "欢迎使用Lucene 10.6智能中文分词器，２０２６ＡＢＣ。",
            "你好。世界！再见？",
            "Testing mixed English running boxes and 漢字。",
            "   ",
        )

        LuceneSmartChineseAnalyzer().use { lAnalyzer ->
            for (text in sentences) {
                val lTok = LuceneHMMChineseTokenizer().apply { setReader(StringReader(text)) }
                assertEquals(
                    collectStream(lTok),
                    kTokenizer.tokenize("f", text),
                    "HMMChineseTokenizer mismatch for '$text'",
                )
                assertEquals(
                    collectStream(lAnalyzer.tokenStream("f", text)),
                    kAnalyzer.tokenize("f", text),
                    "SmartChineseAnalyzer mismatch for '$text'",
                )
            }
        }
    }
}
