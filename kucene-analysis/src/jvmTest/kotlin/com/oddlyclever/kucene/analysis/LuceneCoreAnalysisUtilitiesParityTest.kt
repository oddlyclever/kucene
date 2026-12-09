package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.store.automaton.Automaton
import com.oddlyclever.kucene.store.automaton.Transition
import org.apache.lucene.analysis.CaseFoldingFilter as LuceneCaseFoldingFilter
import org.apache.lucene.analysis.CharArrayMap as LuceneCharArrayMap
import org.apache.lucene.analysis.CharArraySet as LuceneCharArraySet
import org.apache.lucene.analysis.CharacterUtils as LuceneCharacterUtils
import org.apache.lucene.analysis.AutomatonToTokenStream as LuceneAutomatonToTokenStream
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.TokenStreamToAutomaton as LuceneTokenStreamToAutomaton
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.automaton.Automaton as LuceneAutomaton
import org.apache.lucene.util.automaton.Transition as LuceneTransition
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneCoreAnalysisUtilitiesParityTest {

    private fun collectStream(ts: TokenStream): List<Token> {
        val termAttr = ts.addAttribute(CharTermAttribute::class.java)
        val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
        val posLenAttr = ts.addAttribute(PositionLengthAttribute::class.java)
        val offAttr = ts.addAttribute(OffsetAttribute::class.java)
        ts.reset()
        val out = ArrayList<Token>()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncAttr.positionIncrement
            out.add(
                Token(
                    term = termAttr.toString(),
                    position = pos,
                    startOffset = offAttr.startOffset(),
                    endOffset = offAttr.endOffset(),
                    positionLength = posLenAttr.positionLength,
                ),
            )
        }
        ts.end()
        ts.close()
        return out
    }

    private fun listTokenStream(
        tokens: List<Token>,
        endPosInc: Int,
        endOff: Int,
    ): TokenStream = object : TokenStream() {
        private val termAttr = addAttribute(CharTermAttribute::class.java)
        private val posIncAttr = addAttribute(PositionIncrementAttribute::class.java)
        private val posLenAttr = addAttribute(PositionLengthAttribute::class.java)
        private val offAttr = addAttribute(OffsetAttribute::class.java)
        private var idx = 0
        private var prevPos = -1

        override fun incrementToken(): Boolean {
            if (idx >= tokens.size) return false
            clearAttributes()
            val tok = tokens[idx++]
            termAttr.append(tok.term)
            posIncAttr.positionIncrement = tok.position - prevPos
            prevPos = tok.position
            posLenAttr.positionLength = tok.positionLength
            offAttr.setOffset(tok.startOffset, tok.endOffset)
            return true
        }

        override fun end() {
            super.end()
            posIncAttr.positionIncrement = endPosInc
            offAttr.setOffset(endOff, endOff)
        }

        override fun reset() {
            super.reset()
            idx = 0
            prevPos = -1
        }
    }

    private fun assertAutomatonParity(expected: LuceneAutomaton, actual: Automaton) {
        assertEquals(expected.numStates, actual.getNumStates(), "numStates mismatch")
        val expTrans = expected.sortedTransitions
        val actTrans = actual.getSortedTransitions()
        assertEquals(expTrans.size, actTrans.size)
        for (s in expTrans.indices) {
            assertEquals(expected.isAccept(s), actual.isAccept(s), "isAccept mismatch at state $s")
            val es: Array<LuceneTransition> = expTrans[s]
            val `as`: Array<Transition> = actTrans[s]
            assertEquals(es.size, `as`.size, "transition count mismatch at state $s")
            for (i in es.indices) {
                assertEquals(es[i].dest, `as`[i].dest, "dest mismatch at ($s, $i)")
                assertEquals(es[i].min, `as`[i].min, "min mismatch at ($s, $i)")
                assertEquals(es[i].max, `as`[i].max, "max mismatch at ($s, $i)")
            }
        }
    }

    @Test
    fun caseFoldingFilterMatchesLucene106() {
        val text = "HELLO ΣΙΓΜΑΣ ς ẞ ß Kelvin İ Άέήί Ꭰꭰ \uD801\uDC00 \uD803\uDD50 \uD806\uDDA0"
        val ws = LuceneWhitespaceTokenizer().apply { setReader(StringReader(text)) }
        val expected = collectStream(LuceneCaseFoldingFilter(ws))
        val actual = CustomAnalyzer.builder()
            .withTokenizer("whitespace")
            .addTokenFilter("casefolding")
            .build()
            .tokenize("f", text)
        assertEquals(expected, actual)
    }

    @Test
    fun characterUtilsMatchesLucene106() {
        val samples = listOf(
            "Hello WORLD",
            "Greek ΣΙΓΜΑς",
            "Mixed K ẞ ß \uD801\uDC00\uD801\uDC28 \uD803\uDD50",
            "Emoji a\uD83D\uDE00b",
        )
        for (s in samples) {
            val lLower = s.toCharArray()
            val kLower = s.toCharArray()
            LuceneCharacterUtils.toLowerCase(lLower, 0, lLower.size)
            CharacterUtils.toLowerCase(kLower, 0, kLower.size)
            assertContentEquals(lLower, kLower, "toLowerCase mismatch for '$s'")

            val lFold = s.toCharArray()
            val kFold = s.toCharArray()
            LuceneCharacterUtils.simpleCaseFold(lFold, 0, lFold.size)
            CharacterUtils.simpleCaseFold(kFold, 0, kFold.size)
            assertContentEquals(lFold, kFold, "simpleCaseFold mismatch for '$s'")

            val lUp = s.toCharArray()
            val kUp = s.toCharArray()
            LuceneCharacterUtils.toUpperCase(lUp, 0, lUp.size)
            CharacterUtils.toUpperCase(kUp, 0, kUp.size)
            assertContentEquals(lUp, kUp, "toUpperCase mismatch for '$s'")

            val lCps = IntArray(s.length)
            val kCps = IntArray(s.length)
            val lCount = LuceneCharacterUtils.toCodePoints(s.toCharArray(), 0, s.length, lCps, 0)
            val kCount = CharacterUtils.toCodePoints(s.toCharArray(), 0, s.length, kCps, 0)
            assertEquals(lCount, kCount)
            assertContentEquals(lCps.copyOf(lCount), kCps.copyOf(kCount))

            val lOut = CharArray(s.length)
            val kOut = CharArray(s.length)
            val lW = LuceneCharacterUtils.toChars(lCps, 0, lCount, lOut, 0)
            val kW = CharacterUtils.toChars(kCps, 0, kCount, kOut, 0)
            assertEquals(lW, kW)
            assertContentEquals(lOut.copyOf(lW), kOut.copyOf(kW))
        }

        val streamText = "01\uD83D\uDE00234\uD83D\uDE00\uD83D"
        val lBuf = LuceneCharacterUtils.newCharacterBuffer(4)
        val kBuf = CharacterUtils.newCharacterBuffer(4)
        val lReader = StringReader(streamText)
        var pos = 0
        val kSource = RollingCharBuffer.CharSource { dest, off, len ->
            if (pos >= streamText.length) -1 else {
                val n = minOf(len, streamText.length - pos)
                for (i in 0 until n) dest[off + i] = streamText[pos + i]
                pos += n
                n
            }
        }
        while (true) {
            val lMore = LuceneCharacterUtils.fill(lBuf, lReader)
            val kMore = CharacterUtils.fill(kBuf, kSource)
            assertEquals(lMore, kMore)
            assertEquals(
                String(lBuf.buffer, lBuf.offset, lBuf.length),
                kBuf.getBuffer().concatToString(kBuf.getOffset(), kBuf.getLength()),
            )
            if (!lMore) break
        }
    }

    @Test
    fun charArrayMapAndSetMatchLucene106() {
        val entries = listOf("Alpha" to 1, "BETA" to 2, "Σίγμα" to 3, "\uD801\uDC00" to 4)
        val probes = listOf("alpha", "ALPHA", "Beta", "β", "σίγμα", "ΣΊΓΜΑ", "\uD801\uDC28", "missing")
        for (ignoreCase in listOf(false, true)) {
            val lMap = LuceneCharArrayMap<Int>(2, ignoreCase)
            val kMap = CharArrayMap<Int>(2, ignoreCase)
            val lSet = LuceneCharArraySet(2, ignoreCase)
            val kSet = CharArraySet(2, ignoreCase)
            for ((k, v) in entries) {
                lMap.put(k, v)
                kMap.put(k, v)
                lSet.add(k)
                kSet.add(k)
            }
            assertEquals(lMap.size, kMap.size)
            assertEquals(lSet.size, kSet.size)
            for (p in probes) {
                assertEquals(lMap.containsKey(p), kMap.containsKey(p), "map.containsKey($p, ignoreCase=$ignoreCase)")
                assertEquals(lMap[p], kMap[p], "map.get($p, ignoreCase=$ignoreCase)")
                val chars = p.toCharArray()
                assertEquals(
                    lSet.contains(chars, 0, chars.size),
                    kSet.contains(chars, 0, chars.size),
                    "set.contains($p, ignoreCase=$ignoreCase)",
                )
            }

            val lCopied = LuceneCharArrayMap.copy(lMap)
            val kCopied = CharArrayMap.copy(kMap)
            assertEquals(lCopied["ALPHA"], kCopied["ALPHA"])
            val lSetCopy = LuceneCharArraySet.copy(lSet)
            val kSetCopy = CharArraySet.copy(kSet)
            assertEquals(lSetCopy.contains("ALPHA"), kSetCopy.contains("ALPHA"))
        }
    }

    @Test
    fun automatonToTokenStreamMatchesLucene106() {
        val lB = LuceneAutomaton.Builder()
        val kB = Automaton.Builder()
        repeat(4) {
            lB.createState()
            kB.createState()
        }
        lB.addTransition(0, 1, 'a'.code)
        lB.addTransition(0, 2, 'b'.code, 'd'.code)
        lB.setAccept(1, true)
        lB.addTransition(1, 3, 'e'.code)
        lB.addTransition(2, 3, 'f'.code)
        lB.setAccept(3, true)

        kB.addTransition(0, 1, 'a'.code)
        kB.addTransition(0, 2, 'b'.code, 'd'.code)
        kB.setAccept(1, true)
        kB.addTransition(1, 3, 'e'.code)
        kB.addTransition(2, 3, 'f'.code)
        kB.setAccept(3, true)

        val lTokens = collectStream(LuceneAutomatonToTokenStream.toTokenStream(lB.finish()))
        val kTokens = AutomatonToTokenStream.toTokens(kB.finish())
        assertEquals(lTokens, kTokens)

        val lCyc = LuceneAutomaton.Builder().apply {
            val s0 = createState()
            val s1 = createState()
            addTransition(s0, s1, 'a'.code)
            addTransition(s1, s0, 'b'.code)
        }.finish()
        val kCyc = Automaton.Builder().apply {
            val s0 = createState()
            val s1 = createState()
            addTransition(s0, s1, 'a'.code)
            addTransition(s1, s0, 'b'.code)
        }.finish()
        assertFailsWith<IllegalArgumentException> { LuceneAutomatonToTokenStream.toTokenStream(lCyc) }
        assertFailsWith<IllegalArgumentException> { AutomatonToTokenStream.toTokens(kCyc) }
    }

    @Test
    fun tokenStreamToAutomatonMatchesLucene106() {
        val cases = listOf(
            Triple(
                listOf(
                    Token("wi", 0, 0, 2, 1),
                    Token("wifi", 0, 0, 4, 2),
                    Token("fi", 1, 2, 4, 1),
                    Token("net", 3, 6, 9, 1),
                ),
                1,
                11,
            ),
            Triple(
                listOf(
                    Token("start", 1, 4, 9, 1),
                    Token("span", 2, 10, 14, 2),
                    Token("end", 4, 20, 23, 1),
                ),
                0,
                25,
            ),
            Triple(
                listOf(
                    Token("hello", 0, 0, 5, 1),
                    Token("世界\uD83D\uDE00", 1, 6, 10, 1),
                ),
                0,
                10,
            ),
            Triple(emptyList(), 2, 4),
        )

        for (preserve in listOf(true, false)) {
            for (finalGap in listOf(false, true)) {
                for (uni in listOf(false, true)) {
                    val lConv = LuceneTokenStreamToAutomaton().apply {
                        setPreservePositionIncrements(preserve)
                        setFinalOffsetGapAsHole(finalGap)
                        setUnicodeArcs(uni)
                    }
                    val kConv = TokenStreamToAutomaton().apply {
                        setPreservePositionIncrements(preserve)
                        setFinalOffsetGapAsHole(finalGap)
                        setUnicodeArcs(uni)
                    }
                    for ((tokens, endInc, endOff) in cases) {
                        val expected = lConv.toAutomaton(listTokenStream(tokens, endInc, endOff))
                        val actual = kConv.toAutomaton(tokens, endPositionIncrement = endInc, endOffset = endOff)
                        assertAutomatonParity(expected, actual)
                    }
                }
            }
        }

        val lEsc = object : LuceneTokenStreamToAutomaton() {
            override fun changeToken(inp: LuceneBytesRef): LuceneBytesRef =
                LuceneBytesRef("x_${inp.utf8ToString()}")
        }
        val kEsc = object : TokenStreamToAutomaton() {
            override fun changeToken(tokenBytes: ByteArray): ByteArray =
                ("x_" + tokenBytes.decodeToString()).encodeToByteArray()
        }
        val sample = listOf(Token("foo", 0, 0, 3, 1), Token("bar", 1, 4, 7, 1))
        assertAutomatonParity(
            lEsc.toAutomaton(listTokenStream(sample, 0, 7)),
            kEsc.toAutomaton(sample, endPositionIncrement = 0, endOffset = 7),
        )
    }
}
