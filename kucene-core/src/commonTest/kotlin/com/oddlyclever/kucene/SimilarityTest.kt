package com.oddlyclever.kucene

import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SimilarityTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "red car"))))
        addDocument(Document(listOf(TextField("body", "red red boat"))))
        addDocument(Document(listOf(TextField("body", "blue boat"))))
        addDocument(Document(listOf(TextField("body", "green"))))
    }

    private fun scores(similarity: Similarity, query: Query) =
        IndexSearcher(index.asReader(), similarity = similarity).search(query, 10).scoreDocs.associate { it.docId to it.score.toDouble() }

    @Test
    fun booleanSimilarityScoresTheBoost() {
        assertEquals(mapOf(0 to 1.0, 1 to 1.0), scores(BooleanSimilarity(), TermQuery("body", "red")))
        assertEquals(mapOf(0 to 2.0, 1 to 2.0), scores(BooleanSimilarity(), BoostQuery(TermQuery("body", "red"), 2f)))
    }

    @Test
    fun classicSimilarityIsTfIdf() {
        val idf = (ln(5.0 / 3.0) + 1.0).toFloat()
        val norm3 = (1.0 / sqrt(3.0)).toFloat()
        val expected = (sqrt(2.0).toFloat() * idf * norm3).toDouble()
        assertEquals(expected, scores(ClassicSimilarity(), TermQuery("body", "red")).getValue(1), 1e-6)
    }

    @Test
    fun otherModelsRankAndExplainConsistently() {
        for (sim in listOf(LMDirichletSimilarity(), LMJelinekMercerSimilarity(0.5f), DFRSimilarity(BasicModel.In, AfterEffect.L, Normalization.H2()),
            IBSimilarity(Distribution.LL, Lambda.DF, Normalization.H1()), AxiomaticSimilarity.F2LOG())) {
            val searcher = IndexSearcher(index.asReader(), similarity = sim)
            val hits = searcher.search(TermQuery("body", "red"), 10).scoreDocs
            assertEquals(setOf(0, 1), hits.map { it.docId }.toSet(), "$sim")
            for (h in hits) assertEquals(h.score.toDouble(), searcher.explain(TermQuery("body", "red"), h.docId).value, "$sim explain")
            assertTrue(searcher.similarity === sim)
        }
    }
}
