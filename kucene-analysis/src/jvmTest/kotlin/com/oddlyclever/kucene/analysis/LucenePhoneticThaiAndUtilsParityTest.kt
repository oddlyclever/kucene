package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.commons.codec.language.bm.Languages
import org.apache.commons.codec.language.bm.NameType
import org.apache.commons.codec.language.bm.PhoneticEngine
import org.apache.commons.codec.language.bm.RuleType
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.miscellaneous.ScandinavianNormalizer as LuceneScandinavianNormalizer
import org.apache.lucene.analysis.phonetic.BeiderMorseFilter as LuceneBeiderMorseFilter
import org.apache.lucene.analysis.synonym.word2vec.Dl4jModelReader as LuceneDl4jModelReader
import org.apache.lucene.analysis.th.ThaiAnalyzer as LuceneThaiAnalyzer
import org.apache.lucene.analysis.th.ThaiTokenizer as LuceneThaiTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.StringReader
import java.text.BreakIterator
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class LucenePhoneticThaiAndUtilsParityTest {
    private fun collectStream(ts: TokenStream): List<Token> {
        val termAttr = ts.addAttribute(CharTermAttribute::class.java)
        val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
        val offAttr = ts.addAttribute(OffsetAttribute::class.java)
        ts.reset()
        val out = ArrayList<Token>()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncAttr.positionIncrement
            out.add(Token(termAttr.toString(), pos, offAttr.startOffset(), offAttr.endOffset()))
        }
        ts.end()
        ts.close()
        return out
    }

    @Test
    fun beiderMorseFilterMatchesLucene106() {
        val sampleText = "D'Angelo Schneider Müller --- Smith"
        val configs = listOf(
            PhoneticEngine(NameType.GENERIC, RuleType.APPROX, true) to null,
            PhoneticEngine(NameType.ASHKENAZI, RuleType.EXACT, false) to
                Languages.LanguageSet.from(setOf("german", "polish")),
        )

        for ((engine, lLangSet) in configs) {
            val lWs = WhitespaceTokenizer().apply { setReader(StringReader(sampleText)) }
            val lFilter = LuceneBeiderMorseFilter(lWs, engine, lLangSet)
            val lTokens = collectStream(lFilter)

            val kEngine = BeiderMorseEngine { input, _ ->
                if (lLangSet == null) engine.encode(input) else engine.encode(input, lLangSet)
            }
            val kTokens = BeiderMorseFilter(kEngine).filter(
                UnicodeWhitespaceTokenizer.tokenize("f", sampleText),
            )
            assertEquals(lTokens, kTokens, "BeiderMorseFilter parity mismatch for $engine")
        }
    }

    @Test
    fun thaiTokenizerAndAnalyzerMatchLucene106() {
        val lStopSet = LuceneThaiAnalyzer.getDefaultStopSet()
            .map { String(it as CharArray) }
            .toSet()
        assertEquals(lStopSet, ThaiStopWords)

        val jvmWordBreaker = ThaiWordBreaker { text ->
            val bi = BreakIterator.getWordInstance(Locale.forLanguageTag("th"))
            bi.setText(text)
            val list = ArrayList<Int>()
            var b = bi.first()
            while (b != BreakIterator.DONE) {
                list.add(b)
                b = bi.next()
            }
            list.toIntArray()
        }

        val samples = listOf(
            "ภาษาไทยง่ายนิดเดียวและสนุกมาก",
            "การทดสอบข้อความภาษาไทย ๑๒๓ ดีๆ ครับ",
            "Hello\u200Bโลก เ\u0E40ล่นเกมส์ ๆ",
        )

        LuceneThaiAnalyzer().use { lAnalyzer ->
            val kAnalyzer = ThaiAnalyzer(
                stopWords = ThaiStopWords,
                tokenizer = ThaiTokenizer(wordBreaker = jvmWordBreaker),
            )
            for (text in samples) {
                assertEquals(
                    collectStream(lAnalyzer.tokenStream("f", text)),
                    kAnalyzer.tokenize("f", text),
                    "ThaiAnalyzer parity mismatch for '$text'",
                )
            }
        }

        // ThaiTokenizer with userDictionary
        val userWords = setOf("นิดเดียว", "ทดสอบข้อ")
        val lUserSet = CharArraySet(userWords, false)
        val lThaiTok = LuceneThaiTokenizer(lUserSet).apply {
            setReader(StringReader("ภาษาไทยง่ายนิดเดียว และการทดสอบข้อความ"))
        }
        val kThaiTok = ThaiTokenizer(userDictionary = userWords, wordBreaker = jvmWordBreaker)
        assertEquals(
            collectStream(lThaiTok),
            kThaiTok.tokenize("f", "ภาษาไทยง่ายนิดเดียว และการทดสอบข้อความ"),
        )
    }

    @Test
    fun scandinavianNormalizerAndDl4jModelReaderMatchLucene106() {
        val words = listOf("blåbærsyltetøy", "blaa", "baod", "braed", "koel", "boog", "ÄÖäö")
        val foldSets = listOf(
            LuceneScandinavianNormalizer.ALL_FOLDINGS to ScandinavianNormalizer.ALL_FOLDINGS,
            setOf(
                LuceneScandinavianNormalizer.Foldings.AA,
                LuceneScandinavianNormalizer.Foldings.OE,
            ) to setOf(ScandinavianFolding.AA, ScandinavianFolding.OE),
            setOf(
                LuceneScandinavianNormalizer.Foldings.AE,
                LuceneScandinavianNormalizer.Foldings.AO,
            ) to setOf(ScandinavianFolding.AE, ScandinavianFolding.AO),
            emptySet<LuceneScandinavianNormalizer.Foldings>() to emptySet(),
        )
        for ((lFold, kFold) in foldSets) {
            val lNorm = LuceneScandinavianNormalizer(lFold)
            val kNorm = ScandinavianNormalizer(kFold)
            for (w in words) {
                val lBuf = w.toCharArray()
                val lLen = lNorm.processToken(lBuf, lBuf.size)
                val kBuf = w.toCharArray()
                val kLen = kNorm.processToken(kBuf, kBuf.size)
                assertEquals(
                    String(lBuf, 0, lLen),
                    String(kBuf, 0, kLen),
                    "ScandinavianNormalizer parity mismatch for '$w'",
                )
            }
        }

        val syn0Payloads = listOf(
            "3 3\nalpha 1.0 2.0 2.0\nbeta 0.0 3.0 4.0\ngamma 1.0 0.0 0.0\n",
            "2 2\nb64:Y2F0 3.0 4.0\nb64:ZG9n 0.0 5.0\n",
        )
        for (syn0 in syn0Payloads) {
            val baos = ByteArrayOutputStream()
            ZipOutputStream(baos).use { zos ->
                zos.putNextEntry(ZipEntry("syn0.txt"))
                zos.write(syn0.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            val lModel = LuceneDl4jModelReader(ByteArrayInputStream(baos.toByteArray())).use { it.read() }
            val kModel = Dl4jModelReader.readSyn0(syn0)
            assertEquals(lModel.size(), kModel.size)
            for (line in syn0.lines().drop(1).filter { it.isNotEmpty() }) {
                val rawTerm = line.substringBefore(' ')
                val term = if (rawTerm.startsWith("b64:")) Dl4jModelReader.decodeB64Term(rawTerm) else rawTerm
                val lVec = assertNotNull(lModel.vectorValue(org.apache.lucene.util.BytesRef(term)))
                val kVec = assertNotNull(kModel.vectorValue(term))
                assertEquals(lVec.size, kVec.size)
                for (i in lVec.indices) {
                    assertTrue(abs(lVec[i] - kVec[i]) < 1e-6f, "Vector mismatch for '$term'[$i]")
                }
            }
        }
    }
}
