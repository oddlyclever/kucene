package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class TermGroupFacetManagerFacetFilterAndKnnTimeoutTest {

    @Test
    fun termGroupFacetCollectorManagerMatchesHelperAndDeduplicatesAcrossSlices() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", "hit"), SortedDocValuesField("dept", "eng"), SortedDocValuesField("color", "red"), SortedSetDocValuesField("tags", "alpha"), SortedSetDocValuesField("tags", "beta")))
            addDocument(Document.of(TextField("body", "hit"), SortedDocValuesField("dept", "eng"), SortedDocValuesField("color", "red"), SortedSetDocValuesField("tags", "alpha")))
            addDocument(Document.of(TextField("body", "hit"), SortedDocValuesField("dept", "eng"), SortedDocValuesField("color", "blue"), SortedSetDocValuesField("tags", "beta")))
            addDocument(Document.of(TextField("body", "hit"), SortedDocValuesField("dept", "sales"), SortedDocValuesField("color", "red"), SortedSetDocValuesField("tags", "alpha"), SortedSetDocValuesField("tags", "gamma")))
            addDocument(Document.of(TextField("body", "hit"), SortedDocValuesField("dept", "sales"), SortedSetDocValuesField("tags", "beta")))
            addDocument(Document.of(TextField("body", "hit"), SortedDocValuesField("color", "green")))
            addDocument(Document.of(TextField("body", "miss"), SortedDocValuesField("dept", "ops"), SortedDocValuesField("color", "apricot")))
        }
        val searcher = IndexSearcher(index.asReader())
        val query = TermQuery("body", "hit")

        val singleHelper = collectTermGroupFacets(
            searcher = searcher,
            query = query,
            groupField = "dept",
            facetField = "color",
            minCount = 0,
            orderByCount = true,
        )
        val singleManaged = searcher.search(
            query,
            TermGroupFacetCollectorManager(
                groupField = "dept",
                facetField = "color",
                minCount = 0,
                orderByCount = true,
            ),
        )
        assertEquals(singleHelper.totalCount, singleManaged.totalCount)
        assertEquals(singleHelper.totalMissingCount, singleManaged.totalMissingCount)
        assertEquals(singleHelper.getFacetEntries(0, 100), singleManaged.getFacetEntries(0, 100))

        val multiPrefixManaged = searcher.search(
            query,
            TermGroupFacetCollectorManager(
                groupField = "dept",
                facetField = "tags",
                facetFieldMultivalued = true,
                facetPrefix = "a",
                size = 5,
                minCount = 1,
                orderByCount = false,
            ),
        )
        val multiPrefixHelper = collectTermGroupFacets(
            searcher = searcher,
            query = query,
            groupField = "dept",
            facetField = "tags",
            facetFieldMultivalued = true,
            facetPrefix = "a",
            size = 5,
            minCount = 1,
            orderByCount = false,
        )
        assertEquals(multiPrefixHelper.totalCount, multiPrefixManaged.totalCount)
        assertEquals(multiPrefixHelper.totalMissingCount, multiPrefixManaged.totalMissingCount)
        assertEquals(multiPrefixHelper.getFacetEntries(0, 100), multiPrefixManaged.getFacetEntries(0, 100))

        // Multi-slice reduce: doc 0 and doc 1 both carry ("eng", "red"); doc 3 carries ("sales", "red").
        val sliceManager = TermGroupFacetCollectorManager(
            groupField = "dept",
            facetField = "color",
            minCount = 1,
            orderByCount = true,
        )
        val leaf = searcher.leaves.single()
        val slice1 = sliceManager.newCollector().apply {
            val lc = getLeafCollector(leaf)
            lc.collect(0)
            lc.collect(2)
            finish()
        }
        val slice2 = sliceManager.newCollector().apply {
            val lc = getLeafCollector(leaf)
            lc.collect(1)
            lc.collect(3)
            lc.collect(4)
            finish()
        }
        val merged = sliceManager.reduce(listOf(slice1, slice2))
        assertEquals(3, merged.totalCount)
        assertEquals(1, merged.totalMissingCount)
        assertEquals(
            listOf(
                GroupedFacetEntry("red", 2),
                GroupedFacetEntry("blue", 1),
            ),
            merged.getFacetEntries(0, 10),
        )

        val empty = searcher.search(
            TermQuery("body", "absent"),
            TermGroupFacetCollectorManager(groupField = "dept", facetField = "color"),
        )
        assertEquals(0, empty.totalCount)
        assertEquals(0, empty.totalMissingCount)
        assertEquals(emptyList(), empty.getFacetEntries(0, 10))
    }

    private class TestFilterFacetCounts(
        fastMatchQuery: Query?,
    ) : FacetCountsWithFilterQuery(fastMatchQuery) {
        fun collectFilteredLocalDocs(
            hits: FacetsCollector.MatchingDocs,
            vararg extra: DocIdSetIterator?,
        ): IntArray? {
            val it = createIterator(hits, *extra) ?: return null
            val out = ArrayList<Int>()
            while (true) {
                val doc = it.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                out.add(doc)
            }
            return out.toIntArray()
        }

        override fun topChildren(topN: Int, dim: String, vararg path: String): FacetResult? = null
        override fun allChildren(dim: String, vararg path: String): FacetResult? = null
        override fun specificValue(dim: String, vararg path: String): Int = 0
        override fun allDims(topN: Int): List<FacetResult> = emptyList()
    }

    @Test
    fun facetCountsWithFilterQueryBuildsConjunctionAndRangeFacetsExtendIt() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("tag", "fast"), NumericDocValuesField("price", 10L), DoubleDocValuesField("weight", 1.5)))
            addDocument(Document.of(TextField("tag", "other"), NumericDocValuesField("price", 20L), DoubleDocValuesField("weight", 2.5)))
            addDocument(Document.of(TextField("tag", "fast"), NumericDocValuesField("price", 30L), DoubleDocValuesField("weight", 3.5)))
            addDocument(Document.of(TextField("tag", "fast"), NumericDocValuesField("price", 40L), DoubleDocValuesField("weight", 4.5)))
        }
        val searcher = IndexSearcher(index.asReader())
        val fc = searcher.search(MatchAllDocsQuery, FacetsCollectorManager())
        val md = fc.getMatchingDocs().single()

        val longRange = LongRangeFacetCounts("price", fc, LongRange("low", 0L, true, 25L, true))
        val doubleRange = DoubleRangeFacetCounts("weight", fc, DoubleRange("mid", 1.0, true, 3.0, true))
        assertTrue(longRange is FacetCountsWithFilterQuery)
        assertTrue(doubleRange is FacetCountsWithFilterQuery)

        // Null fastMatchQuery without extra iterators -> all matching docs
        val allMatched = TestFilterFacetCounts(null).collectFilteredLocalDocs(md)
        assertNotNull(allMatched)
        assertContentEquals(intArrayOf(0, 1, 2, 3), allMatched)

        // Intersect with fastMatchQuery + numeric doc-values iterator
        val dvIter = md.context.reader.numericDocValues("price")
        val filtered = TestFilterFacetCounts(TermQuery("tag", "fast")).collectFilteredLocalDocs(md, dvIter)
        assertNotNull(filtered)
        assertContentEquals(intArrayOf(0, 2, 3), filtered)

        // Non-matching fastMatchQuery -> null
        assertNull(TestFilterFacetCounts(TermQuery("tag", "missing")).collectFilteredLocalDocs(md))

        // Null extra iterator -> null
        assertNull(TestFilterFacetCounts(null).collectFilteredLocalDocs(md, null))
    }

    @Test
    fun topKnnCollectorAndTimeLimitingKnnCollectorManagerBehavior() {
        val top = TopKnnCollector(k = 2, visitLimit = 5, searchStrategy = KnnSearchStrategy.Hnsw)
        assertSame(KnnSearchStrategy.Hnsw, top.getSearchStrategy())
        assertEquals(2, top.k())
        assertEquals(5L, top.visitLimit())
        assertEquals(Float.NEGATIVE_INFINITY, top.minCompetitiveSimilarity())
        assertFalse(top.earlyTerminated())

        assertTrue(top.collect(3, 0.5f))
        assertTrue(top.collect(1, 0.8f))
        assertEquals(0.5f, top.minCompetitiveSimilarity())
        // Tie at 0.8f: docId 0 beats docId 1 -> replaces docId 3 (worst = 0.5f)
        assertTrue(top.collect(0, 0.8f))
        assertEquals(0.8f, top.minCompetitiveSimilarity())
        assertFalse(top.collect(2, 0.7f))
        assertEquals(2, top.numCollected())

        top.incVisitedCount(3)
        assertEquals(3L, top.visitedCount())
        assertFalse(top.earlyTerminated())
        assertEquals(TotalHitsRelation.EqualTo, top.topDocs().totalHitsRelation)
        assertEquals(listOf(0, 1), top.topDocs().scoreDocs.map { it.docId })

        top.incVisitedCount(2)
        assertTrue(top.earlyTerminated())
        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, top.topDocs().totalHitsRelation)

        // Decorator delegates cleanly
        val decorated = object : KnnCollector.Decorator(top) {}
        assertEquals(top.k(), decorated.k())
        assertEquals(top.visitedCount(), decorated.visitedCount())
        assertEquals(top.earlyTerminated(), decorated.earlyTerminated())
        assertEquals(top.topDocs().scoreDocs, decorated.topDocs().scoreDocs)

        // TimeLimitingKnnCollectorManager
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("id", "0")))
        }
        val leaf = index.asReader().leaves().single()
        val baseManager = KnnCollectorManager { visitLimit, strategy, _ ->
            TopKnnCollector(2, visitLimit, strategy)
        }

        val noTimeoutManager = TimeLimitingKnnCollectorManager(baseManager, null)
        val raw = noTimeoutManager.newCollector(4, KnnSearchStrategy.Hnsw, leaf)
        assertTrue(raw is TopKnnCollector)

        var checks = 0
        val timeout = QueryTimeout {
            checks++
            checks >= 2
        }
        val timedManager = TimeLimitingKnnCollectorManager(baseManager, timeout)
        val timed = assertNotNull(timedManager.newCollector(10, KnnSearchStrategy.Hnsw, leaf))
        timed.collect(0, 1.0f)
        timed.incVisitedCount(1)
        assertFalse(timed.earlyTerminated()) // check #1 -> false
        assertTrue(timed.earlyTerminated())  // check #2 -> true
        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, timed.topDocs().totalHitsRelation)
    }
}
