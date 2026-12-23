package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.VectorSimilarityKind

private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

/**
 * Computes similarity between two late-interaction multi-vectors using a token-level
 * [VectorSimilarityKind], matching Apache Lucene's `MultiVectorSimilarity`.
 */
public fun interface MultiVectorSimilarity {
    /** Computes the similarity score between multi-vectors [outer] and [inner]. */
    public fun compare(
        outer: Array<FloatArray>,
        inner: Array<FloatArray>,
        similarity: VectorSimilarityKind,
    ): Float

    public companion object {
        /**
         * Sum of per-query-token maximum token similarities (ColBERT MaxSim), matching Lucene's
         * `LateInteractionFloatValuesSource.ScoreFunction.SUM_MAX_SIM`.
         */
        public val SUM_MAX_SIM: MultiVectorSimilarity = MultiVectorSimilarity { queryVector, docVector, similarity ->
            if (docVector.isEmpty()) {
                Float.MIN_VALUE
            } else {
                var result = 0f
                for (q in queryVector) {
                    var maxSim = Float.MIN_VALUE
                    for (d in docVector) {
                        require(q.size == d.size) {
                            "Provided multi-vectors are incompatible. Their composing token vectors should have the same dimension, got ${q.size} != ${d.size}"
                        }
                        maxSim = maxOf(maxSim, VectorScores.score(similarity, q, d))
                    }
                    result = f32(result + maxSim)
                }
                result
            }
        }
    }
}

/**
 * A [BinaryDocValuesField] storing a multi-vector matrix of fixed-dimension float token vectors
 * for late-interaction models (ColBERT MaxSim), encoded byte-for-byte compatibly with Apache
 * Lucene's `LateInteractionField`.
 */
public class LateInteractionField(
    name: String,
    value: Array<FloatArray>,
) : BinaryDocValuesField(name, encode(value)) {
    /** Decodes and returns a copy of the stored multi-vector matrix. */
    public fun getValue(): Array<FloatArray> = decode(binaryValue)

    /** Replaces the encoded multi-vector matrix with [value], matching Lucene's `LateInteractionField.setValue`. */
    public fun setValue(value: Array<FloatArray>) {
        updateBinaryValue(encode(value))
    }

    public companion object {
        /** Encodes [value] into little-endian bytes (`[dim:int32, vectors...]`), matching Lucene. */
        public fun encode(value: Array<FloatArray>): ByteArray {
            require(value.isNotEmpty()) { "Value should not be null or empty" }
            require(value[0].isNotEmpty()) { "Composing token vectors should not be null or empty" }
            val dim = value[0].size
            for (i in 1 until value.size) {
                require(value[i].size == dim) {
                    "Composing token vectors should have the same dimension. Mismatching dimensions detected between token[0] and token[$i], $dim != ${value[i].size}"
                }
            }
            val bytes = ByteArray(4 + value.size * dim * 4)
            writeLeInt(bytes, 0, dim)
            var offset = 4
            for (vec in value) {
                for (f in vec) {
                    writeLeInt(bytes, offset, f.toRawBits())
                    offset += 4
                }
            }
            return bytes
        }

        /** Decodes a payload produced by [encode] back into a multi-vector matrix. */
        public fun decode(payload: ByteArray): Array<FloatArray> {
            require(payload.size >= 4) { "LateInteractionField payload too short: ${payload.size}" }
            val dim = readLeInt(payload, 0)
            require(dim > 0) { "Invalid token vector dimension: $dim" }
            val numVectors = (payload.size - 4) / (dim * 4)
            require(numVectors * dim * 4 + 4 == payload.size) {
                "Provided payload does not appear to have been encoded via LateInteractionField.encode. Payload length should be equal to 4 + numVectors * tokenVectorDimension, got ${payload.size} != 4 + $numVectors * $dim"
            }
            var offset = 4
            return Array(numVectors) {
                FloatArray(dim) {
                    val v = Float.fromBits(readLeInt(payload, offset))
                    offset += 4
                    v
                }
            }
        }

        private fun writeLeInt(dest: ByteArray, offset: Int, v: Int) {
            dest[offset] = v.toByte()
            dest[offset + 1] = (v ushr 8).toByte()
            dest[offset + 2] = (v ushr 16).toByte()
            dest[offset + 3] = (v ushr 24).toByte()
        }

        private fun readLeInt(src: ByteArray, offset: Int): Int =
            (src[offset].toInt() and 0xFF) or
                ((src[offset + 1].toInt() and 0xFF) shl 8) or
                ((src[offset + 2].toInt() and 0xFF) shl 16) or
                ((src[offset + 3].toInt() and 0xFF) shl 24)
    }
}

/**
 * Re-scores top-N first-pass results using a [DoubleValuesSource.LateInteraction] field,
 * matching Apache Lucene's `LateInteractionRescorer`.
 */
public open class LateInteractionRescorer(
    valuesSource: DoubleValuesSource.LateInteraction,
) : DoubleValuesSourceRescorer(valuesSource) {
    override fun combine(firstPassScore: Float, valuePresent: Boolean, sourceValue: Double): Float =
        if (valuePresent) sourceValue.toFloat() else 0f

    public companion object {
        /** Creates a [LateInteractionRescorer] assigning `0f` when a document has no value. */
        public fun create(
            fieldName: String,
            queryVector: Array<FloatArray>,
            similarity: VectorSimilarityKind = VectorSimilarityKind.COSINE,
        ): LateInteractionRescorer =
            LateInteractionRescorer(DoubleValuesSource.LateInteraction(fieldName, queryVector, similarity))

        /** Creates a [LateInteractionRescorer] falling back to `firstPassScore` when missing. */
        public fun withFallbackToFirstPassScore(
            fieldName: String,
            queryVector: Array<FloatArray>,
            similarity: VectorSimilarityKind = VectorSimilarityKind.COSINE,
        ): LateInteractionRescorer =
            object : LateInteractionRescorer(DoubleValuesSource.LateInteraction(fieldName, queryVector, similarity)) {
                override fun combine(firstPassScore: Float, valuePresent: Boolean, sourceValue: Double): Float =
                    if (valuePresent) sourceValue.toFloat() else firstPassScore
            }
    }
}
