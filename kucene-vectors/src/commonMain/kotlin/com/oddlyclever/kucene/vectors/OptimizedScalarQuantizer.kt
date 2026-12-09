package com.oddlyclever.kucene.vectors

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sqrt

/**
 * Centroid-relative scalar quantizer optimizing quantization intervals `[lowerInterval, upperInterval]`
 * via coordinate descent over an anisotropic reconstruction loss, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.quantization.OptimizedScalarQuantizer`.
 *
 * Also provides bit-packing and striped transposition utilities (`transposeHalfByte`,
 * `packAsBinary`, `unpackBinary`, `transposeDibit`, `untransposeDibit`, `discretize`, and
 * `deQuantize`) for 1-bit, 2-bit, 4-bit, and multi-bit quantized vector storage.
 */
public class OptimizedScalarQuantizer(
    private val similarity: VectorSimilarity,
    private val lambda: Float = DEFAULT_LAMBDA,
    private val iters: Int = DEFAULT_ITERS,
) {
    /**
     * Quantization output bounds, correction factor, and component sum for a quantized vector.
     */
    public data class QuantizationResult(
        /** Lower bound of the optimized quantization interval. */
        public val lowerInterval: Float,
        /** Upper bound of the optimized quantization interval. */
        public val upperInterval: Float,
        /** Squared residual norm (for [VectorSimilarity.Euclidean]) or dot product with centroid. */
        public val additionalCorrection: Float,
        /** Sum of integer quantization levels across all vector coordinates. */
        public val quantizedComponentSum: Int,
    )

    /**
     * Quantizes [vector] centered around [centroid] at each bit width in [bits], writing the
     * integer codes (`0..(1 shl b) - 1`) into the corresponding array in [destinations].
     *
     * Matches Lucene 10.6 behavior by subtracting [centroid] from [vector] in place before
     * optimizing intervals.
     */
    public fun multiScalarQuantize(
        vector: FloatArray,
        destinations: Array<ByteArray>,
        bits: ByteArray,
        centroid: FloatArray,
    ): Array<QuantizationResult> {
        require(bits.size == destinations.size) {
            "bits (${bits.size}) and destinations (${destinations.size}) must have equal length"
        }
        require(vector.size == centroid.size) {
            "vector (${vector.size}) and centroid (${centroid.size}) must have equal length"
        }
        if (similarity == VectorSimilarity.Cosine) {
            require(VectorUtil.isUnitVector(vector)) { "Cosine vector must be unit length" }
            require(VectorUtil.isUnitVector(centroid)) { "Cosine centroid must be unit length" }
        }
        val intervalScratch = FloatArray(2)
        var vecMean = 0.0
        var vecVar = 0.0
        var norm2 = 0f
        var centroidDot = 0f
        var minVal = Float.MAX_VALUE
        var maxVal = -Float.MAX_VALUE
        for (i in vector.indices) {
            if (similarity != VectorSimilarity.Euclidean) {
                centroidDot += vector[i] * centroid[i]
            }
            vector[i] = vector[i] - centroid[i]
            minVal = min(minVal, vector[i])
            maxVal = max(maxVal, vector[i])
            norm2 += vector[i] * vector[i]
            val delta = vector[i] - vecMean
            vecMean += delta / (i + 1)
            vecVar += delta * (vector[i] - vecMean)
        }
        vecVar /= vector.size
        val vecStd = sqrt(vecVar)

        return Array(bits.size) { i ->
            val b = bits[i].toInt()
            require(b in 1..8) { "bits must be in 1..8, got $b" }
            require(destinations[i].size >= vector.size) {
                "destination[$i] length (${destinations[i].size}) < vector length (${vector.size})"
            }
            val points = 1 shl b
            val grid = MINIMUM_MSE_GRID[b - 1]
            intervalScratch[0] = clamp(grid[0] * vecStd + vecMean, minVal.toDouble(), maxVal.toDouble()).toFloat()
            intervalScratch[1] = clamp(grid[1] * vecStd + vecMean, minVal.toDouble(), maxVal.toDouble()).toFloat()
            optimizeIntervals(intervalScratch, vector, norm2, points)

            val nSteps = ((1 shl b) - 1).toFloat()
            val a = intervalScratch[0]
            val upper = intervalScratch[1]
            val step = (upper - a) / nSteps
            var sumQuery = 0
            val dest = destinations[i]
            for (h in vector.indices) {
                val xi = clamp(vector[h].toDouble(), a.toDouble(), upper.toDouble()).toFloat()
                val assignment = javaRoundFloat((xi - a) / step)
                sumQuery += assignment
                dest[h] = assignment.toByte()
            }
            QuantizationResult(
                lowerInterval = intervalScratch[0],
                upperInterval = intervalScratch[1],
                additionalCorrection = if (similarity == VectorSimilarity.Euclidean) norm2 else centroidDot,
                quantizedComponentSum = sumQuery,
            )
        }
    }

    /**
     * Quantizes [vector] centered around [centroid] using [bits] (`1..8`) per dimension, writing
     * quantized codes into [destination].
     *
     * Matches Lucene 10.6 behavior by subtracting [centroid] from [vector] in place.
     */
    public fun scalarQuantize(
        vector: FloatArray,
        destination: ByteArray,
        bits: Byte,
        centroid: FloatArray,
    ): QuantizationResult {
        val b = bits.toInt()
        require(b in 1..8) { "bits must be in 1..8, got $b" }
        require(vector.size <= destination.size) {
            "destination length (${destination.size}) < vector length (${vector.size})"
        }
        require(vector.size == centroid.size) {
            "vector (${vector.size}) and centroid (${centroid.size}) must have equal length"
        }
        if (similarity == VectorSimilarity.Cosine) {
            require(VectorUtil.isUnitVector(vector)) { "Cosine vector must be unit length" }
            require(VectorUtil.isUnitVector(centroid)) { "Cosine centroid must be unit length" }
        }
        val intervalScratch = FloatArray(2)
        val points = 1 shl b
        var vecMean = 0.0
        var vecVar = 0.0
        var norm2 = 0f
        var centroidDot = 0f
        var minVal = Float.MAX_VALUE
        var maxVal = -Float.MAX_VALUE
        for (i in vector.indices) {
            if (similarity != VectorSimilarity.Euclidean) {
                centroidDot += vector[i] * centroid[i]
            }
            vector[i] = vector[i] - centroid[i]
            minVal = min(minVal, vector[i])
            maxVal = max(maxVal, vector[i])
            norm2 += vector[i] * vector[i]
            val delta = vector[i] - vecMean
            vecMean += delta / (i + 1)
            vecVar += delta * (vector[i] - vecMean)
        }
        vecVar /= vector.size
        val vecStd = sqrt(vecVar)
        val grid = MINIMUM_MSE_GRID[b - 1]
        intervalScratch[0] = clamp(grid[0] * vecStd + vecMean, minVal.toDouble(), maxVal.toDouble()).toFloat()
        intervalScratch[1] = clamp(grid[1] * vecStd + vecMean, minVal.toDouble(), maxVal.toDouble()).toFloat()
        optimizeIntervals(intervalScratch, vector, norm2, points)

        val nSteps = ((1 shl b) - 1).toFloat()
        val a = intervalScratch[0]
        val upper = intervalScratch[1]
        val step = (upper - a) / nSteps
        var sumQuery = 0
        for (h in vector.indices) {
            val xi = clamp(vector[h].toDouble(), a.toDouble(), upper.toDouble()).toFloat()
            val assignment = javaRoundFloat((xi - a) / step)
            sumQuery += assignment
            destination[h] = assignment.toByte()
        }
        return QuantizationResult(
            lowerInterval = intervalScratch[0],
            upperInterval = intervalScratch[1],
            additionalCorrection = if (similarity == VectorSimilarity.Euclidean) norm2 else centroidDot,
            quantizedComponentSum = sumQuery,
        )
    }

    private fun loss(vector: FloatArray, interval: FloatArray, points: Int, norm2: Float): Double {
        val a = interval[0].toDouble()
        val b = interval[1].toDouble()
        val step = (b - a) / (points - 1.0f)
        val stepInv = 1.0 / step
        var xe = 0.0
        var e = 0.0
        for (v in vector) {
            val xi = v.toDouble()
            val xiq = a + step * javaRoundDouble((clamp(xi, a, b) - a) * stepInv)
            xe += xi * (xi - xiq)
            e += (xi - xiq) * (xi - xiq)
        }
        return (1.0 - lambda) * xe * xe / norm2 + lambda * e
    }

    private fun optimizeIntervals(initInterval: FloatArray, vector: FloatArray, norm2: Float, points: Int) {
        var initialLoss = loss(vector, initInterval, points, norm2)
        val scale = (1.0f - lambda) / norm2
        if (!scale.isFinite()) return
        for (i in 0 until iters) {
            val a = initInterval[0]
            val b = initInterval[1]
            val stepInv = (points - 1.0f) / (b - a)
            var daa = 0.0
            var dab = 0.0
            var dbb = 0.0
            var dax = 0.0
            var dbx = 0.0
            for (xi in vector) {
                val k = javaRoundDouble((clamp(xi.toDouble(), a.toDouble(), b.toDouble()) - a) * stepInv).toFloat()
                val s = k / (points - 1)
                daa += (1.0 - s) * (1.0 - s)
                dab += (1.0 - s) * s
                dbb += s * s
                dax += xi * (1.0 - s)
                dbx += xi * s
            }
            val m0 = scale * dax * dax + lambda * daa
            val m1 = scale * dax * dbx + lambda * dab
            val m2 = scale * dbx * dbx + lambda * dbb
            val det = m0 * m2 - m1 * m1
            if (det == 0.0) return
            val aOpt = ((m2 * dax - m1 * dbx) / det).toFloat()
            val bOpt = ((m0 * dbx - m1 * dax) / det).toFloat()
            if (abs(initInterval[0] - aOpt) < 1e-8 && abs(initInterval[1] - bOpt) < 1e-8) return
            val newLoss = loss(vector, floatArrayOf(aOpt, bOpt), points, norm2)
            if (newLoss > initialLoss) return
            initInterval[0] = aOpt
            initInterval[1] = bOpt
            initialLoss = newLoss
        }
    }

    public companion object {
        /** Default anisotropic trade-off parameter matching Lucene 10.6 (`0.1f`). */
        public const val DEFAULT_LAMBDA: Float = 0.1f

        /** Default coordinate-descent iteration limit matching Lucene 10.6 (`5`). */
        public const val DEFAULT_ITERS: Int = 5

        internal val MINIMUM_MSE_GRID: Array<FloatArray> = arrayOf(
            floatArrayOf(-0.798f, 0.798f),
            floatArrayOf(-1.493f, 1.493f),
            floatArrayOf(-2.051f, 2.051f),
            floatArrayOf(-2.514f, 2.514f),
            floatArrayOf(-2.916f, 2.916f),
            floatArrayOf(-3.278f, 3.278f),
            floatArrayOf(-3.611f, 3.611f),
            floatArrayOf(-3.922f, 3.922f),
        )

        /**
         * Reconstructs float vector elements in [dequantized] from unsigned quantized codes in
         * [quantized], [bits], interval `[lowerInterval, upperInterval]`, and [centroid].
         */
        public fun deQuantize(
            quantized: ByteArray,
            dequantized: FloatArray,
            bits: Byte,
            lowerInterval: Float,
            upperInterval: Float,
            centroid: FloatArray,
        ): FloatArray {
            val nSteps = (1 shl bits.toInt()) - 1
            val step = ((upperInterval - lowerInterval) / nSteps).toDouble()
            for (h in quantized.indices) {
                val xi = (quantized[h].toInt() and 0xFF).toDouble() * step + lowerInterval
                dequantized[h] = (xi + centroid[h]).toFloat()
            }
            return dequantized
        }

        /** Rounds [value] up to the nearest multiple of [bucket]. */
        public fun discretize(value: Int, bucket: Int): Int =
            ((value + (bucket - 1)) / bucket) * bucket

        /**
         * Transposes a 4-bit quantized vector [q] (values in `0..15`) into 4 striped bit-planes inside
         * [quantQueryByte] for bitwise dot products (`VectorUtil.int4BitDotProduct`).
         */
        public fun transposeHalfByte(q: ByteArray, quantQueryByte: ByteArray) {
            var i = 0
            while (i < q.size) {
                var lowerByte = 0
                var lowerMiddleByte = 0
                var upperMiddleByte = 0
                var upperByte = 0
                var j = 7
                while (j >= 0 && i < q.size) {
                    val v = q[i].toInt()
                    require(v in 0..15) { "half-byte value out of range 0..15: $v" }
                    lowerByte = lowerByte or ((v and 1) shl j)
                    lowerMiddleByte = lowerMiddleByte or (((v shr 1) and 1) shl j)
                    upperMiddleByte = upperMiddleByte or (((v shr 2) and 1) shl j)
                    upperByte = upperByte or (((v shr 3) and 1) shl j)
                    i++
                    j--
                }
                val index = ((i + 7) / 8) - 1
                quantQueryByte[index] = lowerByte.toByte()
                quantQueryByte[index + quantQueryByte.size / 4] = lowerMiddleByte.toByte()
                quantQueryByte[index + quantQueryByte.size / 2] = upperMiddleByte.toByte()
                quantQueryByte[index + 3 * quantQueryByte.size / 4] = upperByte.toByte()
            }
        }

        /** Packs binary (`0` or `1`) bytes from [vector] MSB-first into [packed]. */
        public fun packAsBinary(vector: ByteArray, packed: ByteArray) {
            var i = 0
            while (i < vector.size) {
                var result = 0
                var j = 7
                while (j >= 0 && i < vector.size) {
                    val v = vector[i].toInt()
                    require(v == 0 || v == 1) { "binary value must be 0 or 1, got $v" }
                    result = result or ((v and 1) shl j)
                    i++
                    j--
                }
                val index = ((i + 7) / 8) - 1
                require(index < packed.size) { "packed array too small for index $index" }
                packed[index] = result.toByte()
            }
        }

        /** Unpacks MSB-first bits from [packed] into `0`/`1` bytes in [vector]. */
        public fun unpackBinary(packed: ByteArray, vector: ByteArray) {
            var vectorIndex = 0
            for (packedIndex in packed.indices) {
                if (vectorIndex >= vector.size) break
                val packedByte = packed[packedIndex].toInt()
                var j = 7
                while (j >= 0 && vectorIndex < vector.size) {
                    vector[vectorIndex] = ((packedByte shr j) and 1).toByte()
                    vectorIndex++
                    j--
                }
            }
        }

        /**
         * Transposes a 2-bit quantized [vector] (values in `0..3`) into two bit-plane stripes in
         * [packed].
         */
        public fun transposeDibit(vector: ByteArray, packed: ByteArray) {
            val limit = vector.size - 7
            var i = 0
            var index = 0
            while (i < limit) {
                val lowerByte = ((vector[i].toInt() and 1) shl 7) or
                    ((vector[i + 1].toInt() and 1) shl 6) or
                    ((vector[i + 2].toInt() and 1) shl 5) or
                    ((vector[i + 3].toInt() and 1) shl 4) or
                    ((vector[i + 4].toInt() and 1) shl 3) or
                    ((vector[i + 5].toInt() and 1) shl 2) or
                    ((vector[i + 6].toInt() and 1) shl 1) or
                    (vector[i + 7].toInt() and 1)
                val upperByte = (((vector[i].toInt() shr 1) and 1) shl 7) or
                    (((vector[i + 1].toInt() shr 1) and 1) shl 6) or
                    (((vector[i + 2].toInt() shr 1) and 1) shl 5) or
                    (((vector[i + 3].toInt() shr 1) and 1) shl 4) or
                    (((vector[i + 4].toInt() shr 1) and 1) shl 3) or
                    (((vector[i + 5].toInt() shr 1) and 1) shl 2) or
                    (((vector[i + 6].toInt() shr 1) and 1) shl 1) or
                    ((vector[i + 7].toInt() shr 1) and 1)
                packed[index] = lowerByte.toByte()
                packed[index + packed.size / 2] = upperByte.toByte()
                i += 8
                index++
            }
            if (i == vector.size) return
            var lowerByte = 0
            var upperByte = 0
            var j = 7
            while (i < vector.size) {
                val v = vector[i].toInt()
                require(v in 0..3) { "dibit value out of range 0..3: $v" }
                lowerByte = lowerByte or ((v and 1) shl j)
                upperByte = upperByte or (((v shr 1) and 1) shl j)
                j--
                i++
            }
            packed[index] = lowerByte.toByte()
            packed[index + packed.size / 2] = upperByte.toByte()
        }

        /** Restores a 2-bit quantized [vector] from two-stripe packed bytes in [packed]. */
        public fun untransposeDibit(packed: ByteArray, vector: ByteArray) {
            val stripeSize = packed.size / 2
            val limit = vector.size - 7
            var i = 0
            var index = 0
            while (i < limit) {
                val lowerByte = packed[index].toInt()
                val upperByte = packed[index + stripeSize].toInt()
                vector[i] = (((lowerByte shr 7) and 1) or (((upperByte shr 7) and 1) shl 1)).toByte()
                vector[i + 1] = (((lowerByte shr 6) and 1) or (((upperByte shr 6) and 1) shl 1)).toByte()
                vector[i + 2] = (((lowerByte shr 5) and 1) or (((upperByte shr 5) and 1) shl 1)).toByte()
                vector[i + 3] = (((lowerByte shr 4) and 1) or (((upperByte shr 4) and 1) shl 1)).toByte()
                vector[i + 4] = (((lowerByte shr 3) and 1) or (((upperByte shr 3) and 1) shl 1)).toByte()
                vector[i + 5] = (((lowerByte shr 2) and 1) or (((upperByte shr 2) and 1) shl 1)).toByte()
                vector[i + 6] = (((lowerByte shr 1) and 1) or (((upperByte shr 1) and 1) shl 1)).toByte()
                vector[i + 7] = ((lowerByte and 1) or ((upperByte and 1) shl 1)).toByte()
                i += 8
                index++
            }
            if (i < vector.size) {
                val lowerByte = packed[index].toInt()
                val upperByte = packed[index + stripeSize].toInt()
                var j = 7
                while (i < vector.size) {
                    vector[i] = (((lowerByte shr j) and 1) or (((upperByte shr j) and 1) shl 1)).toByte()
                    j--
                    i++
                }
            }
        }

        private fun clamp(x: Double, a: Double, b: Double): Double = min(max(x, a), b)

        private fun javaRoundFloat(x: Float): Int {
            if (x.isNaN()) return 0
            if (x >= Int.MAX_VALUE.toFloat()) return Int.MAX_VALUE
            if (x <= Int.MIN_VALUE.toFloat()) return Int.MIN_VALUE
            return x.roundToInt()
        }

        private fun javaRoundDouble(x: Double): Long {
            if (x.isNaN()) return 0L
            if (x >= Long.MAX_VALUE.toDouble()) return Long.MAX_VALUE
            if (x <= Long.MIN_VALUE.toDouble()) return Long.MIN_VALUE
            return x.roundToLong()
        }
    }
}
