package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.stempel.Diff
import com.oddlyclever.kucene.analysis.stempel.Gener
import com.oddlyclever.kucene.analysis.stempel.Lift
import com.oddlyclever.kucene.analysis.stempel.MultiTrie
import com.oddlyclever.kucene.analysis.stempel.MultiTrie2
import com.oddlyclever.kucene.analysis.stempel.Optimizer
import com.oddlyclever.kucene.analysis.stempel.Optimizer2
import com.oddlyclever.kucene.analysis.stempel.Reduce
import com.oddlyclever.kucene.analysis.stempel.Row
import com.oddlyclever.kucene.analysis.stempel.Trie
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PolishStempelParityGapClosureTest {

    @Test
    fun polishAndUkrainianDefaultStopSetsWork() {
        assertEquals(PolishStopWords, PolishAnalyzer.getDefaultStopSet())
        assertTrue("nie" in PolishAnalyzer.getDefaultStopSet())

        assertEquals(UkrainianStopWords, UkrainianMorfologikAnalyzer.getDefaultStopwords())
        assertTrue("та" in UkrainianMorfologikAnalyzer.getDefaultStopwords())
    }

    @Test
    fun stempelRowTrieMultiTriePrintAndStoreWorkViaAliases() {
        val diff = Diff()
        val patch = diff.exec("running", "run")
        val rebuilt = StringBuilder("running")
        Diff.apply(rebuilt, patch)
        assertEquals("run", rebuilt.toString())

        val row = Row().apply {
            setCmd('a', 0)
            setRef('b', 2)
        }
        val printedRow = row.printToString()
        assertTrue(printedRow.contains("[a:ref(-1)cmd(0)cnt(1)skp(0)]"))
        assertTrue(printedRow.contains("[b:ref(2)cmd(-1)cnt(0)skp(0)]"))
        assertTrue(printedRow.endsWith("\n"))
        assertTrue(row.store().isNotEmpty())

        val trie = Trie(true).apply {
            add("alpha", "--")
            add("alpine", "-1a")
        }
        assertTrue(trie.getCells() > 0)
        assertEquals(trie.toBytes().toList(), trie.store().toList())
        val trieInfo = trie.printInfoToString("trie: ")
        assertTrue(trieInfo.startsWith("trie: nds "))
        assertTrue(trieInfo.endsWith("\n"))

        val reduced = trie.reduce(Reduce())
            .reduce(Optimizer())
            .reduce(Optimizer2())
            .reduce(Lift(true))
            .reduce(Gener())
        assertContentEquals(trie.getAll("alpha"), reduced.getAll("alpha"))

        val validCmd = diff.exec("testing", "test")
        val multi = MultiTrie(true).apply {
            add("testing", validCmd)
        }
        val multi2 = MultiTrie2(true).apply {
            add("testing", validCmd)
        }
        val multiInfo = multi.printInfoToString("m: ")
        assertTrue(multiInfo.contains("m: [1] nds "))
        assertTrue(multi.store().isNotEmpty())
        assertTrue(multi2.store().isNotEmpty())
        assertEquals(validCmd, multi.getLastOnPath("testing").toString())
        assertEquals(validCmd, multi2.getFully("testing").toString())
    }
}
