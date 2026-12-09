package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class JapaneseAndKoreanFiltersTest {
    @Test
    fun iterationMarkCharFilterHandlesKanjiKanaFullStopAndIllegalMarks() {
        val defaultFilter = JapaneseIterationMarkCharFilter()
        assertEquals("時時", defaultFilter.filter("時々").text)
        assertEquals("馬鹿馬鹿しい", defaultFilter.filter("馬鹿々々しい").text)
        assertEquals("ミスズ", defaultFilter.filter("ミスヾ").text)
        assertEquals("おおの", defaultFilter.filter("おゝの").text)
        assertEquals("みすず", defaultFilter.filter("みすゞ").text)
        assertEquals("じじ", defaultFilter.filter("じゞ").text)
        assertEquals("じし", defaultFilter.filter("じゝ").text)
        assertEquals("かばば", defaultFilter.filter("かばゞ").text)
        assertEquals("々", defaultFilter.filter("々").text)
        assertEquals("時。々", defaultFilter.filter("時。々").text)
        assertEquals("時時々", defaultFilter.filter("時々々").text)
        assertEquals("𠮟々", defaultFilter.filter("𠮟々").text)

        val noKanji = JapaneseIterationMarkCharFilter(normalizeKanji = false, normalizeKana = true)
        assertEquals("時々みすず", noKanji.filter("時々みすゞ").text)

        val noKana = JapaneseIterationMarkCharFilter(normalizeKanji = true, normalizeKana = false)
        assertEquals("時時みすゞ", noKana.filter("時々みすゞ").text)
    }

    @Test
    fun hiraganaAndKatakanaUppercaseAndStemFilters() {
        val hiraIn = listOf(Token("ちょっとまって", 0, 0, 7))
        assertEquals(listOf("ちよつとまつて"), JapaneseHiraganaUppercaseFilter.filter(hiraIn).map { it.term })

        val kataIn = listOf(
            Token("ストップウォッチ", 0, 0, 8),
            Token("ㇷ゚ー", 1, 9, 12),
            Token("ァィゥェォヵㇰヶㇱㇲッㇳㇴㇵㇶㇷㇸㇹㇺャュョㇻㇼㇽㇾㇿヮ", 2, 13, 41),
        )
        assertEquals(
            listOf(
                "ストツプウオツチ",
                "プー",
                "アイウエオカクケシスツトヌハヒフヘホムヤユヨラリルレロワ",
            ),
            JapaneseKatakanaUppercaseFilter.filter(kataIn).map { it.term },
        )

        val stemmer = JapaneseKatakanaStemFilter()
        assertEquals("コピー", stemmer.stem("コピー")) // length 3 < default 4
        assertEquals("サーバ", stemmer.stem("サーバー")) // length 4 >= 4
        assertEquals("abcー", stemmer.stem("abcー")) // non-katakana preserved

        val attrTokens = listOf(
            AttributedToken(Token("サーバー", 0, 0, 4), keyword = false),
            AttributedToken(Token("サーバー", 1, 5, 9), keyword = true),
        )
        assertEquals(listOf("サーバ", "サーバー"), stemmer.filterAttributed(attrTokens).map { it.token.term })
    }

    @Test
    fun charSequenceUtilsAndKatakanaRomanizer() {
        assertTrue(JapaneseCharSequenceUtils.isLowercaseAlphabets("abcｄｅ"))
        assertFalse(JapaneseCharSequenceUtils.isLowercaseAlphabets("abc1"))
        assertTrue(JapaneseCharSequenceUtils.isKana("ひらカタ"))
        assertFalse(JapaneseCharSequenceUtils.isKana("漢字"))
        assertTrue(JapaneseCharSequenceUtils.isKatakanaOrHWAlphabets("トウキョウa"))
        assertEquals("トウキョウ", JapaneseCharSequenceUtils.toKatakana("とうきょう"))

        val romanizer = KatakanaRomanizer.INSTANCE
        assertEquals(listOf("sin", "shin", "sinn", "shinn"), romanizer.romanize("シン"))
        assertEquals(listOf("kyo"), romanizer.romanize("キョ"))
        val tokyo = romanizer.romanize("トウキョウ")
        assertTrue("toukyou" in tokyo)
        assertEquals(listOf("tukasa", "tsukasa"), romanizer.romanize("ツカサ"))
        assertEquals(listOf("ka123"), romanizer.romanize("カ123"))
        assertEquals(emptyList(), romanizer.romanize("123"))
    }

    @Test
    fun japaneseAndKoreanNumberFilters() {
        val ja = JapaneseNumberFilter()
        assertEquals("7", ja.normalizeNumber("〇〇七"))
        assertEquals("1000", ja.normalizeNumber("一〇〇〇"))
        assertEquals("3223", ja.normalizeNumber("三千2百２十三"))
        assertEquals("1000006005001", ja.normalizeNumber("兆六百万五千一"))
        assertEquals("3200", ja.normalizeNumber("３．２千"))
        assertEquals("12345.67", ja.normalizeNumber("１．２万３４５．６７"))
        assertEquals("4647.1", ja.normalizeNumber("4,647.100"))
        assertEquals("100000000000000000000", ja.normalizeNumber("垓"))
        assertEquals(".", ja.normalizeNumber("."))
        assertEquals("1.2.3", ja.normalizeNumber("1.2.3"))

        // Multi-token composition and position/offset compression: "本日十万二千五百円"
        val jaStream = listOf(
            Token("本日", 0, 0, 2),
            Token("十", 1, 2, 3),
            Token("万", 2, 3, 4),
            Token("二", 3, 4, 5),
            Token("千", 4, 5, 6),
            Token("五", 5, 6, 7),
            Token("百", 6, 7, 8),
            Token("円", 7, 8, 9),
        )
        assertEquals(
            listOf(
                Token("本日", 0, 0, 2),
                Token("102500", 1, 2, 8),
                Token("円", 2, 8, 9),
            ),
            ja.filter(jaStream),
        )

        // Keyword attribute and stacked synonym pass-through
        val ko = KoreanNumberFilter()
        assertEquals("7", ko.normalizeNumber("영영칠"))
        assertEquals("1000", ko.normalizeNumber("일영영영"))
        assertEquals("3223", ko.normalizeNumber("삼천2백2십삼"))
        assertEquals("1000006005001", ko.normalizeNumber("조육백만오천일"))
        assertEquals("3200", ko.normalizeNumber("３.２천"))
        assertEquals("12345.67", ko.normalizeNumber("１.２만３４５.６７"))
        assertEquals("100000000000000000000", ko.normalizeNumber("해"))

        val stackedKo = listOf(
            AttributedToken(Token("삼", 0, 0, 1)),
            AttributedToken(Token("THREE", 0, 0, 1, positionLength = 1)), // stacked synonym
            AttributedToken(Token("천", 1, 1, 2)),
            AttributedToken(Token("만", 2, 2, 3), keyword = true), // mid-sequence merged as in Lucene
            AttributedToken(Token("이", 3, 3, 4)),
            AttributedToken(Token("십", 4, 4, 5)),
            AttributedToken(Token("원", 5, 5, 6)), // separator
            AttributedToken(Token("일", 6, 6, 7), keyword = true), // start-of-sequence keyword preserved
            AttributedToken(Token("십", 7, 7, 8)),
        )
        assertEquals(
            listOf("삼", "THREE", "10000020", "원", "일", "10"),
            ko.filterAttributed(stackedKo).map { it.token.term },
        )
    }

    @Test
    fun customAnalyzerWiresAllJapaneseAndKoreanFactories() {
        val jaAnalyzer = CustomAnalyzer.builder()
            .addCharFilter("japaneseIterationMark")
            .withTokenizer("whitespace")
            .addTokenFilter("japaneseHiraganaUppercase")
            .addTokenFilter("japaneseKatakanaUppercase")
            .addTokenFilter("japaneseKatakanaStem", "minimumLength" to "4")
            .addTokenFilter("japaneseNumber")
            .build()
        assertEquals(
            listOf("およよ", "プー", "サーバ", "102500"),
            jaAnalyzer.tokenize("f", "おょゝ ㇷ゚ー サーバー 十万二千五百").map { it.term },
        )

        val koAnalyzer = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("koreanNumber")
            .build()
        assertEquals(
            listOf("3200"),
            koAnalyzer.tokenize("f", "３ . ２ 천").map { it.term },
        )
    }
}
