package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CompletionKoreanPosAndStreamUtilsTest {
    @Test
    fun japaneseCompletionFilterIndexAndQueryModes() {
        val indexFilter = JapaneseCompletionFilter(JapaneseCompletionFilter.Mode.INDEX)
        val queryFilter = JapaneseCompletionFilter(JapaneseCompletionFilter.Mode.QUERY)

        val tokyoInputs = listOf(
            JapaneseCompletionInput("東京", reading = "トウキョウ", startOffset = 0, endOffset = 2),
            JapaneseCompletionInput("都", reading = "ト", startOffset = 2, endOffset = 3),
        )
        assertEquals(
            listOf(
                Token("東京", 0, 0, 2),
                Token("toukyou", 0, 0, 2),
                Token("都", 1, 2, 3),
                Token("to", 1, 2, 3),
            ),
            indexFilter.filterWithReadings(tokyoInputs),
        )

        // QUERY mode merges contiguous kana tokens ("こい" + "ぬ") and IME mid-word lowercase suffixes ("サッ" + "k")
        val kanaInputs = listOf(
            JapaneseCompletionInput("こい", reading = null, startOffset = 0, endOffset = 2),
            JapaneseCompletionInput("ぬ", reading = null, startOffset = 2, endOffset = 3),
        )
        assertEquals(
            listOf(Token("こいぬ", 0, 0, 3), Token("koinu", 0, 0, 3)),
            queryFilter.filterWithReadings(kanaInputs),
        )

        val imeInputs = listOf(
            JapaneseCompletionInput("サッ", reading = "サッ", startOffset = 0, endOffset = 2),
            JapaneseCompletionInput("k", reading = null, startOffset = 2, endOffset = 3),
        )
        assertEquals(
            listOf(Token("サッk", 0, 0, 3), Token("sakk", 0, 0, 3)),
            queryFilter.filterWithReadings(imeInputs),
        )

        val analyzer = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("japaneseCompletion", "mode" to "QUERY")
            .build()
        assertEquals(listOf("どらえもん", "doraemon", "doraemonn"), analyzer.tokenize("f", "どら えもん").map { it.term })
    }

    @Test
    fun koreanPosAndStopFilter() {
        assertEquals(KoreanPOS.Tag.NNG, KoreanPOS.resolveTag("nng"))
        assertEquals(KoreanPOS.Tag.EP, KoreanPOS.resolveTag(0.toByte()))
        assertEquals(KoreanPOS.Type.MORPHEME, KoreanPOS.resolveType("*"))
        assertEquals(KoreanPOS.Type.COMPOUND, KoreanPOS.resolveType(1.toByte()))
        assertEquals(150, KoreanPOS.Tag.NNG.code())
        assertEquals(-1, KoreanPOS.Tag.UNA.code())
        assertEquals(30, KoreanPartOfSpeechStopFilter.DEFAULT_STOP_TAGS.size)

        val stopFilter = KoreanPartOfSpeechStopFilter()
        assertTrue(stopFilter.accept(KoreanPOS.Tag.NNG))
        assertTrue(stopFilter.accept(null))
        assertFalse(stopFilter.accept(KoreanPOS.Tag.JKS))

        val input = listOf(
            KoreanPosToken(Token("한국", 0, 0, 2), KoreanPOS.Tag.NNG),
            KoreanPosToken(Token("은", 1, 2, 3), KoreanPOS.Tag.JX),
            KoreanPosToken(Token("아름답다", 2, 4, 8), KoreanPOS.Tag.VA),
            KoreanPosToken(Token("misc", 3, 9, 13), null),
        )
        assertEquals(
            listOf(
                KoreanPosToken(Token("한국", 0, 0, 2), KoreanPOS.Tag.NNG),
                KoreanPosToken(Token("아름답다", 2, 4, 8), KoreanPOS.Tag.VA),
                KoreanPosToken(Token("misc", 3, 9, 13), null),
            ),
            stopFilter.filter(input),
        )
    }

    @Test
    fun emptyAndConcatenatingStreamsRollingCharBufferAndOpenStringBuilder() {
        assertEquals(emptyList(), EmptyTokenStream.tokenize("f", "anything"))

        val s1 = WhitespaceAnalyzer.tokenize("f", "alpha beta")
        val s2 = emptyList<Token>()
        val s3 = WhitespaceAnalyzer.tokenize("f", "gamma")
        val concat = ConcatenatingTokenStream(listOf(s1, s2, s3), sourceEndOffsets = listOf(11, 0, 5)).toList()
        assertEquals(
            listOf(
                Token("alpha", 0, 0, 5),
                Token("beta", 1, 6, 10),
                Token("gamma", 2, 11, 16),
            ),
            concat,
        )

        val longText = buildString {
            for (i in 0 until 1500) append(('a'.code + (i % 26)).toChar())
        }
        val rcb = RollingCharBuffer()
        rcb.reset(longText)
        for (i in longText.indices) {
            assertEquals(longText[i].code, rcb.get(i))
            if (i >= 64 && i % 64 == 0) {
                val slice = rcb.get(i - 10, 11).concatToString()
                assertEquals(longText.substring(i - 10, i + 1), slice)
                rcb.freeBefore(i - 5)
            }
        }
        assertEquals(-1, rcb.get(longText.length))

        val osb = OpenStringBuilder(4)
        osb.write("hello")
        osb.write(' '.code)
        osb.append("world!", 0, 5)
        assertEquals("hello world", osb.toString())
        assertEquals(11, osb.size())
        assertEquals(11, osb.length)
        osb.setCharAt(5, '-')
        assertEquals("hello-world", osb.toCharArray().concatToString())
        osb.reset()
        assertEquals(0, osb.length)
    }
}
