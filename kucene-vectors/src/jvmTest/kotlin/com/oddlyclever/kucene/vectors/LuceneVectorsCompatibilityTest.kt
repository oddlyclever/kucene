package com.oddlyclever.kucene.vectors

import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StoredField as LuceneStoredField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.KnnFloatVectorQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneVectorsCompatibilityTest {
    @Test
    fun similarityFunctionsMatchLuceneVectorSimilarityFunction() {
        val pairs = listOf(
            floatArrayOf(1.0f, 0.0f, 0.0f) to floatArrayOf(0.8f, 0.6f, 0.0f),
            floatArrayOf(0.6f, 0.8f, 0.0f) to floatArrayOf(-0.6f, 0.8f, 0.0f),
            floatArrayOf(0.2f, -0.5f, 0.8f) to floatArrayOf(0.4f, 0.1f, -0.9f),
        )
        val mapping = listOf(
            VectorSimilarity.Euclidean to VectorSimilarityFunction.EUCLIDEAN,
            VectorSimilarity.DotProduct to VectorSimilarityFunction.DOT_PRODUCT,
            VectorSimilarity.Cosine to VectorSimilarityFunction.COSINE,
            VectorSimilarity.MaximumInnerProduct to VectorSimilarityFunction.MAXIMUM_INNER_PRODUCT,
        )

        for ((a, b) in pairs) {
            for ((kSim, lSim) in mapping) {
                val expected = lSim.compare(a, b)
                val actual = kSim.compare(a, b)
                assertTrue(
                    abs(expected - actual) < 1e-5f,
                    "Score mismatch for $kSim: expected=$expected actual=$actual",
                )
            }
        }
    }

    @Test
    fun hnswSearchTopKAndScoresMatchLuceneKnnFloatVectorQuery() {
        val vectors = listOf(
            floatArrayOf(1.0f, 0.0f, 0.0f, 0.0f),
            floatArrayOf(0.9f, 0.4358899f, 0.0f, 0.0f),
            floatArrayOf(0.0f, 1.0f, 0.0f, 0.0f),
            floatArrayOf(0.0f, 0.0f, 1.0f, 0.0f),
            floatArrayOf(0.0f, 0.0f, 0.0f, 1.0f),
            floatArrayOf(0.5f, 0.5f, 0.5f, 0.5f),
        )
        val query = floatArrayOf(0.98f, 0.1989975f, 0.0f, 0.0f)

        val kIndex = HnswVectorIndex(dimensions = 4, similarity = VectorSimilarity.Cosine)
        vectors.forEachIndexed { idx, vec -> kIndex.add(idx, vec) }
        val kHits = kIndex.search(query, topK = 3)

        ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig()).use { writer ->
                vectors.forEachIndexed { idx, vec ->
                    val doc = LuceneDocument()
                    doc.add(LuceneStoredField("id", idx))
                    doc.add(KnnFloatVectorField("vec", vec, VectorSimilarityFunction.COSINE))
                    writer.addDocument(doc)
                }
                writer.commit()
            }

            DirectoryReader.open(dir).use { reader ->
                val searcher = IndexSearcher(reader)
                val lHits = searcher.search(KnnFloatVectorQuery("vec", query, 3), 3)
                val stored = searcher.storedFields()

                assertEquals(lHits.scoreDocs.size, kHits.scoreDocs.size)
                val lIds = lHits.scoreDocs.map { stored.document(it.doc).getField("id").numericValue().toInt() }
                val kIds = kHits.scoreDocs.map { it.docId }
                assertEquals(lIds, kIds)

                for (i in lHits.scoreDocs.indices) {
                    val lScore = lHits.scoreDocs[i].score.toDouble()
                    val kScore = kHits.scoreDocs[i].score
                    assertTrue(
                        abs(lScore - kScore) < 1e-5,
                        "Score mismatch at rank $i: expected=$lScore actual=$kScore",
                    )
                }
            }
        }
    }

    @Test
    fun hnswRecallOnClusteredDataMatchesLucene() {
        val dims = 16
        val random = Random(7)
        val centroids = List(20) { FloatArray(dims) { random.nextFloat() * 2f - 1f } }
        fun near(center: FloatArray) = FloatArray(dims) { center[it] + (random.nextFloat() - 0.5f) * 0.2f }
        val vectors = List(3000) { near(centroids[it % centroids.size]) }
        val queries = List(50) { near(centroids[random.nextInt(centroids.size)]) }
        val k = 10

        fun exactTopK(query: FloatArray): Set<Int> = vectors.indices
            .sortedByDescending { VectorSimilarity.Euclidean.compare(query, vectors[it]) }
            .take(k)
            .toSet()
        val truth = queries.map(::exactTopK)

        val kIndex = HnswVectorIndex(dimensions = dims, similarity = VectorSimilarity.Euclidean)
        vectors.forEachIndexed { id, vec -> kIndex.add(id, vec) }
        val kRecall = queries.indices.sumOf { q ->
            kIndex.search(queries[q], k).scoreDocs.count { it.docId in truth[q] }
        }.toDouble() / (queries.size * k)

        val lRecall = ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig()).use { writer ->
                vectors.forEachIndexed { id, vec ->
                    val doc = LuceneDocument()
                    doc.add(LuceneStoredField("id", id))
                    doc.add(KnnFloatVectorField("vec", vec, VectorSimilarityFunction.EUCLIDEAN))
                    writer.addDocument(doc)
                }
                writer.forceMerge(1)
            }
            DirectoryReader.open(dir).use { reader ->
                val searcher = IndexSearcher(reader)
                val stored = searcher.storedFields()
                queries.indices.sumOf { q ->
                    searcher.search(KnnFloatVectorQuery("vec", queries[q], k), k).scoreDocs.count {
                        stored.document(it.doc).getField("id").numericValue().toInt() in truth[q]
                    }
                }.toDouble() / (queries.size * k)
            }
        }

        println("HNSW recall@$k on clustered data: kucene=$kRecall lucene=$lRecall")
        assertTrue(kRecall >= 0.9, "Kucene recall@$k too low: $kRecall (lucene=$lRecall)")
        assertTrue(kRecall >= lRecall - 0.05, "Kucene recall@$k $kRecall trails Lucene's $lRecall")
    }
}
