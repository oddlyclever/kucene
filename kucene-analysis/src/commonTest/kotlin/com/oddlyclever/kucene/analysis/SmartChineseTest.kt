package com.oddlyclever.kucene.analysis.cn.smart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartChineseTest {
    @Test
    fun utilityAndStopWordsBehaveCorrectly() {
        assertEquals(SmartCharType.HANZI, SmartChineseUtility.getCharType('北'))
        assertEquals(SmartCharType.LETTER, SmartChineseUtility.getCharType('A'))
        assertEquals(SmartCharType.DIGIT, SmartChineseUtility.getCharType('9'))
        assertEquals(SmartCharType.FULLWIDTH_LETTER, SmartChineseUtility.getCharType('Ａ'))
        assertEquals(SmartCharType.FULLWIDTH_DIGIT, SmartChineseUtility.getCharType('９'))
        assertEquals(SmartCharType.SPACE_LIKE, SmartChineseUtility.getCharType('　'))
        assertEquals(SmartCharType.DELIMITER, SmartChineseUtility.getCharType('。'))
        assertEquals(SmartCharType.SURROGATE, SmartChineseUtility.getCharType('\uD842'))

        val ab = "ab".toCharArray()
        val abc = "abc".toCharArray()
        assertTrue(SmartChineseUtility.compareArray(ab, 0, abc, 0) < 0)
        assertEquals(0, SmartChineseUtility.compareArrayByPrefix(ab, 0, abc, 0))
        assertTrue(SmartChineseUtility.compareArrayByPrefix(abc, 0, ab, 0) > 0)

        assertEquals(53, SmartChineseStopWords.size)
        assertTrue("," in SmartChineseStopWords && "。" in SmartChineseStopWords && "\u3000" in SmartChineseStopWords)
    }

    @Test
    fun hhmmSegmenterTokenizerAndAnalyzerSegmentAndNormalize() {
        val wordDict = InMemorySmartWordDictionary.Builder()
            .add("北京", 50000)
            .add("大学", 60000)
            .add("北京大学", 5000)
            .add("清华", 40000)
            .add("北", 1000)
            .add("京", 1000)
            .add("大", 1000)
            .add("学", 1000)
            .add("未##串", 500)
            .add("未##数", 500)
            .build()

        val bigramDict = InMemorySmartBigramDictionary.Builder()
            .add("始##始", "北京", 10000)
            .add("北京", "大学", 25000)
            .add("始##始", "清华", 8000)
            .add("清华", "大学", 20000)
            .add("清华大学".substring(0, 2), "末##末", 1000)
            .build()

        val tokenizer = HMMChineseTokenizer(wordDict, bigramDict)
        val analyzer = SmartChineseAnalyzer(wordDict, bigramDict)

        // Sentence with mixed full-width digits/letters, English stemming, and punctuation stop words
        val input = "北京大学，２０２６ＡＢＣ running。"
        val rawTokens = tokenizer.tokenize("f", input)
        assertEquals(listOf("北京", "大学", ",", "2026", "abc", "running", ","), rawTokens.map { it.term })

        // SmartChineseAnalyzer applies PorterStemFilter + SmartChineseStopWords while keeping position gaps
        val analyzed = analyzer.tokenize("f", input)
        assertEquals(
            listOf("北京" to 0, "大学" to 1, "2026" to 3, "abc" to 4, "run" to 5),
            analyzed.map { it.term to it.position },
        )
        assertFalse(analyzed.any { it.term == "," })

        // Surrogate pair handling outside BMP
        val surrogateTokens = analyzer.tokenize("f", "𠮟")
        assertEquals(listOf("𠮟"), surrogateTokens.map { it.term })
    }
}
