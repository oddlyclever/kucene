package com.oddlyclever.kucene.store.automaton

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutomatonTest {
    @Test
    fun automatonAndBuilderMergeAndLookup() {
        val a = Automaton()
        val s0 = a.createState()
        val s1 = a.createState()
        a.setAccept(s1, true)
        a.addTransition(s0, s1, 'b'.code, 'd'.code)
        a.addTransition(s0, s1, 'a'.code, 'a'.code)
        a.addTransition(s0, s1, 'f'.code, 'h'.code)
        a.addTransition(s0, s1, 'd'.code, 'f'.code)
        a.finishState()

        assertTrue(a.isDeterministic())
        // Adjacent/overlapping intervals to s1 collapse into [a..h].
        assertEquals(1, a.getNumTransitions(s0))
        val t = Transition()
        a.getTransition(s0, 0, t)
        assertEquals('a'.code, t.min)
        assertEquals('h'.code, t.max)
        assertEquals(s1, t.dest)
        assertEquals(s1, a.step(s0, 'e'.code))
        assertEquals(-1, a.step(s0, 'z'.code))
        assertContentEquals(intArrayOf(0, 'a'.code, 'h'.code + 1), a.getStartPoints())

        val b = Automaton.Builder()
        val bs0 = b.createState()
        val bs1 = b.createState()
        val bs2 = b.createState()
        b.setAccept(bs1, true)
        b.setAccept(bs2, true)
        b.addTransition(bs1, bs2, 'b'.code)
        b.addEpsilon(bs0, bs1)
        b.addTransition(bs0, bs1, 'a'.code)
        val built = b.finish()

        assertTrue(built.isAccept(0))
        assertTrue(Operations.run(built, ""))
        assertTrue(Operations.run(built, "a"))
        assertTrue(Operations.run(built, "b"))
        assertFalse(Operations.run(built, "c"))
        assertTrue(built.toDot().contains("digraph Automaton"))

        val copyTarget = Automaton()
        copyTarget.copy(a)
        assertEquals(a, copyTarget)
        assertEquals(a.hashCode(), copyTarget.hashCode())
    }

    @Test
    fun automataFactoriesAndIntervals() {
        assertTrue(Operations.isEmpty(Automata.makeEmpty()))
        assertFalse(Operations.isEmpty(Automata.makeEmptyString()))
        assertTrue(Operations.run(Automata.makeEmptyString(), ""))
        assertFalse(Operations.run(Automata.makeEmptyString(), "a"))

        val anyStr = Automata.makeAnyString()
        assertTrue(Operations.isTotal(anyStr))
        assertTrue(Operations.run(anyStr, ""))
        assertTrue(Operations.run(anyStr, "hello \uD83D\uDE00"))

        val anyBin = Automata.makeAnyBinary()
        assertTrue(Operations.isTotal(anyBin, 0, 255))
        assertFalse(Operations.isTotal(anyBin))

        val nonEmptyBin = ByteRunAutomaton(Automata.makeNonEmptyBinary(), isBinary = true)
        assertFalse(nonEmptyBin.run(ByteArray(0)))
        assertTrue(nonEmptyBin.run(byteArrayOf(0)))

        val emoji = "\uD83D\uDE00"
        val emojiDfa = Automata.makeString("a${emoji}z")
        val charRun = CharacterRunAutomaton(emojiDfa)
        assertTrue(charRun.run("a${emoji}z"))
        assertFalse(charRun.run("az"))
        assertTrue(charRun.run("a${emoji}z".toCharArray()))

        val decFixed = Automata.makeDecimalInterval(12, 345, 3)
        assertTrue(Operations.run(decFixed, "012"))
        assertTrue(Operations.run(decFixed, "345"))
        assertFalse(Operations.run(decFixed, "12"))
        assertFalse(Operations.run(decFixed, "346"))

        val decVar = Operations.determinize(Automata.makeDecimalInterval(5, 12, 0))
        assertTrue(Operations.run(decVar, "5"))
        assertTrue(Operations.run(decVar, "00012"))
        assertFalse(Operations.run(decVar, "13"))
        assertFalse(Operations.run(decVar, "4"))

        val binRange = Automata.makeBinaryInterval(
            "bar".encodeToByteArray(),
            minInclusive = true,
            max = "foo".encodeToByteArray(),
            maxInclusive = false,
        )
        val binRun = ByteRunAutomaton(binRange, isBinary = true, computeMatchAllSuffix = true)
        assertTrue(binRun.hasMatchAllSuffixStates())
        assertTrue(binRun.run("bar".encodeToByteArray()))
        assertTrue(binRun.run("bar\u0000\u0001".encodeToByteArray()))
        assertTrue(binRun.run("cat".encodeToByteArray()))
        assertFalse(binRun.run("foo".encodeToByteArray()))
        assertFalse(binRun.run("ba".encodeToByteArray()))

        val zeroSuffix = Automata.makeBinaryInterval(
            byteArrayOf(1, 2),
            minInclusive = true,
            max = byteArrayOf(1, 2, 0, 0),
            maxInclusive = false,
        )
        val zeroRun = ByteRunAutomaton(zeroSuffix, isBinary = true)
        assertTrue(zeroRun.run(byteArrayOf(1, 2)))
        assertTrue(zeroRun.run(byteArrayOf(1, 2, 0)))
        assertFalse(zeroRun.run(byteArrayOf(1, 2, 0, 0)))

        val unionWords = listOf("apple", "apricot", "banana", "band").map { it.encodeToByteArray() }
        val strUnion = Automata.makeStringUnion(unionWords)
        assertTrue(Operations.run(strUnion, "apple"))
        assertTrue(Operations.run(strUnion, "band"))
        assertFalse(Operations.run(strUnion, "app"))
        assertEquals("ap", Operations.getCommonPrefix(Automata.makeStringUnion(listOf("apple", "apricot").map { it.encodeToByteArray() })))

        val binUnion = ByteRunAutomaton(Automata.makeBinaryStringUnion(unionWords), isBinary = true)
        assertTrue(binUnion.run("apricot".encodeToByteArray()))
        assertFalse(binUnion.run("cherry".encodeToByteArray()))

        assertFailsWith<IllegalArgumentException> {
            Automata.makeStringUnion(listOf("b".encodeToByteArray(), "a".encodeToByteArray()))
        }
    }

    @Test
    fun operationsConcatUnionIntersectComplementReverseDeterminizeTopoSort() {
        val ab = Automata.makeString("ab")
        val cd = Automata.makeString("cd")
        val abcd = Operations.concatenate(ab, cd)
        assertTrue(Operations.run(abcd, "abcd"))
        assertFalse(Operations.run(abcd, "ab"))

        val optAb = Operations.optional(ab)
        assertTrue(Operations.run(optAb, ""))
        assertTrue(Operations.run(optAb, "ab"))
        assertFalse(Operations.run(optAb, "abab"))

        val rep = Operations.repeat(ab, 1, 2)
        assertFalse(Operations.run(rep, ""))
        assertTrue(Operations.run(rep, "ab"))
        assertTrue(Operations.run(rep, "abab"))
        assertFalse(Operations.run(rep, "ababab"))

        val nfa = Automaton()
        val s0 = nfa.createState()
        val s1 = nfa.createState()
        val s2 = nfa.createState()
        nfa.addTransition(s0, s1, 'a'.code)
        nfa.addTransition(s0, s2, 'a'.code)
        nfa.addTransition(s1, s1, 'b'.code)
        nfa.addTransition(s2, s2, 'c'.code)
        nfa.setAccept(s1, true)
        nfa.setAccept(s2, true)
        nfa.finishState()
        assertFalse(nfa.isDeterministic())

        val dfa = Operations.determinize(nfa)
        assertTrue(dfa.isDeterministic())
        assertTrue(Operations.run(dfa, "a"))
        assertTrue(Operations.run(dfa, "abbb"))
        assertTrue(Operations.run(dfa, "accc"))
        assertFalse(Operations.run(dfa, "abc"))

        assertFailsWith<TooComplexToDeterminizeException> {
            Operations.determinize(nfa, workLimit = 0)
        }

        val comp = Operations.complement(Automata.makeString("abc"))
        assertTrue(Operations.run(comp, ""))
        assertTrue(Operations.run(comp, "ab"))
        assertFalse(Operations.run(comp, "abc"))

        val diff = Operations.minus(
            Operations.union(Automata.makeString("a"), Automata.makeString("b")),
            Automata.makeString("a"),
        )
        assertFalse(Operations.run(diff, "a"))
        assertTrue(Operations.run(diff, "b"))

        val rev = Operations.determinize(Operations.reverse(Automata.makeString("abc")))
        assertTrue(Operations.run(rev, "cba"))
        assertFalse(Operations.run(rev, "abc"))

        assertContentEquals(intArrayOf('a'.code, 'b'.code, 'c'.code), Operations.getSingleton(Automata.makeString("abc")))
        assertNull(Operations.getSingleton(Operations.determinize(Operations.union(Automata.makeString("abc"), Automata.makeString("abd")))))

        val binPair = Operations.union(
            Automata.makeBinary("pre_mid_end".encodeToByteArray()),
            Automata.makeBinary("pre_xyz_end".encodeToByteArray()),
        )
        assertEquals("pre_", Operations.getCommonPrefixBytes(binPair).decodeToString())
        assertEquals("_end", Operations.getCommonSuffixBytes(Operations.determinize(binPair)).decodeToString())

        val topo = Operations.topoSortStates(abcd)
        assertEquals(abcd.getNumStates(), topo.size)
        assertFailsWith<IllegalArgumentException> {
            Operations.topoSortStates(Automata.makeAnyString())
        }
    }

    @Test
    fun utf32ToUtf8AndFiniteStringsIterators() {
        val wide = Automata.makeCharRange(0x70, 0x10050)
        val byteRun = ByteRunAutomaton(wide)
        val charRun = CharacterRunAutomaton(wide)
        for (cp in intArrayOf(0x6F, 0x70, 0x7F, 0x80, 0x7FF, 0x800, 0xD7FF, 0xFFFF, 0x10000, 0x10050, 0x10051)) {
            val sb = StringBuilder()
            appendCodePoint(sb, cp)
            val s = sb.toString()
            assertEquals(charRun.run(s), byteRun.run(s.encodeToByteArray()), "cp=0x${cp.toString(16)}")
        }

        val words = Operations.union(
            listOf(
                Automata.makeString("cat"),
                Automata.makeString("car"),
                Automata.makeString("dog"),
            ),
        )
        val detWords = Operations.determinize(words)
        val collected = HashSet<String>()
        val iter = FiniteStringsIterator(detWords)
        while (true) {
            val seq = iter.next() ?: break
            val sb = StringBuilder()
            for (cp in seq) appendCodePoint(sb, cp)
            collected.add(sb.toString())
        }
        assertEquals(setOf("cat", "car", "dog"), collected)

        val limited = LimitedFiniteStringsIterator(detWords, limit = 2)
        var n = 0
        while (limited.next() != null) n++
        assertEquals(2, n)
        assertEquals(2, limited.size())

        assertFailsWith<IllegalArgumentException> { LimitedFiniteStringsIterator(detWords, 0) }
        assertFailsWith<IllegalArgumentException> {
            val cycle = FiniteStringsIterator(Automata.makeAnyString())
            while (cycle.next() != null) { /* loop until cycle detection throws */ }
        }
    }
}
