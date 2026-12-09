package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class GroupingMonitorExpressionsJoinCompletionTest {

    @Test
    fun collectedSearchGroupMergesLikeSearchGroup() {
        val g1 = CollectedSearchGroup("alpha", listOf(1.0), topDoc = 3, comparatorSlot = 0)
        val g2 = CollectedSearchGroup("beta", listOf(5.0), topDoc = 7, comparatorSlot = 1)
        assertEquals(3, g1.topDoc)
        assertEquals(0, g1.comparatorSlot)
        assertEquals("alpha", g1.groupValue)

        val merged = SearchGroup.merge(
            shards = listOf(listOf<SearchGroup<String>>(g1), listOf<SearchGroup<String>>(g2)),
            offset = 0,
            topN = 2,
            groupSort = Sort.RELEVANCE,
        )
        assertEquals(2, merged.size)
        assertEquals(setOf("alpha", "beta"), merged.mapNotNull { it.groupValue }.toSet())
    }

    @Test
    fun expressionMathAndVariableContextParseWork() {
        val expr = JavascriptCompiler.compile("haversin(lat1, lon1, lat2, lon2)")
        val expected = ExpressionMath.haversinKilometers(45.5, -73.5, 43.65, -79.38)
        assertEquals(expected, expr.evaluate(doubleArrayOf(45.5, -73.5, 43.65, -79.38)), 1e-12)
        assertEquals(SloppyMath.haversinMeters(SloppyMath.haversinSortKey(0.0, 179.0, 0.0, -179.0)) / 1000.0,
            ExpressionMath.haversinKilometers(0.0, 179.0, 0.0, -179.0), 1e-12)

        val parsed = VariableContext.parse("doc.scores['key\\'1'][2].count()")
        assertEquals(5, parsed.size)
        assertEquals(VariableContext.Type.MEMBER to "doc", parsed[0].type to parsed[0].text)
        assertEquals(VariableContext.Type.MEMBER to "scores", parsed[1].type to parsed[1].text)
        assertEquals(VariableContext.Type.STR_INDEX to "key'1", parsed[2].type to parsed[2].text)
        assertEquals(VariableContext.Type.INT_INDEX to 2, parsed[3].type to parsed[3].integer)
        assertEquals(VariableContext.Type.METHOD to "count", parsed[4].type to parsed[4].text)
    }

    @Test
    fun concurrentQueryLoaderLoadsBatchesAndClosesMonitorCleanly() {
        val monitor = Monitor()
        var dispatchCalls = 0
        val loader = ConcurrentQueryLoader(monitor, batchSize = 2) { tasks ->
            dispatchCalls++
            tasks.forEach { it() }
        }
        loader.use {
            it.add(MonitorQuery("q1", TermQuery("body", "alpha")))
            it.add(MonitorQuery("q2", TermQuery("body", "beta")))
            it.addAll(
                listOf(
                    MonitorQuery("q3", TermQuery("body", "gamma")),
                    MonitorQuery("q4", PhraseQuery("body", listOf("quick", "fox"))),
                ),
            )
        }
        assertTrue(dispatchCalls >= 2)
        assertFailsWith<IllegalStateException> {
            loader.add(MonitorQuery("q5", TermQuery("body", "late")))
        }

        val matches = monitor.match(
            Document(listOf(TextField("body", "alpha quick fox"))),
            QueryMatch.SIMPLE_MATCHER,
        )
        assertEquals(setOf("q1", "q4"), matches.matches.map { it.queryId }.toSet())
        monitor.close()
    }

    @Test
    fun seekingTermSetTermsEnumEnumeratesSortedTargetSubset() {
        val idx = InMemoryIndex().apply {
            addDocument(Document(listOf(TextField("t", "alpha beta delta gamma café 日本語 zebra"))))
            addDocument(Document(listOf(TextField("t", "beta gamma epsilon"))))
        }
        idx.asReader().leaves().single().reader.use { leaf ->
            val terms = leaf.terms("t")!!
            val emptyEnum = SeekingTermSetTermsEnum(terms.iterator(), emptyList())
            assertEquals(null, emptyEnum.next())

            val subset = SeekingTermSetTermsEnum(
                terms.iterator(),
                listOf("zebra", "missing_before", "gamma", "beta", "gamma", "日本語", "alpha_miss"),
            )
            val found = ArrayList<Pair<String, Int>>()
            while (true) {
                val t = subset.next() ?: break
                found.add(t to subset.docFreq())
            }
            assertEquals(
                listOf("beta" to 2, "gamma" to 2, "zebra" to 1, "日本語" to 1),
                found,
            )
            assertFailsWith<UnsupportedOperationException> { subset.seekExact("gamma") }
            assertFailsWith<UnsupportedOperationException> { subset.seekCeil("gamma") }
        }
    }
}
