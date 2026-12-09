package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.ja.JapaneseAnalyzer
import org.apache.lucene.analysis.ja.JapaneseBaseFormFilter as LuceneJapaneseBaseFormFilter
import org.apache.lucene.analysis.ja.JapanesePartOfSpeechStopFilter as LuceneJapanesePosStopFilter
import org.apache.lucene.analysis.ja.JapaneseReadingFormFilter as LuceneJapaneseReadingFormFilter
import org.apache.lucene.analysis.ja.JapaneseTokenizer
import org.apache.lucene.analysis.ja.dict.ToStringUtil
import org.apache.lucene.analysis.ja.tokenattributes.BaseFormAttribute
import org.apache.lucene.analysis.ja.tokenattributes.PartOfSpeechAttribute as JaPartOfSpeechAttribute
import org.apache.lucene.analysis.ja.tokenattributes.ReadingAttribute as JaReadingAttribute
import org.apache.lucene.analysis.ko.KoreanPartOfSpeechStopFilter as LuceneKoreanPosStopFilter
import org.apache.lucene.analysis.ko.KoreanReadingFormFilter as LuceneKoreanReadingFormFilter
import org.apache.lucene.analysis.ko.KoreanTokenizer
import org.apache.lucene.analysis.ko.tokenattributes.PartOfSpeechAttribute as KoPartOfSpeechAttribute
import org.apache.lucene.analysis.ko.tokenattributes.ReadingAttribute as KoReadingAttribute
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneJapaneseAndKoreanMorphFiltersParityTest {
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
    fun toStringUtilAndStopSetsMatchLucene106() {
        val posKeys = listOf(
            "名詞", "名詞-一般", "名詞-固有名詞-人名-姓", "名詞-サ変接続", "接頭詞-数接続",
            "動詞-自立", "形容詞-非自立", "副詞-助詞類接続", "連体詞", "接続詞",
            "助詞-格助詞-連語", "助詞-副助詞／並立助詞／終助詞", "助詞-連体化", "助詞-副詞化",
            "助動詞", "感動詞", "記号-句点", "その他-間投", "フィラー", "非言語音", "語断片", "未知語", "NO_SUCH",
        )
        for (k in posKeys) {
            assertEquals(ToStringUtil.getPOSTranslation(k), JapaneseToStringUtil.getPOSTranslation(k), "POS key '$k'")
        }

        val inflTypes = listOf(
            "*", "形容詞・アウオ段", "不変化型", "特殊・タ", "特殊・ダ", "五段・カ行イ音便",
            "五段・ワ行促音便", "サ変・−スル", "サ変・スル", "カ変・来ル", "カ変・クル", "ラ変", "NO_SUCH",
        )
        for (k in inflTypes) {
            assertEquals(
                ToStringUtil.getInflectionTypeTranslation(k),
                JapaneseToStringUtil.getInflectionTypeTranslation(k),
                "InflectionType '$k'",
            )
        }

        val inflForms = listOf(
            "*", "基本形", "文語基本形", "未然ヌ接続", "連用テ接続", "体言接続",
            "仮定形", "命令ｅ", "命令ｒｏ", "現代基本形", "基本形-促音便", "NO_SUCH",
        )
        for (k in inflForms) {
            assertEquals(
                ToStringUtil.getInflectedFormTranslation(k),
                JapaneseToStringUtil.getInflectedFormTranslation(k),
                "InflectedForm '$k'",
            )
        }

        val romanizeSamples = listOf(
            "", "アイウエオ", "イィイェ", "ウァウィウェウォウュ", "オウ",
            "カキクケコ", "キョウキュウキャキョキュキェ", "クァクィクェクォクヮ", "コウ",
            "サシスセソ", "ショウシュウシャショシュシェ", "スィ", "ソウ",
            "タチツテト", "チョウチュウチャチョチュチェ", "ツァツィツェツォツュ", "ティトゥテュ", "トウドゥ",
            "ナニヌネノ", "ニョウニュウニャニョニュニェ", "ノウ",
            "ハヒフヘホ", "ヒョウヒュウヒャヒョヒュヒェ", "フャフュフィェフョファフィフェフォ", "ホウホゥ",
            "マミムメモ", "ミョウミュウミャミョミュミェ", "モウ",
            "ヤユヨ", "ヨウ",
            "ラリルレロ", "ラ゜リ゜ル゜レ゜ロ゜", "リョウリュウリャリョリュリェ", "ロウ",
            "ワヰヱヲ", "ンバンビンブンベンボン", "ンパンピンプンペンポン", "ンマンミンムンメンモン",
            "ンヤンユンヨンアンインウンエンオン", "ンカ",
            "ガギグゲゴ", "ギョウギュウギャギョギュギェ", "グァグィグェグォグヮ", "ゴウ",
            "ザジズゼゾ", "ジョウジュウジャジョジュジェ", "ズィ", "ゾウ",
            "ダヂヅデド", "ヂョウヂュウヂャヂョヂュヂェ", "ディデュ", "ドウ",
            "バビブベボ", "ビョウビュウビャビョビュビェ", "ボウ",
            "パピプペポ", "ピョウピュウピャピョピュピェ", "ポウ",
            "ヷヸヹヺヴヴィェ", "ァィゥェォヮャュョー",
            "シッパイ", "キッサ", "マッチ", "ニッポン", "ッハ",
            "キンヨウビ", "トウキョウ", "OOV123",
        )
        for (s in romanizeSamples) {
            assertEquals(ToStringUtil.getRomanization(s), JapaneseToStringUtil.getRomanization(s), "Romanize '$s'")
        }

        val luceneStopWords = JapaneseAnalyzer.getDefaultStopSet().map { String(it as CharArray) }.toSet()
        assertEquals(luceneStopWords, JapaneseStopWords)
        assertEquals(JapaneseAnalyzer.getDefaultStopTags(), JapaneseStopTags)
    }

    private fun extractJapaneseMorphTokens(text: String): List<JapaneseMorphToken> {
        val tok = JapaneseTokenizer(null, true, JapaneseTokenizer.Mode.SEARCH)
        val termAttr = tok.addAttribute(CharTermAttribute::class.java)
        val posIncrAttr = tok.addAttribute(PositionIncrementAttribute::class.java)
        val offAttr = tok.addAttribute(OffsetAttribute::class.java)
        val baseAttr = tok.addAttribute(BaseFormAttribute::class.java)
        val readAttr = tok.addAttribute(JaReadingAttribute::class.java)
        val posAttr = tok.addAttribute(JaPartOfSpeechAttribute::class.java)
        tok.setReader(StringReader(text))
        tok.reset()
        val out = ArrayList<JapaneseMorphToken>()
        var pos = -1
        while (tok.incrementToken()) {
            pos += posIncrAttr.positionIncrement
            out.add(
                JapaneseMorphToken(
                    token = Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()),
                    baseForm = baseAttr.baseForm,
                    reading = readAttr.reading,
                    partOfSpeech = posAttr.partOfSpeech,
                ),
            )
        }
        tok.end()
        tok.close()
        return out
    }

    @Test
    fun japaneseAndKoreanPostFiltersMatchLucene106() {
        val jaText = "私は昨日東京に行って走った。ひらがなカタカナABC"
        val morphTokens = extractJapaneseMorphTokens(jaText)

        assertEquals(
            collectStream(LuceneJapaneseBaseFormFilter(JapaneseTokenizer(null, true, JapaneseTokenizer.Mode.SEARCH).apply { setReader(StringReader(jaText)) })),
            JapaneseBaseFormFilter().filter(morphTokens).map { it.token },
        )

        for (useRomaji in listOf(false, true)) {
            val lTok = JapaneseTokenizer(null, true, JapaneseTokenizer.Mode.SEARCH).apply { setReader(StringReader(jaText)) }
            assertEquals(
                collectStream(LuceneJapaneseReadingFormFilter(lTok, useRomaji)),
                JapaneseReadingFormFilter(useRomaji).filterMorphTokens(morphTokens).map { it.token },
                "ReadingForm mismatch (useRomaji=$useRomaji)",
            )
        }

        val lTokPos = JapaneseTokenizer(null, true, JapaneseTokenizer.Mode.SEARCH).apply { setReader(StringReader(jaText)) }
        assertEquals(
            collectStream(LuceneJapanesePosStopFilter(lTokPos, JapaneseAnalyzer.getDefaultStopTags())),
            JapanesePartOfSpeechStopFilter().filter(morphTokens).map { it.token },
        )

        // KoreanTokenizer -> KoreanReadingFormFilter & KoreanPartOfSpeechStopFilter parity
        val koText = "韓國의 수도는 서울이고 오늘도 갔다."
        val koTok = KoreanTokenizer()
        val termAttr = koTok.addAttribute(CharTermAttribute::class.java)
        val posIncrAttr = koTok.addAttribute(PositionIncrementAttribute::class.java)
        val offAttr = koTok.addAttribute(OffsetAttribute::class.java)
        val koReadAttr = koTok.addAttribute(KoReadingAttribute::class.java)
        val koPosAttr = koTok.addAttribute(KoPartOfSpeechAttribute::class.java)
        koTok.setReader(StringReader(koText))
        koTok.reset()
        val koReadInputs = ArrayList<KoreanReadingToken>()
        val koPosInputs = ArrayList<KoreanPosToken>()
        var pos = -1
        while (koTok.incrementToken()) {
            pos += posIncrAttr.positionIncrement
            val tok = Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset())
            koReadInputs.add(KoreanReadingToken(tok, koReadAttr.reading))
            val tag = koPosAttr.leftPOS?.let { KoreanPOS.resolveTag(it.name) }
            koPosInputs.add(KoreanPosToken(tok, tag))
        }
        koTok.end()
        koTok.close()

        val lKoRead = KoreanTokenizer().apply { setReader(StringReader(koText)) }
        assertEquals(
            collectStream(LuceneKoreanReadingFormFilter(lKoRead)),
            KoreanReadingFormFilter().filter(koReadInputs).map { it.token },
        )

        val lKoPos = KoreanTokenizer().apply { setReader(StringReader(koText)) }
        assertEquals(
            collectStream(LuceneKoreanPosStopFilter(lKoPos)),
            KoreanPartOfSpeechStopFilter().filter(koPosInputs).map { it.token },
        )
    }
}
