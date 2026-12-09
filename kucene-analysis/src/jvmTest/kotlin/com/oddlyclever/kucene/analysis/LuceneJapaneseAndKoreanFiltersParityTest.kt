package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.ja.JapaneseHiraganaUppercaseFilter as LuceneHiraganaUppercaseFilter
import org.apache.lucene.analysis.ja.JapaneseIterationMarkCharFilter as LuceneIterationMarkCharFilter
import org.apache.lucene.analysis.ja.JapaneseKatakanaStemFilter as LuceneKatakanaStemFilter
import org.apache.lucene.analysis.ja.JapaneseKatakanaUppercaseFilter as LuceneKatakanaUppercaseFilter
import org.apache.lucene.analysis.ja.JapaneseNumberFilter as LuceneJapaneseNumberFilter
import org.apache.lucene.analysis.ja.completion.CharSequenceUtils as LuceneCharSequenceUtils
import org.apache.lucene.analysis.ja.completion.KatakanaRomanizer as LuceneKatakanaRomanizer
import org.apache.lucene.analysis.ko.KoreanNumberFilter as LuceneKoreanNumberFilter
import org.apache.lucene.analysis.miscellaneous.SetKeywordMarkerFilter
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.util.CharsRef
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneJapaneseAndKoreanFiltersParityTest {
    private data class CapturedToken(
        val term: String,
        val position: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private fun drain(ts: TokenStream): List<CapturedToken> {
        val termAttr = ts.addAttribute(CharTermAttribute::class.java)
        val posIncrAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
        val offAttr = ts.addAttribute(OffsetAttribute::class.java)
        ts.reset()
        val out = ArrayList<CapturedToken>()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncrAttr.positionIncrement
            out.add(CapturedToken(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()))
        }
        ts.end()
        ts.close()
        return out
    }

    private fun luceneTokenizer(text: String): LuceneWhitespaceTokenizer =
        LuceneWhitespaceTokenizer().apply { setReader(StringReader(text)) }

    private fun applyLuceneIterationMark(text: String, normalizeKanji: Boolean, normalizeKana: Boolean): String {
        val reader = LuceneIterationMarkCharFilter(StringReader(text), normalizeKanji, normalizeKana)
        return reader.readText()
    }

    @Test
    fun iterationMarkAndKanaFiltersMatchLucene106() {
        val inputs = listOf(
            "",
            "時々",
            "馬鹿々々しい",
            "ミスヾ",
            "おゝの",
            "みすゞ",
            "じゞ",
            "じゝ",
            "かばゞ",
            "々",
            "ゝ",
            "ゞ",
            "時。々",
            "時々々",
            "ばゝゝ",
            "𠮟々",
            "ちょっゝ",
        )
        for (input in inputs) {
            for ((nk, na) in listOf(true to true, false to true, true to false, false to false)) {
                assertEquals(
                    applyLuceneIterationMark(input, nk, na),
                    JapaneseIterationMarkCharFilter(nk, na).filter(input).text,
                    "Mismatch for '$input' ($nk,$na)",
                )
            }
        }

        val kanaSamples = "ちょっとまって ぁぃぅぇぉっゃゅょゎゕゖ ストップウォッチ ㇷ゚ー ァィゥェォヵㇰヶㇱㇲッㇳㇴㇵㇶㇷㇸㇹㇺャュョㇻㇼㇽㇾㇿヮ"
        assertEquals(
            drain(LuceneHiraganaUppercaseFilter(luceneTokenizer(kanaSamples))).map { it.term },
            JapaneseHiraganaUppercaseFilter.filter(WhitespaceAnalyzer.tokenize("f", kanaSamples)).map { it.term },
        )
        assertEquals(
            drain(LuceneKatakanaUppercaseFilter(luceneTokenizer(kanaSamples))).map { it.term },
            JapaneseKatakanaUppercaseFilter.filter(WhitespaceAnalyzer.tokenize("f", kanaSamples)).map { it.term },
        )

        val stemSamples = "コピー サーバー テストー ー カタカナー 非カタカナ"
        val protectedSet = CharArraySet(listOf("サーバー"), false)
        assertEquals(
            drain(LuceneKatakanaStemFilter(SetKeywordMarkerFilter(luceneTokenizer(stemSamples), protectedSet))).map { it.term },
            JapaneseKatakanaStemFilter().filterAttributed(
                WhitespaceAnalyzer.tokenize("f", stemSamples).map {
                    AttributedToken(it, keyword = it.term == "サーバー")
                },
            ).map { it.token.term },
        )
    }

    @Test
    fun charSequenceUtilsAndKatakanaRomanizerMatchLucene106() {
        val utilsSamples = listOf("", "abc", "ａｂｃ", "abcＡ", "ひらがなカタカナ", "カタカナa", "漢字", "ゝゞ")
        for (s in utilsSamples) {
            assertEquals(LuceneCharSequenceUtils.isLowercaseAlphabets(s), JapaneseCharSequenceUtils.isLowercaseAlphabets(s))
            assertEquals(LuceneCharSequenceUtils.isKana(s), JapaneseCharSequenceUtils.isKana(s))
            assertEquals(LuceneCharSequenceUtils.isKatakanaOrHWAlphabets(s), JapaneseCharSequenceUtils.isKatakanaOrHWAlphabets(s))
            assertEquals(LuceneCharSequenceUtils.toKatakana(s), JapaneseCharSequenceUtils.toKatakana(s))
        }

        val romanizerSamples = listOf(
            "",
            "シン",
            "シシン",
            "ツカサ",
            "トウキョウ",
            "コンピュータ",
            "ファフィフェフォ",
            "ウィウェヲ",
            "ッチョ",
            "ッカ",
            "ッk",
            "ドィ",
            "ッヂ",
            "カ・キ",
            "テー",
            "カabc",
        )
        val lRom = LuceneKatakanaRomanizer.getInstance()
        val kRom = KatakanaRomanizer.INSTANCE
        for (s in romanizerSamples) {
            assertEquals(
                lRom.romanize(CharsRef(s)).map { it.toString() },
                kRom.romanize(s),
                "Romanizer parity mismatch for '$s'",
            )
        }
    }

    private fun runNumberStreamParity(
        tokens: List<AttributedToken>,
        kFilter: AttributedTokenFilter,
        luceneFilterFactory: (TokenStream) -> TokenStream,
    ) {
        val ts = object : TokenStream() {
            private val termAttr = addAttribute(CharTermAttribute::class.java)
            private val offAttr = addAttribute(OffsetAttribute::class.java)
            private val posIncrAttr = addAttribute(PositionIncrementAttribute::class.java)
            private val posLenAttr = addAttribute(PositionLengthAttribute::class.java)
            private val kwAttr = addAttribute(org.apache.lucene.analysis.tokenattributes.KeywordAttribute::class.java)
            private var idx = 0

            override fun incrementToken(): Boolean {
                if (idx >= tokens.size) return false
                clearAttributes()
                val cur = tokens[idx]
                val prevPos = if (idx == 0) -1 else tokens[idx - 1].token.position
                termAttr.append(cur.token.term)
                offAttr.setOffset(cur.token.startOffset, cur.token.endOffset)
                posIncrAttr.positionIncrement = cur.token.position - prevPos
                posLenAttr.positionLength = cur.token.positionLength
                kwAttr.isKeyword = cur.keyword
                idx++
                return true
            }

            override fun reset() {
                super.reset()
                idx = 0
            }
        }
        val expected = drain(luceneFilterFactory(ts))
        val actual = kFilter.filter(tokens).map {
            CapturedToken(it.token.term, it.token.position, it.token.startOffset, it.token.endOffset)
        }
        assertEquals(expected, actual)
    }

    @Test
    fun japaneseAndKoreanNumberFiltersMatchLucene106() {
        val jaCases = listOf(
            "〇〇七", "一〇〇〇", "三千2百２十三", "兆六百万五千一",
            "３．２千", "１．２万３４５．６７", "4,647.100", "垓",
            ".", "1.2.3", "", "abc", "0", "0.0050", ".5", "5.",
            "十", "百", "千", "万", "億", "兆", "京", "〇〇〇",
        )
        val lJa = LuceneJapaneseNumberFilter(luceneTokenizer(""))
        val kJa = JapaneseNumberFilter()
        for (c in jaCases) {
            assertEquals(lJa.normalizeNumber(c), kJa.normalizeNumber(c), "JA number parity for '$c'")
        }

        val koCases = listOf(
            "영영칠", "일영영영", "삼천2백2십삼", "조육백만오천일",
            "３.２천", "１.２만３４５.６７", "4,647.100", "해",
            ".", "1.2.3", "", "abc", "0", "0.0050", ".5", "5.",
            "십", "백", "천", "만", "억", "조", "경",
        )
        val lKo = LuceneKoreanNumberFilter(luceneTokenizer(""))
        val kKo = KoreanNumberFilter()
        for (c in koCases) {
            assertEquals(lKo.normalizeNumber(c), kKo.normalizeNumber(c), "KO number parity for '$c'")
        }

        val jaStream = listOf(
            AttributedToken(Token("本日", 0, 0, 2)),
            AttributedToken(Token("十", 1, 2, 3)),
            AttributedToken(Token("万", 2, 3, 4)),
            AttributedToken(Token("二", 3, 4, 5)),
            AttributedToken(Token("千", 4, 5, 6)),
            AttributedToken(Token("五", 5, 6, 7)),
            AttributedToken(Token("百", 6, 7, 8)),
            AttributedToken(Token("円", 7, 8, 9)),
            AttributedToken(Token("３", 8, 10, 11)),
            AttributedToken(Token("．", 9, 11, 12)),
            AttributedToken(Token("２", 10, 12, 13)),
            AttributedToken(Token("千", 11, 13, 14)),
            AttributedToken(Token("三", 12, 15, 16), keyword = true),
            AttributedToken(Token("百", 13, 16, 17)),
        )
        runNumberStreamParity(jaStream, kJa.asAttributedFilter()) { LuceneJapaneseNumberFilter(it) }

        val koStackedStream = listOf(
            AttributedToken(Token("삼", 0, 0, 1)),
            AttributedToken(Token("THREE", 0, 0, 1, positionLength = 1)),
            AttributedToken(Token("천", 1, 1, 2)),
            AttributedToken(Token("만", 2, 2, 3), keyword = true),
            AttributedToken(Token("이", 3, 3, 4)),
            AttributedToken(Token("십", 4, 4, 5)),
        )
        runNumberStreamParity(koStackedStream, kKo.asAttributedFilter()) { LuceneKoreanNumberFilter(it) }
    }
}
