package com.oddlyclever.kucene.store.automaton

import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.BytesRefBuilder
import org.apache.lucene.util.automaton.Automata as LuceneAutomata
import org.apache.lucene.util.automaton.Automaton as LuceneAutomaton
import org.apache.lucene.util.automaton.CharacterRunAutomaton as LuceneCharacterRunAutomaton
import org.apache.lucene.util.automaton.CompiledAutomaton as LuceneCompiledAutomaton
import org.apache.lucene.util.automaton.LevenshteinAutomata as LuceneLevenshteinAutomata
import org.apache.lucene.util.automaton.NFARunAutomaton as LuceneNFARunAutomaton
import org.apache.lucene.util.automaton.Operations as LuceneOperations
import org.apache.lucene.util.automaton.RegExp as LuceneRegExp
import org.apache.lucene.util.automaton.Transition as LuceneTransition
import org.apache.lucene.util.automaton.UTF32ToUTF8 as LuceneUTF32ToUTF8
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneAutomatonAdvancedParityTest {

    @Test
    fun levenshteinParity() {
        val candidates = listOf(
            "",
            "a",
            "ab",
            "ba",
            "abc",
            "kitten",
            "sitten",
            "kitetn",
            "kittne",
            "iktten",
            "kittens",
            "sitting",
            "k",
            "kittenxx",
            "pre_kitten",
            "pre_kitetn",
            "pre_sittin",
            "pro_kitten",
            "\uD83D\uDE00ab",
            "\uD83D\uDE00ac",
            "\uD83D\uDE00ba",
            "pre_\uD83D\uDE00ab",
        )
        for (word in listOf("", "a", "kitten", "\uD83D\uDE00ab")) {
            for (transpositions in listOf(false, true)) {
                val kLev = LevenshteinAutomata(word, transpositions)
                val lLev = LuceneLevenshteinAutomata(word, transpositions)
                for (dist in 0..2) {
                    for (prefix in listOf("", "pre_")) {
                        val kRun = CharacterRunAutomaton(kLev.toAutomaton(dist, prefix)!!)
                        val lRun = LuceneCharacterRunAutomaton(lLev.toAutomaton(dist, prefix))
                        for (probe in candidates) {
                            assertEquals(
                                lRun.run(probe),
                                kRun.run(probe),
                                "Lev(word=$word, t=$transpositions, d=$dist, prefix=$prefix, probe=$probe)",
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun regExpParity() {
        val patterns = listOf(
            "" to (RegExp.ALL to 0),
            "abc" to (RegExp.ALL to 0),
            "ab|cd+" to (RegExp.ALL to 0),
            "(foo|bar)?baz{1,2}" to (RegExp.ALL to 0),
            "[a-cx-z]+\\d*" to (RegExp.ALL to 0),
            "[^0-9]\\w\\s\\S\\W\\D" to (RegExp.ALL to 0),
            "<05-12>" to (RegExp.INTERVAL to 0),
            "<5-12>" to (RegExp.INTERVAL to 0),
            "[a-z]+&.*x.*" to (RegExp.INTERSECTION or RegExp.ANYSTRING to 0),
            "\"a.b*\"@" to (RegExp.ANYSTRING to 0),
            "#" to (RegExp.EMPTY to 0),
            "<custom>+" to (RegExp.AUTOMATON to 0),
            "Sigma\u00DFk" to (RegExp.ALL to RegExp.CASE_INSENSITIVE),
            "[a-c\u03B8]+" to (RegExp.ALL to (RegExp.CASE_INSENSITIVE or RegExp.CASE_INSENSITIVE_RANGE)),
        )
        val probes = listOf(
            "", "abc", "ab", "cd", "cddd", "baz", "foobaz", "barbazbaz", "ax9", "b_ 9!",
            "05", "5", "12", "012", "13", "axb", "bbb", "a.b*xyz", "xy", "xyz",
            "SIGMA\u1E9E\u212A", "sigma\u00DFK", "A\u03D1b\u03F4C",
        )
        val kNamed = mapOf("custom" to Automata.makeString("xy"))
        val lNamed = mapOf("custom" to LuceneAutomata.makeString("xy"))

        for ((pattern, flagsPair) in patterns) {
            val (syntaxFlags, matchFlags) = flagsPair
            val kReg = RegExp(pattern, syntaxFlags, matchFlags)
            val lReg = LuceneRegExp(pattern, syntaxFlags, matchFlags)
            assertEquals(lReg.toString(), kReg.toString(), "toString for $pattern")
            assertEquals(lReg.identifiers, kReg.getIdentifiers(), "identifiers for $pattern")

            val kDfa = Operations.determinize(kReg.toAutomaton(kNamed))
            val lDfa = LuceneOperations.determinize(lReg.toAutomaton(lNamed), LuceneOperations.DEFAULT_DETERMINIZE_WORK_LIMIT)
            val kRun = CharacterRunAutomaton(kDfa)
            val lRun = LuceneCharacterRunAutomaton(lDfa)
            for (probe in probes) {
                assertEquals(lRun.run(probe), kRun.run(probe), "pattern=$pattern probe=$probe")
            }
        }
    }

    @Test
    fun nfaRunAutomatonAndCompiledAutomatonParity() {
        val pattern = "(ab|ac|ad)*[0-9]{1,2}suffix"
        val kNfaUtf8 = UTF32ToUTF8().convert(RegExp(pattern).toAutomaton())
        val lNfaUtf8 = LuceneUTF32ToUTF8().convert(LuceneRegExp(pattern).toAutomaton())
        val kNfaRun = NFARunAutomaton(kNfaUtf8, 256)
        val lNfaRun = LuceneNFARunAutomaton(lNfaUtf8, 256)

        val probes = listOf("", "ab", "0suffix", "ab9suffix", "abacad12suffix", "abacad123suffix", "ax0suffix")
        for (p in probes) {
            val bytes = p.encodeToByteArray()
            assertEquals(lNfaRun.run(bytes, 0, bytes.size), kNfaRun.run(bytes), "NFARunAutomaton($p)")
        }

        val kt = Transition()
        val lt = LuceneTransition()
        assertEquals(lNfaRun.initTransition(0, lt), kNfaRun.initTransition(0, kt))
        val numTrans = kNfaRun.getNumTransitions(0)
        for (i in 0 until numTrans) {
            kNfaRun.getNextTransition(kt)
            lNfaRun.getNextTransition(lt)
            assertEquals(lt.min, kt.min)
            assertEquals(lt.max, kt.max)
            assertEquals(lt.dest, kt.dest)
        }

        val kCompiled = CompiledAutomaton(RegExp(pattern).toAutomaton())
        val lCompiled = LuceneCompiledAutomaton(LuceneRegExp(pattern).toAutomaton())
        assertEquals(lCompiled.type.name, kCompiled.type.name)
        assertContentEquals(lCompiled.commonSuffixRef?.let {
            ByteArray(it.length) { i -> it.bytes[it.offset + i] }
        }, kCompiled.commonSuffixBytes)
        assertEquals(lCompiled.sinkState, kCompiled.sinkState)
        for (p in probes) {
            val bytes = p.encodeToByteArray()
            assertEquals(
                lCompiled.byteRunnable.run(bytes, 0, bytes.size),
                kCompiled.getByteRunnable()!!.run(bytes),
                "CompiledAutomaton.run($p)",
            )
        }

        val words = listOf("apple", "apricot", "banana", "band", "cat\uD83D\uDE00").map { it.encodeToByteArray() }
        val kWordsCompiled = CompiledAutomaton(Automata.makeStringUnion(words), finite = true, simplify = true, isBinary = false)
        val lWordsCompiled = LuceneCompiledAutomaton(LuceneAutomata.makeStringUnion(words.map { BytesRef(it) }), true, true, false)
        val scratch = BytesRefBuilder()
        val floorProbes = listOf(
            "", "a", "ap", "apple", "applez", "apricot", "avocado", "band", "cat", "cat\uD83D\uDE00", "z",
        )
        for (fp in floorProbes) {
            val fb = fp.encodeToByteArray()
            val kFloor = kWordsCompiled.floor(fb)
            val lFloor = lWordsCompiled.floor(BytesRef(fb), scratch)?.let {
                ByteArray(it.length) { i -> it.bytes[it.offset + i] }
            }
            assertContentEquals(lFloor, kFloor, "floor($fp)")
        }
    }
}
