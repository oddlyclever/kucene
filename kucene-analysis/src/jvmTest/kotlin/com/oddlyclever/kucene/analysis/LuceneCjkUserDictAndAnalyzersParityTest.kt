package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.ja.JapaneseAnalyzer as LuceneJapaneseAnalyzer
import org.apache.lucene.analysis.ja.JapaneseCompletionAnalyzer as LuceneJapaneseCompletionAnalyzer
import org.apache.lucene.analysis.ja.JapaneseCompletionFilter as LuceneCompletionFilter
import org.apache.lucene.analysis.ja.JapaneseTokenizer
import org.apache.lucene.analysis.ja.dict.JaMorphData
import org.apache.lucene.analysis.ja.dict.UserDictionary as LuceneJaUserDictionary
import org.apache.lucene.analysis.ja.tokenattributes.BaseFormAttribute
import org.apache.lucene.analysis.ja.tokenattributes.PartOfSpeechAttribute as JaPartOfSpeechAttribute
import org.apache.lucene.analysis.ja.tokenattributes.ReadingAttribute as JaReadingAttribute
import org.apache.lucene.analysis.ko.KoreanAnalyzer as LuceneKoreanAnalyzer
import org.apache.lucene.analysis.ko.KoreanTokenizer
import org.apache.lucene.analysis.ko.dict.KoMorphData
import org.apache.lucene.analysis.ko.dict.UserDictionary as LuceneKoUserDictionary
import org.apache.lucene.analysis.morph.Dictionary as LuceneMorphDictionary
import org.apache.lucene.analysis.ko.tokenattributes.PartOfSpeechAttribute as KoPartOfSpeechAttribute
import org.apache.lucene.analysis.ko.tokenattributes.ReadingAttribute as KoReadingAttribute
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.util.CharArrayIterator as LuceneCharArrayIterator
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneCjkUserDictAndAnalyzersParityTest {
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
    fun japaneseAndKoreanUserDictionariesMatchLucene106() {
        val jaCsv = """
            # comment
            関西国際空港,関西 国際 空港,カンサイ コクサイ クウコウ,テスト名詞
            日本経済新聞,日本 経済 新聞,ニホン ケイザイ シンブン,カスタム名詞
            東京スカイツリー,東京 スカイ ツリー,トウキョウ スカイ ツリー,固有名詞
        """.trimIndent()
        val lJaDict = assertNotNull(LuceneJaUserDictionary.open(StringReader(jaCsv)))
        val kJaDict = assertNotNull(JapaneseUserDictionary.open(jaCsv))

        val probe = "関西国際空港と日本経済新聞と東京スカイツリー".toCharArray()
        val lHits = lJaDict.lookup(probe, 0, probe.size)
        val kHits = kJaDict.lookup(probe, 0, probe.size)
        assertEquals(lHits.map { it.toList() }, kHits.map { it.toList() })

        val lJaAttrs: JaMorphData = (lJaDict as LuceneMorphDictionary<out JaMorphData>).morphAttributes
        val kJaAttrs = kJaDict.getMorphAttributes()
        for (hit in lHits) {
            val wid = hit[0]
            assertEquals(lJaAttrs.getLeftId(wid), kJaAttrs.getLeftId(wid))
            assertEquals(lJaAttrs.getRightId(wid), kJaAttrs.getRightId(wid))
            assertEquals(lJaAttrs.getWordCost(wid), kJaAttrs.getWordCost(wid))
            assertEquals(lJaAttrs.getReading(wid, probe, 0, 0), kJaAttrs.getReading(wid))
            assertEquals(lJaAttrs.getPartOfSpeech(wid), kJaAttrs.getPartOfSpeech(wid))
        }

        val koRaw = """
            # Nori user dictionary
            세종
            서울
            세종시 세종 시
            ABC
            가나다라마 가나다 라마
            힣힣
        """.trimIndent()
        val lKoDict = assertNotNull(LuceneKoUserDictionary.open(StringReader(koRaw)))
        val kKoDict = assertNotNull(KoreanUserDictionary.open(koRaw))
        val lKoAttrs: KoMorphData = (lKoDict as LuceneMorphDictionary<out KoMorphData>).morphAttributes
        val kKoAttrs = kKoDict.getMorphAttributes()

        for (word in listOf("ABC", "가나다라마", "서울", "세종", "세종시", "힣힣")) {
            val kId = assertNotNull(kKoDict.lookup(word), "Missing '$word' in KoreanUserDictionary")
            // Confirm rightId & metadata parity with Lucene UserDictionary sorted order
            assertEquals(lKoAttrs.getLeftId(kId), kKoAttrs.getLeftId(kId))
            assertEquals(lKoAttrs.getRightId(kId), kKoAttrs.getRightId(kId), "rightId mismatch for '$word'")
            assertEquals(lKoAttrs.getWordCost(kId), kKoAttrs.getWordCost(kId))
            assertEquals(lKoAttrs.getPOSType(kId).name, kKoAttrs.getPOSType(kId).name)
            assertEquals(lKoAttrs.getLeftPOS(kId).name, kKoAttrs.getLeftPOS(kId).name)
            assertEquals(lKoAttrs.getRightPOS(kId).name, kKoAttrs.getRightPOS(kId).name)
            val lMorph = lKoAttrs.getMorphemes(kId, word.toCharArray(), 0, word.length)
            val kMorph = kKoAttrs.getMorphemes(kId, word.toCharArray(), 0, word.length)
            assertEquals(
                lMorph?.map { it.posTag.name to it.surfaceForm },
                kMorph?.map { it.posTag.name to it.surfaceForm },
            )
        }
    }

    @Test
    fun japaneseAndKoreanAnalyzersAndCharArrayIteratorMatchLucene106() {
        val jaSamples = listOf(
            "私は昨日東京に行って走った。",
            "関西国際空港のサーバーＡＢＣとﾊﾟｿｺﾝ",
            "ドラえもんとソースコード",
        )
        val kJaAnalyzer = JapaneseAnalyzer(
            tokenizer = { normalized ->
                val tok = JapaneseTokenizer(null, true, true, JapaneseTokenizer.DEFAULT_MODE)
                val termAttr = tok.addAttribute(CharTermAttribute::class.java)
                val posIncrAttr = tok.addAttribute(PositionIncrementAttribute::class.java)
                val offAttr = tok.addAttribute(OffsetAttribute::class.java)
                val baseAttr = tok.addAttribute(BaseFormAttribute::class.java)
                val readAttr = tok.addAttribute(JaReadingAttribute::class.java)
                val posAttr = tok.addAttribute(JaPartOfSpeechAttribute::class.java)
                tok.setReader(StringReader(normalized))
                tok.reset()
                val out = ArrayList<JapaneseMorphToken>()
                var pos = -1
                while (tok.incrementToken()) {
                    pos += posIncrAttr.positionIncrement
                    out.add(
                        JapaneseMorphToken(
                            Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()),
                            baseForm = baseAttr.baseForm,
                            reading = readAttr.reading,
                            partOfSpeech = posAttr.partOfSpeech,
                        ),
                    )
                }
                tok.end()
                tok.close()
                out
            },
        )
        LuceneJapaneseAnalyzer().use { lJaAnalyzer ->
            for (text in jaSamples) {
                assertEquals(
                    collectStream(lJaAnalyzer.tokenStream("f", text)),
                    kJaAnalyzer.tokenize("f", text),
                    "JapaneseAnalyzer parity mismatch for '$text'",
                )
            }
        }

        for (mode in listOf(false to JapaneseCompletionFilter.Mode.INDEX, true to JapaneseCompletionFilter.Mode.QUERY)) {
            val lMode = if (mode.first) LuceneCompletionFilter.Mode.QUERY else LuceneCompletionFilter.Mode.INDEX
            val kCompAnalyzer = JapaneseCompletionAnalyzer(
                tokenizer = { normalized ->
                    val tok = JapaneseTokenizer(null, true, true, JapaneseTokenizer.Mode.NORMAL)
                    val termAttr = tok.addAttribute(CharTermAttribute::class.java)
                    val readAttr = tok.addAttribute(JaReadingAttribute::class.java)
                    val offAttr = tok.addAttribute(OffsetAttribute::class.java)
                    tok.setReader(StringReader(normalized))
                    tok.reset()
                    val out = ArrayList<JapaneseCompletionInput>()
                    while (tok.incrementToken()) {
                        out.add(JapaneseCompletionInput(termAttr.toString(), readAttr.reading, offAttr.startOffset(), offAttr.endOffset()))
                    }
                    tok.end()
                    tok.close()
                    out
                },
                mode = mode.second,
            )
            LuceneJapaneseCompletionAnalyzer(null, lMode).use { lCompAnalyzer ->
                for (text in listOf("東京", "ソースコード", "ドラえもん", "ﾊﾟｿｺﾝ", "東京ｔ")) {
                    assertEquals(
                        collectStream(lCompAnalyzer.tokenStream("f", text)),
                        kCompAnalyzer.tokenize("f", text),
                        "JapaneseCompletionAnalyzer parity mismatch for '$text' (${mode.second})",
                    )
                }
            }
        }

        val kKoAnalyzer = KoreanAnalyzer(
            tokenizer = { text ->
                val tok = KoreanTokenizer()
                val termAttr = tok.addAttribute(CharTermAttribute::class.java)
                val posIncrAttr = tok.addAttribute(PositionIncrementAttribute::class.java)
                val offAttr = tok.addAttribute(OffsetAttribute::class.java)
                val posAttr = tok.addAttribute(KoPartOfSpeechAttribute::class.java)
                val readAttr = tok.addAttribute(KoReadingAttribute::class.java)
                tok.setReader(StringReader(text))
                tok.reset()
                val out = ArrayList<KoreanMorphToken>()
                var pos = -1
                while (tok.incrementToken()) {
                    pos += posIncrAttr.positionIncrement
                    out.add(
                        KoreanMorphToken(
                            Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()),
                            leftPos = posAttr.leftPOS?.let { KoreanPOS.resolveTag(it.name) },
                            reading = readAttr.reading,
                        ),
                    )
                }
                tok.end()
                tok.close()
                out
            },
        )
        LuceneKoreanAnalyzer().use { lKoAnalyzer ->
            for (text in listOf("韓國의 수도는 서울이고 Hello World.", "안녕하세요")) {
                assertEquals(
                    collectStream(lKoAnalyzer.tokenStream("f", text)),
                    kKoAnalyzer.tokenize("f", text),
                    "KoreanAnalyzer parity mismatch for '$text'",
                )
            }
        }

        val lIt = LuceneCharArrayIterator.newWordInstance()
        val kIt = CharArrayIterator()
        val sampleChars = "xxhello worldyy".toCharArray()
        lIt.setText(sampleChars, 2, 11)
        kIt.setText(sampleChars, 2, 11)
        assertEquals(lIt.first(), kIt.first())
        while (true) {
            val lc = lIt.next()
            val kc = kIt.next()
            assertEquals(lc, kc)
            assertEquals(lIt.index, kIt.getIndex())
            if (lc == LuceneCharArrayIterator.DONE) break
        }
        assertEquals(lIt.last(), kIt.last())
        assertEquals(lIt.previous(), kIt.previous())
        assertEquals(lIt.setIndex(4), kIt.setIndex(4))
    }
}
