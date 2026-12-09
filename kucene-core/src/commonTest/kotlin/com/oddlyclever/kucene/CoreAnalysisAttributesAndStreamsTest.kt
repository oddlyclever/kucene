package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CoreAnalysisAttributesAndStreamsTest {
    @Test
    fun attributeSourceLifecycleCaptureRestoreAndStaticFactory() {
        val src = AttributeSource()
        assertFalse(src.hasAttributes())

        val termAtt = src.addAttribute<CharTermAttribute>()
        val posAtt = src.addAttribute<PositionIncrementAttribute>()
        assertTrue(src.hasAttributes())
        assertTrue(src.hasAttribute<CharTermAttribute>())
        assertTrue(src.hasAttribute<TermToBytesRefAttribute>())
        assertSame(termAtt, src.getAttribute<CharTermAttribute>())
        assertNull(src.getAttribute<OffsetAttribute>())

        termAtt.append("hello")
        posAtt.setPositionIncrement(2)
        val captured = src.captureState()
        assertNotNull(captured)

        src.clearAttributes()
        assertEquals("", termAtt.toString())
        assertEquals(1, posAtt.getPositionIncrement())

        src.restoreState(captured)
        assertEquals("hello", termAtt.toString())
        assertEquals(2, posAtt.getPositionIncrement())

        val cloned = src.cloneAttributes()
        assertEquals(src, cloned)
        assertEquals(src.hashCode(), cloned.hashCode())
        cloned.getAttribute<CharTermAttribute>()!!.append("!")
        assertNotEquals(src, cloned)

        val sharedView = AttributeSource(src)
        assertSame(termAtt, sharedView.getAttribute<CharTermAttribute>())

        val target = AttributeSource()
        target.addAttribute<CharTermAttribute>()
        target.addAttribute<PositionIncrementAttribute>()
        src.copyTo(target)
        assertEquals(src, target)

        src.endAttributes()
        assertEquals("", termAtt.toString())
        assertEquals(0, posAtt.getPositionIncrement())

        src.removeAllAttributes()
        assertFalse(src.hasAttributes())

        val packedFactory = AttributeFactory.getStaticImplementation(
            AttributeFactory.DEFAULT_ATTRIBUTE_FACTORY,
            PackedTokenAttributeImpl::class,
        ) { PackedTokenAttributeImpl() }
        val packedSrc = AttributeSource(packedFactory)
        val pTerm = packedSrc.addAttribute<CharTermAttribute>()
        val pOff = packedSrc.addAttribute<OffsetAttribute>()
        assertSame(pTerm as Any, pOff as Any)
        assertTrue(packedSrc.addAttribute<FlagsAttribute>() is FlagsAttributeImpl)
    }

    @Test
    fun allTokenAttributeImplsValidationClearEndCopyAndReflect() {
        // CharTermAttributeImpl
        val charTerm = CharTermAttributeImpl()
        charTerm.append("abc")
        charTerm.append('d')
        charTerm.append(StringBuilder("ef"))
        charTerm.append(null as String?)
        assertEquals("abcdefnull", charTerm.toString())
        assertEquals('b', charTerm[1])
        assertEquals("cd", charTerm.subSequence(2, 4).toString())
        assertTrue(charTerm.getBytesRef().contentEquals("abcdefnull".encodeToByteArray()))
        charTerm.setLength(3)
        assertEquals("abc", charTerm.toString())
        charTerm.setEmpty()
        assertEquals(0, charTerm.length)
        assertFailsWith<IndexOutOfBoundsException> { charTerm[0] }
        assertFailsWith<IllegalArgumentException> { charTerm.setLength(-1) }

        // BytesTermAttributeImpl
        val bytesAtt = BytesTermAttributeImpl()
        bytesAtt.setBytesRef(byteArrayOf(0x61, 0x62))
        assertEquals("bytes=[61 62]", bytesAtt.reflectAsString(false))
        assertEquals("TermToBytesRefAttribute#bytes=[61 62]", bytesAtt.reflectAsString(true))
        val bytesClone = bytesAtt.clone() as BytesTermAttributeImpl
        assertEquals(bytesAtt, bytesClone)
        bytesAtt.clear()
        assertNull(bytesAtt.getBytesRef())
        assertNotEquals(bytesAtt, bytesClone)

        // Flags, Keyword, Offset, Payload, PositionIncrement, PositionLength, Sentence, TermFrequency, Type
        val flags = FlagsAttributeImpl().apply { setFlags(7) }
        assertEquals("flags=7", flags.reflectAsString(false))
        flags.clear()
        assertEquals(0, flags.getFlags())

        val kw = KeywordAttributeImpl().apply { setKeyword(true) }
        assertEquals("keyword=true", kw.reflectAsString(false))
        kw.clear()
        assertFalse(kw.isKeyword())

        val off = OffsetAttributeImpl().apply { setOffset(3, 9) }
        assertEquals(3, off.startOffset())
        assertEquals(9, off.endOffset())
        assertFailsWith<IllegalArgumentException> { off.setOffset(-1, 2) }
        assertFailsWith<IllegalArgumentException> { off.setOffset(5, 3) }
        off.clear()
        assertEquals(0, off.startOffset())

        val payload = PayloadAttributeImpl(byteArrayOf(1, 2))
        val pCopy = PayloadAttributeImpl()
        payload.copyTo(pCopy)
        assertEquals(payload, pCopy)
        payload.clear()
        assertNull(payload.getPayload())

        val posInc = PositionIncrementAttributeImpl()
        assertEquals(1, posInc.getPositionIncrement())
        posInc.setPositionIncrement(3)
        posInc.end()
        assertEquals(0, posInc.getPositionIncrement())
        posInc.clear()
        assertEquals(1, posInc.getPositionIncrement())
        assertFailsWith<IllegalArgumentException> { posInc.setPositionIncrement(-1) }

        val posLen = PositionLengthAttributeImpl()
        assertEquals(1, posLen.getPositionLength())
        posLen.setPositionLength(2)
        posLen.clear()
        assertEquals(1, posLen.getPositionLength())
        assertFailsWith<IllegalArgumentException> { posLen.setPositionLength(0) }

        val sent = SentenceAttributeImpl().apply { setSentenceIndex(4) }
        assertEquals("sentences=4", sent.reflectAsString(false))
        sent.clear()
        assertEquals(0, sent.getSentenceIndex())

        val tf = TermFrequencyAttributeImpl()
        assertEquals(1, tf.getTermFrequency())
        tf.setTermFrequency(5)
        tf.end()
        assertEquals(1, tf.getTermFrequency())
        assertFailsWith<IllegalArgumentException> { tf.setTermFrequency(0) }

        val typ = TypeAttributeImpl("<NUM>")
        assertEquals("<NUM>", typ.type())
        typ.clear()
        assertEquals(TypeAttribute.DEFAULT_TYPE, typ.type())

        // PackedTokenAttributeImpl
        val packed = PackedTokenAttributeImpl()
        packed.append("hi")
        packed.setOffset(0, 2)
        packed.setPositionIncrement(2)
        packed.setPositionLength(3)
        packed.setType("<ALPHANUM>")
        packed.setTermFrequency(4)
        assertEquals(
            "term=hi,bytes=[68 69],startOffset=0,endOffset=2,positionIncrement=2,positionLength=3,type=<ALPHANUM>,termFrequency=4",
            packed.reflectAsString(false),
        )
        packed.end()
        assertEquals("", packed.toString())
        assertEquals(0, packed.getPositionIncrement())
        assertEquals(1, packed.getTermFrequency())
    }

    @Test
    fun tokenStreamCachingFilteringGraphAndAnalyzerWrapper() {
        val sampleTokens = listOf(
            Token("the", position = 0, startOffset = 0, endOffset = 3),
            Token("quick", position = 1, startOffset = 4, endOffset = 9),
            Token("the", position = 2, startOffset = 10, endOffset = 13),
        )
        val caching = CachingTokenFilter(TokenStream.fromTokens(sampleTokens))
        assertFalse(caching.isCached())
        val firstPass = caching.drainToTokens()
        assertTrue(caching.isCached())
        assertEquals(sampleTokens, firstPass)
        // Replay cached stream
        caching.reset()
        val secondPass = caching.drainToTokens()
        assertEquals(sampleTokens, secondPass)

        // FilteringTokenFilter drops "the" and accumulates skipped positions + trailing end increment
        val stream = TokenStream.fromTokens(sampleTokens)
        val filtered = object : FilteringTokenFilter(stream) {
            private val termAtt = addAttribute<CharTermAttribute>()
            override fun accept(): Boolean = termAtt.toString() != "the"
        }
        val filteredTokens = filtered.drainToTokens()
        assertEquals(listOf(Token("quick", position = 1, startOffset = 4, endOffset = 9)), filteredTokens)
        // end() on filtered stream after EOS leaves 1 skipped position from trailing "the"
        assertEquals(1, filtered.getAttribute<PositionIncrementAttribute>()!!.getPositionIncrement())

        // GraphTokenFilter enumerates routes across a synonym graph: "a b/c:2 d e"
        val graphTokens = listOf(
            Token("a", position = 0, startOffset = 0, endOffset = 1, positionLength = 1),
            Token("b", position = 1, startOffset = 2, endOffset = 3, positionLength = 1),
            Token("c", position = 1, startOffset = 2, endOffset = 3, positionLength = 2),
            Token("d", position = 2, startOffset = 4, endOffset = 5, positionLength = 1),
            Token("e", position = 3, startOffset = 6, endOffset = 7, positionLength = 1),
        )
        val graphStream = TokenStream.fromTokens(graphTokens)
        val paths = ArrayList<List<String>>()
        val collector = object : GraphTokenFilter(graphStream) {
            private val termAtt = addAttribute<CharTermAttribute>()
            var started = false

            override fun incrementToken(): Boolean = false

            fun collectAllPaths() {
                reset()
                while (incrementBaseToken()) {
                    do {
                        val route = ArrayList<String>()
                        route.add(termAtt.toString())
                        while (incrementGraphToken()) {
                            route.add(termAtt.toString())
                        }
                        paths.add(route)
                    } while (incrementGraph())
                }
                end()
                close()
            }
        }
        collector.collectAllPaths()
        assertEquals(listOf("a", "b", "d", "e"), paths.first())
        assertEquals(listOf("a", "c", "e"), paths[1])

        // AnalyzerWrapper and DelegatingAnalyzerWrapper
        val wrapper = object : AnalyzerWrapper() {
            override fun getWrappedAnalyzer(fieldName: String): Analyzer = StandardAnalyzer
            override fun wrapText(fieldName: String, text: String): String = text.trim()
            override fun getPositionIncrementGap(fieldName: String): Int = 100
        }
        assertEquals(100, wrapper.getPositionIncrementGap("body"))
        assertEquals(1, wrapper.getOffsetGap("body"))
        assertEquals("hello world", wrapper.initReader("body", "  hello world  "))
        assertEquals(listOf("hello", "world"), wrapper.tokenize("body", "  hello world  ").map { it.term })

        val delegating = object : DelegatingAnalyzerWrapper() {
            override fun getWrappedAnalyzer(fieldName: String): Analyzer = StandardAnalyzer
        }
        assertEquals(listOf("hello", "world"), delegating.tokenize("f", "Hello, World!").map { it.term })
    }
}
