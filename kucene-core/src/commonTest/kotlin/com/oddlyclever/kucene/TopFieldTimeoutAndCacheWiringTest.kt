package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class TopFieldTimeoutAndCacheWiringTest {

    private fun buildSampleIndex(): InMemoryIndex {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                TextField("body", "kotlin search"),
                NumericDocValuesField("rank", 20L),
                DoubleDocValuesField("weight", 2.5),
                SortedDocValuesField("tag", "beta"),
                BinaryDocValuesField("raw", byteArrayOf(0x02, 0x01)),
                SortedNumericDocValuesField("mnum", 10L),
                SortedNumericDocValuesField("mnum", 30L),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                TextField("body", "kotlin lucene"),
                NumericDocValuesField("rank", 10L),
                DoubleDocValuesField("weight", 5.0),
                SortedDocValuesField("tag", "alpha"),
                BinaryDocValuesField("raw", byteArrayOf(0x01, 0x05)),
                SortedNumericDocValuesField("mnum", 5L),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                TextField("body", "kotlin fast search"),
                NumericDocValuesField("rank", 10L),
                DoubleDocValuesField("weight", 1.5),
                SortedDocValuesField("tag", "gamma"),
                BinaryDocValuesField("raw", byteArrayOf(0x03, 0x00)),
                SortedNumericDocValuesField("mnum", 25L),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d3"),
                TextField("body", "kotlin"),
                NumericDocValuesField("rank", 30L),
            ),
        )
        return index
    }

    @Test
    fun topFieldCollectorAndManagerSortAndPaginate() {
        val index = buildSampleIndex()
        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            val sort = Sort.of(
                SortField.Numeric("rank"),
                SortField.DoubleField("weight", reverse = true),
                SortField.StringField("tag", missingLast = true),
                SortField.Doc(),
            )

            val directCollector = TopFieldCollector(sort, numHits = 10)
            assertEquals(ScoreMode.COMPLETE_NO_SCORES, directCollector.scoreMode())
            searcher.search(TermQuery("body", "kotlin"), directCollector)
            val direct = directCollector.topDocs()
            assertEquals(4, direct.totalHits)
            assertEquals(listOf("d1", "d2", "d0", "d3"), direct.fieldDocs.map { searcher.storedDocument(it.docId).get("id")!! })
            assertEquals(10L, direct.fieldDocs[0].fields[0])
            assertEquals(5.0, direct.fieldDocs[0].fields[1])

            // Window slicing topDocs(start, howMany) + after pagination
            val page1Mgr = TopFieldCollectorManager(sort, numHits = 2, totalHitsThreshold = Int.MAX_VALUE)
            val page1 = searcher.search(TermQuery("body", "kotlin"), page1Mgr)
            assertEquals(listOf("d1", "d2"), page1.fieldDocs.map { searcher.storedDocument(it.docId).get("id")!! })

            val page2Mgr = TopFieldCollectorManager(sort, numHits = 2, after = page1.fieldDocs.last())
            val page2 = searcher.search(TermQuery("body", "kotlin"), page2Mgr)
            assertEquals(listOf("d0", "d3"), page2.fieldDocs.map { searcher.storedDocument(it.docId).get("id")!! })

            // Multi-collector reduce merge across shards
            val sliceA = page1Mgr.newCollector()
            val sliceB = page1Mgr.newCollector()
            searcher.search(TermQuery("body", "search"), sliceA) // d0, d2
            searcher.search(TermQuery("body", "lucene"), sliceB) // d1
            val merged = page1Mgr.reduce(listOf(sliceA, sliceB))
            assertEquals(3, merged.totalHits)
            assertEquals(listOf("d1", "d2"), merged.fieldDocs.map { searcher.storedDocument(it.docId).get("id")!! })

            // Score + Binary + SortedNumeric sorts
            val scoreSort = Sort.of(SortField.Score(), SortField.Doc())
            val scoredCollector = TopFieldCollector(scoreSort, numHits = 3)
            assertEquals(ScoreMode.COMPLETE, scoredCollector.scoreMode())
            searcher.search(TermQuery("body", "kotlin"), scoredCollector)
            assertTrue(scoredCollector.topDocs().fieldDocs.all { it.fields[0] is Float })

            val binSort = Sort.of(SortField.Binary("raw", missingLast = true))
            val binRes = searcher.search(MatchAllDocsQuery, TopFieldCollectorManager(binSort, numHits = 4))
            assertEquals(listOf("d1", "d0", "d2", "d3"), binRes.fieldDocs.map { searcher.storedDocument(it.docId).get("id")!! })

            val multiNumSort = Sort.of(SortField.SortedNumeric("mnum", NumericSortType.Long, reverse = true, selector = SortedNumericSelector.Max))
            val multiNumRes = searcher.search(MatchAllDocsQuery, TopFieldCollectorManager(multiNumSort, numHits = 4))
            assertEquals(listOf("d0", "d2", "d1", "d3"), multiNumRes.fieldDocs.map { searcher.storedDocument(it.docId).get("id")!! })
        }
    }

    @Test
    fun queryTimeoutTimeLimitingCollectorAndIndexSearcherTimeout() {
        val immediate = QueryTimeoutImpl(0L)
        assertTrue(immediate.shouldExit())
        immediate.reset()
        assertFalse(immediate.shouldExit())

        val never = QueryTimeoutImpl(-1L)
        assertFalse(never.shouldExit())

        val index = buildSampleIndex()
        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)

            // Custom QueryTimeout allowing 2 shouldExit() checks before firing
            var checks = 0
            val countingTimeout = QueryTimeout {
                checks++
                checks > 2
            }
            val inner = TotalHitCountCollector()
            val tlc = TimeLimitingCollector(inner, countingTimeout)
            searcher.search(MatchAllDocsQuery, tlc)
            assertTrue(tlc.timedOut)
            assertEquals(1, inner.totalHits) // 1 check in getLeafCollector + 1 check before doc 0 + 1 check before doc 1 (exits)
            assertFalse(searcher.timedOut())

            // IndexSearcher.timeout + timedOut() resets cleanly on next non-timed-out search
            searcher.timeout = QueryTimeoutImpl(0L)
            val emptyTop = searcher.search(TermQuery("body", "kotlin"), 10)
            assertTrue(searcher.timedOut())
            assertEquals(0, emptyTop.totalHits)

            val counter = TotalHitCountCollector()
            searcher.search(MatchAllDocsQuery, counter)
            assertTrue(searcher.timedOut())
            assertEquals(0, counter.totalHits)

            searcher.timeout = null
            val fullTop = searcher.search(TermQuery("body", "kotlin"), 10)
            assertFalse(searcher.timedOut())
            assertEquals(4, fullTop.totalHits)
        }
    }

    @Test
    fun indexSearcherQueryCacheCachesNonScoringQueriesAcrossRepeatedSearches() {
        val index = buildSampleIndex()
        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            val cache = LRUQueryCache(maxSize = 16, maxRamBytesUsed = 1024L * 1024L)
            searcher.queryCache = cache
            searcher.queryCachingPolicy = UsageTrackingQueryCachingPolicy()

            val expensive = PrefixQuery("body", "kot") // costly -> cached on 2nd use
            assertEquals(4, searcher.search(expensive, TotalHitCountCollectorManager()))
            assertEquals(0L, cache.cacheSize)
            assertEquals(1L, cache.missCount)

            // 2nd use populates cache
            assertEquals(4, searcher.search(expensive, TotalHitCountCollectorManager()))
            assertEquals(1L, cache.cacheSize)
            assertEquals(2L, cache.missCount)
            assertEquals(0L, cache.hitCount)

            // 3rd use & count(query) hit the cache
            assertEquals(4, searcher.search(expensive, TotalHitCountCollectorManager()))
            assertEquals(1L, cache.hitCount)
            assertEquals(4, searcher.count(expensive))
            assertEquals(2L, cache.hitCount)

            // Wrapped ConstantScoreQuery(BoostQuery(...)) unwraps cleanly without throwing
            assertEquals(4, searcher.search(ConstantScoreQuery(BoostQuery(expensive, 2.0f)), TotalHitCountCollectorManager()))
            assertEquals(3L, cache.hitCount)
        }
    }
}
