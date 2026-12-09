package com.oddlyclever.kucene.vectors

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Vector similarity, math, quantization, and candidate filtering utilities matching Apache Lucene
 * 10.6's `org.apache.lucene.util.VectorUtil`.
 *
 * Float operations match Lucene's scalar (`lucene.useScalarFMA=false`) accumulation order and coerce
 * intermediates to IEEE 754 `float32` so JVM, Native, and Kotlin/JS produce consistent results.
 */
public object VectorUtil {
    /** Tolerance around unit squared norm used by [isUnitVector] and [l2normalize]. */
    public const val UNIT_VECTOR_EPSILON: Float = 1e-4f

    /**
     * Returns the dot product of [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun dotProduct(a: FloatArray, b: FloatArray): Float {
        requireSameLength(a.size, b.size)
        var res = 0f
        var i = 0
        if (a.size > 32) {
            var acc1 = 0f
            var acc2 = 0f
            var acc3 = 0f
            var acc4 = 0f
            val upperBound = a.size and 3.inv()
            while (i < upperBound) {
                acc1 = f32(f32(a[i] * b[i]) + acc1)
                acc2 = f32(f32(a[i + 1] * b[i + 1]) + acc2)
                acc3 = f32(f32(a[i + 2] * b[i + 2]) + acc3)
                acc4 = f32(f32(a[i + 3] * b[i + 3]) + acc4)
                i += 4
            }
            res = f32(res + f32(f32(f32(acc1 + acc2) + acc3) + acc4))
        }
        while (i < a.size) {
            res = f32(f32(a[i] * b[i]) + res)
            i++
        }
        return res
    }

    /**
     * Returns the raw cosine similarity between float vectors [a] and [b] (`dot(a, b) / (||a|| * ||b||)`).
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun cosine(a: FloatArray, b: FloatArray): Float {
        requireSameLength(a.size, b.size)
        var sum = 0.0f
        var norm1 = 0.0f
        var norm2 = 0.0f
        var i = 0
        if (a.size > 32) {
            var sum1 = 0.0f
            var sum2 = 0.0f
            var norm11 = 0.0f
            var norm12 = 0.0f
            var norm21 = 0.0f
            var norm22 = 0.0f
            val upperBound = a.size and 1.inv()
            while (i < upperBound) {
                sum1 = f32(f32(a[i] * b[i]) + sum1)
                norm11 = f32(f32(a[i] * a[i]) + norm11)
                norm21 = f32(f32(b[i] * b[i]) + norm21)

                sum2 = f32(f32(a[i + 1] * b[i + 1]) + sum2)
                norm12 = f32(f32(a[i + 1] * a[i + 1]) + norm12)
                norm22 = f32(f32(b[i + 1] * b[i + 1]) + norm22)
                i += 2
            }
            sum = f32(sum + f32(sum1 + sum2))
            norm1 = f32(norm1 + f32(norm11 + norm12))
            norm2 = f32(norm2 + f32(norm21 + norm22))
        }
        while (i < a.size) {
            sum = f32(f32(a[i] * b[i]) + sum)
            norm1 = f32(f32(a[i] * a[i]) + norm1)
            norm2 = f32(f32(b[i] * b[i]) + norm2)
            i++
        }
        return f32(sum.toDouble() / sqrt(norm1.toDouble() * norm2.toDouble()))
    }

    /**
     * Returns the sum of squared differences of float vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun squareDistance(a: FloatArray, b: FloatArray): Float {
        requireSameLength(a.size, b.size)
        var res = 0.0f
        var i = 0
        if (a.size > 32) {
            var acc1 = 0.0f
            var acc2 = 0.0f
            var acc3 = 0.0f
            var acc4 = 0.0f
            val upperBound = a.size and 3.inv()
            while (i < upperBound) {
                val diff1 = f32(a[i] - b[i])
                acc1 = f32(f32(diff1 * diff1) + acc1)

                val diff2 = f32(a[i + 1] - b[i + 1])
                acc2 = f32(f32(diff2 * diff2) + acc2)

                val diff3 = f32(a[i + 2] - b[i + 2])
                acc3 = f32(f32(diff3 * diff3) + acc3)

                val diff4 = f32(a[i + 3] - b[i + 3])
                acc4 = f32(f32(diff4 * diff4) + acc4)
                i += 4
            }
            res = f32(res + f32(f32(f32(acc1 + acc2) + acc3) + acc4))
        }
        while (i < a.size) {
            val diff = f32(a[i] - b[i])
            res = f32(f32(diff * diff) + res)
            i++
        }
        return res
    }

    /**
     * Normalizes [v] in place to unit L2 length and returns [v].
     *
     * @throws IllegalArgumentException if [v] has zero norm.
     */
    public fun l2normalize(v: FloatArray): FloatArray = l2normalize(v, throwOnZero = true)

    /**
     * Normalizes [v] in place to unit L2 length, returning [v]. If [v] already satisfies
     * [isUnitVector], it is returned unmodified. When [v] has zero norm, throws an
     * [IllegalArgumentException] if [throwOnZero] is `true`, or returns [v] unchanged otherwise.
     */
    public fun l2normalize(v: FloatArray, throwOnZero: Boolean): FloatArray {
        val squaredNorm = dotProduct(v, v).toDouble()
        if (squaredNorm == 0.0) {
            require(!throwOnZero) { "Cannot normalize a zero-length vector" }
            return v
        }
        if (abs(squaredNorm - 1.0) <= UNIT_VECTOR_EPSILON.toDouble()) {
            return v
        }
        val l2norm = f32(sqrt(squaredNorm))
        for (i in v.indices) {
            v[i] = f32(v[i] / l2norm)
        }
        return v
    }

    /** Returns `true` when the squared norm of [v] is within [UNIT_VECTOR_EPSILON] of `1.0`. */
    public fun isUnitVector(v: FloatArray): Boolean {
        val squaredNorm = dotProduct(v, v).toDouble()
        return isUnitVector(squaredNorm)
    }

    /** Returns `true` when [squaredNorm] is within [UNIT_VECTOR_EPSILON] of `1.0`. */
    public fun isUnitVector(squaredNorm: Double): Boolean =
        abs(squaredNorm - 1.0) <= UNIT_VECTOR_EPSILON.toDouble()

    /**
     * Adds [v] in place into [u] (`u[i] += v[i]`).
     *
     * @throws IllegalArgumentException if [u] and [v] have different lengths.
     */
    public fun add(u: FloatArray, v: FloatArray) {
        requireSameLength(u.size, v.size)
        for (i in u.indices) {
            u[i] = f32(u[i] + v[i])
        }
    }

    /**
     * Validates that all elements of [v] are finite and returns [v] for call chaining.
     *
     * @throws IllegalArgumentException if any element is `NaN` or infinite.
     */
    public fun checkFinite(v: FloatArray): FloatArray {
        for (i in v.indices) {
            require(v[i].isFinite()) { "non-finite value at vector[$i]=${v[i]}" }
        }
        return v
    }

    /** Returns `true` if every element of [v] equals `0.0f`. */
    public fun isZeroVector(v: FloatArray): Boolean = v.all { it == 0.0f }

    /** Returns `true` if every byte of [v] equals `0`. */
    public fun isZeroVector(v: ByteArray): Boolean = v.all { it == 0.toByte() }

    /**
     * Dot product computed over signed byte vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun dotProduct(a: ByteArray, b: ByteArray): Int {
        requireSameLength(a.size, b.size)
        return byteDotProduct(a, b)
    }

    /**
     * Raw cosine similarity (`dot / sqrt(norm1 * norm2)`) between signed byte vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun cosine(a: ByteArray, b: ByteArray): Float {
        requireSameLength(a.size, b.size)
        var sum = 0
        var norm1 = 0
        var norm2 = 0
        for (i in a.indices) {
            val e1 = a[i].toInt()
            val e2 = b[i].toInt()
            sum += e1 * e2
            norm1 += e1 * e1
            norm2 += e2 * e2
        }
        return f32(sum.toDouble() / sqrt(norm1.toDouble() * norm2.toDouble()))
    }

    /**
     * Sum of squared differences over signed byte vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun squareDistance(a: ByteArray, b: ByteArray): Int {
        requireSameLength(a.size, b.size)
        return byteSquareDistance(a, b)
    }

    /**
     * Dot product computed over unsigned (`0..255`) byte vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun uint8DotProduct(a: ByteArray, b: ByteArray): Int {
        requireSameLength(a.size, b.size)
        return com.oddlyclever.kucene.vectors.uint8DotProduct(a, b)
    }

    /**
     * Sum of squared differences over unsigned (`0..255`) byte vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun uint8SquareDistance(a: ByteArray, b: ByteArray): Int {
        requireSameLength(a.size, b.size)
        return com.oddlyclever.kucene.vectors.uint8SquareDistance(a, b)
    }

    /**
     * Dot product computed over unpacked `uint4` (`0..15`) vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun int4DotProduct(a: ByteArray, b: ByteArray): Int = dotProduct(a, b)

    /**
     * Dot product between an [unpacked] `uint4` vector and a nibble-[packed] `uint4` vector where
     * `packed[i] = (raw[i] << 4) | raw[packed.size + i]`.
     *
     * @throws IllegalArgumentException if `packed.size != ((unpacked.size + 1) ushr 1)`.
     */
    public fun int4DotProductSinglePacked(unpacked: ByteArray, packed: ByteArray): Int {
        require(packed.size == ((unpacked.size + 1) ushr 1)) {
            "vector dimensions differ: ${unpacked.size} != 2 * ${packed.size}"
        }
        var total = 0
        for (i in packed.indices) {
            val packedByte = packed[i].toInt()
            val unpacked1 = unpacked[i].toInt()
            val unpacked2 = unpacked[i + packed.size].toInt()
            total += (packedByte and 0x0F) * unpacked2
            total += ((packedByte and 0xFF) ushr 4) * unpacked1
        }
        return total
    }

    /**
     * Dot product between two nibble-packed `uint4` vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun int4DotProductBothPacked(a: ByteArray, b: ByteArray): Int {
        requireSameLength(a.size, b.size)
        var total = 0
        for (i in a.indices) {
            val aByte = a[i].toInt()
            val bByte = b[i].toInt()
            total += (aByte and 0x0F) * (bByte and 0x0F)
            total += ((aByte and 0xFF) ushr 4) * ((bByte and 0xFF) ushr 4)
        }
        return total
    }

    /**
     * Sum of squared differences over unpacked `uint4` (`0..15`) vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun int4SquareDistance(a: ByteArray, b: ByteArray): Int = squareDistance(a, b)

    /**
     * Sum of squared differences between an [unpacked] `uint4` vector and a nibble-[packed] vector.
     *
     * @throws IllegalArgumentException if `packed.size != ((unpacked.size + 1) ushr 1)`.
     */
    public fun int4SquareDistanceSinglePacked(unpacked: ByteArray, packed: ByteArray): Int {
        require(packed.size == ((unpacked.size + 1) ushr 1)) {
            "vector dimensions differ: ${unpacked.size} != 2 * ${packed.size}"
        }
        var total = 0
        for (i in packed.indices) {
            val packedByte = packed[i].toInt()
            val unpacked1 = unpacked[i].toInt()
            val unpacked2 = unpacked[i + packed.size].toInt()
            val diff1 = (packedByte and 0x0F) - unpacked2
            val diff2 = ((packedByte and 0xFF) ushr 4) - unpacked1
            total += diff1 * diff1 + diff2 * diff2
        }
        return total
    }

    /**
     * Sum of squared differences between two nibble-packed `uint4` vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun int4SquareDistanceBothPacked(a: ByteArray, b: ByteArray): Int {
        requireSameLength(a.size, b.size)
        var total = 0
        for (i in a.indices) {
            val aByte = a[i].toInt()
            val bByte = b[i].toInt()
            val diff1 = (aByte and 0x0F) - (bByte and 0x0F)
            val diff2 = ((aByte and 0xFF) ushr 4) - ((bByte and 0xFF) ushr 4)
            total += diff1 * diff1 + diff2 * diff2
        }
        return total
    }

    /**
     * Unpacks `uint4` nibbles from [packed] into [unpacked], placing high nibbles in the first
     * half of [unpacked] and low nibbles in the second half.
     *
     * @throws IllegalArgumentException if `unpacked.size != packed.size * 2`.
     */
    public fun int4Unpack(packed: ByteArray, unpacked: ByteArray) {
        require(unpacked.size == packed.size * 2) {
            "vector dimensions differ: ${unpacked.size} != 2 * ${packed.size}"
        }
        for (i in packed.indices) {
            val b = packed[i].toInt()
            unpacked[i] = ((b ushr 4) and 0x0F).toByte()
            unpacked[packed.size + i] = (b and 0x0F).toByte()
        }
    }

    /**
     * Dot product between a 4-stripe transposed `int4` query vector [q] and a packed binary document
     * vector [d] (`q.size == d.size * 4`).
     *
     * @throws IllegalArgumentException if `q.size != d.size * 4`.
     */
    public fun int4BitDotProduct(q: ByteArray, d: ByteArray): Long {
        require(q.size == d.size * 4) {
            "vector dimensions incompatible: ${q.size} != 4 x ${d.size}"
        }
        return int4BitDotProductStripe(q, d, dOffset = 0, stripeSize = d.size)
    }

    /**
     * Dot product between a 4-stripe transposed `int4` query vector [q] and a 2-stripe transposed
     * 2-bit document vector [d] (`q.size == d.size * 2`).
     *
     * @throws IllegalArgumentException if `q.size != d.size * 2`.
     */
    public fun int4DibitDotProduct(q: ByteArray, d: ByteArray): Long {
        require(q.size == d.size * 2) {
            "vector dimensions incompatible: ${q.size} != 2 x ${d.size}"
        }
        val stripeSize = d.size / 2
        val ret0 = int4BitDotProductStripe(q, d, dOffset = 0, stripeSize = stripeSize)
        val ret1 = int4BitDotProductStripe(q, d, dOffset = stripeSize, stripeSize = stripeSize)
        return ret0 + (ret1 shl 1)
    }

    private fun int4BitDotProductStripe(q: ByteArray, d: ByteArray, dOffset: Int, stripeSize: Int): Long {
        var ret = 0L
        for (i in 0 until 4) {
            val qBase = i * stripeSize
            var subRet = 0L
            for (r in 0 until stripeSize) {
                subRet += ((q[qBase + r].toInt() and d[dOffset + r].toInt()) and 0xFF).countOneBits()
            }
            ret += subRet shl i
        }
        return ret
    }

    /**
     * Returns the Hamming distance (number of differing bits) across packed bit vectors [a] and [b].
     *
     * @throws IllegalArgumentException if [a] and [b] have different lengths.
     */
    public fun xorBitCount(a: ByteArray, b: ByteArray): Int {
        requireSameLength(a.size, b.size)
        var distance = 0
        for (i in a.indices) {
            distance += ((a[i].toInt() xor b[i].toInt()) and 0xFF).countOneBits()
        }
        return distance
    }

    /**
     * Signed byte dot product scaled into `[0, 1]` as `0.5f + dotProduct(a, b) / (a.size * 32768f)`.
     */
    public fun dotProductScore(a: ByteArray, b: ByteArray): Float {
        val denom = (a.size * (1 shl 15)).toFloat()
        return f32(0.5f + f32(dotProduct(a, b).toFloat() / denom))
    }

    /**
     * Maps a raw dot product for [VectorSimilarity.MaximumInnerProduct] to a strictly positive
     * similarity score (`dot + 1` when `dot >= 0`, `1 / (1 - dot)` otherwise).
     */
    public fun scaleMaxInnerProductScore(vectorDotProductSimilarity: Float): Float =
        if (vectorDotProductSimilarity < 0f) {
            f32(1f / (1f + (-1f * vectorDotProductSimilarity)))
        } else {
            f32(vectorDotProductSimilarity + 1f)
        }

    /** Normalizes a dot product or cosine similarity in `[-1, 1]` into `[0, 1]`. */
    public fun normalizeToUnitInterval(value: Float): Float = max(f32(f32(1f + value) / 2f), 0f)

    /** Normalizes a non-negative squared Euclidean distance into `(0, 1]`. */
    public fun normalizeDistanceToUnitInterval(squaredDistance: Float): Float =
        f32(1.0f / f32(1.0f + squaredDistance))

    /**
     * Finds the first index in `[from, to)` of sorted array [buffer] whose element is `>= target`,
     * or returns [to] if no such element exists.
     */
    public fun findNextGEQ(buffer: IntArray, target: Int, from: Int, to: Int): Int {
        for (i in from until to) {
            if (buffer[i] >= target) {
                return i
            }
        }
        return to
    }

    /**
     * Scalar quantizes [vector] into [dest] using precomputed [scale], [alpha], [minQuantile], and
     * [maxQuantile], returning the corrective score offset.
     *
     * @throws IllegalArgumentException if [vector] and [dest] have different lengths.
     */
    public fun minMaxScalarQuantize(
        vector: FloatArray,
        dest: ByteArray,
        scale: Float,
        alpha: Float,
        minQuantile: Float,
        maxQuantile: Float,
    ): Float {
        require(vector.size == dest.size) { "source and destination arrays should be the same size" }
        var correction = 0f
        for (i in vector.indices) {
            correction = f32(
                correction + quantizeFloat(
                    v = vector[i],
                    dest = dest,
                    destIndex = i,
                    scale = scale,
                    alpha = alpha,
                    minQuantile = minQuantile,
                    maxQuantile = maxQuantile,
                ),
            )
        }
        return correction
    }

    /**
     * Recalculates the corrective offset for already-quantized [vector] when transitioning from
     * ([oldAlpha], [oldMinQuantile]) to ([scale], [alpha], [minQuantile], [maxQuantile]).
     */
    public fun recalculateOffset(
        vector: ByteArray,
        oldAlpha: Float,
        oldMinQuantile: Float,
        scale: Float,
        alpha: Float,
        minQuantile: Float,
        maxQuantile: Float,
    ): Float {
        var correction = 0f
        for (i in vector.indices) {
            val v = f32(f32(oldAlpha * (vector[i].toInt() and 0xFF)) + oldMinQuantile)
            correction = f32(
                correction + quantizeFloat(
                    v = v,
                    dest = null,
                    destIndex = 0,
                    scale = scale,
                    alpha = alpha,
                    minQuantile = minQuantile,
                    maxQuantile = maxQuantile,
                ),
            )
        }
        return correction
    }

    /**
     * Compacts paired [docBuffer] and [scoreBuffer] entries in `0 until upTo`, retaining entries
     * with `scoreBuffer[i] >= minScoreInclusive`, and returns the number of retained entries.
     *
     * @throws IllegalArgumentException if array lengths mismatch or are shorter than [upTo].
     */
    public fun filterByScore(
        docBuffer: IntArray,
        scoreBuffer: DoubleArray,
        minScoreInclusive: Double,
        upTo: Int,
    ): Int {
        require(docBuffer.size == scoreBuffer.size && docBuffer.size >= upTo) {
            "docBuffer and scoreBuffer should keep same length and at least as long as upTo"
        }
        var kept = 0
        for (i in 0 until upTo) {
            val docId = docBuffer[i]
            val score = scoreBuffer[i]
            docBuffer[kept] = docId
            scoreBuffer[kept] = score
            if (score >= minScoreInclusive) {
                kept++
            }
        }
        return kept
    }

    private fun quantizeFloat(
        v: Float,
        dest: ByteArray?,
        destIndex: Int,
        scale: Float,
        alpha: Float,
        minQuantile: Float,
        maxQuantile: Float,
    ): Float {
        val dx = f32(v - minQuantile)
        val dxc = f32(max(minQuantile, min(maxQuantile, v)) - minQuantile)
        val roundedDxs = javaRound(f32(scale * dxc))
        val dxq = f32(roundedDxs * alpha)
        if (dest != null) {
            dest[destIndex] = roundedDxs.toByte()
        }
        val first = f32(minQuantile * f32(v - f32(minQuantile / 2.0f)))
        val second = f32(f32(dx - dxq) * dxq)
        return f32(first + second)
    }

    private fun javaRound(x: Float): Int = if (x.isNaN()) 0 else floor(x.toDouble() + 0.5).toInt()

    private fun f32(v: Double): Float = Float.fromBits(v.toFloat().toRawBits())

    private fun f32(v: Float): Float = Float.fromBits(v.toRawBits())

    private fun requireSameLength(aLen: Int, bLen: Int) {
        require(aLen == bLen) { "vector dimensions differ: $aLen!=$bLen" }
    }
}
