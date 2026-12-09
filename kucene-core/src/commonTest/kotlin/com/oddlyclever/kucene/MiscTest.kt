package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class MiscTest {
    @Test
    fun sweetSpotSimilarityPlateauBaselineAndHyperbolicWork() {
        val sim = SweetSpotSimilarity().apply {
            setLengthNormFactors(min = 3, max = 6, steepness = 0.5f)
            setBaselineTfFactors(base = 1.5f, min = 2.0f)
        }
        // Lengths 3..6 sit on the plateau (norm == 1.0f); shorter/longer lengths decay.
        assertEquals(1.0f, sim.lengthNorm(3), 1e-6f)
        assertEquals(1.0f, sim.lengthNorm(5), 1e-6f)
        assertEquals(1.0f, sim.lengthNorm(6), 1e-6f)
        assertTrue(sim.lengthNorm(2) < 1.0f)
        assertTrue(sim.lengthNorm(10) < 1.0f)

        assertEquals(0.0f, sim.baselineTf(0.0f))
        assertEquals(1.5f, sim.baselineTf(1.0f), 1e-6f)
        assertEquals(1.5f, sim.baselineTf(2.0f), 1e-6f)
        assertTrue(sim.baselineTf(5.0f) > 1.5f)

        val hyper = object : SweetSpotSimilarity() {
            init {
                setLengthNormFactors(2, 4, 0.5f)
                setHyperbolicTfFactors(0.5f, 2.5f, 1.4, 3.0f)
            }

            override fun tf(freq: Float): Float = hyperbolicTf(freq)
        }
        assertTrue(hyper.tf(1.0f) < hyper.tf(3.0f))
        assertTrue(hyper.tf(3.0f) < hyper.tf(10.0f))
        assertTrue(hyper.tf(100.0f) <= 2.5001f)

        val index = InMemoryIndex()
        index.addDocument(Document.of(TextField("body", "kotlin search"))) // len 2 (< plateau 3)
        index.addDocument(Document.of(TextField("body", "kotlin search engine index"))) // len 4 (in plateau 3..6)
        index.addDocument(Document.of(TextField("body", "kotlin search engine index postings terms vector bm25"))) // len 8 (> 6)

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader, similarity = sim)
            val hits = searcher.search(TermQuery("body", "kotlin"), topN = 3)
            assertEquals(3, hits.totalHits)
            // Plateau doc (id=1) beats both shorter (id=0) and longer (id=2) docs with same tf=1.
            assertEquals(1, hits.scoreDocs[0].docId)
        }
    }

    @Test
    fun highFreqTermsAggregatesAndSorts() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(TextField("body", "alpha beta alpha alpha"), TextField("title", "zeta")))
        index.addDocument(Document.of(TextField("body", "alpha gamma beta"), TextField("title", "zeta alpha")))
        index.addDocument(Document.of(TextField("body", "beta delta"), TextField("title", "eta")))

        index.asReader().use { reader ->
            val byDf = HighFreqTerms.getHighFreqTerms(reader, numTerms = 2, field = "body", HighFreqTerms.DOC_FREQ_COMPARATOR)
            assertEquals(listOf("beta", "alpha"), byDf.map { it.term })
            assertEquals(3, byDf[0].docFreq)

            val byTtf = HighFreqTerms.getHighFreqTerms(reader, numTerms = 2, field = "body", HighFreqTerms.TOTAL_TERM_FREQ_COMPARATOR)
            assertEquals(listOf("alpha", "beta"), byTtf.map { it.term })
            assertEquals(4L, byTtf[0].totalTermFreq)

            val allFields = HighFreqTerms.getHighFreqTerms(reader, numTerms = 10, field = null)
            assertTrue(allFields.any { it.field == "title" && it.term == "zeta" && it.docFreq == 2 })

            assertFailsWith<IllegalArgumentException> {
                HighFreqTerms.getHighFreqTerms(reader, 5, "missing")
            }
        }
        InMemoryIndex().asReader().use { empty ->
            assertFailsWith<IllegalArgumentException> {
                HighFreqTerms.getHighFreqTerms(empty, 5, null)
            }
        }
    }

    @Test
    fun docValuesStatsAndDiversifiedTopDocsWork() {
        val index = InMemoryIndex()
        // Add 6 docs across 2 groups (group 1 dominates top relevance scores unless capped)
        index.addDocument(Document.of(TextField("body", "kotlin kotlin kotlin"), NumericDocValuesField("group", 1L), NumericDocValuesField("price", 10L), DoubleDocValuesField("rating", 4.5), SortedDocValuesField("tier", "gold")))
        index.addDocument(Document.of(TextField("body", "kotlin kotlin"), NumericDocValuesField("group", 1L), NumericDocValuesField("price", 20L), DoubleDocValuesField("rating", 3.5), SortedDocValuesField("tier", "silver")))
        index.addDocument(Document.of(TextField("body", "kotlin search"), NumericDocValuesField("group", 1L), NumericDocValuesField("price", 30L), DoubleDocValuesField("rating", 2.5), SortedDocValuesField("tier", "bronze")))
        index.addDocument(Document.of(TextField("body", "kotlin engine"), NumericDocValuesField("group", 2L), NumericDocValuesField("price", 40L), DoubleDocValuesField("rating", 5.0), SortedDocValuesField("tier", "alpha")))
        index.addDocument(Document.of(TextField("body", "kotlin"), NumericDocValuesField("group", 2L))) // missing price, rating, tier
        index.addDocument(Document.of(TextField("body", "other"), NumericDocValuesField("group", 3L), NumericDocValuesField("price", 999L)))

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            val longStats = DocValuesStatsCollector.collect(searcher, TermQuery("body", "kotlin"), DocValuesStats.LongDocValuesStats("price"))
            assertEquals(4, longStats.count)
            assertEquals(1, longStats.missing)
            assertEquals(10L, longStats.min)
            assertEquals(40L, longStats.max)
            assertEquals(100L, longStats.sum())
            assertEquals(25.0, longStats.mean, 1e-9)
            assertTrue(abs(longStats.variance() - 125.0) < 1e-9)

            val dblStats = DocValuesStatsCollector.collect(searcher, TermQuery("body", "kotlin"), DocValuesStats.DoubleDocValuesStats("rating"))
            assertEquals(4, dblStats.count)
            assertEquals(1, dblStats.missing)
            assertEquals(2.5, dblStats.min, 1e-9)
            assertEquals(5.0, dblStats.max, 1e-9)
            assertEquals(15.5, dblStats.sum(), 1e-9)

            val strStats = DocValuesStatsCollector.collect(searcher, TermQuery("body", "kotlin"), DocValuesStats.SortedDocValuesStats("tier"))
            assertEquals(4, strStats.count)
            assertEquals(1, strStats.missing)
            assertEquals("alpha", strStats.min)
            assertEquals("silver", strStats.max)

            // Test merge across two shard stats
            val shardA = DocValuesStats.LongDocValuesStats("price")
            val shardB = DocValuesStats.LongDocValuesStats("price")
            DocValuesStatsCollector.collect(searcher, TermQuery("body", "search"), shardA)
            DocValuesStatsCollector.collect(searcher, TermQuery("body", "engine"), shardB)
            shardA.merge(shardB)
            assertEquals(2, shardA.count)
            assertEquals(70L, shardA.sum())
            assertEquals(35.0, shardA.mean, 1e-9)

            // DiversifiedTopDocsCollector: cap 2 hits per group out of 4 total requested
            val collector = DiversifiedTopDocsCollector.byNumericField(numHits = 4, maxHitsPerKey = 2, field = "group")
            val div = collector.collect(searcher, TermQuery("body", "kotlin"))
            assertEquals(5, div.totalHits)
            assertEquals(4, div.scoreDocs.size)
            assertEquals(2, div.scoreDocs.count { it.key == 1L })
            assertEquals(2, div.scoreDocs.count { it.key == 2L })
            // Verify descending score order
            for (i in 1 until div.scoreDocs.size) {
                assertTrue(div.scoreDocs[i - 1].score >= div.scoreDocs[i].score)
            }
        }
    }
}
