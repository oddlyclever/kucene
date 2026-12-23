package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.VectorGraph
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Finds the [k] documents whose float vector in [field] is most similar to [target], like Lucene's
 * `KnnFloatVectorQuery`. Scores are Lucene's `VectorSimilarityFunction` scores for the field's similarity.
 *
 * Each segment is searched through its HNSW graph when it has one; segments without a graph, and segments
 * where [filter] leaves no more than [k] candidates, are searched exactly, as Lucene does. With a [filter]
 * only its matches are returned; if a filtered graph search visits more nodes than there are candidates
 * it falls back to exact search, again as Lucene does. Exact results (and so all filtered results that
 * take the exact path) match Lucene's documents and scores; graph searches are approximate.
 */
public class KnnFloatVectorQuery(
    public val field: String,
    public val target: FloatArray,
    public val k: Int,
    public val filter: Query? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreKnn(this, k, filter))


    init {
        require(k >= 1) { "k must be at least 1, got: $k" }
        require(target.isNotEmpty()) { "target vector must not be empty" }
    }

    /** Returns a defensive copy of [target], matching Lucene's `KnnFloatVectorQuery.getTargetCopy`. */
    public fun getTargetCopy(): FloatArray = target.copyOf()

    override fun equals(other: Any?): Boolean =
        other is KnnFloatVectorQuery && field == other.field && target.contentEquals(other.target) && k == other.k && filter == other.filter

    override fun hashCode(): Int = ((field.hashCode() * 31 + target.contentHashCode()) * 31 + k) * 31 + (filter?.hashCode() ?: 0)

    override fun toString(): String = "KnnFloatVectorQuery($field, k=$k${if (filter != null) ", filter=$filter" else ""})"
}

/**
 * Finds the [k] documents whose byte vector in [field] is most similar to [target], like Lucene's
 * `KnnByteVectorQuery`, with Lucene's byte-vector similarity scores. Search follows the same exact and graph rules
 * as [KnnFloatVectorQuery]; exact results match Lucene's documents and scores.
 */
public class KnnByteVectorQuery(
    public val field: String,
    public val target: ByteArray,
    public val k: Int,
    public val filter: Query? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreKnn(this, k, filter))


    init {
        require(k >= 1) { "k must be at least 1, got: $k" }
        require(target.isNotEmpty()) { "target vector must not be empty" }
    }

    /** Returns a defensive copy of [target], matching Lucene's `KnnByteVectorQuery.getTargetCopy`. */
    public fun getTargetCopy(): ByteArray = target.copyOf()

    override fun equals(other: Any?): Boolean =
        other is KnnByteVectorQuery && field == other.field && target.contentEquals(other.target) && k == other.k && filter == other.filter

    override fun hashCode(): Int = ((field.hashCode() * 31 + target.contentHashCode()) * 31 + k) * 31 + (filter?.hashCode() ?: 0)

    override fun toString(): String = "KnnByteVectorQuery($field, k=$k${if (filter != null) ", filter=$filter" else ""})"
}

/**
 * Finds the [k] documents whose half-precision float16 vector in [field] is most similar to
 * [target], matching Apache Lucene's `KnnFloat16VectorQuery`.
 */
public class KnnFloat16VectorQuery(
    public val field: String,
    target: ShortArray,
    public val k: Int,
    public val filter: Query? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreKnn(this, k, filter))


    /** Copy of the binary16 query vector. */
    public val target: ShortArray = Float16.checkFiniteFloat16(target.copyOf())

    init {
        require(k >= 1) { "k must be at least 1, got: $k" }
        require(this.target.isNotEmpty()) { "target vector must not be empty" }
    }

    override fun equals(other: Any?): Boolean =
        other is KnnFloat16VectorQuery &&
            field == other.field &&
            target.contentEquals(other.target) &&
            k == other.k &&
            filter == other.filter

    override fun hashCode(): Int =
        ((field.hashCode() * 31 + target.contentHashCode()) * 31 + k) * 31 + (filter?.hashCode() ?: 0)

    override fun toString(): String =
        "KnnFloat16VectorQuery($field, k=$k${if (filter != null) ", filter=$filter" else ""})"
}

/**
 * Matches all documents whose float vector in [field] has similarity `>=` [resultSimilarity] to
 * [target] (optionally filtered by [filter]), matching Apache Lucene's `FloatVectorSimilarityQuery`.
 */
public class FloatVectorSimilarityQuery(
    public val field: String,
    public val target: FloatArray,
    public val resultSimilarity: Float,
    public val decay: Float = DEFAULT_DECAY,
    public val filter: Query? = null,
    public val traversalSimilarity: Float? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreVectorSimilarity(this, filter))


    init {
        require(target.isNotEmpty()) { "target vector must not be empty" }
        require(!resultSimilarity.isNaN()) { "resultSimilarity must have a valid value; got $resultSimilarity" }
        require(!decay.isNaN() && decay in 0f..1f) { "decay must lie in range [0, 1]; got $decay" }
        if (traversalSimilarity != null) {
            require(!traversalSimilarity.isNaN() && traversalSimilarity <= resultSimilarity) {
                "traversalSimilarity ($traversalSimilarity) must be <= resultSimilarity ($resultSimilarity)"
            }
        }
    }

    override fun equals(other: Any?): Boolean =
        other is FloatVectorSimilarityQuery &&
            field == other.field &&
            target.contentEquals(other.target) &&
            resultSimilarity.toRawBits() == other.resultSimilarity.toRawBits() &&
            decay.toRawBits() == other.decay.toRawBits() &&
            filter == other.filter &&
            traversalSimilarity == other.traversalSimilarity

    override fun hashCode(): Int {
        var h = field.hashCode()
        h = 31 * h + target.contentHashCode()
        h = 31 * h + resultSimilarity.toRawBits()
        h = 31 * h + decay.toRawBits()
        h = 31 * h + (filter?.hashCode() ?: 0)
        h = 31 * h + (traversalSimilarity?.toRawBits() ?: 0)
        return h
    }

    override fun toString(): String =
        "FloatVectorSimilarityQuery(field=$field, dim=${target.size}, resultSimilarity=$resultSimilarity, decay=$decay)"

    public companion object {
        /**
         * The adaptive query, which widens its graph traversal by [decay] as it finds matches, like Lucene 10.6's
         * `FloatVectorSimilarityQuery.Adaptive`.
         */
        public fun Adaptive(field: String, target: FloatArray, resultSimilarity: Float, decay: Float = DEFAULT_DECAY, filter: Query? = null): FloatVectorSimilarityQuery =
            FloatVectorSimilarityQuery(field, target, resultSimilarity, decay, filter)

        /**
         * The explicit query, which traverses every vector at least [traversalSimilarity] similar, like Lucene 10.6's
         * deprecated `FloatVectorSimilarityQuery.Explicit`.
         */
        public fun Explicit(field: String, target: FloatArray, traversalSimilarity: Float, resultSimilarity: Float, filter: Query? = null): FloatVectorSimilarityQuery =
            FloatVectorSimilarityQuery(field, target, resultSimilarity, 0f, filter, traversalSimilarity)

        /** Default adaptive graph-traversal decay factor (`0.5f`). */
        public const val DEFAULT_DECAY: Float = 0.5f

        /** Creates an adaptive-threshold [FloatVectorSimilarityQuery]. */
        public fun adaptive(
            field: String,
            target: FloatArray,
            resultSimilarity: Float,
            decay: Float = DEFAULT_DECAY,
            filter: Query? = null,
        ): FloatVectorSimilarityQuery =
            FloatVectorSimilarityQuery(field, target, resultSimilarity, decay, filter, null)

        /** Creates an explicit-traversal-threshold [FloatVectorSimilarityQuery]. */
        public fun explicit(
            field: String,
            target: FloatArray,
            traversalSimilarity: Float,
            resultSimilarity: Float,
            filter: Query? = null,
        ): FloatVectorSimilarityQuery =
            FloatVectorSimilarityQuery(field, target, resultSimilarity, DEFAULT_DECAY, filter, traversalSimilarity)
    }
}

/**
 * Matches all documents whose byte vector in [field] has similarity `>=` [resultSimilarity] to
 * [target] (optionally filtered by [filter]), matching Apache Lucene's `ByteVectorSimilarityQuery`.
 */
public class ByteVectorSimilarityQuery(
    public val field: String,
    public val target: ByteArray,
    public val resultSimilarity: Float,
    public val decay: Float = DEFAULT_DECAY,
    public val filter: Query? = null,
    public val traversalSimilarity: Float? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreVectorSimilarity(this, filter))


    init {
        require(target.isNotEmpty()) { "target vector must not be empty" }
        require(!resultSimilarity.isNaN()) { "resultSimilarity must have a valid value; got $resultSimilarity" }
        require(!decay.isNaN() && decay in 0f..1f) { "decay must lie in range [0, 1]; got $decay" }
        if (traversalSimilarity != null) {
            require(!traversalSimilarity.isNaN() && traversalSimilarity <= resultSimilarity) {
                "traversalSimilarity ($traversalSimilarity) must be <= resultSimilarity ($resultSimilarity)"
            }
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ByteVectorSimilarityQuery &&
            field == other.field &&
            target.contentEquals(other.target) &&
            resultSimilarity.toRawBits() == other.resultSimilarity.toRawBits() &&
            decay.toRawBits() == other.decay.toRawBits() &&
            filter == other.filter &&
            traversalSimilarity == other.traversalSimilarity

    override fun hashCode(): Int {
        var h = field.hashCode()
        h = 31 * h + target.contentHashCode()
        h = 31 * h + resultSimilarity.toRawBits()
        h = 31 * h + decay.toRawBits()
        h = 31 * h + (filter?.hashCode() ?: 0)
        h = 31 * h + (traversalSimilarity?.toRawBits() ?: 0)
        return h
    }

    override fun toString(): String =
        "ByteVectorSimilarityQuery(field=$field, dim=${target.size}, resultSimilarity=$resultSimilarity, decay=$decay)"

    public companion object {
        /**
         * The adaptive query, which widens its graph traversal by [decay] as it finds matches, like Lucene 10.6's
         * `ByteVectorSimilarityQuery.Adaptive`.
         */
        public fun Adaptive(field: String, target: ByteArray, resultSimilarity: Float, decay: Float = DEFAULT_DECAY, filter: Query? = null): ByteVectorSimilarityQuery =
            ByteVectorSimilarityQuery(field, target, resultSimilarity, decay, filter)

        /**
         * The explicit query, which traverses every vector at least [traversalSimilarity] similar, like Lucene 10.6's
         * deprecated `ByteVectorSimilarityQuery.Explicit`.
         */
        public fun Explicit(field: String, target: ByteArray, traversalSimilarity: Float, resultSimilarity: Float, filter: Query? = null): ByteVectorSimilarityQuery =
            ByteVectorSimilarityQuery(field, target, resultSimilarity, 0f, filter, traversalSimilarity)

        /** Default adaptive graph-traversal decay factor (`0.5f`). */
        public const val DEFAULT_DECAY: Float = 0.5f

        /** Creates an adaptive-threshold [ByteVectorSimilarityQuery]. */
        public fun adaptive(
            field: String,
            target: ByteArray,
            resultSimilarity: Float,
            decay: Float = DEFAULT_DECAY,
            filter: Query? = null,
        ): ByteVectorSimilarityQuery =
            ByteVectorSimilarityQuery(field, target, resultSimilarity, decay, filter, null)

        /** Creates an explicit-traversal-threshold [ByteVectorSimilarityQuery]. */
        public fun explicit(
            field: String,
            target: ByteArray,
            traversalSimilarity: Float,
            resultSimilarity: Float,
            filter: Query? = null,
        ): ByteVectorSimilarityQuery =
            ByteVectorSimilarityQuery(field, target, resultSimilarity, DEFAULT_DECAY, filter, traversalSimilarity)
    }
}

/**
 * Matches all documents whose float16 vector in [field] has similarity `>=` [resultSimilarity] to
 * [target] (optionally filtered by [filter]), matching Apache Lucene's
 * `Float16VectorSimilarityQuery`.
 */
public class Float16VectorSimilarityQuery(
    public val field: String,
    target: ShortArray,
    public val resultSimilarity: Float,
    public val decay: Float = DEFAULT_DECAY,
    public val filter: Query? = null,
    public val traversalSimilarity: Float? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreVectorSimilarity(this, filter))


    /** Copy of the binary16 query vector. */
    public val target: ShortArray = Float16.checkFiniteFloat16(target.copyOf())

    init {
        require(this.target.isNotEmpty()) { "target vector must not be empty" }
        require(!resultSimilarity.isNaN()) { "resultSimilarity must have a valid value; got $resultSimilarity" }
        require(!decay.isNaN() && decay in 0f..1f) { "decay must lie in range [0, 1]; got $decay" }
        if (traversalSimilarity != null) {
            require(!traversalSimilarity.isNaN() && traversalSimilarity <= resultSimilarity) {
                "traversalSimilarity ($traversalSimilarity) must be <= resultSimilarity ($resultSimilarity)"
            }
        }
    }

    override fun equals(other: Any?): Boolean =
        other is Float16VectorSimilarityQuery &&
            field == other.field &&
            target.contentEquals(other.target) &&
            resultSimilarity.toRawBits() == other.resultSimilarity.toRawBits() &&
            decay.toRawBits() == other.decay.toRawBits() &&
            filter == other.filter &&
            traversalSimilarity == other.traversalSimilarity

    override fun hashCode(): Int {
        var h = field.hashCode()
        h = 31 * h + target.contentHashCode()
        h = 31 * h + resultSimilarity.toRawBits()
        h = 31 * h + decay.toRawBits()
        h = 31 * h + (filter?.hashCode() ?: 0)
        h = 31 * h + (traversalSimilarity?.toRawBits() ?: 0)
        return h
    }

    override fun toString(): String =
        "Float16VectorSimilarityQuery(field=$field, dim=${target.size}, resultSimilarity=$resultSimilarity, decay=$decay)"

    public companion object {
        /**
         * The adaptive query, which widens its graph traversal by [decay] as it finds matches, like Lucene 10.6's
         * `Float16VectorSimilarityQuery.Adaptive`.
         */
        public fun Adaptive(field: String, target: ShortArray, resultSimilarity: Float, decay: Float = DEFAULT_DECAY, filter: Query? = null): Float16VectorSimilarityQuery =
            Float16VectorSimilarityQuery(field, target, resultSimilarity, decay, filter)

        /**
         * The explicit query, which traverses every vector at least [traversalSimilarity] similar, like Lucene 10.6's
         * deprecated `Float16VectorSimilarityQuery.Explicit`.
         */
        public fun Explicit(field: String, target: ShortArray, traversalSimilarity: Float, resultSimilarity: Float, filter: Query? = null): Float16VectorSimilarityQuery =
            Float16VectorSimilarityQuery(field, target, resultSimilarity, 0f, filter, traversalSimilarity)

        /** Default adaptive graph-traversal decay factor (`0.5f`). */
        public const val DEFAULT_DECAY: Float = 0.5f

        /** Creates an adaptive-threshold [Float16VectorSimilarityQuery]. */
        public fun adaptive(
            field: String,
            target: ShortArray,
            resultSimilarity: Float,
            decay: Float = DEFAULT_DECAY,
            filter: Query? = null,
        ): Float16VectorSimilarityQuery =
            Float16VectorSimilarityQuery(field, target, resultSimilarity, decay, filter, null)

        /** Creates an explicit-traversal-threshold [Float16VectorSimilarityQuery]. */
        public fun explicit(
            field: String,
            target: ShortArray,
            traversalSimilarity: Float,
            resultSimilarity: Float,
            filter: Query? = null,
        ): Float16VectorSimilarityQuery =
            Float16VectorSimilarityQuery(field, target, resultSimilarity, DEFAULT_DECAY, filter, traversalSimilarity)
    }
}

/**
 * KNN vector query whose graph traversal is seeded by a lexical [seed] query before delegating to
 * [delegate] (`KnnFloatVectorQuery`, `KnnByteVectorQuery`, or [KnnFloat16VectorQuery]), matching
 * Apache Lucene's `SeededKnnVectorQuery`.
 */
public class SeededKnnVectorQuery(
    public val delegate: Query,
    public val seed: Query,
) : Query {
    /** Scores as the wrapped vector query. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(delegate, scoreMode, boost)


    init {
        require(delegate is KnnFloatVectorQuery || delegate is KnnByteVectorQuery || delegate is KnnFloat16VectorQuery) {
            "SeededKnnVectorQuery delegate must be KnnFloatVectorQuery, KnnByteVectorQuery, or KnnFloat16VectorQuery, got $delegate"
        }
    }

    /** Target vector field name from [delegate]. */
    public val field: String
        get() = when (delegate) {
            is KnnFloatVectorQuery -> delegate.field
            is KnnByteVectorQuery -> delegate.field
            is KnnFloat16VectorQuery -> delegate.field
            else -> error("invalid delegate")
        }

    /** Number of nearest neighbors to retrieve from [delegate]. */
    public val k: Int
        get() = when (delegate) {
            is KnnFloatVectorQuery -> delegate.k
            is KnnByteVectorQuery -> delegate.k
            is KnnFloat16VectorQuery -> delegate.k
            else -> error("invalid delegate")
        }

    /** Optional filter query from [delegate]. */
    public val filter: Query?
        get() = when (delegate) {
            is KnnFloatVectorQuery -> delegate.filter
            is KnnByteVectorQuery -> delegate.filter
            is KnnFloat16VectorQuery -> delegate.filter
            else -> error("invalid delegate")
        }

    override fun equals(other: Any?): Boolean =
        other is SeededKnnVectorQuery && delegate == other.delegate && seed == other.seed

    override fun hashCode(): Int = 31 * delegate.hashCode() + seed.hashCode()

    override fun toString(): String = "SeededKnnVectorQuery(field=$field, k=$k, seed=$seed)"

    public companion object {
        /** Wraps a [KnnFloatVectorQuery] with a [seed] query. */
        public fun fromFloatQuery(delegate: KnnFloatVectorQuery, seed: Query): SeededKnnVectorQuery =
            SeededKnnVectorQuery(delegate, seed)

        /** Wraps a [KnnByteVectorQuery] with a [seed] query. */
        public fun fromByteQuery(delegate: KnnByteVectorQuery, seed: Query): SeededKnnVectorQuery =
            SeededKnnVectorQuery(delegate, seed)

        /** Wraps a [KnnFloat16VectorQuery] with a [seed] query. */
        public fun fromFloat16Query(delegate: KnnFloat16VectorQuery, seed: Query): SeededKnnVectorQuery =
            SeededKnnVectorQuery(delegate, seed)
    }
}

/**
 * Early-terminating KNN vector query wrapper configuring queue [saturationThreshold] and
 * [patience] over [delegate] (`KnnFloatVectorQuery`, `KnnByteVectorQuery`,
 * [KnnFloat16VectorQuery], or [SeededKnnVectorQuery]), matching Apache Lucene's
 * `PatienceKnnVectorQuery`.
 */
public class PatienceKnnVectorQuery(
    public val delegate: Query,
    public val saturationThreshold: Double = DEFAULT_SATURATION_THRESHOLD,
    public val patience: Int = defaultPatience(delegate),
) : Query {
    /** Scores as the wrapped vector query. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(delegate, scoreMode, boost)


    init {
        require(
            delegate is KnnFloatVectorQuery ||
                delegate is KnnByteVectorQuery ||
                delegate is KnnFloat16VectorQuery ||
                delegate is SeededKnnVectorQuery,
        ) {
            "PatienceKnnVectorQuery delegate must be KnnFloatVectorQuery, KnnByteVectorQuery, KnnFloat16VectorQuery, or SeededKnnVectorQuery, got $delegate"
        }
        require(!saturationThreshold.isNaN() && saturationThreshold in 0.0..1.0) {
            "saturationThreshold must be in [0.0, 1.0], got $saturationThreshold"
        }
        require(patience >= 0) { "patience must be non-negative, got $patience" }
    }

    /** Target vector field name from [delegate]. */
    public val field: String
        get() = when (delegate) {
            is KnnFloatVectorQuery -> delegate.field
            is KnnByteVectorQuery -> delegate.field
            is KnnFloat16VectorQuery -> delegate.field
            is SeededKnnVectorQuery -> delegate.field
            else -> error("invalid delegate")
        }

    /** Number of nearest neighbors to retrieve from [delegate]. */
    public val k: Int
        get() = when (delegate) {
            is KnnFloatVectorQuery -> delegate.k
            is KnnByteVectorQuery -> delegate.k
            is KnnFloat16VectorQuery -> delegate.k
            is SeededKnnVectorQuery -> delegate.k
            else -> error("invalid delegate")
        }

    /** Optional filter query from [delegate]. */
    public val filter: Query?
        get() = when (delegate) {
            is KnnFloatVectorQuery -> delegate.filter
            is KnnByteVectorQuery -> delegate.filter
            is KnnFloat16VectorQuery -> delegate.filter
            is SeededKnnVectorQuery -> delegate.filter
            else -> error("invalid delegate")
        }

    override fun equals(other: Any?): Boolean =
        other is PatienceKnnVectorQuery &&
            delegate == other.delegate &&
            saturationThreshold.toBits() == other.saturationThreshold.toBits() &&
            patience == other.patience

    override fun hashCode(): Int {
        var h = delegate.hashCode()
        h = 31 * h + saturationThreshold.toBits().hashCode()
        h = 31 * h + patience
        return h
    }

    override fun toString(): String =
        "PatienceKnnVectorQuery{saturationThreshold=$saturationThreshold, patience=$patience, delegate=$delegate}"

    public companion object {
        /** Default HNSW queue saturation threshold (`0.995`). */
        public const val DEFAULT_SATURATION_THRESHOLD: Double = 0.995

        /** Computes Lucene's default patience `max(7, (k * 0.3).toInt())` for [delegate]. */
        public fun defaultPatience(delegate: Query): Int {
            val k = when (delegate) {
                is KnnFloatVectorQuery -> delegate.k
                is KnnByteVectorQuery -> delegate.k
                is KnnFloat16VectorQuery -> delegate.k
                is SeededKnnVectorQuery -> delegate.k
                else -> 0
            }
            return maxOf(7, (k * 0.3).toInt())
        }

        /** Wraps a [KnnFloatVectorQuery] with patience early-termination settings. */
        public fun fromFloatQuery(
            knnQuery: KnnFloatVectorQuery,
            saturationThreshold: Double = DEFAULT_SATURATION_THRESHOLD,
            patience: Int = defaultPatience(knnQuery),
        ): PatienceKnnVectorQuery =
            PatienceKnnVectorQuery(knnQuery, saturationThreshold, patience)

        /** Wraps a [KnnByteVectorQuery] with patience early-termination settings. */
        public fun fromByteQuery(
            knnQuery: KnnByteVectorQuery,
            saturationThreshold: Double = DEFAULT_SATURATION_THRESHOLD,
            patience: Int = defaultPatience(knnQuery),
        ): PatienceKnnVectorQuery =
            PatienceKnnVectorQuery(knnQuery, saturationThreshold, patience)

        /** Wraps a [KnnFloat16VectorQuery] with patience early-termination settings. */
        public fun fromFloat16Query(
            knnQuery: KnnFloat16VectorQuery,
            saturationThreshold: Double = DEFAULT_SATURATION_THRESHOLD,
            patience: Int = defaultPatience(knnQuery),
        ): PatienceKnnVectorQuery =
            PatienceKnnVectorQuery(knnQuery, saturationThreshold, patience)

        /** Wraps a [SeededKnnVectorQuery] with patience early-termination settings. */
        public fun fromSeededQuery(
            knnQuery: SeededKnnVectorQuery,
            saturationThreshold: Double = DEFAULT_SATURATION_THRESHOLD,
            patience: Int = defaultPatience(knnQuery),
        ): PatienceKnnVectorQuery =
            PatienceKnnVectorQuery(knnQuery, saturationThreshold, patience)
    }
}

/** Vector similarity scores computed operation for operation as Lucene's scalar `VectorUtil` does. */
internal object VectorScores {
    fun score(kind: VectorSimilarityKind, a: FloatArray, b: FloatArray): Float = when (kind) {
        VectorSimilarityKind.EUCLIDEAN -> 1.0f / (1.0f + squareDistance(a, b))
        VectorSimilarityKind.DOT_PRODUCT -> maxOf((1 + dotProduct(a, b)) / 2, 0f)
        VectorSimilarityKind.COSINE -> maxOf((1 + cosine(a, b)) / 2, 0f)
        VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> dotProduct(a, b).let { d -> if (d < 0) 1 / (1 + -1 * d) else d + 1 }
    }

    fun dotProduct(a: FloatArray, b: FloatArray): Float {
        var res = 0f
        var i = 0
        if (a.size > 32) {
            var acc1 = 0f
            var acc2 = 0f
            var acc3 = 0f
            var acc4 = 0f
            val upper = a.size and 3.inv()
            while (i < upper) {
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

    fun squareDistance(a: FloatArray, b: FloatArray): Float {
        var res = 0f
        var i = 0
        if (a.size > 32) {
            var acc1 = 0f
            var acc2 = 0f
            var acc3 = 0f
            var acc4 = 0f
            val upper = a.size and 3.inv()
            while (i < upper) {
                val d1 = f32(a[i] - b[i])
                acc1 = f32(f32(d1 * d1) + acc1)
                val d2 = f32(a[i + 1] - b[i + 1])
                acc2 = f32(f32(d2 * d2) + acc2)
                val d3 = f32(a[i + 2] - b[i + 2])
                acc3 = f32(f32(d3 * d3) + acc3)
                val d4 = f32(a[i + 3] - b[i + 3])
                acc4 = f32(f32(d4 * d4) + acc4)
                i += 4
            }
            res = f32(res + f32(f32(f32(acc1 + acc2) + acc3) + acc4))
        }
        while (i < a.size) {
            val d = f32(a[i] - b[i])
            res = f32(f32(d * d) + res)
            i++
        }
        return res
    }

    fun cosine(a: FloatArray, b: FloatArray): Float {
        var sum = 0f
        var norm1 = 0f
        var norm2 = 0f
        var i = 0
        if (a.size > 32) {
            var sum1 = 0f
            var sum2 = 0f
            var n11 = 0f
            var n12 = 0f
            var n21 = 0f
            var n22 = 0f
            val upper = a.size and 1.inv()
            while (i < upper) {
                sum1 = f32(f32(a[i] * b[i]) + sum1)
                n11 = f32(f32(a[i] * a[i]) + n11)
                n21 = f32(f32(b[i] * b[i]) + n21)
                sum2 = f32(f32(a[i + 1] * b[i + 1]) + sum2)
                n12 = f32(f32(a[i + 1] * a[i + 1]) + n12)
                n22 = f32(f32(b[i + 1] * b[i + 1]) + n22)
                i += 2
            }
            sum = f32(sum + f32(sum1 + sum2))
            norm1 = f32(norm1 + f32(n11 + n12))
            norm2 = f32(norm2 + f32(n21 + n22))
        }
        while (i < a.size) {
            sum = f32(f32(a[i] * b[i]) + sum)
            norm1 = f32(f32(a[i] * a[i]) + norm1)
            norm2 = f32(f32(b[i] * b[i]) + norm2)
            i++
        }
        return f32(sum / sqrt(norm1.toDouble() * norm2.toDouble()))
    }

    /** Lucene's byte-vector similarity score: integer sums, then float scaling as `VectorSimilarityFunction` does. */
    fun score(kind: VectorSimilarityKind, a: ByteArray, b: ByteArray): Float = when (kind) {
        VectorSimilarityKind.EUCLIDEAN -> {
            var sum = 0
            for (i in a.indices) {
                val d = a[i] - b[i]
                sum += d * d
            }
            f32(1 / f32(1f + sum.toFloat()))
        }
        VectorSimilarityKind.DOT_PRODUCT -> f32(0.5f + f32(dot(a, b).toFloat() / (a.size * (1 shl 15)).toFloat()))
        VectorSimilarityKind.COSINE -> {
            var sum = 0
            var n1 = 0
            var n2 = 0
            for (i in a.indices) {
                sum += a[i] * b[i]
                n1 += a[i] * a[i]
                n2 += b[i] * b[i]
            }
            val cos = f32(sum / sqrt(n1.toDouble() * n2.toDouble()))
            f32(f32(1 + cos) / 2)
        }
        VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> dot(a, b).toFloat().let { d -> if (d < 0) f32(1 / f32(1 + -1 * d)) else f32(d + 1) }
    }

    /**
     * Lucene's binary16 vector similarity score: converts each element with [Float16.float16ToFloat]
     * and accumulates in `Float32`, matching `DefaultVectorUtilSupport` and `VectorSimilarityFunction`.
     */
    fun score(kind: VectorSimilarityKind, a: ShortArray, b: ShortArray): Float = when (kind) {
        VectorSimilarityKind.EUCLIDEAN -> f32(1.0f / f32(1.0f + squareDistance(a, b)))
        VectorSimilarityKind.DOT_PRODUCT -> maxOf(f32(f32(1 + dotProduct(a, b)) / 2), 0f)
        VectorSimilarityKind.COSINE -> maxOf(f32(f32(1 + cosine(a, b)) / 2), 0f)
        VectorSimilarityKind.MAXIMUM_INNER_PRODUCT ->
            dotProduct(a, b).let { d -> if (d < 0) f32(1 / f32(1 + -1 * d)) else f32(d + 1) }
    }

    fun dotProduct(a: ShortArray, b: ShortArray): Float {
        var sum = 0f
        for (i in a.indices) {
            sum = f32(f32(Float16.float16ToFloat(a[i]) * Float16.float16ToFloat(b[i])) + sum)
        }
        return sum
    }

    fun squareDistance(a: ShortArray, b: ShortArray): Float {
        var res = 0f
        for (i in a.indices) {
            val diff = f32(Float16.float16ToFloat(a[i]) - Float16.float16ToFloat(b[i]))
            res = f32(res + f32(diff * diff))
        }
        return res
    }

    fun cosine(a: ShortArray, b: ShortArray): Float {
        var sum = 0f
        var norm1 = 0f
        var norm2 = 0f
        for (i in a.indices) {
            val f1 = Float16.float16ToFloat(a[i])
            val f2 = Float16.float16ToFloat(b[i])
            sum = f32(f32(f1 * f2) + sum)
            norm1 = f32(f32(f1 * f1) + norm1)
            norm2 = f32(f32(f2 * f2) + norm2)
        }
        return f32(sum / sqrt(norm1.toDouble() * norm2.toDouble()))
    }

    private fun dot(a: ByteArray, b: ByteArray): Int {
        var total = 0
        for (i in a.indices) total += a[i] * b[i]
        return total
    }

    /** Rounds to float32: a no-op except on Kotlin/JS, where `Float` arithmetic runs in double precision. */
    private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

    private fun f32(x: Double): Float = Float.fromBits(x.toFloat().toRawBits())
}

/**
 * Finds the [k] parent documents whose children's float vectors in [field] are most similar to [target],
 * like Lucene's `DiversifyingChildrenFloatKnnVectorQuery` from the join module. Documents are indexed in
 * blocks (children first, then their parent, as `addDocuments` writes them) and [parentsFilter] matches the
 * parents. Each hit is the best-scoring child of a distinct parent, with that child's doc id and score.
 * [childFilter] restricts the children considered. Search follows the exact and graph rules of
 * [KnnFloatVectorQuery], with Lucene's per-parent collector during graph search.
 */
public class DiversifyingChildrenFloatKnnVectorQuery(
    public val field: String,
    public val target: FloatArray,
    public val k: Int,
    public val parentsFilter: Query,
    public val childFilter: Query? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreKnn(this, k, childFilter, parentsFilter))


    init {
        require(k >= 1) { "k must be at least 1, got: $k" }
        require(target.isNotEmpty()) { "target vector must not be empty" }
    }

    override fun equals(other: Any?): Boolean = other is DiversifyingChildrenFloatKnnVectorQuery && field == other.field &&
        target.contentEquals(other.target) && k == other.k && parentsFilter == other.parentsFilter && childFilter == other.childFilter

    override fun hashCode(): Int = (((field.hashCode() * 31 + target.contentHashCode()) * 31 + k) * 31 + parentsFilter.hashCode()) * 31 + (childFilter?.hashCode() ?: 0)

    override fun toString(): String = "DiversifyingChildrenFloatKnnVectorQuery($field, k=$k, parents=$parentsFilter${if (childFilter != null) ", filter=$childFilter" else ""})"
}

/** The byte-vector version of [DiversifyingChildrenFloatKnnVectorQuery], like Lucene's `DiversifyingChildrenByteKnnVectorQuery`. */
public class DiversifyingChildrenByteKnnVectorQuery(
    public val field: String,
    public val target: ByteArray,
    public val k: Int,
    public val parentsFilter: Query,
    public val childFilter: Query? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreKnn(this, k, childFilter, parentsFilter))


    init {
        require(k >= 1) { "k must be at least 1, got: $k" }
        require(target.isNotEmpty()) { "target vector must not be empty" }
    }

    override fun equals(other: Any?): Boolean = other is DiversifyingChildrenByteKnnVectorQuery && field == other.field &&
        target.contentEquals(other.target) && k == other.k && parentsFilter == other.parentsFilter && childFilter == other.childFilter

    override fun hashCode(): Int = (((field.hashCode() * 31 + target.contentHashCode()) * 31 + k) * 31 + parentsFilter.hashCode()) * 31 + (childFilter?.hashCode() ?: 0)

    override fun toString(): String = "DiversifyingChildrenByteKnnVectorQuery($field, k=$k, parents=$parentsFilter${if (childFilter != null) ", filter=$childFilter" else ""})"
}

/**
 * The float16-vector version of [DiversifyingChildrenFloatKnnVectorQuery], matching Apache Lucene's
 * `org.apache.lucene.search.join.DiversifyingChildrenFloat16KnnVectorQuery`.
 */
public class DiversifyingChildrenFloat16KnnVectorQuery(
    public val field: String,
    target: ShortArray,
    public val k: Int,
    public val parentsFilter: Query,
    public val childFilter: Query? = null,
) : Query {
    /** Searches the vectors when the weight is created, as Lucene's vector queries do in `rewrite`; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreKnn(this, k, childFilter, parentsFilter))


    /** Copy of the binary16 query vector. */
    public val target: ShortArray = Float16.checkFiniteFloat16(target.copyOf())

    init {
        require(k >= 1) { "k must be at least 1, got: $k" }
        require(this.target.isNotEmpty()) { "target vector must not be empty" }
    }

    override fun equals(other: Any?): Boolean =
        other is DiversifyingChildrenFloat16KnnVectorQuery &&
            field == other.field &&
            target.contentEquals(other.target) &&
            k == other.k &&
            parentsFilter == other.parentsFilter &&
            childFilter == other.childFilter

    override fun hashCode(): Int =
        (((field.hashCode() * 31 + target.contentHashCode()) * 31 + k) * 31 + parentsFilter.hashCode()) * 31 +
            (childFilter?.hashCode() ?: 0)

    override fun toString(): String =
        "DiversifyingChildrenFloat16KnnVectorQuery($field, k=$k, parents=$parentsFilter${if (childFilter != null) ", filter=$childFilter" else ""})"
}

/** Per-segment KNN search following Lucene's `AbstractKnnVectorQuery.getLeafResults`. */
internal object KnnSearch {
    /** One leaf's vectors for a field, scored against the query target. */
    private class LeafVectors(val size: Int, val ordToDoc: (Int) -> Int, val score: (Int) -> Float)

    /**
     * Returns up to `k` `(segment doc, score)` pairs, best first, ties by lower doc, for a float or byte
     * query. With [parents] (the segment's sorted parent doc ids) the hits are diversified: at most one
     * child, the best, per parent.
     */
    fun searchLeaf(leaf: LeafReader, query: Query, accepted: Set<Int>?, parents: IntArray? = null, leafK: Int = -1): List<Pair<Int, Float>> {
        val (field, dimension, k) = when (query) {
            is KnnFloatVectorQuery -> Triple(query.field, query.target.size, query.k)
            is KnnByteVectorQuery -> Triple(query.field, query.target.size, query.k)
            is KnnFloat16VectorQuery -> Triple(query.field, query.target.size, query.k)
            is DiversifyingChildrenFloatKnnVectorQuery -> Triple(query.field, query.target.size, query.k)
            is DiversifyingChildrenByteKnnVectorQuery -> Triple(query.field, query.target.size, query.k)
            is DiversifyingChildrenFloat16KnnVectorQuery -> Triple(query.field, query.target.size, query.k)
            else -> error("not a vector query: $query")
        }
        val effectiveK = if (leafK > 0) leafK else k
        val floatTarget = (query as? KnnFloatVectorQuery)?.target ?: (query as? DiversifyingChildrenFloatKnnVectorQuery)?.target
        val byteTarget = (query as? KnnByteVectorQuery)?.target ?: (query as? DiversifyingChildrenByteKnnVectorQuery)?.target
        val float16Target = (query as? KnnFloat16VectorQuery)?.target ?: (query as? DiversifyingChildrenFloat16KnnVectorQuery)?.target
        val info = leaf.fieldInfos.fieldInfo(field) ?: return emptyList()
        val vectors = when {
            floatTarget != null -> leaf.floatVectorValues(field)?.let { v ->
                val scorer = leaf.floatVectorScorer(field, floatTarget)
                    ?: { ord -> VectorScores.score(info.vectorSimilarity, floatTarget, v.vectorValue(ord)) }
                LeafVectors(v.size(), v::ordToDoc, scorer)
            }
            byteTarget != null -> leaf.byteVectorValues(field)?.let { v ->
                LeafVectors(v.size(), v::ordToDoc) { ord -> VectorScores.score(info.vectorSimilarity, byteTarget, v.vectorValue(ord)) }
            }
            else -> leaf.float16VectorValues(field)?.let { v ->
                val target = float16Target!!
                val scorer = leaf.float16VectorScorer(field, target)
                    ?: { ord -> VectorScores.score(info.vectorSimilarity, target, v.vectorValue(ord)) }
                LeafVectors(v.size(), v::ordToDoc, scorer)
            }
        } ?: return emptyList()
        if (parents != null && parents.isEmpty()) return emptyList()
        val newCollector: () -> Collector = { if (parents != null) DiversifyingCollector(effectiveK, parents) else TopKCollector(effectiveK) }
        require(info.vectorDimension == dimension) {
            "vector query dimension: $dimension differs from field dimension: ${info.vectorDimension}"
        }
        val live = leaf.liveDocs
        val ordOk: (Int) -> Boolean = { ord ->
            val doc = vectors.ordToDoc(ord)
            (live == null || live.get(doc)) && (accepted == null || doc in accepted)
        }
        val graph = leaf.vectorGraph(field)
        val exactSearch = { if (parents != null) exactDiversified(vectors, effectiveK, ordOk, parents) else exact(vectors, effectiveK, ordOk) }
        if (accepted != null && accepted.size <= effectiveK) return exactSearch()
        if (graph == null || graph.numLevels == 0) return exactSearch()
        val numVectors = vectors.size
        if (numVectors == 0) return emptyList()
        val filteredDocCount = minOf(accepted?.size ?: leaf.maxDoc, numVectors)
        val expectedVisited = (ln(numVectors.toDouble()) * effectiveK).toInt()
        if (effectiveK >= numVectors || expectedVisited >= filteredDocCount) return exactSearch()
        val visitedLimit = if (accepted == null) Int.MAX_VALUE else accepted.size + 1
        return hnsw(vectors, graph, ordOk, visitedLimit, newCollector()) ?: exactSearch()
    }

    /** Returns all `(segment doc, score)` pairs meeting the query's `resultSimilarity` threshold. */
    fun searchThresholdLeaf(leaf: LeafReader, query: Query, accepted: Set<Int>?): List<Pair<Int, Float>> {
        val (field, dimension, resultSimilarity) = when (query) {
            is FloatVectorSimilarityQuery -> Triple(query.field, query.target.size, query.resultSimilarity)
            is ByteVectorSimilarityQuery -> Triple(query.field, query.target.size, query.resultSimilarity)
            is Float16VectorSimilarityQuery -> Triple(query.field, query.target.size, query.resultSimilarity)
            else -> error("not a similarity-threshold vector query: $query")
        }
        val floatTarget = (query as? FloatVectorSimilarityQuery)?.target
        val byteTarget = (query as? ByteVectorSimilarityQuery)?.target
        val float16Target = (query as? Float16VectorSimilarityQuery)?.target
        val info = leaf.fieldInfos.fieldInfo(field) ?: return emptyList()
        val vectors = when {
            floatTarget != null -> leaf.floatVectorValues(field)?.let { v ->
                val scorer = leaf.floatVectorScorer(field, floatTarget)
                    ?: { ord -> VectorScores.score(info.vectorSimilarity, floatTarget, v.vectorValue(ord)) }
                LeafVectors(v.size(), v::ordToDoc, scorer)
            }
            byteTarget != null -> leaf.byteVectorValues(field)?.let { v ->
                LeafVectors(v.size(), v::ordToDoc) { ord -> VectorScores.score(info.vectorSimilarity, byteTarget, v.vectorValue(ord)) }
            }
            else -> leaf.float16VectorValues(field)?.let { v ->
                val target = float16Target!!
                val scorer = leaf.float16VectorScorer(field, target)
                    ?: { ord -> VectorScores.score(info.vectorSimilarity, target, v.vectorValue(ord)) }
                LeafVectors(v.size(), v::ordToDoc, scorer)
            }
        } ?: return emptyList()
        require(info.vectorDimension == dimension) {
            "vector query dimension: $dimension differs from field dimension: ${info.vectorDimension}"
        }
        val live = leaf.liveDocs
        val scored = ArrayList<Pair<Int, Float>>()
        for (ord in 0 until vectors.size) {
            val doc = vectors.ordToDoc(ord)
            if ((live != null && !live.get(doc)) || (accepted != null && doc !in accepted)) continue
            val s = vectors.score(ord)
            if (s >= resultSimilarity) {
                scored += doc to s
            }
        }
        return scored.sortedWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first })
    }

    private fun exact(vectors: LeafVectors, k: Int, ordOk: (Int) -> Boolean): List<Pair<Int, Float>> {
        val scored = ArrayList<Pair<Int, Float>>()
        for (ord in 0 until vectors.size) {
            if (!ordOk(ord)) continue
            scored += vectors.ordToDoc(ord) to vectors.score(ord)
        }
        return scored.sortedWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first }).take(k)
    }

    /** The first parent at or after [doc], like `BitSet.nextSetBit` over the parents, or -1 when none. */
    private fun parentOf(parents: IntArray, doc: Int): Int {
        var lo = 0
        var hi = parents.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (parents[mid] < doc) lo = mid + 1 else hi = mid
        }
        return if (lo < parents.size) parents[lo] else -1
    }

    /** Lucene's diversifying `exactSearch`: each parent's best child (the first on ties), then the top [k] parents. */
    private fun exactDiversified(vectors: LeafVectors, k: Int, ordOk: (Int) -> Boolean, parents: IntArray): List<Pair<Int, Float>> {
        val byDoc = ArrayList<Pair<Int, Float>>()
        for (ord in 0 until vectors.size) if (ordOk(ord)) byDoc += vectors.ordToDoc(ord) to vectors.score(ord)
        byDoc.sortBy { it.first }
        val best = LinkedHashMap<Int, Pair<Int, Float>>()
        for ((doc, score) in byDoc) {
            val parent = parentOf(parents, doc)
            if (parent < 0) continue
            val cur = best[parent]
            if (cur == null || score > cur.second) best[parent] = doc to score
        }
        return best.values.sortedWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first }).take(k)
    }

    /** The results of a graph search, like Lucene's `KnnCollector`. */
    private interface Collector {
        /** Offers the accepted node [doc] with [score]; returns whether the results changed. */
        fun collect(doc: Int, score: Float): Boolean

        /** The score a new node must reach to enter the results, or negative infinity while there is room. */
        fun minCompetitive(): Float

        /** The `(doc, score)` results, best first, ties by lower doc. */
        fun results(): List<Pair<Int, Float>>
    }

    /** The plain top-`k` collector. */
    private class TopKCollector(private val k: Int) : Collector {
        private val results = ArrayList<Pair<Int, Float>>()

        override fun collect(doc: Int, score: Float): Boolean {
            results += doc to score
            if (results.size > k) {
                var w = 0
                for (i in 1 until results.size) {
                    if (results[i].second < results[w].second ||
                        (results[i].second == results[w].second && results[i].first > results[w].first)
                    ) {
                        w = i
                    }
                }
                results.removeAt(w)
            }
            return true
        }

        override fun minCompetitive(): Float = if (results.size >= k) results.minOf { it.second } else Float.NEGATIVE_INFINITY

        override fun results(): List<Pair<Int, Float>> = results.sortedWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first })
    }

    /**
     * Lucene's `DiversifyingNearestChildrenKnnCollector`: the best child per parent, keeping the [k] best
     * parents. A full collector drops a newcomer that scores below its worst entry, or ties it with a
     * higher child doc id.
     */
    private class DiversifyingCollector(private val k: Int, private val parents: IntArray) : Collector {
        private val byParent = HashMap<Int, Pair<Int, Float>>()

        private fun worstParent(): Int = byParent.entries.minWith { a, b ->
            val c = a.value.second.compareTo(b.value.second)
            if (c != 0) c else b.value.first.compareTo(a.value.first)
        }.key

        override fun collect(doc: Int, score: Float): Boolean {
            val parent = parentOf(parents, doc)
            val cur = byParent[parent]
            if (cur != null) {
                if (cur.second < score) {
                    byParent[parent] = doc to score
                    return true
                }
                return false
            }
            if (byParent.size >= k) {
                val worst = worstParent()
                val w = byParent.getValue(worst)
                if (score < w.second || (score == w.second && doc > w.first)) return false
                byParent.remove(worst)
            }
            byParent[parent] = doc to score
            return true
        }

        override fun minCompetitive(): Float = if (byParent.size >= k) byParent.getValue(worstParent()).second else Float.NEGATIVE_INFINITY

        override fun results(): List<Pair<Int, Float>> = byParent.values.sortedWith(compareByDescending<Pair<Int, Float>> { it.second }.thenBy { it.first })
    }

    /**
     * HNSW search: greedy descent from the entry node to level 1, then a best-first search of level 0 that
     * collects accepted nodes into [collector], walking through rejected ones. Returns null when more than
     * [visitedLimit] nodes were visited, so the caller falls back to exact search.
     */
    private fun hnsw(
        vectors: LeafVectors,
        graph: VectorGraph,
        ordOk: (Int) -> Boolean,
        visitedLimit: Int,
        collector: Collector,
    ): List<Pair<Int, Float>>? {
        val score = vectors.score
        var visited = 1
        var entry = graph.entryNode
        var entryScore = score(entry)
        for (level in graph.numLevels - 1 downTo 1) {
            var improved = true
            while (improved) {
                improved = false
                for (n in graph.neighbors(level, entry)) {
                    visited++
                    val s = score(n)
                    if (s > entryScore) {
                        entry = n
                        entryScore = s
                        improved = true
                    }
                }
            }
        }
        val seen = HashSet<Int>()
        seen += entry
        // candidates: max-heap by score; results: the k best accepted, kept sorted ascending by score.
        val candidates = ArrayList<Pair<Int, Float>>()
        candidates += entry to entryScore
        if (ordOk(entry)) collector.collect(vectors.ordToDoc(entry), entryScore)
        while (candidates.isNotEmpty()) {
            var best = 0
            for (i in 1 until candidates.size) if (candidates[i].second > candidates[best].second) best = i
            val (node, s) = candidates.removeAt(best)
            if (s < collector.minCompetitive()) break
            for (n in graph.neighbors(0, node)) {
                if (!seen.add(n)) continue
                visited++
                if (visited > visitedLimit) return null
                val ns = score(n)
                if (ns >= collector.minCompetitive()) {
                    candidates += n to ns
                    if (ordOk(n)) collector.collect(vectors.ordToDoc(n), ns)
                }
            }
        }
        return collector.results()
    }
}

private object EmptyKnnDocIdSetIterator : DocIdSetIterator() {
    private var doc = -1
    override fun docID(): Int = doc
    override fun nextDoc(): Int {
        doc = NO_MORE_DOCS
        return doc
    }
    override fun advance(target: Int): Int = nextDoc()
    override fun cost(): Long = 0L
}

/**
 * Search strategy hint passed to [KnnCollectorManager.newCollector], matching Apache Lucene's
 * `org.apache.lucene.search.knn.KnnSearchStrategy`.
 */
public sealed class KnnSearchStrategy {
    /** Signals processing of the next candidate vector block during graph traversal. */
    public open fun nextVectorsBlock() {}

    /**
     * HNSW graph traversal strategy with configurable filtered-search percentage threshold,
     * matching Apache Lucene's `KnnSearchStrategy.Hnsw`.
     */
    public open class Hnsw(
        /** Percentage (`0..100`) below which filtered HNSW traversal uses exact pre-filtering. */
        public val filteredSearchThreshold: Int = DEFAULT_FILTERED_SEARCH_THRESHOLD,
    ) : KnnSearchStrategy() {
        init {
            require(filteredSearchThreshold in 0..100) {
                "filteredSearchThreshold must be >= 0 and <= 100 (got: $filteredSearchThreshold)"
            }
        }

        /** Returns `true` when [ratioPassingFilter] falls below [filteredSearchThreshold]. */
        public fun useFilteredSearch(ratioPassingFilter: Float): Boolean {
            require(ratioPassingFilter in 0f..1f) {
                "ratioPassingFilter must be in [0, 1] (got: $ratioPassingFilter)"
            }
            return ratioPassingFilter * 100f < filteredSearchThreshold
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other == null || this::class != other::class) return false
            return filteredSearchThreshold == (other as Hnsw).filteredSearchThreshold
        }

        override fun hashCode(): Int = filteredSearchThreshold

        /** Default [Hnsw] strategy with [DEFAULT_FILTERED_SEARCH_THRESHOLD] (`60`). */
        public companion object DEFAULT : Hnsw(DEFAULT_FILTERED_SEARCH_THRESHOLD)
    }

    /**
     * Search strategy seeding graph traversal with initial [entryPoints] before delegating to
     * [originalStrategy], matching Apache Lucene's `KnnSearchStrategy.Seeded`.
     */
    public class Seeded(
        entryPoints: DocIdSetIterator?,
        /** Number of entry-point documents exposed by [entryPoints]. */
        public val numberOfEntryPoints: Int,
        /** Underlying strategy used once seeding completes. */
        public val originalStrategy: KnnSearchStrategy,
    ) : KnnSearchStrategy() {
        init {
            require(numberOfEntryPoints >= 0) {
                "numberOfEntryPoints must be >= 0 (got: $numberOfEntryPoints)"
            }
            if (numberOfEntryPoints > 0) {
                requireNotNull(entryPoints) {
                    "entryPoints must not be null when numberOfEntryPoints > 0"
                }
            }
        }

        /** Iterator over seed entry points (empty when [entryPoints] was omitted). */
        public val entryPoints: DocIdSetIterator = entryPoints ?: EmptyKnnDocIdSetIterator

        override fun nextVectorsBlock() {
            originalStrategy.nextVectorsBlock()
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is Seeded) return false
            return numberOfEntryPoints == other.numberOfEntryPoints &&
                entryPoints == other.entryPoints &&
                originalStrategy == other.originalStrategy
        }

        override fun hashCode(): Int {
            var h = entryPoints.hashCode()
            h = 31 * h + numberOfEntryPoints
            h = 31 * h + originalStrategy.hashCode()
            return h
        }
    }

    /**
     * HNSW strategy delegating block-level patience checks to [HnswQueueSaturationCollector],
     * matching Apache Lucene's `KnnSearchStrategy.Patience`.
     */
    public class Patience(
        internal val collector: HnswQueueSaturationCollector,
        filteredSearchThreshold: Int = DEFAULT_FILTERED_SEARCH_THRESHOLD,
    ) : Hnsw(filteredSearchThreshold) {
        override fun nextVectorsBlock() {
            collector.nextCandidate()
        }

        override fun equals(other: Any?): Boolean =
            other is Patience &&
                filteredSearchThreshold == other.filteredSearchThreshold &&
                collector == other.collector

        override fun hashCode(): Int = 31 * filteredSearchThreshold + collector.hashCode()
    }

    public companion object {
        /** Default filtered search threshold percentage (`60`). */
        public const val DEFAULT_FILTERED_SEARCH_THRESHOLD: Int = 60
    }
}

/**
 * Collects k-nearest neighbor results during vector search and formats them as [TopDocs],
 * matching Apache Lucene's `org.apache.lucene.search.KnnCollector`.
 */
public interface KnnCollector {
    /** Returns `true` if collection terminated early before visiting all candidates. */
    public fun earlyTerminated(): Boolean

    /** Increments the visited vector count by [count] (must be `> 0`). */
    public fun incVisitedCount(count: Int)

    /** Returns the total number of vector nodes visited so far. */
    public fun visitedCount(): Long

    /** Returns the maximum number of vector nodes this collector is allowed to visit. */
    public fun visitLimit(): Long

    /** Returns the target number of nearest neighbors to collect. */
    public fun k(): Int

    /** Offers [docId] with [similarity]; returns `true` if accepted into the result set. */
    public fun collect(docId: Int, similarity: Float): Boolean

    /** Returns the minimum similarity needed to enter the collected top-k results. */
    public fun minCompetitiveSimilarity(): Float

    /** Drains the collected nearest neighbors into a descending-score [TopDocs]. */
    public fun topDocs(): TopDocs

    /** Returns the optional [KnnSearchStrategy] configured for this search, or `null`. */
    public fun getSearchStrategy(): KnnSearchStrategy?

    /**
     * Base decorator delegating all [KnnCollector] calls to [collector], matching Lucene's
     * `KnnCollector.Decorator`.
     */
    public abstract class Decorator(
        /** Wrapped delegate [KnnCollector]. */
        protected val collector: KnnCollector,
    ) : KnnCollector {
        override fun earlyTerminated(): Boolean = collector.earlyTerminated()

        override fun incVisitedCount(count: Int): Unit = collector.incVisitedCount(count)

        override fun visitedCount(): Long = collector.visitedCount()

        override fun visitLimit(): Long = collector.visitLimit()

        override fun k(): Int = collector.k()

        override fun collect(docId: Int, similarity: Float): Boolean = collector.collect(docId, similarity)

        override fun minCompetitiveSimilarity(): Float = collector.minCompetitiveSimilarity()

        override fun topDocs(): TopDocs = collector.topDocs()

        override fun getSearchStrategy(): KnnSearchStrategy? = collector.getSearchStrategy()
    }
}

/**
 * Base [KnnCollector] tracking visited vector counts against [visitLimit] and [k], matching
 * Apache Lucene's `org.apache.lucene.search.AbstractKnnCollector`.
 */
public abstract class AbstractKnnCollector(
    private val kValue: Int,
    private val visitLimitValue: Long,
    private val searchStrategy: KnnSearchStrategy? = null,
) : KnnCollector {
    init {
        require(kValue >= 1) { "k must be >= 1 (got: $kValue)" }
        require(visitLimitValue >= 0L) { "visitLimit must be >= 0 (got: $visitLimitValue)" }
    }

    private var visited: Long = 0L

    override fun earlyTerminated(): Boolean = visited >= visitLimitValue

    override fun incVisitedCount(count: Int) {
        require(count > 0) { "count must be > 0 (got: $count)" }
        visited += count
    }

    override fun visitedCount(): Long = visited

    override fun visitLimit(): Long = visitLimitValue

    override fun k(): Int = kValue

    override fun getSearchStrategy(): KnnSearchStrategy? = searchStrategy

    /** Returns the number of neighbor hits currently held by this collector. */
    public abstract fun numCollected(): Int
}

/**
 * Bounded top-k [KnnCollector] retaining the highest-similarity neighbors, matching Apache
 * Lucene's `org.apache.lucene.search.TopKnnCollector`.
 */
public open class TopKnnCollector(
    k: Int,
    visitLimit: Int,
    searchStrategy: KnnSearchStrategy? = null,
) : AbstractKnnCollector(k, visitLimit.toLong(), searchStrategy) {
    private val heap = ArrayList<ScoreDoc>()

    private fun worstIndex(): Int {
        var idx = 0
        for (i in 1 until heap.size) {
            val cur = heap[i]
            val worst = heap[idx]
            if (cur.score < worst.score || (cur.score == worst.score && cur.docId > worst.docId)) {
                idx = i
            }
        }
        return idx
    }

    override fun collect(docId: Int, similarity: Float): Boolean {
        val scoreD = similarity.toDouble()
        if (heap.size < k()) {
            heap.add(ScoreDoc(docId, scoreD.toFloat()))
            return true
        }
        val wi = worstIndex()
        val worst = heap[wi]
        if (scoreD.toFloat() > worst.score || (scoreD.toFloat() == worst.score && docId < worst.docId)) {
            heap[wi] = ScoreDoc(docId, scoreD.toFloat())
            return true
        }
        return false
    }

    override fun minCompetitiveSimilarity(): Float =
        if (heap.size >= k()) heap[worstIndex()].score.toFloat() else Float.NEGATIVE_INFINITY

    override fun topDocs(): TopDocs {
        val sorted = heap.sortedWith(compareByDescending<ScoreDoc> { it.score }.thenBy { it.docId })
        val relation = if (earlyTerminated()) TotalHitsRelation.GreaterThanOrEqualTo else TotalHitsRelation.EqualTo
        return TopDocs(
            totalHits = visitedCount().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            scoreDocs = sorted,
            totalHitsRelation = relation,
        )
    }

    override fun numCollected(): Int = heap.size

    override fun toString(): String = "TopKnnCollector[k=${k()}, size=${heap.size}]"
}

/**
 * Factory creating per-leaf [KnnCollector] instances, matching Apache Lucene's
 * `org.apache.lucene.search.knn.KnnCollectorManager`.
 */
public fun interface KnnCollectorManager {
    /** Creates a [KnnCollector] for [context] limited to [visitedLimit] nodes. */
    public fun newCollector(
        visitedLimit: Int,
        searchStrategy: KnnSearchStrategy?,
        context: LeafReaderContext,
    ): KnnCollector?

    /** Creates an optimistic [KnnCollector] sized for [k], or delegates to [newCollector] by default. */
    public fun newOptimisticCollector(
        visitedLimit: Int,
        searchStrategy: KnnSearchStrategy?,
        context: LeafReaderContext,
        k: Int,
    ): KnnCollector? = newCollector(visitedLimit, searchStrategy, context)

    /** Returns `true` if this manager supports [newOptimisticCollector] for global top-k coordination. */
    public fun isOptimistic(): Boolean = false
}

/**
 * [KnnCollectorManager] decorating collected [KnnCollector]s with a [QueryTimeout] check that
 * terminates early and marks returned [TopDocs] as partial when expired, matching Apache Lucene's
 * `org.apache.lucene.search.TimeLimitingKnnCollectorManager`.
 */
public class TimeLimitingKnnCollectorManager(
    private val delegate: KnnCollectorManager,
    /** Configured [QueryTimeout] checked during graph/exact neighbor search, or `null`. */
    public val queryTimeout: QueryTimeout?,
) : KnnCollectorManager {
    override fun newCollector(
        visitedLimit: Int,
        searchStrategy: KnnSearchStrategy?,
        context: LeafReaderContext,
    ): KnnCollector? {
        val collector = delegate.newCollector(visitedLimit, searchStrategy, context) ?: return null
        val timeout = queryTimeout ?: return collector
        return TimeLimitingKnnCollector(collector, timeout)
    }

    private class TimeLimitingKnnCollector(
        collector: KnnCollector,
        private val queryTimeout: QueryTimeout,
    ) : KnnCollector.Decorator(collector) {
        override fun earlyTerminated(): Boolean = queryTimeout.shouldExit() || super.earlyTerminated()

        override fun topDocs(): TopDocs {
            val docs = super.topDocs()
            val relation = if (queryTimeout.shouldExit()) {
                TotalHitsRelation.GreaterThanOrEqualTo
            } else {
                docs.totalHitsRelation
            }
            return docs.copy(totalHitsRelation = relation)
        }
    }
}

/**
 * Threshold-based [AbstractKnnCollector] accumulating all visited vectors whose similarity is at
 * least [resultSimilarity] using an adaptive exponentially decaying traversal buffer, matching
 * Apache Lucene's `org.apache.lucene.search.VectorSimilarityCollector`.
 */
public class VectorSimilarityCollector(
    private val resultSimilarity: Float,
    private val decay: Float,
    visitLimit: Long,
    searchStrategy: KnnSearchStrategy? = null,
) : AbstractKnnCollector(
    kValue = 1,
    visitLimitValue = visitLimit,
    searchStrategy = searchStrategy ?: KnnSearchStrategy.Hnsw(0),
) {
    init {
        require(!resultSimilarity.isNaN()) {
            "resultSimilarity must have a valid value; got $resultSimilarity"
        }
        require(!decay.isNaN() && decay in 0f..1f) {
            "decay must lie in range [0, 1]; got $decay"
        }
    }

    private val scoreDocList: ArrayList<ScoreDoc> = ArrayList()
    private var minCompetitiveSimilarity: Float = -Float.MAX_VALUE

    override fun collect(docId: Int, similarity: Float): Boolean {
        if (similarity >= resultSimilarity) {
            scoreDocList.add(ScoreDoc(docId, similarity))
        } else if (decay < 1f) {
            minCompetitiveSimilarity =
                (similarity + (minCompetitiveSimilarity.toDouble() - similarity) * decay).toFloat()
            return true
        }
        return false
    }

    override fun minCompetitiveSimilarity(): Float = minCompetitiveSimilarity

    override fun topDocs(): TopDocs {
        val relation = if (earlyTerminated()) {
            TotalHitsRelation.GreaterThanOrEqualTo
        } else {
            TotalHitsRelation.EqualTo
        }
        return TopDocs(
            totalHits = visitedCount().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            scoreDocs = scoreDocList.toList(),
            totalHitsRelation = relation,
        )
    }

    override fun numCollected(): Int = scoreDocList.size
}

/**
 * [KnnCollector.Decorator] monitoring nearest-neighbor queue saturation across consecutive HNSW
 * candidate visits and terminating early once saturation persists beyond [patience], matching
 * Apache Lucene's `org.apache.lucene.search.HnswQueueSaturationCollector`.
 */
public class HnswQueueSaturationCollector(
    delegate: KnnCollector,
    private val saturationThreshold: Double,
    private val patience: Int,
) : KnnCollector.Decorator(delegate) {
    private var patienceFinished: Boolean = false
    private var countSaturated: Int = 0
    private var previousQueueSize: Int = 0
    private var currentQueueSize: Int = 0

    override fun earlyTerminated(): Boolean = collector.earlyTerminated() || patienceFinished

    override fun collect(docId: Int, similarity: Float): Boolean {
        val collected = collector.collect(docId, similarity)
        if (collected) {
            currentQueueSize++
        }
        return collected
    }

    override fun topDocs(): TopDocs {
        val docs = collector.topDocs()
        return if (patienceFinished && !collector.earlyTerminated()) {
            docs.copy(totalHitsRelation = TotalHitsRelation.EqualTo)
        } else {
            docs
        }
    }

    /** Records completion of one candidate visit and checks queue saturation against [patience]. */
    public fun nextCandidate() {
        val queueSaturation = minOf(currentQueueSize, previousQueueSize).toDouble() / currentQueueSize
        previousQueueSize = currentQueueSize
        if (queueSaturation >= saturationThreshold) {
            countSaturated++
        } else {
            countSaturated = 0
        }
        if (countSaturated > patience) {
            patienceFinished = true
        }
    }

    override fun getSearchStrategy(): KnnSearchStrategy? {
        return when (val delegateStrategy = collector.getSearchStrategy()) {
            is KnnSearchStrategy.Hnsw ->
                KnnSearchStrategy.Patience(this, delegateStrategy.filteredSearchThreshold)
            is KnnSearchStrategy.Seeded -> {
                val orig = delegateStrategy.originalStrategy
                if (orig is KnnSearchStrategy.Hnsw) {
                    KnnSearchStrategy.Seeded(
                        delegateStrategy.entryPoints,
                        delegateStrategy.numberOfEntryPoints,
                        KnnSearchStrategy.Patience(this, orig.filteredSearchThreshold),
                    )
                } else {
                    delegateStrategy
                }
            }
            else -> delegateStrategy
        }
    }
}

/**
 * Parent-diversified [AbstractKnnCollector] retaining only the highest-scoring child vector per
 * parent block identified by [parentBitSet] up to [k] parents, matching Apache Lucene's
 * `org.apache.lucene.search.join.DiversifyingNearestChildrenKnnCollector`.
 */
public class DiversifyingNearestChildrenKnnCollector(
    k: Int,
    visitLimit: Int,
    searchStrategy: KnnSearchStrategy? = null,
    private val parentBitSet: FixedBitSet,
) : AbstractKnnCollector(k, visitLimit.toLong(), searchStrategy) {
    /** Convenience constructor omitting [searchStrategy]. */
    public constructor(
        k: Int,
        visitLimit: Int,
        parentBitSet: FixedBitSet,
    ) : this(k, visitLimit, null, parentBitSet)

    private val byParent = HashMap<Int, ScoreDoc>()

    private fun worstEntry(): Map.Entry<Int, ScoreDoc> =
        byParent.entries.minWith { a, b ->
            val cmp = a.value.score.compareTo(b.value.score)
            if (cmp != 0) cmp else b.value.docId.compareTo(a.value.docId)
        }

    override fun collect(docId: Int, similarity: Float): Boolean {
        require(!parentBitSet.get(docId)) { "Child document $docId cannot be marked as a parent" }
        val scoreD = similarity.toDouble()
        if (byParent.size >= k()) {
            val worst = worstEntry().value
            if (scoreD.toFloat() < worst.score || (scoreD.toFloat() == worst.score && docId > worst.docId)) {
                return false
            }
        }
        val parentNode = parentBitSet.nextSetBit(docId)
        require(parentNode >= 0) { "No parent document found at or after child document $docId" }
        val existing = byParent[parentNode]
        if (existing != null) {
            if (existing.score.toFloat() < similarity) {
                byParent[parentNode] = ScoreDoc(docId, scoreD.toFloat())
                return true
            }
            return false
        }
        if (byParent.size >= k()) {
            byParent.remove(worstEntry().key)
        }
        byParent[parentNode] = ScoreDoc(docId, scoreD.toFloat())
        return true
    }

    override fun minCompetitiveSimilarity(): Float =
        if (byParent.size >= k()) worstEntry().value.score.toFloat() else Float.NEGATIVE_INFINITY

    override fun topDocs(): TopDocs {
        val sorted = byParent.values.sortedWith(
            compareByDescending<ScoreDoc> { it.score }.thenBy { it.docId },
        )
        val relation = if (earlyTerminated()) {
            TotalHitsRelation.GreaterThanOrEqualTo
        } else {
            TotalHitsRelation.EqualTo
        }
        return TopDocs(
            totalHits = visitedCount().coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
            scoreDocs = sorted,
            totalHitsRelation = relation,
        )
    }

    override fun numCollected(): Int = byParent.size

    override fun toString(): String = "ToParentJoinKnnCollector[k=${k()}, size=${byParent.size}]"
}

/**
 * [KnnCollectorManager] creating per-leaf [DiversifyingNearestChildrenKnnCollector] instances backed
 * by [parentsFilter], matching Apache Lucene's `DiversifyingNearestChildrenKnnCollectorManager`.
 */
public class DiversifyingNearestChildrenKnnCollectorManager(
    private val k: Int,
    private val parentsFilter: BitSetProducer,
    @Suppress("UNUSED_PARAMETER") indexSearcher: IndexSearcher? = null,
) : KnnCollectorManager {
    override fun newCollector(
        visitedLimit: Int,
        searchStrategy: KnnSearchStrategy?,
        context: LeafReaderContext,
    ): KnnCollector? {
        val parentBitSet = parentsFilter.getBitSet(context) ?: return null
        return DiversifyingNearestChildrenKnnCollector(k, visitedLimit, searchStrategy, parentBitSet)
    }

    override fun newOptimisticCollector(
        visitedLimit: Int,
        searchStrategy: KnnSearchStrategy?,
        context: LeafReaderContext,
        k: Int,
    ): KnnCollector? {
        val parentBitSet = parentsFilter.getBitSet(context) ?: return null
        return DiversifyingNearestChildrenKnnCollector(k, visitedLimit, searchStrategy, parentBitSet)
    }

    override fun isOptimistic(): Boolean = true
}

/**
 * Bounded min-heap tracking the highest [maxSize] float similarity scores across concurrent or
 * sequential leaf collectors, matching Apache Lucene's `org.apache.lucene.util.hnsw.BlockingFloatHeap`.
 */
public class BlockingFloatHeap(
    private val maxSize: Int,
) {
    init {
        require(maxSize >= 1) { "maxSize must be >= 1, got $maxSize" }
    }

    private val heap: FloatArray = FloatArray(maxSize + 1)
    private var size: Int = 0

    /** Offers a single [value] and returns the current heap minimum (`heap[1]`). */
    public fun offer(value: Float): Float {
        if (size < maxSize) {
            push(value)
            return heap[1]
        }
        if (value > heap[1]) {
            heap[1] = value
            downHeap()
        }
        return heap[1]
    }

    /** Bulk-offers [len] elements from [values] and returns the updated minimum threshold. */
    public fun offer(values: FloatArray, len: Int): Float {
        for (i in 0 until len) {
            if (size < maxSize) {
                push(values[i])
            } else if (values[i] > heap[1]) {
                heap[1] = values[i]
                downHeap()
            }
        }
        return if (size > 0) heap[1] else Float.NEGATIVE_INFINITY
    }

    /** Removes and returns the minimum retained score, throwing if empty. */
    public fun poll(): Float {
        check(size > 0) { "BlockingFloatHeap is empty" }
        val result = heap[1]
        if (size > 1) {
            heap[1] = heap[size]
            size--
            downHeap()
        } else {
            size--
        }
        return result
    }

    /** Returns the minimum retained score without removing it (`-Infinity` when empty). */
    public fun peek(): Float = if (size == 0) Float.NEGATIVE_INFINITY else heap[1]

    /** Returns the current number of stored scores. */
    public fun size(): Int = size

    /** Returns the configured maximum capacity [maxSize]. */
    public fun maxSize(): Int = maxSize

    private fun push(element: Float) {
        size++
        heap[size] = element
        upHeap(size)
    }

    private fun upHeap(origPos: Int) {
        var i = origPos
        val node = heap[i]
        var j = i ushr 1
        while (j > 0 && node < heap[j]) {
            heap[i] = heap[j]
            i = j
            j = j ushr 1
        }
        heap[i] = node
    }

    private fun downHeap() {
        var i = 1
        val node = heap[1]
        var j = i shl 1
        var k = j + 1
        if (k <= size && heap[k] < heap[j]) {
            j = k
        }
        while (j <= size && heap[j] < node) {
            heap[i] = heap[j]
            i = j
            j = i shl 1
            k = j + 1
            if (k <= size && heap[k] < heap[j]) {
                j = k
            }
        }
        heap[i] = node
    }
}

/**
 * Multi-segment [KnnCollector.Decorator] coordinating global top-k similarity thresholds via a
 * shared [BlockingFloatHeap], matching Apache Lucene's
 * `org.apache.lucene.search.knn.MultiLeafKnnCollector`.
 */
public class MultiLeafKnnCollector(
    private val k: Int,
    private var cachedGlobalMin: Float,
    private val interval: Int,
    private val globalSimilarityQueue: BlockingFloatHeap,
    private val subCollector: AbstractKnnCollector,
) : KnnCollector.Decorator(subCollector) {
    private val updatesQueue = FloatArray(interval)
    private var updatesScratchSize: Int = 0
    private var greedyUpdateCount: Long = 0L

    /** Creates a [MultiLeafKnnCollector] with default batch synchronization interval `0xFF`. */
    public constructor(
        k: Int,
        globalSimilarityQueue: BlockingFloatHeap,
        inCollector: AbstractKnnCollector,
    ) : this(k, Float.NEGATIVE_INFINITY, DEFAULT_INTERVAL, globalSimilarityQueue, inCollector)

    init {
        require(interval >= 1) { "interval must be >= 1, got $interval" }
    }

    override fun collect(docId: Int, similarity: Float): Boolean {
        val localAccepted = subCollector.collect(docId, similarity)
        if (localAccepted) {
            updatesQueue[updatesScratchSize++] = similarity
            greedyUpdateCount++
            if (updatesScratchSize == interval || greedyUpdateCount >= k) {
                cachedGlobalMin = globalSimilarityQueue.offer(updatesQueue, updatesScratchSize)
                updatesScratchSize = 0
            }
        }
        return localAccepted
    }

    override fun minCompetitiveSimilarity(): Float =
        if (globalSimilarityQueue.size() >= k) {
            maxOf(subCollector.minCompetitiveSimilarity(), cachedGlobalMin)
        } else {
            subCollector.minCompetitiveSimilarity()
        }

    override fun toString(): String = "MultiLeafKnnCollector[k=$k, globalMin=$cachedGlobalMin, sub=$subCollector]"

    private companion object {
        private const val DEFAULT_INTERVAL: Int = 0xFF
    }
}

/**
 * Default [KnnCollectorManager] coordinating global top-k pruning across segments when searching a
 * multi-leaf [IndexReader], matching Apache Lucene's
 * `org.apache.lucene.search.knn.TopKnnCollectorManager`.
 */
public open class TopKnnCollectorManager(
    private val k: Int,
    indexSearcher: IndexSearcher,
) : KnnCollectorManager {
    private val globalScoreQueue: BlockingFloatHeap? =
        if (indexSearcher.reader.leaves().size > 1) BlockingFloatHeap(k) else null

    override fun newCollector(
        visitedLimit: Int,
        searchStrategy: KnnSearchStrategy?,
        context: LeafReaderContext,
    ): KnnCollector {
        val sub = TopKnnCollector(k, visitedLimit, searchStrategy)
        val queue = globalScoreQueue
        return if (queue != null) {
            MultiLeafKnnCollector(k, queue, sub)
        } else {
            sub
        }
    }

    override fun newOptimisticCollector(
        visitedLimit: Int,
        searchStrategy: KnnSearchStrategy?,
        context: LeafReaderContext,
        k: Int,
    ): KnnCollector = TopKnnCollector(k, visitedLimit, searchStrategy)

    override fun isOptimistic(): Boolean = globalScoreQueue != null
}
