package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Constant index-wide `maxDoc` [ValueSource], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.MaxDocValueSource`.
 */
public open class MaxDocValueSource : ValueSource() {
    /** Returns the short name (`maxdoc`). */
    public open fun name(): String = "maxdoc"

    override fun description(): String = "${name()}()"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        context["searcher"] = searcher
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val searcher = context["searcher"] as? IndexSearcher
        val maxDoc = searcher?.reader?.maxDoc ?: readerContext.reader.maxDoc
        return object : IntDocValues(this@MaxDocValueSource) {
            override fun intVal(doc: Int): Int = maxDoc
        }
    }

    override fun equals(other: Any?): Boolean =
        other is MaxDocValueSource && this::class == other::class

    override fun hashCode(): Int = MaxDocValueSource::class.hashCode()
}

/**
 * Constant index-wide live `numDocs` [ValueSource], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.NumDocsValueSource`.
 */
public open class NumDocsValueSource : ValueSource() {
    /** Returns the short name (`numdocs`). */
    public open fun name(): String = "numdocs"

    override fun description(): String = "${name()}()"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val searcher = context["searcher"] as? IndexSearcher
        val numDocs = searcher?.reader?.numDocs ?: readerContext.reader.numDocs
        return object : IntDocValues(this@NumDocsValueSource) {
            override fun intVal(doc: Int): Int = numDocs
        }
    }

    override fun equals(other: Any?): Boolean =
        other is NumDocsValueSource && this::class == other::class

    override fun hashCode(): Int = NumDocsValueSource::class.hashCode()
}

/**
 * Constant corpus document-frequency [ValueSource] for `[field]:[valStr]`, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.DocFreqValueSource`.
 */
public open class DocFreqValueSource(
    protected val field: String,
    protected val valStr: String,
    protected val indexedField: String = field,
    protected val indexedVal: String = valStr,
) : ValueSource() {
    /** Convenience constructor when indexed field and display field/term coincide. */
    public constructor(field: String, term: String) : this(field, term, field, term)

    /** Returns the short function name (`docfreq`). */
    public open fun name(): String = "docfreq"

    override fun description(): String = "${name()}($field,$valStr)"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        context["searcher"] = searcher
    }

    protected fun resolveLeaves(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): List<LeafReaderContext> =
        (context["searcher"] as? IndexSearcher)?.leaves ?: listOf(readerContext)

    protected fun computeDocFreq(leaves: List<LeafReaderContext>): Int {
        var df = 0
        for (leaf in leaves) {
            val te = leaf.reader.terms(indexedField)?.iterator() ?: continue
            if (te.seekExact(indexedVal)) {
                df += te.docFreq()
            }
        }
        return df
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val df = computeDocFreq(resolveLeaves(context, readerContext))
        return object : IntDocValues(this@DocFreqValueSource) {
            override fun intVal(doc: Int): Int = df
        }
    }

    override fun hashCode(): Int =
        31 * (31 * field.hashCode() + indexedField.hashCode()) + indexedVal.hashCode() + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as DocFreqValueSource
        return indexedField == other.indexedField &&
            indexedVal == other.indexedVal &&
            field == other.field &&
            valStr == other.valStr
    }
}

/**
 * Per-document term-frequency [ValueSource] for `[field]:[valStr]`, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.TermFreqValueSource`.
 */
public open class TermFreqValueSource(
    field: String,
    valStr: String,
    indexedField: String = field,
    indexedVal: String = valStr,
) : DocFreqValueSource(field, valStr, indexedField, indexedVal) {
    /** Convenience constructor when indexed field and display field/term coincide. */
    public constructor(field: String, term: String) : this(field, term, field, term)

    override fun name(): String = "termfreq"

    protected fun openFreqMap(readerContext: LeafReaderContext): Map<Int, Int> {
        val te = readerContext.reader.terms(indexedField)?.iterator() ?: return emptyMap()
        if (!te.seekExact(indexedVal)) return emptyMap()
        val pe = te.postings(PostingsEnum.FREQS)
        val map = HashMap<Int, Int>()
        while (true) {
            val doc = pe.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            map[doc] = pe.freq()
        }
        return map
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val freqs = openFreqMap(readerContext)
        return object : IntDocValues(this@TermFreqValueSource) {
            override fun intVal(doc: Int): Int = freqs[doc] ?: 0
        }
    }
}

/**
 * Similarity term-frequency factor `similarity.tf(freq)` [ValueSource], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.TFValueSource`.
 */
public open class TFValueSource(
    field: String,
    valStr: String,
    indexedField: String = field,
    indexedVal: String = valStr,
) : TermFreqValueSource(field, valStr, indexedField, indexedVal) {
    /** Convenience constructor when indexed field and display field/term coincide. */
    public constructor(field: String, term: String) : this(field, term, field, term)

    override fun name(): String = "tf"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val searcher = context["searcher"] as? IndexSearcher
        val tfidf = resolveTfidfSimilarity(searcher?.similarity ?: BM25Similarity(), indexedField)
        val freqs = openFreqMap(readerContext)
        return object : FloatDocValues(this@TFValueSource) {
            override fun floatVal(doc: Int): Float {
                val freq = freqs[doc] ?: 0
                return when (tfidf) {
                    is ClassicSimilarity -> sqrt(freq.toDouble()).toFloat()
                    is SweetSpotSimilarity -> tfidf.tf(freq.toFloat())
                    else -> throw UnsupportedOperationException("requires ClassicSimilarity or SweetSpotSimilarity")
                }
            }
        }
    }
}

/**
 * Inverse document frequency `similarity.idf(df, maxDoc)` [ValueSource], matching Apache
 * Lucene's `org.apache.lucene.queries.function.valuesource.IDFValueSource`.
 */
public open class IDFValueSource(
    field: String,
    valStr: String,
    indexedField: String = field,
    indexedVal: String = valStr,
) : DocFreqValueSource(field, valStr, indexedField, indexedVal) {
    /** Convenience constructor when indexed field and display field/term coincide. */
    public constructor(field: String, term: String) : this(field, term, field, term)

    override fun name(): String = "idf"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val searcher = context["searcher"] as? IndexSearcher
        resolveTfidfSimilarity(searcher?.similarity ?: BM25Similarity(), indexedField)
        val leaves = resolveLeaves(context, readerContext)
        val maxDoc = searcher?.reader?.maxDoc ?: leaves.sumOf { it.reader.maxDoc }
        val df = computeDocFreq(leaves)
        val idf = (ln((maxDoc + 1) / (df + 1).toDouble()) + 1.0).toFloat()
        return object : FloatDocValues(this@IDFValueSource) {
            override fun floatVal(doc: Int): Float = idf
        }
    }
}

/**
 * Constant corpus-wide total term frequency [ValueSource] for `[field]:[valStr]`, matching
 * Apache Lucene's `org.apache.lucene.queries.function.valuesource.TotalTermFreqValueSource`.
 */
public open class TotalTermFreqValueSource(
    protected val field: String,
    protected val valStr: String,
    protected val indexedField: String = field,
    protected val indexedVal: String = valStr,
) : ValueSource() {
    /** Convenience constructor when indexed field and display field/term coincide. */
    public constructor(field: String, term: String) : this(field, term, field, term)

    /** Returns the short function name (`totaltermfreq`). */
    public open fun name(): String = "totaltermfreq"

    override fun description(): String = "${name()}($field,$valStr)"

    private fun computeTotalTermFreq(leaves: List<LeafReaderContext>): Long {
        var total = 0L
        for (leaf in leaves) {
            val te = leaf.reader.terms(indexedField)?.iterator() ?: continue
            if (te.seekExact(indexedVal)) {
                val ttf = te.totalTermFreq()
                if (ttf > 0L) total += ttf
            }
        }
        return total
    }

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        context[this] = computeTotalTermFreq(searcher.leaves)
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val total = (context[this] as? Long)
            ?: computeTotalTermFreq((context["searcher"] as? IndexSearcher)?.leaves ?: listOf(readerContext))
        return object : LongDocValues(this@TotalTermFreqValueSource) {
            override fun longVal(doc: Int): Long = total
        }
    }

    override fun hashCode(): Int =
        31 * (31 * field.hashCode() + indexedField.hashCode()) + indexedVal.hashCode() + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as TotalTermFreqValueSource
        return indexedField == other.indexedField &&
            indexedVal == other.indexedVal &&
            field == other.field &&
            valStr == other.valStr
    }
}

/**
 * Constant field-wide `sumTotalTermFreq` [ValueSource] for [indexedField], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.SumTotalTermFreqValueSource`.
 */
public open class SumTotalTermFreqValueSource(
    protected val indexedField: String,
) : ValueSource() {
    /** Returns the short function name (`sumtotaltermfreq`). */
    public open fun name(): String = "sumtotaltermfreq"

    override fun description(): String = "${name()}($indexedField)"

    private fun computeSum(leaves: List<LeafReaderContext>): Long {
        var total = 0L
        for (leaf in leaves) {
            val sum = leaf.reader.terms(indexedField)?.sumTotalTermFreq() ?: -1L
            if (sum > 0L) total += sum
        }
        return total
    }

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        context[this] = computeSum(searcher.leaves)
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val total = (context[this] as? Long)
            ?: computeSum((context["searcher"] as? IndexSearcher)?.leaves ?: listOf(readerContext))
        return object : LongDocValues(this@SumTotalTermFreqValueSource) {
            override fun longVal(doc: Int): Long = total
        }
    }

    override fun hashCode(): Int = 31 * indexedField.hashCode() + name().hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as SumTotalTermFreqValueSource
        return indexedField == other.indexedField
    }
}

/**
 * Field length normalization [ValueSource] decoding segment norms through a TF-IDF similarity,
 * matching Apache Lucene's `org.apache.lucene.queries.function.valuesource.NormValueSource`.
 */
public open class NormValueSource(
    protected val field: String,
) : ValueSource() {
    /** Returns the short function name (`norm`). */
    public open fun name(): String = "norm"

    override fun description(): String = "${name()}($field)"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        context["searcher"] = searcher
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val searcher = context["searcher"] as? IndexSearcher
        val tfidf = resolveTfidfSimilarity(searcher?.similarity ?: BM25Similarity(), field)
        val simScorer = tfidf.scorer(
            1f,
            CollectionStatistics(field, 1, 1, 1, 1),
            listOf(TermStatistics("bogus", 1, 1)),
        )
        var norms: NumericDocValues? = readerContext.reader.norms(field)
        var lastDoc = -1
        var lastExists = false
        var lastVal = 0f
        fun advanceTo(doc: Int): Boolean {
            val n = norms ?: return false
            if (doc == lastDoc) return lastExists
            if (doc < lastDoc) {
                norms = readerContext.reader.norms(field)
            }
            val current = norms ?: return false
            lastDoc = doc
            lastExists = current.advanceExact(doc)
            lastVal = if (lastExists) simScorer.score(1f, current.longValue()) else 0f
            return lastExists
        }
        return object : FloatDocValues(this@NormValueSource) {
            override fun exists(doc: Int): Boolean = advanceTo(doc)

            override fun floatVal(doc: Int): Float =
                if (advanceTo(doc)) lastVal else 0f
        }
    }

    override fun hashCode(): Int = NormValueSource::class.hashCode() + field.hashCode()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is NormValueSource) return false
        return field == other.field
    }
}

/**
 * Evaluates each document's sorted doc-value string in [field] and returns its document frequency
 * in [qfield], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.JoinDocFreqValueSource`.
 */
public open class JoinDocFreqValueSource(
    field: String,
    protected val qfield: String,
) : FieldCacheSource(field) {
    override fun description(): String = "$NAME($field:$qfield)"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val leaves = (context["searcher"] as? IndexSearcher)?.leaves ?: listOf(readerContext)
        val dfCache = HashMap<String, Int>()
        fun lookupDf(term: String): Int = dfCache.getOrPut(term) {
            var df = 0
            for (leaf in leaves) {
                val te = leaf.reader.terms(qfield)?.iterator() ?: continue
                if (te.seekExact(term)) {
                    df += te.docFreq()
                }
            }
            df
        }
        var sorted: SortedDocValues = DocValues.getSorted(readerContext.reader, field)
        var lastDoc = -1
        var lastExists = false
        var lastDf = 0
        fun advanceTo(doc: Int): Boolean {
            if (doc == lastDoc) return lastExists
            if (doc < lastDoc) {
                sorted = DocValues.getSorted(readerContext.reader, field)
            }
            lastDoc = doc
            lastExists = sorted.advanceExact(doc)
            lastDf = if (lastExists) lookupDf(sorted.stringValue()) else 0
            return lastExists
        }
        return object : IntDocValues(this@JoinDocFreqValueSource) {
            override fun exists(doc: Int): Boolean = advanceTo(doc)

            override fun intVal(doc: Int): Int =
                if (advanceTo(doc)) lastDf else 0
        }
    }

    override fun equals(other: Any?): Boolean {
        if (!super.equals(other)) return false
        other as JoinDocFreqValueSource
        return qfield == other.qfield
    }

    override fun hashCode(): Int = 31 * super.hashCode() + qfield.hashCode()

    public companion object {
        /** Function prefix used in [description]. */
        public const val NAME: String = "joindf"
    }
}

/**
 * Evaluates a wrapped [query] per document, returning its relevance score when matched or
 * [defaultValue] otherwise, matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.QueryValueSource`.
 */
public open class QueryValueSource(
    public val query: Query,
    public val defaultValue: Float,
) : ValueSource() {
    override fun description(): String = "query($query,def=$defaultValue)"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        context[this] = searcher.scoreQuery(query)
        context["searcher"] = searcher
    }

    @Suppress("UNCHECKED_CAST")
    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val scores = (context[this] as? Map<Int, Double>) ?: run {
            val searcher = (context["searcher"] as? IndexSearcher) ?: IndexSearcher(
                object : IndexReader() {
                    private val single = listOf(LeafReaderContext(readerContext.reader, 0, 0))
                    override fun leaves(): List<LeafReaderContext> = single
                    override fun doClose() {}
                },
            )
            searcher.scoreQuery(query).also { context[this] = it }
        }
        val docBase = if (context[this] != null && (context["searcher"] != null)) readerContext.docBase else {
            readerContext.docBase
        }
        return object : FloatDocValues(this@QueryValueSource) {
            override fun exists(doc: Int): Boolean = (docBase + doc) in scores

            override fun floatVal(doc: Int): Float =
                scores[docBase + doc]?.toFloat() ?: defaultValue

            override fun objectVal(doc: Int): Any? =
                if (exists(doc)) floatVal(doc) else null

            override fun toString(doc: Int): String =
                "query($query,def=$defaultValue)=${floatVal(doc)}"
        }
    }

    override fun hashCode(): Int =
        31 * query.hashCode() + defaultValue.toRawBits()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is QueryValueSource) return false
        return defaultValue == other.defaultValue && query == other.query
    }
}

private class SortedArrayDocIterator(
    private val docs: IntArray,
) : DocIdSetIterator() {
    private var idx = -1
    private var doc = -1

    override fun docID(): Int = doc

    override fun nextDoc(): Int {
        idx++
        doc = if (idx < docs.size) docs[idx] else NO_MORE_DOCS
        return doc
    }

    override fun advance(target: Int): Int {
        if (doc == NO_MORE_DOCS || doc >= target) return doc
        var lo = idx + 1
        var hi = docs.size - 1
        var ans = docs.size
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (docs[mid] >= target) {
                ans = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        idx = ans
        doc = if (ans < docs.size) docs[ans] else NO_MORE_DOCS
        return doc
    }

    override fun cost(): Long = docs.size.toLong()
}

/**
 * Indexed kNN float-vector doc-values [ValueSource] for [fieldName], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.FloatKnnVectorFieldSource`.
 */
public open class FloatKnnVectorFieldSource(
    public val fieldName: String,
) : ValueSource() {
    override fun description(): String = "floatKnnVectorField($fieldName)"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val vv = readerContext.reader.floatVectorValues(fieldName)
        val entries = if (vv != null) {
            Array(vv.size()) { ord -> vv.ordToDoc(ord) to vv.vectorValue(ord) }
                .sortedBy { it.first }
        } else {
            emptyList()
        }
        val docToVec = HashMap<Int, FloatArray>(entries.size * 2)
        val sortedDocs = IntArray(entries.size) { i ->
            docToVec[entries[i].first] = entries[i].second
            entries[i].first
        }
        val iterator = SortedArrayDocIterator(sortedDocs)
        return object : VectorFieldFunction(this@FloatKnnVectorFieldSource) {
            override fun getVectorIterator(): DocIdSetIterator = iterator

            override fun exists(doc: Int): Boolean = doc in docToVec

            override fun floatVectorVal(doc: Int): FloatArray =
                docToVec[doc] ?: FloatArray(0)

            override fun strVal(doc: Int): String =
                if (doc in docToVec) docToVec.getValue(doc).contentToString() else ""
        }
    }

    override fun equals(other: Any?): Boolean =
        other is FloatKnnVectorFieldSource && fieldName == other.fieldName

    override fun hashCode(): Int = fieldName.hashCode()
}

/**
 * Indexed kNN byte-vector doc-values [ValueSource] for [fieldName], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ByteKnnVectorFieldSource`.
 */
public open class ByteKnnVectorFieldSource(
    public val fieldName: String,
) : ValueSource() {
    override fun description(): String = "byteKnnVectorField($fieldName)"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val vv = readerContext.reader.byteVectorValues(fieldName)
        val entries = if (vv != null) {
            Array(vv.size()) { ord -> vv.ordToDoc(ord) to vv.vectorValue(ord) }
                .sortedBy { it.first }
        } else {
            emptyList()
        }
        val docToVec = HashMap<Int, ByteArray>(entries.size * 2)
        val sortedDocs = IntArray(entries.size) { i ->
            docToVec[entries[i].first] = entries[i].second
            entries[i].first
        }
        val iterator = SortedArrayDocIterator(sortedDocs)
        return object : VectorFieldFunction(this@ByteKnnVectorFieldSource) {
            override fun getVectorIterator(): DocIdSetIterator = iterator

            override fun exists(doc: Int): Boolean = doc in docToVec

            override fun byteVectorVal(doc: Int): ByteArray =
                docToVec[doc] ?: ByteArray(0)

            override fun strVal(doc: Int): String =
                if (doc in docToVec) docToVec.getValue(doc).contentToString() else ""
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ByteKnnVectorFieldSource && fieldName == other.fieldName

    override fun hashCode(): Int = fieldName.hashCode()
}

/**
 * Constant float vector [ValueSource], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ConstKnnFloatValueSource`.
 */
public open class ConstKnnFloatValueSource(
    constVector: FloatArray,
) : ValueSource() {
    private val constVector: FloatArray = constVector.copyOf()

    override fun description(): String = "const(${constVector.contentToString()})"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues = object : FunctionValues() {
        override fun floatVectorVal(doc: Int): FloatArray = constVector

        override fun strVal(doc: Int): String = constVector.contentToString()

        override fun toString(doc: Int): String = description()
    }

    override fun equals(other: Any?): Boolean =
        other is ConstKnnFloatValueSource && constVector.contentEquals(other.constVector)

    override fun hashCode(): Int = constVector.contentHashCode()
}

/**
 * Constant byte vector [ValueSource], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ConstKnnByteVectorValueSource`.
 */
public open class ConstKnnByteVectorValueSource(
    constVector: ByteArray,
) : ValueSource() {
    private val constVector: ByteArray = constVector.copyOf()

    override fun description(): String = "const(${constVector.contentToString()})"

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues = object : FunctionValues() {
        override fun byteVectorVal(doc: Int): ByteArray = constVector

        override fun strVal(doc: Int): String = constVector.contentToString()

        override fun toString(doc: Int): String = description()
    }

    override fun equals(other: Any?): Boolean =
        other is ConstKnnByteVectorValueSource && constVector.contentEquals(other.constVector)

    override fun hashCode(): Int = constVector.contentHashCode()
}

/**
 * Abstract vector-similarity [ValueSource] comparing [vector1] and [vector2] under
 * [similarityFunction], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.VectorSimilarityFunction`.
 */
public abstract class VectorSimilarityFunction(
    protected val similarityFunction: VectorSimilarityKind,
    protected val vector1: ValueSource,
    protected val vector2: ValueSource,
) : ValueSource() {
    /** Computes similarity between the vector values at [doc] from [f1] and [f2]. */
    protected abstract fun func(doc: Int, f1: FunctionValues, f2: FunctionValues): Float

    override fun description(): String =
        "vectorSimilarity($similarityFunction,${vector1.description()},${vector2.description()})"

    override fun createWeight(context: MutableMap<Any, Any>, searcher: IndexSearcher) {
        vector1.createWeight(context, searcher)
        vector2.createWeight(context, searcher)
    }

    override fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues {
        val v1 = vector1.getValues(context, readerContext)
        val v2 = vector2.getValues(context, readerContext)
        return object : FloatDocValues(this@VectorSimilarityFunction) {
            override fun exists(doc: Int): Boolean = v1.exists(doc) && v2.exists(doc)

            override fun floatVal(doc: Int): Float =
                if (exists(doc)) func(doc, v1, v2) else 0f

            override fun toString(doc: Int): String =
                "vectorSimilarity($similarityFunction,${v1.toString(doc)},${v2.toString(doc)})"
        }
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as VectorSimilarityFunction
        return similarityFunction == other.similarityFunction &&
            vector1 == other.vector1 &&
            vector2 == other.vector2
    }

    override fun hashCode(): Int {
        var h = similarityFunction.hashCode()
        h = 31 * h + vector1.hashCode()
        h = 31 * h + vector2.hashCode()
        return h
    }
}

/**
 * Float-vector similarity [ValueSource] comparing [vector1] and [vector2] using
 * [similarityFunction], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.FloatVectorSimilarityFunction`.
 */
public open class FloatVectorSimilarityFunction(
    similarityFunction: VectorSimilarityKind,
    vector1: ValueSource,
    vector2: ValueSource,
) : VectorSimilarityFunction(similarityFunction, vector1, vector2) {
    override fun func(doc: Int, f1: FunctionValues, f2: FunctionValues): Float =
        VectorScores.score(similarityFunction, f1.floatVectorVal(doc), f2.floatVectorVal(doc))
}

/**
 * Byte-vector similarity [ValueSource] comparing [vector1] and [vector2] using
 * [similarityFunction], matching Apache Lucene's
 * `org.apache.lucene.queries.function.valuesource.ByteVectorSimilarityFunction`.
 */
public open class ByteVectorSimilarityFunction(
    similarityFunction: VectorSimilarityKind,
    vector1: ValueSource,
    vector2: ValueSource,
) : VectorSimilarityFunction(similarityFunction, vector1, vector2) {
    override fun func(doc: Int, f1: FunctionValues, f2: FunctionValues): Float =
        VectorScores.score(similarityFunction, f1.byteVectorVal(doc), f2.byteVectorVal(doc))
}
