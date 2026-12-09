package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class KnnSpecializedCollectorsTest {

    @Test
    fun knnSearchStrategyVariantsAndVectorSimilarityCollectorWork() {
        val customHnsw = KnnSearchStrategy.Hnsw(40)
        assertEquals(40, customHnsw.filteredSearchThreshold)
        assertTrue(customHnsw.useFilteredSearch(0.30f))
        assertFalse(customHnsw.useFilteredSearch(0.50f))
        assertSame(KnnSearchStrategy.Hnsw.DEFAULT, KnnSearchStrategy.Hnsw)
        assertFailsWith<IllegalArgumentException> { KnnSearchStrategy.Hnsw(101) }

        val seeded = KnnSearchStrategy.Seeded(null, 0, customHnsw)
        assertEquals(0, seeded.numberOfEntryPoints)
        assertSame(customHnsw, seeded.originalStrategy)
        seeded.nextVectorsBlock()
        assertFailsWith<IllegalArgumentException> { KnnSearchStrategy.Seeded(null, 1, customHnsw) }

        val collector = VectorSimilarityCollector(resultSimilarity = 0.75f, decay = 0.5f, visitLimit = 4L)
        assertEquals(-Float.MAX_VALUE, collector.minCompetitiveSimilarity())
        assertEquals(KnnSearchStrategy.Hnsw(0), collector.getSearchStrategy())

        collector.incVisitedCount(1)
        // Below resultSimilarity with decay=0.5 updates minCompetitiveSimilarity and returns true
        assertTrue(collector.collect(0, 0.5f))
        assertTrue(collector.minCompetitiveSimilarity() < 0.5f)
        // Above resultSimilarity collects doc and returns false (threshold unchanged)
        collector.incVisitedCount(1)
        assertFalse(collector.collect(1, 0.85f))
        collector.incVisitedCount(1)
        assertFalse(collector.collect(2, 0.75f))
        assertEquals(2, collector.numCollected())
        val docs = collector.topDocs()
        assertEquals(listOf(1, 2), docs.scoreDocs.map { it.docId })
        assertEquals(TotalHitsRelation.EqualTo, docs.totalHitsRelation)

        collector.incVisitedCount(1)
        assertTrue(collector.earlyTerminated())
        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, collector.topDocs().totalHitsRelation)
    }

    @Test
    fun hnswQueueSaturationCollectorPatienceAndSearchStrategy() {
        val delegate = TopKnnCollector(k = 2, visitLimit = 20, searchStrategy = KnnSearchStrategy.Hnsw(55))
        val saturation = HnswQueueSaturationCollector(delegate, saturationThreshold = 0.8, patience = 1)
        val strategy = saturation.getSearchStrategy()
        assertTrue(strategy is KnnSearchStrategy.Patience)
        assertEquals(55, strategy.filteredSearchThreshold)

        // Collect 2 results -> queueSize=2
        saturation.incVisitedCount(1)
        assertTrue(saturation.collect(0, 0.6f))
        saturation.incVisitedCount(1)
        assertTrue(saturation.collect(1, 0.8f))
        // Candidate 1: prev=0, curr=2 -> ratio=0.0 -> countSaturated=0
        strategy.nextVectorsBlock()
        assertFalse(saturation.earlyTerminated())

        // Candidate 2: prev=2, curr=2 -> ratio=1.0 >= 0.8 -> countSaturated=1 <= patience(1)
        saturation.nextCandidate()
        assertFalse(saturation.earlyTerminated())

        // Candidate 3: prev=2, curr=2 -> ratio=1.0 >= 0.8 -> countSaturated=2 > patience(1) -> patienceFinished
        saturation.nextCandidate()
        assertTrue(saturation.earlyTerminated())
        // Delegate did not hit visitLimit -> topDocs stays EqualTo to skip exact fallback
        assertEquals(TotalHitsRelation.EqualTo, saturation.topDocs().totalHitsRelation)

        // Seeded wrapping Hnsw gets inner Hnsw wrapped with Patience
        val seededDelegate = TopKnnCollector(
            k = 2,
            visitLimit = 10,
            searchStrategy = KnnSearchStrategy.Seeded(null, 0, KnnSearchStrategy.Hnsw(30)),
        )
        val seededSat = HnswQueueSaturationCollector(seededDelegate, 0.9, 2)
        val wrapped = seededSat.getSearchStrategy()
        assertTrue(wrapped is KnnSearchStrategy.Seeded)
        assertTrue(wrapped.originalStrategy is KnnSearchStrategy.Patience)
        assertEquals(30, (wrapped.originalStrategy as KnnSearchStrategy.Patience).filteredSearchThreshold)
    }

    @Test
    fun diversifyingNearestChildrenCollectorAndManagerDiversifyPerParent() {
        // Parent block 1: children [0, 1], parent 2
        // Parent block 2: children [3, 4], parent 5
        // Parent block 3: child [6], parent 7
        val parentBits = FixedBitSet(8).apply {
            set(2)
            set(5)
            set(7)
        }
        val collector = DiversifyingNearestChildrenKnnCollector(k = 2, visitLimit = 10, parentBitSet = parentBits)
        assertEquals(Float.NEGATIVE_INFINITY, collector.minCompetitiveSimilarity())
        assertTrue(collector.collect(0, 0.60f)) // parent 2 -> child 0 (0.60)
        assertTrue(collector.collect(1, 0.85f)) // same parent 2 upgrades to child 1 (0.85)
        assertFalse(collector.collect(0, 0.70f)) // worse than existing child 1 (0.85) for parent 2
        assertTrue(collector.collect(3, 0.80f)) // parent 5 -> child 3 (0.80)
        assertEquals(0.80f, collector.minCompetitiveSimilarity())
        assertFalse(collector.collect(4, 0.75f)) // worse than worst (0.80)
        assertFalse(collector.collect(6, 0.80f)) // tie at 0.80 with doc 3: higher docId 6 loses
        assertTrue(collector.collect(6, 0.90f)) // beats parent 5 (doc 3 @ 0.80)
        assertEquals(2, collector.numCollected())
        val top = collector.topDocs()
        assertEquals(listOf(6, 1), top.scoreDocs.map { it.docId })
        assertEquals(TotalHitsRelation.EqualTo, top.totalHitsRelation)

        val index = InMemoryIndex().apply {
            addDocument(Document.of(StringField("type", "child")))
            addDocument(Document.of(StringField("type", "child")))
            addDocument(Document.of(StringField("type", "parent")))
            addDocument(Document.of(StringField("type", "child")))
            addDocument(Document.of(StringField("type", "parent")))
        }
        val searcher = IndexSearcher(index.asReader())
        val leaf = searcher.leaves.single()
        val mgr = DiversifyingNearestChildrenKnnCollectorManager(
            k = 1,
            parentsFilter = QueryBitSetProducer(TermQuery("type", "parent")),
            indexSearcher = searcher,
        )
        assertTrue(mgr.isOptimistic())
        val c1 = assertNotNull(mgr.newCollector(5, KnnSearchStrategy.Hnsw, leaf))
        assertTrue(c1 is DiversifyingNearestChildrenKnnCollector)
        assertTrue(c1.collect(0, 0.4f))
        assertTrue(c1.collect(1, 0.9f))
        assertEquals(listOf(1), c1.topDocs().scoreDocs.map { it.docId })

        val opt = assertNotNull(mgr.newOptimisticCollector(5, KnnSearchStrategy.Hnsw, leaf, 2))
        assertEquals(2, opt.k())

        val emptyMgr = DiversifyingNearestChildrenKnnCollectorManager(
            k = 2,
            parentsFilter = QueryBitSetProducer(TermQuery("type", "missing")),
        )
        assertNull(emptyMgr.newCollector(5, KnnSearchStrategy.Hnsw, leaf))
        assertNull(emptyMgr.newOptimisticCollector(5, KnnSearchStrategy.Hnsw, leaf, 2))
    }
}
