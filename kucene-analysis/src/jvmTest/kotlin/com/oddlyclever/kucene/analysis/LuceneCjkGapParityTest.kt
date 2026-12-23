package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.cn.smart.SmartChineseAnalyzer
import com.oddlyclever.kucene.analysis.ja.JapaneseIterationMarkCharFilterFactory
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.GraphvizFormatter
import org.apache.lucene.analysis.cn.smart.SmartChineseAnalyzer as LuceneSmartChineseAnalyzer
import org.apache.lucene.analysis.ja.JapaneseAnalyzer as LuceneJapaneseAnalyzer
import org.apache.lucene.analysis.ja.JapaneseIterationMarkCharFilterFactory as LuceneJaIterFactory
import org.apache.lucene.analysis.ja.JapaneseNumberFilter as LuceneJaNumberFilter
import org.apache.lucene.analysis.ja.JapaneseTokenizer as LuceneJaTokenizer
import org.apache.lucene.analysis.ja.dict.CharacterDefinition as LuceneJaCharDef
import org.apache.lucene.analysis.ja.dict.UnknownDictionary as LuceneJaUnknownDict
import org.apache.lucene.analysis.ko.KoreanNumberFilter as LuceneKoNumberFilter
import org.apache.lucene.analysis.ko.dict.CharacterDefinition as LuceneKoCharDef
import org.apache.lucene.analysis.ko.dict.UserDictionary as LuceneKoUserDict
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneCjkGapParityTest {

    @Test
    fun stopSetsIterationMarksNumberParsingAndCharDefsMatchLucene106() {
        val lSmartStop = LuceneSmartChineseAnalyzer.getDefaultStopSet().map { (it as CharArray).concatToString() }.toSet()
        assertEquals(lSmartStop, SmartChineseAnalyzer.getDefaultStopSet())

        val lJaStopWords = LuceneJapaneseAnalyzer.getDefaultStopSet().map { (it as CharArray).concatToString() }.toSet()
        assertEquals(lJaStopWords, JapaneseAnalyzer.getDefaultStopSet())
        assertEquals(LuceneJapaneseAnalyzer.getDefaultStopTags(), JapaneseAnalyzer.getDefaultStopTags())

        // Iteration mark factory normalize parity
        val args = mutableMapOf("normalizeKanji" to "true", "normalizeKana" to "true")
        val lIter = LuceneJaIterFactory(args).normalize(StringReader("時々 ところゞゝ"))
        val lIterText = buildString {
            val buf = CharArray(64)
            var n = lIter.read(buf)
            while (n >= 0) {
                append(buf, 0, n)
                n = lIter.read(buf)
            }
        }
        val kIter = JapaneseIterationMarkCharFilterFactory(mapOf("normalizeKanji" to "true", "normalizeKana" to "true"))
        assertEquals(lIterText, kIter.normalize("時々 ところゞゝ"))

        // JapaneseNumberFilter parseMediumKanjiNumeral / parseLargeKanjiNumeral / NumberBuffer parity
        val lJaNum = LuceneJaNumberFilter(org.apache.lucene.analysis.core.KeywordTokenizer())
        val kJaNum = JapaneseNumberFilter()
        val lJaBuf = LuceneJaNumberFilter.NumberBuffer("百億")
        val kJaBuf = JapaneseNumberFilter.NumberBuffer("百億")
        assertEquals(lJaNum.parseMediumKanjiNumeral(lJaBuf)?.toPlainString(), kJaNum.parseMediumKanjiNumeral(kJaBuf))
        assertEquals(lJaBuf.position(), kJaBuf.position())
        assertEquals(lJaNum.parseLargeKanjiNumeral(lJaBuf)?.toPlainString(), kJaNum.parseLargeKanjiNumeral(kJaBuf))
        assertEquals(lJaBuf.position(), kJaBuf.position())

        // KoreanNumberFilter parseMediumHangulNumeral / parseLargeHangulNumeral / NumberBuffer parity
        val lKoNum = LuceneKoNumberFilter(org.apache.lucene.analysis.core.KeywordTokenizer())
        val kKoNum = KoreanNumberFilter()
        val lKoBuf = LuceneKoNumberFilter.NumberBuffer("십만")
        val kKoBuf = KoreanNumberFilter.NumberBuffer("십만")
        assertEquals(lKoNum.parseMediumHangulNumeral(lKoBuf)?.toPlainString(), kKoNum.parseMediumHangulNumeral(kKoBuf))
        assertEquals(lKoBuf.position(), kKoBuf.position())
        assertEquals(lKoNum.parseLargeHangulNumeral(lKoBuf)?.toPlainString(), kKoNum.parseLargeHangulNumeral(kKoBuf))
        assertEquals(lKoBuf.position(), kKoBuf.position())

        // CharacterDefinition.getInstance / isKanji / isHangul / isHanja / hasCoda / lookupCharacterClass parity
        val lJaCharDef = LuceneJaCharDef.getInstance()
        val kJaCharDef = JapaneseCharacterDefinition.getInstance()
        for (ch in listOf('漢', 'あ', 'ア', '1', 'A', ' ')) {
            assertEquals(lJaCharDef.isKanji(ch), kJaCharDef.isKanji(ch))
        }
        assertEquals(LuceneJaCharDef.lookupCharacterClass("KATAKANA"), JapaneseCharacterDefinition.lookupCharacterClass("KATAKANA"))

        val lKoCharDef = LuceneKoCharDef.getInstance()
        val kKoCharDef = KoreanCharacterDefinition.getInstance()
        for (ch in listOf('한', '가', '漢', '1', 'A')) {
            assertEquals(lKoCharDef.isHangul(ch), kKoCharDef.isHangul(ch))
            assertEquals(lKoCharDef.isHanja(ch), kKoCharDef.isHanja(ch))
            if (lKoCharDef.isHangul(ch)) {
                assertEquals(lKoCharDef.hasCoda(ch), kKoCharDef.hasCoda(ch))
            }
        }
        assertEquals(LuceneKoCharDef.lookupCharacterClass("HANGUL"), KoreanCharacterDefinition.lookupCharacterClass("HANGUL"))
    }

    @Test
    fun dictLookupFstAndGraphvizMatchLucene106() {
        val lJaUnk = LuceneJaUnknownDict.getInstance()
        val kJaUnk = InMemoryJaUnknownDictionary.Builder(JapaneseCharacterDefinition.getInstance()).build()
        for (sample in listOf("漢字", "カタカナ", "123a")) {
            val chars = sample.toCharArray()
            assertEquals(lJaUnk.lookup(chars, 0, chars.size), kJaUnk.lookup(chars, 0, chars.size))
        }

        val dictText = "삼성전자 삼성 전자\n한국\n"
        val lKoUser = LuceneKoUserDict.open(StringReader(dictText))!!
        val kKoUser = KoreanUserDictionary.open(dictText)!!
        val probe = "삼성전자 한국".toCharArray()
        assertEquals(lKoUser.lookup(probe, 0, probe.size).size, kKoUser.lookup(probe, 0, probe.size).size)

        // GraphvizFormatter parity on JapaneseTokenizer
        val jaSys = InMemoryJaDictionary.Builder()
            .add("日本", leftId = 1, rightId = 1, wordCost = 500, partOfSpeech = "名詞", reading = "ニホン")
            .build()
        val kJaUnkForTok = InMemoryJaUnknownDictionary.Builder()
            .apply {
                for (cls in 0 until JapaneseCharacterDefinition.CLASS_COUNT) {
                    add(cls.toByte(), leftId = 2, rightId = 2, wordCost = 4000, partOfSpeech = "名詞")
                }
            }
            .build()
        val costs = ConnectionCosts.fromMatrix(forwardSize = 4, backwardSize = 4, defaultCost = 100)
        val kTok = JapaneseTokenizer(jaSys, jaSys, kJaUnkForTok, costs)
        val kGraphviz = GraphvizFormatter<JaMorphData>(costs)
        kTok.setGraphvizFormatter(kGraphviz)
        assertTrue(kTok.analyze("日本").isNotEmpty())
        val dot = kGraphviz.finish()
        assertTrue(dot.startsWith("digraph viterbi"))

        val lGraphviz = org.apache.lucene.analysis.morph.GraphvizFormatter<org.apache.lucene.analysis.ja.dict.JaMorphData>(
            org.apache.lucene.analysis.ja.dict.ConnectionCosts.getInstance(),
        )
        val lTok = LuceneJaTokenizer(null, true, true, LuceneJaTokenizer.Mode.SEARCH)
        lTok.setGraphvizFormatter(lGraphviz)
        lTok.setReader(StringReader("日本"))
        lTok.use {
            it.reset()
            while (it.incrementToken()) { /* drain */ }
            it.end()
        }
        assertTrue(lGraphviz.finish().startsWith("digraph viterbi"))
    }
}
