package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.FacetCountsWithFilterQuery as KuceneFacetCountsWithFilterQuery
import com.oddlyclever.kucene.FacetResult as KuceneFacetResult
import com.oddlyclever.kucene.FacetsCollector as KuceneFacetsCollector
import com.oddlyclever.kucene.FacetsCollectorManager as KuceneFacetsCollectorManager
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.KnnCollector as KuceneKnnCollector
import com.oddlyclever.kucene.KnnCollectorManager as KuceneKnnCollectorManager
import com.oddlyclever.kucene.KnnSearchStrategy as KuceneKnnSearchStrategy
import com.oddlyclever.kucene.MatchAllDocsQuery as KuceneMatchAllDocsQuery
import com.oddlyclever.kucene.Query as KuceneQuery
import com.oddlyclever.kucene.QueryTimeout as KuceneQueryTimeout
import com.oddlyclever.kucene.TermGroupFacetCollectorManager as KuceneTermGroupFacetCollectorManager
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.TimeLimitingKnnCollectorManager as KuceneTimeLimitingKnnCollectorManager
import com.oddlyclever.kucene.TopKnnCollector as KuceneTopKnnCollector
import com.oddlyclever.kucene.TotalHitsRelation as KuceneTotalHitsRelation
import com.oddlyclever.kucene.store.MMapDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator as KuceneDocIdSetIterator
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.facet.FacetCountsWithFilterQuery as LuceneFacetCountsWithFilterQuery
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetsCollector as LuceneFacetsCollector
import org.apache.lucene.facet.FacetsCollectorManager as LuceneFacetsCollectorManager
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.QueryTimeout as LuceneQueryTimeout
import org.apache.lucene.index.Term
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.KnnCollector as LuceneKnnCollector
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TimeLimitingKnnCollectorManager as LuceneTimeLimitingKnnCollectorManager
import org.apache.lucene.search.TopKnnCollector as LuceneTopKnnCollector
import org.apache.lucene.search.TotalHits as LuceneTotalHits
import org.apache.lucene.search.grouping.TermGroupFacetCollectorManager as LuceneTermGroupFacetCollectorManager
import org.apache.lucene.search.knn.KnnCollectorManager as LuceneKnnCollectorManager
import org.apache.lucene.search.knn.KnnSearchStrategy as LuceneKnnSearchStrategy
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LuceneTermGroupFacetKnnTimeoutParityTest {

    private fun buildFixture(dir: Path) {
        fun addDoc(
            writer: IndexWriter,
            id: String,
            body: String,
            dept: String?,
            color: String?,
            tags: List<String>,
            price: Long,
        ) {
            val doc = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                if (dept != null) add(SortedDocValuesField("dept", BytesRef(dept)))
                if (color != null) add(SortedDocValuesField("color", BytesRef(color)))
                for (t in tags) add(SortedSetDocValuesField("tags", BytesRef(t)))
                add(NumericDocValuesField("price", price))
            }
            writer.addDocument(doc)
        }

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                // Segment 1
                addDoc(writer, "d0", "kotlin", "eng", "red", listOf("alpha", "beta"), 10L)
                addDoc(writer, "d1", "kotlin", "eng", "red", listOf("alpha"), 20L)
                addDoc(writer, "d2", "kotlin", "sales", "blue", listOf("beta", "gamma"), 30L)
                addDoc(writer, "d_del", "kotlin", "sales", "yellow", listOf("zeta"), 99L)
                writer.commit()

                // Segment 2
                addDoc(writer, "d3", "kotlin", "eng", "blue", listOf("alpha", "delta"), 40L)
                addDoc(writer, "d4", "kotlin", "ops", null, emptyList(), 50L)
                addDoc(writer, "d5", "kotlin", null, "green", listOf("beta"), 60L)
                addDoc(writer, "d6", "other", "ops", "apricot", listOf("apricot"), 70L)
                writer.commit()

                writer.deleteDocuments(Term("id", "d_del"))
                writer.commit()
            }
        }
    }

    @Test
    fun termGroupFacetCollectorManagerMatchesLucene10() {
        val dir = Files.createTempDirectory("kucene_term_group_facet_mgr_parity")
        try {
            buildFixture(dir)

            fun assertManagerParity(
                lSearcher: LuceneIndexSearcher,
                kSearcher: KuceneIndexSearcher,
                facetField: String,
                multivalued: Boolean,
                prefix: String?,
                size: Int,
                minCount: Int,
                orderByCount: Boolean,
            ) {
                val lMgr = LuceneTermGroupFacetCollectorManager(
                    "dept",
                    facetField,
                    multivalued,
                    prefix?.let(::BytesRef),
                    size,
                    minCount,
                    orderByCount,
                )
                val lRes = lSearcher.search(LuceneTermQuery(Term("body", "kotlin")), lMgr)
                val lEntries = lRes.getFacetEntries(0, size).map { it.value.utf8ToString() to it.count }

                val kMgr = KuceneTermGroupFacetCollectorManager(
                    groupField = "dept",
                    facetField = facetField,
                    facetFieldMultivalued = multivalued,
                    facetPrefix = prefix,
                    size = size,
                    minCount = minCount,
                    orderByCount = orderByCount,
                )
                val kRes = kSearcher.search(KuceneTermQuery("body", "kotlin"), kMgr)
                val kEntries = kRes.getFacetEntries(0, size).map { it.value to it.count }

                assertEquals(lRes.totalCount, kRes.totalCount)
                assertEquals(lRes.totalMissingCount, kRes.totalMissingCount)
                assertEquals(lEntries, kEntries)
            }

            FSDirectory.open(dir).use { lDir ->
                DirectoryReader.open(lDir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                        val kReader = kBase.asStoreReader()
                        val lSearcher = LuceneIndexSearcher(lReader)
                        val kSearcher = KuceneIndexSearcher(kReader)

                        assertManagerParity(lSearcher, kSearcher, "color", false, null, 10, 1, true)
                        assertManagerParity(lSearcher, kSearcher, "color", false, null, 10, 0, true)
                        assertManagerParity(lSearcher, kSearcher, "color", false, "b", 10, 1, false)
                        assertManagerParity(lSearcher, kSearcher, "color", false, null, 2, 1, true)
                        assertManagerParity(lSearcher, kSearcher, "tags", true, null, 10, 1, true)
                        assertManagerParity(lSearcher, kSearcher, "tags", true, "a", 10, 0, false)
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private class LuceneFilterProbe(fastMatchQuery: LuceneQuery?) : LuceneFacetCountsWithFilterQuery(fastMatchQuery) {
        fun collectDocs(hits: LuceneFacetsCollector.MatchingDocs, vararg extra: LuceneDocIdSetIterator?): IntArray? {
            val it = createIterator(hits, *extra) ?: return null
            val out = ArrayList<Int>()
            while (true) {
                val doc = it.nextDoc()
                if (doc == LuceneDocIdSetIterator.NO_MORE_DOCS) break
                out.add(doc)
            }
            return out.toIntArray()
        }

        override fun getSpecificValue(dim: String, vararg path: String): Number = 0
        override fun getTopChildren(topN: Int, dim: String, vararg path: String): LuceneFacetResult? = null
        override fun getAllChildren(dim: String, vararg path: String): LuceneFacetResult? = null
        override fun getAllDims(dims: Int): MutableList<LuceneFacetResult> = mutableListOf()
    }

    private class KuceneFilterProbe(fastMatchQuery: KuceneQuery?) : KuceneFacetCountsWithFilterQuery(fastMatchQuery) {
        fun collectDocs(hits: KuceneFacetsCollector.MatchingDocs, vararg extra: KuceneDocIdSetIterator?): IntArray? {
            val it = createIterator(hits, *extra) ?: return null
            val out = ArrayList<Int>()
            while (true) {
                val doc = it.nextDoc()
                if (doc == KuceneDocIdSetIterator.NO_MORE_DOCS) break
                out.add(doc)
            }
            return out.toIntArray()
        }

        override fun topChildren(topN: Int, dim: String, vararg path: String): KuceneFacetResult? = null
        override fun allChildren(dim: String, vararg path: String): KuceneFacetResult? = null
        override fun specificValue(dim: String, vararg path: String): Int = 0
        override fun allDims(topN: Int): List<KuceneFacetResult> = emptyList()
    }

    @Test
    fun facetCountsWithFilterQueryMatchesLucene10AcrossSegments() {
        val dir = Files.createTempDirectory("kucene_facet_filter_query_parity")
        try {
            buildFixture(dir)

            FSDirectory.open(dir).use { lDir ->
                DirectoryReader.open(lDir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                        val kReader = kBase.asStoreReader()
                        val lSearcher = LuceneIndexSearcher(lReader)
                        val kSearcher = KuceneIndexSearcher(kReader)

                        val lFc = lSearcher.search(LuceneMatchAllDocsQuery(), LuceneFacetsCollectorManager())
                        val kFc = kSearcher.search(KuceneMatchAllDocsQuery, KuceneFacetsCollectorManager())

                        assertEquals(lFc.matchingDocs.size, kFc.getMatchingDocs().size)
                        val lFilter = LuceneFilterProbe(LuceneTermQuery(Term("body", "kotlin")))
                        val kFilter = KuceneFilterProbe(KuceneTermQuery("body", "kotlin"))
                        val lNoMatch = LuceneFilterProbe(LuceneTermQuery(Term("body", "absent")))
                        val kNoMatch = KuceneFilterProbe(KuceneTermQuery("body", "absent"))

                        for (i in lFc.matchingDocs.indices) {
                            val lMd = lFc.matchingDocs[i]
                            val kMd = kFc.getMatchingDocs()[i]
                            val lColorIter = lMd.context().reader().getSortedDocValues("color")
                            val kColorIter = kMd.context.reader.sortedDocValues("color")

                            val lDocs = lFilter.collectDocs(lMd, lColorIter)
                            val kDocs = kFilter.collectDocs(kMd, kColorIter)
                            assertContentEquals(lDocs, kDocs)

                            assertEquals(
                                lNoMatch.collectDocs(lMd) == null,
                                kNoMatch.collectDocs(kMd) == null,
                            )
                            assertNull(kFilter.collectDocs(kMd, null))
                            assertNull(lFilter.collectDocs(lMd, null))
                        }
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun topKnnCollectorAndTimeLimitingKnnCollectorManagerMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_knn_timeout_parity")
        try {
            buildFixture(dir)

            FSDirectory.open(dir).use { lDir ->
                DirectoryReader.open(lDir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                        val kReader = kBase.asStoreReader()
                        val lLeaf = lReader.leaves().first()
                        val kLeaf = kReader.leaves().first()

                        val samples = listOf(4 to 0.35f, 2 to 0.90f, 1 to 0.90f, 3 to 0.85f)

                        val lTop = LuceneTopKnnCollector(2, 5, LuceneKnnSearchStrategy.Hnsw.DEFAULT)
                        val kTop = KuceneTopKnnCollector(2, 5, KuceneKnnSearchStrategy.Hnsw)
                        for ((doc, sim) in samples) {
                            lTop.incVisitedCount(1)
                            kTop.incVisitedCount(1)
                            assertEquals(lTop.collect(doc, sim), kTop.collect(doc, sim))
                        }
                        assertEquals(lTop.minCompetitiveSimilarity(), kTop.minCompetitiveSimilarity())
                        assertEquals(lTop.earlyTerminated(), kTop.earlyTerminated())
                        val lTopDocs = lTop.topDocs()
                        val kTopDocs = kTop.topDocs()
                        assertEquals(
                            lTopDocs.scoreDocs.map { it.doc to it.score },
                            kTopDocs.scoreDocs.map { it.docId to it.score.toFloat() },
                        )
                        assertEquals(
                            lTopDocs.totalHits.relation == LuceneTotalHits.Relation.GREATER_THAN_OR_EQUAL_TO,
                            kTopDocs.totalHitsRelation == KuceneTotalHitsRelation.GreaterThanOrEqualTo,
                        )

                        var lChecks = 0
                        var kChecks = 0
                        val lTimeoutMgr = LuceneTimeLimitingKnnCollectorManager(
                            LuceneKnnCollectorManager { visitLimit, strategy, _ ->
                                LuceneTopKnnCollector(2, visitLimit, strategy)
                            },
                            LuceneQueryTimeout { ++lChecks >= 2 },
                        )
                        val kTimeoutMgr = KuceneTimeLimitingKnnCollectorManager(
                            KuceneKnnCollectorManager { visitLimit, strategy, _ ->
                                KuceneTopKnnCollector(2, visitLimit, strategy)
                            },
                            KuceneQueryTimeout { ++kChecks >= 2 },
                        )

                        val lTimed: LuceneKnnCollector = assertNotNull(
                            lTimeoutMgr.newCollector(10, LuceneKnnSearchStrategy.Hnsw.DEFAULT, lLeaf),
                        )
                        val kTimed: KuceneKnnCollector = assertNotNull(
                            kTimeoutMgr.newCollector(10, KuceneKnnSearchStrategy.Hnsw, kLeaf),
                        )

                        lTimed.collect(0, 0.75f)
                        kTimed.collect(0, 0.75f)
                        assertEquals(lTimed.earlyTerminated(), kTimed.earlyTerminated())
                        assertEquals(lTimed.earlyTerminated(), kTimed.earlyTerminated())
                        assertEquals(
                            lTimed.topDocs().totalHits.relation == LuceneTotalHits.Relation.GREATER_THAN_OR_EQUAL_TO,
                            kTimed.topDocs().totalHitsRelation == KuceneTotalHitsRelation.GreaterThanOrEqualTo,
                        )
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
