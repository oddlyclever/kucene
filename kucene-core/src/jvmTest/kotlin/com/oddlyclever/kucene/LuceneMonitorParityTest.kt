package com.oddlyclever.kucene

import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.monitor.ExplainingMatch as LuceneExplainingMatch
import org.apache.lucene.monitor.Monitor as LuceneMonitor
import org.apache.lucene.monitor.MonitorQuery as LuceneMonitorQuery
import org.apache.lucene.monitor.MultipassTermFilteredPresearcher as LuceneMultipassPresearcher
import org.apache.lucene.monitor.Presearcher as LucenePresearcher
import org.apache.lucene.monitor.QueryMatch as LuceneQueryMatch
import org.apache.lucene.monitor.RegexpQueryHandler as LuceneRegexpQueryHandler
import org.apache.lucene.monitor.ScoringMatch as LuceneScoringMatch
import org.apache.lucene.monitor.TermFilteredPresearcher as LuceneTermFilteredPresearcher
import org.apache.lucene.queries.spans.SpanNearQuery as LuceneSpanNearQuery
import org.apache.lucene.queries.spans.SpanTermQuery as LuceneSpanTermQuery
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.DisjunctionMaxQuery as LuceneDisjunctionMaxQuery
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.RegexpQuery as LuceneRegexpQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.search.similarities.ClassicSimilarity as LuceneClassicSimilarity
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMonitorParityTest {
    private data class QuerySpec(
        val id: String,
        val kQuery: Query,
        val lQuery: org.apache.lucene.search.Query,
        val metadata: Map<String, String> = emptyMap(),
    )

    private fun buildSpecs(): List<QuerySpec> = listOf(
        QuerySpec(
            "q_term",
            TermQuery("body", "kotlin"),
            LuceneTermQuery(LuceneTerm("body", "kotlin")),
            mapOf("lang" to "en"),
        ),
        QuerySpec(
            "q_phrase",
            PhraseQuery("body", listOf("quick", "brown", "fox")),
            LucenePhraseQuery("body", "quick", "brown", "fox"),
            mapOf("lang" to "en"),
        ),
        QuerySpec(
            "q_bool_disj",
            BooleanQuery(
                listOf(
                    BooleanClause(BoostQuery(TermQuery("body", "search"), 2.5f), Occur.Should),
                    BooleanClause(TermQuery("body", "engine"), Occur.Should),
                ),
            ),
            LuceneBooleanQuery.Builder()
                .add(LuceneBoostQuery(LuceneTermQuery(LuceneTerm("body", "search")), 2.5f), LuceneBooleanClause.Occur.SHOULD)
                .add(LuceneTermQuery(LuceneTerm("body", "engine")), LuceneBooleanClause.Occur.SHOULD)
                .build(),
            mapOf("lang" to "en"),
        ),
        QuerySpec(
            "q_bool_not",
            BooleanQuery(
                listOf(
                    BooleanClause(TermQuery("body", "kotlin"), Occur.Must),
                    BooleanClause(TermQuery("body", "legacy"), Occur.MustNot),
                ),
            ),
            LuceneBooleanQuery.Builder()
                .add(LuceneTermQuery(LuceneTerm("body", "kotlin")), LuceneBooleanClause.Occur.MUST)
                .add(LuceneTermQuery(LuceneTerm("body", "legacy")), LuceneBooleanClause.Occur.MUST_NOT)
                .build(),
            mapOf("lang" to "fr"),
        ),
        QuerySpec(
            "q_dismax",
            DisjunctionMaxQuery(listOf(TermQuery("title", "guide"), TermQuery("body", "index")), 0.1f),
            LuceneDisjunctionMaxQuery(
                listOf(LuceneTermQuery(LuceneTerm("title", "guide")), LuceneTermQuery(LuceneTerm("body", "index"))),
                0.1f,
            ),
            mapOf("lang" to "en"),
        ),
        QuerySpec(
            "q_prefix",
            PrefixQuery("body", "comp"),
            LucenePrefixQuery(LuceneTerm("body", "comp")),
            mapOf("lang" to "en"),
        ),
        QuerySpec(
            "q_wildcard",
            WildcardQuery("body", "m*platform"),
            LuceneWildcardQuery(LuceneTerm("body", "m*platform")),
            mapOf("lang" to "fr"),
        ),
        QuerySpec(
            "q_regexp",
            RegexpQuery("body", "percolat.*"),
            LuceneRegexpQuery(LuceneTerm("body", "percolat.*")),
            mapOf("lang" to "en"),
        ),
        QuerySpec(
            "q_span",
            SpanNearQuery(listOf(SpanTermQuery("body", "quick"), SpanTermQuery("body", "fox")), slop = 2, inOrder = true),
            LuceneSpanNearQuery(
                arrayOf(LuceneSpanTermQuery(LuceneTerm("body", "quick")), LuceneSpanTermQuery(LuceneTerm("body", "fox"))),
                2,
                true,
            ),
            mapOf("lang" to "en"),
        ),
        QuerySpec(
            "q_matchall",
            MatchAllDocsQuery,
            LuceneMatchAllDocsQuery.INSTANCE,
            mapOf("lang" to "en"),
        ),
    )

    private fun toPair(title: String, body: String, lang: String? = null): Pair<Document, LuceneDocument> {
        val kFields = mutableListOf<Field>(
            TextField("title", title, stored = true),
            TextField("body", body, stored = true),
        )
        val lDoc = LuceneDocument().apply {
            add(LuceneTextField("title", title, LuceneField.Store.YES))
            add(LuceneTextField("body", body, LuceneField.Store.YES))
        }
        if (lang != null) {
            kFields.add(StringField("lang", lang, stored = true))
            lDoc.add(LuceneStringField("lang", lang, LuceneField.Store.YES))
        }
        return Document(kFields) to lDoc
    }

    @Test
    fun monitorMatchesScoresExplanationsAndPresearcherPruningMatchLucene106() {
        val specs = buildSpecs()
        val kQueries = specs.map { MonitorQuery(it.id, it.kQuery, metadata = it.metadata) }
        val lQueries = specs.map { LuceneMonitorQuery(it.id, it.lQuery, null, it.metadata) }

        val docPairs = listOf(
            toPair("Guide", "Kotlin multiplatform search engine index compiler with quick brown fox percolation", "en"),
            toPair("Legacy", "Kotlin legacy compiler", "en"),
            toPair("Quick only", "quick brown deer without target", "en"),
            toPair("Unrelated", "completely disjoint astronomy document", "en"),
        )

        LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { lAnalyzer ->
            // 1. Default TermFilteredPresearcher + SIMPLE / BM25 ScoringMatch / ClassicSimilarity / ExplainingMatch
            Monitor(StandardAnalyzer, TermFilteredPresearcher()).use { km ->
                LuceneMonitor(lAnalyzer, LuceneTermFilteredPresearcher()).use { lm ->
                    km.register(kQueries)
                    lm.register(lQueries)
                    assertEquals(lm.queryCount, km.getQueryCount())
                    assertEquals(lm.disjunctCount, km.getDisjunctCount())
                    assertEquals(lm.queryIds, km.getQueryIds())

                    // Single-document runs
                    for ((kDoc, lDoc) in docPairs) {
                        val kSimple = km.match(kDoc, QueryMatch.SIMPLE_MATCHER)
                        val lSimple = lm.match(lDoc, LuceneQueryMatch.SIMPLE_MATCHER)
                        assertEquals(lSimple.matches.map { it.queryId }.toSet(), kSimple.matches.map { it.queryId }.toSet())
                        assertEquals(lSimple.queriesRun, kSimple.queriesRun)

                        val kScored = km.match(kDoc, ScoringMatch.DEFAULT_MATCHER)
                        val lScored = lm.match(lDoc, LuceneScoringMatch.DEFAULT_MATCHER)
                        assertEquals(lScored.matches.map { it.queryId }.toSet(), kScored.matches.map { it.queryId }.toSet())
                        for (lmMatch in lScored.matches) {
                            val kmMatch = kScored.matches(lmMatch.queryId)!!
                            assertEquals(lmMatch.score.toDouble(), kmMatch.score.toDouble(), 1e-4)
                        }

                        val kClassic = km.match(kDoc, ScoringMatch.matchWithSimilarity(ClassicSimilarity()))
                        val lClassic = lm.match(lDoc, LuceneScoringMatch.matchWithSimilarity(LuceneClassicSimilarity()))
                        assertEquals(lClassic.matches.map { it.queryId }.toSet(), kClassic.matches.map { it.queryId }.toSet())
                        for (lmMatch in lClassic.matches) {
                            assertEquals(lmMatch.score.toDouble(), kClassic.matches(lmMatch.queryId)!!.score.toDouble(), 1e-4)
                        }

                        val kExplain = km.match(kDoc, ExplainingMatch.MATCHER)
                        val lExplain = lm.match(lDoc, LuceneExplainingMatch.MATCHER)
                        assertEquals(lExplain.matches.map { it.queryId }.toSet(), kExplain.matches.map { it.queryId }.toSet())
                        for (lmMatch in lExplain.matches) {
                            assertEquals(
                                lmMatch.explanation.value.toDouble(),
                                kExplain.matches(lmMatch.queryId)!!.explanation.value,
                                1e-4,
                            )
                        }
                    }

                    // Multi-document batch parity
                    val kBatch = km.match(docPairs.map { it.first }, ScoringMatch.DEFAULT_MATCHER)
                    val lBatch = lm.match(docPairs.map { it.second }.toTypedArray(), LuceneScoringMatch.DEFAULT_MATCHER)
                    assertEquals(lBatch.batchSize, kBatch.batchSize)
                    assertEquals(lBatch.queriesRun, kBatch.queriesRun)
                    for (docId in docPairs.indices) {
                        val lmSet = lBatch.getMatches(docId).associateBy { it.queryId }
                        val kmSet = kBatch.getMatches(docId).associateBy { it.queryId }
                        assertEquals(lmSet.keys, kmSet.keys)
                        for ((qid, lmMatch) in lmSet) {
                            assertEquals(lmMatch.score.toDouble(), kmSet.getValue(qid).score.toDouble(), 1e-4)
                        }
                    }

                    // Delete + overwrite parity
                    km.deleteById("q_term", "q_matchall")
                    lm.deleteById("q_term", "q_matchall")
                    assertEquals(lm.queryCount, km.getQueryCount())
                    assertEquals(lm.disjunctCount, km.getDisjunctCount())
                    km.register(MonitorQuery("q_prefix", TermQuery("body", "updated")))
                    lm.register(LuceneMonitorQuery("q_prefix", LuceneTermQuery(LuceneTerm("body", "updated"))))
                    val afterResK = km.match(docPairs[0].first, QueryMatch.SIMPLE_MATCHER)
                    val afterResL = lm.match(docPairs[0].second, LuceneQueryMatch.SIMPLE_MATCHER)
                    assertEquals(afterResL.matches.map { it.queryId }.toSet(), afterResK.matches.map { it.queryId }.toSet())
                }
            }

            // 2. MultipassTermFilteredPresearcher(passes = 2) pruning parity
            Monitor(StandardAnalyzer, MultipassTermFilteredPresearcher(2)).use { km ->
                LuceneMonitor(lAnalyzer, LuceneMultipassPresearcher(2)).use { lm ->
                    km.register(kQueries)
                    lm.register(lQueries)
                    for ((kDoc, lDoc) in docPairs) {
                        val kr = km.match(kDoc, QueryMatch.SIMPLE_MATCHER)
                        val lr = lm.match(lDoc, LuceneQueryMatch.SIMPLE_MATCHER)
                        assertEquals(lr.matches.map { it.queryId }.toSet(), kr.matches.map { it.queryId }.toSet())
                        assertEquals(lr.queriesRun, kr.queriesRun)
                    }
                }
            }

            // 3. NO_FILTERING parity
            Monitor(StandardAnalyzer, Presearcher.NO_FILTERING).use { km ->
                LuceneMonitor(lAnalyzer, LucenePresearcher.NO_FILTERING).use { lm ->
                    km.register(kQueries)
                    lm.register(lQueries)
                    val kr = km.match(docPairs[3].first, QueryMatch.SIMPLE_MATCHER)
                    val lr = lm.match(docPairs[3].second, LuceneQueryMatch.SIMPLE_MATCHER)
                    assertEquals(lr.matches.map { it.queryId }.toSet(), kr.matches.map { it.queryId }.toSet())
                    assertEquals(lr.queriesRun, kr.queriesRun)
                }
            }

            // 4. RegexpQueryHandler + filterFields metadata pruning parity
            val kFilteredPresearcher = TermFilteredPresearcher(
                weightor = TermFilteredPresearcher.DEFAULT_WEIGHTOR,
                customQueryHandlers = listOf(RegexpQueryHandler()),
                filterFields = setOf("lang"),
            )
            val lFilteredPresearcher = LuceneTermFilteredPresearcher(
                LuceneTermFilteredPresearcher.DEFAULT_WEIGHTOR,
                listOf(LuceneRegexpQueryHandler()),
                setOf("lang"),
            )
            Monitor(StandardAnalyzer, kFilteredPresearcher).use { km ->
                LuceneMonitor(lAnalyzer, lFilteredPresearcher).use { lm ->
                    km.register(kQueries)
                    lm.register(lQueries)
                    for ((kDoc, lDoc) in docPairs) {
                        val kr = km.match(kDoc, QueryMatch.SIMPLE_MATCHER)
                        val lr = lm.match(lDoc, LuceneQueryMatch.SIMPLE_MATCHER)
                        assertEquals(lr.matches.map { it.queryId }.toSet(), kr.matches.map { it.queryId }.toSet())
                        assertEquals(lr.queriesRun, kr.queriesRun)
                    }
                }
            }
        }
    }
}
