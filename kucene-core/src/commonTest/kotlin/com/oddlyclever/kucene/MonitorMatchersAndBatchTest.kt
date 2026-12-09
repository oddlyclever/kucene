package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MonitorMatchersAndBatchTest {

    private class WeightedMatch(
        queryId: String,
        val weight: Float,
    ) : QueryMatch(queryId)

    @Test
    fun collectingMatcherAndCopyMatchesWorkOnSingleAndMultiDocBatches() {
        val weightedFactory = MatcherFactory { searcher ->
            object : CollectingMatcher<WeightedMatch>(searcher, ScoreMode.COMPLETE) {
                override fun doMatch(queryId: String, doc: Int, scorer: Scorable): WeightedMatch? {
                    val s = scorer.score()
                    return if (s > 0.1f) WeightedMatch(queryId, s * 2f) else null
                }

                override fun resolve(match1: WeightedMatch, match2: WeightedMatch): WeightedMatch =
                    if (match1.weight >= match2.weight) match1 else match2
            }
        }
        val copyingFactory = MatcherFactory { searcher ->
            val inner = weightedFactory.createMatcher(searcher)
            object : CandidateMatcher<WeightedMatch>(searcher) {
                override fun matchQuery(
                    queryId: String,
                    matchQuery: Query,
                    metadata: Map<String, String>,
                ) {
                    inner.matchQuery(queryId, matchQuery, metadata)
                }

                override fun resolve(match1: WeightedMatch, match2: WeightedMatch): WeightedMatch =
                    inner.resolve(match1, match2)

                override fun doFinish() {
                    inner.finish(0L, 0)
                    copyMatches(inner)
                }
            }
        }

        Monitor(StandardAnalyzer).use { monitor ->
            monitor.register(
                MonitorQuery("q_alpha", TermQuery("body", "alpha")),
                MonitorQuery("q_phrase", PhraseQuery("body", listOf("quick", "fox"))),
            )
            val d0 = Document(listOf(TextField("body", "alpha quick fox")))
            val d1 = Document(listOf(TextField("body", "only beta")))
            val d2 = Document(listOf(TextField("body", "alpha alpha")))

            val direct = monitor.match(d0, d1, d2, factory = weightedFactory)
            val copied = monitor.match(d0, d1, d2, factory = copyingFactory)

            assertEquals(setOf("q_alpha", "q_phrase"), direct.getMatches(0).map { it.queryId }.toSet())
            assertEquals(0, direct.getMatchCount(1))
            assertEquals(setOf("q_alpha"), direct.getMatches(2).map { it.queryId }.toSet())
            for (docId in 0 until 3) {
                assertEquals(
                    direct.getMatches(docId).associate { it.queryId to it.weight },
                    copied.getMatches(docId).associate { it.queryId to it.weight },
                )
            }
        }
    }

    @Test
    fun partitionMatcherPartitionSplitsBalancedAndValidatesSlices() {
        assertFailsWith<IllegalArgumentException> {
            PartitionMatcher.partition(listOf(1, 2), 0)
        }
        val empty = PartitionMatcher.partition(emptyList<Int>(), 3)
        assertEquals(listOf(emptyList(), emptyList(), emptyList()), empty)

        val items = (0 until 10).toList()
        val p3 = PartitionMatcher.partition(items, 3)
        assertEquals(3, p3.size)
        assertEquals(items, p3.flatten())
        assertTrue(p3.all { it.size in 3..4 })

        val p7 = PartitionMatcher.partition(items, 7)
        assertEquals(7, p7.size)
        assertEquals(items, p7.flatten())
        assertTrue(p7.all { it.size in 1..2 })
    }

    @Test
    fun partitionMatcherAndParallelMatcherMatchBaselineAcrossMatchers() {
        val queries = listOf(
            MonitorQuery("q1", TermQuery("body", "lucene")),
            MonitorQuery("q2", PhraseQuery("body", listOf("quick", "fox"))),
            MonitorQuery(
                "q3",
                BooleanQuery.of(
                    BooleanClause(TermQuery("body", "search"), Occur.Should),
                    BooleanClause(TermQuery("body", "vector"), Occur.Should),
                ),
            ),
            MonitorQuery("q4", TermQuery("body", "kucene")),
            MonitorQuery("q5", RegexpQuery("body", "eng.*")),
        )
        val docs = listOf(
            Document(listOf(TextField("body", "quick fox runs lucene search engine", stored = true))),
            Document(listOf(TextField("body", "vector engine with kucene", stored = true))),
            Document(listOf(TextField("body", "unrelated text", stored = true))),
        )

        Monitor(StandardAnalyzer).use { monitor ->
            monitor.register(queries)

            var partitionDispatches = 0
            val partitionRunner: (List<() -> Unit>) -> Unit = { jobs ->
                partitionDispatches++
                jobs.asReversed().forEach { it() }
            }
            var parallelDispatches = 0
            val parallelRunner: (List<() -> Unit>) -> Unit = { jobs ->
                parallelDispatches++
                jobs.forEach { it() }
            }

            // SIMPLE_MATCHER
            val baseSimple = monitor.match(docs, QueryMatch.SIMPLE_MATCHER)
            val partSimple = monitor.match(
                docs,
                PartitionMatcher.factory(QueryMatch.SIMPLE_MATCHER, partitions = 3, runner = partitionRunner),
            )
            val parSimple = monitor.match(
                docs,
                ParallelMatcher.factory(QueryMatch.SIMPLE_MATCHER, threads = 3, runner = parallelRunner),
            )
            assertEquals(1, partitionDispatches)
            assertEquals(1, parallelDispatches)
            for (d in docs.indices) {
                val expected = baseSimple.getMatches(d).map { it.queryId }.toSet()
                assertEquals(expected, partSimple.getMatches(d).map { it.queryId }.toSet())
                assertEquals(expected, parSimple.getMatches(d).map { it.queryId }.toSet())
            }

            // ScoringMatch.DEFAULT_MATCHER (tests resolve across decomposed disjuncts too)
            val baseScores = monitor.match(docs, ScoringMatch.DEFAULT_MATCHER)
            val partScores = monitor.match(
                docs,
                PartitionMatcher.factory(ScoringMatch.DEFAULT_MATCHER, partitions = 2),
            )
            val parScores = monitor.match(
                docs,
                ParallelMatcher.factory(ScoringMatch.DEFAULT_MATCHER, threads = 4),
            )
            for (d in docs.indices) {
                val expected = baseScores.getMatches(d).associate { it.queryId to it.score }
                assertEquals(expected, partScores.getMatches(d).associate { it.queryId to it.score })
                assertEquals(expected, parScores.getMatches(d).associate { it.queryId to it.score })
            }

            // HighlightsMatch.MATCHER
            val baseHl = monitor.match(docs, HighlightsMatch.MATCHER)
            val partHl = monitor.match(docs, PartitionMatcher.factory(HighlightsMatch.MATCHER, partitions = 3))
            val parHl = monitor.match(docs, ParallelMatcher.factory(HighlightsMatch.MATCHER, threads = 2))
            for (d in docs.indices) {
                assertEquals(
                    baseHl.getMatches(d).associate { it.queryId to it.getHits("body").toList() },
                    partHl.getMatches(d).associate { it.queryId to it.getHits("body").toList() },
                )
                assertEquals(
                    baseHl.getMatches(d).associate { it.queryId to it.getHits("body").toList() },
                    parHl.getMatches(d).associate { it.queryId to it.getHits("body").toList() },
                )
            }
        }
    }

    @Test
    fun documentBatchSupportsSingletonMultiReuseAndDebug() {
        assertFailsWith<IllegalArgumentException> {
            DocumentBatch.of(StandardAnalyzer, emptyList())
        }

        val docA = Document(listOf(TextField("body", "lucene quick fox", stored = true)))
        val docB = Document(listOf(TextField("body", "kucene fast search", stored = true)))

        Monitor(StandardAnalyzer).use { monitor ->
            monitor.register(
                MonitorQuery("q_quick", TermQuery("body", "quick")),
                MonitorQuery("q_kucene", TermQuery("body", "kucene")),
            )

            DocumentBatch.of(StandardAnalyzer, docA).use { singleBatch ->
                assertEquals(1, singleBatch.get().maxDoc)
                val m1 = monitor.match(singleBatch, QueryMatch.SIMPLE_MATCHER)
                val m2 = monitor.match(singleBatch, ScoringMatch.DEFAULT_MATCHER)
                assertEquals(1, m1.batchSize)
                assertNotNull(m1.matches("q_quick", 0))
                assertNotNull(m2.matches("q_quick", 0))
                val dbg = monitor.debug(singleBatch, QueryMatch.SIMPLE_MATCHER)
                assertNotNull(dbg.matcher.matches("q_quick", 0))
                assertTrue(dbg.match("q_quick", 0)?.presearcherMatches?.contains("body:quick") == true)
            }

            DocumentBatch.of(StandardAnalyzer, docA, docB).use { multiBatch ->
                assertEquals(2, multiBatch.get().maxDoc)
                val res = monitor.match(multiBatch, PartitionMatcher.factory(ScoringMatch.DEFAULT_MATCHER, partitions = 2))
                assertEquals(2, res.batchSize)
                assertEquals(setOf("q_quick"), res.getMatches(0).map { it.queryId }.toSet())
                assertEquals(setOf("q_kucene"), res.getMatches(1).map { it.queryId }.toSet())
            }
        }
    }
}
