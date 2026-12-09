package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.MultiReader
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class MiscAndFacetExtrasTest {

    @Test
    fun facetQueryAndMultiFacetQueryBuildExpectedQueries() {
        val qDefault = FacetQuery("category", "books", "fiction")
        assertEquals(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, qDefault.field)
        assertEquals(FacetsConfig.pathToString(listOf("category", "books", "fiction")), qDefault.term)

        val cfg = FacetsConfig().apply { setIndexFieldName("category", "cat_facets") }
        val qCustom = FacetQuery(cfg, "category", "music")
        assertEquals("cat_facets", qCustom.field)
        assertEquals(FacetsConfig.pathToString(listOf("category", "music")), qCustom.term)

        val multi = MultiFacetQuery(cfg, "category", listOf("books", "fiction"), listOf("music"))
        assertEquals("cat_facets", multi.field)
        assertEquals(
            setOf(
                FacetsConfig.pathToString(listOf("category", "books", "fiction")),
                FacetsConfig.pathToString(listOf("category", "music")),
            ),
            multi.terms,
        )
    }

    @Test
    fun dynamicRangeUtilComputesEquiWeightBucketsAndHandlesEdgeCases() {
        assertEquals(
            emptyList(),
            DynamicRangeUtil.computeDynamicNumericRanges(LongArray(0), LongArray(0), topN = 3),
        )
        val vals = longArrayOf(30, 10, 20, 20, 40)
        val weights = longArrayOf(30, 10, 10, 20, 30)
        val buckets = DynamicRangeUtil.computeDynamicNumericRanges(vals, weights, topN = 3)
        // Sorted pairs: (10,10), (20,10), (20,20), (30,30), (40,30), totalWeight=100, target=33.333...
        assertEquals(2, buckets.size)
        assertEquals(DynamicRangeInfo(3, 40L, 10L, 20L, (10 + 20 + 20) / 3.0), buckets[0])
        assertEquals(DynamicRangeInfo(2, 60L, 30L, 40L, 35.0), buckets[1])

        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), NumericDocValuesField("price", 10L), NumericDocValuesField("weight", 5L))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), NumericDocValuesField("price", 50L), NumericDocValuesField("weight", 0L)))) // zero weight skipped
            addDocument(Document(listOf(StringField("id", "2", stored = true), NumericDocValuesField("price", 20L), NumericDocValuesField("weight", 5L))))
            addDocument(Document(listOf(StringField("id", "3", stored = true), NumericDocValuesField("price", 30L), NumericDocValuesField("weight", 10L))))
        }
        val fromIndex = DynamicRangeUtil.computeDynamicRanges(
            searcher = IndexSearcher(index.asReader()),
            field = "price",
            weightField = "weight",
            topN = 2,
        )
        assertEquals(2, fromIndex.size)
        assertEquals(DynamicRangeInfo(2, 10L, 10L, 20L, 15.0), fromIndex[0])
        assertEquals(DynamicRangeInfo(1, 10L, 30L, 30L, 30.0), fromIndex[1])

        assertFailsWith<IllegalArgumentException> {
            DynamicRangeUtil.computeDynamicNumericRanges(
                longArrayOf(1, 2),
                longArrayOf(Long.MAX_VALUE, 1L),
                topN = 2,
            )
        }
    }

    @Test
    fun humanReadableQueryMemoryAccountingAndGetTermInfoWork() {
        val seg1 = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("body", "lucene kucene lucene"))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("body", "search engine"))))
        }
        val seg2 = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "2", stored = true), TextField("body", "lucene rocks"))))
        }
        val reader = MultiReader(listOf(seg1.asReader(), seg2.asReader()))
        val searcher = IndexSearcher(reader)

        val inner = TermQuery("body", "lucene")
        val hr1 = HumanReadableQuery(inner, "brandSearch")
        val hr2 = HumanReadableQuery(inner, "otherLabel")
        assertEquals("brandSearch:$inner", hr1.toString())
        assertEquals(hr1, hr2) // Lucene equals ignores description
        assertNotEquals<Query>(inner, hr1)

        val hits = searcher.search(hr1, 10)
        assertEquals(2, hits.totalHits)
        assertEquals(setOf(0, 2), hits.scoreDocs.map { it.docId }.toSet())
        assertTrue(searcher.explain(hr1, 0).isMatch)
        assertTrue(searcher.matches(hr1, 0) != null)

        // Memory tracker & bitset collector
        val tracker = CollectorMemoryTracker("docs", 1_024L)
        val collector = MemoryAccountingBitsetCollector(tracker)
        val bits = collector.collect(searcher, hr1)
        assertTrue(bits.get(0))
        assertTrue(!bits.get(1))
        assertTrue(bits.get(2))
        assertEquals(2, bits.cardinality())
        assertTrue(tracker.getBytes() > 0L)

        assertFailsWith<IllegalStateException> {
            CollectorMemoryTracker("tiny", 8L).updateBytes(16L)
        }
        assertFailsWith<IllegalStateException> {
            CollectorMemoryTracker("neg", 128L).updateBytes(-1L)
        }

        // GetTermInfo across segments
        val info = GetTermInfo.getTermInfo(reader, "body", "lucene")
        assertEquals(2, info.docFreq)
        assertEquals(3L, info.totalTermFreq)
        assertTrue(info.format().contains("totalTF = 3"))
        assertEquals(TermInfo("body", "missing", 0, 0L), GetTermInfo.getTermInfo(reader, "body", "missing"))
        assertTrue(abs(searcher.search(hr1, 10).scoreDocs.first().score - searcher.search(inner, 10).scoreDocs.first().score) < 1e-6)
    }
}
