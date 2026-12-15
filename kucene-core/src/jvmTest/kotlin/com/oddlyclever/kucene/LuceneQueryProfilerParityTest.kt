package com.oddlyclever.kucene

import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.sandbox.search.ProfilerCollectorManager as LuceneProfilerCollectorManager
import org.apache.lucene.sandbox.search.QueryProfilerIndexSearcher as LuceneQueryProfilerIndexSearcher
import org.apache.lucene.sandbox.search.QueryProfilerResult as LuceneQueryProfilerResult
import org.apache.lucene.sandbox.search.QueryProfilerTimingType as LuceneQueryProfilerTimingType
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.Collector
import org.apache.lucene.search.ConstantScoreQuery as LuceneConstantScoreQuery
import org.apache.lucene.search.DisjunctionMaxQuery as LuceneDisjunctionMaxQuery
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TopScoreDocCollectorManager
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneQueryProfilerParityTest {
    private val docs = listOf(
        "d0" to "quick brown fox jumps over lazy dog",
        "d1" to "quick red fox sprints across field",
        "d2" to "brown bear walks near slow river",
        "d3" to "quick brown dog rests quietly",
    )

    private data class QueryTreeShape(
        val queryName: String,
        val children: List<QueryTreeShape>,
    )

    private fun kShape(r: QueryProfilerResult): QueryTreeShape =
        QueryTreeShape(r.queryName, r.profiledChildren.map(::kShape))

    private fun lShape(r: LuceneQueryProfilerResult): QueryTreeShape =
        QueryTreeShape(r.queryName, r.profiledChildren.map(::lShape))

    @Test
    fun timingTypesAndBreakdownKeysMatchLucene() {
        val kEntries = QueryProfilerTimingType.entries.map { Triple(it.name, it.isLeafLevel, it.toString()) }
        val lEntries = LuceneQueryProfilerTimingType.entries.map { Triple(it.name, it.isLeafLevel, it.toString()) }
        assertEquals(lEntries, kEntries)
    }

    @Test
    fun profilerResultsAndTreesMatchLucene() {
        val kIndex = InMemoryIndex(StandardAnalyzer)
        for ((id, body) in docs) {
            kIndex.addDocument(Document.of(StringField("id", id), TextField("body", body)))
        }
        val kReader = kIndex.asReader()
        val kProfiler = QueryProfilerIndexSearcher(kReader)

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for ((id, body) in docs) {
                        val lDoc = LuceneDocument().apply {
                            add(LuceneStringField("id", id, LuceneField.Store.YES))
                            add(LuceneTextField("body", body, LuceneField.Store.NO))
                        }
                        writer.addDocument(lDoc)
                    }
                    writer.commit()
                }

                DirectoryReader.open(dir).use { lReader ->
                    val lProfiler = LuceneQueryProfilerIndexSearcher(lReader)
                    val cases: List<Pair<Query, LuceneQuery>> = listOf(
                        TermQuery("body", "quick") to LuceneTermQuery(LuceneTerm("body", "quick")),
                        BoostQuery(TermQuery("body", "fox"), 2.5f) to
                            LuceneBoostQuery(LuceneTermQuery(LuceneTerm("body", "fox")), 2.5f),
                        BooleanQuery(
                            listOf(
                                BooleanClause(TermQuery("body", "quick"), Occur.Must),
                                BooleanClause(TermQuery("body", "brown"), Occur.Should),
                            ),
                        ) to LuceneBooleanQuery.Builder()
                            .add(LuceneTermQuery(LuceneTerm("body", "quick")), LuceneBooleanClause.Occur.MUST)
                            .add(LuceneTermQuery(LuceneTerm("body", "brown")), LuceneBooleanClause.Occur.SHOULD)
                            .build(),
                        PhraseQuery("body", listOf("quick", "brown"), slop = 0) to
                            LucenePhraseQuery("body", "quick", "brown"),
                        ConstantScoreQuery(TermQuery("body", "fox")) to
                            LuceneConstantScoreQuery(LuceneTermQuery(LuceneTerm("body", "fox"))),
                        DisjunctionMaxQuery(
                            listOf(TermQuery("body", "fox"), TermQuery("body", "bear")),
                            0.1f,
                        ) to LuceneDisjunctionMaxQuery(
                            listOf(
                                LuceneTermQuery(LuceneTerm("body", "fox")),
                                LuceneTermQuery(LuceneTerm("body", "bear")),
                            ),
                            0.1f,
                        ),
                        MatchAllDocsQuery to LuceneMatchAllDocsQuery(),
                    )

                    for ((kq, lq) in cases) {
                        kProfiler.reset()
                        val freshLucene = LuceneQueryProfilerIndexSearcher(lReader)

                        val kTopDocs = kProfiler.search(kq, topN = 10)
                        val lTopDocs = freshLucene.search(lq, 10)

                        val kIds = kTopDocs.scoreDocs.map { kProfiler.storedDocument(it.docId).get("id")!! }
                        val lIds = lTopDocs.scoreDocs.map { freshLucene.storedFields().document(it.doc).get("id")!! }
                        assertEquals(lIds, kIds, "Hit order mismatch for $kq")
                        for (i in lTopDocs.scoreDocs.indices) {
                            assertEquals(
                                lTopDocs.scoreDocs[i].score.toDouble(),
                                kTopDocs.scoreDocs[i].score.toDouble(),
                                1e-4,
                                "Score mismatch at rank $i for $kq",
                            )
                        }

                        val kTree = kProfiler.getProfileResult().single()
                        val lTree = freshLucene.profileResult.single()
                        assertEquals(lShape(lTree), kShape(kTree), "Query tree shape mismatch for $kq")
                        assertEquals(lTree.timeBreakdown.keys, kTree.timeBreakdown.keys, "Query breakdown keys mismatch for $kq")

                        val kLeafKeys = kTree.aggregatedQueryLeafBreakdowns.first().timeBreakdown.keys
                        val lLeafKeys = lTree.aggregatedQueryLeafBreakdowns.first().timeBreakdown.keys
                        assertEquals(lLeafKeys, kLeafKeys, "Leaf breakdown keys mismatch for $kq")
                        assertTrue(freshLucene.rewriteTime >= 0L && kProfiler.rewriteTime >= 0L)
                    }

                    // Verify ProfilerCollectorResult parity
                    val lCollectorMgr = object : LuceneProfilerCollectorManager("search_top_hits") {
                        override fun createCollector(): Collector =
                            TopScoreDocCollectorManager(10, 1_000).newCollector()
                    }
                    val lColRes = lProfiler.search(LuceneTermQuery(LuceneTerm("body", "quick")), lCollectorMgr)
                    val kCol = ProfilerCollector("TopScoreDocCollector", "search_top_hits")
                    kCol.profile { kProfiler.search(TermQuery("body", "quick"), 10) }
                    val kColRes = kCol.getProfileResult()
                    assertEquals(lColRes.reason, kColRes.reason)
                    assertTrue(lColRes.name.isNotEmpty() && kColRes.name == "TopScoreDocCollector")
                    assertTrue(lColRes.time >= 0L && kColRes.time >= 0L)
                }
            }
        }
    }
}
