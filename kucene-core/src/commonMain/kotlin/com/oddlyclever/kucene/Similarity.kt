package com.oddlyclever.kucene

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.math.pow
import kotlin.math.sqrt

/** Rounds to float32: a no-op except on Kotlin/JS, where `Float` values are held in double precision. */
private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

private fun f32(x: Double): Float = Float.fromBits(x.toFloat().toRawBits())

/** Index-wide statistics for one field, like Lucene's `CollectionStatistics`. */
public data class CollectionStatistics(
    public val field: String,
    public val maxDoc: Long,
    public val docCount: Long,
    public val sumTotalTermFreq: Long,
    public val sumDocFreq: Long,
)

/** Index-wide statistics for one term, like Lucene's `TermStatistics`. */
public data class TermStatistics(public val term: String, public val docFreq: Long, public val totalTermFreq: Long)

/** Scores one document from its term frequency and encoded length norm, like Lucene's `Similarity.SimScorer`. */
public fun interface SimScorer {
    /** The score for [freq] occurrences in a document whose length norm byte is [norm]. */
    public fun score(freq: Float, norm: Long): Float
}

/**
 * How [IndexSearcher] turns term statistics into scores, like Lucene's `Similarity`. The default is
 * [BM25Similarity]; the others are ports of Lucene's, producing the same scores. Norms are always Lucene's
 * BM25-style encoded document lengths, which is what every Lucene 10 similarity indexes.
 */
public abstract class Similarity {
    /** A scorer for a query of [terms] (several for a phrase) against [collection], weighted by [boost]. */
    public abstract fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer

    /**
     * Whether tokens stacked at the same position (overlaps, such as synonyms) are left out of a field's length when its
     * norm is computed, as Lucene's `Similarity.getDiscountOverlaps`; `true` by default.
     */
    public open val discountOverlaps: Boolean get() = true

    /**
     * The norm stored for a field of one document at index time, as Lucene's `Similarity.computeNorm`: by default the
     * field's length (its unique term count for docs-only fields, less overlaps when [discountOverlaps]) encoded with
     * `SmallFloat.intToByte4`. The writer configured with this similarity
     * (`IndexWriterConfig.setSimilarity`) calls it for every non-empty field with norms; it must not return `0` then.
     */
    public open fun computeNorm(state: FieldInvertState): Long {
        val numTerms = when {
            state.getIndexOptions() == com.oddlyclever.kucene.store.index.IndexOptions.DOCS -> state.getUniqueTermCount()
            discountOverlaps -> state.getLength() - state.getNumOverlap()
            else -> state.getLength()
        }
        return SmallFloat.intToByte4(numTerms).toLong()
    }

    internal companion object {
        val LENGTH_TABLE: FloatArray get() = SmallFloat.LENGTH_TABLE

        fun lengthOf(norm: Long): Float = SmallFloat.LENGTH_TABLE[(norm and 0xFF).toInt()]
    }
}

/** Okapi BM25, Lucene's default, with term saturation [k1] and length normalization [b]. */
public class BM25Similarity(
    public val k1: Float = 1.2f,
    public val b: Float = 0.75f,
    /** Whether overlapping tokens are left out of field lengths at index time, as Lucene's `BM25Similarity(k1, b, discountOverlaps)`. */
    override val discountOverlaps: Boolean = true,
) : Similarity() {
    init {
        require(k1.isFinite() && k1 >= 0) { "illegal k1 value: $k1, must be a non-negative finite value" }
        require(!b.isNaN() && b in 0f..1f) { "illegal b value: $b, must be between 0 and 1" }
    }

    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer {
        var idfSum = 0.0
        for (t in terms) idfSum += f32(ln(1.0 + (collection.docCount - t.docFreq + 0.5) / (t.docFreq + 0.5)))
        val weight = f32(boost * f32(idfSum))
        val avgdl = f32(collection.sumTotalTermFreq / collection.docCount.toDouble())
        val cache = FloatArray(256) { f32(1f / f32(k1 * f32(f32(1 - b) + f32(f32(b * LENGTH_TABLE[it]) / avgdl)))) }
        return SimScorer { freq, norm -> f32(weight - f32(weight / f32(1f + f32(freq * cache[(norm and 0xFF).toInt()])))) }
    }

    override fun equals(other: Any?): Boolean = other is BM25Similarity && k1 == other.k1 && b == other.b && discountOverlaps == other.discountOverlaps

    override fun hashCode(): Int = (k1.hashCode() * 31 + b.hashCode()) * 31 + discountOverlaps.hashCode()
}

/**
 * Abstract base class for vector-space TF-IDF similarity scoring, matching Apache Lucene's
 * `org.apache.lucene.search.similarities.TFIDFSimilarity`.
 */
public abstract class TFIDFSimilarity(
    /** Whether tokens with position increment `0` should be excluded from document length norms. */
    override val discountOverlaps: Boolean = true,
) : Similarity() {
    /** Computes the term-frequency factor for raw frequency [freq]. */
    public abstract fun tf(freq: Float): Float

    /** Computes the inverse document frequency factor from [docFreq] and [docCount]. */
    public abstract fun idf(docFreq: Long, docCount: Long): Float

    /** Computes the length normalization factor for [length] tokens. */
    public abstract fun lengthNorm(length: Int): Float

    /** Explains the inverse document frequency component for a single term. */
    public open fun idfExplain(collectionStats: CollectionStatistics, termStats: TermStatistics): Explanation {
        val df = termStats.docFreq
        val docCount = collectionStats.docCount
        val idfVal = idf(df, docCount)
        return Explanation.match(
            idfVal.toDouble(),
            "idf, computed as log((docCount+1)/(docFreq+1)) + 1 from:",
            listOf(
                Explanation.match(df.toDouble(), "n, number of documents containing term"),
                Explanation.match(docCount.toDouble(), "N, total number of documents with field"),
            ),
        )
    }

    /** Explains the combined inverse document frequency across phrase [termStats]. */
    public open fun idfExplain(collectionStats: CollectionStatistics, termStats: Array<TermStatistics>): Explanation {
        var total = 0.0
        val subs = ArrayList<Explanation>(termStats.size)
        for (stat in termStats) {
            val sub = idfExplain(collectionStats, stat)
            total += sub.value
            subs.add(sub)
        }
        return Explanation.match(total, "idf(), sum of:", subs)
    }

    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer {
        var idfSum = 0.0
        for (t in terms) {
            idfSum += f32(idf(t.docFreq, collection.docCount))
        }
        val idfVal = f32(idfSum)
        val normTable = FloatArray(256)
        for (i in 1 until 256) {
            normTable[i] = f32(lengthNorm(SmallFloat.byte4ToInt(i.toByte())))
        }
        normTable[0] = f32(1f / normTable[255])
        val queryWeight = f32(boost * idfVal)
        return SimScorer { freq, norm ->
            f32(f32(f32(tf(freq)) * queryWeight) * normTable[(norm and 0xFF).toInt()])
        }
    }
}

/** Lucene's `ClassicSimilarity`: TF-IDF with `sqrt(freq)`, `log((docCount+1)/(docFreq+1)) + 1` and `1/sqrt(length)`. */
public open class ClassicSimilarity(discountOverlaps: Boolean = true) : TFIDFSimilarity(discountOverlaps) {
    override fun tf(freq: Float): Float = f32(sqrt(freq.toDouble()))

    override fun idf(docFreq: Long, docCount: Long): Float =
        f32(ln((docCount + 1) / (docFreq + 1).toDouble()) + 1.0)

    override fun lengthNorm(length: Int): Float =
        f32(1.0 / sqrt(length.toDouble()))
}

/** Lucene's `BooleanSimilarity`: every match scores the query boost. */
public class BooleanSimilarity : Similarity() {
    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer = SimScorer { _, _ -> boost }
}

/** Statistics a [SimilarityBase] model scores from, like Lucene's `BasicStats`. */
public class BasicStats internal constructor(
    public val numberOfDocuments: Long,
    public val numberOfFieldTokens: Long,
    public val avgFieldLength: Double,
    public val docFreq: Long,
    public val totalTermFreq: Long,
    public val boost: Double,
)

/**
 * Lucene's `SimilarityBase`: a model scoring one term from [BasicStats]; a phrase sums its terms' scores in
 * double precision.
 */
public abstract class SimilarityBase : Similarity() {
    /** The score for [freq] occurrences in a document of length [docLen]. */
    public abstract fun score(stats: BasicStats, freq: Double, docLen: Double): Double

    internal open fun prepare(stats: BasicStats): Any? = null

    internal open fun score(stats: BasicStats, prepared: Any?, freq: Double, docLen: Double): Double = score(stats, freq, docLen)

    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer {
        val scorers = terms.map { t ->
            val stats = BasicStats(
                numberOfDocuments = collection.docCount,
                numberOfFieldTokens = collection.sumTotalTermFreq,
                avgFieldLength = collection.sumTotalTermFreq / collection.docCount.toDouble(),
                docFreq = t.docFreq,
                totalTermFreq = t.totalTermFreq,
                boost = boost.toDouble(),
            )
            val prepared = prepare(stats)
            SimScorer { freq, norm -> f32(score(stats, prepared, freq.toDouble(), lengthOf(norm).toDouble())) }
        }
        if (scorers.size == 1) return scorers[0]
        return SimScorer { freq, norm ->
            var sum = 0.0
            for (s in scorers) sum += s.score(freq, norm)
            f32(sum)
        }
    }

    internal companion object {
        private val LOG_2 = ln(2.0)

        fun log2(x: Double): Double = ln(x) / LOG_2
    }
}

/** Lucene's language-model similarities' collection probability: `(totalTermFreq + 1) / (fieldTokens + 1)`. */
private fun collectionProbability(stats: BasicStats): Double = (stats.totalTermFreq + 1.0) / (stats.numberOfFieldTokens + 1.0)

/**
 * Abstract base class for statistical language modeling similarities, matching Apache Lucene's
 * `org.apache.lucene.search.similarities.LMSimilarity`.
 */
public abstract class LMSimilarity(
    /** Collection probability model providing `p(w|C)` estimates. */
    protected val collectionModel: CollectionModel = DefaultCollectionModel(),
) : SimilarityBase() {
    /** Strategy estimating the collection language model probability `p(w|C)`. */
    public interface CollectionModel {
        /** Computes the smoothed background probability from [stats]. */
        public fun computeProbability(stats: BasicStats): Double

        /** Optional human-readable model identifier (`null` if unnamed). */
        public fun getName(): String?
    }

    /** Default collection model computing `(totalTermFreq + 1) / (numberOfFieldTokens + 1)`. */
    public open class DefaultCollectionModel : CollectionModel {
        override fun computeProbability(stats: BasicStats): Double = collectionProbability(stats)

        override fun getName(): String? = null
    }

    /** Returns the short similarity name used in debugging and explanations. */
    public abstract fun getName(): String

    override fun prepare(stats: BasicStats): Any = collectionModel.computeProbability(stats)
}

/** Lucene's `LMDirichletSimilarity`: Bayesian smoothing with Dirichlet prior [mu]; negative scores become 0. */
public class LMDirichletSimilarity(
    public val mu: Float = 2000f,
    collectionModel: CollectionModel = DefaultCollectionModel(),
) : LMSimilarity(collectionModel) {
    /** Constructs an [LMDirichletSimilarity] with custom [collectionModel] and default `mu = 2000f`. */
    public constructor(collectionModel: CollectionModel) : this(2000f, collectionModel)

    init {
        require(mu.isFinite() && mu >= 0) { "illegal mu value: $mu, must be a non-negative finite value" }
    }

    override fun getName(): String = "Dirichlet($mu)"

    override fun score(stats: BasicStats, prepared: Any?, freq: Double, docLen: Double): Double {
        val p = prepared as Double
        val score = stats.boost * (ln(1 + freq / (mu * p)) + ln(mu / (docLen + mu)))
        return if (score > 0.0) score else 0.0
    }

    override fun score(stats: BasicStats, freq: Double, docLen: Double): Double = score(stats, prepare(stats), freq, docLen)
}

/** Lucene's `LMJelinekMercerSimilarity`: linear interpolation with smoothing weight [lambda] in (0, 1]. */
public class LMJelinekMercerSimilarity(
    public val lambda: Float,
    collectionModel: CollectionModel = DefaultCollectionModel(),
) : LMSimilarity(collectionModel) {
    init {
        require(!lambda.isNaN() && lambda > 0 && lambda <= 1) { "lambda must be in the range (0 .. 1]" }
    }

    override fun getName(): String = "Jelinek-Mercer($lambda)"

    override fun score(stats: BasicStats, prepared: Any?, freq: Double, docLen: Double): Double =
        stats.boost * ln(1 + ((1 - lambda) * freq / docLen) / (lambda * (prepared as Double)))

    override fun score(stats: BasicStats, freq: Double, docLen: Double): Double = score(stats, prepare(stats), freq, docLen)
}

/** Term-frequency normalizations for [DFRSimilarity] and [IBSimilarity], as Lucene's `Normalization` classes. */
public sealed class Normalization {
    internal abstract fun tfn(stats: BasicStats, tf: Double, len: Double): Double

    /** No normalization: `tf`. */
    public data object NoNormalization : Normalization() {
        override fun tfn(stats: BasicStats, tf: Double, len: Double): Double = tf
    }

    /** Uniform distribution of term frequency: `tf * c * (avgfl / fl)`. */
    public data class H1(public val c: Float = 1f) : Normalization() {
        init {
            require(c.isFinite() && c >= 0) { "illegal c value: $c, must be a non-negative finite value" }
        }

        override fun tfn(stats: BasicStats, tf: Double, len: Double): Double = tf * c * (stats.avgFieldLength / len)
    }

    /** Term frequency density inversely related to length: `tf * log2(1 + c * avgfl / fl)`. */
    public data class H2(public val c: Float = 1f) : Normalization() {
        init {
            require(c.isFinite() && c >= 0) { "illegal c value: $c, must be a non-negative finite value" }
        }

        override fun tfn(stats: BasicStats, tf: Double, len: Double): Double = tf * SimilarityBase.log2(1 + c * stats.avgFieldLength / len)
    }

    /** Dirichlet priors: `(tf + mu * ((F+1) / (T+1))) / (fl + mu) * mu`. */
    public data class H3(public val mu: Float = 800f) : Normalization() {
        init {
            require(mu.isFinite() && mu >= 0) { "illegal mu value: $mu, must be a non-negative finite value" }
        }

        override fun tfn(stats: BasicStats, tf: Double, len: Double): Double {
            val ratio = f32(f32(stats.totalTermFreq + 1f) / f32(stats.numberOfFieldTokens + 1f))
            return (tf + f32(mu * ratio)) / (len + mu) * mu
        }
    }

    /** Pareto-Zipf: `tf * (avgfl / fl)^z`, with [z] in (0, 0.5). */
    public data class Z(public val z: Float = 0.30f) : Normalization() {
        init {
            require(!z.isNaN() && z > 0f && z < 0.5f) { "illegal z value: $z, must be in the range (0 .. 0.5)" }
        }

        override fun tfn(stats: BasicStats, tf: Double, len: Double): Double = tf * (stats.avgFieldLength / len).pow(z.toDouble())
    }
}

/** Basic models of information content for [DFRSimilarity], as Lucene's `BasicModel` classes. */
public sealed class BasicModel {
    internal abstract fun score(stats: BasicStats, tfn: Double, aeTimes1pTfn: Double): Double

    /** Geometric approximation of Bose-Einstein. */
    public data object G : BasicModel() {
        override fun score(stats: BasicStats, tfn: Double, aeTimes1pTfn: Double): Double {
            val f = stats.totalTermFreq + 1.0
            val n = stats.numberOfDocuments.toDouble()
            val lambda = f / (n + f)
            val a = SimilarityBase.log2(lambda + 1)
            val b = SimilarityBase.log2((1 + lambda) / lambda)
            return (b - (b - a) / (1 + tfn)) * aeTimes1pTfn
        }
    }

    /** Inverse term frequency. */
    public data object IF : BasicModel() {
        override fun score(stats: BasicStats, tfn: Double, aeTimes1pTfn: Double): Double {
            val a = SimilarityBase.log2(1 + (stats.numberOfDocuments + 1) / (stats.totalTermFreq + 0.5))
            return a * aeTimes1pTfn * (1 - 1 / (1 + tfn))
        }
    }

    /** Inverse document frequency. */
    public data object In : BasicModel() {
        override fun score(stats: BasicStats, tfn: Double, aeTimes1pTfn: Double): Double {
            val a = SimilarityBase.log2((stats.numberOfDocuments + 1) / (stats.docFreq + 0.5))
            return a * aeTimes1pTfn * (1 - 1 / (1 + tfn))
        }
    }

    /** Inverse expected document frequency. */
    public data object Ine : BasicModel() {
        override fun score(stats: BasicStats, tfn: Double, aeTimes1pTfn: Double): Double {
            val n = stats.numberOfDocuments
            val ne = n * (1 - ((n - 1) / n.toDouble()).pow(stats.totalTermFreq.toDouble()))
            val a = SimilarityBase.log2((n + 1) / (ne + 0.5))
            return a * aeTimes1pTfn * (1 - 1 / (1 + tfn))
        }
    }
}

/** First normalizations of information gain for [DFRSimilarity], as Lucene's `AfterEffect` classes. */
public sealed class AfterEffect {
    internal abstract fun scoreTimes1pTfn(stats: BasicStats): Double

    /** Ratio of two Bernoulli processes. */
    public data object B : AfterEffect() {
        override fun scoreTimes1pTfn(stats: BasicStats): Double {
            val f = stats.totalTermFreq + 1
            val n = stats.docFreq + 1
            return (f + 1.0) / n
        }
    }

    /** Laplace's law of succession. */
    public data object L : AfterEffect() {
        override fun scoreTimes1pTfn(stats: BasicStats): Double = 1.0
    }
}

/** Lucene's `DFRSimilarity`: divergence from randomness from a [basicModel], [afterEffect] and [normalization]. */
public class DFRSimilarity(
    public val basicModel: BasicModel,
    public val afterEffect: AfterEffect,
    public val normalization: Normalization,
) : SimilarityBase() {
    override fun score(stats: BasicStats, freq: Double, docLen: Double): Double {
        val tfn = normalization.tfn(stats, freq, docLen)
        val aeTimes1pTfn = afterEffect.scoreTimes1pTfn(stats)
        return stats.boost * basicModel.score(stats, tfn, aeTimes1pTfn)
    }
}

/** Probability distributions for [IBSimilarity], as Lucene's `Distribution` classes. */
public sealed class Distribution {
    internal abstract fun score(stats: BasicStats, tfn: Double, lambda: Double): Double

    /** Log-logistic. */
    public data object LL : Distribution() {
        override fun score(stats: BasicStats, tfn: Double, lambda: Double): Double = -ln(lambda / (tfn + lambda))
    }

    /** Smoothed power-law. */
    public data object SPL : Distribution() {
        override fun score(stats: BasicStats, tfn: Double, lambda: Double): Double {
            var q = 1 - 1 / (tfn + 1)
            if (q == 1.0) q = 1.0.nextDown()
            var pow = lambda.pow(q)
            if (pow == lambda) pow = if (lambda < 1) lambda.nextUp() else lambda.nextDown()
            val fraction = (pow - lambda) / (1 - lambda)
            return max(0.0, -ln(fraction))
        }
    }
}

/** The `lambda` parameter of [IBSimilarity], as Lucene's `Lambda` classes. */
public sealed class Lambda {
    internal abstract fun lambda(stats: BasicStats): Float

    /** `(docFreq + 1) / (docCount + 1)`. */
    public data object DF : Lambda() {
        override fun lambda(stats: BasicStats): Float {
            val l = f32((stats.docFreq + 1.0) / (stats.numberOfDocuments + 1.0))
            return if (l == 1f) Float.fromBits(0x3F7FFFFF) else l
        }
    }

    /** `(totalTermFreq + 1) / (docCount + 1)`. */
    public data object TTF : Lambda() {
        override fun lambda(stats: BasicStats): Float {
            val l = f32((stats.totalTermFreq + 1.0) / (stats.numberOfDocuments + 1.0))
            return if (l == 1f) Float.fromBits(0x3F800001) else l
        }
    }
}

/** Lucene's `IBSimilarity`: information-based models from a [distribution], [lambda] and [normalization]. */
public class IBSimilarity(
    public val distribution: Distribution,
    public val lambda: Lambda,
    public val normalization: Normalization,
) : SimilarityBase() {
    override fun score(stats: BasicStats, freq: Double, docLen: Double): Double =
        stats.boost * distribution.score(stats, normalization.tfn(stats, freq, docLen), lambda.lambda(stats).toDouble())
}

/**
 * Lucene's axiomatic similarities (`AxiomaticF1EXP` to `AxiomaticF3LOG`): `tf * ln * tfln * idf - gamma`, times
 * the boost, floored at 0. [s] and [k] must be in `[0, 1]`.
 */
public sealed class AxiomaticSimilarity(public val s: Float, public val queryLen: Int, public val k: Float) : SimilarityBase() {
    init {
        require(s.isFinite() && s in 0f..1f) { "illegal s value: $s, must be between 0 and 1" }
        require(k.isFinite() && k in 0f..1f) { "illegal k value: $k, must be between 0 and 1" }
        require(queryLen >= 0) { "illegal query length value: $queryLen, must be larger 0" }
    }

    protected abstract fun tf(stats: BasicStats, freq: Double, docLen: Double): Double

    protected abstract fun ln(stats: BasicStats, freq: Double, docLen: Double): Double

    protected abstract fun tfln(stats: BasicStats, freq: Double, docLen: Double): Double

    protected abstract fun idf(stats: BasicStats, freq: Double, docLen: Double): Double

    protected abstract fun gamma(stats: BasicStats, freq: Double, docLen: Double): Double

    override fun score(stats: BasicStats, freq: Double, docLen: Double): Double {
        var score = tf(stats, freq, docLen) * ln(stats, freq, docLen) * tfln(stats, freq, docLen) * idf(stats, freq, docLen) - gamma(stats, freq, docLen)
        score *= stats.boost
        return max(0.0, score)
    }

    protected fun logTf(freq: Double): Double = 1 + kotlin.math.ln(1 + kotlin.math.ln(freq + 1))

    protected fun expIdf(stats: BasicStats): Double = ((stats.numberOfDocuments + 1.0) / stats.docFreq).pow(k.toDouble())

    protected fun logIdf(stats: BasicStats): Double = kotlin.math.ln((stats.numberOfDocuments + 1.0) / stats.docFreq)

    protected fun pivotedLn(stats: BasicStats, docLen: Double): Double = (stats.avgFieldLength + s) / (stats.avgFieldLength + docLen * s)

    protected fun pivotedTfln(stats: BasicStats, freq: Double, docLen: Double): Double = freq / (freq + s + s * docLen / stats.avgFieldLength)

    protected fun f3Gamma(stats: BasicStats, docLen: Double): Double = (docLen - queryLen) * s * queryLen / stats.avgFieldLength

    /** `AxiomaticF1EXP`. */
    public class F1EXP(s: Float = 0.25f, k: Float = 0.35f) : AxiomaticSimilarity(s, 1, k) {
        override fun tf(stats: BasicStats, freq: Double, docLen: Double): Double = logTf(freq)
        override fun ln(stats: BasicStats, freq: Double, docLen: Double): Double = pivotedLn(stats, docLen)
        override fun tfln(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun idf(stats: BasicStats, freq: Double, docLen: Double): Double = expIdf(stats)
        override fun gamma(stats: BasicStats, freq: Double, docLen: Double): Double = 0.0
    }

    /** `AxiomaticF1LOG`. */
    public class F1LOG(s: Float = 0.25f) : AxiomaticSimilarity(s, 1, 0.35f) {
        override fun tf(stats: BasicStats, freq: Double, docLen: Double): Double = logTf(freq)
        override fun ln(stats: BasicStats, freq: Double, docLen: Double): Double = pivotedLn(stats, docLen)
        override fun tfln(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun idf(stats: BasicStats, freq: Double, docLen: Double): Double = logIdf(stats)
        override fun gamma(stats: BasicStats, freq: Double, docLen: Double): Double = 0.0
    }

    /** `AxiomaticF2EXP`. */
    public class F2EXP(s: Float = 0.25f, k: Float = 0.35f) : AxiomaticSimilarity(s, 1, k) {
        override fun tf(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun ln(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun tfln(stats: BasicStats, freq: Double, docLen: Double): Double = pivotedTfln(stats, freq, docLen)
        override fun idf(stats: BasicStats, freq: Double, docLen: Double): Double = expIdf(stats)
        override fun gamma(stats: BasicStats, freq: Double, docLen: Double): Double = 0.0
    }

    /** `AxiomaticF2LOG`. */
    public class F2LOG(s: Float = 0.25f) : AxiomaticSimilarity(s, 1, 0.35f) {
        override fun tf(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun ln(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun tfln(stats: BasicStats, freq: Double, docLen: Double): Double = pivotedTfln(stats, freq, docLen)
        override fun idf(stats: BasicStats, freq: Double, docLen: Double): Double = logIdf(stats)
        override fun gamma(stats: BasicStats, freq: Double, docLen: Double): Double = 0.0
    }

    /** `AxiomaticF3EXP`, which needs the query length. */
    public class F3EXP(s: Float, queryLen: Int, k: Float = 0.35f) : AxiomaticSimilarity(s, queryLen, k) {
        override fun tf(stats: BasicStats, freq: Double, docLen: Double): Double = logTf(freq)
        override fun ln(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun tfln(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun idf(stats: BasicStats, freq: Double, docLen: Double): Double = expIdf(stats)
        override fun gamma(stats: BasicStats, freq: Double, docLen: Double): Double = f3Gamma(stats, docLen)
    }

    /** `AxiomaticF3LOG`, which needs the query length. */
    public class F3LOG(s: Float, queryLen: Int) : AxiomaticSimilarity(s, queryLen, 0.35f) {
        override fun tf(stats: BasicStats, freq: Double, docLen: Double): Double = logTf(freq)
        override fun ln(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun tfln(stats: BasicStats, freq: Double, docLen: Double): Double = 1.0
        override fun idf(stats: BasicStats, freq: Double, docLen: Double): Double = logIdf(stats)
        override fun gamma(stats: BasicStats, freq: Double, docLen: Double): Double = f3Gamma(stats, docLen)
    }
}

/**
 * Independence divergence measure used by [DFISimilarity], matching Apache Lucene's
 * `Independence` hierarchy.
 */
public sealed class Independence {
    /** Computes the divergence between observed term frequency [freq] and [expected] frequency. */
    public abstract fun score(freq: Double, expected: Double): Double

    /** Standardized distance `(freq - expected) / sqrt(expected)`, matching `IndependenceStandardized`. */
    public data object Standardized : Independence() {
        override fun score(freq: Double, expected: Double): Double = (freq - expected) / sqrt(expected)

        override fun toString(): String = "Standardized"
    }

    /** Saturated distance `(freq - expected) / expected`, matching `IndependenceSaturated`. */
    public data object Saturated : Independence() {
        override fun score(freq: Double, expected: Double): Double = (freq - expected) / expected

        override fun toString(): String = "Saturated"
    }

    /** Normalized Chi-squared distance `(freq - expected)^2 / expected`, matching `IndependenceChiSquared`. */
    public data object ChiSquared : Independence() {
        override fun score(freq: Double, expected: Double): Double {
            val diff = freq - expected
            return diff * diff / expected
        }

        override fun toString(): String = "ChiSquared"
    }
}

/**
 * Parameter-free Divergence From Independence (DFI) model, matching Apache Lucene's
 * `DFISimilarity`.
 */
public class DFISimilarity(
    public val independence: Independence,
) : SimilarityBase() {
    override fun score(stats: BasicStats, freq: Double, docLen: Double): Double {
        val expected = (stats.totalTermFreq + 1) * docLen / (stats.numberOfFieldTokens + 1)
        if (freq <= expected) return 0.0
        return stats.boost * log2(independence.score(freq, expected) + 1.0)
    }
}

/**
 * Bayesian smoothing using Dirichlet priors as implemented in the Indri search engine, matching
 * Apache Lucene's `IndriDirichletSimilarity`.
 */
public class IndriDirichletSimilarity(
    public val mu: Float = 2000f,
    public val collectionModel: CollectionModel = CollectionModel.Indri,
) : SimilarityBase() {
    /** Collection probability model `p(w|C)` used by [IndriDirichletSimilarity]. */
    public enum class CollectionModel {
        /** `totalTermFreq / numberOfFieldTokens` (`IndriCollectionModel`). */
        Indri,

        /** `(totalTermFreq + 1) / (numberOfFieldTokens + 1)` (`DefaultCollectionModel`). */
        Default,
    }

    init {
        require(mu.isFinite() && mu >= 0f) { "illegal mu value: $mu, must be a non-negative finite value" }
    }

    override fun prepare(stats: BasicStats): Any = when (collectionModel) {
        CollectionModel.Indri -> stats.totalTermFreq.toDouble() / stats.numberOfFieldTokens.toDouble()
        CollectionModel.Default -> collectionProbability(stats)
    }

    override fun score(stats: BasicStats, prepared: Any?, freq: Double, docLen: Double): Double {
        val p = prepared as Double
        return ln((freq + mu * p) / (docLen + mu))
    }

    override fun score(stats: BasicStats, freq: Double, docLen: Double): Double =
        score(stats, prepare(stats), freq, docLen)
}

/** Similarity returning raw boosted term frequency `boost * freq`, matching Lucene's `RawTFSimilarity`. */
public class RawTFSimilarity : Similarity() {
    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer =
        SimScorer { freq, _ -> f32(boost * freq) }
}

/**
 * CombSUM similarity summing component scores across [sims], matching Apache Lucene's
 * `MultiSimilarity`.
 */
public class MultiSimilarity(
    public val sims: List<Similarity>,
) : Similarity() {
    /** Convenience vararg constructor delegating to [MultiSimilarity]. */
    public constructor(vararg sims: Similarity) : this(sims.toList())

    init {
        require(sims.isNotEmpty()) { "MultiSimilarity requires at least one similarity" }
    }

    /** The first similarity's norm, as Lucene's `MultiSimilarity.computeNorm`. */
    override fun computeNorm(state: FieldInvertState): Long = sims[0].computeNorm(state)

    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer {
        val subScorers = sims.map { it.scorer(boost, collection, terms) }
        return SimScorer { freq, norm ->
            var sum = 0.0
            for (s in subScorers) sum += s.score(freq, norm)
            f32(sum)
        }
    }
}

/**
 * Dispatches similarity scoring per field via [get], matching Apache Lucene's
 * `PerFieldSimilarityWrapper`.
 */
public abstract class PerFieldSimilarityWrapper : Similarity() {
    /** Returns the [Similarity] configured for field [name]. */
    public abstract fun get(name: String): Similarity

    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer =
        get(collection.field).scorer(boost, collection, terms)

    /** The norm of the field's own similarity, as Lucene's `PerFieldSimilarityWrapper.computeNorm`. */
    override fun computeNorm(state: FieldInvertState): Long = get(state.getName()).computeNorm(state)
}

/**
 * Similarity that estimates term rarity from UTF-8 code-point term length and document length
 * rather than corpus document frequency, matching Apache Lucene's `StableTflSimilarity`.
 */
public class StableTflSimilarity(
    public val k1: Float = DEFAULT_K1,
    public val c: Float = DEFAULT_C,
) : Similarity() {
    init {
        require(k1.isFinite() && k1 >= 0f) { "illegal k1 value: $k1, must be a non-negative finite value" }
        require(c.isFinite() && c >= 0f) { "illegal c value: $c, must be a non-negative finite value" }
    }

    private fun tr(termLength: Float, docLength: Float): Float {
        val p = 1.0 - (1.0 - M.toDouble() * 2.0.pow(f32(-c * termLength).toDouble())).pow(docLength.toDouble())
        return f32(ln(1.0 + (1.0 - p + 0.05) / (p + 0.05)))
    }

    override fun scorer(boost: Float, collection: CollectionStatistics, terms: List<TermStatistics>): SimScorer {
        val cache = FloatArray(256)
        for (t in terms) {
            val tl = codePointCount(t.term).toFloat()
            for (j in 0 until 256) {
                cache[j] = f32(cache[j] + tr(tl, LENGTH_TABLE[j]))
            }
        }
        for (j in 0 until 256) {
            cache[j] = f32(cache[j] * boost)
        }
        return SimScorer { freq, norm ->
            val weight = cache[(norm and 0xFF).toInt()]
            f32(weight - f32(weight / f32(1f + f32(freq / k1))))
        }
    }

    override fun equals(other: Any?): Boolean =
        other is StableTflSimilarity && k1 == other.k1 && c == other.c

    override fun hashCode(): Int = 31 * k1.hashCode() + c.hashCode()

    override fun toString(): String = "StableTflSimilarity(k1=$k1, c=$c)"

    public companion object {
        /** Default term frequency saturation parameter (`1.2f`). */
        public const val DEFAULT_K1: Float = 1.2f

        /** Default term-length decay constant (`0.917f`). */
        public const val DEFAULT_C: Float = 0.917f

        private const val M: Float = 0.00781f

        private fun codePointCount(s: String): Int {
            var count = 0
            var i = 0
            while (i < s.length) {
                if (s[i].isHighSurrogate() && i + 1 < s.length && s[i + 1].isLowSurrogate()) {
                    i += 2
                } else {
                    i += 1
                }
                count++
            }
            return count
        }
    }
}

/** Alias for [AfterEffect.B] matching Lucene's `AfterEffectB`. */
public typealias AfterEffectB = AfterEffect.B

/** Alias for [AfterEffect.L] matching Lucene's `AfterEffectL`. */
public typealias AfterEffectL = AfterEffect.L

/** Alias for [AxiomaticSimilarity] matching Lucene's `Axiomatic`. */
public typealias Axiomatic = AxiomaticSimilarity

/** Alias for [AxiomaticSimilarity.F1EXP] matching Lucene's `AxiomaticF1EXP`. */
public typealias AxiomaticF1EXP = AxiomaticSimilarity.F1EXP

/** Alias for [AxiomaticSimilarity.F1LOG] matching Lucene's `AxiomaticF1LOG`. */
public typealias AxiomaticF1LOG = AxiomaticSimilarity.F1LOG

/** Alias for [AxiomaticSimilarity.F2EXP] matching Lucene's `AxiomaticF2EXP`. */
public typealias AxiomaticF2EXP = AxiomaticSimilarity.F2EXP

/** Alias for [AxiomaticSimilarity.F2LOG] matching Lucene's `AxiomaticF2LOG`. */
public typealias AxiomaticF2LOG = AxiomaticSimilarity.F2LOG

/** Alias for [AxiomaticSimilarity.F3EXP] matching Lucene's `AxiomaticF3EXP`. */
public typealias AxiomaticF3EXP = AxiomaticSimilarity.F3EXP

/** Alias for [AxiomaticSimilarity.F3LOG] matching Lucene's `AxiomaticF3LOG`. */
public typealias AxiomaticF3LOG = AxiomaticSimilarity.F3LOG

/** Alias for [BasicModel.G] matching Lucene's `BasicModelG`. */
public typealias BasicModelG = BasicModel.G

/** Alias for [BasicModel.IF] matching Lucene's `BasicModelIF`. */
public typealias BasicModelIF = BasicModel.IF

/** Alias for [BasicModel.In] matching Lucene's `BasicModelIn`. */
public typealias BasicModelIn = BasicModel.In

/** Alias for [BasicModel.Ine] matching Lucene's `BasicModelIne`. */
public typealias BasicModelIne = BasicModel.Ine

/** Alias for [Distribution.LL] matching Lucene's `DistributionLL`. */
public typealias DistributionLL = Distribution.LL

/** Alias for [Distribution.SPL] matching Lucene's `DistributionSPL`. */
public typealias DistributionSPL = Distribution.SPL

/** Alias for [Independence.ChiSquared] matching Lucene's `IndependenceChiSquared`. */
public typealias IndependenceChiSquared = Independence.ChiSquared

/** Alias for [Independence.Saturated] matching Lucene's `IndependenceSaturated`. */
public typealias IndependenceSaturated = Independence.Saturated

/** Alias for [Independence.Standardized] matching Lucene's `IndependenceStandardized`. */
public typealias IndependenceStandardized = Independence.Standardized

/** Alias for [Lambda.DF] matching Lucene's `LambdaDF`. */
public typealias LambdaDF = Lambda.DF

/** Alias for [Lambda.TTF] matching Lucene's `LambdaTTF`. */
public typealias LambdaTTF = Lambda.TTF

/** Alias for [Normalization.H1] matching Lucene's `NormalizationH1`. */
public typealias NormalizationH1 = Normalization.H1

/** Alias for [Normalization.H2] matching Lucene's `NormalizationH2`. */
public typealias NormalizationH2 = Normalization.H2

/** Alias for [Normalization.H3] matching Lucene's `NormalizationH3`. */
public typealias NormalizationH3 = Normalization.H3

/** Alias for [Normalization.Z] matching Lucene's `NormalizationZ`. */
public typealias NormalizationZ = Normalization.Z
