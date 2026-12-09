package com.oddlyclever.kucene.vectors

import kotlin.math.max
import kotlin.math.sqrt

/**
 * Similarity functions matching Apache Lucene's `VectorSimilarityFunction`, producing
 * non-negative similarity scores where larger values indicate closer vectors.
 */
public enum class VectorSimilarity {
    /** Squared Euclidean distance mapped to `(0, 1]` via `1 / (1 + sum((a[i] - b[i])^2))`. */
    Euclidean,

    /** Dot product mapped to `[0, 1]` via `max((1 + dot(a, b)) / 2, 0)` (assumes unit vectors). */
    DotProduct,

    /** Cosine similarity mapped to `[0, 1]` via `max((1 + cos(a, b)) / 2, 0)`. */
    Cosine,

    /** Maximum inner product scaled to positive scores without unit-length normalization. */
    MaximumInnerProduct,
    ;

    /**
     * Computes similarity between [a] and [b], validating matching lengths and finite values.
     *
     * @throws IllegalArgumentException if dimensions differ, any element is non-finite, or a
     * vector has zero magnitude when using [Cosine].
     */
    public fun compare(a: FloatArray, b: FloatArray): Float {
        require(a.size == b.size) { "Vector dimensions differ: ${a.size} != ${b.size}" }
        checkFinite(a)
        checkFinite(b)
        if (this == Cosine) {
            require(!isZeroVector(a) && !isZeroVector(b)) { "Cosine similarity requires non-zero vector magnitude" }
        }
        return scoreUnchecked(a, b)
    }

    /**
     * Computes similarity between signed byte vectors [a] and [b], validating matching lengths and
     * non-zero magnitude when using [Cosine].
     *
     * @throws IllegalArgumentException if dimensions differ or a vector has zero magnitude when using
     * [Cosine].
     */
    public fun compare(a: ByteArray, b: ByteArray): Float {
        require(a.size == b.size) { "Vector dimensions differ: ${a.size} != ${b.size}" }
        if (this == Cosine) {
            require(!isZeroByteVector(a) && !isZeroByteVector(b)) {
                "Cosine similarity requires non-zero vector magnitude"
            }
        }
        return scoreUnchecked(a, b)
    }

    /**
     * Computes the similarity without any validation, for vectors already checked on the way in:
     * same length, finite, and non-zero for [Cosine]. This is the hot path of [HnswVectorIndex].
     */
    internal fun scoreUnchecked(a: FloatArray, b: FloatArray): Float = when (this) {
        Euclidean -> {
            var sumSq = 0.0
            for (i in a.indices) {
                val d = a[i].toDouble() - b[i].toDouble()
                sumSq += d * d
            }
            (1.0 / (1.0 + sumSq)).toFloat()
        }
        DotProduct -> max(((1.0 + dotProduct(a, b)) / 2.0).toFloat(), 0.0f)
        Cosine -> {
            var dot = 0.0
            var normA = 0.0
            var normB = 0.0
            for (i in a.indices) {
                val va = a[i].toDouble()
                val vb = b[i].toDouble()
                dot += va * vb
                normA += va * va
                normB += vb * vb
            }
            max(((1.0 + dot / (sqrt(normA) * sqrt(normB))) / 2.0).toFloat(), 0.0f)
        }
        MaximumInnerProduct -> {
            val dot = dotProduct(a, b).toFloat()
            scaleMaxInnerProductScore(dot)
        }
    }

    /**
     * Computes similarity on validated signed byte vectors, matching Apache Lucene's
     * `VectorSimilarityFunction.compare(byte[], byte[])`.
     */
    internal fun scoreUnchecked(a: ByteArray, b: ByteArray): Float = when (this) {
        Euclidean -> 1.0f / (1.0f + byteSquareDistance(a, b).toFloat())
        DotProduct -> {
            val denom = (a.size * (1 shl 15)).toFloat()
            0.5f + byteDotProduct(a, b).toFloat() / denom
        }
        Cosine -> {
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
            val cos = (sum.toDouble() / sqrt(norm1.toDouble() * norm2.toDouble())).toFloat()
            (1.0f + cos) / 2.0f
        }
        MaximumInnerProduct -> scaleMaxInnerProductScore(byteDotProduct(a, b).toFloat())
    }
}

internal fun checkFinite(v: FloatArray): FloatArray {
    for (i in v.indices) {
        require(v[i].isFinite()) { "Non-finite value at vector[$i]=${v[i]}" }
    }
    return v
}

internal fun isZeroVector(v: FloatArray): Boolean = v.all { it == 0.0f }

internal fun isZeroByteVector(v: ByteArray): Boolean = v.all { it == 0.toByte() }

internal fun scaleMaxInnerProductScore(dot: Float): Float =
    if (dot < 0.0f) 1.0f / (1.0f - dot) else dot + 1.0f

internal fun byteDotProduct(a: ByteArray, b: ByteArray): Int {
    var total = 0
    for (i in a.indices) {
        total += a[i].toInt() * b[i].toInt()
    }
    return total
}

internal fun byteSquareDistance(a: ByteArray, b: ByteArray): Int {
    var squareSum = 0
    for (i in a.indices) {
        val diff = a[i].toInt() - b[i].toInt()
        squareSum += diff * diff
    }
    return squareSum
}

internal fun uint8DotProduct(a: ByteArray, b: ByteArray): Int {
    var total = 0
    for (i in a.indices) {
        total += (a[i].toInt() and 0xFF) * (b[i].toInt() and 0xFF)
    }
    return total
}

internal fun uint8SquareDistance(a: ByteArray, b: ByteArray): Int {
    var squareSum = 0
    for (i in a.indices) {
        val diff = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        squareSum += diff * diff
    }
    return squareSum
}

private fun dotProduct(a: FloatArray, b: FloatArray): Double {
    var sum = 0.0
    for (i in a.indices) {
        sum += a[i].toDouble() * b[i].toDouble()
    }
    return sum
}
