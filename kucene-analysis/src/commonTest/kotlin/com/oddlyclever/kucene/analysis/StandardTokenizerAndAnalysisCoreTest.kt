package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.TypeAttribute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StandardTokenizerAndAnalysisCoreTest {
    @Test
    fun standardTokenizerEmitsAllEightLuceneTokenTypesAndOffsets() {
        val text = "Hello 42 東京 ひらがな カタカナ 한글 😀 สวัสดี"
        val tokenizer = StandardTokenizer()
        tokenizer.setReader(text)
        tokenizer.reset()

        val termAtt = tokenizer.getAttribute<CharTermAttribute>()!!
        val offsetAtt = tokenizer.getAttribute<OffsetAttribute>()!!
        val typeAtt = tokenizer.getAttribute<TypeAttribute>()!!
        val posAtt = tokenizer.getAttribute<PositionIncrementAttribute>()!!

        val observed = ArrayList<String>()
        while (tokenizer.incrementToken()) {
            observed.add(
                "${termAtt}:${typeAtt.type()}[${offsetAtt.startOffset()},${offsetAtt.endOffset()}]+${posAtt.getPositionIncrement()}",
            )
        }
        tokenizer.end()
        assertEquals(text.length, offsetAtt.endOffset())
        tokenizer.close()

        assertEquals(
            listOf(
                "Hello:<ALPHANUM>[0,5]+1",
                "42:<NUM>[6,8]+1",
                "東:<IDEOGRAPHIC>[9,10]+1",
                "京:<IDEOGRAPHIC>[10,11]+1",
                "ひ:<HIRAGANA>[12,13]+1",
                "ら:<HIRAGANA>[13,14]+1",
                "が:<HIRAGANA>[14,15]+1",
                "な:<HIRAGANA>[15,16]+1",
                "カタカナ:<KATAKANA>[17,21]+1",
                "한글:<HANGUL>[22,24]+1",
                "😀:<EMOJI>[25,27]+1",
                "สวัสดี:<SOUTHEAST_ASIAN>[28,34]+1",
            ),
            observed,
        )
    }

    @Test
    fun standardTokenizerImplAndFactoryAndMaxTokenLength() {
        val impl = StandardTokenizerImpl("abcdefghi")
        impl.setBufferSize(4)
        assertEquals(StandardTokenizerImpl.WORD_TYPE, impl.getNextToken())
        assertEquals("abcd", impl.yytext())
        assertEquals('b', impl.yycharat(1))
        impl.yypushback(2)
        assertEquals(2, impl.yylength())
        assertEquals(StandardTokenizerImpl.WORD_TYPE, impl.getNextToken())
        assertEquals("cdef", impl.yytext())
        impl.yyclose()
        assertTrue(impl.yyatEOF())

        val factory = StandardTokenizerFactory(mapOf("maxTokenLength" to "5"))
        val tok = factory.create()
        assertEquals(5, tok.getMaxTokenLength())
        assertEquals(listOf("hello", "world"), tok.tokenize("f", "hello world").map { it.term })
        assertFailsWith<IllegalArgumentException> {
            StandardTokenizerFactory(mapOf("unknownArg" to "1"))
        }
    }

    @Test
    fun stopwordAnalyzerBaseAndAnalysisSpiLoader() {
        val loaded = StopwordAnalyzerBase.loadStopwordSet("# comment\n the \n and \n", "#")
        val analyzer = object : StopwordAnalyzerBase(loaded) {
            override fun tokenize(fieldName: String, text: String) =
                StandardTokenizer().tokenize(fieldName, text).filter { it.term.lowercase() !in getStopwordSet() }
        }
        assertEquals(2, analyzer.getStopwordSet().size)
        assertTrue(analyzer.getStopwordSet().contains("the"))
        assertEquals(listOf("fox"), analyzer.tokenize("body", "the fox and").map { it.term })

        val loader = AnalysisSPILoader(TokenizerFactory::class)
        loader.register(StandardTokenizerFactory.NAME, StandardTokenizerFactory::class) { args ->
            StandardTokenizerFactory(args)
        }
        assertTrue("standard" in loader.availableServices())
        assertEquals(StandardTokenizerFactory::class, loader.lookupClass("STANDARD"))
        val instance = loader.newInstance("Standard", mapOf("maxTokenLength" to "12"))
        assertEquals(12, (instance.create() as StandardTokenizer).getMaxTokenLength())
        assertFailsWith<IllegalArgumentException> { loader.newInstance("missing") }
        assertFalse(loader.availableServices().isEmpty())
    }
}
