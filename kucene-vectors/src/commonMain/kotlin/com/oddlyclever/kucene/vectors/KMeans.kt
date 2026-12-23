package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.store.PriorityQueue
import com.oddlyclever.kucene.store.index.FloatVectorValues
import kotlin.math.sqrt

private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

/**
 * Pure Kotlin Multiplatform implementation of `java.util.Random` (48-bit LCG) producing identical
 * `nextInt(bound)` and `nextDouble()` sequences to Java for parity with Lucene's quantization PRNG.
 */
private class JavaRandom(initialSeed: Long) {
    private var seed: Long = (initialSeed xor MULTIPLIER) and MASK

    private fun next(bits: Int): Int {
        seed = (seed * MULTIPLIER + ADDEND) and MASK
        return (seed ushr (48 - bits)).toInt()
    }

    fun nextInt(bound: Int): Int {
        require(bound > 0) { "bound must be positive, got $bound" }
        if ((bound and -bound) == bound) {
            return ((bound.toLong() * next(31).toLong()) shr 31).toInt()
        }
        var bits: Int
        var value: Int
        do {
            bits = next(31)
            value = bits % bound
        } while (bits - value + (bound - 1) < 0)
        return value
    }

    fun nextDouble(): Double =
        (((next(26).toLong()) shl 27) + next(27).toLong()) * DOUBLE_UNIT

    companion object {
        private const val MULTIPLIER = 0x5DEECE66DL
        private const val ADDEND = 0xBL
        private const val MASK = (1L shl 48) - 1L
        private const val DOUBLE_UNIT = 1.0 / (1L shl 53)
    }
}

/**
 * A [FloatVectorValues] view sampling a subset of vectors from an underlying [FloatVectorValues]
 * instance, matching Apache Lucene's `org.apache.lucene.sandbox.codecs.quantization.SampleReader`.
 */
public class SampleReader internal constructor(
    private val origin: FloatVectorValues,
    private val sampleSize: Int,
    private val sampleFunction: (Int) -> Int,
) : FloatVectorValues() {

    override fun size(): Int = sampleSize

    override fun dimension(): Int = origin.dimension()

    override fun vectorValue(ord: Int): FloatArray = origin.vectorValue(sampleFunction(ord))

    override fun ordToDoc(ord: Int): Int {
        throw IllegalStateException("Not supported")
    }

    /** Throws [IllegalStateException], matching Lucene's `SampleReader.copy`. */
    override fun copy(): FloatVectorValues {
        throw IllegalStateException("Not supported")
    }

    /** Returns the encoded byte length of one vector from [origin], matching Lucene's `SampleReader.getVectorByteLength`. */
    override fun getVectorByteLength(): Int = origin.getVectorByteLength()

    public companion object {
        /**
         * Creates a [SampleReader] over [k] reservoir-sampled ordinals from [origin] using [seed].
         */
        public fun createSampleReader(
            origin: FloatVectorValues,
            k: Int,
            seed: Long,
        ): SampleReader {
            val samples = reservoirSample(origin.size(), k, seed)
            return SampleReader(origin, samples.size) { i -> samples[i] }
        }

        /**
         * Samples [k] distinct element indices from `0 until n` using reservoir sampling with [seed].
         */
        public fun reservoirSample(n: Int, k: Int, seed: Long): IntArray {
            require(k in 0..n) { "k ($k) must be in 0..n ($n)" }
            val rnd = JavaRandom(seed)
            val reservoir = IntArray(k) { it }
            for (i in k until n) {
                val j = rnd.nextInt(i + 1)
                if (j < k) {
                    reservoir[j] = i
                }
            }
            return reservoir
        }

        /**
         * Samples up to [k] elements from [origin] using reservoir sampling with [seed].
         */
        public fun reservoirSampleFromArray(origin: IntArray, k: Int, seed: Long): IntArray {
            require(k >= 0) { "k must be non-negative, got $k" }
            if (k >= origin.size) {
                return origin.copyOf()
            }
            val rnd = JavaRandom(seed)
            val reservoir = IntArray(k) { origin[it] }
            for (i in k until origin.size) {
                val j = rnd.nextInt(i + 1)
                if (j < k) {
                    reservoir[j] = origin[i]
                }
            }
            return reservoir
        }
    }
}

/**
 * K-means vector clustering supporting Forgy, reservoir-sampling, and k-means++ initialization,
 * Kahan centroid summation, outlier centroid reassignment, and spherical normalization for cosine
 * similarity, matching Apache Lucene's `org.apache.lucene.sandbox.codecs.quantization.KMeans`.
 */
public class KMeans private constructor(
    private val vectors: FloatVectorValues,
    private val numCentroids: Int,
    private val random: JavaRandom,
    private val initializationMethod: KmeansInitializationMethod,
    private val restarts: Int,
    private val iters: Int,
) {
    private val numVectors: Int = vectors.size()

    /** Strategy for choosing initial cluster centroids in [KMeans.cluster]. */
    public enum class KmeansInitializationMethod {
        /** Uniformly samples distinct initial vectors at random. */
        FORGY,

        /** Samples initial centroids in a single pass via reservoir sampling. */
        RESERVOIR_SAMPLING,

        /** K-means++ D^2-weighted seeding. */
        PLUS_PLUS,
    }

    /**
     * Results of [KMeans.cluster]: [centroids] array and optional per-vector centroid assignments
     * [vectorCentroids].
     */
    public class Results(
        public val centroids: Array<FloatArray>,
        public val vectorCentroids: ShortArray?,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Results || centroids.size != other.centroids.size) return false
            for (i in centroids.indices) {
                if (!centroids[i].contentEquals(other.centroids[i])) return false
            }
            return when {
                vectorCentroids == null && other.vectorCentroids == null -> true
                vectorCentroids == null || other.vectorCentroids == null -> false
                else -> vectorCentroids.contentEquals(other.vectorCentroids)
            }
        }

        override fun hashCode(): Int {
            var h = 1
            for (c in centroids) h = 31 * h + c.contentHashCode()
            h = 31 * h + (vectorCentroids?.contentHashCode() ?: 0)
            return h
        }

        override fun toString(): String =
            "KMeans.Results(centroids=${centroids.size}, assigned=${vectorCentroids?.size})"
    }

    private fun computeCentroids(normalizeCenters: Boolean): Array<FloatArray> {
        val vectorCentroids = ShortArray(numVectors)
        var minSquaredDist = Double.MAX_VALUE
        var squaredDist: Double
        var bestCentroids: Array<FloatArray>? = null

        for (restart in 0 until restarts) {
            val centroids = when (initializationMethod) {
                KmeansInitializationMethod.FORGY -> initializeForgy()
                KmeansInitializationMethod.RESERVOIR_SAMPLING -> initializeReservoirSampling()
                KmeansInitializationMethod.PLUS_PLUS -> initializePlusPlus()
            }
            var prevSquaredDist = Double.MAX_VALUE
            squaredDist = 0.0
            for (iter in 0 until iters) {
                squaredDist = runKMeansStep(vectors, centroids, vectorCentroids, useKahanSummation = false, normalizeCentroids = normalizeCenters)
                if (prevSquaredDist <= squaredDist + 1e-6) {
                    break
                }
                prevSquaredDist = squaredDist
            }
            if (squaredDist < minSquaredDist) {
                minSquaredDist = squaredDist
                bestCentroids = centroids
            }
        }
        return requireNotNull(bestCentroids)
    }

    private fun initializeForgy(): Array<FloatArray> {
        val selection = LinkedHashSet<Int>(numCentroids)
        while (selection.size < numCentroids) {
            selection.add(random.nextInt(numVectors))
        }
        val initialCentroids = Array(numCentroids) { FloatArray(0) }
        var i = 0
        for (selectedIdx in selection) {
            initialCentroids[i++] = vectors.vectorValue(selectedIdx).copyOf()
        }
        return initialCentroids
    }

    private fun initializeReservoirSampling(): Array<FloatArray> {
        val initialCentroids = Array(numCentroids) { FloatArray(0) }
        for (index in 0 until numVectors) {
            val vector = vectors.vectorValue(index)
            if (index < numCentroids) {
                initialCentroids[index] = vector.copyOf()
            } else if (random.nextDouble() < numCentroids * (1.0 / index)) {
                val c = random.nextInt(numCentroids)
                initialCentroids[c] = vector.copyOf()
            }
        }
        return initialCentroids
    }

    private fun initializePlusPlus(): Array<FloatArray> {
        val initialCentroids = Array(numCentroids) { FloatArray(0) }
        val firstIndex = random.nextInt(numVectors)
        initialCentroids[0] = vectors.vectorValue(firstIndex).copyOf()

        val minDistances = FloatArray(numVectors) { Float.MAX_VALUE }
        for (i in 1 until numCentroids) {
            var totalSum = 0.0
            for (j in 0 until numVectors) {
                val dist = squareDistance(vectors.vectorValue(j), initialCentroids[i - 1])
                if (dist < minDistances[j]) {
                    minDistances[j] = dist
                }
                totalSum += minDistances[j]
            }

            val r = totalSum * random.nextDouble()
            var cumulativeSum = 0.0
            var nextCentroidIndex = -1
            for (j in 0 until numVectors) {
                cumulativeSum += minDistances[j]
                if (cumulativeSum >= r && minDistances[j] > 0f) {
                    nextCentroidIndex = j
                    break
                }
            }
            if (nextCentroidIndex < 0) {
                nextCentroidIndex = 0
            }
            initialCentroids[i] = vectors.vectorValue(nextCentroidIndex).copyOf()
        }
        return initialCentroids
    }

    private class OutlierNode(
        val node: Int,
        val score: Float,
    )

    public companion object {
        /** Maximum number of centroids supported by signed 16-bit cluster IDs (`32767`). */
        public const val MAX_NUM_CENTROIDS: Int = Short.MAX_VALUE.toInt()

        /** Default number of random restarts (`5`). */
        public const val DEFAULT_RESTARTS: Int = 5

        /** Default maximum Lloyd iterations per restart (`10`). */
        public const val DEFAULT_ITRS: Int = 10

        /** Default sample size for clustering large vector collections (`100_000`). */
        public const val DEFAULT_SAMPLE_SIZE: Int = 100_000

        /**
         * Clusters [vectors] into [numClusters] centroids using `PLUS_PLUS` initialization and
         * assigning each vector to its nearest centroid, enabling spherical normalization when
         * [similarity] is [VectorSimilarity.Cosine].
         */
        public fun cluster(
            vectors: FloatVectorValues,
            similarity: VectorSimilarity,
            numClusters: Int,
        ): Results? = cluster(
            vectors = vectors,
            numClusters = numClusters,
            assignCentroidsToVectors = true,
            seed = 42L,
            initializationMethod = KmeansInitializationMethod.PLUS_PLUS,
            normalizeCenters = similarity == VectorSimilarity.Cosine,
            restarts = DEFAULT_RESTARTS,
            iters = DEFAULT_ITRS,
            sampleSize = DEFAULT_SAMPLE_SIZE,
        )

        /**
         * Convenience overload clustering a list of raw [FloatArray] [vectors] into [numClusters].
         */
        public fun cluster(
            vectors: List<FloatArray>,
            similarity: VectorSimilarity,
            numClusters: Int,
        ): Results? {
            if (vectors.isEmpty()) return null
            val dim = vectors[0].size
            for (i in 1 until vectors.size) {
                require(vectors[i].size == dim) { "Vector dimensions differ: expected $dim, got ${vectors[i].size}" }
            }
            val view = object : FloatVectorValues() {
                override fun dimension(): Int = dim
                override fun size(): Int = vectors.size
                override fun vectorValue(ord: Int): FloatArray = vectors[ord]
                override fun ordToDoc(ord: Int): Int = ord
            }
            return cluster(view, similarity, numClusters)
        }

        /**
         * Clusters [vectors] into up to [numClusters] clusters with full control over seeding,
         * initialization method, spherical normalization, restarts, iterations, and sampling.
         *
         * Returns `null` if `vectors.size() == 0`.
         */
        public fun cluster(
            vectors: FloatVectorValues,
            numClusters: Int,
            assignCentroidsToVectors: Boolean = true,
            seed: Long = 42L,
            initializationMethod: KmeansInitializationMethod = KmeansInitializationMethod.PLUS_PLUS,
            normalizeCenters: Boolean = false,
            restarts: Int = DEFAULT_RESTARTS,
            iters: Int = DEFAULT_ITRS,
            sampleSize: Int = DEFAULT_SAMPLE_SIZE,
        ): Results? {
            if (vectors.size() == 0) {
                return null
            }
            require(numClusters in 1..MAX_NUM_CENTROIDS) {
                "[numClusters] must be between [1] and [$MAX_NUM_CENTROIDS]"
            }
            require(restarts >= 1) { "restarts must be >= 1, got $restarts" }
            require(iters >= 1) { "iters must be >= 1, got $iters" }

            var effectiveSampleSize = maxOf(sampleSize, 100 * numClusters)
            var effectiveNumClusters = numClusters
            if (effectiveSampleSize > vectors.size()) {
                effectiveSampleSize = vectors.size()
                val maxNumClusters = maxOf(1, effectiveSampleSize / 100)
                effectiveNumClusters = minOf(effectiveNumClusters, maxNumClusters)
            }

            val random = JavaRandom(seed)
            val centroids: Array<FloatArray> = if (effectiveNumClusters == 1) {
                Array(1) { FloatArray(vectors.dimension()) }
            } else {
                val sampleVectors = if (vectors.size() <= effectiveSampleSize) {
                    vectors
                } else {
                    SampleReader.createSampleReader(vectors, effectiveSampleSize, seed)
                }
                KMeans(
                    vectors = sampleVectors,
                    numCentroids = effectiveNumClusters,
                    random = random,
                    initializationMethod = initializationMethod,
                    restarts = restarts,
                    iters = iters,
                ).computeCentroids(normalizeCenters)
            }

            val vectorCentroids: ShortArray? = if (assignCentroidsToVectors) {
                ShortArray(vectors.size()).also { vc ->
                    runKMeansStep(vectors, centroids, vc, useKahanSummation = true, normalizeCentroids = normalizeCenters)
                }
            } else {
                null
            }
            return Results(centroids, vectorCentroids)
        }

        internal fun assignCentroids(
            vectors: FloatVectorValues,
            centroids: Array<FloatArray>,
            unassignedCentroidsIdxs: List<Int>,
        ) {
            val unassignedSet = unassignedCentroidsIdxs.toHashSet()
            val assignedCentroidsIdxs = IntArray(centroids.size - unassignedCentroidsIdxs.size)
            var assignedIndex = 0
            for (i in centroids.indices) {
                if (i !in unassignedSet) {
                    assignedCentroidsIdxs[assignedIndex++] = i
                }
            }
            val queue = PriorityQueue<OutlierNode>(unassignedCentroidsIdxs.size) { a, b ->
                a.score < b.score
            }
            for (i in 0 until vectors.size()) {
                val vector = vectors.vectorValue(i)
                for (j in assignedCentroidsIdxs.indices) {
                    val squareDist = squareDistance(centroids[assignedCentroidsIdxs[j]], vector)
                    queue.insertWithOverflow(OutlierNode(i, squareDist))
                }
            }
            for (i in unassignedCentroidsIdxs.indices) {
                val node = queue.pop() ?: break
                val vector = vectors.vectorValue(node.node)
                val unassignedCentroidIdx = unassignedCentroidsIdxs[i]
                centroids[unassignedCentroidIdx] = vector.copyOf()
            }
        }

        private fun runKMeansStep(
            vectors: FloatVectorValues,
            centroids: Array<FloatArray>,
            docCentroids: ShortArray,
            useKahanSummation: Boolean,
            normalizeCentroids: Boolean,
        ): Double {
            val numCentroids = centroids.size
            val dim = centroids[0].size
            val newCentroids = Array(numCentroids) { FloatArray(dim) }
            val newCentroidSize = IntArray(numCentroids)
            val compensations = if (useKahanSummation) Array(numCentroids) { FloatArray(dim) } else null

            var sumSquaredDist = 0.0
            for (docId in 0 until vectors.size()) {
                val vector = vectors.vectorValue(docId)
                var bestCentroid = 0
                if (numCentroids > 1) {
                    var minSquaredDist = Float.MAX_VALUE
                    for (c in 0 until numCentroids) {
                        val squareDist = squareDistance(centroids[c], vector)
                        if (squareDist < minSquaredDist) {
                            bestCentroid = c
                            minSquaredDist = squareDist
                        }
                    }
                    sumSquaredDist += minSquaredDist
                }

                newCentroidSize[bestCentroid] += 1
                val target = newCentroids[bestCentroid]
                if (compensations != null) {
                    val comp = compensations[bestCentroid]
                    for (d in 0 until dim) {
                        val y = f32(vector[d] - comp[d])
                        val t = f32(target[d] + y)
                        comp[d] = f32(f32(t - target[d]) - y)
                        target[d] = t
                    }
                } else {
                    for (d in 0 until dim) {
                        target[d] = f32(target[d] + vector[d])
                    }
                }
                docCentroids[docId] = bestCentroid.toShort()
            }

            val unassignedCentroids = ArrayList<Int>()
            for (c in 0 until numCentroids) {
                val count = newCentroidSize[c]
                if (count > 0) {
                    val src = newCentroids[c]
                    val dst = centroids[c]
                    val countF = count.toFloat()
                    for (d in 0 until dim) {
                        dst[d] = f32(src[d] / countF)
                    }
                } else {
                    unassignedCentroids.add(c)
                }
            }
            if (unassignedCentroids.isNotEmpty()) {
                assignCentroids(vectors, centroids, unassignedCentroids)
            }
            if (normalizeCentroids) {
                for (c in centroids.indices) {
                    l2Normalize(centroids[c])
                }
            }
            return sumSquaredDist
        }

        private fun squareDistance(a: FloatArray, b: FloatArray): Float {
            var sum = 0f
            for (i in a.indices) {
                val d = f32(a[i] - b[i])
                sum = f32(sum + f32(d * d))
            }
            return sum
        }

        private fun l2Normalize(v: FloatArray) {
            var sq = 0.0
            for (x in v) {
                val d = x.toDouble()
                sq += d * d
            }
            if (sq == 0.0) return
            val norm = sqrt(sq)
            for (i in v.indices) {
                v[i] = (v[i] / norm).toFloat()
            }
        }
    }
}
