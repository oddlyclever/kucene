package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CjkUserDictAndAnalyzersTest {
    @Test
    fun japaneseUserDictionaryParsesValidatesAndLooksUp() {
        assertNull(JapaneseUserDictionary.open("# comment only\n   \n"))

        val csv = """
            # Custom phrase entries
            関西国際空港,関西 国際 空港,カンサイ コクサイ クウコウ,テスト名詞
            日本経済新聞,日本 経済 新聞,ニホン ケイザイ シンブン,カスタム名詞
            日本,日本,ニホン,地名
        """.trimIndent()
        val dict = assertNotNull(JapaneseUserDictionary.open(csv))

        val text = "関西国際空港へ行く日本経済新聞".toCharArray()
        val hits = dict.lookup(text, 0, text.size)
        assertEquals(
            listOf(
                listOf(100_000_004, 0, 2),
                listOf(100_000_005, 2, 2),
                listOf(100_000_006, 4, 2),
                listOf(100_000_001, 9, 2),
                listOf(100_000_002, 11, 2),
                listOf(100_000_003, 13, 2),
            ),
            hits.map { it.toList() },
        )

        val attrs = dict.getMorphAttributes()
        assertEquals("カンサイ", attrs.getReading(100_000_004))
        assertEquals("テスト名詞", attrs.getPartOfSpeech(100_000_004))
        assertEquals(-100_000, attrs.getWordCost(100_000_004))
        assertEquals(5, attrs.getLeftId(100_000_004))
        assertEquals(5, attrs.getRightId(100_000_004))

        assertFailsWith<IllegalArgumentException> {
            JapaneseUserDictionary.open("東京,東 京,トウキョウ,名詞")
        }
        assertFailsWith<IllegalArgumentException> {
            JapaneseUserDictionary.open("東京,大阪,オオ サカ,名詞")
        }
    }

    @Test
    fun koreanUserDictionaryParsesRightIdsAndMorphemes() {
        assertNull(KoreanUserDictionary.open("# empty\n\n"))

        val raw = """
            # Korean custom words
            세종
            서울
            세종시 세종 시
            ABC
            세종 # duplicate should be ignored
        """.trimIndent()
        val dict = assertNotNull(KoreanUserDictionary.open(raw))
        val attrs = dict.getMorphAttributes()

        // Sorted order: ABC (non-Hangul -> 3533), 서울 (coda ㄹ -> 3535), 세종 (coda ㅇ -> 3535), 세종시 (no coda ㅣ -> 3534)
        val abcId = assertNotNull(dict.lookup("ABC"))
        assertEquals(3533, attrs.getRightId(abcId))
        assertEquals(KoreanPOS.Type.MORPHEME, attrs.getPOSType(abcId))
        assertNull(attrs.getMorphemes(abcId, "ABC".toCharArray(), 0, 3))

        val sejongSiId = assertNotNull(dict.lookup("세종시"))
        assertEquals(3534, attrs.getRightId(sejongSiId))
        assertEquals(KoreanPOS.Type.COMPOUND, attrs.getPOSType(sejongSiId))
        assertEquals(
            listOf(
                KoreanMorpheme(KoreanPOS.Tag.NNG, "세종"),
                KoreanMorpheme(KoreanPOS.Tag.NNG, "시"),
            ),
            attrs.getMorphemes(sejongSiId, "세종시".toCharArray(), 0, 3)?.toList(),
        )

        val sejongId = assertNotNull(dict.lookup("세종"))
        assertEquals(3535, attrs.getRightId(sejongId))
        assertEquals(1781, attrs.getLeftId(sejongId))
        assertEquals(-100_000, attrs.getWordCost(sejongId))

        assertFailsWith<IllegalArgumentException> {
            KoreanUserDictionary.open("세종 세종시 추가")
        }
    }

    @Test
    fun japaneseAndKoreanAnalyzerPipelinesAndCharArrayIterator() {
        val jaAnalyzer = JapaneseAnalyzer(
            tokenizer = { normalized ->
                // Simulated tokens after CJKWidthCharFilter folded 'ﾊﾟ' and fullwidth 'ＡＢＣ'
                listOf(
                    JapaneseMorphToken(Token("走っ", 0, 0, 2), baseForm = "走る", partOfSpeech = "動詞-自立"),
                    JapaneseMorphToken(Token("て", 1, 2, 3), baseForm = "て", partOfSpeech = "助詞-接続助詞"),
                    JapaneseMorphToken(Token("の", 2, 3, 4), partOfSpeech = "名詞-一般"), // stop word
                    JapaneseMorphToken(Token("サーバー", 3, 4, 8), partOfSpeech = "名詞-一般"),
                    JapaneseMorphToken(Token("ABC", 4, 8, 11), partOfSpeech = "名詞-固有名詞"),
                )
            },
        )
        assertEquals(
            listOf("走る" to 0, "サーバ" to 3, "abc" to 4),
            jaAnalyzer.tokenize("f", "走ってのサーバーＡＢＣ").map { it.term to it.position },
        )

        val compAnalyzer = JapaneseCompletionAnalyzer(
            tokenizer = { normalized ->
                listOf(JapaneseCompletionInput(normalized, reading = "トウキョウ", startOffset = 0, endOffset = normalized.length))
            },
        )
        assertEquals(listOf("東京", "toukyou"), compAnalyzer.tokenize("f", "東京").map { it.term })

        val koAnalyzer = KoreanAnalyzer(
            tokenizer = {
                listOf(
                    KoreanMorphToken(Token("韓國", 0, 0, 2), leftPos = KoreanPOS.Tag.NNP, reading = "한국"),
                    KoreanMorphToken(Token("의", 1, 2, 3), leftPos = KoreanPOS.Tag.JKG, reading = null),
                    KoreanMorphToken(Token("Wiki", 2, 4, 8), leftPos = KoreanPOS.Tag.SL, reading = null),
                )
            },
        )
        assertEquals(
            listOf("한국" to 0, "wiki" to 2),
            koAnalyzer.tokenize("f", "韓國의 Wiki").map { it.term to it.position },
        )

        val iter = CharArrayIterator()
        iter.setText("xxabcdyy".toCharArray(), 2, 4)
        assertEquals('a', iter.first())
        assertEquals('b', iter.next())
        assertEquals(1, iter.getIndex())
        val clone = iter.copy()
        assertEquals('d', iter.last())
        assertEquals(CharArrayIterator.DONE, iter.next())
        assertEquals('b', clone.current())
        assertEquals('a', clone.previous())
        assertEquals(CharArrayIterator.DONE, clone.previous())
        assertEquals('c', iter.setIndex(2))
        assertFailsWith<IllegalArgumentException> { iter.setIndex(5) }
        assertTrue(iter.getLength() == 4 && iter.getStart() == 2)
    }
}
