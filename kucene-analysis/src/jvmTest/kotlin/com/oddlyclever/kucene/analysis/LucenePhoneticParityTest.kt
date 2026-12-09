package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.commons.codec.Encoder
import org.apache.commons.codec.language.ColognePhonetic as CodecColognePhonetic
import org.apache.commons.codec.language.DoubleMetaphone as CodecDoubleMetaphone
import org.apache.commons.codec.language.Metaphone as CodecMetaphone
import org.apache.commons.codec.language.Nysiis as CodecNysiis
import org.apache.commons.codec.language.RefinedSoundex as CodecRefinedSoundex
import org.apache.commons.codec.language.Soundex as CodecSoundex
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.phonetic.DoubleMetaphoneFilter as LuceneDoubleMetaphoneFilter
import org.apache.lucene.analysis.phonetic.PhoneticFilter as LucenePhoneticFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import kotlin.test.Test
import kotlin.test.assertEquals

class LucenePhoneticParityTest {
    private val sampleWords = listOf(
        "Robert",
        "Rupert",
        "Ashcraft",
        "Ashcroft",
        "Tymczak",
        "Pfister",
        "Honeyman",
        "Schmidt",
        "Knight",
        "Phonetic",
        "Müller",
        "Christoph",
        "Breslau",
        "Watanabe",
        "MacCartney",
        "Czerny",
        "Jose",
        "San",
        "Wicz",
        "Caesar",
        "Edge",
        "Quirk",
        "Xylophone",
        "12345",
        "",
    )

    private fun runLucene(analyzer: LuceneAnalyzer, text: String): List<Token> {
        val out = ArrayList<Token>()
        analyzer.tokenStream("body", text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var pos = -1
            while (ts.incrementToken()) {
                pos += posIncAttr.positionIncrement
                out.add(Token(termAttr.toString(), pos, offsetAttr.startOffset(), offsetAttr.endOffset()))
            }
            ts.end()
        }
        return out
    }

    @Test
    fun allSixEncodersMatchApacheCommonsCodec() {
        val pairs: List<Pair<Encoder, PhoneticEncoder>> = listOf(
            CodecSoundex() to Soundex(),
            CodecRefinedSoundex() to RefinedSoundex(),
            CodecMetaphone() to Metaphone(),
            CodecColognePhonetic() to ColognePhonetic(),
            CodecNysiis() to Nysiis(),
            CodecDoubleMetaphone() to DoubleMetaphone(),
        )

        for ((codecEnc, kuceneEnc) in pairs) {
            for (word in sampleWords) {
                val expected = runCatching { codecEnc.encode(word)?.toString() ?: "" }.getOrElse { it::class.simpleName!! }
                val actual = runCatching { kuceneEnc.encode(word) }.getOrElse { it::class.simpleName!! }
                assertEquals(
                    expected,
                    actual,
                    "Encoder ${kuceneEnc::class.simpleName} mismatch on '$word'",
                )
            }
        }

        val codecDm = CodecDoubleMetaphone()
        val kuceneDm = DoubleMetaphone()
        for (word in sampleWords) {
            assertEquals(codecDm.doubleMetaphone(word, false) ?: "", kuceneDm.doubleMetaphone(word, false), "DM primary '$word'")
            assertEquals(codecDm.doubleMetaphone(word, true) ?: "", kuceneDm.doubleMetaphone(word, true), "DM alternate '$word'")
        }
    }

    @Test
    fun phoneticFilterAndDoubleMetaphoneFilterMatchLucene106() {
        val sentence = "Robert Rupert Ashcraft Schmidt Knight Müller Watanabe Christoph 12345"

        val codecs: List<Pair<Encoder, PhoneticEncoder>> = listOf(
            CodecSoundex() to Soundex(),
            CodecRefinedSoundex() to RefinedSoundex(),
            CodecMetaphone() to Metaphone(),
            CodecColognePhonetic() to ColognePhonetic(),
            CodecNysiis() to Nysiis(),
        )

        for ((codecEnc, kuceneEnc) in codecs) {
            for (inject in listOf(true, false)) {
                val luceneAnalyzer = object : LuceneAnalyzer() {
                    override fun createComponents(fieldName: String): TokenStreamComponents {
                        val src = LuceneWhitespaceTokenizer()
                        return TokenStreamComponents(src, LucenePhoneticFilter(src, codecEnc, inject))
                    }
                }
                val kuceneAnalyzer = AnalyzerChain(WhitespaceAnalyzer, PhoneticFilter(kuceneEnc, inject))
                luceneAnalyzer.use {
                    assertEquals(
                        runLucene(it, sentence),
                        kuceneAnalyzer.tokenize("body", sentence),
                        "PhoneticFilter mismatch for ${kuceneEnc::class.simpleName} inject=$inject",
                    )
                }
            }
        }

        for (inject in listOf(true, false)) {
            for (maxLen in listOf(4, 6)) {
                val luceneAnalyzer = object : LuceneAnalyzer() {
                    override fun createComponents(fieldName: String): TokenStreamComponents {
                        val src = LuceneWhitespaceTokenizer()
                        return TokenStreamComponents(src, LuceneDoubleMetaphoneFilter(src, maxLen, inject))
                    }
                }
                val kuceneAnalyzer = AnalyzerChain(WhitespaceAnalyzer, DoubleMetaphoneFilter(maxLen, inject))
                luceneAnalyzer.use {
                    assertEquals(
                        runLucene(it, sentence),
                        kuceneAnalyzer.tokenize("body", sentence),
                        "DoubleMetaphoneFilter mismatch maxLen=$maxLen inject=$inject",
                    )
                }
            }
        }
    }
}
