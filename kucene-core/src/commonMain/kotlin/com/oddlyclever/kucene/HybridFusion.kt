package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

private fun f32(x: Double): Float = Float.fromBits(x.toFloat().toRawBits())

internal fun bayesianSigmoid(x: Float): Float =
    if (x >= 0f) {
        f32(1.0 / (1.0 + exp(-x.toDouble())))
    } else {
        val expX = exp(x.toDouble())
        f32(expX / (1.0 + expX))
    }

internal fun logOddsClampProbability(p: Float): Float =
    p.coerceIn(1e-7f, 1f - 1e-7f)

internal fun logOddsLogit(p: Float): Float {
    val clamped = logOddsClampProbability(p)
    return f32(ln((clamped / (1f - clamped)).toDouble()))
}

internal fun logOddsSoftplus(x: Float): Float =
    if (x > 20f) x else f32(ln(1.0 + exp(x.toDouble())))

/**
 * Calibrates an inner [query] score into a probability in `(0, 1)` via sigmoid calibration:
 * `P = sigmoid(alpha * (score - beta) + logit(baseRate))`, matching Apache Lucene's
 * `BayesianScoreQuery`.
 */
public data class BayesianScoreQuery(
    public val query: Query,
    public val alpha: Float,
    public val beta: Float,
    public val baseRate: Float = 0f,
) : Query {
    /** Fuses the scores when the weight is created, with the boost where Lucene applies it. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, searcher.scoreBayesian(this, boost))


    init {
        require(alpha.isFinite() && alpha > 0f) {
            "alpha must be a positive finite value, got $alpha"
        }
        require(beta.isFinite()) {
            "beta must be a finite value, got $beta"
        }
        require(!baseRate.isNaN() && baseRate >= 0f && baseRate < 1f) {
            "baseRate must be in [0, 1), got $baseRate"
        }
    }

    internal val logitBaseRate: Float =
        if (baseRate > 0f) f32(ln(baseRate.toDouble() / (1.0 - baseRate.toDouble()))) else 0f

    /** Applies the calibrated sigmoid transform to an inner float [innerScore]. */
    public fun transform(innerScore: Float): Float =
        bayesianSigmoid(f32(f32(alpha * f32(innerScore - beta)) + logitBaseRate))
}

/**
 * Estimates [BayesianScoreQuery] calibration parameters (`alpha`, `beta`, `baseRate`) from corpus
 * score distributions via pseudo-query sampling, matching Apache Lucene's
 * `BayesianScoreEstimator`.
 */
public object BayesianScoreEstimator {
    /** Estimated sigmoid calibration parameters for [BayesianScoreQuery]. */
    public data class Parameters(
        public val alpha: Float,
        public val beta: Float,
        public val baseRate: Float,
    )

    private const val DEFAULT_N_SAMPLES: Int = 50
    private const val DEFAULT_TOKENS_PER_QUERY: Int = 5
    private const val PERCENTILE_THRESHOLD: Double = 0.95
    private const val BASE_RATE_MIN: Float = 1e-6f
    private const val BASE_RATE_MAX: Float = 0.5f
    private const val DEFAULT_SEED: Long = 42L

    private class JavaRandom(seed: Long) {
        private var state: Long = (seed xor 0x5DEECE66DL) and ((1L shl 48) - 1L)

        private fun next(bits: Int): Int {
            state = (state * 0x5DEECE66DL + 0xBL) and ((1L shl 48) - 1L)
            return (state ushr (48 - bits)).toInt()
        }

        fun nextLong(): Long = (next(32).toLong() shl 32) + next(32).toLong()

        fun nextLongBounded(bound: Long): Long {
            var bits: Long
            var value: Long
            do {
                bits = nextLong() ushr 1
                value = bits % bound
            } while (bits - value + (bound - 1L) < 0L)
            return value
        }
    }

    private fun compareUtf8Bytes(a: String, b: String): Int {
        val ba = a.encodeToByteArray()
        val bb = b.encodeToByteArray()
        val len = minOf(ba.size, bb.size)
        for (i in 0 until len) {
            val ua = ba[i].toInt() and 0xFF
            val ub = bb[i].toInt() and 0xFF
            if (ua != ub) return ua - ub
        }
        return ba.size - bb.size
    }

    private fun sampleVocabularyTerms(
        searcher: IndexSearcher,
        field: String,
        sampleSize: Int,
        rng: JavaRandom,
    ): List<String> {
        val uniqueTerms = HashSet<String>()
        for (ctx in searcher.leaves) {
            val te = ctx.reader.terms(field)?.iterator() ?: continue
            while (true) {
                val t = te.next() ?: break
                uniqueTerms.add(t)
            }
        }
        if (uniqueTerms.isEmpty()) return emptyList()
        val sortedTerms = uniqueTerms.sortedWith(::compareUtf8Bytes)
        val reservoir = ArrayList<String>(minOf(sampleSize, sortedTerms.size))
        var seen = 0L
        for (term in sortedTerms) {
            seen++
            if (reservoir.size < sampleSize) {
                reservoir.add(term)
            } else {
                val replacement = rng.nextLongBounded(seen)
                if (replacement < sampleSize) {
                    reservoir[replacement.toInt()] = term
                }
            }
        }
        return reservoir
    }

    /**
     * Estimates `(alpha, beta, baseRate)` for [field] in [searcher] by reservoir-sampling
     * `nSamples * tokensPerQuery` terms and collecting pseudo-query score statistics.
     */
    public fun estimate(
        searcher: IndexSearcher,
        field: String,
        nSamples: Int = DEFAULT_N_SAMPLES,
        tokensPerQuery: Int = DEFAULT_TOKENS_PER_QUERY,
        seed: Long = DEFAULT_SEED,
    ): Parameters {
        require(nSamples > 0) { "nSamples must be positive, got $nSamples" }
        require(tokensPerQuery > 0) { "tokensPerQuery must be positive, got $tokensPerQuery" }

        val maxDoc = searcher.leaves.sumOf { it.reader.maxDoc }
        if (maxDoc == 0) {
            return Parameters(1.0f, 0.0f, 0.01f)
        }

        val sampleSizeLong = nSamples.toLong() * tokensPerQuery.toLong()
        if (sampleSizeLong > Int.MAX_VALUE.toLong()) {
            throw ArithmeticException("integer overflow")
        }
        val sampleSize = sampleSizeLong.toInt()

        val rng = JavaRandom(seed)
        val sampledTerms = sampleVocabularyTerms(searcher, field, sampleSize, rng)
        if (sampledTerms.isEmpty()) {
            return Parameters(1.0f, 0.0f, 0.01f)
        }

        val allScoreArrays = ArrayList<FloatArray>()
        val baseRateFractions = ArrayList<Float>()
        val topN = minOf(maxDoc, 10000)

        var offset = 0
        while (offset < sampledTerms.size) {
            val end = minOf(offset + tokensPerQuery, sampledTerms.size)
            val clauses = ArrayList<BooleanClause>(end - offset)
            for (i in offset until end) {
                clauses.add(BooleanClause(TermQuery(field, sampledTerms[i]), Occur.Should))
            }
            val topDocs = searcher.search(BooleanQuery(clauses), topN)
            if (topDocs.scoreDocs.isNotEmpty()) {
                val scores = FloatArray(topDocs.scoreDocs.size) { idx -> topDocs.scoreDocs[idx].score.toFloat() }
                allScoreArrays.add(scores)
                val sorted = scores.copyOf().also { it.sort() }
                val pIdx = minOf((sorted.size * PERCENTILE_THRESHOLD).toInt(), sorted.size - 1)
                val threshold = sorted[pIdx]
                var highCount = 0
                for (s in scores) {
                    if (s >= threshold) highCount++
                }
                baseRateFractions.add(f32(highCount.toFloat() / maxDoc.toFloat()))
            }
            offset += tokensPerQuery
        }

        if (allScoreArrays.isEmpty()) {
            return Parameters(1.0f, 0.0f, 0.01f)
        }

        val totalScores = allScoreArrays.sumOf { it.size }
        val allScores = FloatArray(totalScores)
        var pos = 0
        for (arr in allScoreArrays) {
            arr.copyInto(allScores, destinationOffset = pos)
            pos += arr.size
        }
        allScores.sort()
        val beta = allScores[allScores.size / 2]

        var mean = 0.0
        for (s in allScores) mean += s.toDouble()
        mean /= allScores.size.toDouble()
        var variance = 0.0
        for (s in allScores) {
            val diff = s.toDouble() - mean
            variance += diff * diff
        }
        variance /= allScores.size.toDouble()
        val std = sqrt(variance)
        val alpha = if (std > 0.0) f32(1.0 / std) else 1.0f

        var baseRate = 0f
        for (f in baseRateFractions) {
            baseRate = f32(baseRate + f)
        }
        baseRate = f32(baseRate / baseRateFractions.size.toFloat()).coerceIn(BASE_RATE_MIN, BASE_RATE_MAX)

        return Parameters(alpha, beta, baseRate)
    }
}

/**
 * Combines sub-query probability scores via log-odds fusion with optional per-signal [weights] and
 * logit-normalization bounds ([logitMin], [logitMax]), matching Apache Lucene's
 * `LogOddsFusionQuery`.
 */
public class LogOddsFusionQuery(
    public val clauses: List<Query>,
    public val alpha: Float = DEFAULT_ALPHA,
    weights: FloatArray? = null,
    logitMin: FloatArray? = null,
    logitMax: FloatArray? = null,
) : Query, Iterable<Query> {
    /** Iterates over [clauses] in declaration order, matching Lucene's `LogOddsFusionQuery.iterator`. */
    override fun iterator(): Iterator<Query> = clauses.iterator()
    /** Fuses the scores when the weight is created, with the boost where Lucene applies it. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, searcher.scoreLogOddsFusion(this, boost))


    private val signalWeights: FloatArray?
    private val signalLogitMin: FloatArray?
    private val signalLogitMax: FloatArray?

    init {
        require(!alpha.isNaN() && alpha in 0f..1f) {
            "alpha must be in [0, 1], got $alpha"
        }
        if (weights != null) {
            require(weights.size == clauses.size) {
                "weights length ${weights.size} must equal clauses size ${clauses.size}"
            }
            var sum = 0f
            for (w in weights) {
                require(w.isFinite() && w >= 0f) {
                    "weights must be non-negative and finite, got $w"
                }
                sum = f32(sum + w)
            }
            require(abs(sum - 1.0f) <= 1e-3f) {
                "weights must sum to 1.0, got $sum"
            }
            signalWeights = weights.copyOf()
        } else {
            signalWeights = null
        }
        if (logitMin != null && logitMax != null) {
            require(logitMin.size == clauses.size) {
                "logitMin length ${logitMin.size} must equal clauses size ${clauses.size}"
            }
            require(logitMax.size == clauses.size) {
                "logitMax length ${logitMax.size} must equal clauses size ${clauses.size}"
            }
            signalLogitMin = logitMin.copyOf()
            signalLogitMax = logitMax.copyOf()
        } else {
            signalLogitMin = null
            signalLogitMax = null
        }
    }

    /** Per-signal weights, or `null` when uniform weighting is used. */
    public val weights: FloatArray? get() = signalWeights?.copyOf()

    /** Per-signal lower logit normalization bounds, or `null` when softplus gating is used. */
    public val logitMin: FloatArray? get() = signalLogitMin?.copyOf()

    /** Per-signal upper logit normalization bounds, or `null` when softplus gating is used. */
    public val logitMax: FloatArray? get() = signalLogitMax?.copyOf()

    internal fun gateLogit(rawLogit: Float, signalIndex: Int): Float {
        if (signalLogitMin != null && signalLogitMax != null) {
            val range = f32(signalLogitMax[signalIndex] - signalLogitMin[signalIndex])
            return if (range > 0f) {
                f32(f32(rawLogit - signalLogitMin[signalIndex]) / range).coerceIn(0f, 1f)
            } else {
                0.5f
            }
        }
        return logOddsSoftplus(rawLogit)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is LogOddsFusionQuery) return false
        return alpha.toRawBits() == other.alpha.toRawBits() &&
            clauses == other.clauses &&
            (signalWeights contentEquals other.signalWeights) &&
            (signalLogitMin contentEquals other.signalLogitMin) &&
            (signalLogitMax contentEquals other.signalLogitMax)
    }

    override fun hashCode(): Int {
        var h = clauses.hashCode()
        h = 31 * h + alpha.toRawBits()
        h = 31 * h + (signalWeights?.contentHashCode() ?: 0)
        h = 31 * h + (signalLogitMin?.contentHashCode() ?: 0)
        h = 31 * h + (signalLogitMax?.contentHashCode() ?: 0)
        return h
    }

    override fun toString(): String =
        "LogOddsFusion(clauses=$clauses, alpha=$alpha${if (signalWeights != null) ", weights=${signalWeights.toList()}" else ""})"

    public companion object {
        /** Default confidence scaling exponent (`0.5f`, implementing the `sqrt(n)` law). */
        public const val DEFAULT_ALPHA: Float = 0.5f
    }
}
