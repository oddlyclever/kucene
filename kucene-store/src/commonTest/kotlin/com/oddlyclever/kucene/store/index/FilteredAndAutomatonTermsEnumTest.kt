package com.oddlyclever.kucene.store.index

import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.LevenshteinAutomata
import com.oddlyclever.kucene.store.automaton.RegExp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class FilteredAndAutomatonTermsEnumTest {

    private fun memoryTerms(rawTerms: List<String>): Terms {
        val sorted = rawTerms.distinct().sortedWith { a, b ->
            val ab = a.encodeToByteArray()
            val bb = b.encodeToByteArray()
            val min = minOf(ab.size, bb.size)
            for (i in 0 until min) {
                val ai = ab[i].toInt() and 0xFF
                val bi = bb[i].toInt() and 0xFF
                if (ai != bi) return@sortedWith ai - bi
            }
            ab.size.compareTo(bb.size)
        }
        return object : Terms() {
            override fun size(): Long = sorted.size.toLong()
            override fun docCount(): Int = if (sorted.isEmpty()) 0 else 1
            override fun sumTotalTermFreq(): Long = sorted.size.toLong()
            override fun iterator(): TermsEnum = object : TermsEnum() {
                var pos = -1
                override fun next(): String? = if (pos + 1 < sorted.size) sorted[++pos] else null
                override fun seekCeil(term: String): SeekStatus {
                    val tb = term.encodeToByteArray()
                    for (i in sorted.indices) {
                        val sb = sorted[i].encodeToByteArray()
                        val min = minOf(tb.size, sb.size)
                        var cmp = 0
                        for (j in 0 until min) {
                            cmp = (sb[j].toInt() and 0xFF) - (tb[j].toInt() and 0xFF)
                            if (cmp != 0) break
                        }
                        if (cmp == 0) cmp = sb.size.compareTo(tb.size)
                        if (cmp == 0) {
                            pos = i
                            return SeekStatus.FOUND
                        }
                        if (cmp > 0) {
                            pos = i
                            return SeekStatus.NOT_FOUND
                        }
                    }
                    pos = sorted.size
                    return SeekStatus.END
                }
                override fun term(): String = sorted[pos]
                override fun docFreq(): Int = 1
                override fun totalTermFreq(): Long = 1L
                override fun postings(flags: Int): PostingsEnum =
                    throw UnsupportedOperationException("not needed")
            }
        }
    }

    private fun drain(te: TermsEnum): List<String> = buildList {
        while (true) {
            add(te.next() ?: break)
        }
    }

    @Test
    fun filteredAndSingleTermsEnumBehaviorWorks() {
        val terms = memoryTerms(listOf("alpha", "beta", "car", "cat", "dog", "zebra"))

        val single = SingleTermsEnum(terms.iterator(), "cat")
        assertEquals(listOf("cat"), drain(single))
        assertFailsWith<UnsupportedOperationException> { single.seekExact("cat") }
        assertFailsWith<UnsupportedOperationException> { single.seekCeil("cat") }

        val custom = object : FilteredTermsEnum(terms.iterator(), startWithSeek = true) {
            init {
                setInitialSeekTerm("b")
            }
            override fun accept(term: String): AcceptStatus = when {
                term.startsWith("d") -> AcceptStatus.END
                term.startsWith("c") -> AcceptStatus.YES
                else -> AcceptStatus.NO
            }
        }
        assertEquals(listOf("car", "cat"), drain(custom))
    }

    @Test
    fun automatonTermsEnumAndCompiledAutomatonGetTermsEnumHandlePatternsAndUnicode() {
        val vocab = listOf(
            "a", "ab", "abz", "ac", "axyyz", "azz", "b", "c",
            "café", "cafe", "car", "cat", "cats", "dog",
            "日本", "日本語", "🇯🇵",
        )
        val terms = memoryTerms(vocab)

        // NONE / ALL / SINGLE / NORMAL
        val none = CompiledAutomaton(Automata.makeEmpty())
        assertNull(none.getTermsEnum(terms).next())

        val all = CompiledAutomaton(Automata.makeAnyString())
        assertEquals(vocab.sortedWith { x, y ->
            val xb = x.encodeToByteArray()
            val yb = y.encodeToByteArray()
            val m = minOf(xb.size, yb.size)
            for (i in 0 until m) {
                val c = (xb[i].toInt() and 0xFF) - (yb[i].toInt() and 0xFF)
                if (c != 0) return@sortedWith c
            }
            xb.size.compareTo(yb.size)
        }, drain(all.getTermsEnum(terms)))

        val singleCa = CompiledAutomaton(Automata.makeString("cats"))
        assertEquals(listOf("cats"), drain(singleCa.getTermsEnum(terms)))

        // Finite alternation + Levenshtein
        val finiteCa = CompiledAutomaton(RegExp("cat|car|dog").toAutomaton(), finite = true, simplify = true)
        assertEquals(listOf("car", "cat", "dog"), drain(finiteCa.getTermsEnum(terms)))

        val levCa = CompiledAutomaton(LevenshteinAutomata("cat", true).toAutomaton(1)!!, finite = true, simplify = true)
        assertEquals(listOf("car", "cat", "cats"), drain(levCa.getTermsEnum(terms)))

        // Infinite DFA with loop + common suffix + Unicode
        val loopCa = CompiledAutomaton(RegExp("a.*z").toAutomaton())
        assertEquals(listOf("abz", "axyyz", "azz"), drain(AutomatonTermsEnum(terms.iterator(), loopCa)))

        val unicodeCa = CompiledAutomaton(RegExp("caf.*|日本.*").toAutomaton())
        assertEquals(listOf("cafe", "café", "日本", "日本語"), drain(unicodeCa.getTermsEnum(terms)))

        assertFailsWith<IllegalArgumentException> {
            AutomatonTermsEnum(terms.iterator(), singleCa)
        }
    }
}
