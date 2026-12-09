package com.oddlyclever.kucene

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDoc
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.Term
import org.apache.lucene.monitor.HighlightsMatch as LuceneHighlightsMatch
import org.apache.lucene.monitor.Monitor as LuceneMonitor
import org.apache.lucene.monitor.MonitorQuery as LuceneMonitorQuery
import org.apache.lucene.monitor.ParallelMatcher as LuceneParallelMatcher
import org.apache.lucene.monitor.PartitionMatcher as LucenePartitionMatcher
import org.apache.lucene.monitor.QueryMatch as LuceneQueryMatch
import org.apache.lucene.monitor.ScoringMatch as LuceneScoringMatch
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMonitorMatchersParityTest {

    @Test
    fun partitionMatcherAndParallelMatcherMatchLucene10() {
        val executor = Executors.newFixedThreadPool(4)
        try {
            val poolRunner: (List<() -> Unit>) -> Unit = { jobs ->
                val futures = executor.invokeAll(jobs.map { job -> Callable { job() } })
                for (f in futures) f.get()
            }

            LuceneMonitor(StandardAnalyzer()).use { lm ->
                Monitor(StandardAnalyzer).use { km ->
                    lm.register(
                        LuceneMonitorQuery("q1", LuceneTermQuery(Term("body", "lucene"))),
                        LuceneMonitorQuery("q2", LucenePhraseQuery("body", "brown", "fox")),
                        LuceneMonitorQuery(
                            "q3",
                            LuceneBooleanQuery.Builder()
                                .add(LuceneTermQuery(Term("body", "search")), LuceneBooleanClause.Occur.SHOULD)
                                .add(LuceneTermQuery(Term("body", "vector")), LuceneBooleanClause.Occur.SHOULD)
                                .build(),
                        ),
                        LuceneMonitorQuery("q4", LuceneTermQuery(Term("body", "kucene"))),
                    )
                    km.register(
                        MonitorQuery("q1", TermQuery("body", "lucene")),
                        MonitorQuery("q2", PhraseQuery("body", listOf("brown", "fox"))),
                        MonitorQuery(
                            "q3",
                            BooleanQuery.of(
                                BooleanClause(TermQuery("body", "search"), Occur.Should),
                                BooleanClause(TermQuery("body", "vector"), Occur.Should),
                            ),
                        ),
                        MonitorQuery("q4", TermQuery("body", "kucene")),
                    )

                    val texts = listOf(
                        "The quick brown fox searches with lucene search",
                        "Vector engine built for kucene search",
                        "An unrelated sentence with nothing matching",
                        "brown fox brown fox lucene lucene vector",
                    )
                    val lDocs = texts.map { t -> LuceneDoc().apply { add(LuceneTextField("body", t, LuceneField.Store.YES)) } }.toTypedArray()
                    val kDocs = texts.map { t -> Document(listOf(TextField("body", t, stored = true))) }

                    // PartitionMatcher & ParallelMatcher with QueryMatch.SIMPLE_MATCHER
                    val lPartSimple = lm.match(lDocs, LucenePartitionMatcher.factory(executor, LuceneQueryMatch.SIMPLE_MATCHER, 3))
                    val kPartSimple = km.match(kDocs, PartitionMatcher.factory(QueryMatch.SIMPLE_MATCHER, 3, poolRunner))
                    val lParSimple = lm.match(lDocs, LuceneParallelMatcher.factory(executor, LuceneQueryMatch.SIMPLE_MATCHER, 3))
                    val kParSimple = km.match(kDocs, ParallelMatcher.factory(QueryMatch.SIMPLE_MATCHER, 3, poolRunner))

                    for (d in texts.indices) {
                        val expectedIds = lPartSimple.getMatches(d).map { it.queryId }.toSet()
                        assertEquals(expectedIds, kPartSimple.getMatches(d).map { it.queryId }.toSet(), "partition simple doc=$d")
                        assertEquals(
                            lParSimple.getMatches(d).map { it.queryId }.toSet(),
                            kParSimple.getMatches(d).map { it.queryId }.toSet(),
                            "parallel simple doc=$d",
                        )
                    }

                    // PartitionMatcher & ParallelMatcher with ScoringMatch.DEFAULT_MATCHER
                    val lPartScore = lm.match(lDocs, LucenePartitionMatcher.factory(executor, LuceneScoringMatch.DEFAULT_MATCHER, 3))
                    val kPartScore = km.match(kDocs, PartitionMatcher.factory(ScoringMatch.DEFAULT_MATCHER, 3, poolRunner))
                    val lParScore = lm.match(lDocs, LuceneParallelMatcher.factory(executor, LuceneScoringMatch.DEFAULT_MATCHER, 3))
                    val kParScore = km.match(kDocs, ParallelMatcher.factory(ScoringMatch.DEFAULT_MATCHER, 3, poolRunner))

                    for (d in texts.indices) {
                        val lScores = lPartScore.getMatches(d).associate { it.queryId to it.score }
                        val kPartScores = kPartScore.getMatches(d).associate { it.queryId to it.score }
                        val kParScores = kParScore.getMatches(d).associate { it.queryId to it.score }
                        val lParScores = lParScore.getMatches(d).associate { it.queryId to it.score }
                        assertEquals(lScores.keys, kPartScores.keys)
                        assertEquals(lParScores.keys, kParScores.keys)
                        for ((qId, expected) in lScores) {
                            assertTrue(abs(expected - kPartScores.getValue(qId)) < 1e-5f, "partition score $qId doc=$d")
                            assertTrue(abs(lParScores.getValue(qId) - kParScores.getValue(qId)) < 1e-5f, "parallel score $qId doc=$d")
                        }
                    }

                    // PartitionMatcher & ParallelMatcher with HighlightsMatch.MATCHER
                    val lPartHl = lm.match(lDocs, LucenePartitionMatcher.factory(executor, LuceneHighlightsMatch.MATCHER, 2))
                    val kPartHl = km.match(kDocs, PartitionMatcher.factory(HighlightsMatch.MATCHER, 2, poolRunner))
                    val lParHl = lm.match(lDocs, LuceneParallelMatcher.factory(executor, LuceneHighlightsMatch.MATCHER, 2))
                    val kParHl = km.match(kDocs, ParallelMatcher.factory(HighlightsMatch.MATCHER, 2, poolRunner))

                    for (d in texts.indices) {
                        assertEquals(
                            lPartHl.getMatches(d).associate { it.queryId to it.getHits("body").map { h -> h.toString() } },
                            kPartHl.getMatches(d).associate { it.queryId to it.getHits("body").map { h -> h.toString() } },
                        )
                        assertEquals(
                            lParHl.getMatches(d).associate { it.queryId to it.getHits("body").map { h -> h.toString() } },
                            kParHl.getMatches(d).associate { it.queryId to it.getHits("body").map { h -> h.toString() } },
                        )
                    }
                }
            }
        } finally {
            executor.shutdownNow()
        }
    }
}
