package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.AbstractAnalysisFactory as LuceneAbstractAnalysisFactory
import org.apache.lucene.analysis.core.WhitespaceTokenizer
import org.apache.lucene.analysis.custom.CustomAnalyzer as LuceneCustomAnalyzer
import org.apache.lucene.analysis.hunspell.DictEntry as LuceneDictEntry
import org.apache.lucene.analysis.miscellaneous.ASCIIFoldingFilter as LuceneASCIIFoldingFilter
import org.apache.lucene.analysis.payloads.FloatEncoder as LuceneFloatEncoder
import org.apache.lucene.analysis.payloads.IdentityEncoder as LuceneIdentityEncoder
import org.apache.lucene.analysis.payloads.IntegerEncoder as LuceneIntegerEncoder
import org.apache.lucene.analysis.shingle.ShingleFilter as LuceneShingleFilter
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LuceneAnalysisMethodGapsParityTest {

    @Test
    fun abstractAnalysisFactoryAllowedValuesMatchLucene106() {
        val kFactory = object : AbstractAnalysisFactory(emptyMap()) {}
        val lFactory = object : LuceneAbstractAnalysisFactory(mutableMapOf()) {}
        val allowed = listOf("alpha", "beta")

        val kArgs = mutableMapOf("mode" to "alpha", "ci" to "BETA", "bad" to "gamma")
        val lArgs = mutableMapOf("mode" to "alpha", "ci" to "BETA", "bad" to "gamma")
        assertEquals(lFactory.get(lArgs, "mode", allowed), kFactory.get(kArgs, "mode", allowed))
        assertEquals(lFactory.get(lArgs, "missing", allowed, "alpha"), kFactory.get(kArgs, "missing", allowed, "alpha"))
        assertNull(kFactory.get(kArgs, "missing", allowed))
        assertEquals(
            lFactory.get(lArgs, "ci", allowed, null, false),
            kFactory.get(kArgs, "ci", allowed, null, false),
        )
        assertFailsWith<IllegalArgumentException> { kFactory.get(kArgs, "bad", allowed) }
        assertFailsWith<IllegalArgumentException> { lFactory.get(lArgs, "bad", allowed) }

        val kReq = mutableMapOf("a" to "alpha", "b" to "BETA")
        val lReq = mutableMapOf("a" to "alpha", "b" to "BETA")
        assertEquals(lFactory.require(lReq, "a", allowed), kFactory.require(kReq, "a", allowed))
        assertEquals(lFactory.require(lReq, "b", allowed, false), kFactory.require(kReq, "b", allowed, false))
        assertFailsWith<IllegalArgumentException> { kFactory.require(kReq, "missing", allowed) }
        assertFailsWith<IllegalArgumentException> { lFactory.require(lReq, "missing", allowed) }
    }

    @Test
    fun customAnalyzerGapsAndUnicodeStandardAnalyzerMaxTokenLengthMatchLucene106() {
        val kCustom = CustomAnalyzer.builder()
            .withTokenizer(WhitespaceAnalyzer)
            .withPositionIncrementGap(100)
            .withOffsetGap(5)
            .build()
        val lCustom = LuceneCustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .withPositionIncrementGap(100)
            .withOffsetGap(5)
            .build()
        assertEquals(lCustom.getPositionIncrementGap("body"), kCustom.getPositionIncrementGap("body"))
        assertEquals(lCustom.getOffsetGap("body"), kCustom.getOffsetGap("body"))

        val kStd = UnicodeStandardAnalyzer()
        val lStd = LuceneStandardAnalyzer()
        assertEquals(lStd.maxTokenLength, kStd.getMaxTokenLength())
        kStd.setMaxTokenLength(5)
        lStd.maxTokenLength = 5
        assertEquals(lStd.maxTokenLength, kStd.getMaxTokenLength())
        // Kucene's Uax29StandardTokenizer drops tokens exceeding maxTokenLength (vs Lucene 10.6 splitting them).
        assertEquals(listOf("short"), kStd.tokenize("body", "short superlongword").map { it.term })
        assertFailsWith<IllegalArgumentException> { kStd.setMaxTokenLength(0) }
    }

    @Test
    fun payloadEncodersAsciiFoldingHunspellDictEntryHyphenationAndShingleSettersMatchLucene106() {
        // Payload encoders CharArray overloads
        val floatChars = "xx3.5yy".toCharArray()
        assertContentEquals(LuceneFloatEncoder().encode(floatChars, 2, 3).bytes, FloatEncoder.encode(floatChars, 2, 3))
        assertContentEquals(LuceneFloatEncoder().encode("3.5".toCharArray()).bytes, FloatEncoder.encode("3.5".toCharArray()))

        val intChars = "xx42yy".toCharArray()
        assertContentEquals(LuceneIntegerEncoder().encode(intChars, 2, 2).bytes, IntegerEncoder.encode(intChars, 2, 2))
        assertContentEquals(LuceneIntegerEncoder().encode("42".toCharArray()).bytes, IntegerEncoder.encode("42".toCharArray()))

        val idChars = "hello world".toCharArray()
        assertContentEquals(
            LuceneIdentityEncoder().encode(idChars, 6, 5).bytes.copyOf(5),
            IdentityEncoder.encode(idChars, 6, 5),
        )
        assertContentEquals(
            LuceneIdentityEncoder().encode("ok".toCharArray()).bytes.copyOf(2),
            IdentityEncoder.encode("ok".toCharArray()),
        )

        // ASCIIFoldingFilter.isPreserveOriginal()
        val kFold = ASCIIFoldingFilter(preserveOriginal = true)
        val lFold = LuceneASCIIFoldingFilter(WhitespaceTokenizer(), true)
        assertEquals(lFold.isPreserveOriginal, kFold.isPreserveOriginal())

        // HunspellDictEntry.getMorphologicalValues(key) — Lucene Dictionary stores morph fields sorted
        val kEntry = HunspellDictEntry("run", "po:noun po:verb st:run")
        val aff = "SET UTF-8\n"
        val dic = "1\nrun po:verb st:run po:noun\n"
        val lDict = org.apache.lucene.analysis.hunspell.Dictionary(
            org.apache.lucene.store.ByteBuffersDirectory(),
            "tmp",
            java.io.ByteArrayInputStream(aff.encodeToByteArray()),
            java.io.ByteArrayInputStream(dic.encodeToByteArray()),
        )
        val lEntry = org.apache.lucene.analysis.hunspell.Hunspell(lDict).analyzeSimpleWord("run").first().dictEntry
        assertEquals(lEntry.getMorphologicalValues("po:"), kEntry.getMorphologicalValues("po:"))
        assertEquals(lEntry.getMorphologicalValues("st:"), kEntry.getMorphologicalValues("st:"))
        assertTrue(kEntry.getMorphologicalValues("xx:").isEmpty())

        // HyphenationTree.hyphenate(char[], int, int, int, int)
        val xml = """
            <hyphenation-info>
              <classes>
                aA bB cC dD eE fF gG hH iI jJ kK lL mM nN oO pP qQ rR sS tT uU vV wW xX yY zZ
              </classes>
              <patterns>
                hy3ph
              </patterns>
            </hyphenation-info>
        """.trimIndent()
        val kTree = HyphenationCompoundWordTokenFilter.getHyphenationTree(xml)
        val lTree = org.apache.lucene.analysis.compound.HyphenationCompoundWordTokenFilter.getHyphenationTree(
            org.xml.sax.InputSource(StringReader(xml)),
        )
        val slice = "xxhyphenyy".toCharArray()
        val lHyph = assertNotNull(lTree.hyphenate(slice, 2, 6, 2, 2))
        val kHyph = assertNotNull(kTree.hyphenate(slice, 2, 6, 2, 2))
        assertContentEquals(lHyph.hyphenationPoints, kHyph.getHyphenationPoints())
        assertNotNull(kTree.hyphenate(slice, 2, 6, 1, 1))
        assertFailsWith<IllegalArgumentException> { kTree.hyphenate(slice, 8, 5, 1, 1) }

        // ShingleFilter setters
        val kShingle = ShingleFilter().apply {
            setMaxShingleSize(3)
            setMinShingleSize(2)
            setOutputUnigrams(false)
            setOutputUnigramsIfNoShingles(true)
            setTokenSeparator("-")
            setFillerToken("#")
        }
        val lTok = WhitespaceTokenizer().apply { setReader(StringReader("one two three")) }
        val lShingle = LuceneShingleFilter(lTok).apply {
            setMaxShingleSize(3)
            setMinShingleSize(2)
            setOutputUnigrams(false)
            setOutputUnigramsIfNoShingles(true)
            setTokenSeparator("-")
            setFillerToken("#")
        }
        val lTerms = lShingle.use { ts ->
            val attr = ts.addAttribute(CharTermAttribute::class.java)
            val out = mutableListOf<String>()
            ts.reset()
            while (ts.incrementToken()) out.add(attr.toString())
            ts.end()
            out
        }
        val kTerms = kShingle.filter(
            listOf(Token("one", 0, 0, 3), Token("two", 1, 4, 7), Token("three", 2, 8, 13)),
        ).map { it.term }
        assertEquals(lTerms, kTerms)
        assertFailsWith<IllegalArgumentException> { kShingle.setMinShingleSize(4) }
    }
}
