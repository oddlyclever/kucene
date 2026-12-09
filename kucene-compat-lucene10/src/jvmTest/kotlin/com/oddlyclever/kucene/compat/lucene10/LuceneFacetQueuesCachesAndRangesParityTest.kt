package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.FacetLabel as KuceneFacetLabel
import com.oddlyclever.kucene.LRUHashMap as KuceneLRUHashMap
import com.oddlyclever.kucene.LongRange as KuceneLongRange
import com.oddlyclever.kucene.LongRangeCounter as KuceneLongRangeCounter
import com.oddlyclever.kucene.LruTaxonomyWriterCache as KuceneLruTaxonomyWriterCache
import com.oddlyclever.kucene.TopOrdAndFloatQueue as KuceneTopOrdAndFloatQueue
import com.oddlyclever.kucene.TopOrdAndIntQueue as KuceneTopOrdAndIntQueue
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.facet.FacetsCollector
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.TopOrdAndFloatQueue as LuceneTopOrdAndFloatQueue
import org.apache.lucene.facet.TopOrdAndIntQueue as LuceneTopOrdAndIntQueue
import org.apache.lucene.facet.range.LongRange as LuceneLongRange
import org.apache.lucene.facet.range.LongRangeFacetCounts as LuceneLongRangeFacetCounts
import org.apache.lucene.facet.taxonomy.FacetLabel as LuceneFacetLabel
import org.apache.lucene.facet.taxonomy.LRUHashMap as LuceneLRUHashMap
import org.apache.lucene.facet.taxonomy.writercache.LruTaxonomyWriterCache as LuceneLruTaxonomyWriterCache
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneFacetQueuesCachesAndRangesParityTest {

    @Test
    fun facetLabelLongHashCodeAndQueuesMatchLucene106() {
        val paths = listOf(
            emptyList(),
            listOf("a"),
            listOf("category", "books", "scifi"),
            listOf("日本語", "階層", "パス"),
        )
        for (p in paths) {
            val l = LuceneFacetLabel(*p.toTypedArray())
            val k = KuceneFacetLabel(p)
            assertEquals(l.longHashCode(), k.longHashCode())
        }

        val intInputs = listOf(5 to 10, 2 to 30, 8 to 20, 1 to 30, 4 to 20, 7 to 40)
        val lIntQ = LuceneTopOrdAndIntQueue(3)
        val kIntQ = KuceneTopOrdAndIntQueue(3)
        for ((ord, v) in intInputs) {
            val le = lIntQ.newOrdAndValue() as LuceneTopOrdAndIntQueue.OrdAndInt
            le.ord = ord; le.value = v
            lIntQ.insertWithOverflow(le)

            val ke = kIntQ.newOrdAndValue() as KuceneTopOrdAndIntQueue.OrdAndInt
            ke.ord = ord; ke.value = v
            kIntQ.insertWithOverflow(ke)
        }
        assertEquals(lIntQ.size(), kIntQ.size())
        while (lIntQ.size() > 0) {
            val le = lIntQ.pop()
            val ke = kIntQ.pop()!!
            assertEquals(le.ord, ke.ord)
            assertEquals(le.value, ke.getValue())
        }

        val floatInputs = listOf(5 to 1.25f, 2 to 3.5f, 8 to 2.0f, 1 to 3.5f, 7 to 4.75f)
        val lFloatQ = LuceneTopOrdAndFloatQueue(3)
        val kFloatQ = KuceneTopOrdAndFloatQueue(3)
        for ((ord, v) in floatInputs) {
            val le = lFloatQ.newOrdAndValue() as LuceneTopOrdAndFloatQueue.OrdAndFloat
            le.ord = ord; le.value = v
            lFloatQ.insertWithOverflow(le)

            val ke = kFloatQ.newOrdAndValue() as KuceneTopOrdAndFloatQueue.OrdAndFloat
            ke.ord = ord; ke.value = v
            kFloatQ.insertWithOverflow(ke)
        }
        while (lFloatQ.size() > 0) {
            val le = lFloatQ.pop()
            val ke = kFloatQ.pop()!!
            assertEquals(le.ord, ke.ord)
            assertEquals(le.value, ke.getValue())
        }
    }

    @Test
    fun longRangeCountersMatchLucene106LongRangeFacetCounts() {
        val rangeSets = listOf(
            listOf(
                Triple("low", 0L, 10L),
                Triple("mid", 20L, 30L),
                Triple("high", 40L, 100L),
            ),
            listOf(
                Triple("r1", 0L, 25L),
                Triple("r2", 15L, 50L),
                Triple("point", 20L, 20L),
            ),
        )
        val singleDocs = listOf(5L, 10L, 15L, 20L, 25L, 50L, 200L)
        val multiDocs = listOf(
            listOf(1L, 10L, 20L, 22L),
            listOf(12L, 14L),
            listOf(20L, 45L, 90L),
        )

        for (specs in rangeSets) {
            val lRanges = specs.map { (name, lo, hi) -> LuceneLongRange(name, lo, true, hi, true) }.toTypedArray()
            val kRanges = specs.map { (name, lo, hi) -> KuceneLongRange(name, lo, true, hi, true) }.toTypedArray()

            // Single-valued comparison against Lucene LongRangeFacetCounts
            ByteBuffersDirectory().use { dir ->
                IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                    for (v in singleDocs) {
                        w.addDocument(Document().apply { add(NumericDocValuesField("v", v)) })
                    }
                }
                DirectoryReader.open(dir).use { r ->
                    val fc = FacetsCollectorManager.search(IndexSearcher(r), MatchAllDocsQuery(), 10, FacetsCollectorManager()).facetsCollector
                    val lCounts = LuceneLongRangeFacetCounts("v", fc, *lRanges).getAllChildren("v")
                    val kBuf = IntArray(kRanges.size)
                    val kCounter = KuceneLongRangeCounter.create(kRanges, kBuf)
                    for (v in singleDocs) kCounter.addSingleValued(v)
                    kCounter.finish()
                    assertContentEquals(lCounts.labelValues.map { it.value.toInt() }.toIntArray(), kBuf)
                }
            }

            // Multi-valued comparison against Lucene LongRangeFacetCounts
            ByteBuffersDirectory().use { dir ->
                IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                    for (vals in multiDocs) {
                        w.addDocument(
                            Document().apply {
                                for (v in vals) add(SortedNumericDocValuesField("v", v))
                            },
                        )
                    }
                }
                DirectoryReader.open(dir).use { r ->
                    val fc = FacetsCollectorManager.search(IndexSearcher(r), MatchAllDocsQuery(), 10, FacetsCollectorManager()).facetsCollector
                    val lCounts = LuceneLongRangeFacetCounts("v", fc, *lRanges).getAllChildren("v")
                    val kBuf = IntArray(kRanges.size)
                    val kCounter = KuceneLongRangeCounter.create(kRanges, kBuf)
                    for (vals in multiDocs) {
                        kCounter.startMultiValuedDoc()
                        for (v in vals) kCounter.addMultiValued(v)
                        kCounter.endMultiValuedDoc()
                    }
                    kCounter.finish()
                    assertContentEquals(lCounts.labelValues.map { it.value.toInt() }.toIntArray(), kBuf)
                }
            }
        }
    }

    @Test
    fun lruHashMapAndTaxonomyWriterCacheMatchLucene106() {
        val lMap = LuceneLRUHashMap<String, Int>(3)
        val kMap = KuceneLRUHashMap<String, Int>(3)
        for ((op, key, v) in listOf(
            Triple("put", "a", 1),
            Triple("put", "b", 2),
            Triple("put", "c", 3),
            Triple("get", "a", 0),
            Triple("put", "d", 4),
            Triple("get", "c", 0),
            Triple("put", "e", 5),
        )) {
            if (op == "put") {
                assertEquals(lMap.put(key, v), kMap.put(key, v))
            } else {
                assertEquals(lMap[key], kMap[key])
            }
            assertEquals(lMap.keys.toList(), kMap.keys.toList())
        }

        for ((lType, kType) in listOf(
            LuceneLruTaxonomyWriterCache.LRUType.LRU_STRING to KuceneLruTaxonomyWriterCache.LRUType.LRU_STRING,
            LuceneLruTaxonomyWriterCache.LRUType.LRU_HASHED to KuceneLruTaxonomyWriterCache.LRUType.LRU_HASHED,
        )) {
            val lCache = LuceneLruTaxonomyWriterCache(6, lType)
            val kCache = KuceneLruTaxonomyWriterCache(6, kType)
            for (i in 0 until 12) {
                val p = arrayOf("dim", "val$i")
                val lp = LuceneFacetLabel(*p)
                val kp = KuceneFacetLabel(*p)
                assertEquals(lCache.put(lp, i), kCache.put(kp, i))
                if (i >= 2) {
                    val warm = arrayOf("dim", "val${i - 2}")
                    assertEquals(lCache.get(LuceneFacetLabel(*warm)), kCache.get(KuceneFacetLabel(*warm)))
                }
                assertEquals(lCache.size(), kCache.size())
                assertEquals(lCache.isFull, kCache.isFull())
            }
            for (i in 0 until 12) {
                val p = arrayOf("dim", "val$i")
                assertEquals(lCache.get(LuceneFacetLabel(*p)), kCache.get(KuceneFacetLabel(*p)))
            }
            lCache.close()
            kCache.close()
        }
    }
}
