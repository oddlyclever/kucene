package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class QueryProfilerTest {
    private fun buildSampleIndex(): InMemoryIndex {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                TextField("body", "quick brown fox jumps over lazy dog"),
                SortedDocValuesField("sort_id", "a"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                TextField("body", "quick red fox sprints fast"),
                SortedDocValuesField("sort_id", "b"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                TextField("body", "slow green turtle walks by"),
                SortedDocValuesField("sort_id", "c"),
            ),
        )
        return index
    }

    @Test
    fun profilerMatchesIndexSearcherAndBuildsQueryTree() {
        val index = buildSampleIndex()
        val reader = index.asReader()
        val unprofiled = IndexSearcher(reader)
        val profiler = QueryProfilerIndexSearcher(reader)

        val query = BooleanQuery(
            clauses = listOf(
                BooleanClause(BoostQuery(TermQuery("body", "quick"), 2.0f), Occur.Must),
                BooleanClause(TermQuery("body", "fox"), Occur.Should),
                BooleanClause(TermQuery("body", "lazy"), Occur.MustNot),
            ),
        )

        val expected = unprofiled.search(query, topN = 10)
        val actual = profiler.search(query, topN = 10)
        assertEquals(expected.totalHits, actual.totalHits)
        assertEquals(expected.scoreDocs.size, actual.scoreDocs.size)
        for (i in expected.scoreDocs.indices) {
            assertEquals(expected.scoreDocs[i].docId, actual.scoreDocs[i].docId)
            assertEquals(expected.scoreDocs[i].score.toDouble(), actual.scoreDocs[i].score.toDouble(), 1e-6)
        }

        assertTrue(profiler.rewriteTime >= 0L)
        val roots = profiler.getProfileResult()
        assertEquals(1, roots.size)

        val root = roots[0]
        assertEquals("BooleanQuery", root.queryName)
        assertTrue(root.startTime >= 0L)
        assertTrue(root.totalTime >= 0L)
        assertEquals(1L, root.timeBreakdown["create_weight_count"])
        assertEquals(1, root.aggregatedQueryLeafBreakdowns.size)

        val leafMap = root.aggregatedQueryLeafBreakdowns[0].timeBreakdown
        for (timingType in QueryProfilerTimingType.entries) {
            if (timingType.isLeafLevel) {
                assertTrue(leafMap.containsKey(timingType.toString()), "Missing key $timingType")
                assertTrue(leafMap.containsKey("${timingType}_count"), "Missing count for $timingType")
            }
        }
        assertEquals(1L, leafMap["build_scorer_count"])
        assertEquals(actual.totalHits.toLong(), leafMap["score_count"])

        assertEquals(3, root.profiledChildren.size)
        assertEquals("BoostQuery", root.profiledChildren[0].queryName)
        assertTrue(root.profiledChildren[0].profiledChildren.isEmpty())
        assertEquals("TermQuery", root.profiledChildren[1].queryName)
        assertEquals("TermQuery", root.profiledChildren[2].queryName)

        val collectorResults = profiler.getCollectorProfileResults()
        assertEquals(1, collectorResults.size)
        assertEquals("TopScoreDocCollector", collectorResults[0].name)
        assertEquals("search_top_hits", collectorResults[0].reason)
        assertTrue(collectorResults[0].time >= 0L)
    }

    @Test
    fun profilerSupportsSortedSearchSearchAfterExplainResetAndChildCollectors() {
        val index = buildSampleIndex()
        val reader = index.asReader()
        val profiler = QueryProfilerIndexSearcher(reader)

        val q = ConstantScoreQuery(
            DisjunctionMaxQuery(
                disjuncts = listOf(TermQuery("body", "quick"), TermQuery("body", "slow")),
                tieBreakerMultiplier = 0.2f,
            ),
        )
        val sort = Sort(listOf(SortField.StringField("sort_id", reverse = true)))
        val sortedHits = profiler.search(q, topN = 2, sort = sort)
        assertEquals(3, sortedHits.totalHits)
        assertEquals(listOf("d2", "d1"), sortedHits.scoreDocs.map { profiler.storedDocument(it.docId).get("id") })

        val nextPage = profiler.searchAfter(sortedHits.scoreDocs.last(), q, topN = 2, sort = sort)
        assertEquals(listOf("d0"), nextPage.scoreDocs.map { profiler.storedDocument(it.docId).get("id") })

        val scoreHits = profiler.search(TermQuery("body", "fox"), topN = 1)
        val afterScore = profiler.searchAfter(scoreHits.scoreDocs[0], TermQuery("body", "fox"), topN = 5)
        assertEquals(1, afterScore.scoreDocs.size)
        assertTrue(profiler.explain(TermQuery("body", "fox"), scoreHits.scoreDocs[0].docId).value > 0.0)

        assertEquals(4, profiler.getProfileResult().size)
        assertEquals(4, profiler.getCollectorProfileResults().size)
        profiler.reset()
        assertEquals(0L, profiler.rewriteTime)
        assertTrue(profiler.getProfileResult().isEmpty())
        assertTrue(profiler.getCollectorProfileResults().isEmpty())

        val child = ProfilerCollector("ChildCollector", "filter")
        val parent = ProfilerCollector("ParentCollector", "outer", listOf(child))
        val value = parent.profile {
            child.profile { 42 }
        }
        assertEquals(42, value)
        val collectorTree = parent.getProfileResult()
        assertEquals("ParentCollector", collectorTree.name)
        assertEquals("filter", collectorTree.profiledChildren[0].reason)
        assertTrue(collectorTree.time >= collectorTree.profiledChildren[0].time)
    }
}
