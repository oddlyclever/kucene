package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class ManagersAndCacheTest {
    private fun sampleIndex(): InMemoryIndex {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "d0"), TextField("body", "lucene search engine", stored = true)))
        index.addDocument(Document.of(StringField("id", "d1"), TextField("body", "search engine", stored = true)))
        index.addDocument(Document.of(StringField("id", "d2"), TextField("body", "lucene search search ranking", stored = true)))
        index.addDocument(Document.of(StringField("id", "d3"), TextField("body", "kotlin search", stored = true)))
        return index
    }

    @Test
    fun collectorManagersWorkThroughIndexSearcherAndInMemoryIndex() {
        val index = sampleIndex()
        val q = TermQuery("body", "search")

        val total = index.search(q, TotalHitCountCollectorManager())
        assertEquals(4, total)

        val page1 = index.search(q, TopScoreDocCollectorManager(numHits = 2, totalHitsThreshold = Int.MAX_VALUE))
        assertEquals(4, page1.totalHits)
        assertEquals(2, page1.scoreDocs.size)

        val page2 = index.search(q, TopScoreDocCollectorManager(numHits = 2, after = page1.scoreDocs.last(), totalHitsThreshold = Int.MAX_VALUE))
        assertEquals(2, page2.scoreDocs.size)
        val combinedIds = (page1.scoreDocs + page2.scoreDocs).map { it.docId }
        assertEquals(4, combinedIds.toSet().size)

        val multi = index.search(
            q,
            MultiCollectorManager(
                TopScoreDocCollectorManager(numHits = 3),
                TotalHitCountCollectorManager(),
                CachingCollectorManager(cacheScores = true, maxRAMMB = 1.0),
            ),
        )
        assertEquals(3, (multi[0] as TopDocs).scoreDocs.size)
        assertEquals(4, multi[1] as Int)
        val cached = multi[2] as CachingCollector
        assertTrue(cached.isCached())
        val replayed = TotalHitCountCollector()
        cached.replay(replayed)
        assertEquals(4, replayed.totalHits)
    }

    @Test
    fun usageTrackingPolicyAndLruQueryCacheRespectThresholdsAndEviction() {
        val policy = UsageTrackingQueryCachingPolicy(historySize = 10)
        val termQ = TermQuery("body", "search")
        repeat(10) {
            policy.onUse(termQ)
            policy.onUse(MatchAllDocsQuery)
        }
        assertFalse(policy.shouldCache(termQ))
        assertFalse(policy.shouldCache(MatchAllDocsQuery))

        val prefixQ = PrefixQuery("body", "luc")
        policy.onUse(prefixQ)
        assertFalse(policy.shouldCache(prefixQ))
        policy.onUse(prefixQ)
        assertTrue(policy.shouldCache(prefixQ)) // costly threshold == 2

        val phraseQ = PhraseQuery("body", listOf("search", "engine"))
        repeat(4) { policy.onUse(phraseQ) }
        assertFalse(policy.shouldCache(phraseQ))
        policy.onUse(phraseQ)
        assertTrue(policy.shouldCache(phraseQ)) // default threshold == 5

        val boolQ = BooleanQuery(listOf(BooleanClause(termQ, Occur.Must)))
        repeat(3) { policy.onUse(boolQ) }
        assertFalse(policy.shouldCache(boolQ))
        policy.onUse(boolQ)
        assertTrue(policy.shouldCache(boolQ)) // boolean threshold == 4

        val index = sampleIndex()
        val leaf = index.asReader().leaves().first().reader
        val cache = LRUQueryCache(maxSize = 2, maxRamBytesUsed = 10_000L)

        val res1 = cache.getOrCache(prefixQ, leaf, QueryCachingPolicy.ALWAYS_CACHE) { intArrayOf(0, 2) }
        assertContentEquals(intArrayOf(0, 2), res1)
        assertEquals(0L, cache.hitCount)
        assertEquals(1L, cache.missCount)

        val res1Hit = cache.getOrCache(prefixQ, leaf, QueryCachingPolicy.ALWAYS_CACHE) { intArrayOf() }
        assertContentEquals(intArrayOf(0, 2), res1Hit)
        assertEquals(1L, cache.hitCount)
        assertEquals(2L, cache.totalCount)

        // Touch prefixQ so boolQ becomes LRU when phraseQ is inserted
        cache.putIfAbsent(boolQ, leaf, intArrayOf(1))
        cache.get(prefixQ, leaf)
        cache.putIfAbsent(phraseQ, leaf, intArrayOf(0, 1))
        assertNull(cache.get(boolQ, leaf))
        assertNotNull(cache.get(prefixQ, leaf))
        assertTrue(cache.evictionCount >= 1L)

        cache.clearCoreCacheKey(leaf)
        assertEquals(0L, cache.cacheSize)
    }

    @Test
    fun searcherManagerAndLifetimeManagerManageRefsRefreshAndPruning() {
        val idx1 = sampleIndex()
        val idx2 = sampleIndex().also {
            it.addDocument(Document.of(StringField("id", "d4"), TextField("body", "search fresh", stored = true)))
        }
        val r1 = idx1.asReader()
        val r2 = idx2.asReader()
        var pending: com.oddlyclever.kucene.store.index.IndexReader? = null
        var refreshBefore = 0
        var refreshAfterTrue = 0

        val mgr = SearcherManager(r1, reopen = { _ ->
            val next = pending
            pending = null
            next
        })
        mgr.addListener(object : ReferenceManager.RefreshListener {
            override fun beforeRefresh() { refreshBefore++ }
            override fun afterRefresh(didRefresh: Boolean) { if (didRefresh) refreshAfterTrue++ }
        })

        val s1 = mgr.acquire()
        assertEquals(4, s1.count(TermQuery("body", "search")))
        assertFalse(mgr.maybeRefresh())

        pending = r2
        assertFalse(mgr.isSearcherCurrent().also {
            // isSearcherCurrent invokes reopen returning r2 and closes that temporary probe reader
            pending = r2
        })
        assertTrue(mgr.maybeRefresh())
        assertEquals(1, refreshAfterTrue)
        assertEquals(2, refreshBefore)

        val s2 = mgr.acquire()
        assertNotSame(s1, s2)
        assertEquals(5, s2.count(TermQuery("body", "search")))

        mgr.release(s1)
        mgr.release(s2)
        mgr.close()
        assertFailsWith<IllegalStateException> { mgr.acquire() }

        // SearcherLifetimeManager pruning with deterministic fake clock
        var now = 10.0
        val closedVersions = ArrayList<Int>()
        val lifetime = SearcherLifetimeManager(
            clockSeconds = { now },
            onCloseSearcher = { closedVersions.add(it.reader.numDocs) },
        )
        val snap1 = IndexSearcher(idx1.asReader())
        lifetime.record(snap1, 1L)
        now = 25.0
        val snap2 = IndexSearcher(idx2.asReader())
        lifetime.record(snap2, 2L)

        val pinned1 = lifetime.acquire(1L)
        assertSame(snap1, pinned1)

        // At now = 30.0, snap2 is newest (age 0.0) and snap1 was replaced at 25.0 (age 5.0)
        now = 30.0
        lifetime.prune(SearcherLifetimeManager.PruneByAge(3.0))
        // snap1 pruned from lookup table, but still open until pinned1 is released
        assertNull(lifetime.acquire(1L))
        assertNotNull(lifetime.acquire(2L))?.let { lifetime.release(it) }
        assertTrue(closedVersions.isEmpty())

        lifetime.release(pinned1!!)
        assertEquals(listOf(4), closedVersions)

        lifetime.close()
        assertEquals(listOf(4, 5), closedVersions)
        assertFailsWith<IllegalStateException> { lifetime.acquire(2L) }
    }
}
