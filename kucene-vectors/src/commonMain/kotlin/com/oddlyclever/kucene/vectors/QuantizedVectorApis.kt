package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.VectorScorer
import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FieldInfo

/**
 * Shared base abstraction for scalar-quantized byte vector values, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.quantization.BaseQuantizedByteVectorValues`.
 */
public abstract class BaseQuantizedByteVectorValues : ByteVectorValues() {
    /** Creates a [VectorScorer] comparing stored quantized vectors against [query]. */
    public open fun scorer(query: FloatArray): VectorScorer =
        throw UnsupportedOperationException("${this::class.simpleName} does not support scorer()")

    /** Returns the backing quantized data slice if exposed by the codec, or `null`. */
    public open fun getSlice(): IndexInput? = null

    override fun copy(): BaseQuantizedByteVectorValues = this
}

/**
 * Legacy uniform-interval scalar quantized byte vectors storing a single per-vector score correction
 * constant, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.quantization.LegacyQuantizedByteVectorValues`.
 */
public abstract class LegacyQuantizedByteVectorValues : BaseQuantizedByteVectorValues() {
    /** Returns the shared [ScalarQuantizer] describing interval bounds, or `null`. */
    public open fun getScalarQuantizer(): ScalarQuantizer? = null

    /** Returns the precomputed score correction constant for quantized vector ordinal [ord]. */
    public abstract fun getScoreCorrectionConstant(ord: Int): Float

    override fun copy(): LegacyQuantizedByteVectorValues = this
}

/**
 * Optimized anisotropic scalar-quantized byte vector values carrying per-vector corrective terms
 * and bit-packing layout metadata via [ScalarEncoding], matching Apache Lucene 10.6's
 * `org.apache.lucene.util.quantization.QuantizedByteVectorValues`.
 */
public abstract class QuantizedByteVectorValues : BaseQuantizedByteVectorValues() {
    /** Returns the corrective [OptimizedScalarQuantizer.QuantizationResult] metadata for [ord]. */
    public abstract fun getCorrectiveTerms(ord: Int): OptimizedScalarQuantizer.QuantizationResult

    /** Returns the [OptimizedScalarQuantizer] associated with this vector set. */
    public abstract fun getQuantizer(): OptimizedScalarQuantizer

    /** Returns the [ScalarEncoding] describing bit widths and query asymmetry. */
    public abstract fun getScalarEncoding(): ScalarEncoding

    /** Returns the field centroid vector used during quantization. */
    public abstract fun getCentroid(): FloatArray

    /** Returns the precomputed centroid dot-product term. */
    public abstract fun getCentroidDP(): Float

    override fun copy(): QuantizedByteVectorValues = this

    /**
     * Packing format and wire identifier for quantized vector storage and query representation,
     * matching Lucene 10.6's `QuantizedByteVectorValues.ScalarEncoding`.
     */
    public enum class ScalarEncoding(
        private val wireNumber: Int,
        private val bits: Int,
        private val docBitsPerDim: Int,
        private val queryBits: Int = bits,
        private val queryBitsPerDim: Int = docBitsPerDim,
    ) {
        /** Standard 8-bit unsigned quantized vectors. */
        UNSIGNED_BYTE(0, 8, 8),

        /** Symmetric 4-bit nibble-packed quantized vectors. */
        PACKED_NIBBLE(1, 4, 4),

        /** 7-bit quantized vectors (8-bit aligned storage and queries). */
        SEVEN_BIT(2, 7, 8),

        /** Asymmetric 1-bit document vectors scored against 4-bit nibble queries. */
        SINGLE_BIT_QUERY_NIBBLE(3, 1, 1, 4, 4),

        /** Asymmetric 2-bit document vectors (two binary planes) scored against 4-bit nibble queries. */
        DIBIT_QUERY_NIBBLE(4, 2, 2, 4, 4) {
            override fun getDiscreteDimensions(dimensions: Int): Int {
                val queryDiscretized = ((dimensions * 4 + 7) / 8 * 8) / 4
                val docDiscretized = (dimensions + 7) / 8 * 8
                return maxOf(queryDiscretized, docDiscretized)
            }

            override fun getDocPackedLength(dimensions: Int): Int =
                2 * ((getDiscreteDimensions(dimensions) + 7) / 8)
        },
        ;

        /** Returns `true` when document and query bit widths differ asymmetrically. */
        public fun isAsymmetric(): Boolean = bits != queryBits

        /** Returns the codec serialization ID for this encoding. */
        public fun getWireNumber(): Int = wireNumber

        /** Returns the number of quantization bits per stored dimension. */
        public fun getBits(): Byte = bits.toByte()

        /** Returns the quantization bit width used when scoring queries. */
        public fun getQueryBits(): Byte = queryBits.toByte()

        /** Returns the padded discrete dimension count required by bit/nibble alignment. */
        public open fun getDiscreteDimensions(dimensions: Int): Int {
            if (queryBits == bits) {
                val totalBits = dimensions * docBitsPerDim
                return ((totalBits + 7) / 8 * 8) / docBitsPerDim
            }
            val queryDiscretized = ((dimensions * queryBitsPerDim + 7) / 8 * 8) / queryBitsPerDim
            val docDiscretized = ((dimensions * docBitsPerDim + 7) / 8 * 8) / docBitsPerDim
            return maxOf(queryDiscretized, docDiscretized)
        }

        /** Returns bit step per dimension used for document packing. */
        public fun getDocBitsPerDim(): Int = docBitsPerDim

        /** Returns bit step per dimension used for query packing. */
        public fun getQueryBitsPerDim(): Int = queryBitsPerDim

        /** Returns the packed byte length for stored vectors of dimensionality [dimensions]. */
        public open fun getDocPackedLength(dimensions: Int): Int =
            (getDiscreteDimensions(dimensions) * docBitsPerDim + 7) / 8

        /** Returns the packed byte length for query vectors of dimensionality [dimensions]. */
        public fun getQueryPackedLength(dimensions: Int): Int =
            (getDiscreteDimensions(dimensions) * queryBitsPerDim + 7) / 8

        public companion object {
            /** Resolves the [ScalarEncoding] corresponding to stored bit width [bits]. */
            public fun fromNumBits(bits: Int): ScalarEncoding =
                entries.firstOrNull { it.bits == bits }
                    ?: throw IllegalArgumentException("No encoding for $bits bits")

            /** Resolves the [ScalarEncoding] identified by codec [wireNumber], or `null` if unknown. */
            public fun fromWireNumber(wireNumber: Int): ScalarEncoding? =
                entries.firstOrNull { it.wireNumber == wireNumber }
        }
    }
}

/**
 * Codec reader contract providing access to scalar-quantized vectors and merge scorer suppliers,
 * matching Apache Lucene 10.6's `org.apache.lucene.util.quantization.QuantizedVectorsReader`.
 */
public interface QuantizedVectorsReader : AutoCloseable, Accountable {
    /** Returns the quantized vector values for [field], or `null` if absent. */
    public fun getQuantizedVectorValues(field: String): BaseQuantizedByteVectorValues?

    /** Returns the scalar quantization interval metadata for [field], or `null`. */
    public fun getQuantizationState(field: String): ScalarQuantizer?

    /**
     * Returns a [CloseableRandomVectorScorerSupplier] configured for merging [fieldInfo], or `null`
     * when quantized merge scoring is unavailable.
     */
    public fun getRandomVectorScorerSupplierForMerge(
        fieldInfo: FieldInfo,
    ): CloseableRandomVectorScorerSupplier?
}
