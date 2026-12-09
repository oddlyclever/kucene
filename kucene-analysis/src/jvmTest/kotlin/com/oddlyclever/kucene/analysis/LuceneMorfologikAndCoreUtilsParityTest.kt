package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import morfologik.stemming.Dictionary
import morfologik.stemming.DictionaryLookup
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.morfologik.MorfologikAnalyzer as LuceneMorfologikAnalyzer
import org.apache.lucene.analysis.morfologik.MorphosyntacticTagsAttribute
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.uk.UkrainianMorfologikAnalyzer as LuceneUkrainianAnalyzer
import org.apache.lucene.analysis.util.CharTokenizer as LuceneCharTokenizer
import org.apache.lucene.analysis.util.StemmerUtil as LuceneStemmerUtil
import org.apache.lucene.analysis.util.UnicodeProps as LuceneUnicodeProps
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneMorfologikAndCoreUtilsParityTest {
    private fun Dictionary.asKuceneStemmer(): MorfologikStemmer {
        val lookup = DictionaryLookup(this)
        return MorfologikStemmer { word ->
            lookup.lookup(word).map { wd ->
                MorfologikWordData(wd.stem.toString(), wd.tag?.toString())
            }
        }
    }

    private fun collectLuceneMorfologik(
        analyzer: org.apache.lucene.analysis.Analyzer,
        text: String,
    ): List<MorphosyntacticToken> {
        val ts = analyzer.tokenStream("f", text)
        val termAttr = ts.addAttribute(CharTermAttribute::class.java)
        val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
        val offAttr = ts.addAttribute(OffsetAttribute::class.java)
        val tagsAttr = ts.addAttribute(MorphosyntacticTagsAttribute::class.java)
        ts.reset()
        val out = ArrayList<MorphosyntacticToken>()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncAttr.positionIncrement
            val tagList = tagsAttr.tags?.map { it.toString() } ?: emptyList()
            out.add(
                MorphosyntacticToken(
                    token = Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()),
                    tags = tagList,
                ),
            )
        }
        ts.end()
        ts.close()
        return out
    }

    private fun collectLuceneTokens(
        tokenizer: org.apache.lucene.analysis.Tokenizer,
        text: String,
    ): List<Token> {
        val termAttr = tokenizer.addAttribute(CharTermAttribute::class.java)
        val posIncAttr = tokenizer.addAttribute(PositionIncrementAttribute::class.java)
        val offAttr = tokenizer.addAttribute(OffsetAttribute::class.java)
        tokenizer.setReader(StringReader(text))
        tokenizer.reset()
        val out = ArrayList<Token>()
        var pos = -1
        while (tokenizer.incrementToken()) {
            pos += posIncAttr.positionIncrement
            out.add(Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()))
        }
        tokenizer.end()
        tokenizer.close()
        return out
    }

    @Test
    fun polishMorfologikAnalyzerMatchesLucene106() {
        val plDictUrl = assertNotNull(
            LuceneMorfologikAnalyzer::class.java.classLoader.getResource("morfologik/stemming/polish/polish.dict"),
            "Expected morfologik/stemming/polish/polish.dict on jvmTest classpath",
        )
        val kAnalyzer = MorfologikAnalyzer(Dictionary.read(plDictUrl).asKuceneStemmer())
        val samples = listOf(
            "Rzeczpospolita Polska i koty biegają po zielonych łąkach",
            "Zamek w Krakowie oraz nieznaneslowo123",
            "Biegaliśmy wczoraj z przyjaciółmi",
        )
        LuceneMorfologikAnalyzer().use { lAnalyzer ->
            for (text in samples) {
                assertEquals(
                    collectLuceneMorfologik(lAnalyzer, text),
                    kAnalyzer.analyzeWithTags(text),
                    "Polish MorfologikAnalyzer parity mismatch for '$text'",
                )
            }
        }
    }

    @Test
    fun ukrainianMorfologikAnalyzerAndStopwordsMatchLucene106() {
        val lStopSet = LuceneUkrainianAnalyzer.getDefaultStopwords()
            .map { String(it as CharArray) }
            .toSet()
        assertEquals(lStopSet, UkrainianStopWords)

        val ukDictUrl = assertNotNull(
            LuceneUkrainianAnalyzer::class.java.classLoader.getResource("ua/net/nlp/ukrainian.dict"),
            "Expected ua/net/nlp/ukrainian.dict on jvmTest classpath",
        )
        val ukStemmer = Dictionary.read(ukDictUrl).asKuceneStemmer()
        val kUkAnalyzer = UkrainianMorfologikAnalyzer(ukStemmer)

        val samples = listOf(
            "Сьогодні гарний день у Києві та на вулицях міста",
            "Пам\u2019я\u0301ть про видатних учених ґрунту\u00ADється на фактах",
            "Користувачі використовують повнотекстовий пошук",
        )
        LuceneUkrainianAnalyzer().use { lUkAnalyzer ->
            for (text in samples) {
                assertEquals(
                    collectLuceneMorfologik(lUkAnalyzer, text),
                    kUkAnalyzer.analyzeWithTags(text),
                    "UkrainianMorfologikAnalyzer parity mismatch for '$text'",
                )
            }
        }
    }

    @Test
    fun unicodePropsStemmerUtilAndCharTokenizerMatchLucene106() {
        assertEquals(LuceneUnicodeProps.UNICODE_VERSION, UnicodeProps.UNICODE_VERSION)
        val lWs = LuceneUnicodeProps.WHITESPACE
        for (cp in 0..0x10FFFF) {
            assertEquals(
                lWs.get(cp),
                UnicodeProps.isWhitespace(cp),
                "UnicodeProps.isWhitespace mismatch at U+${cp.toString(16)}",
            )
        }

        val lArr = "computers".toCharArray()
        val kArr = "computers".toCharArray()
        assertEquals(
            LuceneStemmerUtil.startsWith(lArr, lArr.size, "comp"),
            StemmerUtil.startsWith(kArr, kArr.size, "comp"),
        )
        assertEquals(
            LuceneStemmerUtil.endsWith(lArr, lArr.size, "ters"),
            StemmerUtil.endsWith(kArr, kArr.size, "ters"),
        )
        assertEquals(
            LuceneStemmerUtil.delete(lArr, 3, lArr.size),
            StemmerUtil.delete(kArr, 3, kArr.size),
        )
        assertEquals(String(lArr, 0, lArr.size - 1), String(kArr, 0, kArr.size - 1))

        val lWsTok = LuceneCharTokenizer.fromSeparatorCharPredicate { cp -> lWs.get(cp) }
        val kWsTok = CharTokenizer.fromSeparatorCharPredicate { cp -> UnicodeProps.isWhitespace(cp) }
        val wsText = "hello\u00A0world\u3000test\u2003multi\uD83D\uDE00emoji\nend"
        assertEquals(collectLuceneTokens(lWsTok, wsText), kWsTok.tokenize("f", wsText))

        val lMaxLenTok = object : LuceneCharTokenizer(
            TokenStream.DEFAULT_TOKEN_ATTRIBUTE_FACTORY,
            4,
        ) {
            override fun isTokenChar(c: Int): Boolean = Character.isLetterOrDigit(c) || c > 0xFFFF
        }
        val kMaxLenTok = CharTokenizer.fromTokenCharPredicate(maxTokenLen = 4) { cp ->
            (cp in 'a'.code..'z'.code) || (cp in 'A'.code..'Z'.code) || (cp in '0'.code..'9'.code) || cp > 0xFFFF
        }
        val splitText = "abcdefgh 12\uD83D\uDE0034 xy"
        assertEquals(collectLuceneTokens(lMaxLenTok, splitText), kMaxLenTok.tokenize("f", splitText))
    }
}
