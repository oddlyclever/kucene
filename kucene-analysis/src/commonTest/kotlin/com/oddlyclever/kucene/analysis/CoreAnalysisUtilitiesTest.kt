package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.store.automaton.Automaton
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CoreAnalysisUtilitiesTest {

    @Test
    fun caseFoldingFilterAndCustomAnalyzerFactory() {
        val tokens = listOf(
            Token("Hello", 0, 0, 5),
            Token("ascii", 1, 6, 11),
            Token("ΣΙΓΜΑΣ", 2, 12, 18),
            Token("Straße", 3, 19, 25),
            Token("Kelvin", 4, 26, 32),
            Token("Ꭰꭰ", 5, 33, 35),
            Token("\uD801\uDC00\uD803\uDD50", 6, 36, 40),
        )
        val folded = CaseFoldingFilter.filter(tokens)
        assertSame(tokens[1], folded[1], "ASCII-lowercase token should return unchanged instance")
        assertEquals("hello", folded[0].term)
        assertEquals("σιγμασ", folded[2].term)
        assertEquals("straße", folded[3].term)
        assertEquals("kelvin", folded[4].term)
        assertEquals("ᎠᎠ", folded[5].term)
        assertEquals("\uD801\uDC28\uD803\uDD70", folded[6].term)

        assertTrue(CaseFoldingFilter.filter(emptyList()).isEmpty())

        val analyzer = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("casefolding")
            .build()
        val analyzed = analyzer.tokenize("f", "HELLO Kelvin Σίγμας")
        assertEquals(listOf("hello", "kelvin", "σίγμασ"), analyzed.map { it.term })
    }

    @Test
    fun characterUtilsCaseCodePointsAndFill() {
        assertFailsWith<IllegalArgumentException> { CharacterUtils.newCharacterBuffer(1) }

        val buf = "AbC Σς \uD801\uDC00".toCharArray()
        CharacterUtils.toLowerCase(buf, 0, buf.size)
        assertEquals("abc σς \uD801\uDC28", buf.concatToString())

        val upBuf = buf.copyOf()
        CharacterUtils.toUpperCase(upBuf, 0, upBuf.size)
        assertEquals("ABC ΣΣ \uD801\uDC00", upBuf.concatToString())

        val foldBuf = "K ς \uD803\uDD50".toCharArray()
        CharacterUtils.simpleCaseFold(foldBuf, 0, foldBuf.size)
        assertEquals("k σ \uD803\uDD70", foldBuf.concatToString())

        val src = "a\uD83D\uDE00b".toCharArray()
        val cps = IntArray(4)
        val cpCount = CharacterUtils.toCodePoints(src, 0, src.size, cps, 0)
        assertEquals(3, cpCount)
        assertContentEquals(intArrayOf('a'.code, 0x1F600, 'b'.code), cps.copyOf(cpCount))

        val roundTrip = CharArray(4)
        val charCount = CharacterUtils.toChars(cps, 0, cpCount, roundTrip, 0)
        assertEquals(4, charCount)
        assertEquals("a\uD83D\uDE00b", roundTrip.concatToString(0, charCount))

        assertFailsWith<IllegalArgumentException> {
            CharacterUtils.toCodePoints(src, 0, -1, cps, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            CharacterUtils.toChars(cps, 0, -1, roundTrip, 0)
        }

        val text = "abc\uD83D\uDE00xy\uD83D"
        var pos = 0
        val source = RollingCharBuffer.CharSource { dest, off, len ->
            if (pos >= text.length) {
                -1
            } else {
                val n = minOf(len, text.length - pos)
                for (i in 0 until n) dest[off + i] = text[pos + i]
                pos += n
                n
            }
        }
        val charBuffer = CharacterUtils.newCharacterBuffer(4)
        assertTrue(CharacterUtils.fill(charBuffer, source))
        assertEquals("abc", charBuffer.getBuffer().concatToString(charBuffer.getOffset(), charBuffer.getLength()))

        assertTrue(CharacterUtils.fill(charBuffer, source))
        assertEquals("\uD83D\uDE00xy", charBuffer.getBuffer().concatToString(charBuffer.getOffset(), charBuffer.getLength()))

        assertFalse(CharacterUtils.fill(charBuffer, source))
        assertEquals("\uD83D", charBuffer.getBuffer().concatToString(charBuffer.getOffset(), charBuffer.getLength()))

        charBuffer.reset()
        assertEquals(0, charBuffer.getOffset())
        assertEquals(0, charBuffer.getLength())
    }

    @Test
    fun charArrayMapAndSetBehavior() {
        val map = CharArrayMap<Int>(2, ignoreCase = true)
        for (i in 0 until 20) {
            assertNull(map.put("Key$i", i))
        }
        assertEquals(20, map.size)
        assertTrue(map.containsKey("KEY5"))
        assertEquals(5, map["key5"])

        val sliceChars = "xxKEY12yy".toCharArray()
        assertTrue(map.containsKey(sliceChars, 2, 5))
        assertEquals(12, map.get(sliceChars, 2, 5))

        val mutKey = "MixedCase".toCharArray()
        assertNull(map.put(mutKey, 99))
        assertEquals("mixedcase", mutKey.concatToString())
        assertEquals(99, map["MIXEDCASE"])

        map.put("\uD801\uDC00", 77)
        assertTrue(map.containsKey("\uD801\uDC28"))
        assertEquals(77, map["\uD801\uDC28"])

        assertEquals(22, map.entries.size)
        val iter = map.entrySetView().iterator()
        var visited = 0
        while (iter.hasNext()) {
            val k = iter.nextKeyString()
            if (k == "key0") {
                assertEquals(0, iter.currentValue())
                assertEquals(0, iter.setValue(1000))
                assertEquals(1000, map["key0"])
            }
            visited++
        }
        assertEquals(22, visited)

        assertTrue(map.keys.contains("KEY1"))
        val keysView = map.keySetView()
        assertTrue(keysView.contains("KEY1"))
        assertFailsWith<UnsupportedOperationException> { keysView.add("nope") }

        val copied = CharArrayMap.copy(map)
        assertTrue(copied.containsKey("KEY1"))
        assertEquals(1000, copied.put("KEY0", 42))
        assertEquals(42, copied["key0"])
        assertEquals(1000, map["key0"])

        val roMap = CharArrayMap.unmodifiableMap(map)
        assertFailsWith<UnsupportedOperationException> { roMap.put("a", 1) }
        assertFailsWith<UnsupportedOperationException> { roMap.clear() }
        assertEquals(0, CharArrayMap.emptyMap<Int>().size)

        val set = CharArraySet(listOf("Alpha", "BETA", "\uD801\uDC00"), ignoreCase = true)
        assertEquals(3, set.size)
        assertTrue(set.contains("alpha"))
        assertTrue(set.contains("beta".toCharArray(), 0, 4))
        assertTrue(set.contains("\uD801\uDC28"))
        assertFailsWith<UnsupportedOperationException> { set.remove("alpha") }

        val copiedSet = CharArraySet.copy(set)
        assertTrue(copiedSet.contains("ALPHA"))
        val roSet = CharArraySet.unmodifiableSet(set)
        assertFailsWith<UnsupportedOperationException> { roSet.add("gamma") }
        assertTrue(CharArraySet.EMPTY_SET.isEmpty())
    }

    @Test
    fun automatonAndTokenStreamConversions() {
        val b = Automaton.Builder()
        val s0 = b.createState()
        val s1 = b.createState()
        val s2 = b.createState()
        val s3 = b.createState()
        b.addTransition(s0, s1, 'a'.code)
        b.addTransition(s0, s2, 'b'.code, 'c'.code)
        b.setAccept(s1, true)
        b.addTransition(s1, s3, 'd'.code)
        b.addTransition(s2, s3, 'e'.code)
        b.setAccept(s3, true)
        val dag = b.finish()

        val tokens = AutomatonToTokenStream.toTokens(dag)
        assertEquals(
            listOf(
                Token("a", 0, 0, 1, 1),
                Token("a", 0, 0, 2, 2),
                Token("b", 0, 0, 1, 1),
                Token("c", 0, 0, 1, 1),
                Token("d", 1, 1, 2, 1),
                Token("e", 1, 1, 2, 1),
            ),
            tokens,
        )

        val cycStart = Automaton.Builder().apply {
            val a0 = createState()
            val a1 = createState()
            addTransition(a0, a1, 'x'.code)
            addTransition(a1, a0, 'y'.code)
            setAccept(a1, true)
        }.finish()
        assertFailsWith<IllegalArgumentException> { AutomatonToTokenStream.toTokens(cycStart) }

        val cycMid = Automaton.Builder().apply {
            val a0 = createState()
            val a1 = createState()
            val a2 = createState()
            addTransition(a0, a1, 'x'.code)
            addTransition(a1, a2, 'y'.code)
            addTransition(a2, a1, 'z'.code)
            setAccept(a2, true)
        }.finish()
        assertFailsWith<IllegalArgumentException> { AutomatonToTokenStream.toTokens(cycMid) }

        val converter = TokenStreamToAutomaton()
        val emptyA = converter.toAutomaton(emptyList())
        assertEquals(1, emptyA.getNumStates())
        assertFalse(emptyA.isAccept(0))

        val graphTokens = listOf(
            Token("wi", 0, 0, 2, 1),
            Token("wifi", 0, 0, 4, 2),
            Token("fi", 1, 2, 4, 1),
            Token("net", 3, 5, 8, 1),
        )
        val graphA = converter.toAutomaton(graphTokens, endPositionIncrement = 1, endOffset = 9)
        assertTrue(graphA.getNumStates() > 4)

        val unicodeConverter = object : TokenStreamToAutomaton() {
            init {
                setUnicodeArcs(true)
                setPreservePositionIncrements(false)
                setFinalOffsetGapAsHole(true)
            }

            override fun changeToken(tokenBytes: ByteArray): ByteArray =
                ("[${tokenBytes.decodeToString()}]").encodeToByteArray()
        }
        val uniA = unicodeConverter.toAutomaton(
            listOf(Token("\uD83D\uDE00", 2, 2, 4, 1)),
            endPositionIncrement = 0,
            endOffset = 6,
        )
        assertTrue(uniA.getNumStates() >= 5)
    }
}
