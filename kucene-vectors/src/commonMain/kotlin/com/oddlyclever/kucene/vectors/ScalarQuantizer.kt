package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.ScoreDoc
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

/**
 * Scalar quantizer converting float vectors into unsigned `bits`-bit quantized bytes (matching
 * Apache Lucene 10.6's `ScalarQuantizer`), supporting 4-bit and 7-bit quantization (up to 8 bits)
 * plus automatic quantile interval optimization.
 *
 * When a collection exceeds the sampling cap (`25_000` for [fromVectors] by default, `1_000` for
 * [fromVectorsAutoInterval]), reservoir sampling uses deterministic `Random(42)`.
 */
public class ScalarQuantizer(
    minQuantile: Float,
    maxQuantile: Float,
    /** Number of bits per quantized dimension (`1..8`). */
    public val bits: Byte,
) {
    /** Lower quantile boundary of the quantization interval. */
    public val lowerQuantile: Float

    /** Upper quantile boundary of the quantization interval. */
    public val upperQuantile: Float

    private val alpha: Float
    private val scale: Float

    init {
        if (!minQuantile.isFinite() || !maxQuantile.isFinite()) {
            throw IllegalStateException("Scalar quantizer does not support infinite or NaN values")
        }
        require(maxQuantile >= minQuantile) {
            "maxQuantile ($maxQuantile) must be >= minQuantile ($minQuantile)"
        }
        require(bits in 1..8) { "bits must be in 1..8, got: $bits" }
        val divisor = ((1 shl bits.toInt()) - 1).toFloat()
        if (minQuantile == maxQuantile) {
            // Avoid divide-by-zero with an arbitrary plausible choice (alpha = scale = 1).
            lowerQuantile = minQuantile - divisor
            upperQuantile = maxQuantile + divisor
        } else {
            lowerQuantile = minQuantile
            upperQuantile = maxQuantile
        }
        scale = divisor / (upperQuantile - lowerQuantile)
        alpha = (upperQuantile - lowerQuantile) / divisor
    }

    /** Constant multiplier `alpha * alpha` used by [ScalarQuantizedVectorSimilarity]. */
    public val constantMultiplier: Float
        get() = alpha * alpha

    /**
     * Quantize float vector [src] into [dest] under [similarity], returning the corrective score
     * offset (`0f` for [VectorSimilarity.Euclidean]).
     */
    public fun quantize(src: FloatArray, dest: ByteArray, similarity: VectorSimilarity): Float {
        require(src.size == dest.size) {
            "source and destination arrays must have the same length: ${src.size} != ${dest.size}"
        }
        var correction = 0.0f
        for (i in src.indices) {
            correction += quantizeFloat(src[i], dest, i)
        }
        return if (similarity == VectorSimilarity.Euclidean) 0.0f else correction
    }

    /**
     * Recompute the corrective score offset for [quantizedVector] originally quantized by
     * [oldQuantizer] against this quantizer's interval.
     */
    public fun recalculateCorrectiveOffset(
        quantizedVector: ByteArray,
        oldQuantizer: ScalarQuantizer,
        similarity: VectorSimilarity,
    ): Float {
        if (similarity == VectorSimilarity.Euclidean) {
            return 0.0f
        }
        var correction = 0.0f
        for (i in quantizedVector.indices) {
            val v = (oldQuantizer.alpha * (quantizedVector[i].toInt() and 0xFF)) + oldQuantizer.lowerQuantile
            correction += quantizeFloat(v, null, 0)
        }
        return correction
    }

    /**
     * Dequantize byte vector [src] back into approximate float values in [dest].
     */
    public fun deQuantize(src: ByteArray, dest: FloatArray) {
        require(src.size == dest.size) {
            "source and destination arrays must have the same length: ${src.size} != ${dest.size}"
        }
        for (i in src.indices) {
            dest[i] = (alpha * (src[i].toInt() and 0xFF)) + lowerQuantile
        }
    }

    private fun quantizeFloat(v: Float, dest: ByteArray?, destIndex: Int): Float {
        val dx = v - lowerQuantile
        val dxc = max(lowerQuantile, min(upperQuantile, v)) - lowerQuantile
        // floor(x + 0.5) matches Java Math.round(float) for non-negative scaled values across all KMP targets.
        val roundedDxs = floor((scale * dxc).toDouble() + 0.5).toInt()
        val dxq = roundedDxs * alpha
        if (dest != null) {
            dest[destIndex] = roundedDxs.toByte()
        }
        return lowerQuantile * (v - lowerQuantile / 2.0f) + (dx - dxq) * dxq
    }

    override fun toString(): String =
        "ScalarQuantizer{minQuantile=$lowerQuantile, maxQuantile=$upperQuantile, bits=$bits}"

    public companion object {
        /** Default maximum vector sample size used by [fromVectors]. */
        public const val SCALAR_QUANTIZATION_SAMPLE_SIZE: Int = 25_000

        internal const val SCRATCH_SIZE: Int = 20
        private const val AUTO_SAMPLE_LIMIT: Int = 1_000

        /**
         * Returns the default quantile confidence interval `max(0.9f, 1f - 1f / (dimension + 1))`
         * for [vectorDimension].
         */
        public fun calculateDefaultConfidenceInterval(vectorDimension: Int): Float =
            max(0.9f, 1.0f - 1.0f / (vectorDimension + 1))

        /**
         * Compute a [ScalarQuantizer] for [vectors] using [confidenceInterval] and [bits], sampling
         * up to [sampleSize] vectors when the dataset is larger.
         */
        public fun fromVectors(
            vectors: List<FloatArray>,
            confidenceInterval: Float,
            bits: Byte,
            sampleSize: Int = SCALAR_QUANTIZATION_SAMPLE_SIZE,
        ): ScalarQuantizer {
            require(confidenceInterval in 0.9f..1.0f) {
                "confidenceInterval must be in [0.9, 1.0], got: $confidenceInterval"
            }
            require(sampleSize > SCRATCH_SIZE) {
                "sampleSize must be > $SCRATCH_SIZE, got: $sampleSize"
            }
            if (vectors.isEmpty()) {
                return ScalarQuantizer(0.0f, 0.0f, bits)
            }
            val totalVectorCount = vectors.size
            if (confidenceInterval == 1.0f) {
                var minVal = Float.POSITIVE_INFINITY
                var maxVal = Float.NEGATIVE_INFINITY
                for (vec in vectors) {
                    for (v in vec) {
                        minVal = min(minVal, v)
                        maxVal = max(maxVal, v)
                    }
                }
                return ScalarQuantizer(minVal, maxVal, bits)
            }

            val dim = vectors[0].size
            val scratchSize = min(SCRATCH_SIZE, totalVectorCount)
            val scratch = FloatArray(dim * scratchSize)
            var count = 0
            var upperSum = 0.0
            var lowerSum = 0.0

            if (totalVectorCount <= sampleSize) {
                var i = 0
                for (vec in vectors) {
                    vec.copyInto(scratch, destinationOffset = i * dim)
                    i++
                    if (i == scratchSize) {
                        val bounds = getUpperAndLowerQuantile(scratch, confidenceInterval)
                        lowerSum += bounds[0]
                        upperSum += bounds[1]
                        i = 0
                        count++
                    }
                }
                return ScalarQuantizer((lowerSum / count).toFloat(), (upperSum / count).toFloat(), bits)
            }

            val indices = reservoirSampleIndices(totalVectorCount, sampleSize)
            var idx = 0
            for (vecIdx in indices) {
                vectors[vecIdx].copyInto(scratch, destinationOffset = idx * dim)
                idx++
                if (idx == SCRATCH_SIZE) {
                    val bounds = getUpperAndLowerQuantile(scratch, confidenceInterval)
                    lowerSum += bounds[0]
                    upperSum += bounds[1]
                    count++
                    idx = 0
                }
            }
            return ScalarQuantizer((lowerSum / count).toFloat(), (upperSum / count).toFloat(), bits)
        }

        /**
         * Automatically select quantiles by grid search correlating true top-10 neighbour scores
         * with quantized scores. Matches Apache Lucene by forbidding [VectorSimilarity.Cosine]
         * (L2-normalize vectors first and pass [VectorSimilarity.DotProduct] instead).
         */
        public fun fromVectorsAutoInterval(
            vectors: List<FloatArray>,
            similarity: VectorSimilarity,
            bits: Byte,
        ): ScalarQuantizer {
            require(similarity != VectorSimilarity.Cosine) {
                "fromVectorsAutoInterval does not accept Cosine directly; normalize vectors and pass DotProduct"
            }
            if (vectors.isEmpty()) {
                return ScalarQuantizer(0.0f, 0.0f, bits)
            }

            val totalVectorCount = vectors.size
            val dim = vectors[0].size
            val sampleSize = min(totalVectorCount, AUTO_SAMPLE_LIMIT)
            val scratchSize = min(SCRATCH_SIZE, totalVectorCount)
            val scratch = FloatArray(dim * scratchSize)
            val sampledDocs = ArrayList<FloatArray>(sampleSize)
            val ciLo = 1.0f - min(32.0f, dim / 10.0f) / (dim + 1.0f)
            val ciHi = 1.0f - 1.0f / (dim + 1.0f)
            val confidenceIntervals = floatArrayOf(ciLo, ciHi)
            val lowerSum = DoubleArray(2)
            val upperSum = DoubleArray(2)
            var count = 0

            if (totalVectorCount <= sampleSize) {
                var i = 0
                for (vec in vectors) {
                    val copy = vec.copyOf()
                    sampledDocs.add(copy)
                    copy.copyInto(scratch, destinationOffset = i * dim)
                    i++
                    if (i == scratchSize) {
                        extractQuantiles(confidenceIntervals, scratch, upperSum, lowerSum)
                        i = 0
                        count++
                    }
                }
            } else {
                val indices = reservoirSampleIndices(totalVectorCount, sampleSize)
                var idx = 0
                for (vecIdx in indices) {
                    val copy = vectors[vecIdx].copyOf()
                    sampledDocs.add(copy)
                    copy.copyInto(scratch, destinationOffset = idx * dim)
                    idx++
                    if (idx == SCRATCH_SIZE) {
                        extractQuantiles(confidenceIntervals, scratch, upperSum, lowerSum)
                        count++
                        idx = 0
                    }
                }
            }

            val al = (lowerSum[1] / count).toFloat()
            val bu = (upperSum[1] / count).toFloat()
            val au = (lowerSum[0] / count).toFloat()
            val bl = (upperSum[0] / count).toFloat()
            if (!al.isFinite() || !au.isFinite() || !bl.isFinite() || !bu.isFinite()) {
                throw IllegalStateException("Quantile calculation resulted in NaN or infinite values")
            }

            val lowerCandidates = FloatArray(16)
            val upperCandidates = FloatArray(16)
            var cIdx = 0
            var step = 0.0f
            while (step < 32.0f) {
                lowerCandidates[cIdx] = al + step * (au - al) / 32.0f
                upperCandidates[cIdx] = bl + step * (bu - bl) / 32.0f
                cIdx++
                step += 2.0f
            }

            val nearestNeighbors = findNearestNeighbors(sampledDocs, similarity)
            val bestPair = candidateGridSearch(
                nearestNeighbors,
                sampledDocs,
                lowerCandidates,
                upperCandidates,
                similarity,
                bits,
            )
            return ScalarQuantizer(bestPair[0], bestPair[1], bits)
        }

        /**
         * Pack an unpacked uint4 vector (each element in `0..15`, even length) into half-size
         * [packed], placing element `i` in the high nibble and element `i + packed.size` in the
         * low nibble as expected by Lucene `VectorUtil.int4Unpack`.
         */
        public fun packInt4(unpacked: ByteArray, packed: ByteArray) {
            require(unpacked.size == packed.size * 2) {
                "unpacked length (${unpacked.size}) must equal 2 * packed length (${packed.size})"
            }
            for (i in packed.indices) {
                val hi = unpacked[i].toInt() and 0xFF
                val lo = unpacked[i + packed.size].toInt() and 0xFF
                require(hi in 0..15 && lo in 0..15) {
                    "int4 values must be in 0..15 at index $i: hi=$hi lo=$lo"
                }
                packed[i] = ((hi shl 4) or lo).toByte()
            }
        }

        /**
         * Unpack nibbles from [packed] into [unpacked], reversing [packInt4] identically to Apache
         * Lucene's `VectorUtil.int4Unpack`.
         */
        public fun unpackInt4(packed: ByteArray, unpacked: ByteArray) {
            require(unpacked.size == packed.size * 2) {
                "unpacked length (${unpacked.size}) must equal 2 * packed length (${packed.size})"
            }
            for (i in packed.indices) {
                val b = packed[i].toInt() and 0xFF
                unpacked[i] = ((b ushr 4) and 0x0F).toByte()
                unpacked[i + packed.size] = (b and 0x0F).toByte()
            }
        }

        internal fun getUpperAndLowerQuantile(arr: FloatArray, confidenceInterval: Float): FloatArray {
            require(arr.isNotEmpty())
            val sorted = arr.copyOf()
            sorted.sort()
            if (sorted.size <= 2) {
                return floatArrayOf(sorted[0], sorted[sorted.lastIndex])
            }
            val selectorIndex = (sorted.size * (1.0f - confidenceInterval) / 2.0f + 0.5f).toInt()
            var minVal = Float.POSITIVE_INFINITY
            var maxVal = Float.NEGATIVE_INFINITY
            for (i in selectorIndex until sorted.size - selectorIndex) {
                minVal = min(sorted[i], minVal)
                maxVal = max(sorted[i], maxVal)
            }
            return floatArrayOf(minVal, maxVal)
        }

        private fun reservoirSampleIndices(numFloatVecs: Int, sampleSize: Int): IntArray {
            val random = Random(42)
            val take = IntArray(sampleSize) { it }
            for (i in sampleSize until numFloatVecs) {
                val j = random.nextInt(i + 1)
                if (j < sampleSize) {
                    take[j] = i
                }
            }
            take.sort()
            return take
        }

        private fun extractQuantiles(
            confidenceIntervals: FloatArray,
            scratch: FloatArray,
            upperSum: DoubleArray,
            lowerSum: DoubleArray,
        ) {
            for (i in confidenceIntervals.indices) {
                val bounds = getUpperAndLowerQuantile(scratch, confidenceIntervals[i])
                lowerSum[i] += bounds[0]
                upperSum[i] += bounds[1]
            }
        }

        private class NeighborsAndVariance(
            val scoreDocs: List<ScoreDoc>,
            val scoreVariance: Float,
        )

        private class OnlineMeanAndVar {
            var mean: Double = 0.0
            private var varianceSum: Double = 0.0
            private var n: Int = 0

            fun reset() {
                mean = 0.0
                varianceSum = 0.0
                n = 0
            }

            fun add(x: Double) {
                n++
                val delta = x - mean
                mean += delta / n
                varianceSum += delta * (x - mean)
            }

            fun variance(): Float = (varianceSum / (n - 1)).toFloat()
        }

        private fun findNearestNeighbors(
            vectors: List<FloatArray>,
            similarity: VectorSimilarity,
        ): List<NeighborsAndVariance> {
            val topLists = Array(vectors.size) { mutableListOf<ScoreDoc>() }
            for (i in vectors.indices) {
                val vi = vectors[i]
                for (j in i + 1 until vectors.size) {
                    val vj = vectors[j]
                    val score = similarity.compare(vi, vj)
                    insertTopK(topLists[i], ScoreDoc(j, score), 10)
                    insertTopK(topLists[j], ScoreDoc(i, score), 10)
                }
            }

            val result = ArrayList<NeighborsAndVariance>(vectors.size)
            val stats = OnlineMeanAndVar()
            for (i in vectors.indices) {
                // Sort ascending by score (matching Lucene's HitQueue pop order).
                val sorted = topLists[i].sortedWith(compareBy<ScoreDoc> { it.score }.thenByDescending { it.docId })
                stats.reset()
                for (sd in sorted) {
                    stats.add(sd.score.toDouble())
                }
                result.add(NeighborsAndVariance(sorted, stats.variance()))
            }
            return result
        }

        private fun insertTopK(list: MutableList<ScoreDoc>, item: ScoreDoc, k: Int) {
            if (list.size < k) {
                list.add(item)
                return
            }
            var worstIdx = 0
            for (i in 1 until list.size) {
                val cur = list[i]
                val worst = list[worstIdx]
                if (cur.score < worst.score || (cur.score == worst.score && cur.docId > worst.docId)) {
                    worstIdx = i
                }
            }
            val worst = list[worstIdx]
            if (item.score > worst.score || (item.score == worst.score && item.docId < worst.docId)) {
                list[worstIdx] = item
            }
        }

        private fun candidateGridSearch(
            nearestNeighbors: List<NeighborsAndVariance>,
            vectors: List<FloatArray>,
            lowerCandidates: FloatArray,
            upperCandidates: FloatArray,
            similarity: VectorSimilarity,
            bits: Byte,
        ): FloatArray {
            var maxCorr = Double.NEGATIVE_INFINITY
            var bestLower = 0.0f
            var bestUpper = 0.0f
            val dim = vectors[0].size
            val queryBuf = ByteArray(dim)
            val vecBuf = ByteArray(dim)
            val corr = OnlineMeanAndVar()
            val errors = OnlineMeanAndVar()

            fun scoreErrorCorrelation(lowerQ: Float, upperQ: Float): Double {
                corr.reset()
                val quantizer = ScalarQuantizer(lowerQ, upperQ, bits)
                val qSim = ScalarQuantizedVectorSimilarity.fromVectorSimilarity(
                    similarity,
                    quantizer.constantMultiplier,
                    quantizer.bits,
                )
                for (i in nearestNeighbors.indices) {
                    val queryCorrection = quantizer.quantize(vectors[i], queryBuf, similarity)
                    val entry = nearestNeighbors[i]
                    errors.reset()
                    for (sd in entry.scoreDocs) {
                        val vecCorrection = quantizer.quantize(vectors[sd.docId], vecBuf, similarity)
                        val qScore = qSim.score(queryBuf, queryCorrection, vecBuf, vecCorrection)
                        errors.add(qScore.toDouble() - sd.score)
                    }
                    corr.add(1.0 - errors.variance().toDouble() / entry.scoreVariance.toDouble())
                }
                return if (corr.mean.isNaN()) 0.0 else corr.mean
            }

            var bestQuadLower = 0
            var bestQuadUpper = 0
            for (i in lowerCandidates.indices step 4) {
                val lower = lowerCandidates[i]
                if (!lower.isFinite()) continue
                for (j in upperCandidates.indices step 4) {
                    val upper = upperCandidates[j]
                    if (!upper.isFinite() || upper <= lower) continue
                    val mean = scoreErrorCorrelation(lower, upper)
                    if (mean > maxCorr) {
                        maxCorr = mean
                        bestLower = lower
                        bestUpper = upper
                        bestQuadLower = i
                        bestQuadUpper = j
                    }
                }
            }

            for (i in bestQuadLower + 1 until bestQuadLower + 4) {
                for (j in bestQuadUpper + 1 until bestQuadUpper + 4) {
                    val lower = lowerCandidates[i]
                    val upper = upperCandidates[j]
                    if (!lower.isFinite() || !upper.isFinite() || upper <= lower) continue
                    val mean = scoreErrorCorrelation(lower, upper)
                    if (mean > maxCorr) {
                        maxCorr = mean
                        bestLower = lower
                        bestUpper = upper
                    }
                }
            }
            return floatArrayOf(bestLower, bestUpper)
        }
    }
}

/**
 * Computes adjusted similarity scores between quantized byte vectors produced by [ScalarQuantizer],
 * matching Apache Lucene 10.6's `ScalarQuantizedVectorSimilarity`.
 */
public interface ScalarQuantizedVectorSimilarity {
    /**
     * Computes similarity between [queryVector] (with [queryVectorOffset]) and [storedVector] (with
     * [vectorOffset]).
     */
    public fun score(
        queryVector: ByteArray,
        queryVectorOffset: Float,
        storedVector: ByteArray,
        vectorOffset: Float,
    ): Float

    /** Euclidean distance similarity over unsigned quantized vectors. */
    public class Euclidean(private val constMultiplier: Float) : ScalarQuantizedVectorSimilarity {
        override fun score(
            queryVector: ByteArray,
            queryVectorOffset: Float,
            storedVector: ByteArray,
            vectorOffset: Float,
        ): Float {
            require(queryVector.size == storedVector.size) {
                "Vector dimensions differ: ${queryVector.size} != ${storedVector.size}"
            }
            val sqDist = uint8SquareDistance(storedVector, queryVector)
            val adjustedDistance = sqDist * constMultiplier
            return 1.0f / (1.0f + adjustedDistance)
        }
    }

    /** Dot-product and cosine similarity over quantized vectors, applying corrective offsets. */
    public class DotProduct(
        private val constMultiplier: Float,
        private val int4: Boolean = false,
    ) : ScalarQuantizedVectorSimilarity {
        override fun score(
            queryVector: ByteArray,
            queryVectorOffset: Float,
            storedVector: ByteArray,
            vectorOffset: Float,
        ): Float {
            require(queryVector.size == storedVector.size) {
                "Vector dimensions differ: ${queryVector.size} != ${storedVector.size}"
            }
            val dot = if (int4) byteDotProduct(storedVector, queryVector) else uint8DotProduct(storedVector, queryVector)
            val adjusted = dot * constMultiplier + queryVectorOffset + vectorOffset
            return max((1.0f + adjusted) / 2.0f, 0.0f)
        }
    }

    /** Maximum inner product similarity over quantized vectors, applying corrective offsets. */
    public class MaximumInnerProduct(
        private val constMultiplier: Float,
        private val int4: Boolean = false,
    ) : ScalarQuantizedVectorSimilarity {
        override fun score(
            queryVector: ByteArray,
            queryVectorOffset: Float,
            storedVector: ByteArray,
            vectorOffset: Float,
        ): Float {
            require(queryVector.size == storedVector.size) {
                "Vector dimensions differ: ${queryVector.size} != ${storedVector.size}"
            }
            val dot = if (int4) byteDotProduct(storedVector, queryVector) else uint8DotProduct(storedVector, queryVector)
            val adjusted = dot * constMultiplier + queryVectorOffset + vectorOffset
            return scaleMaxInnerProductScore(adjusted)
        }
    }

    /** Comparator for scoring quantized byte vectors, matching Lucene 10.6's `ScalarQuantizedVectorSimilarity.ByteVectorComparator`. */
    public fun interface ByteVectorComparator {
        /** Compares quantized byte vectors [v1] and [v2]. */
        public fun compare(v1: ByteArray, v2: ByteArray): Int
    }

    public companion object {
        /**
         * Builds the [ScalarQuantizedVectorSimilarity] matching [similarity], [constMultiplier], and
         * quantization bit width [bits].
         */
        public fun fromVectorSimilarity(
            similarity: VectorSimilarity,
            constMultiplier: Float,
            bits: Byte,
        ): ScalarQuantizedVectorSimilarity {
            val isInt4 = bits <= 4
            return when (similarity) {
                VectorSimilarity.Euclidean -> Euclidean(constMultiplier)
                VectorSimilarity.Cosine, VectorSimilarity.DotProduct -> DotProduct(constMultiplier, isInt4)
                VectorSimilarity.MaximumInnerProduct -> MaximumInnerProduct(constMultiplier, isInt4)
            }
        }
    }
}
