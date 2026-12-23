package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.Float16
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Per-document double-valued cursor over one leaf segment, matching Apache Lucene's
 * `org.apache.lucene.search.DoubleValues`.
 */
public abstract class DoubleValues {
    /** Returns the double value for the current document positioned by [advanceExact]. */
    public abstract fun doubleValue(): Double

    /**
     * Advances to [doc], returning `true` if the document has a value (`doubleValue()` is valid).
     * Must be called with non-decreasing document IDs within a segment.
     */
    public abstract fun advanceExact(doc: Int): Boolean

    public companion object {
        /**
         * [values], reporting [missingValue] for documents it has no value for, like Lucene's
         * `DoubleValues.withDefault`.
         */
        public fun withDefault(values: DoubleValues, missingValue: Double): DoubleValues = object : DoubleValues() {
            private var hasValue = false

            override fun doubleValue(): Double = if (hasValue) values.doubleValue() else missingValue

            override fun advanceExact(doc: Int): Boolean {
                hasValue = values.advanceExact(doc)
                return true
            }
        }

        /** Empty [DoubleValues] instance with no values for any document. */
        public val EMPTY: DoubleValues = object : DoubleValues() {
            override fun doubleValue(): Double {
                throw UnsupportedOperationException("DoubleValues.EMPTY has no values")
            }

            override fun advanceExact(doc: Int): Boolean = false
        }
    }
}

/**
 * [DoubleValuesSource] computing similarity between [queryVector] and indexed float vectors in
 * [fieldName] using the field's configured `VectorSimilarityKind`, matching Apache Lucene's
 * `FloatVectorSimilarityValuesSource`.
 */
public class FloatVectorSimilarityValuesSource(
    queryVector: FloatArray,
    /** Indexed float vector field name. */
    public val fieldName: String,
) : DoubleValuesSource() {
    /** Copy of the target query vector. */
    public val queryVector: FloatArray = queryVector.copyOf()

    init {
        require(this.queryVector.isNotEmpty()) { "queryVector must not be empty" }
    }

    /** Returns a [DoubleValues] cursor for [ctx] using the field's similarity metric. */
    public fun getValues(ctx: LeafReaderContext): DoubleValues =
        floatVectorSimilarityCursor(ctx, fieldName, queryVector, null)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is FloatVectorSimilarityValuesSource &&
                fieldName == other.fieldName &&
                queryVector.contentEquals(other.queryVector)
            )

    override fun hashCode(): Int = 31 * fieldName.hashCode() + queryVector.contentHashCode()

    override fun toString(): String =
        "FloatVectorSimilarityValuesSource(fieldName=$fieldName queryVector=${queryVector.contentToString()})"
}

private fun floatVectorSimilarityCursor(
    ctx: LeafReaderContext,
    fieldName: String,
    queryVector: FloatArray,
    similarityOverride: VectorSimilarityKind?,
): DoubleValues {
    val vv = ctx.reader.floatVectorValues(fieldName) ?: return DoubleValues.EMPTY
    val similarity = similarityOverride
        ?: ctx.reader.fieldInfos.fieldInfo(fieldName)?.vectorSimilarity
        ?: VectorSimilarityKind.EUCLIDEAN
    val docToOrd = HashMap<Int, Int>(vv.size() * 2)
    for (ord in 0 until vv.size()) {
        docToOrd[vv.ordToDoc(ord)] = ord
    }
    return object : DoubleValues() {
        private var lastDoc = -1
        private var currentOrd = -1

        override fun advanceExact(doc: Int): Boolean {
            if (doc < lastDoc) return false
            lastDoc = doc
            val ord = docToOrd[doc] ?: run {
                currentOrd = -1
                return false
            }
            currentOrd = ord
            return true
        }

        override fun doubleValue(): Double {
            check(currentOrd >= 0) { "advanceExact must return true before calling doubleValue()" }
            val vec = vv.vectorValue(currentOrd)
            require(vec.size == queryVector.size) {
                "Vectors must have the same length (${queryVector.size} vs ${vec.size})"
            }
            return VectorScores.score(similarity, queryVector, vec).toDouble()
        }
    }
}

/**
 * [DoubleValuesSource] computing full-precision similarity between [queryVector] and indexed float
 * vectors in [fieldName], using either an explicit [vectorSimilarityFunction] or the field's
 * configured `VectorSimilarityKind`, matching Apache Lucene's
 * `FullPrecisionFloatVectorSimilarityValuesSource`.
 */
public class FullPrecisionFloatVectorSimilarityValuesSource(
    queryVector: FloatArray,
    /** Indexed float vector field name. */
    public val fieldName: String,
    /** Optional similarity override; when `null`, uses the field's configured similarity. */
    public val vectorSimilarityFunction: VectorSimilarityKind? = null,
) : DoubleValuesSource() {
    /** Copy of the target query vector. */
    public val queryVector: FloatArray = queryVector.copyOf()

    init {
        require(this.queryVector.isNotEmpty()) { "queryVector must not be empty" }
    }

    /** Returns a full-precision [DoubleValues] similarity cursor for segment [ctx]. */
    public fun getSimilarityScores(ctx: LeafReaderContext): DoubleValues =
        floatVectorSimilarityCursor(ctx, fieldName, queryVector, vectorSimilarityFunction)

    /** Returns a full-precision [DoubleValues] similarity cursor for segment [ctx]. */
    public fun getValues(ctx: LeafReaderContext): DoubleValues = getSimilarityScores(ctx)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is FullPrecisionFloatVectorSimilarityValuesSource &&
                fieldName == other.fieldName &&
                vectorSimilarityFunction == other.vectorSimilarityFunction &&
                queryVector.contentEquals(other.queryVector)
            )

    override fun hashCode(): Int {
        var result = fieldName.hashCode()
        result = 31 * result + queryVector.contentHashCode()
        result = 31 * result + (vectorSimilarityFunction?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "FullPrecisionFloatVectorSimilarityValuesSource(fieldName=$fieldName vectorSimilarityFunction=$vectorSimilarityFunction queryVector=${queryVector.contentToString()})"
}

/**
 * [DoubleValuesSource] computing similarity between [queryVector] and indexed byte vectors in
 * [fieldName] using the field's configured `VectorSimilarityKind`, matching Apache Lucene's
 * `ByteVectorSimilarityValuesSource`.
 */
public class ByteVectorSimilarityValuesSource(
    queryVector: ByteArray,
    /** Indexed byte vector field name. */
    public val fieldName: String,
) : DoubleValuesSource() {
    /** Copy of the target query vector. */
    public val queryVector: ByteArray = queryVector.copyOf()

    init {
        require(this.queryVector.isNotEmpty()) { "queryVector must not be empty" }
    }

    /** Returns a [DoubleValues] cursor for [ctx] using the field's similarity metric. */
    public fun getValues(ctx: LeafReaderContext): DoubleValues {
        val vv = ctx.reader.byteVectorValues(fieldName) ?: return DoubleValues.EMPTY
        val similarity = ctx.reader.fieldInfos.fieldInfo(fieldName)?.vectorSimilarity ?: VectorSimilarityKind.EUCLIDEAN
        val docToOrd = HashMap<Int, Int>(vv.size() * 2)
        for (ord in 0 until vv.size()) {
            docToOrd[vv.ordToDoc(ord)] = ord
        }
        return object : DoubleValues() {
            private var lastDoc = -1
            private var currentOrd = -1

            override fun advanceExact(doc: Int): Boolean {
                if (doc < lastDoc) return false
                lastDoc = doc
                val ord = docToOrd[doc] ?: run {
                    currentOrd = -1
                    return false
                }
                currentOrd = ord
                return true
            }

            override fun doubleValue(): Double {
                check(currentOrd >= 0) { "advanceExact must return true before calling doubleValue()" }
                val vec = vv.vectorValue(currentOrd)
                require(vec.size == queryVector.size) {
                    "Vectors must have the same length (${queryVector.size} vs ${vec.size})"
                }
                return VectorScores.score(similarity, queryVector, vec).toDouble()
            }
        }
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is ByteVectorSimilarityValuesSource &&
                fieldName == other.fieldName &&
                queryVector.contentEquals(other.queryVector)
            )

    override fun hashCode(): Int = 31 * fieldName.hashCode() + queryVector.contentHashCode()

    override fun toString(): String =
        "ByteVectorSimilarityValuesSource(fieldName=$fieldName queryVector=${queryVector.contentToString()})"
}

private fun float16VectorSimilarityCursor(
    ctx: LeafReaderContext,
    fieldName: String,
    queryVector: ShortArray,
    similarityOverride: VectorSimilarityKind?,
): DoubleValues {
    val vv = ctx.reader.float16VectorValues(fieldName) ?: return DoubleValues.EMPTY
    val similarity = similarityOverride
        ?: ctx.reader.fieldInfos.fieldInfo(fieldName)?.vectorSimilarity
        ?: VectorSimilarityKind.EUCLIDEAN
    val docToOrd = HashMap<Int, Int>(vv.size() * 2)
    for (ord in 0 until vv.size()) {
        docToOrd[vv.ordToDoc(ord)] = ord
    }
    return object : DoubleValues() {
        private var lastDoc = -1
        private var currentOrd = -1

        override fun advanceExact(doc: Int): Boolean {
            if (doc < lastDoc) return false
            lastDoc = doc
            val ord = docToOrd[doc] ?: run {
                currentOrd = -1
                return false
            }
            currentOrd = ord
            return true
        }

        override fun doubleValue(): Double {
            check(currentOrd >= 0) { "advanceExact must return true before calling doubleValue()" }
            val vec = vv.vectorValue(currentOrd)
            require(vec.size == queryVector.size) {
                "Vectors must have the same length (${queryVector.size} vs ${vec.size})"
            }
            return VectorScores.score(similarity, queryVector, vec).toDouble()
        }
    }
}

/**
 * [DoubleValuesSource] computing similarity between [queryVector] and indexed float16 vectors in
 * [fieldName] using the field's configured `VectorSimilarityKind`, matching Apache Lucene's
 * `Float16VectorSimilarityValuesSource`.
 */
public class Float16VectorSimilarityValuesSource(
    queryVector: ShortArray,
    /** Indexed float16 vector field name. */
    public val fieldName: String,
) : DoubleValuesSource() {
    /** Copy of the binary16 query vector. */
    public val queryVector: ShortArray = Float16.checkFiniteFloat16(queryVector.copyOf())

    init {
        require(this.queryVector.isNotEmpty()) { "queryVector must not be empty" }
    }

    /** Returns a [DoubleValues] cursor for [ctx] using the field's similarity metric. */
    public fun getValues(ctx: LeafReaderContext): DoubleValues =
        float16VectorSimilarityCursor(ctx, fieldName, queryVector, null)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is Float16VectorSimilarityValuesSource &&
                fieldName == other.fieldName &&
                queryVector.contentEquals(other.queryVector)
            )

    override fun hashCode(): Int = 31 * fieldName.hashCode() + queryVector.contentHashCode()

    override fun toString(): String =
        "Float16VectorSimilarityValuesSource(fieldName=$fieldName queryVector=${queryVector.contentToString()})"
}

/**
 * [DoubleValuesSource] computing full-precision similarity between [queryVector] and indexed float16
 * vectors in [fieldName], using either an explicit [vectorSimilarityFunction] or the field's
 * configured `VectorSimilarityKind`, matching Apache Lucene's
 * `FullPrecisionFloat16VectorSimilarityValuesSource`.
 */
public class FullPrecisionFloat16VectorSimilarityValuesSource(
    queryVector: ShortArray,
    /** Indexed float16 vector field name. */
    public val fieldName: String,
    /** Optional similarity override; when `null`, uses the field's configured similarity. */
    public val vectorSimilarityFunction: VectorSimilarityKind? = null,
) : DoubleValuesSource() {
    /** Copy of the binary16 query vector. */
    public val queryVector: ShortArray = Float16.checkFiniteFloat16(queryVector.copyOf())

    init {
        require(this.queryVector.isNotEmpty()) { "queryVector must not be empty" }
    }

    /** Returns a full-precision [DoubleValues] similarity cursor for segment [ctx]. */
    public fun getSimilarityScores(ctx: LeafReaderContext): DoubleValues =
        float16VectorSimilarityCursor(ctx, fieldName, queryVector, vectorSimilarityFunction)

    /** Returns a full-precision [DoubleValues] similarity cursor for segment [ctx]. */
    public fun getValues(ctx: LeafReaderContext): DoubleValues = getSimilarityScores(ctx)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is FullPrecisionFloat16VectorSimilarityValuesSource &&
                fieldName == other.fieldName &&
                vectorSimilarityFunction == other.vectorSimilarityFunction &&
                queryVector.contentEquals(other.queryVector)
            )

    override fun hashCode(): Int {
        var result = fieldName.hashCode()
        result = 31 * result + queryVector.contentHashCode()
        result = 31 * result + (vectorSimilarityFunction?.hashCode() ?: 0)
        return result
    }

    override fun toString(): String =
        "FullPrecisionFloat16VectorSimilarityValuesSource(fieldName=$fieldName vectorSimilarityFunction=$vectorSimilarityFunction queryVector=${queryVector.contentToString()})"
}

/**
 * A per-document double value, like Lucene's `DoubleValuesSource`: read from a numeric doc-values field,
 * derived from index/term statistics, composed via arithmetic/conditional value sources, taken from the
 * document's score or another query's score, or constant. A document may have no value.
 *
 * Use it to score with [FunctionQuery] / [FunctionScoreQuery] or to filter with [FunctionMatchQuery] /
 * [FunctionRangeQuery].
 */
public sealed class DoubleValuesSource {
    /** A sort by this source's values, like Lucene's `DoubleValuesSource.getSortField`. */
    public fun getSortField(reverse: Boolean): SortField = SortField.Values(this, reverse)

    /** Returns a rewritten [DoubleValuesSource] specialized for [searcher], matching Lucene's `DoubleValuesSource.rewrite`. */
    public open fun rewrite(searcher: IndexSearcher): DoubleValuesSource = this

    /** Converts this source to a [LongValuesSource] by truncating double values to `Long`, matching Lucene's `DoubleValuesSource.toLongValuesSource`. */
    public fun toLongValuesSource(): LongValuesSource =
        LongValuesSource.FromDoubleValuesSource(this, sortable = false)

    /** Converts this source to a [LongValuesSource] via sortable long bit encoding, matching Lucene's `DoubleValuesSource.toSortableLongDoubleValuesSource`. */
    public fun toSortableLongDoubleValuesSource(): LongValuesSource =
        LongValuesSource.FromDoubleValuesSource(this, sortable = true)

    /** Explains this source's value for local [docId] in [ctx], matching Lucene's `DoubleValuesSource.explain`. */
    public fun explain(ctx: LeafReaderContext, docId: Int, scoreExplanation: Explanation): Explanation {
        val evaluator = FunctionEvaluator(listOf(ctx), BM25Similarity()) { emptyMap() }
        val globalDoc = ctx.docBase + docId
        val vals = evaluator.values(
            source = this,
            docs = listOf(globalDoc),
            scores = mapOf(globalDoc to scoreExplanation.value),
        )
        val v = vals[globalDoc]
        return if (v != null) Explanation.match(v, toString()) else Explanation.noMatch(toString())
    }

    /** Custom decoded numeric doc-values field source created via [fromField]. */
    public class DecodedField(
        public val field: String,
        public val decoder: (Long) -> Double,
    ) : DoubleValuesSource() {
        override fun toString(): String = "field($field)"
    }

    /** Wraps a [LongValuesSource] as a [DoubleValuesSource], created by [LongValuesSource.toDoubleValuesSource]. */
    public data class FromLongValuesSource(
        public val source: LongValuesSource,
    ) : DoubleValuesSource() {
        override fun toString(): String = "double($source)"
    }

    /** How a numeric doc-values field's 64-bit value is turned into a double. */
    public enum class FieldDecoding {
        /** The value is a long (or int): converted with `toDouble()`. */
        LongValue,

        /** The value is a double's raw bits, as `DoubleDocValuesField` stores it. */
        DoubleBits,

        /** The low 32 bits are a float's raw bits, as Lucene's `FloatDocValuesField` stores it. */
        FloatBits,
    }

    /** Comparison operator used by [Compare], matching Lucene's `ComparisonBoolFunction` subclasses. */
    public enum class ComparisonOp {
        /** Equal (`==`). */
        Eq,

        /** Not equal (`!=`). */
        Ne,

        /** Strictly less than (`<`). */
        Lt,

        /** Less than or equal (`<=`). */
        Lte,

        /** Strictly greater than (`>`). */
        Gt,

        /** Greater than or equal (`>=`). */
        Gte,
    }

    /** The value of numeric doc-values [field], decoded by [decoding]; documents without one have no value. */
    public data class Field(public val field: String, public val decoding: FieldDecoding) : DoubleValuesSource()

    /**
     * One value selected from a multi-valued `SortedNumericDocValuesField` in [field], decoded as [type],
     * matching Lucene's `MultiValued{Int,Long,Float,Double}FieldSource`.
     */
    public data class MultiValuedField(
        public val field: String,
        public val type: NumericSortType,
        public val selector: SortedNumericSelector = SortedNumericSelector.Min,
    ) : DoubleValuesSource()

    /** Compares [lhs] and [rhs] using [op], returning `1.0` or `0.0`, matching `ComparisonBoolFunction`. */
    public data class Compare(
        public val lhs: DoubleValuesSource,
        public val rhs: DoubleValuesSource,
        public val op: ComparisonOp,
    ) : DoubleValuesSource()

    /** Logical negation of [source]'s truthiness (`0.0`, `NaN`, or missing is falsy), matching `SimpleBoolFunction`. */
    public data class Not(public val source: DoubleValuesSource) : DoubleValuesSource()

    /** Yields `1.0` if [source] has a value for the document and `0.0` otherwise, matching `SimpleBoolFunction`. */
    public data class Exists(public val source: DoubleValuesSource) : DoubleValuesSource()

    /** Logical conjunction (`&&`) across [sources], matching Lucene's `MultiBoolFunction`. */
    public data class And(public val sources: List<DoubleValuesSource>) : DoubleValuesSource() {
        init {
            require(sources.isNotEmpty()) { "And requires at least one source" }
        }
    }

    /** Logical disjunction (`||`) across [sources], matching Lucene's `MultiBoolFunction`. */
    public data class Or(public val sources: List<DoubleValuesSource>) : DoubleValuesSource() {
        init {
            require(sources.isNotEmpty()) { "Or requires at least one source" }
        }
    }

    /** Logical exclusive-or (`^`) across [sources], matching Lucene's `MultiBoolFunction`. */
    public data class Xor(public val sources: List<DoubleValuesSource>) : DoubleValuesSource() {
        init {
            require(sources.isNotEmpty()) { "Xor requires at least one source" }
        }
    }

    /** Inverse document frequency `similarity.idf(docFreq, maxDoc)` for `[field]:[term]`, matching `IDFValueSource`. */
    public data class Idf(public val field: String, public val term: String) : DoubleValuesSource()

    /** Similarity-transformed term frequency `similarity.tf(freq)` for `[field]:[term]`, matching `TFValueSource`. */
    public data class Tf(public val field: String, public val term: String) : DoubleValuesSource()

    /** Decoded field length norm for [field], matching Lucene's `NormValueSource`. */
    public data class Norm(public val field: String) : DoubleValuesSource()

    /**
     * Reads the single string doc value from [field] per document and returns its document frequency in
     * [queryField], matching Lucene's `JoinDocFreqValueSource`.
     */
    public data class JoinDocFreq(public val field: String, public val queryField: String) : DoubleValuesSource()

    /** The same [value] for every document. */
    public data class Constant(public val value: Double) : DoubleValuesSource()

    /** The document's score from the query being scored. */
    public data object Scores : DoubleValuesSource()

    /** The document's score for [query]; documents [query] does not match have no value. */
    public data class FromQuery(public val query: Query) : DoubleValuesSource()

    /** Sum of [sources] in float32 precision, matching Lucene's `SumFloatFunction`. */
    public data class Sum(public val sources: List<DoubleValuesSource>) : DoubleValuesSource() {
        init {
            require(sources.isNotEmpty()) { "Sum requires at least one source" }
        }
    }

    /** Product of [sources] in float32 precision, matching Lucene's `ProductFloatFunction`. */
    public data class Product(public val sources: List<DoubleValuesSource>) : DoubleValuesSource() {
        init {
            require(sources.isNotEmpty()) { "Product requires at least one source" }
        }
    }

    /** Quotient `numerator / denominator` in float32 precision, matching Lucene's `DivFloatFunction`. */
    public data class Div(
        public val numerator: DoubleValuesSource,
        public val denominator: DoubleValuesSource,
    ) : DoubleValuesSource()

    /** Power `base.pow(exponent)` in float32 precision, matching Lucene's `PowFloatFunction`. */
    public data class Pow(
        public val base: DoubleValuesSource,
        public val exponent: DoubleValuesSource,
    ) : DoubleValuesSource()

    /** Minimum across any present sources in [sources], matching Lucene's `MinFloatFunction`. */
    public data class Min(public val sources: List<DoubleValuesSource>) : DoubleValuesSource() {
        init {
            require(sources.isNotEmpty()) { "Min requires at least one source" }
        }
    }

    /** Maximum across any present sources in [sources], matching Lucene's `MaxFloatFunction`. */
    public data class Max(public val sources: List<DoubleValuesSource>) : DoubleValuesSource() {
        init {
            require(sources.isNotEmpty()) { "Max requires at least one source" }
        }
    }

    /** Affine transform `slope * value + intercept`, matching Lucene's `LinearFloatFunction`. */
    public data class Linear(
        public val source: DoubleValuesSource,
        public val slope: Float,
        public val intercept: Float,
    ) : DoubleValuesSource()

    /** Reciprocal `a / (m * value + b)`, matching Lucene's `ReciprocalFloatFunction`. */
    public data class Reciprocal(
        public val source: DoubleValuesSource,
        public val m: Float,
        public val a: Float,
        public val b: Float,
    ) : DoubleValuesSource()

    /** Maps values in `[min, max]` inclusive to [target], otherwise [default] (or [source]), matching `RangeMapFloatFunction`. */
    public data class RangeMap(
        public val source: DoubleValuesSource,
        public val min: Float,
        public val max: Float,
        public val target: DoubleValuesSource,
        public val default: DoubleValuesSource? = null,
    ) : DoubleValuesSource()

    /** Scales [source] across all index documents linearly into `[targetMin, targetMax]`, matching `ScaleFloatFunction`. */
    public data class Scale(
        public val source: DoubleValuesSource,
        public val targetMin: Float,
        public val targetMax: Float,
    ) : DoubleValuesSource()

    /** First source in [sources] that produces a value for the document, matching Lucene's `DefFunction`. */
    public data class Def(public val sources: List<DoubleValuesSource>) : DoubleValuesSource() {
        init {
            require(sources.isNotEmpty()) { "Def requires at least one source" }
        }
    }

    /** Evaluates [trueSource] when [condition] exists and is non-zero (and non-NaN), else [falseSource], matching `IfFunction`. */
    public data class If(
        public val condition: DoubleValuesSource,
        public val trueSource: DoubleValuesSource,
        public val falseSource: DoubleValuesSource,
    ) : DoubleValuesSource()

    /** Constant equal to `reader.maxDoc`, matching Lucene's `MaxDocValueSource`. */
    public data object MaxDoc : DoubleValuesSource()

    /** Constant equal to `reader.numDocs`, matching Lucene's `NumDocsValueSource`. */
    public data object NumDocs : DoubleValuesSource()

    /** Constant equal to the document frequency of `[field]:[term]`, matching Lucene's `DocFreqValueSource`. */
    public data class DocFreq(public val field: String, public val term: String) : DoubleValuesSource()

    /** Per-document term frequency of `[field]:[term]` (`0.0` when absent), matching `TermFreqValueSource`. */
    public data class TermFreq(public val field: String, public val term: String) : DoubleValuesSource()

    /** Constant equal to `totalTermFreq([field]:[term])`, matching `TotalTermFreqValueSource`. */
    public data class TotalTermFreq(public val field: String, public val term: String) : DoubleValuesSource()

    /** Constant equal to `sumTotalTermFreq([field])`, matching `SumTotalTermFreqValueSource`. */
    public data class SumTotalTermFreq(public val field: String) : DoubleValuesSource()

    /** Per-document similarity between [queryVector] and indexed float vectors in [field], matching `FloatVectorSimilarityFunction`. */
    public class FloatVectorSimilarity(
        public val field: String,
        queryVector: FloatArray,
        public val similarity: VectorSimilarityKind,
    ) : DoubleValuesSource() {
        /** Copy of the query vector. */
        public val queryVector: FloatArray = queryVector.copyOf()

        init {
            require(this.queryVector.isNotEmpty()) { "queryVector must not be empty" }
        }

        override fun equals(other: Any?): Boolean =
            other is FloatVectorSimilarity &&
                field == other.field &&
                similarity == other.similarity &&
                queryVector.contentEquals(other.queryVector)

        override fun hashCode(): Int =
            (field.hashCode() * 31 + similarity.hashCode()) * 31 + queryVector.contentHashCode()

        override fun toString(): String = "FloatVectorSimilarity($field, $similarity, dims=${queryVector.size})"
    }

    /** Per-document similarity between [queryVector] and indexed byte vectors in [field], matching `ByteVectorSimilarityFunction`. */
    public class ByteVectorSimilarity(
        public val field: String,
        queryVector: ByteArray,
        public val similarity: VectorSimilarityKind,
    ) : DoubleValuesSource() {
        /** Copy of the query vector. */
        public val queryVector: ByteArray = queryVector.copyOf()

        init {
            require(this.queryVector.isNotEmpty()) { "queryVector must not be empty" }
        }

        override fun equals(other: Any?): Boolean =
            other is ByteVectorSimilarity &&
                field == other.field &&
                similarity == other.similarity &&
                queryVector.contentEquals(other.queryVector)

        override fun hashCode(): Int =
            (field.hashCode() * 31 + similarity.hashCode()) * 31 + queryVector.contentHashCode()

        override fun toString(): String = "ByteVectorSimilarity($field, $similarity, dims=${queryVector.size})"
    }

    /**
     * Multi-vector late-interaction similarity over a [LateInteractionField] in [field], matching
     * Apache Lucene's `LateInteractionFloatValuesSource`.
     */
    public class LateInteraction(
        public val field: String,
        queryVector: Array<FloatArray>,
        public val similarity: VectorSimilarityKind = VectorSimilarityKind.COSINE,
        public val scoreFunction: MultiVectorSimilarity = MultiVectorSimilarity.SUM_MAX_SIM,
    ) : DoubleValuesSource() {
        private val storedQueryVector: Array<FloatArray>

        init {
            require(queryVector.isNotEmpty()) { "queryVector must not be null or empty" }
            require(queryVector[0].isNotEmpty()) {
                "composing token vectors in provided query vector should not be null or empty"
            }
            val dim = queryVector[0].size
            for (i in 1 until queryVector.size) {
                require(queryVector[i].size == dim) {
                    "all composing token vectors in provided query vector should have the same length"
                }
            }
            storedQueryVector = Array(queryVector.size) { idx -> queryVector[idx].copyOf() }
        }

        /** Deep copy of the query multi-vector matrix. */
        public val queryVector: Array<FloatArray>
            get() = Array(storedQueryVector.size) { idx -> storedQueryVector[idx].copyOf() }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is LateInteraction) return false
            if (field != other.field || similarity != other.similarity || scoreFunction != other.scoreFunction) return false
            if (storedQueryVector.size != other.storedQueryVector.size) return false
            for (i in storedQueryVector.indices) {
                if (!storedQueryVector[i].contentEquals(other.storedQueryVector[i])) return false
            }
            return true
        }

        override fun hashCode(): Int {
            var h = field.hashCode()
            h = 31 * h + similarity.hashCode()
            h = 31 * h + scoreFunction.hashCode()
            for (v in storedQueryVector) {
                h = 31 * h + v.contentHashCode()
            }
            return h
        }

        override fun toString(): String =
            "LateInteractionFloatValuesSource(fieldName=$field similarityFunction=$similarity tokens=${storedQueryVector.size})"
    }

    /** The score times [boost]'s value, or the score alone when [boost] has none, as `FunctionScoreQuery.boostByValue`. */
    internal data class MultiplicativeBoost(val boost: DoubleValuesSource) : DoubleValuesSource()

    /** [boost] for documents matching [query], `1.0` for the rest, as in `FunctionScoreQuery.boostByQuery`. */
    internal data class QueryBoost(val query: Query, val boost: Float) : DoubleValuesSource()

    /** [expression] evaluated per document with its variables' values from [sources]; a missing value counts as `0`. */
    internal data class ExpressionValues(val expression: Expression, val sources: List<DoubleValuesSource>) : DoubleValuesSource()

    /**
     * Reads encoded feature values for [featureName] stored in [field] (`FeatureField`), omitting documents
     * without the feature, matching Lucene's `FeatureDoubleValuesSource`.
     */
    public data class Feature(public val field: String, public val featureName: String) : DoubleValuesSource()

    /** Value from a [ValueSource], matching `ValueSource.asDoubleValuesSource()`. */
    public data class FromValueSource(public val valueSource: ValueSource) : DoubleValuesSource()

    /** Total count of deleted documents across the index, matching `IndexReaderFunctions.numDeletedDocs()`. */
    public data object NumDeletedDocs : DoubleValuesSource()

    /** Sum of document frequencies across terms in [field], matching `IndexReaderFunctions.sumDocFreq(field)`. */
    public data class SumDocFreq(public val field: String) : DoubleValuesSource()

    /** Number of documents with at least one term in [field], matching `IndexReaderFunctions.docCount(field)`. */
    public data class DocCount(public val field: String) : DoubleValuesSource()

    public companion object {
        /** Reads encoded `FeatureField` values for [featureName] from [field], like `FeatureField.newDoubleValues`. */
        public fun fromFeature(field: String, featureName: String): DoubleValuesSource = Feature(field, featureName)
        /** A long-valued numeric doc-values field, like Lucene's `DoubleValuesSource.fromLongField`. */
        public fun fromLongField(field: String): DoubleValuesSource = Field(field, FieldDecoding.LongValue)

        /** An int-valued numeric doc-values field, like Lucene's `DoubleValuesSource.fromIntField`. */
        public fun fromIntField(field: String): DoubleValuesSource = Field(field, FieldDecoding.LongValue)

        /** A double-valued numeric doc-values field, like Lucene's `DoubleValuesSource.fromDoubleField`. */
        public fun fromDoubleField(field: String): DoubleValuesSource = Field(field, FieldDecoding.DoubleBits)

        /** A float-valued numeric doc-values field, like Lucene's `DoubleValuesSource.fromFloatField`. */
        public fun fromFloatField(field: String): DoubleValuesSource = Field(field, FieldDecoding.FloatBits)

        /** A constant, like Lucene's `DoubleValuesSource.constant`. */
        public fun constant(value: Double): DoubleValuesSource = Constant(value)

        /** Another query's score, like Lucene's `DoubleValuesSource.fromQuery`. */
        public fun fromQuery(query: Query): DoubleValuesSource = FromQuery(query)

        /** Sum of [sources], matching Lucene's `SumFloatFunction`. */
        public fun sum(vararg sources: DoubleValuesSource): DoubleValuesSource = Sum(sources.toList())

        /** Product of [sources], matching Lucene's `ProductFloatFunction`. */
        public fun product(vararg sources: DoubleValuesSource): DoubleValuesSource = Product(sources.toList())

        /** Quotient `[numerator] / [denominator]`, matching Lucene's `DivFloatFunction`. */
        public fun div(numerator: DoubleValuesSource, denominator: DoubleValuesSource): DoubleValuesSource =
            Div(numerator, denominator)

        /** Power `[base] ^ [exponent]`, matching Lucene's `PowFloatFunction`. */
        public fun pow(base: DoubleValuesSource, exponent: DoubleValuesSource): DoubleValuesSource =
            Pow(base, exponent)

        /** Minimum across any present sources in [sources], matching Lucene's `MinFloatFunction`. */
        public fun min(vararg sources: DoubleValuesSource): DoubleValuesSource = Min(sources.toList())

        /** Maximum across any present sources in [sources], matching Lucene's `MaxFloatFunction`. */
        public fun max(vararg sources: DoubleValuesSource): DoubleValuesSource = Max(sources.toList())

        /** Linear transform `slope * source + intercept`, matching Lucene's `LinearFloatFunction`. */
        public fun linear(source: DoubleValuesSource, slope: Float, intercept: Float): DoubleValuesSource =
            Linear(source, slope, intercept)

        /** Reciprocal `a / (m * source + b)`, matching Lucene's `ReciprocalFloatFunction`. */
        public fun reciprocal(source: DoubleValuesSource, m: Float, a: Float, b: Float): DoubleValuesSource =
            Reciprocal(source, m, a, b)

        /** Maps values in `[min, max]` to [target], else [default] (or [source]), matching `RangeMapFloatFunction`. */
        public fun rangeMap(
            source: DoubleValuesSource,
            min: Float,
            max: Float,
            target: DoubleValuesSource,
            default: DoubleValuesSource? = null,
        ): DoubleValuesSource = RangeMap(source, min, max, target, default)

        /** Linearly scales [source] across the index into `[targetMin, targetMax]`, matching `ScaleFloatFunction`. */
        public fun scale(source: DoubleValuesSource, targetMin: Float, targetMax: Float): DoubleValuesSource =
            Scale(source, targetMin, targetMax)

        /** First present value among [sources], matching Lucene's `DefFunction`. */
        public fun def(vararg sources: DoubleValuesSource): DoubleValuesSource = Def(sources.toList())

        /** Conditional selection matching Lucene's `IfFunction`. */
        public fun ifValue(
            condition: DoubleValuesSource,
            trueSource: DoubleValuesSource,
            falseSource: DoubleValuesSource,
        ): DoubleValuesSource = If(condition, trueSource, falseSource)

        /** Index-wide `maxDoc`, matching Lucene's `MaxDocValueSource`. */
        public fun maxDoc(): DoubleValuesSource = MaxDoc

        /** Index-wide live `numDocs`, matching Lucene's `NumDocsValueSource`. */
        public fun numDocs(): DoubleValuesSource = NumDocs

        /** Document frequency of `[field]:[term]`, matching Lucene's `DocFreqValueSource`. */
        public fun docFreq(field: String, term: String): DoubleValuesSource = DocFreq(field, term)

        /** Per-document term frequency of `[field]:[term]`, matching Lucene's `TermFreqValueSource`. */
        public fun termFreq(field: String, term: String): DoubleValuesSource = TermFreq(field, term)

        /** Corpus-wide total term frequency of `[field]:[term]`, matching `TotalTermFreqValueSource`. */
        public fun totalTermFreq(field: String, term: String): DoubleValuesSource = TotalTermFreq(field, term)

        /** Corpus-wide sum of term frequencies for [field], matching `SumTotalTermFreqValueSource`. */
        public fun sumTotalTermFreq(field: String): DoubleValuesSource = SumTotalTermFreq(field)

        /** Similarity against indexed float vectors in [field], matching `FloatVectorSimilarityFunction`. */
        public fun floatVectorSimilarity(
            field: String,
            queryVector: FloatArray,
            similarity: VectorSimilarityKind,
        ): DoubleValuesSource = FloatVectorSimilarity(field, queryVector, similarity)

        /** Similarity against indexed byte vectors in [field], matching `ByteVectorSimilarityFunction`. */
        public fun byteVectorSimilarity(
            field: String,
            queryVector: ByteArray,
            similarity: VectorSimilarityKind,
        ): DoubleValuesSource = ByteVectorSimilarity(field, queryVector, similarity)

        /**
         * Returns a [DoubleValues] cursor computing float vector similarity for [vectorField] on [ctx],
         * matching Lucene's `DoubleValuesSource.similarityToQueryVector`.
         */
        public fun similarityToQueryVector(
            ctx: LeafReaderContext,
            queryVector: FloatArray,
            vectorField: String,
        ): DoubleValues = FloatVectorSimilarityValuesSource(queryVector, vectorField).getValues(ctx)

        /**
         * Returns a [DoubleValues] cursor computing byte vector similarity for [vectorField] on [ctx],
         * matching Lucene's `DoubleValuesSource.similarityToQueryVector`.
         */
        public fun similarityToQueryVector(
            ctx: LeafReaderContext,
            queryVector: ByteArray,
            vectorField: String,
        ): DoubleValues = ByteVectorSimilarityValuesSource(queryVector, vectorField).getValues(ctx)

        /**
         * Returns a [DoubleValues] cursor computing float16 vector similarity for [vectorField] on
         * [ctx], matching Lucene's `DoubleValuesSource.similarityToQueryVector`.
         */
        public fun similarityToQueryVector(
            ctx: LeafReaderContext,
            queryVector: ShortArray,
            vectorField: String,
        ): DoubleValues = Float16VectorSimilarityValuesSource(queryVector, vectorField).getValues(ctx)

        /** Builds a [FloatVectorSimilarityValuesSource] reading the field's indexed similarity metric. */
        public fun similarityToQueryVector(
            queryVector: FloatArray,
            vectorField: String,
        ): DoubleValuesSource = FloatVectorSimilarityValuesSource(queryVector, vectorField)

        /** Builds a [ByteVectorSimilarityValuesSource] reading the field's indexed similarity metric. */
        public fun similarityToQueryVector(
            queryVector: ByteArray,
            vectorField: String,
        ): DoubleValuesSource = ByteVectorSimilarityValuesSource(queryVector, vectorField)

        /** Builds a [Float16VectorSimilarityValuesSource] reading the field's indexed similarity metric. */
        public fun similarityToQueryVector(
            queryVector: ShortArray,
            vectorField: String,
        ): DoubleValuesSource = Float16VectorSimilarityValuesSource(queryVector, vectorField)

        /**
         * Builds a [FullPrecisionFloatVectorSimilarityValuesSource] computing full-precision float
         * vector similarities using [similarity] or the field's configured similarity.
         */
        public fun fullPrecisionFloatVectorSimilarity(
            queryVector: FloatArray,
            vectorField: String,
            similarity: VectorSimilarityKind? = null,
        ): DoubleValuesSource = FullPrecisionFloatVectorSimilarityValuesSource(queryVector, vectorField, similarity)

        /**
         * Builds a [FullPrecisionFloat16VectorSimilarityValuesSource] computing full-precision float16
         * vector similarities using [similarity] or the field's configured similarity.
         */
        public fun fullPrecisionFloat16VectorSimilarity(
            queryVector: ShortArray,
            vectorField: String,
            similarity: VectorSimilarityKind? = null,
        ): DoubleValuesSource = FullPrecisionFloat16VectorSimilarityValuesSource(queryVector, vectorField, similarity)

        /** Late-interaction multi-vector similarity against a [LateInteractionField] in [field]. */
        public fun lateInteraction(
            field: String,
            queryVector: Array<FloatArray>,
            similarity: VectorSimilarityKind = VectorSimilarityKind.COSINE,
            scoreFunction: MultiVectorSimilarity = MultiVectorSimilarity.SUM_MAX_SIM,
        ): DoubleValuesSource = LateInteraction(field, queryVector, similarity, scoreFunction)

        /** Multi-valued integer sorted-numeric field source, matching `MultiValuedIntFieldSource`. */
        public fun fromMultiValuedIntField(
            field: String,
            selector: SortedNumericSelector = SortedNumericSelector.Min,
        ): DoubleValuesSource = MultiValuedField(field, NumericSortType.Int, selector)

        /** Multi-valued long sorted-numeric field source, matching `MultiValuedLongFieldSource`. */
        public fun fromMultiValuedLongField(
            field: String,
            selector: SortedNumericSelector = SortedNumericSelector.Min,
        ): DoubleValuesSource = MultiValuedField(field, NumericSortType.Long, selector)

        /** Multi-valued float sorted-numeric field source (sortable bits), matching `MultiValuedFloatFieldSource`. */
        public fun fromMultiValuedFloatField(
            field: String,
            selector: SortedNumericSelector = SortedNumericSelector.Min,
        ): DoubleValuesSource = MultiValuedField(field, NumericSortType.Float, selector)

        /** Multi-valued double sorted-numeric field source (sortable bits), matching `MultiValuedDoubleFieldSource`. */
        public fun fromMultiValuedDoubleField(
            field: String,
            selector: SortedNumericSelector = SortedNumericSelector.Min,
        ): DoubleValuesSource = MultiValuedField(field, NumericSortType.Double, selector)

        /** Boolean equality comparison (`lhs == rhs`). */
        public fun eq(lhs: DoubleValuesSource, rhs: DoubleValuesSource): DoubleValuesSource =
            Compare(lhs, rhs, ComparisonOp.Eq)

        /** Boolean inequality comparison (`lhs != rhs`). */
        public fun ne(lhs: DoubleValuesSource, rhs: DoubleValuesSource): DoubleValuesSource =
            Compare(lhs, rhs, ComparisonOp.Ne)

        /** Boolean less-than comparison (`lhs < rhs`). */
        public fun lt(lhs: DoubleValuesSource, rhs: DoubleValuesSource): DoubleValuesSource =
            Compare(lhs, rhs, ComparisonOp.Lt)

        /** Boolean less-than-or-equal comparison (`lhs <= rhs`). */
        public fun lte(lhs: DoubleValuesSource, rhs: DoubleValuesSource): DoubleValuesSource =
            Compare(lhs, rhs, ComparisonOp.Lte)

        /** Boolean greater-than comparison (`lhs > rhs`). */
        public fun gt(lhs: DoubleValuesSource, rhs: DoubleValuesSource): DoubleValuesSource =
            Compare(lhs, rhs, ComparisonOp.Gt)

        /** Boolean greater-than-or-equal comparison (`lhs >= rhs`). */
        public fun gte(lhs: DoubleValuesSource, rhs: DoubleValuesSource): DoubleValuesSource =
            Compare(lhs, rhs, ComparisonOp.Gte)

        /** Logical negation of [source], matching `SimpleBoolFunction`. */
        public fun not(source: DoubleValuesSource): DoubleValuesSource = Not(source)

        /** Returns `1.0` when [source] exists for the document and `0.0` otherwise, matching `SimpleBoolFunction`. */
        public fun exists(source: DoubleValuesSource): DoubleValuesSource = Exists(source)

        /** Logical conjunction (`&&`) across [sources], matching `MultiBoolFunction`. */
        public fun and(vararg sources: DoubleValuesSource): DoubleValuesSource = And(sources.toList())

        /** Logical disjunction (`||`) across [sources], matching `MultiBoolFunction`. */
        public fun or(vararg sources: DoubleValuesSource): DoubleValuesSource = Or(sources.toList())

        /** Logical exclusive-or (`^`) across [sources], matching `MultiBoolFunction`. */
        public fun xor(vararg sources: DoubleValuesSource): DoubleValuesSource = Xor(sources.toList())

        /** Similarity IDF for `[field]:[term]`, matching `IDFValueSource`. */
        public fun idf(field: String, term: String): DoubleValuesSource = Idf(field, term)

        /** Similarity TF for `[field]:[term]`, matching `TFValueSource`. */
        public fun tf(field: String, term: String): DoubleValuesSource = Tf(field, term)

        /** Decoded field length norm for [field], matching `NormValueSource`. */
        public fun norm(field: String): DoubleValuesSource = Norm(field)

        /** Document frequency in [queryField] for the term stored in sorted doc-values [field], matching `JoinDocFreqValueSource`. */
        public fun joinDocFreq(field: String, queryField: String): DoubleValuesSource = JoinDocFreq(field, queryField)

        /** Creates a [DoubleValuesSource] wrapping a numeric doc-values [field] with custom [decoder], matching Lucene's `DoubleValuesSource.fromField`. */
        public fun fromField(field: String, decoder: (Long) -> Double): DoubleValuesSource =
            DecodedField(field, decoder)

        /** Creates a [DoubleValues] exposing [scorer]'s current score, matching Lucene's `DoubleValuesSource.fromScorer`. */
        public fun fromScorer(scorer: Scorable): DoubleValues = object : DoubleValues() {
            override fun doubleValue(): Double = scorer.score().toDouble()

            override fun advanceExact(doc: Int): Boolean = true
        }
    }
}

/** Returns `true` if evaluating this [DoubleValuesSource] depends on query relevance scores. */
internal fun DoubleValuesSource.needsScores(): Boolean = when (this) {
    is DoubleValuesSource.Scores -> true
    is DoubleValuesSource.MultiplicativeBoost -> true
    is DoubleValuesSource.Compare -> lhs.needsScores() || rhs.needsScores()
    is DoubleValuesSource.Not -> source.needsScores()
    is DoubleValuesSource.Exists -> source.needsScores()
    is DoubleValuesSource.And -> sources.any { it.needsScores() }
    is DoubleValuesSource.Or -> sources.any { it.needsScores() }
    is DoubleValuesSource.Xor -> sources.any { it.needsScores() }
    is DoubleValuesSource.Sum -> sources.any { it.needsScores() }
    is DoubleValuesSource.Product -> sources.any { it.needsScores() }
    is DoubleValuesSource.Div -> numerator.needsScores() || denominator.needsScores()
    is DoubleValuesSource.Pow -> base.needsScores() || exponent.needsScores()
    is DoubleValuesSource.Min -> sources.any { it.needsScores() }
    is DoubleValuesSource.Max -> sources.any { it.needsScores() }
    is DoubleValuesSource.Linear -> source.needsScores()
    is DoubleValuesSource.Reciprocal -> source.needsScores()
    is DoubleValuesSource.RangeMap -> source.needsScores() || target.needsScores() || (default?.needsScores() == true)
    is DoubleValuesSource.Scale -> source.needsScores()
    is DoubleValuesSource.Def -> sources.any { it.needsScores() }
    is DoubleValuesSource.If -> condition.needsScores() || trueSource.needsScores() || falseSource.needsScores()
    is DoubleValuesSource.ExpressionValues -> sources.any { it.needsScores() }
    is DoubleValuesSource.FromLongValuesSource -> source.needsScores()
    else -> false
}

/**
 * Matches every live document and scores each by [source]'s value clamped at `0.0` (with negative,
 * `NaN`, or missing values scoring `0.0`), matching Apache Lucene's `FunctionQuery`.
 */
public data class FunctionQuery(public val source: DoubleValuesSource) : Query {
    /** Creates a [FunctionQuery] backed by [source]. */
    public constructor(source: ValueSource) : this(source.asDoubleValuesSource())

    /** The values source scored, as Lucene's `FunctionQuery.getValueSource`. */
    public fun getValueSource(): DoubleValuesSource = source

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        boostedLeafWeight(searcher, this, boost) { searcher.functionValues.functionQueryLeaf(this, boost, it) }
}

/**
 * Matches what [query] matches and scores each document with [source], like Lucene's `FunctionScoreQuery`.
 *
 * A document whose value is missing, negative or NaN scores `0` but still matches.
 */
public data class FunctionScoreQuery(public val query: Query, public val source: DoubleValuesSource) : Query {
    public companion object {
        /** Multiplies [query]'s score by [boost]'s value, keeping the score where [boost] has none. */
        public fun boostByValue(query: Query, boost: DoubleValuesSource): FunctionScoreQuery =
            FunctionScoreQuery(query, DoubleValuesSource.MultiplicativeBoost(boost))

        /** Multiplies [query]'s score by [boostValue] for documents that also match [boostMatch]. */
        public fun boostByQuery(query: Query, boostMatch: Query, boostValue: Float): FunctionScoreQuery =
            FunctionScoreQuery(query, DoubleValuesSource.MultiplicativeBoost(DoubleValuesSource.QueryBoost(boostMatch, boostValue)))
    }

    /** The query whose matches are rescored, like Lucene's `FunctionScoreQuery.getWrappedQuery`. */
    public fun getWrappedQuery(): Query = query

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
        val inner = searcher.createWeight(query, ScoreMode.COMPLETE, 1f)
        return boostedLeafWeight(searcher, this, boost) { searcher.functionValues.functionScoresLeaf(this, boost, it, inner) }
    }
}

/**
 * Matches every document whose [source] value passes [filter], with constant score `1.0`, like Lucene's
 * `FunctionMatchQuery`. [source] must not use [DoubleValuesSource.Scores]: there is no score to read.
 */
public class FunctionMatchQuery(public val source: DoubleValuesSource, public val filter: (Double) -> Boolean) : Query {
    override fun toString(): String = "FunctionMatchQuery($source)"

    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { searcher.functionValues.functionMatchLeaf(this, it) }
}

/**
 * Matches every document whose [source] value falls inside `[lowerVal, upperVal]` (inclusive or
 * exclusive per [includeLower] / [includeUpper]), scoring each match by its float-rounded value,
 * like Apache Lucene's `FunctionRangeQuery`.
 *
 * Null bounds mean unbounded (`-∞` / `+∞`). Documents missing a value or evaluating to `NaN`
 * never match. [source] must not use [DoubleValuesSource.Scores]: there is no wrapped query score.
 */
public data class FunctionRangeQuery(
    public val source: DoubleValuesSource,
    public val lowerVal: Double? = null,
    public val upperVal: Double? = null,
    public val includeLower: Boolean = true,
    public val includeUpper: Boolean = true,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        boostedLeafWeight(searcher, this, boost) { searcher.functionValues.functionRangeLeaf(this, boost, it) }

    /** Creates a [FunctionRangeQuery] backed by [source]. */
    public constructor(
        source: ValueSource,
        lowerVal: Double? = null,
        upperVal: Double? = null,
        includeLower: Boolean = true,
        includeUpper: Boolean = true,
    ) : this(source.asDoubleValuesSource(), lowerVal, upperVal, includeLower, includeUpper)
    override fun toString(): String = buildString {
        append("frange(")
        append(source)
        append("):")
        append(if (includeLower) '[' else '{')
        append(lowerVal?.toString() ?: "*")
        append(" TO ")
        append(upperVal?.toString() ?: "*")
        append(if (includeUpper) ']' else '}')
    }
}

internal fun resolveTfidfSimilarity(similarity: Similarity, field: String): Similarity {
    var sim = similarity
    while (sim is PerFieldSimilarityWrapper) {
        sim = sim.get(field)
    }
    if (sim !is ClassicSimilarity && sim !is SweetSpotSimilarity) {
        throw UnsupportedOperationException("requires a TFIDFSimilarity (such as ClassicSimilarity or SweetSpotSimilarity)")
    }
    return sim
}

/** Evaluates [DoubleValuesSource]s over a searcher's leaves, keyed by index-wide doc id. */
internal class FunctionEvaluator(
    private val leaves: List<LeafReaderContext>,
    private val similarity: Similarity = BM25Similarity(),
    private val searcher: IndexSearcher? = null,
    private val scoreQuery: (Query) -> Map<Int, Double>,
) {
    /** The global doc ids [query] matches. */
    fun matchingDocs(query: Query): Set<Int> = scoreQuery(query).keys

    /** [source]'s value for each of [docs] (ascending) that has one (or `0.0` when [defaultMissingZero]), given each doc's [scores] (or null). */
    fun values(
        source: DoubleValuesSource,
        docs: List<Int>,
        scores: Map<Int, Double>?,
        defaultMissingZero: Boolean = false,
    ): Map<Int, Double> = when (source) {
        is DoubleValuesSource.Constant -> docs.associateWith { source.value }
        is DoubleValuesSource.Scores -> {
            requireNotNull(scores) { "this DoubleValuesSource needs scores, and none are available here" }
            docs.associateWith { scores.getValue(it).toFloat().toDouble() }
        }
        is DoubleValuesSource.Field -> fieldValues(source, docs, defaultMissingZero)
        is DoubleValuesSource.MultiValuedField -> multiValuedFieldValues(source, docs, defaultMissingZero)
        is DoubleValuesSource.Compare -> {
            val lhsVals = values(source.lhs, docs, scores, defaultMissingZero)
            val rhsVals = values(source.rhs, docs, scores, defaultMissingZero)
            val out = HashMap<Int, Double>(docs.size * 2)
            for (d in docs) {
                val a = lhsVals[d]
                val b = rhsVals[d]
                if (a != null && b != null) {
                    val matched = when (source.op) {
                        DoubleValuesSource.ComparisonOp.Eq -> a == b
                        DoubleValuesSource.ComparisonOp.Ne -> a != b
                        DoubleValuesSource.ComparisonOp.Lt -> a < b
                        DoubleValuesSource.ComparisonOp.Lte -> a <= b
                        DoubleValuesSource.ComparisonOp.Gt -> a > b
                        DoubleValuesSource.ComparisonOp.Gte -> a >= b
                    }
                    out[d] = if (matched) 1.0 else 0.0
                }
            }
            out
        }
        is DoubleValuesSource.Not -> {
            val inner = values(source.source, docs, scores, defaultMissingZero)
            docs.associateWith { d -> if (!isTruthy(inner[d])) 1.0 else 0.0 }
        }
        is DoubleValuesSource.Exists -> {
            val inner = values(source.source, docs, scores, false)
            docs.associateWith { d -> if (d in inner) 1.0 else 0.0 }
        }
        is DoubleValuesSource.And -> {
            val inputs = source.sources.map { values(it, docs, scores, defaultMissingZero) }
            docs.associateWith { d -> if (inputs.all { isTruthy(it[d]) }) 1.0 else 0.0 }
        }
        is DoubleValuesSource.Or -> {
            val inputs = source.sources.map { values(it, docs, scores, defaultMissingZero) }
            docs.associateWith { d -> if (inputs.any { isTruthy(it[d]) }) 1.0 else 0.0 }
        }
        is DoubleValuesSource.Xor -> {
            val inputs = source.sources.map { values(it, docs, scores, defaultMissingZero) }
            docs.associateWith { d ->
                var acc = false
                for (m in inputs) acc = acc xor isTruthy(m[d])
                if (acc) 1.0 else 0.0
            }
        }
        is DoubleValuesSource.Idf -> {
            resolveTfidfSimilarity(source.field)
            val maxDoc = leaves.sumOf { it.reader.maxDoc }.toLong()
            val df = termDocFreq(source.field, source.term)
            val idf = f32(ln((maxDoc + 1) / (df + 1).toDouble()) + 1.0).toDouble()
            docs.associateWith { idf }
        }
        is DoubleValuesSource.Tf -> {
            val resolved = resolveTfidfSimilarity(source.field)
            val raw = termFreqValues(source.field, source.term, docs)
            raw.mapValues { (_, freq) ->
                when (resolved) {
                    is ClassicSimilarity -> f32(sqrt(freq)).toDouble()
                    is SweetSpotSimilarity -> resolved.tf(freq.toFloat()).toDouble()
                    else -> throw UnsupportedOperationException("requires ClassicSimilarity or SweetSpotSimilarity")
                }
            }
        }
        is DoubleValuesSource.Norm -> normValues(source.field, docs)
        is DoubleValuesSource.JoinDocFreq -> joinDocFreqValues(source.field, source.queryField, docs)
        is DoubleValuesSource.FromQuery -> {
            val q = scoreQuery(source.query)
            if (defaultMissingZero) {
                docs.associateWith { (q[it] ?: 0.0).toFloat().toDouble() }
            } else {
                docs.mapNotNull { d -> q[d]?.let { d to it.toFloat().toDouble() } }.toMap()
            }
        }
        is DoubleValuesSource.Sum -> combineAllPresent(source.sources, docs, scores, defaultMissingZero) { vals ->
            var acc = 0.0f
            for (v in vals) acc = f32(acc + v)
            acc.toDouble()
        }
        is DoubleValuesSource.Product -> combineAllPresent(source.sources, docs, scores, defaultMissingZero) { vals ->
            var acc = 1.0f
            for (v in vals) acc = f32(acc * v)
            acc.toDouble()
        }
        is DoubleValuesSource.Div -> {
            val num = values(source.numerator, docs, scores, defaultMissingZero)
            val den = values(source.denominator, docs, scores, defaultMissingZero)
            val out = HashMap<Int, Double>(docs.size * 2)
            for (d in docs) {
                val a = num[d]
                val b = den[d]
                if (a != null && b != null) out[d] = f32(f32(a) / f32(b)).toDouble()
            }
            out
        }
        is DoubleValuesSource.Pow -> {
            val baseMap = values(source.base, docs, scores, defaultMissingZero)
            val expMap = values(source.exponent, docs, scores, defaultMissingZero)
            val out = HashMap<Int, Double>(docs.size * 2)
            for (d in docs) {
                val a = baseMap[d]
                val b = expMap[d]
                if (a != null && b != null) out[d] = f32(f32(a).toDouble().pow(f32(b).toDouble())).toDouble()
            }
            out
        }
        is DoubleValuesSource.Min -> {
            val inputs = source.sources.map { values(it, docs, scores, false) }
            val out = HashMap<Int, Double>(docs.size * 2)
            for (d in docs) {
                var found = false
                var best = Float.POSITIVE_INFINITY
                for (m in inputs) {
                    val v = m[d] ?: continue
                    found = true
                    best = min(best, f32(v))
                }
                if (found) out[d] = best.toDouble() else if (defaultMissingZero) out[d] = 0.0
            }
            out
        }
        is DoubleValuesSource.Max -> {
            val inputs = source.sources.map { values(it, docs, scores, false) }
            val out = HashMap<Int, Double>(docs.size * 2)
            for (d in docs) {
                var found = false
                var best = Float.NEGATIVE_INFINITY
                for (m in inputs) {
                    val v = m[d] ?: continue
                    found = true
                    best = max(best, f32(v))
                }
                if (found) out[d] = best.toDouble() else if (defaultMissingZero) out[d] = 0.0
            }
            out
        }
        is DoubleValuesSource.Linear -> {
            val inner = values(source.source, docs, scores, defaultMissingZero)
            inner.mapValues { (_, v) -> f32(f32(f32(v) * source.slope) + source.intercept).toDouble() }
        }
        is DoubleValuesSource.Reciprocal -> {
            val inner = values(source.source, docs, scores, defaultMissingZero)
            inner.mapValues { (_, v) ->
                f32(source.a / f32(f32(source.m * f32(v)) + source.b)).toDouble()
            }
        }
        is DoubleValuesSource.RangeMap -> {
            val srcVals = values(source.source, docs, scores, defaultMissingZero)
            val targetVals = values(source.target, docs, scores, defaultMissingZero)
            val defaultVals = source.default?.let { values(it, docs, scores, defaultMissingZero) }
            val out = HashMap<Int, Double>(docs.size * 2)
            for (d in docs) {
                val raw = srcVals[d] ?: 0.0
                val f = f32(raw)
                val mapped = if (f >= source.min && f <= source.max) {
                    targetVals[d]
                } else {
                    if (defaultVals != null) defaultVals[d] else srcVals[d]
                }
                if (mapped != null) out[d] = mapped
            }
            out
        }
        is DoubleValuesSource.Scale -> scaleValues(source, docs, scores, defaultMissingZero)
        is DoubleValuesSource.Def -> {
            val lastIdx = source.sources.lastIndex
            val inputs = source.sources.mapIndexed { idx, s ->
                values(s, docs, scores, defaultMissingZero = defaultMissingZero && idx == lastIdx)
            }
            val out = HashMap<Int, Double>(docs.size * 2)
            for (d in docs) {
                for (m in inputs) {
                    val v = m[d]
                    if (v != null) {
                        out[d] = v
                        break
                    }
                }
            }
            out
        }
        is DoubleValuesSource.If -> {
            val conds = values(source.condition, docs, scores, defaultMissingZero)
            val trues = values(source.trueSource, docs, scores, defaultMissingZero)
            val falses = values(source.falseSource, docs, scores, defaultMissingZero)
            val out = HashMap<Int, Double>(docs.size * 2)
            for (d in docs) {
                val c = conds[d]
                val truthy = c != null && !c.isNaN() && f32(c) != 0.0f
                val chosen = if (truthy) trues[d] else falses[d]
                if (chosen != null) out[d] = chosen
            }
            out
        }
        is DoubleValuesSource.MaxDoc -> {
            val total = leaves.sumOf { it.reader.maxDoc }.toDouble()
            docs.associateWith { total }
        }
        is DoubleValuesSource.NumDocs -> {
            val total = leaves.sumOf { it.reader.numDocs }.toDouble()
            docs.associateWith { total }
        }
        is DoubleValuesSource.DocFreq -> {
            val df = termDocFreq(source.field, source.term).toDouble()
            docs.associateWith { df }
        }
        is DoubleValuesSource.TermFreq -> termFreqValues(source.field, source.term, docs)
        is DoubleValuesSource.Feature -> featureValues(source.field, source.featureName, docs)
        is DoubleValuesSource.TotalTermFreq -> {
            val ttf = termTotalFreq(source.field, source.term).toDouble()
            docs.associateWith { ttf }
        }
        is DoubleValuesSource.SumTotalTermFreq -> {
            val sumTtf = fieldSumTotalTermFreq(source.field).toDouble()
            docs.associateWith { sumTtf }
        }
        is DoubleValuesSource.FloatVectorSimilarity -> floatVectorSimilarityValues(source, docs)
        is DoubleValuesSource.ByteVectorSimilarity -> byteVectorSimilarityValues(source, docs)
        is FloatVectorSimilarityValuesSource -> vectorSimilaritySourceValues({ ctx -> source.getValues(ctx) }, docs)
        is FullPrecisionFloatVectorSimilarityValuesSource -> vectorSimilaritySourceValues({ ctx -> source.getValues(ctx) }, docs)
        is ByteVectorSimilarityValuesSource -> vectorSimilaritySourceValues({ ctx -> source.getValues(ctx) }, docs)
        is Float16VectorSimilarityValuesSource -> vectorSimilaritySourceValues({ ctx -> source.getValues(ctx) }, docs)
        is FullPrecisionFloat16VectorSimilarityValuesSource -> vectorSimilaritySourceValues({ ctx -> source.getValues(ctx) }, docs)
        is DoubleValuesSource.LateInteraction -> lateInteractionValues(source, docs, defaultMissingZero)
        is DoubleValuesSource.MultiplicativeBoost -> {
            requireNotNull(scores) { "this DoubleValuesSource needs scores, and none are available here" }
            val boost = values(source.boost, docs, scores)
            docs.associateWith { scores.getValue(it).toFloat().toDouble() * (boost[it] ?: 1.0) }
        }
        is DoubleValuesSource.ExpressionValues -> {
            val inputs = source.sources.map { values(it, docs, scores) }
            val args = DoubleArray(inputs.size)
            docs.associateWith { doc ->
                for (i in inputs.indices) args[i] = inputs[i][doc] ?: 0.0
                source.expression.evaluate(args)
            }
        }
        is DoubleValuesSource.QueryBoost -> {
            val q = scoreQuery(source.query)
            docs.associateWith { if (it in q) source.boost.toDouble() else 1.0 }
        }
        is DoubleValuesSource.FromValueSource -> fromValueSourceValues(source.valueSource, docs, defaultMissingZero)
        is DoubleValuesSource.NumDeletedDocs -> {
            val v = leaves.sumOf { it.reader.maxDoc - it.reader.numDocs }.toDouble()
            docs.associateWith { v }
        }
        is DoubleValuesSource.SumDocFreq -> {
            var total = 0L
            for (ctx in leaves) {
                val te = ctx.reader.terms(source.field)?.iterator() ?: continue
                while (te.next() != null) {
                    total += te.docFreq().toLong()
                }
            }
            val v = total.toDouble()
            docs.associateWith { v }
        }
        is DoubleValuesSource.DocCount -> {
            var total = 0L
            for (ctx in leaves) {
                val dc = ctx.reader.terms(source.field)?.docCount() ?: -1
                if (dc > 0) total += dc.toLong()
            }
            val v = total.toDouble()
            docs.associateWith { v }
        }
        is DoubleValuesSource.DecodedField -> decodedFieldValues(source, docs, defaultMissingZero)
        is DoubleValuesSource.FromLongValuesSource -> fromLongSourceValues(source.source, docs, scores, defaultMissingZero)
    }

    private fun decodedFieldValues(
        source: DoubleValuesSource.DecodedField,
        docs: List<Int>,
        defaultMissingZero: Boolean,
    ): Map<Int, Double> {
        val result = HashMap<Int, Double>()
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val dv = ctx.reader.numericDocValues(source.field)
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                if (dv != null && dv.advanceExact(doc - ctx.docBase)) {
                    result[doc] = source.decoder(dv.longValue())
                } else if (defaultMissingZero) {
                    result[doc] = 0.0
                }
            }
        }
        return result
    }

    private fun fromLongSourceValues(
        source: LongValuesSource,
        docs: List<Int>,
        scores: Map<Int, Double>?,
        defaultMissingZero: Boolean,
    ): Map<Int, Double> = when (source) {
        is LongValuesSource.Constant -> docs.associateWith { source.value.toDouble() }
        is LongValuesSource.Field -> {
            val result = HashMap<Int, Double>()
            var i = 0
            for (ctx in leaves) {
                val end = ctx.docBase + ctx.reader.maxDoc
                while (i < docs.size && docs[i] < ctx.docBase) i++
                val dv = ctx.reader.numericDocValues(source.field)
                while (i < docs.size && docs[i] < end) {
                    val doc = docs[i++]
                    if (dv != null && dv.advanceExact(doc - ctx.docBase)) {
                        result[doc] = dv.longValue().toDouble()
                    } else if (defaultMissingZero) {
                        result[doc] = 0.0
                    }
                }
            }
            result
        }
        is LongValuesSource.SumTotalTermFreq -> {
            val sumTtf = fieldSumTotalTermFreq(source.field).toDouble()
            docs.associateWith { sumTtf }
        }
        is LongValuesSource.FromValueSource -> fromValueSourceValues(source.valueSource, docs, defaultMissingZero)
        is LongValuesSource.FromDoubleValuesSource -> {
            val vals = values(source.source, docs, scores, defaultMissingZero)
            vals.mapValues { (_, v) ->
                if (source.sortable) com.oddlyclever.kucene.store.NumericUtils.doubleToSortableLong(v).toDouble()
                else v.toLong().toDouble()
            }
        }
    }

    private fun fromValueSourceValues(
        vs: ValueSource,
        docs: List<Int>,
        defaultMissingZero: Boolean,
    ): Map<Int, Double> {
        val out = HashMap<Int, Double>(docs.size * 2)
        val context: MutableMap<Any, Any> = if (searcher != null) {
            ValueSource.newContext(searcher).also { vs.createWeight(it, searcher) }
        } else {
            mutableMapOf()
        }
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            if (i >= docs.size || docs[i] >= end) continue
            val fv = vs.getValues(context, ctx)
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                val local = doc - ctx.docBase
                if (fv.exists(local)) {
                    out[doc] = fv.doubleVal(local)
                } else if (defaultMissingZero) {
                    out[doc] = 0.0
                }
            }
        }
        return out
    }

    private inline fun combineAllPresent(
        sources: List<DoubleValuesSource>,
        docs: List<Int>,
        scores: Map<Int, Double>?,
        defaultMissingZero: Boolean,
        combine: (FloatArray) -> Double,
    ): Map<Int, Double> {
        val inputs = sources.map { values(it, docs, scores, defaultMissingZero) }
        val buf = FloatArray(inputs.size)
        val out = HashMap<Int, Double>(docs.size * 2)
        for (d in docs) {
            var allPresent = true
            for (i in inputs.indices) {
                val v = inputs[i][d]
                if (v == null) {
                    allPresent = false
                    break
                }
                buf[i] = f32(v)
            }
            if (allPresent) out[d] = combine(buf)
        }
        return out
    }

    private fun scaleValues(
        source: DoubleValuesSource.Scale,
        docs: List<Int>,
        scores: Map<Int, Double>?,
        defaultMissingZero: Boolean,
    ): Map<Int, Double> {
        val allDocs = ArrayList<Int>()
        for (ctx in leaves) {
            for (local in 0 until ctx.reader.maxDoc) {
                allDocs.add(ctx.docBase + local)
            }
        }
        val allVals = values(source.source, allDocs, scores, false)
        var minVal = Float.POSITIVE_INFINITY
        var maxVal = Float.NEGATIVE_INFINITY
        for (raw in allVals.values) {
            val v = f32(raw)
            if ((v.toRawBits() and (0xFF shl 23)) == (0xFF shl 23)) continue
            if (v < minVal) minVal = v
            if (v > maxVal) maxVal = v
        }
        if (minVal == Float.POSITIVE_INFINITY) {
            minVal = 0.0f
            maxVal = 0.0f
        }
        val diff = f32(maxVal - minVal)
        val scale = if (diff == 0.0f) 0.0f else f32((source.targetMax - source.targetMin) / diff)
        val fallbackVals = if (defaultMissingZero) values(source.source, docs, scores, true) else allVals
        val out = HashMap<Int, Double>(docs.size * 2)
        for (d in docs) {
            val raw = fallbackVals[d] ?: continue
            val scaled = f32(f32(f32(f32(raw) - minVal) * scale) + source.targetMin)
            out[d] = scaled.toDouble()
        }
        return out
    }

    private fun termDocFreq(field: String, term: String): Long {
        var total = 0L
        for (ctx in leaves) {
            val terms = ctx.reader.terms(field) ?: continue
            val te = terms.iterator()
            if (te.seekExact(term)) {
                total += te.docFreq().toLong()
            }
        }
        return total
    }

    private fun termTotalFreq(field: String, term: String): Long {
        var total = 0L
        for (ctx in leaves) {
            val terms = ctx.reader.terms(field) ?: continue
            val te = terms.iterator()
            if (te.seekExact(term)) {
                val ttf = te.totalTermFreq()
                if (ttf >= 0L) total += ttf
            }
        }
        return total
    }

    private fun fieldSumTotalTermFreq(field: String): Long {
        var total = 0L
        for (ctx in leaves) {
            val terms = ctx.reader.terms(field) ?: continue
            val sum = terms.sumTotalTermFreq()
            if (sum >= 0L) total += sum
        }
        return total
    }

    private fun termFreqValues(field: String, term: String, docs: List<Int>): Map<Int, Double> {
        val out = HashMap<Int, Double>(docs.size * 2)
        for (d in docs) out[d] = 0.0
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            if (i >= docs.size || docs[i] >= end) continue
            val te = ctx.reader.terms(field)?.iterator()
            val pe = if (te != null && te.seekExact(term)) te.postings(PostingsEnum.FREQS) else null
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                if (pe != null) {
                    val local = doc - ctx.docBase
                    val at = if (pe.docID() < local) pe.advance(local) else pe.docID()
                    if (at == local) {
                        out[doc] = pe.freq().toDouble()
                    }
                }
            }
        }
        return out
    }

    private fun featureValues(field: String, featureName: String, docs: List<Int>): Map<Int, Double> {
        val out = HashMap<Int, Double>(docs.size * 2)
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            if (i >= docs.size || docs[i] >= end) continue
            val te = ctx.reader.terms(field)?.iterator()
            val pe = if (te != null && te.seekExact(featureName)) te.postings(PostingsEnum.FREQS) else null
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                if (pe != null) {
                    val local = doc - ctx.docBase
                    val at = if (pe.docID() < local) pe.advance(local) else pe.docID()
                    if (at == local) {
                        out[doc] = FeatureQuery.decode(pe.freq().toFloat()).toDouble()
                    }
                }
            }
        }
        return out
    }

    private fun floatVectorSimilarityValues(
        source: DoubleValuesSource.FloatVectorSimilarity,
        docs: List<Int>,
    ): Map<Int, Double> {
        val out = HashMap<Int, Double>(docs.size * 2)
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val vv = ctx.reader.floatVectorValues(source.field)
            val docToOrd = if (vv != null) {
                HashMap<Int, Int>(vv.size() * 2).also { map ->
                    for (ord in 0 until vv.size()) map[vv.ordToDoc(ord)] = ord
                }
            } else {
                null
            }
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                val ord = docToOrd?.get(doc - ctx.docBase)
                out[doc] = if (vv != null && ord != null) {
                    val vec = vv.vectorValue(ord)
                    require(vec.size == source.queryVector.size) {
                        "Vectors must have the same length (${source.queryVector.size} vs ${vec.size})"
                    }
                    VectorScores.score(source.similarity, source.queryVector, vec).toDouble()
                } else {
                    0.0
                }
            }
        }
        return out
    }

    private fun byteVectorSimilarityValues(
        source: DoubleValuesSource.ByteVectorSimilarity,
        docs: List<Int>,
    ): Map<Int, Double> {
        val out = HashMap<Int, Double>(docs.size * 2)
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val vv = ctx.reader.byteVectorValues(source.field)
            val docToOrd = if (vv != null) {
                HashMap<Int, Int>(vv.size() * 2).also { map ->
                    for (ord in 0 until vv.size()) map[vv.ordToDoc(ord)] = ord
                }
            } else {
                null
            }
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                val ord = docToOrd?.get(doc - ctx.docBase)
                out[doc] = if (vv != null && ord != null) {
                    val vec = vv.vectorValue(ord)
                    require(vec.size == source.queryVector.size) {
                        "Vectors must have the same length (${source.queryVector.size} vs ${vec.size})"
                    }
                    VectorScores.score(source.similarity, source.queryVector, vec).toDouble()
                } else {
                    0.0
                }
            }
        }
        return out
    }

    private fun vectorSimilaritySourceValues(
        provider: (LeafReaderContext) -> DoubleValues,
        docs: List<Int>,
    ): Map<Int, Double> {
        val out = HashMap<Int, Double>(docs.size * 2)
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val dv = provider(ctx)
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                if (dv.advanceExact(doc - ctx.docBase)) {
                    out[doc] = dv.doubleValue()
                }
            }
        }
        return out
    }

    private fun multiValuedFieldValues(
        source: DoubleValuesSource.MultiValuedField,
        docs: List<Int>,
        defaultMissingZero: Boolean,
    ): Map<Int, Double> {
        val result = HashMap<Int, Double>(docs.size * 2)
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val dv = ctx.reader.sortedNumericDocValues(source.field)
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                val arr = if (dv != null && dv.advanceExact(doc - ctx.docBase)) dv.longValues() else null
                if (arr != null && arr.isNotEmpty()) {
                    val raw = if (source.selector == SortedNumericSelector.Min) arr.first() else arr.last()
                    result[doc] = when (source.type) {
                        NumericSortType.Long -> raw.toDouble()
                        NumericSortType.Int -> raw.toInt().toDouble()
                        NumericSortType.Double -> Double.fromBits(raw xor ((raw shr 63) and 0x7fffffffffffffffL))
                        NumericSortType.Float -> raw.toInt().let { Float.fromBits(it xor ((it shr 31) and 0x7fffffff)) }.toDouble()
                    }
                } else if (defaultMissingZero) {
                    result[doc] = 0.0
                }
            }
        }
        return result
    }

    private fun resolveTfidfSimilarity(field: String): Similarity =
        resolveTfidfSimilarity(similarity, field)

    private fun normValues(field: String, docs: List<Int>): Map<Int, Double> {
        val resolved = resolveTfidfSimilarity(field)
        val simScorer = resolved.scorer(
            1f,
            CollectionStatistics(field, 1, 1, 1, 1),
            listOf(TermStatistics("bogus", 1, 1)),
        )
        val out = HashMap<Int, Double>(docs.size * 2)
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val norms = ctx.reader.norms(field)
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                val norm = if (norms != null && norms.advanceExact(doc - ctx.docBase)) norms.longValue() else 1L
                out[doc] = simScorer.score(1f, norm).toDouble()
            }
        }
        return out
    }

    private fun joinDocFreqValues(field: String, queryField: String, docs: List<Int>): Map<Int, Double> {
        val dfCache = HashMap<String, Double>()
        val out = HashMap<Int, Double>(docs.size * 2)
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val dv = ctx.reader.sortedDocValues(field)
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                if (dv != null && dv.advanceExact(doc - ctx.docBase)) {
                    val term = dv.stringValue()
                    out[doc] = dfCache.getOrPut(term) { termDocFreq(queryField, term).toDouble() }
                } else {
                    out[doc] = 0.0
                }
            }
        }
        return out
    }

    private fun isTruthy(v: Double?): Boolean = v != null && !v.isNaN() && f32(v) != 0.0f

    private fun fieldValues(
        source: DoubleValuesSource.Field,
        docs: List<Int>,
        defaultMissingZero: Boolean = false,
    ): Map<Int, Double> {
        val result = HashMap<Int, Double>()
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val dv = ctx.reader.numericDocValues(source.field)
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                if (dv != null && dv.advanceExact(doc - ctx.docBase)) {
                    val raw = dv.longValue()
                    result[doc] = when (source.decoding) {
                        DoubleValuesSource.FieldDecoding.LongValue -> raw.toDouble()
                        DoubleValuesSource.FieldDecoding.DoubleBits -> Double.fromBits(raw)
                        DoubleValuesSource.FieldDecoding.FloatBits -> Float.fromBits(raw.toInt()).toDouble()
                    }
                } else if (defaultMissingZero) {
                    result[doc] = 0.0
                }
            }
        }
        return result
    }

    private fun lateInteractionValues(
        source: DoubleValuesSource.LateInteraction,
        docs: List<Int>,
        defaultMissingZero: Boolean = false,
    ): Map<Int, Double> {
        val result = HashMap<Int, Double>()
        val qVec = source.queryVector
        var i = 0
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            while (i < docs.size && docs[i] < ctx.docBase) i++
            val bdv = ctx.reader.binaryDocValues(source.field)
            while (i < docs.size && docs[i] < end) {
                val doc = docs[i++]
                if (bdv != null && bdv.advanceExact(doc - ctx.docBase)) {
                    val docVec = LateInteractionField.decode(bdv.binaryValue())
                    result[doc] = source.scoreFunction.compare(qVec, docVec, source.similarity).toDouble()
                } else if (defaultMissingZero) {
                    result[doc] = 0.0
                }
            }
        }
        return result
    }

    /** [FunctionQuery] scores over all live documents, each `max(0f, value.toFloat() * boost)`. */
    fun functionQuery(query: FunctionQuery, boost: Float = 1f): Map<Int, Double> {
        val docs = liveDocIds()
        if (docs.isEmpty()) return emptyMap()
        val evaluated = values(query.source, docs, null, defaultMissingZero = true)
        val out = HashMap<Int, Double>(docs.size * 2)
        for (doc in docs) {
            val raw = evaluated[doc]
            val f = raw?.let { f32(it) } ?: 0.0f
            out[doc] = if (f >= 0.0f) f32(boost * f).toDouble() else 0.0
        }
        return out
    }

    /** [FunctionScoreQuery] scores, each `(float) (value * boost)`, or `0` for a missing, negative or NaN value. */
    fun functionScores(query: FunctionScoreQuery, boost: Float = 1f): Map<Int, Double> {
        val inner = scoreQuery(query.query)
        if (inner.isEmpty()) return emptyMap()
        val values = values(query.source, inner.keys.sorted(), inner)
        return inner.keys.associateWith { doc ->
            val v = values[doc]
            if (v != null && v >= 0) (v * boost).toFloat().toDouble() else 0.0
        }
    }

    /** Live documents whose value passes [FunctionMatchQuery.filter], each scoring `1.0`. */
    fun functionMatch(query: FunctionMatchQuery): Map<Int, Double> {
        val docs = liveDocIds()
        return values(query.source, docs, null).filterValues { query.filter(it) }.mapValues { 1.0 }
    }

    /** Live documents whose [FunctionRangeQuery.source] value falls inside the bounds in `Double` precision, scored by `value.toFloat().toDouble()`. */
    fun functionRange(query: FunctionRangeQuery): Map<Int, Double> {
        val docs = liveDocIds()
        val lower = query.lowerVal ?: Double.NEGATIVE_INFINITY
        val upper = query.upperVal ?: Double.POSITIVE_INFINITY
        val evaluated = values(query.source, docs, null)
        val result = LinkedHashMap<Int, Double>()
        for ((doc, value) in evaluated) {
            val passLower = if (query.includeLower) value >= lower else value > lower
            val passUpper = if (query.includeUpper) value <= upper else value < upper
            if (passLower && passUpper) {
                result[doc] = value.toFloat().toDouble()
            }
        }
        return result
    }

    /** Every global doc id of [ctx]'s segment, ascending. */
    private fun segmentDocIds(ctx: LeafReaderContext): List<Int> = (ctx.docBase until ctx.docBase + ctx.reader.maxDoc).toList()

    /** [FunctionQuery] scores for one segment, keyed by segment-local doc id; see [functionQuery]. */
    fun functionQueryLeaf(query: FunctionQuery, boost: Float, ctx: LeafReaderContext): Map<Int, Float> {
        val docs = segmentDocIds(ctx)
        if (docs.isEmpty()) return emptyMap()
        val evaluated = values(query.source, docs, null, defaultMissingZero = true)
        val out = HashMap<Int, Float>(docs.size * 2)
        for (doc in docs) {
            val f = evaluated[doc]?.let { f32(it) } ?: 0.0f
            out[doc - ctx.docBase] = if (f >= 0.0f) f32(boost * f) else 0.0f
        }
        return out
    }

    /** [FunctionScoreQuery] scores for one segment over [inner]'s matches and scores there; see [functionScores]. */
    fun functionScoresLeaf(query: FunctionScoreQuery, boost: Float, ctx: LeafReaderContext, inner: Weight): Map<Int, Float> {
        val scorer = inner.scorer(ctx) ?: return emptyMap()
        val innerScores = LinkedHashMap<Int, Double>()
        val it = scorer.iterator()
        val twoPhase = scorer.twoPhaseIterator()
        while (true) {
            val d = it.nextDoc()
            if (d == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
            if (twoPhase == null || twoPhase.matches()) innerScores[ctx.docBase + d] = scorer.score().toDouble()
        }
        if (innerScores.isEmpty()) return emptyMap()
        val values = values(query.source, innerScores.keys.toList(), innerScores)
        val out = HashMap<Int, Float>(innerScores.size * 2)
        for (doc in innerScores.keys) {
            val v = values[doc]
            out[doc - ctx.docBase] = if (v != null && v >= 0) (v * boost).toFloat() else 0.0f
        }
        return out
    }

    /** [FunctionMatchQuery] matches for one segment, as segment-local doc ids. */
    fun functionMatchLeaf(query: FunctionMatchQuery, ctx: LeafReaderContext): Sequence<Int> =
        values(query.source, segmentDocIds(ctx), null).filterValues { query.filter(it) }.keys.map { it - ctx.docBase }.asSequence()

    /** [FunctionRangeQuery] scores for one segment, keyed by segment-local doc id; see [functionRange]. */
    fun functionRangeLeaf(query: FunctionRangeQuery, boost: Float, ctx: LeafReaderContext): Map<Int, Float> {
        val lower = query.lowerVal ?: Double.NEGATIVE_INFINITY
        val upper = query.upperVal ?: Double.POSITIVE_INFINITY
        val out = HashMap<Int, Float>()
        for ((doc, value) in values(query.source, segmentDocIds(ctx), null)) {
            val passLower = if (query.includeLower) value >= lower else value > lower
            val passUpper = if (query.includeUpper) value <= upper else value < upper
            if (passLower && passUpper) out[doc - ctx.docBase] = if (boost == 1f) value.toFloat() else (value.toFloat().toDouble() * boost).toFloat()
        }
        return out
    }

    private fun liveDocIds(): List<Int> {
        val docs = ArrayList<Int>()
        for (ctx in leaves) {
            val live = ctx.reader.liveDocs
            for (local in 0 until ctx.reader.maxDoc) if (live == null || live.get(local)) docs += ctx.docBase + local
        }
        return docs
    }

    private fun f32(x: Double): Float = Float.fromBits(x.toFloat().toRawBits())
    private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())
}
