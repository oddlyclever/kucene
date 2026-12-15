package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class HybridFusionAndVectorSimilarityTest {

    @Test
    fun bayesianScoreQueryEstimatorAndLogOddsFusionWork() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("title", "alpha"), TextField("body", "lucene search engine alpha"))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("title", "beta"), TextField("body", "lucene lucene lucene search"))))
            addDocument(Document(listOf(StringField("id", "2", stored = true), TextField("title", "gamma"), TextField("body", "search gamma delta"))))
            addDocument(Document(listOf(StringField("id", "3", stored = true), TextField("title", "alpha beta"), TextField("body", "unrelated tokens"))))
        }
        val reader = index.asReader()
        val searcher = IndexSearcher(reader)

        // BayesianScoreQuery calibrates raw BM25 scores into (0, 1) probabilities
        val rawQ = TermQuery("body", "lucene")
        val calQ = BayesianScoreQuery(rawQ, alpha = 1.5f, beta = 0.5f, baseRate = 0.25f)
        val calHits = searcher.search(calQ, 10)
        assertEquals(2, calHits.totalHits)
        assertEquals(listOf(1, 0), calHits.scoreDocs.map { it.docId })
        assertTrue(calHits.scoreDocs.all { it.score > 0.0 && it.score < 1.0 })
        assertEquals(calHits.scoreDocs.map { it.docId }, index.search(calQ, 10).scoreDocs.map { it.docId })

        // BoostQuery propagates into BayesianScoreQuery before sigmoid calibration
        val boostedCal = searcher.search(BoostQuery(calQ, 2.5f), 10)
        assertTrue(boostedCal.scoreDocs[0].score > calHits.scoreDocs[0].score)
        assertTrue(boostedCal.scoreDocs[0].score < 1.0)

        val calExpl = searcher.explain(calQ, 1)
        assertTrue(calExpl.isMatch)
        assertTrue(calExpl.details.any { it.description.contains("baseRate") })
        assertFalse(searcher.explain(calQ, 2).isMatch)

        assertFailsWith<IllegalArgumentException> { BayesianScoreQuery(rawQ, 0f, 0f) }
        assertFailsWith<IllegalArgumentException> { BayesianScoreQuery(rawQ, 1f, Float.NaN) }
        assertFailsWith<IllegalArgumentException> { BayesianScoreQuery(rawQ, 1f, 0f, 1.0f) }

        // BayesianScoreEstimator is deterministic for a given seed and falls back on empty fields
        val p1 = BayesianScoreEstimator.estimate(searcher, "body", nSamples = 4, tokensPerQuery = 2, seed = 99L)
        val p2 = BayesianScoreEstimator.estimate(searcher, "body", nSamples = 4, tokensPerQuery = 2, seed = 99L)
        assertEquals(p1, p2)
        assertTrue(p1.alpha > 0f && p1.beta.isFinite() && p1.baseRate in 1e-6f..0.5f)
        assertEquals(
            BayesianScoreEstimator.Parameters(1.0f, 0.0f, 0.01f),
            BayesianScoreEstimator.estimate(searcher, "missing_field"),
        )
        assertFailsWith<IllegalArgumentException> { BayesianScoreEstimator.estimate(searcher, "body", nSamples = 0) }
        assertFailsWith<IllegalArgumentException> { BayesianScoreEstimator.estimate(searcher, "body", tokensPerQuery = 0) }

        // LogOddsFusionQuery combines multiple probability signals cleanly
        val signalA = BayesianScoreQuery(TermQuery("body", "lucene"), alpha = 1.0f, beta = 0.2f)
        val signalB = BayesianScoreQuery(TermQuery("title", "alpha"), alpha = 1.0f, beta = 0.2f)
        val uniformFusion = LogOddsFusionQuery(listOf(signalA, signalB))
        val fusedHits = searcher.search(uniformFusion, 10)
        // doc 0 matches both signals, so it outranks doc 1 and doc 3 which match only one
        assertEquals(0, fusedHits.scoreDocs.first().docId)
        assertEquals(3, fusedHits.totalHits)
        assertTrue(fusedHits.scoreDocs.all { it.score > 0.0 && it.score < 1.0 })

        val weightedFusion = LogOddsFusionQuery(
            clauses = listOf(signalA, signalB),
            alpha = 0.5f,
            weights = floatArrayOf(0.8f, 0.2f),
            logitMin = floatArrayOf(-2.0f, -2.0f),
            logitMax = floatArrayOf(4.0f, 4.0f),
        )
        val weightedHits = searcher.search(weightedFusion, 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        // Weight heavily favors signalA ("body:lucene" in doc 1 > "title:alpha" in doc 3)
        assertTrue(weightedHits.getValue(1) > weightedHits.getValue(3))

        assertTrue(searcher.explain(uniformFusion, 0).isMatch)
        assertFalse(searcher.explain(uniformFusion, 2).isMatch)
        assertEquals(0, searcher.search(LogOddsFusionQuery(emptyList()), 10).totalHits)

        assertFailsWith<IllegalArgumentException> { LogOddsFusionQuery(listOf(signalA), alpha = 1.5f) }
        assertFailsWith<IllegalArgumentException> {
            LogOddsFusionQuery(listOf(signalA, signalB), weights = floatArrayOf(0.5f, 0.2f))
        }
        assertFailsWith<IllegalArgumentException> {
            LogOddsFusionQuery(listOf(signalA, signalB), weights = floatArrayOf(1.0f))
        }
    }

    @Test
    fun vectorSimilarityQueryConstructionAndValidation() {
        val fAdaptive = FloatVectorSimilarityQuery.adaptive(
            field = "vec",
            target = floatArrayOf(1f, 0f),
            resultSimilarity = 0.8f,
            decay = 0.7f,
        )
        val fExplicit = FloatVectorSimilarityQuery.explicit(
            field = "vec",
            target = floatArrayOf(1f, 0f),
            traversalSimilarity = 0.5f,
            resultSimilarity = 0.8f,
        )
        assertEquals(fAdaptive, fAdaptive.copy())
        assertNotEquals(fAdaptive, fExplicit)
        assertTrue(fAdaptive.toString().contains("FloatVectorSimilarityQuery"))

        val bAdaptive = ByteVectorSimilarityQuery.adaptive(
            field = "bvec",
            target = byteArrayOf(1, 2),
            resultSimilarity = 0.75f,
        )
        val bExplicit = ByteVectorSimilarityQuery.explicit(
            field = "bvec",
            target = byteArrayOf(1, 2),
            traversalSimilarity = 0.4f,
            resultSimilarity = 0.75f,
        )
        assertEquals(bAdaptive, ByteVectorSimilarityQuery.adaptive("bvec", byteArrayOf(1, 2), 0.75f))
        assertNotEquals(bAdaptive, bExplicit)
        assertTrue(bExplicit.toString().contains("ByteVectorSimilarityQuery"))

        // Empty InMemoryIndex returns no vector hits cleanly
        assertEquals(0, InMemoryIndex().search(fAdaptive, 5).totalHits)
        assertEquals(0, InMemoryIndex().search(bAdaptive, 5).totalHits)

        assertFailsWith<IllegalArgumentException> {
            FloatVectorSimilarityQuery.adaptive("vec", floatArrayOf(), 0.5f)
        }
        assertFailsWith<IllegalArgumentException> {
            FloatVectorSimilarityQuery.adaptive("vec", floatArrayOf(1f), Float.NaN)
        }
        assertFailsWith<IllegalArgumentException> {
            FloatVectorSimilarityQuery.adaptive("vec", floatArrayOf(1f), 0.5f, decay = 1.2f)
        }
        assertFailsWith<IllegalArgumentException> {
            FloatVectorSimilarityQuery.explicit("vec", floatArrayOf(1f), traversalSimilarity = 0.9f, resultSimilarity = 0.5f)
        }
        assertFailsWith<IllegalArgumentException> {
            ByteVectorSimilarityQuery.explicit("bvec", byteArrayOf(1), traversalSimilarity = 0.9f, resultSimilarity = 0.5f)
        }
    }

    private fun FloatVectorSimilarityQuery.copy(): FloatVectorSimilarityQuery =
        FloatVectorSimilarityQuery(field, target.copyOf(), resultSimilarity, decay, filter, traversalSimilarity)
}
