package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class KuceneVectorsTest {
    @Test
    fun similarityMetricsValidateInputsAndRankAsExpected() {
        val a = floatArrayOf(1f, 0f, 0f)
        val b = floatArrayOf(1f, 0f, 0f)
        val c = floatArrayOf(0f, 1f, 0f)

        for (sim in VectorSimilarity.entries) {
            assertTrue(sim.compare(a, b) > sim.compare(a, c), "Expected identical closer than orthogonal for $sim")
        }

        assertFailsWith<IllegalArgumentException> {
            VectorSimilarity.Cosine.compare(floatArrayOf(1f, 0f), floatArrayOf(1f, 0f, 0f))
        }
        assertFailsWith<IllegalArgumentException> {
            VectorSimilarity.Cosine.compare(floatArrayOf(0f, 0f), floatArrayOf(1f, 0f))
        }
        assertFailsWith<IllegalArgumentException> {
            VectorSimilarity.Euclidean.compare(floatArrayOf(Float.NaN, 0f), floatArrayOf(1f, 0f))
        }
    }

    @Test
    fun hnswVectorIndexRecallsNearestClusterAndFusesWithBm25() {
        val textIndex = InMemoryIndex()
        val vectorIndex = HnswVectorIndex(dimensions = 4, similarity = VectorSimilarity.Cosine)

        val docs = listOf(
            Triple("socket timeout retry", floatArrayOf(0.95f, 0.05f, 0.0f, 0.0f), 0),
            Triple("network connection dropped", floatArrayOf(0.88f, 0.12f, 0.0f, 0.0f), 1),
            Triple("database deadlock transaction", floatArrayOf(0.0f, 0.1f, 0.95f, 0.05f), 2),
            Triple("cache eviction policy lru", floatArrayOf(0.0f, 0.0f, 0.1f, 0.99f), 3),
        )

        for ((text, vec, expectedId) in docs) {
            val id = textIndex.addDocument(
                Document.of(
                    StringField("id", "doc-$expectedId"),
                    TextField("body", text),
                ),
            )
            assertEquals(expectedId, id)
            vectorIndex.add(id, vec)
        }

        val vecHits = vectorIndex.search(floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f), topK = 2)
        assertEquals(listOf(0, 1), vecHits.scoreDocs.map { it.docId })

        val bm25Hits = textIndex.search(TermQuery("body", "timeout"), topN = 2)
        val hybrid = fuseReciprocalRank(bm25Hits, vecHits, topN = 3)
        assertEquals(0, hybrid.scoreDocs.first().docId)
        assertTrue(hybrid.scoreDocs[0].score > hybrid.scoreDocs[1].score)
    }

    @Test
    fun duplicateDocIdIsRejected() {
        val index = HnswVectorIndex(dimensions = 2)
        index.add(7, floatArrayOf(1f, 0f))
        assertFailsWith<IllegalArgumentException> { index.add(7, floatArrayOf(0f, 1f)) }
        assertEquals(1, index.size)
    }

    @Test
    fun searchFindsExactNeighboursInLargerGraph() {
        val index = HnswVectorIndex(dimensions = 3, similarity = VectorSimilarity.Euclidean)
        for (i in 0 until 500) index.add(i, floatArrayOf(i.toFloat(), (i % 7).toFloat(), 0f))
        val hits = index.search(floatArrayOf(250f, 5f, 0f), topK = 3)
        assertEquals(250, hits.scoreDocs.first().docId)
        assertEquals(3, hits.scoreDocs.map { it.docId }.distinct().size)
    }
}
