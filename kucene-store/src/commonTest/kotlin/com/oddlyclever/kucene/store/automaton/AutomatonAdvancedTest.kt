package com.oddlyclever.kucene.store.automaton

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutomatonAdvancedTest {
    @Test
    fun levenshteinAutomataDistancesAndTranspositions() {
        val noT = LevenshteinAutomata("kitten", withTranspositions = false)
        assertNull(noT.toAutomaton(3))

        val d0 = CharacterRunAutomaton(noT.toAutomaton(0)!!)
        assertTrue(d0.run("kitten"))
        assertFalse(d0.run("sitten"))

        val d1 = CharacterRunAutomaton(noT.toAutomaton(1)!!)
        assertTrue(d1.run("kitten"))
        assertTrue(d1.run("sitten")) // sub
        assertTrue(d1.run("kittens")) // ins
        assertTrue(d1.run("kitte")) // del
        assertFalse(d1.run("kitetn")) // transposition is distance 2 without flag
        assertFalse(d1.run("sitting"))

        val withT = LevenshteinAutomata("kitten", withTranspositions = true)
        val dt1 = CharacterRunAutomaton(withT.toAutomaton(1)!!)
        assertTrue(dt1.run("kitetn")) // transposition counts as 1 edit

        val d2 = CharacterRunAutomaton(noT.toAutomaton(2)!!)
        assertTrue(d2.run("kitetn"))
        assertTrue(d2.run("sittin"))
        assertFalse(d2.run("sitting"))

        val withPrefix = CharacterRunAutomaton(withT.toAutomaton(1, prefix = "pre_")!!)
        assertTrue(withPrefix.run("pre_kitten"))
        assertTrue(withPrefix.run("pre_kitetn"))
        assertFalse(withPrefix.run("pre_sitting"))
        assertFalse(withPrefix.run("pro_kitten"))
    }

    @Test
    fun regExpSyntaxAndCaseExpansion() {
        val r1 = RegExp("(ab|cd)+e?f{2,3}[0-9]+")
        val a1 = CharacterRunAutomaton(Operations.determinize(r1.toAutomaton()))
        assertTrue(a1.run("abeff0"))
        assertTrue(a1.run("cdabfff42"))
        assertFalse(a1.run("abef0"))

        val rNeg = RegExp("[^0-9]\\w\\s\\d")
        val aNeg = CharacterRunAutomaton(Operations.determinize(rNeg.toAutomaton()))
        assertTrue(aNeg.run("a_ 5"))
        assertFalse(aNeg.run("1_ 5"))
        assertFalse(aNeg.run("a-\t5"))

        val rInterval = RegExp("<05-12>-<0-200>")
        val aInterval = CharacterRunAutomaton(Operations.determinize(rInterval.toAutomaton()))
        assertTrue(aInterval.run("05-007"))
        assertTrue(aInterval.run("12-200"))
        assertFalse(aInterval.run("5-1"))
        assertFalse(aInterval.run("13-1"))

        val rNamed = RegExp("<foo>-<bar>")
        assertEquals(setOf("foo", "bar"), rNamed.getIdentifiers())
        val map = mapOf(
            "foo" to Automata.makeString("abc"),
            "bar" to Automata.makeDecimalInterval(1, 3, 1),
        )
        val aNamed = CharacterRunAutomaton(Operations.determinize(rNamed.toAutomaton(map)))
        assertTrue(aNamed.run("abc-2"))
        assertFalse(aNamed.run("abc-4"))

        val viaProvider = CharacterRunAutomaton(
            Operations.determinize(
                rNamed.toAutomaton(AutomatonProvider { name -> map[name] }),
            ),
        )
        assertTrue(viaProvider.run("abc-3"))

        val rCase = RegExp("sigma", RegExp.ALL, RegExp.CASE_INSENSITIVE)
        val aCase = CharacterRunAutomaton(Operations.determinize(rCase.toAutomaton()))
        assertTrue(aCase.run("SIGMA"))
        assertTrue(aCase.run("Sigma"))
        val rGreek = RegExp("\u03C3k\u00DF", RegExp.ALL, RegExp.CASE_INSENSITIVE)
        val aGreek = CharacterRunAutomaton(Operations.determinize(rGreek.toAutomaton()))
        assertTrue(aGreek.run("\u03A3\u212A\u1E9E")) // Σ + KELVIN SIGN + CAPITAL SHARP S
        assertTrue(aGreek.run("\u03C2K\u00DF")) // final sigma + K + ß

        val rCaseRange = RegExp("[a-c]+", RegExp.ALL, RegExp.CASE_INSENSITIVE or RegExp.CASE_INSENSITIVE_RANGE)
        val aCaseRange = CharacterRunAutomaton(Operations.determinize(rCaseRange.toAutomaton()))
        assertTrue(aCaseRange.run("AbC"))
        assertFalse(aCaseRange.run("aD"))

        val rInter = RegExp("[a-z]+&.*x.*", RegExp.INTERSECTION or RegExp.ANYSTRING)
        val aInter = CharacterRunAutomaton(Operations.determinize(rInter.toAutomaton()))
        assertTrue(aInter.run("axb"))
        assertFalse(aInter.run("abc"))

        assertEquals("(\"ab\"|\"cd\")", RegExp("ab|cd").toString())
        assertTrue(RegExp("ab").toStringTree().contains("REGEXP_STRING"))

        assertFailsWith<IllegalArgumentException> { RegExp("abc", RegExp.ALL, 0x0100) }
        assertFailsWith<IllegalArgumentException> { RegExp("[a-z") }
        assertFailsWith<IllegalArgumentException> { RegExp("a{3,1}") }
    }

    @Test
    fun nfaRunAutomatonAndCompiledAutomaton() {
        val nfa = UTF32ToUTF8().convert(RegExp("(cat|car|dog)[0-9]+").toAutomaton())
        val nfaRunner = NFARunAutomaton(nfa, 256)
        assertTrue(nfaRunner.run("cat12".encodeToByteArray()))
        assertTrue(nfaRunner.run("dog0".encodeToByteArray()))
        assertFalse(nfaRunner.run("cat".encodeToByteArray()))
        assertTrue(nfaRunner.initTransition(0, Transition()) > 0)
        val t = Transition()
        nfaRunner.getTransition(0, 0, t)
        assertTrue(t.dest >= 0)

        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.NONE, CompiledAutomaton(Automata.makeEmpty()).type)
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.ALL, CompiledAutomaton(Automata.makeAnyString()).type)

        val single = CompiledAutomaton(Automata.makeString("hello"))
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.SINGLE, single.type)
        assertContentEquals("hello".encodeToByteArray(), single.term)

        val prefixDfa = Automata.makeBinaryInterval(
            "abc".encodeToByteArray(),
            minInclusive = true,
            max = "abd".encodeToByteArray(),
            maxInclusive = false,
        )
        val compiledPrefix = CompiledAutomaton(prefixDfa, finite = false, simplify = true, isBinary = true)
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.NORMAL, compiledPrefix.type)
        assertTrue(compiledPrefix.sinkState >= 0)
        assertTrue(compiledPrefix.sharesAutomaton(compiledPrefix.automaton!!))
        assertTrue(compiledPrefix.getByteRunnable()!!.run("abczzz".encodeToByteArray()))
        assertFalse(compiledPrefix.getByteRunnable()!!.run("abd".encodeToByteArray()))

        val finiteWords = Automata.makeStringUnion(
            listOf("apple", "apricot", "banana", "berry").map { it.encodeToByteArray() },
        )
        val compiledWords = CompiledAutomaton(finiteWords, finite = true, simplify = true, isBinary = false)
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.NORMAL, compiledWords.type)
        assertContentEquals("apple".encodeToByteArray(), compiledWords.floor("apple".encodeToByteArray()))
        assertContentEquals("apricot".encodeToByteArray(), compiledWords.floor("avocado".encodeToByteArray()))
        assertContentEquals("berry".encodeToByteArray(), compiledWords.floor("zebra".encodeToByteArray()))
        assertNull(compiledWords.floor("aardvark".encodeToByteArray()))
    }
}
