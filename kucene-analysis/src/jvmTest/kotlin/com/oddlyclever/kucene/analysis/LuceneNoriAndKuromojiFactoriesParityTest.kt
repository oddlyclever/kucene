package com.oddlyclever.kucene.analysis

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
import com.oddlyclever.kucene.analysis.ja.dict.ToStringUtil
import com.oddlyclever.kucene.analysis.ko.KoreanNumberFilterFactory
import com.oddlyclever.kucene.analysis.ko.KoreanPartOfSpeechStopFilterFactory
import com.oddlyclever.kucene.analysis.ko.KoreanReadingFormFilterFactory
import com.oddlyclever.kucene.analysis.ko.KoreanTokenizerFactory
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.ja.JapaneseBaseFormFilterFactory as LuceneJaBaseFormFactory
import org.apache.lucene.analysis.ja.JapaneseCompletionFilterFactory as LuceneJaCompletionFactory
import org.apache.lucene.analysis.ja.JapaneseHiraganaUppercaseFilterFactory as LuceneJaHiraUpperFactory
import org.apache.lucene.analysis.ja.JapaneseIterationMarkCharFilterFactory as LuceneJaIterFactory
import org.apache.lucene.analysis.ja.JapaneseKatakanaStemFilterFactory as LuceneJaKataStemFactory
import org.apache.lucene.analysis.ja.JapaneseKatakanaUppercaseFilterFactory as LuceneJaKataUpperFactory
import org.apache.lucene.analysis.ja.JapaneseNumberFilterFactory as LuceneJaNumFactory
import org.apache.lucene.analysis.ja.JapanesePartOfSpeechStopFilterFactory as LuceneJaPosStopFactory
import org.apache.lucene.analysis.ja.JapaneseReadingFormFilterFactory as LuceneJaReadFactory
import org.apache.lucene.analysis.ja.JapaneseTokenizerFactory as LuceneJaTokFactory
import org.apache.lucene.analysis.ja.completion.CharSequenceUtils as LuceneJaCharSeqUtils
import org.apache.lucene.analysis.ja.dict.ToStringUtil as LuceneJaToStringUtil
import org.apache.lucene.analysis.ko.KoreanNumberFilterFactory as LuceneKoNumFactory
import org.apache.lucene.analysis.ko.KoreanPartOfSpeechStopFilterFactory as LuceneKoPosStopFactory
import org.apache.lucene.analysis.ko.KoreanReadingFormFilterFactory as LuceneKoReadFactory
import org.apache.lucene.analysis.ko.KoreanTokenizerFactory as LuceneKoTokFactory
import org.apache.lucene.analysis.ko.POS as LuceneKoPOS
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneNoriAndKuromojiFactoriesParityTest {

    private fun collectTerms(ts: TokenStream): List<String> {
        val attr = ts.addAttribute(CharTermAttribute::class.java)
        val out = ArrayList<String>()
        ts.reset()
        while (ts.incrementToken()) {
            out.add(attr.toString())
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    fun noriAndKuromojiFactoryNamesFiltersAndUtilsMatchLucene106() {
        assertEquals(LuceneKoNumFactory.NAME, KoreanNumberFilterFactory.NAME)
        assertEquals(LuceneKoPosStopFactory.NAME, KoreanPartOfSpeechStopFilterFactory.NAME)
        assertEquals(LuceneKoReadFactory.NAME, KoreanReadingFormFilterFactory.NAME)
        assertEquals(LuceneKoTokFactory.NAME, KoreanTokenizerFactory.NAME)

        assertEquals(LuceneJaBaseFormFactory.NAME, JapaneseBaseFormFilterFactory.NAME)
        assertEquals(LuceneJaCompletionFactory.NAME, JapaneseCompletionFilterFactory.NAME)
        assertEquals(LuceneJaHiraUpperFactory.NAME, JapaneseHiraganaUppercaseFilterFactory.NAME)
        assertEquals(LuceneJaIterFactory.NAME, JapaneseIterationMarkCharFilterFactory.NAME)
        assertEquals(LuceneJaKataStemFactory.NAME, JapaneseKatakanaStemFilterFactory.NAME)
        assertEquals(LuceneJaKataUpperFactory.NAME, JapaneseKatakanaUppercaseFilterFactory.NAME)
        assertEquals(LuceneJaNumFactory.NAME, JapaneseNumberFilterFactory.NAME)
        assertEquals(LuceneJaPosStopFactory.NAME, JapanesePartOfSpeechStopFilterFactory.NAME)
        assertEquals(LuceneJaReadFactory.NAME, JapaneseReadingFormFilterFactory.NAME)
        assertEquals(LuceneJaTokFactory.NAME, JapaneseTokenizerFactory.NAME)

        // KoreanNumberFilterFactory parity
        val koNumInput = "삼천이백 3.2천 100"
        val lKoWs = WhitespaceTokenizer().apply { setReader(StringReader(koNumInput)) }
        val expectedKo = collectTerms(LuceneKoNumFactory(mutableMapOf()).create(lKoWs))
        val actualKo = KoreanNumberFilterFactory().create().filter(WhitespaceAnalyzer.tokenize("f", koNumInput)).map { it.term }
        assertEquals(expectedKo, actualKo)

        // JapaneseNumberFilterFactory parity
        val jaNumInput = "三千二百 一万五千 42"
        val lJaWs = WhitespaceTokenizer().apply { setReader(StringReader(jaNumInput)) }
        val expectedJaNum = collectTerms(LuceneJaNumFactory(mutableMapOf()).create(lJaWs))
        val actualJaNum = JapaneseNumberFilterFactory().create().filter(WhitespaceAnalyzer.tokenize("f", jaNumInput)).map { it.term }
        assertEquals(expectedJaNum, actualJaNum)

        // KatakanaStem, HiraganaUppercase, KatakanaUppercase, IterationMark parity
        val stemInput = "サーバー コピー コンピューター"
        val lStemWs = WhitespaceTokenizer().apply { setReader(StringReader(stemInput)) }
        val expectedStem = collectTerms(LuceneJaKataStemFactory(mutableMapOf("minimumLength" to "4")).create(lStemWs))
        val actualStem = JapaneseKatakanaStemFilterFactory(mapOf("minimumLength" to "4")).create().filter(WhitespaceAnalyzer.tokenize("f", stemInput)).map { it.term }
        assertEquals(expectedStem, actualStem)

        val hiraInput = "ぁぃぅぇぉ っゃゅょ"
        val lHiraWs = WhitespaceTokenizer().apply { setReader(StringReader(hiraInput)) }
        assertEquals(
            collectTerms(LuceneJaHiraUpperFactory(mutableMapOf()).create(lHiraWs)),
            JapaneseHiraganaUppercaseFilterFactory().create().filter(WhitespaceAnalyzer.tokenize("f", hiraInput)).map { it.term },
        )

        val kataInput = "ァィゥェォ ッャュョ"
        val lKataWs = WhitespaceTokenizer().apply { setReader(StringReader(kataInput)) }
        assertEquals(
            collectTerms(LuceneJaKataUpperFactory(mutableMapOf()).create(lKataWs)),
            JapaneseKatakanaUppercaseFilterFactory().create().filter(WhitespaceAnalyzer.tokenize("f", kataInput)).map { it.term },
        )

        val iterSample = "時々 ところゞころ"
        val lIterReader = LuceneJaIterFactory(mutableMapOf("normalizeKanji" to "true", "normalizeKana" to "true")).create(StringReader(iterSample))
        val lIterText = lIterReader.readText()
        val kIterText = JapaneseIterationMarkCharFilterFactory(mapOf("normalizeKanji" to "true", "normalizeKana" to "true")).create().filter(iterSample).text
        assertEquals(lIterText, kIterText)

        // Utility & POS parity
        assertEquals(LuceneJaToStringUtil.getRomanization("トウキョウ"), ToStringUtil.getRomanization("トウキョウ"))
        assertEquals(LuceneJaCharSeqUtils.toKatakana("とうきょう"), CharSequenceUtils.toKatakana("とうきょう"))
        assertEquals(LuceneKoPOS.Tag.NNG.name, KoreanPOS.Tag.NNG.name)
    }
}
