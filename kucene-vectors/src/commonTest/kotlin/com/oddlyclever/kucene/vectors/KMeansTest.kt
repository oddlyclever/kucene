package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.store.index.FloatVectorValues
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class KMeansTest {

    private fun arrayValues(data: List<FloatArray>): FloatVectorValues = object : FloatVectorValues() {
        private val dim = if (data.isEmpty()) 0 else data[0].size
        override fun dimension(): Int = dim
        override fun size(): Int = data.size
        override fun vectorValue(ord: Int): FloatArray = data[ord]
        override fun ordToDoc(ord: Int): Int = ord
    }

    @Test
    fun reservoirSamplingDeterministicAndWithinBounds() {
        val s1 = SampleReader.reservoirSample(1000, 50, seed = 99L)
        val s2 = SampleReader.reservoirSample(1000, 50, seed = 99L)
        assertContentEquals(s1, s2)
        assertEquals(50, s1.toSet().size)
        assertTrue(s1.all { it in 0 until 1000 })

        val origin = IntArray(20) { it * 10 }
        assertContentEquals(origin, SampleReader.reservoirSampleFromArray(origin, 25, seed = 7L))
        val sub = SampleReader.reservoirSampleFromArray(origin, 8, seed = 7L)
        assertEquals(8, sub.toSet().size)
        assertTrue(sub.all { it in origin })

        val data = List(120) { i -> floatArrayOf(i.toFloat(), (i * 2).toFloat()) }
        val reader = SampleReader.createSampleReader(arrayValues(data), 16, seed = 11L)
        assertEquals(16, reader.size())
        assertEquals(2, reader.dimension())
        assertEquals(2 * Float.SIZE_BYTES, reader.getVectorByteLength())
        assertFailsWith<IllegalStateException> { reader.ordToDoc(0) }
        assertFailsWith<IllegalStateException> { reader.copy() }
    }

    @Test
    fun clustersWellSeparatedGroupsWithAllInitializers() {
        val centers = listOf(
            floatArrayOf(0f, 0f, 0f),
            floatArrayOf(20f, 0f, 0f),
            floatArrayOf(0f, 20f, 0f),
            floatArrayOf(20f, 20f, 0f),
        )
        val data = ArrayList<FloatArray>(400)
        for (i in 0 until 400) {
            val c = centers[i % 4]
            val jitter = ((i % 10) - 5) * 0.05f
            data += floatArrayOf(c[0] + jitter, c[1] - jitter, c[2] + jitter * 0.5f)
        }
        val values = arrayValues(data)

        for (method in KMeans.KmeansInitializationMethod.entries) {
            val res = KMeans.cluster(
                vectors = values,
                numClusters = 4,
                assignCentroidsToVectors = true,
                seed = 42L,
                initializationMethod = method,
                normalizeCenters = false,
                restarts = 5,
                iters = 15,
                sampleSize = 400,
            )
            assertNotNull(res, "null result for $method")
            assertEquals(4, res.centroids.size)
            val assignments = assertNotNull(res.vectorCentroids)
            assertEquals(400, assignments.size)
            // Every true cluster group of 100 docs should agree on a single distinct centroid ID.
            val groupClusterIds = (0 until 4).map { mod ->
                val assignedForGroup = (0 until 400 step 4).map { assignments[it + mod].toInt() }.toSet()
                assertEquals(1, assignedForGroup.size, "Group $mod split across multiple centroids for $method: $assignedForGroup")
                assignedForGroup.single()
            }
            assertEquals(4, groupClusterIds.toSet().size, "Clusters collided for $method")
        }

        val noAssign = KMeans.cluster(values, numClusters = 4, assignCentroidsToVectors = false)
        assertNotNull(noAssign)
        assertEquals(4, noAssign.centroids.size)
        assertNull(noAssign.vectorCentroids)
    }

    @Test
    fun sphericalCosineSmallCountsEmptyAndOutlierReassignment() {
        assertNull(KMeans.cluster(emptyList(), VectorSimilarity.Cosine, 4))
        assertFailsWith<IllegalArgumentException> {
            KMeans.cluster(listOf(floatArrayOf(1f, 0f)), VectorSimilarity.Euclidean, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            KMeans.cluster(listOf(floatArrayOf(1f, 0f)), VectorSimilarity.Euclidean, KMeans.MAX_NUM_CENTROIDS + 1)
        }

        // Spherical k-means with cosine similarity produces unit-normalized centroids.
        val vectors = ArrayList<FloatArray>(400)
        for (i in 0 until 400) {
            val angle = (i % 4) * 1.5707964
            val dx = kotlin.math.cos(angle).toFloat()
            val dy = kotlin.math.sin(angle).toFloat()
            vectors += floatArrayOf(dx * (1f + (i % 5) * 0.1f), dy * (1f + (i % 5) * 0.1f))
        }
        val cosineRes = assertNotNull(KMeans.cluster(vectors, VectorSimilarity.Cosine, 4))
        for (centroid in cosineRes.centroids) {
            val norm = sqrt(centroid[0].toDouble() * centroid[0] + centroid[1].toDouble() * centroid[1])
            assertTrue(abs(norm - 1.0) < 1e-5, "Expected normalized centroid, got norm=$norm")
        }

        // Small input (< 200) clamps clusters to 1.
        val small = List(50) { i -> floatArrayOf(i.toFloat(), 0f) }
        val smallRes = assertNotNull(KMeans.cluster(small, VectorSimilarity.Euclidean, 4))
        assertEquals(1, smallRes.centroids.size)
        assertEquals(50, smallRes.vectorCentroids!!.size)

        // Direct test of outlier centroid reassignment.
        val outlierData = arrayValues(
            listOf(
                floatArrayOf(0f, 0f),
                floatArrayOf(0.1f, 0f),
                floatArrayOf(50f, 0f),
            ),
        )
        val centroids = arrayOf(floatArrayOf(0f, 0f), floatArrayOf(-99f, -99f))
        KMeans.assignCentroids(outlierData, centroids, listOf(1))
        assertContentEquals(floatArrayOf(50f, 0f), centroids[1])
    }
}
