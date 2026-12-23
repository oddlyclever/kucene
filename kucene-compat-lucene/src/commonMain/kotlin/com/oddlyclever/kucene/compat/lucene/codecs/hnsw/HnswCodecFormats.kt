package com.oddlyclever.kucene.compat.lucene.codecs.hnsw

import com.oddlyclever.kucene.compat.lucene.HnswGraphData
import com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsWriter
import com.oddlyclever.kucene.compat.lucene.f32
import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.IORunnable
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocsWithFieldSet
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.KnnVectorValues
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.sqrt

/**
 * Similarity scoring strategy for flat stored kNN vectors, matching Apache Lucene's
 * `org.apache.lucene.codecs.hnsw.FlatVectorsScorer`.
 */
public interface FlatVectorsScorer {
    /** Scorer computing similarity against a fixed target query vector for any ordinal. */
    public interface Scorer {
        /** Computes the normalized score in `[0, 1]` (or similarity score) against ordinal [node]. */
        public fun score(node: Int): Float

        /** Returns the maximum possible score bound, or `1.0f` if unknown. */
        public fun maxOrd(): Int
    }

    /** Factory producing [Scorer] instances tied to two vector ordinals or a target query vector. */
    public interface ScorerSupplier {
        /** Returns a [Scorer] centered on the stored vector at ordinal [ord]. */
        public fun scorer(ord: Int): Scorer

        /** Returns an independent copy safe for concurrent scoring. */
        public fun copy(): ScorerSupplier
    }

    /** Returns a [ScorerSupplier] for pairwise ordinal scoring over [vectors]. */
    public fun getRandomVectorScorerSupplier(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
    ): ScorerSupplier

    /** Returns a query [Scorer] over float [vectors] against float [target]. */
    public fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: FloatArray,
    ): Scorer

    /** Returns a query [Scorer] over byte [vectors] against byte [target]. */
    public fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: ByteArray,
    ): Scorer

    public companion object {
        /** Verifies that [queryLength] equals [fieldDimensions]. */
        public fun checkDimensions(queryLength: Int, fieldDimensions: Int) {
            if (queryLength != fieldDimensions) {
                throw IllegalArgumentException(
                    "vector query dimension: $queryLength differs from field dimension: $fieldDimensions",
                )
            }
        }
    }
}

/**
 * Default brute-force vector scorer supporting float and byte vectors across all Lucene
 * similarities, matching Apache Lucene's `org.apache.lucene.codecs.hnsw.DefaultFlatVectorScorer`.
 */
public open class DefaultFlatVectorScorer : FlatVectorsScorer {
    override fun getRandomVectorScorerSupplier(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
    ): FlatVectorsScorer.ScorerSupplier = object : FlatVectorsScorer.ScorerSupplier {
        override fun scorer(ord: Int): FlatVectorsScorer.Scorer = when (vectors) {
            is FloatVectorValues ->
                getRandomVectorScorer(similarityFunction, vectors, vectors.vectorValue(ord))
            is ByteVectorValues ->
                getRandomVectorScorer(similarityFunction, vectors, vectors.vectorValue(ord))
            else -> throw IllegalArgumentException("Unsupported vector values: ${vectors::class.simpleName}")
        }

        override fun copy(): FlatVectorsScorer.ScorerSupplier = this
    }

    override fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: FloatArray,
    ): FlatVectorsScorer.Scorer {
        FlatVectorsScorer.checkDimensions(target.size, vectors.dimension())
        val fv = vectors as? FloatVectorValues
            ?: throw IllegalArgumentException("Expected FloatVectorValues, got ${vectors::class.simpleName}")
        return object : FlatVectorsScorer.Scorer {
            override fun score(node: Int): Float =
                scoreFloats(similarityFunction, target, fv.vectorValue(node))

            override fun maxOrd(): Int = fv.size()
        }
    }

    override fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: ByteArray,
    ): FlatVectorsScorer.Scorer {
        FlatVectorsScorer.checkDimensions(target.size, vectors.dimension())
        val bv = vectors as? ByteVectorValues
            ?: throw IllegalArgumentException("Expected ByteVectorValues, got ${vectors::class.simpleName}")
        return object : FlatVectorsScorer.Scorer {
            override fun score(node: Int): Float =
                scoreBytes(similarityFunction, target, bv.vectorValue(node))

            override fun maxOrd(): Int = bv.size()
        }
    }

    override fun toString(): String = "DefaultFlatVectorScorer()"

    public companion object {
        /** Singleton instance matching Lucene's `DefaultFlatVectorScorer.INSTANCE`. */
        public val INSTANCE: DefaultFlatVectorScorer = DefaultFlatVectorScorer()

        internal fun scoreFloats(kind: VectorSimilarityKind, a: FloatArray, b: FloatArray): Float =
            when (kind) {
                VectorSimilarityKind.EUCLIDEAN -> {
                    var sum = 0f
                    for (i in a.indices) {
                        val d = f32(a[i] - b[i])
                        sum = f32(sum + f32(d * d))
                    }
                    f32(1f / f32(1f + sum))
                }
                VectorSimilarityKind.DOT_PRODUCT -> {
                    var dot = 0f
                    for (i in a.indices) {
                        dot = f32(dot + f32(a[i] * b[i]))
                    }
                    maxOf(0f, f32((1f + dot) * 0.5f))
                }
                VectorSimilarityKind.COSINE -> {
                    var dot = 0f
                    var na = 0f
                    var nb = 0f
                    for (i in a.indices) {
                        dot = f32(dot + f32(a[i] * b[i]))
                        na = f32(na + f32(a[i] * a[i]))
                        nb = f32(nb + f32(b[i] * b[i]))
                    }
                    val denom = f32(sqrt(f32(na * nb).toDouble()))
                    val cos = if (denom == 0f) 0f else f32(dot / denom)
                    maxOf(0f, f32((1f + cos) * 0.5f))
                }
                VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> {
                    var dot = 0f
                    for (i in a.indices) {
                        dot = f32(dot + f32(a[i] * b[i]))
                    }
                    if (dot < 0f) f32(1f / f32(1f - dot)) else f32(dot + 1f)
                }
            }

        internal fun scoreBytes(kind: VectorSimilarityKind, a: ByteArray, b: ByteArray): Float =
            when (kind) {
                VectorSimilarityKind.EUCLIDEAN -> {
                    var sum = 0L
                    for (i in a.indices) {
                        val d = a[i].toInt() - b[i].toInt()
                        sum += d * d
                    }
                    1f / (1f + sum.toFloat())
                }
                VectorSimilarityKind.DOT_PRODUCT -> {
                    var dot = 0L
                    for (i in a.indices) {
                        dot += a[i].toInt() * b[i].toInt()
                    }
                    0.5f + dot.toFloat() / (a.size * (1 shl 15)).toFloat()
                }
                VectorSimilarityKind.COSINE -> {
                    var dot = 0.0
                    var na = 0.0
                    var nb = 0.0
                    for (i in a.indices) {
                        val av = a[i].toDouble()
                        val bv = b[i].toDouble()
                        dot += av * bv
                        na += av * av
                        nb += bv * bv
                    }
                    val denom = sqrt(na * nb)
                    val cos = if (denom == 0.0) 0f else (dot / denom).toFloat()
                    maxOf(0f, (1f + cos) * 0.5f)
                }
                VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> {
                    var dot = 0f
                    for (i in a.indices) {
                        dot += (a[i].toInt() * b[i].toInt()).toFloat()
                    }
                    if (dot < 0f) 1f / (1f - dot) else dot + 1f
                }
            }
    }
}

/**
 * Forwarding [FlatVectorsScorer] wrapper preserving prefetch semantics, matching Apache Lucene's
 * `org.apache.lucene.codecs.hnsw.PrefetchableFlatVectorScorer`.
 */
public open class PrefetchableFlatVectorScorer(
    private val delegate: FlatVectorsScorer,
) : FlatVectorsScorer {
    override fun getRandomVectorScorerSupplier(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
    ): FlatVectorsScorer.ScorerSupplier =
        delegate.getRandomVectorScorerSupplier(similarityFunction, vectors)

    override fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: FloatArray,
    ): FlatVectorsScorer.Scorer =
        delegate.getRandomVectorScorer(similarityFunction, vectors, target)

    override fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: ByteArray,
    ): FlatVectorsScorer.Scorer =
        delegate.getRandomVectorScorer(similarityFunction, vectors, target)

    override fun toString(): String = "PrefetchableFlatVectorScorer($delegate)"
}

/**
 * Scalar-quantized wrapper delegating to an underlying [FlatVectorsScorer], matching Apache
 * Lucene's `org.apache.lucene.codecs.hnsw.ScalarQuantizedVectorScorer` (`ScorerSupplier` serves as
 * Kucene's `ScalarQuantizedRandomVectorScorerSupplier` counterpart).
 */
public open class ScalarQuantizedVectorScorer(
    protected val flatVectorsScorer: FlatVectorsScorer,
) : FlatVectorsScorer {
    override fun getRandomVectorScorerSupplier(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
    ): FlatVectorsScorer.ScorerSupplier =
        flatVectorsScorer.getRandomVectorScorerSupplier(similarityFunction, vectors)

    override fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: FloatArray,
    ): FlatVectorsScorer.Scorer =
        flatVectorsScorer.getRandomVectorScorer(similarityFunction, vectors, target)

    override fun getRandomVectorScorer(
        similarityFunction: VectorSimilarityKind,
        vectors: KnnVectorValues,
        target: ByteArray,
    ): FlatVectorsScorer.Scorer =
        flatVectorsScorer.getRandomVectorScorer(similarityFunction, vectors, target)

    override fun toString(): String = "ScalarQuantizedVectorScorer(flat=$flatVectorsScorer)"

    public companion object {
        /** Quantizes float [query] linearly into signed byte [quantizedQuery] over `[min, max]`. */
        public fun quantizeQuery(
            query: FloatArray,
            quantizedQuery: ByteArray,
            @Suppress("UNUSED_PARAMETER") similarityFunction: VectorSimilarityKind,
            minQuantile: Float,
            maxQuantile: Float,
            bits: Int = 7,
        ): Float {
            require(query.size == quantizedQuery.size) {
                "query length ${query.size} != quantizedQuery length ${quantizedQuery.size}"
            }
            val levels = (1 shl bits) - 1
            val scale = if (maxQuantile == minQuantile) 0f else levels.toFloat() / (maxQuantile - minQuantile)
            var sum = 0f
            for (i in query.indices) {
                val clamped = minOf(maxQuantile, maxOf(minQuantile, query[i]))
                val q = ((clamped - minQuantile) * scale + 0.5f).toInt().coerceIn(0, 127)
                quantizedQuery[i] = q.toByte()
                sum += q.toFloat()
            }
            return sum
        }
    }
}

/**
 * Factory selecting default [FlatVectorsScorer] implementations, matching Apache Lucene's
 * `org.apache.lucene.codecs.hnsw.FlatVectorScorerUtil`.
 */
public object FlatVectorScorerUtil {
    /** Returns the default Lucene 9.9 flat vector scorer. */
    public fun getLucene99FlatVectorsScorer(): FlatVectorsScorer =
        PrefetchableFlatVectorScorer(DefaultFlatVectorScorer.INSTANCE)

    /** Returns the default Lucene 9.9 scalar-quantized vector scorer. */
    public fun getLucene99ScalarQuantizedVectorsScorer(): FlatVectorsScorer =
        ScalarQuantizedVectorScorer(getLucene99FlatVectorsScorer())
}

/**
 * Per-field buffered writer used by [FlatVectorsFormat], matching Apache Lucene's
 * `org.apache.lucene.codecs.hnsw.FlatFieldVectorsWriter`.
 */
public abstract class FlatFieldVectorsWriter<T> protected constructor() : KnnFieldVectorsWriter<T>() {
    /** Returns all vectors buffered so far in insertion ordinal order. */
    public abstract fun getVectors(): List<T>

    /** Returns the [DocsWithFieldSet] tracking which doc IDs received a vector. */
    public abstract fun getDocsWithFieldSet(): DocsWithFieldSet

    /** Finalizes field buffering before flushing to disk. */
    public abstract fun finish()

    /** Returns `true` once [finish] has been called. */
    public abstract fun isFinished(): Boolean

    /** Exposes the buffered vectors as a [KnnVectorValues] view for [vectorEncoding] and [dim]. */
    public open fun asKnnVectorValues(vectorEncoding: VectorEncoding, dim: Int): KnnVectorValues {
        val docs = getDocsWithFieldSet()
        val vecs = getVectors()
        val docIds = ArrayList<Int>(vecs.size).apply {
            val it = docs.iterator()
            while (true) {
                val d = it.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                add(d)
            }
        }
        return when (vectorEncoding) {
            VectorEncoding.FLOAT32, VectorEncoding.FLOAT16 -> object : FloatVectorValues() {
                override fun dimension(): Int = dim
                override fun size(): Int = vecs.size
                override fun vectorValue(ord: Int): FloatArray = vecs[ord] as FloatArray
                override fun ordToDoc(ord: Int): Int = docIds[ord]
                override fun iterator(): DocIndexIterator = KnnVectorValues.fromDISI(docs.iterator())
            }
            VectorEncoding.BYTE -> object : ByteVectorValues() {
                override fun dimension(): Int = dim
                override fun size(): Int = vecs.size
                override fun vectorValue(ord: Int): ByteArray = vecs[ord] as ByteArray
                override fun ordToDoc(ord: Int): Int = docIds[ord]
                override fun iterator(): DocIndexIterator = KnnVectorValues.fromDISI(docs.iterator())
            }
        }
    }
}

/**
 * Codec format contract for flat (un-graphed) dense vector storage, matching Apache Lucene's
 * `org.apache.lucene.codecs.hnsw.FlatVectorsFormat`.
 */
public abstract class FlatVectorsFormat protected constructor(
    name: String,
) : KnnVectorsFormat(name) {
    abstract override fun fieldsWriter(state: SegmentWriteState): FlatVectorsWriter

    abstract override fun fieldsReader(state: SegmentReadState): FlatVectorsReader

    override fun getMaxDimensions(fieldName: String): Int = DEFAULT_MAX_DIMENSIONS
}

/**
 * Reader over flat stored vectors with pluggable [FlatVectorsScorer] selection, matching Apache
 * Lucene's `org.apache.lucene.codecs.hnsw.FlatVectorsReader`.
 */
public abstract class FlatVectorsReader protected constructor() : KnnVectorsReader(), Accountable {
    /** Returns the [FlatVectorsScorer] bound to vector [field]. */
    public abstract fun getFlatVectorScorer(field: String): FlatVectorsScorer

    /** Returns a query [FlatVectorsScorer.Scorer] against float [target] for [field]. */
    public abstract fun getRandomVectorScorer(field: String, target: FloatArray): FlatVectorsScorer.Scorer

    /** Returns a query [FlatVectorsScorer.Scorer] against byte [target] for [field]. */
    public abstract fun getRandomVectorScorer(field: String, target: ByteArray): FlatVectorsScorer.Scorer

    override fun search(
        field: String,
        target: FloatArray,
        acceptDocs: Bits?,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        val values = getFloatVectorValues(field) ?: return
        val scorer = getRandomVectorScorer(field, target)
        for (ord in 0 until values.size()) {
            val doc = values.ordToDoc(ord)
            if (acceptDocs != null && !acceptDocs.get(doc)) continue
            if (!collect(doc, scorer.score(ord))) break
        }
    }

    override fun search(
        field: String,
        target: ByteArray,
        acceptDocs: Bits?,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        val values = getByteVectorValues(field) ?: return
        val scorer = getRandomVectorScorer(field, target)
        for (ord in 0 until values.size()) {
            val doc = values.ordToDoc(ord)
            if (acceptDocs != null && !acceptDocs.get(doc)) continue
            if (!collect(doc, scorer.score(ord))) break
        }
    }

    override fun getMergeInstance(): FlatVectorsReader = this
}

/**
 * Writer persisting flat vector fields for segment flushes and merges, matching Apache Lucene's
 * `org.apache.lucene.codecs.hnsw.FlatVectorsWriter`.
 */
public abstract class FlatVectorsWriter protected constructor() : KnnVectorsWriter() {
    /** Metadata returned when merging flat vectors for concurrent HNSW graph construction. */
    public class MergeScorerData(
        /** Optional vector scorer supplier over the merged vectors, or `null` if unavailable. */
        public val scorerSupplier: FlatVectorsScorer.ScorerSupplier? = null,
        /** Docs set covering merged ordinals. */
        public val docsWithField: DocsWithFieldSet = DocsWithFieldSet(),
    )

    /** Returns the [FlatVectorsScorer] configured for this writer. */
    public abstract fun getFlatVectorScorer(): FlatVectorsScorer

    abstract override fun addField(fieldInfo: FieldInfo): FlatFieldVectorsWriter<*>

    /** Merges a single flat vector [fieldInfo] using [mergeState]. */
    public abstract fun mergeOneFlatVectorField(fieldInfo: FieldInfo, mergeState: MergeState)

    /** Merges a single flat vector [fieldInfo] and returns [MergeScorerData] for downstream graph builders. */
    public open fun mergeOneFlatVectorFieldForMergeScorer(
        fieldInfo: FieldInfo,
        mergeState: MergeState,
        @Suppress("UNUSED_PARAMETER") filteredDocs: ((Int) -> Boolean)? = null,
    ): MergeScorerData {
        mergeOneFlatVectorField(fieldInfo, mergeState)
        return MergeScorerData()
    }

    /** Schedules a runnable merge task for [fieldInfo]. */
    public open fun mergeOneFieldTask(fieldInfo: FieldInfo, mergeState: MergeState): IORunnable =
        IORunnable { mergeOneFlatVectorField(fieldInfo, mergeState) }

    override fun ramBytesUsed(): Long = RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong()
}

/**
 * Exposes decoded HNSW graph neighborhood structure per vector field, matching Apache Lucene's
 * `org.apache.lucene.codecs.hnsw.HnswGraphProvider`.
 */
public interface HnswGraphProvider {
    /** Returns the [HnswGraphData] for [field], or `null` if absent. */
    public fun getGraph(field: String): HnswGraphData?
}
