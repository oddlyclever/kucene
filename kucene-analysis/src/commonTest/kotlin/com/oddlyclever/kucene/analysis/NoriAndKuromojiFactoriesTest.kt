package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.ja.JapaneseBaseFormFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapaneseCompletionFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapaneseHiraganaUppercaseFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapaneseIterationMarkCharFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapaneseKatakanaStemFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapaneseKatakanaUppercaseFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapaneseNumberFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapanesePartOfSpeechStopFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapaneseReadingFormFilterFactory
import com.oddlyclever.kucene.analysis.ja.JapaneseTokenizerFactory
import com.oddlyclever.kucene.analysis.ja.completion.CharSequenceUtils
import com.oddlyclever.kucene.analysis.ja.dict.DictionaryBuilder as JaDictionaryBuilder
import com.oddlyclever.kucene.analysis.ja.dict.ToStringUtil
import com.oddlyclever.kucene.analysis.ja.dict.TokenInfoDictionary as JaTokenInfoDictionary
import com.oddlyclever.kucene.analysis.ja.dict.TokenInfoFST as JaTokenInfoFST
import com.oddlyclever.kucene.analysis.ja.dict.UnknownDictionary as JaUnknownDictionary
import com.oddlyclever.kucene.analysis.ja.tokenattributes.BaseFormAttributeImpl
import com.oddlyclever.kucene.analysis.ja.tokenattributes.InflectionAttributeImpl
import com.oddlyclever.kucene.analysis.ja.tokenattributes.PartOfSpeechAttributeImpl as JaPartOfSpeechAttributeImpl
import com.oddlyclever.kucene.analysis.ja.tokenattributes.ReadingAttributeImpl as JaReadingAttributeImpl
import com.oddlyclever.kucene.analysis.ko.DecompoundToken
import com.oddlyclever.kucene.analysis.ko.DictionaryToken
import com.oddlyclever.kucene.analysis.ko.KoreanNumberFilterFactory
import com.oddlyclever.kucene.analysis.ko.KoreanPartOfSpeechStopFilterFactory
import com.oddlyclever.kucene.analysis.ko.KoreanReadingFormFilterFactory
import com.oddlyclever.kucene.analysis.ko.KoreanTokenizerFactory
import com.oddlyclever.kucene.analysis.ko.dict.DictionaryBuilder as KoDictionaryBuilder
import com.oddlyclever.kucene.analysis.ko.dict.TokenInfoDictionary as KoTokenInfoDictionary
import com.oddlyclever.kucene.analysis.ko.dict.TokenInfoFST as KoTokenInfoFST
import com.oddlyclever.kucene.analysis.ko.dict.UnknownDictionary as KoUnknownDictionary
import com.oddlyclever.kucene.analysis.ko.tokenattributes.PartOfSpeechAttributeImpl as KoPartOfSpeechAttributeImpl
import com.oddlyclever.kucene.analysis.ko.tokenattributes.ReadingAttributeImpl as KoReadingAttributeImpl
import com.oddlyclever.kucene.analysis.morph.ConnectionCosts
import com.oddlyclever.kucene.analysis.morph.MorphTokenType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NoriAndKuromojiFactoriesTest {

    @Test
    fun noriFactoriesDictAndAttributesWork() {
        val numFactory = KoreanNumberFilterFactory()
        assertEquals(
            listOf("3200"),
            numFactory.create().filter(listOf(Token("삼천이백", 0, 0, 4))).map { it.term },
        )
        assertFailsWith<IllegalArgumentException> { KoreanNumberFilterFactory(mapOf("extra" to "1")) }

        val posFactory = KoreanPartOfSpeechStopFilterFactory(mapOf("tags" to "JKS, NNG"))
        assertEquals(setOf(KoreanPOS.Tag.JKS, KoreanPOS.Tag.NNG), posFactory.stopTags)
        val posFilter = posFactory.create()
        assertFalse(posFilter.accept(KoreanPOS.Tag.JKS))
        assertTrue(posFilter.accept(KoreanPOS.Tag.VV))
        assertEquals(KoreanPartOfSpeechStopFilter.DEFAULT_STOP_TAGS, KoreanPartOfSpeechStopFilterFactory().stopTags)

        val readFactory = KoreanReadingFormFilterFactory()
        assertEquals(
            listOf("한자"),
            readFactory.create().filter(listOf(KoreanReadingToken(Token("漢字", 0, 0, 2), "한자"))).map { it.token.term },
        )

        val koDict: KoTokenInfoDictionary = KoDictionaryBuilder.build(
            listOf(
                "# comment",
                "한국,1,1,100,NNG,NNG,*,hanguk",
                "가나다,1,1,200,NNG,NNG,MORPHEME,*",
            ),
        )
        val koFst = KoTokenInfoFST(koDict)
        val prefixHits = koFst.findPrefixMatches("한국어", 0)
        assertEquals(listOf(2), prefixHits.map { it.first })

        val charDef = KoreanCharacterDefinition.defaultDefinition()
        val koUnk: KoUnknownDictionary = InMemoryKoUnknownDictionary.Builder(charDef).apply {
            for (cls in 0 until KoreanCharacterDefinition.CLASS_COUNT) {
                add(cls.toByte(), 2, 2, 5000, posTag = KoreanPOS.Tag.UNKNOWN)
            }
        }.build()
        val costs = ConnectionCosts.fromMatrix(4, 4, 100) {}
        val tokFactory = KoreanTokenizerFactory(
            mapOf("decompoundMode" to "NONE", "outputUnknownUnigrams" to "true", "discardPunctuation" to "false"),
        )
        val tok = tokFactory.create(koDict, koUnk, costs)
        assertEquals(KoreanTokenizer.DecompoundMode.NONE, tok.mode)
        assertTrue(tok.outputUnknownUnigrams)
        assertFalse(tok.discardPunctuation)
        assertEquals(listOf("한국"), tok.tokenize("f", "한국").map { it.term })

        // Token attributes & token aliases
        val dictTok: DictionaryToken = KoreanDictionaryToken(MorphTokenType.KNOWN, koDict.getMorphAttributes(), 0, "한국".toCharArray(), 0, 2, 0, 2)
        val decompTok = DecompoundToken(KoreanPOS.Tag.NNG, "한", 0, 1, MorphTokenType.KNOWN)
        assertEquals(KoreanPOS.Tag.NNG, decompTok.getLeftPOS())

        val posAttr = KoPartOfSpeechAttributeImpl().apply { setToken(dictTok) }
        val posClone = posAttr.clone()
        assertEquals(posAttr, posClone)
        assertEquals(KoreanPOS.Tag.NNG, posClone.getLeftPOS())
        assertEquals(KoreanPOS.Type.MORPHEME, posClone.getPOSType())
        posAttr.clear()
        assertNull(posAttr.getLeftPOS())

        val koReadAttr = KoReadingAttributeImpl().apply { setToken(dictTok) }
        assertEquals("hanguk", koReadAttr.clone().getReading())
        koReadAttr.clear()
        assertNull(koReadAttr.getReading())
    }

    @Test
    fun kuromojiFactoriesDictAndAttributesWork() {
        val baseFormFactory = JapaneseBaseFormFilterFactory()
        val bfTokens = baseFormFactory.create().filter(
            listOf(JapaneseMorphToken(Token("食べ", 0, 0, 2), baseForm = "食べる")),
        )
        assertEquals(listOf("食べる"), bfTokens.map { it.token.term })

        val compFactory = JapaneseCompletionFilterFactory(mapOf("mode" to "QUERY"))
        assertEquals(JapaneseCompletionFilter.Mode.QUERY, compFactory.mode)
        assertTrue(compFactory.create().filterWithReadings(listOf(JapaneseCompletionInput("東京", "トウキョウ"))).isNotEmpty())

        val hira = JapaneseHiraganaUppercaseFilterFactory().create()
        assertEquals(listOf("ああ"), hira.filter(listOf(Token("ぁあ", 0, 0, 2))).map { it.term })

        val kataUpper = JapaneseKatakanaUppercaseFilterFactory().create()
        assertEquals(listOf("アア"), kataUpper.filter(listOf(Token("ァア", 0, 0, 2))).map { it.term })

        val iter = JapaneseIterationMarkCharFilterFactory(mapOf("normalizeKanji" to "true", "normalizeKana" to "true")).create()
        assertEquals("時時", iter.filter("時\u3005").text)

        val stem = JapaneseKatakanaStemFilterFactory(mapOf("minimumLength" to "4")).create()
        assertEquals(listOf("コピー"), stem.filter(listOf(Token("コピー", 0, 0, 3))).map { it.term })
        assertEquals(listOf("サーバ"), stem.filter(listOf(Token("サーバー", 0, 0, 4))).map { it.term })
        assertFailsWith<IllegalArgumentException> { JapaneseKatakanaStemFilterFactory(mapOf("minimumLength" to "1")) }

        val num = JapaneseNumberFilterFactory().create()
        assertEquals(listOf("1000"), num.filter(listOf(Token("千", 0, 0, 1))).map { it.term })

        val posFactory = JapanesePartOfSpeechStopFilterFactory(mapOf("tags" to "助詞, 記号"))
        val posFilter = posFactory.create()
        assertFalse(posFilter.accept("助詞"))
        assertTrue(posFilter.accept("名詞"))

        val readFactory = JapaneseReadingFormFilterFactory(mapOf("useRomaji" to "true"))
        val readOut = readFactory.create().filterMorphTokens(
            listOf(JapaneseMorphToken(Token("東京", 0, 0, 2), reading = "トウキョウ")),
        )
        assertEquals(listOf("tōkyō"), readOut.map { it.token.term })
        assertEquals("tōkyō", ToStringUtil.getRomanization("トウキョウ"))
        assertEquals("カタカナ", CharSequenceUtils.toKatakana("かたかな"))

        val jaDict: JaTokenInfoDictionary = JaDictionaryBuilder.build(
            JaDictionaryBuilder.DictionaryFormat.IPADIC,
            listOf("食べ,1,1,100,動詞,自立,*,*,一段,連用形,食べる,タベ,タベ"),
        )
        assertEquals(listOf(2), JaTokenInfoFST(jaDict).findPrefixMatches("食べる", 0).map { it.first })
        val charDef = JapaneseCharacterDefinition.defaultDefinition()
        val jaUnk: JaUnknownDictionary = InMemoryJaUnknownDictionary.Builder(charDef).apply {
            for (cls in 0 until JapaneseCharacterDefinition.CLASS_COUNT) {
                add(cls.toByte(), 2, 2, 5000, partOfSpeech = "名詞-一般")
            }
        }.build()
        val costs = ConnectionCosts.fromMatrix(4, 4, 100) {}
        val jaTokFactory = JapaneseTokenizerFactory(
            mapOf("mode" to "NORMAL", "discardPunctuation" to "false", "discardCompoundToken" to "false", "nBestCost" to "500"),
        )
        val jaTok = jaTokFactory.create(jaDict, jaUnk, costs)
        assertEquals(JapaneseTokenizer.Mode.NORMAL, jaTok.mode)
        assertEquals(500, jaTok.getNBestCost())
        assertEquals(listOf("食べ"), jaTok.tokenize("f", "食べ").map { it.term })

        // Token attributes
        val jTok = JapaneseToken("食べ".toCharArray(), 0, 2, 0, 2, 0, MorphTokenType.KNOWN, jaDict.getMorphAttributes())
        val bfAttr = BaseFormAttributeImpl().apply { setToken(jTok) }
        val infAttr = InflectionAttributeImpl().apply { setToken(jTok) }
        val jpPosAttr = JaPartOfSpeechAttributeImpl().apply { setToken(jTok) }
        val jpReadAttr = JaReadingAttributeImpl().apply { setToken(jTok) }
        assertEquals("食べる", bfAttr.clone().getBaseForm())
        assertEquals("一段", infAttr.clone().getInflectionType())
        assertEquals("連用形", infAttr.getInflectionForm())
        assertEquals("動詞-自立", jpPosAttr.clone().getPartOfSpeech())
        assertEquals("タベ", jpReadAttr.clone().getReading())
        assertEquals("タベ", jpReadAttr.getPronunciation())
        bfAttr.clear()
        infAttr.clear()
        jpPosAttr.clear()
        jpReadAttr.clear()
        assertNotEquals(BaseFormAttributeImpl().apply { setToken(jTok) }, bfAttr)
        assertNull(bfAttr.getBaseForm())
    }
}
