package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.cn.smart.SmartChineseAnalyzer
import com.oddlyclever.kucene.analysis.cn.smart.SmartChineseStopWords
import com.oddlyclever.kucene.analysis.ja.JapaneseIterationMarkCharFilterFactory
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.GraphvizFormatter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CjkParityGapClosureTest {

    @Test
    fun cjkDefaultStopSetsFactoriesNumberBuffersAndIterationMarksWork() {
        assertEquals(SmartChineseStopWords, SmartChineseAnalyzer.getDefaultStopSet())
        assertEquals(JapaneseStopWords, JapaneseAnalyzer.getDefaultStopSet())
        assertEquals(JapaneseStopTags, JapaneseAnalyzer.getDefaultStopTags())

        val iterFactory = JapaneseIterationMarkCharFilterFactory(mapOf("normalizeKanji" to "true", "normalizeKana" to "true"))
        assertEquals("時時", iterFactory.normalize("時々"))
        assertEquals("ところごろ", iterFactory.normalize().filter("ところゞゝ").text)

        val jaNumFilter = JapaneseNumberFilter()
        val jaBuf = JapaneseNumberFilter.NumberBuffer("千万円")
        assertEquals('千', jaBuf.charAt(0))
        assertEquals(3, jaBuf.length())
        assertEquals(0, jaBuf.position())
        assertEquals("1000", jaNumFilter.parseMediumKanjiNumeral(jaBuf))
        assertEquals(1, jaBuf.position())
        assertEquals("10000", jaNumFilter.parseLargeKanjiNumeral(jaBuf))
        assertEquals(2, jaBuf.position())
        assertNull(jaNumFilter.parseLargeKanjiNumeral(jaBuf))

        val koNumFilter = KoreanNumberFilter()
        val koBuf = KoreanNumberFilter.NumberBuffer("천만원")
        assertEquals('천', koBuf.charAt(0))
        assertEquals(3, koBuf.length())
        assertEquals(0, koBuf.position())
        assertEquals("1000", koNumFilter.parseMediumHangulNumeral(koBuf))
        assertEquals(1, koBuf.position())
        assertEquals("10000", koNumFilter.parseLargeHangulNumeral(koBuf))
        assertEquals(2, koBuf.position())
        assertNull(koNumFilter.parseMediumHangulNumeral(koBuf))
    }

    @Test
    fun japaneseAndKoreanDictFstLookupMorphDataAndGraphvizWork() {
        val jaCharDef = JapaneseCharacterDefinition.getInstance()
        assertTrue(jaCharDef.isKanji('漢'))
        assertFalse(jaCharDef.isKanji('あ'))
        assertEquals(JapaneseCharacterDefinition.KANJI, JapaneseCharacterDefinition.lookupCharacterClass("KANJI"))

        val koCharDef = KoreanCharacterDefinition.getInstance()
        assertTrue(koCharDef.isHangul('한'))
        assertTrue(koCharDef.isHanja('漢'))
        assertTrue(koCharDef.hasCoda('한'))
        assertFalse(koCharDef.hasCoda('가'))
        assertEquals(KoreanCharacterDefinition.HANGUL, KoreanCharacterDefinition.lookupCharacterClass("HANGUL"))

        val jaSys = InMemoryJaDictionary.Builder()
            .add("東京", leftId = 1, rightId = 1, wordCost = 500, partOfSpeech = "名詞-固有名詞-地域", reading = "トウキョウ")
            .build()
        val jaFst = jaSys.getFST()
        val jaMatches = jaFst.findPrefixMatches("東京駅", 0)
        assertEquals(1, jaMatches.size)
        assertEquals(2, jaMatches[0].first)

        val jaUnk = InMemoryJaUnknownDictionary.Builder(jaCharDef)
            .apply {
                for (cls in 0 until JapaneseCharacterDefinition.CLASS_COUNT) {
                    add(cls.toByte(), leftId = 2, rightId = 2, wordCost = 4000, partOfSpeech = "名詞-一般")
                }
            }
            .build()
        // KANJI has group=false -> single char; KATAKANA has group=true -> full contiguous run
        assertEquals(1, jaUnk.lookup("漢字".toCharArray(), 0, 2))
        assertEquals(3, jaUnk.lookup("カタカ".toCharArray(), 0, 3))

        val jaUser = JapaneseUserDictionary.open("東京スカイツリー,東京 スカイツリー,トウキョウ スカイツリー,名詞")!!
        assertEquals(1, jaUser.getFST().findPrefixMatches("東京スカイツリーです", 0).size)

        val koCosts = ConnectionCosts.fromMatrix(forwardSize = 8, backwardSize = 8, defaultCost = 100)
        val jaCosts = ConnectionCosts.fromMatrix(forwardSize = 8, backwardSize = 8, defaultCost = 100)
        val jaTok = JapaneseTokenizer(jaSys, jaSys, jaUnk, jaCosts, jaUser)
        val jaDot = GraphvizFormatter<JaMorphData>(jaCosts)
        jaTok.setGraphvizFormatter(jaDot)
        assertTrue(jaTok.analyze("東京").isNotEmpty())
        assertTrue(jaDot.finish().contains("digraph viterbi"))

        val koUser = KoreanUserDictionary.open("삼성전자 삼성 전자")!!
        val koUserMatches = koUser.lookup("오늘 삼성전자 뉴스".toCharArray(), 0, 10)
        assertEquals(1, koUserMatches.size)
        assertNotNull(koUser.lookup("삼성전자"))
        assertEquals(1, koUser.getFST().findPrefixMatches("삼성전자", 0).size)

        val koMorpheme = KoMorphData.Morpheme(KoreanPOS.Tag.NNG, "전자")
        val legacyAlias: KoreanMorpheme = koMorpheme
        assertEquals(KoreanPOS.Tag.NNG, legacyAlias.posTag)

        val koSys = InMemoryKoDictionary.Builder()
            .add("한국", leftId = 1, rightId = 1, wordCost = 300, leftPos = KoreanPOS.Tag.NNP, reading = "韓國")
            .build()
        assertEquals(1, koSys.getFST().findPrefixMatches("한국어", 0).size)

        val koUnk = InMemoryKoUnknownDictionary.Builder(koCharDef)
            .apply {
                for (cls in 0 until KoreanCharacterDefinition.CLASS_COUNT) {
                    add(cls.toByte(), leftId = 2, rightId = 2, wordCost = 4000, posTag = KoreanPOS.Tag.UNKNOWN)
                }
            }
            .build()
        val koTok = KoreanTokenizer(koSys, koSys, koUnk, koCosts, koUser)
        val koDot = GraphvizFormatter<KoMorphData>(koCosts)
        koTok.setGraphvizFormatter(koDot)
        assertTrue(koTok.analyze("한국").isNotEmpty())
        assertTrue(koDot.finish().contains("digraph viterbi"))
    }
}
