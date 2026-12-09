package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class JapaneseAndKoreanMorphFiltersTest {
    @Test
    fun japaneseToStringUtilTranslationsAndRomanization() {
        assertEquals("noun-proper-misc", JapaneseToStringUtil.getPOSTranslation("名詞-固有名詞-一般"))
        assertEquals("special-da", JapaneseToStringUtil.getInflectionTypeTranslation("特殊・タ"))
        assertEquals("special-ta", JapaneseToStringUtil.getInflectionTypeTranslation("特殊・ダ"))
        assertEquals("base", JapaneseToStringUtil.getInflectedFormTranslation("基本形"))
        assertNull(JapaneseToStringUtil.getPOSTranslation("unknown-key"))

        assertEquals("tōkyō", JapaneseToStringUtil.getRomanization("トウキョウ"))
        assertEquals("shippai", JapaneseToStringUtil.getRomanization("シッパイ"))
        assertEquals("matchi", JapaneseToStringUtil.getRomanization("マッチ"))
        assertEquals("shimbun", JapaneseToStringUtil.getRomanization("シンブン"))
        assertEquals("kin'yōbi", JapaneseToStringUtil.getRomanization("キンヨウビ"))
        assertEquals("la li lu le lo", JapaneseToStringUtil.getRomanization("ラ゜ リ゜ ル゜ レ゜ ロ゜"))
        assertEquals("vye", JapaneseToStringUtil.getRomanization("ヴィェ"))
        assertEquals("ABC", JapaneseToStringUtil.getRomanization("ABCー"))
    }

    @Test
    fun stopSetsBaseFormReadingFormAndPosStopFilters() {
        assertEquals(109, JapaneseStopWords.size)
        assertTrue("の" in JapaneseStopWords && "です" in JapaneseStopWords)
        assertEquals(27, JapaneseStopTags.size)
        assertTrue("助詞-格助詞-一般" in JapaneseStopTags && "記号-句点" in JapaneseStopTags)

        val baseFilter = JapaneseBaseFormFilter()
        val morphTokens = listOf(
            JapaneseMorphToken(Token("走っ", 0, 0, 2), baseForm = "走る", reading = "ハシッ", partOfSpeech = "動詞-自立"),
            JapaneseMorphToken(Token("た", 1, 2, 3), baseForm = "た", reading = "タ", partOfSpeech = "助動詞"),
            JapaneseMorphToken(Token("見", 2, 3, 4), baseForm = "見る", reading = "ミ", partOfSpeech = "動詞-自立", keyword = true),
        )
        assertEquals(listOf("走る", "た", "見"), baseFilter.filter(morphTokens).map { it.token.term })

        // Reading form: katakana & romaji + OOV hiragana conversion + keyword-agnostic TokenFilter
        val readingInput = listOf(
            JapaneseMorphToken(Token("東京", 0, 0, 2), reading = "トウキョウ"),
            JapaneseMorphToken(Token("ひらがな", 1, 2, 6), reading = null),
            JapaneseMorphToken(Token("ABC", 2, 6, 9), reading = null),
        )
        assertEquals(
            listOf("トウキョウ", "ヒラガナ", "ABC"),
            JapaneseReadingFormFilter(useRomaji = false).filterMorphTokens(readingInput).map { it.token.term },
        )
        assertEquals(
            listOf("tōkyō", "hiragana", "ABC"),
            JapaneseReadingFormFilter(useRomaji = true).filterMorphTokens(readingInput).map { it.token.term },
        )

        val custom = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("japaneseReadingForm", "useRomaji" to "true")
            .build()
        assertEquals(listOf("tōkyō", "hiragana"), custom.tokenize("f", "トウキョウ ひらがな").map { it.term })

        // Part of speech stop filter preserves position gaps
        val posStop = JapanesePartOfSpeechStopFilter()
        assertTrue(posStop.accept("名詞-一般"))
        assertTrue(posStop.accept(null))
        assertFalse(posStop.accept("助詞-格助詞-一般"))
        val posFiltered = posStop.filter(
            listOf(
                JapaneseMorphToken(Token("東京", 0, 0, 2), partOfSpeech = "名詞-固有名詞-地域"),
                JapaneseMorphToken(Token("に", 1, 2, 3), partOfSpeech = "助詞-格助詞-一般"),
                JapaneseMorphToken(Token("行く", 2, 3, 5), partOfSpeech = "動詞-自立"),
            ),
        )
        assertEquals(listOf("東京" to 0, "行く" to 2), posFiltered.map { it.token.term to it.token.position })

        // Korean reading form filter
        val koReading = KoreanReadingFormFilter()
        assertEquals(
            listOf("한국", "의"),
            koReading.filter(
                listOf(
                    KoreanReadingToken(Token("韓國", 0, 0, 2), reading = "한국"),
                    KoreanReadingToken(Token("의", 1, 2, 3), reading = null),
                ),
            ).map { it.token.term },
        )
    }
}
