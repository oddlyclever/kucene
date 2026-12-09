package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.store.index.FloatVectorValues
import org.apache.lucene.index.FloatVectorValues as LuceneFloatVectorValues
import org.apache.lucene.sandbox.codecs.quantization.KMeans as LuceneKMeans
import org.apache.lucene.sandbox.codecs.quantization.SampleReader as LuceneSampleReader
import java.util.Random
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LuceneKMeansParityTest {

    private fun toLuceneValues(data: List<FloatArray>): LuceneFloatVectorValues {
        val dim = data[0].size
        return object : LuceneFloatVectorValues() {
            override fun dimension(): Int = dim
            override fun size(): Int = data.size
            override fun vectorValue(ord: Int): FloatArray = data[ord]
            override fun copy(): LuceneFloatVectorValues = this
        }
    }

    private fun toKuceneValues(data: List<FloatArray>): FloatVectorValues {
        val dim = data[0].size
        return object : FloatVectorValues() {
            override fun dimension(): Int = dim
            override fun size(): Int = data.size
            override fun vectorValue(ord: Int): FloatArray = data[ord]
            override fun ordToDoc(ord: Int): Int = ord
        }
    }

    @Test
    fun sampleReaderMatchesLucene10BitForBit() {
        for (seed in listOf(0L, 42L, 123456789L)) {
            assertContentEquals(
                LuceneSampleReader.reservoirSample(500, 64, seed),
                SampleReader.reservoirSample(500, 64, seed),
            )
            val origin = IntArray(80) { it * 3 + 5 }
            assertContentEquals(
                LuceneSampleReader.reservoirSampleFromArray(origin, 23, seed),
                SampleReader.reservoirSampleFromArray(origin, 23, seed),
            )
        }
    }

    @Test
    fun kMeansClusteringMatchesLucene10AcrossInitializersAndSimilarity() {
        val rng = Random(777L)
        val dim = 8
        val numVectors = 450
        val vectors = List(numVectors) { i ->
            val base = ((i % 4) * 5).toFloat()
            FloatArray(dim) { base + rng.nextFloat() * 0.5f }.also { v ->
                // Also test unnormalized & L2-normalized behavior safely.
                if (v[0] == 0f) v[0] = 0.01f
            }
        }
        val lv = toLuceneValues(vectors)
        val kv = toKuceneValues(vectors)

        fun assertKMeansParity(
            numClusters: Int,
            assign: Boolean,
            seed: Long,
            lMethod: LuceneKMeans.KmeansInitializationMethod,
            kMethod: KMeans.KmeansInitializationMethod,
            normalize: Boolean,
        ) {
            val lr = LuceneKMeans.cluster(lv, numClusters, assign, seed, lMethod, normalize, 5, 10, 400)
            val kr = KMeans.cluster(kv, numClusters, assign, seed, kMethod, normalize, 5, 10, 400)
            assertNotNull(lr)
            assertNotNull(kr)
            assertEquals(lr.centroids().size, kr.centroids.size)
            for (c in lr.centroids().indices) {
                for (d in 0 until dim) {
                    assertTrue(
                        abs(lr.centroids()[c][d] - kr.centroids[c][d]) < 1e-5f,
                        "Centroid mismatch at c=$c d=$d: lucene=${lr.centroids()[c][d]} kucene=${kr.centroids[c][d]}",
                    )
                }
            }
            if (assign) {
                assertContentEquals(lr.vectorCentroids(), kr.vectorCentroids)
            } else {
                assertNull(kr.vectorCentroids)
            }
        }

        // PLUS_PLUS + Euclidean
        assertKMeansParity(
            numClusters = 4,
            assign = true,
            seed = 42L,
            lMethod = LuceneKMeans.KmeansInitializationMethod.PLUS_PLUS,
            kMethod = KMeans.KmeansInitializationMethod.PLUS_PLUS,
            normalize = false,
        )
        // PLUS_PLUS + Cosine (spherical k-means)
        assertKMeansParity(
            numClusters = 4,
            assign = true,
            seed = 99L,
            lMethod = LuceneKMeans.KmeansInitializationMethod.PLUS_PLUS,
            kMethod = KMeans.KmeansInitializationMethod.PLUS_PLUS,
            normalize = true,
        )
        // RESERVOIR_SAMPLING without assignments
        assertKMeansParity(
            numClusters = 4,
            assign = false,
            seed = 123L,
            lMethod = LuceneKMeans.KmeansInitializationMethod.RESERVOIR_SAMPLING,
            kMethod = KMeans.KmeansInitializationMethod.RESERVOIR_SAMPLING,
            normalize = false,
        )

        // Small input (< 100*k) clamped to 1 centroid
        val small = vectors.take(50)
        val lSmall = LuceneKMeans.cluster(toLuceneValues(small), org.apache.lucene.index.VectorSimilarityFunction.EUCLIDEAN, 4)
        val kSmall = KMeans.cluster(toKuceneValues(small), VectorSimilarity.Euclidean, 4)
        assertNotNull(lSmall)
        assertNotNull(kSmall)
        assertEquals(lSmall.centroids().size, kSmall.centroids.size)
        assertContentEquals(lSmall.vectorCentroids(), kSmall.vectorCentroids)
    }
}
