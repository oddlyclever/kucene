package com.oddlyclever.kucene.store.automaton

import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.automaton.Automata as LuceneAutomata
import org.apache.lucene.util.automaton.Automaton as LuceneAutomaton
import org.apache.lucene.util.automaton.ByteRunAutomaton as LuceneByteRunAutomaton
import org.apache.lucene.util.automaton.CharacterRunAutomaton as LuceneCharacterRunAutomaton
import org.apache.lucene.util.automaton.FiniteStringsIterator as LuceneFiniteStringsIterator
import org.apache.lucene.util.automaton.LimitedFiniteStringsIterator as LuceneLimitedFiniteStringsIterator
import org.apache.lucene.util.automaton.Operations as LuceneOperations
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneAutomatonParityTest {

    private fun sampleStrings(): List<String> = listOf(
        "",
        "a",
        "ab",
        "abc",
        "abcd",
        "cba",
        "bar",
        "baz",
        "foo",
        "0",
        "00",
        "05",
        "012",
        "123",
        "345",
        "999",
        "hello",
        "\u007F",
        "\u0080",
        "\u00C2",
        "\u07FF",
        "\u0800",
        "\u4E2D",
        "\uFFFF",
        "\uD83D\uDE00",
        "a\uD83D\uDE00z",
    )

    private fun assertCodepointLanguageParity(kAutomaton: Automaton, lAutomaton: LuceneAutomaton, label: String) {
        val kDet = Operations.determinize(kAutomaton)
        val lDet = LuceneOperations.determinize(lAutomaton, LuceneOperations.DEFAULT_DETERMINIZE_WORK_LIMIT)
        assertEquals(Operations.isEmpty(kDet), LuceneOperations.isEmpty(lDet), "$label isEmpty")
        assertEquals(Operations.isTotal(kDet), LuceneOperations.isTotal(lDet), "$label isTotal")

        val kChar = CharacterRunAutomaton(kDet)
        val lChar = LuceneCharacterRunAutomaton(lDet)
        val kByte = ByteRunAutomaton(kDet)
        val lByte = LuceneByteRunAutomaton(lDet)

        for (s in sampleStrings()) {
            val expected = lChar.run(s)
            assertEquals(expected, kChar.run(s), "$label charRun($s)")
            assertEquals(expected, Operations.run(kDet, s), "$label Operations.run($s)")
            val utf8 = s.encodeToByteArray()
            assertEquals(lByte.run(utf8, 0, utf8.size), kByte.run(utf8), "$label byteRun($s)")
        }
    }

    private fun assertBinaryLanguageParity(
        kAutomaton: Automaton,
        lAutomaton: LuceneAutomaton,
        samples: List<ByteArray>,
        label: String,
    ) {
        val kDet = Operations.determinize(kAutomaton)
        val lDet = LuceneOperations.determinize(lAutomaton, LuceneOperations.DEFAULT_DETERMINIZE_WORK_LIMIT)
        assertEquals(Operations.isTotal(kDet, 0, 255), LuceneOperations.isTotal(lDet, 0, 255), "$label isTotal(0..255)")
        val kByte = ByteRunAutomaton(kDet, isBinary = true)
        val lByte = LuceneByteRunAutomaton(lDet, true)
        for (b in samples) {
            assertEquals(lByte.run(b, 0, b.size), kByte.run(b), "$label byte=${b.contentToString()}")
        }
    }

    @Test
    fun factoriesAndUtf32ToUtf8Parity() {
        assertCodepointLanguageParity(Automata.makeEmpty(), LuceneAutomata.makeEmpty(), "empty")
        assertCodepointLanguageParity(Automata.makeEmptyString(), LuceneAutomata.makeEmptyString(), "emptyString")
        assertCodepointLanguageParity(Automata.makeAnyChar(), LuceneAutomata.makeAnyChar(), "anyChar")
        assertCodepointLanguageParity(Automata.makeAnyString(), LuceneAutomata.makeAnyString(), "anyString")
        assertCodepointLanguageParity(Automata.makeString("a\uD83D\uDE00z"), LuceneAutomata.makeString("a\uD83D\uDE00z"), "emoji")
        assertCodepointLanguageParity(Automata.makeDecimalInterval(12, 345, 3), LuceneAutomata.makeDecimalInterval(12, 345, 3), "decFixed")
        assertCodepointLanguageParity(Automata.makeDecimalInterval(5, 12, 0), LuceneAutomata.makeDecimalInterval(5, 12, 0), "decVar")

        for ((lo, hi) in listOf(0x00 to 0x10FFFF, 0x70 to 0x900, 0x80 to 0x20000, 0xE000 to 0x10050, 0x00C2 to 0xE0A0)) {
            assertCodepointLanguageParity(
                Automata.makeCharRange(lo, hi),
                LuceneAutomata.makeCharRange(lo, hi),
                "range[$lo..$hi]",
            )
        }

        val sortedWords = listOf("a", "ab", "abc", "b\u4E2D", "z\uD83D\uDE00")
            .sortedBy { it }
            .distinct()
        val utf8Bytes = sortedWords.map { it.encodeToByteArray() }.sortedWith { x, y ->
            compareUnsignedBytes(x, b = y)
        }
        assertCodepointLanguageParity(
            Automata.makeStringUnion(utf8Bytes),
            LuceneAutomata.makeStringUnion(utf8Bytes.map { BytesRef(it) }),
            "stringUnion",
        )
        assertBinaryLanguageParity(
            Automata.makeBinaryStringUnion(utf8Bytes),
            LuceneAutomata.makeBinaryStringUnion(utf8Bytes.map { BytesRef(it) }),
            utf8Bytes + listOf(ByteArray(0), byteArrayOf(1, 2)),
            "binaryStringUnion",
        )
    }

    @Test
    fun binaryIntervalsParity() {
        val rng = Random(20261207)
        val samples = buildList {
            add(ByteArray(0))
            add(byteArrayOf(0))
            add(byteArrayOf(0xFF.toByte()))
            add(byteArrayOf(1, 2))
            add(byteArrayOf(1, 2, 0))
            add(byteArrayOf(1, 2, 0, 0))
            add(byteArrayOf(1, 2, 0, 1))
            repeat(60) {
                add(ByteArray(rng.nextInt(1, 6)) { rng.nextInt(0, 256).toByte() })
            }
        }
        val bounds = listOf(
            null,
            ByteArray(0),
            byteArrayOf(1, 2),
            byteArrayOf(1, 2, 0, 0),
            byteArrayOf(1, 5),
            byteArrayOf(0x7F),
            byteArrayOf(0x80.toByte(), 0x10),
        )
        for (min in bounds) {
            for (max in bounds) {
                for (minInc in listOf(true, false)) {
                    if (min == null && !minInc) continue
                    for (maxInc in listOf(true, false)) {
                        if (max == null && !maxInc) continue
                        val k = Automata.makeBinaryInterval(min, minInc, max, maxInc)
                        val l = LuceneAutomata.makeBinaryInterval(
                            min?.let { BytesRef(it) },
                            minInc,
                            max?.let { BytesRef(it) },
                            maxInc,
                        )
                        assertBinaryLanguageParity(
                            k,
                            l,
                            samples,
                            "binInterval(${min?.contentToString()}, $minInc, ${max?.contentToString()}, $maxInc)",
                        )
                    }
                }
            }
        }
    }

    @Test
    fun operationsAndFiniteStringsParity() {
        val kA = Automata.makeString("abc")
        val kB = Automata.makeString("ab\uD83D\uDE00")
        val kC = Automata.makeCharRange('a'.code, 'd'.code)
        val lA = LuceneAutomata.makeString("abc")
        val lB = LuceneAutomata.makeString("ab\uD83D\uDE00")
        val lC = LuceneAutomata.makeCharRange('a'.code, 'd'.code)

        assertCodepointLanguageParity(Operations.concatenate(kA, kC), LuceneOperations.concatenate(listOf(lA, lC)), "concat")
        assertCodepointLanguageParity(Operations.optional(kA), LuceneOperations.optional(lA), "optional")
        assertCodepointLanguageParity(Operations.repeat(kA), LuceneOperations.repeat(lA), "repeat*")
        assertCodepointLanguageParity(Operations.repeat(kA, 2), LuceneOperations.repeat(lA, 2), "repeat2+")
        assertCodepointLanguageParity(Operations.repeat(kA, 1, 2), LuceneOperations.repeat(lA, 1, 2), "repeat1..2")
        assertCodepointLanguageParity(Operations.union(kA, kB), LuceneOperations.union(listOf(lA, lB)), "union")
        assertCodepointLanguageParity(Operations.intersection(Operations.union(kA, kC), kC), LuceneOperations.intersection(LuceneOperations.union(listOf(lA, lC)), lC), "intersection")
        @Suppress("DEPRECATION")
        assertCodepointLanguageParity(Operations.complement(kA, 10000), LuceneOperations.complement(lA, 10000), "complement")
        @Suppress("DEPRECATION")
        assertCodepointLanguageParity(Operations.minus(kC, Automata.makeChar('b'.code), 10000), LuceneOperations.minus(lC, LuceneAutomata.makeChar('b'.code), 10000), "minus")
        assertCodepointLanguageParity(Operations.reverse(kA), LuceneOperations.reverse(lA), "reverse")

        val kUnion = Operations.determinize(Operations.union(listOf(kA, kB, Automata.makeString("ab"))))
        val lUnion = LuceneOperations.determinize(LuceneOperations.union(listOf(lA, lB, LuceneAutomata.makeString("ab"))), 10000)

        assertEquals(LuceneOperations.getCommonPrefix(lUnion), Operations.getCommonPrefix(kUnion), "commonPrefix")
        assertContentEquals(LuceneOperations.getSingleton(lA)?.let { IntArray(it.length) { i -> it.ints[it.offset + i] } }, Operations.getSingleton(kA), "singleton")

        val kStrings = mutableSetOf<List<Int>>()
        val kIter = FiniteStringsIterator(kUnion)
        while (true) {
            val s = kIter.next() ?: break
            kStrings.add(s.toList())
        }
        val lStrings = mutableSetOf<List<Int>>()
        val lIter = LuceneFiniteStringsIterator(lUnion)
        while (true) {
            val s = lIter.next() ?: break
            lStrings.add(List(s.length) { i -> s.ints[s.offset + i] })
        }
        assertEquals(lStrings, kStrings, "FiniteStringsIterator set")

        val kLim = LimitedFiniteStringsIterator(kUnion, 2)
        val lLim = LuceneLimitedFiniteStringsIterator(lUnion, 2)
        var kc = 0
        var lc = 0
        while (kLim.next() != null) kc++
        while (lLim.next() != null) lc++
        assertEquals(lLim.size(), kLim.size())
        assertEquals(lc, kc)
    }
}
