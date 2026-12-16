package com.oddlyclever.kucene

import kotlin.math.ln
import kotlin.math.pow

/** How a [FeatureQuery] turns a feature value into a score, as the functions behind Lucene's `FeatureField` queries. */
public sealed class FeatureFunction {
    /** `weight * value`. */
    public data object Linear : FeatureFunction()

    /** `weight * ln(scalingFactor + value)`; [scalingFactor] must be at least `1`. */
    public data class Log(public val scalingFactor: Float) : FeatureFunction() {
        init {
            require(scalingFactor >= 1 && scalingFactor.isFinite()) { "scalingFactor must be >= 1, got: $scalingFactor" }
        }
    }

    /**
     * `weight * value / (value + pivot)`. A null [pivot] is computed from the index as Lucene does: the decoded
     * average frequency of the feature's term.
     */
    public data class Saturation(public val pivot: Float? = null) : FeatureFunction() {
        init {
            require(pivot == null || (pivot > 0 && pivot.isFinite())) { "pivot must be > 0, got: $pivot" }
        }
    }

    /** `weight * value^exp / (value^exp + pivot^exp)`. */
    public data class Sigmoid(public val pivot: Float, public val exp: Float) : FeatureFunction() {
        init {
            require(pivot > 0 && pivot.isFinite()) { "pivot must be > 0, got: $pivot" }
            require(exp > 0 && exp.isFinite()) { "exp must be > 0, got: $exp" }
        }
    }
}

/**
 * Scores documents by a static feature stored the way Lucene's `FeatureField` stores it, as the frequency of
 * term [feature] in [field], like `FeatureField.newLinearQuery`, `newLogQuery`, `newSaturationQuery` and
 * `newSigmoidQuery`. Matches every document that has the feature. [weight] must be in `(0, 64]`.
 */
public data class FeatureQuery(
    public val field: String,
    public val feature: String,
    public val function: FeatureFunction,
    public val weight: Float = 1f,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val scores = searcher.featureLeafScores(this, weight * boost)
        return boostedLeafWeight(searcher, this, boost, scores)
    }


    init {
        require(weight > 0 && weight <= MAX_WEIGHT) { "weight must be in (0, $MAX_WEIGHT], got: $weight" }
    }

    public companion object {
        /** The largest weight Lucene's feature queries accept. */
        public const val MAX_WEIGHT: Float = 64f

        private val MAX_FREQ: Int = Float.MAX_VALUE.toRawBits() ushr 15

        /** The feature value a stored term frequency encodes, as Lucene's `FeatureField.decodeFeatureValue`. */
        internal fun decode(freq: Float): Float = if (freq > MAX_FREQ) Float.MAX_VALUE else Float.fromBits(freq.toInt() shl 15)
    }
}

internal object FeatureScoring {
    private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

    private fun f32(x: Double): Float = Float.fromBits(x.toFloat().toRawBits())

    /** The saturation pivot Lucene computes when none is given. */
    fun pivot(docFreq: Int, totalTermFreq: Long): Float =
        if (docFreq == 0) 1f else FeatureQuery.decode(f32(totalTermFreq.toDouble() / docFreq))

    fun score(function: FeatureFunction, weight: Float, freq: Int, pivot: Float): Float {
        val f = FeatureQuery.decode(freq.toFloat())
        return when (function) {
            FeatureFunction.Linear -> f32(weight * f)
            is FeatureFunction.Log -> f32(weight * ln((function.scalingFactor + f).toDouble()))
            is FeatureFunction.Saturation -> f32(weight * f32(1 - f32(pivot / f32(f + pivot))))
            is FeatureFunction.Sigmoid -> {
                val pivotPa = function.pivot.toDouble().pow(function.exp.toDouble())
                f32(weight * (1 - pivotPa / (f.toDouble().pow(function.exp.toDouble()) + pivotPa)))
            }
        }
    }
}

/**
 * Helpers for encoding, decoding, querying, and sorting Apache Lucene `FeatureField` values,
 * matching `org.apache.lucene.document.FeatureField` (including `newDoubleValues` and `newSortField`).
 *
 * Because Kucene separates indexing storage from query/value factories, mutable `Field`
 * mutators/accessors (`getFeatureValue`, `setFeatureValue`, `tokenStream`) are omitted.
 */
public object FeatureField {
    private val MIN_NORMAL_FLOAT: Float = Float.fromBits(0x00800000)

    /**
     * Encodes a positive, finite, normal [featureValue] into the integer term frequency stored in a
     * Lucene `FeatureField` (`Float.floatToIntBits(featureValue) >>> 15`).
     */
    public fun encodeFeatureValue(featureValue: Float): Int {
        require(featureValue.isFinite()) { "featureValue must be finite, got: $featureValue" }
        require(featureValue >= MIN_NORMAL_FLOAT) {
            "featureValue must be a positive normal float, got: $featureValue which is less than $MIN_NORMAL_FLOAT"
        }
        return featureValue.toRawBits() ushr 15
    }

    /** Decodes a stored term frequency back into its float feature value. */
    public fun decodeFeatureValue(freq: Float): Float = FeatureQuery.decode(freq)

    /** Decodes a stored integer term frequency back into its float feature value. */
    public fun decodeFeatureValue(freq: Int): Float = FeatureQuery.decode(freq.toFloat())

    /** Creates a linear scoring query matching `FeatureField.newLinearQuery`. */
    public fun newLinearQuery(field: String, featureName: String, weight: Float = 1f): FeatureQuery =
        FeatureQuery(field, featureName, FeatureFunction.Linear, weight)

    /** Creates a logarithmic scoring query matching `FeatureField.newLogQuery`. */
    public fun newLogQuery(
        field: String,
        featureName: String,
        weight: Float = 1f,
        scalingFactor: Float,
    ): FeatureQuery = FeatureQuery(field, featureName, FeatureFunction.Log(scalingFactor), weight)

    /** Creates a saturation scoring query matching `FeatureField.newSaturationQuery`. */
    public fun newSaturationQuery(
        field: String,
        featureName: String,
        weight: Float = 1f,
        pivot: Float? = null,
    ): FeatureQuery = FeatureQuery(field, featureName, FeatureFunction.Saturation(pivot), weight)

    /** Creates a sigmoid scoring query matching `FeatureField.newSigmoidQuery`. */
    public fun newSigmoidQuery(
        field: String,
        featureName: String,
        weight: Float = 1f,
        pivot: Float,
        exp: Float,
    ): FeatureQuery = FeatureQuery(field, featureName, FeatureFunction.Sigmoid(pivot, exp), weight)

    /**
     * Returns a [DoubleValuesSource] reading decoded [featureName] values from [field] (`FeatureDoubleValuesSource`),
     * omitting documents that do not carry [featureName].
     */
    public fun newDoubleValues(field: String, featureName: String): DoubleValuesSource =
        DoubleValuesSource.Feature(field, featureName)

    /**
     * Returns a descending [SortField] sorting documents by their encoded float value for [featureName]
     * in [field], treating missing values as `0.0`, matching `FeatureField.newFeatureSort`.
     */
    public fun newFeatureSort(field: String, featureName: String): SortField =
        SortField.Values(source = DoubleValuesSource.Feature(field, featureName), reverse = true, missingValue = 0.0)

    /** Alias for [newFeatureSort]. */
    public fun newSortField(field: String, featureName: String): SortField =
        newFeatureSort(field, featureName)
}
