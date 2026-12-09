package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValues
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.TwoPhaseIterator

/**
 * Abstract factory instantiating per-segment [FunctionValues] for scoring, filtering, and
 * function queries, matching Apache Lucene's `org.apache.lucene.queries.function.ValueSource`.
 */
public abstract class ValueSource {
    /**
     * Returns [FunctionValues] evaluated against [readerContext], sharing any state prepared by
     * [createWeight] inside [context].
     */
    public abstract fun getValues(
        context: MutableMap<Any, Any>,
        readerContext: LeafReaderContext,
    ): FunctionValues

    /** Returns a human-readable description of this value source and its parameters. */
    public abstract fun description(): String

    override fun toString(): String = description()

    /**
     * Prepares segment-independent weight/statistics in [context] using [searcher] before per-leaf
     * evaluation.
     */
    public open fun createWeight(
        context: MutableMap<Any, Any>,
        searcher: IndexSearcher,
    ) {
    }

    /** Returns a [SortField] sorting documents by this value source, descending if [reverse]. */
    public open fun getSortField(reverse: Boolean): SortField =
        SortField.Values(asDoubleValuesSource(), reverse)

    /** Adapts this [ValueSource] as a [DoubleValuesSource]. */
    public fun asDoubleValuesSource(): DoubleValuesSource =
        DoubleValuesSource.FromValueSource(this)

    /** Adapts this [ValueSource] as a [LongValuesSource]. */
    public fun asLongValuesSource(): LongValuesSource =
        LongValuesSource.FromValueSource(this)

    abstract override fun equals(other: Any?): Boolean

    abstract override fun hashCode(): Int

    public companion object {
        /** Creates a new shared weight context map associated with [searcher]. */
        public fun newContext(searcher: IndexSearcher): MutableMap<Any, Any> =
            mutableMapOf("searcher" to searcher)

        /** Wraps a [DoubleValuesSource] as a [ValueSource]. */
        public fun fromDoubleValuesSource(inSource: DoubleValuesSource): ValueSource =
            FromDoubleValuesSource(inSource)
    }

    private class FromDoubleValuesSource(
        private val inner: DoubleValuesSource,
    ) : ValueSource() {
        override fun getValues(
            context: MutableMap<Any, Any>,
            readerContext: LeafReaderContext,
        ): FunctionValues {
            val searcher = context["searcher"] as? IndexSearcher
            val evaluator = FunctionEvaluator(
                leaves = listOf(readerContext),
                similarity = searcher?.similarity ?: BM25Similarity(),
                scoreQuery = { q -> searcher?.scoreQuery(q) ?: emptyMap() },
            )
            val cache = HashMap<Int, Double?>()
            fun eval(doc: Int): Double? = cache.getOrPut(doc) {
                evaluator.values(inner, listOf(readerContext.docBase + doc), null)[readerContext.docBase + doc]
            }
            return object : DoubleDocValues(this@FromDoubleValuesSource) {
                override fun exists(doc: Int): Boolean = eval(doc) != null

                override fun doubleVal(doc: Int): Double = eval(doc) ?: 0.0
            }
        }

        override fun description(): String = inner.toString()

        override fun equals(other: Any?): Boolean =
            other is FromDoubleValuesSource && inner == other.inner

        override fun hashCode(): Int = inner.hashCode()
    }
}

/**
 * Per-segment typed accessor over function values indexed by segment-local document ID, matching
 * Apache Lucene's `org.apache.lucene.queries.function.FunctionValues`.
 */
public abstract class FunctionValues {
    /** Returns the value for [doc] as a `Byte`. */
    public open fun byteVal(doc: Int): Byte = throw UnsupportedOperationException()

    /** Returns the value for [doc] as a `Short`. */
    public open fun shortVal(doc: Int): Short = throw UnsupportedOperationException()

    /** Returns the value for [doc] as a `Float`. */
    public open fun floatVal(doc: Int): Float = throw UnsupportedOperationException()

    /** Returns the value for [doc] as an `Int`. */
    public open fun intVal(doc: Int): Int = throw UnsupportedOperationException()

    /** Returns the value for [doc] as a `Long`. */
    public open fun longVal(doc: Int): Long = throw UnsupportedOperationException()

    /** Returns the value for [doc] as a `Double`. */
    public open fun doubleVal(doc: Int): Double = throw UnsupportedOperationException()

    /** Returns the value for [doc] as a `String` (or `null` when missing). */
    public open fun strVal(doc: Int): String? = throw UnsupportedOperationException()

    /** Returns the value for [doc] as a `Boolean`. */
    public open fun boolVal(doc: Int): Boolean = throw UnsupportedOperationException()

    /** Returns the value for [doc] as a float vector. */
    public open fun floatVectorVal(doc: Int): FloatArray = throw UnsupportedOperationException()

    /** Returns the value for [doc] as a byte vector. */
    public open fun byteVectorVal(doc: Int): ByteArray = throw UnsupportedOperationException()

    /** Returns the raw UTF-8/binary bytes for [doc], or `null` if absent. */
    public open fun bytesVal(doc: Int): ByteArray? = strVal(doc)?.encodeToByteArray()

    /** Returns a boxed object representation for [doc], or `null` when absent. */
    public open fun objectVal(doc: Int): Any? = floatVal(doc)

    /** Returns `true` if [doc] has a value. */
    public open fun exists(doc: Int): Boolean = true

    /** Returns the ordinal for [doc] (for indexed string values), or `-1` if missing. */
    public open fun ordVal(doc: Int): Int = throw UnsupportedOperationException()

    /** Returns the distinct ordinal count in this segment. */
    public open fun numOrd(): Int = throw UnsupportedOperationException()

    /** Estimated per-document evaluation cost for two-phase scoring/filtering. */
    public open fun cost(): Float = 100f

    /** Returns a human-readable string description of this value for [doc]. */
    public abstract fun toString(doc: Int): String

    /** Batch-populates multi-dimensional byte values for [doc] into [vals]. */
    public open fun byteVal(doc: Int, vals: ByteArray) {
        throw UnsupportedOperationException()
    }

    /** Batch-populates multi-dimensional short values for [doc] into [vals]. */
    public open fun shortVal(doc: Int, vals: ShortArray) {
        throw UnsupportedOperationException()
    }

    /** Batch-populates multi-dimensional float values for [doc] into [vals]. */
    public open fun floatVal(doc: Int, vals: FloatArray) {
        throw UnsupportedOperationException()
    }

    /** Batch-populates multi-dimensional int values for [doc] into [vals]. */
    public open fun intVal(doc: Int, vals: IntArray) {
        throw UnsupportedOperationException()
    }

    /** Batch-populates multi-dimensional long values for [doc] into [vals]. */
    public open fun longVal(doc: Int, vals: LongArray) {
        throw UnsupportedOperationException()
    }

    /** Batch-populates multi-dimensional double values for [doc] into [vals]. */
    public open fun doubleVal(doc: Int, vals: DoubleArray) {
        throw UnsupportedOperationException()
    }

    /** Batch-populates multi-dimensional string values for [doc] into [vals]. */
    public open fun strVal(doc: Int, vals: Array<String?>) {
        throw UnsupportedOperationException()
    }

    /** Returns an [Explanation] describing the float value for [doc]. */
    public open fun explain(doc: Int): Explanation =
        Explanation.match(floatVal(doc).toDouble(), toString(doc))

    /** Returns a [ValueSourceScorer] matching all documents in [readerContext]. */
    public open fun getScorer(readerContext: LeafReaderContext): ValueSourceScorer =
        object : ValueSourceScorer(readerContext, this@FunctionValues) {
            override fun matches(doc: Int): Boolean = true
        }

    /** Returns a [ValueSourceScorer] matching documents whose float value lies in the specified bounds. */
    public open fun getRangeScorer(
        readerContext: LeafReaderContext,
        lowerVal: String?,
        upperVal: String?,
        includeLower: Boolean,
        includeUpper: Boolean,
    ): ValueSourceScorer {
        val lower = lowerVal?.toFloat() ?: Float.NEGATIVE_INFINITY
        val upper = upperVal?.toFloat() ?: Float.POSITIVE_INFINITY
        return object : ValueSourceScorer(readerContext, this@FunctionValues) {
            override fun matches(doc: Int): Boolean {
                if (!exists(doc)) return false
                val v = floatVal(doc)
                if (v.isNaN()) return false
                val passLow = if (includeLower) v >= lower else v > lower
                val passHigh = if (includeUpper) v <= upper else v < upper
                return passLow && passHigh
            }
        }
    }

    /** Reusable value holder populated by [fillValue] for bulk grouping/collection. */
    public abstract class ValueFiller {
        /** Returns the last filled value (may be `null` if the document had no value). */
        public abstract fun getValue(): Any?

        /** Reads and stores the value for [doc]. */
        public abstract fun fillValue(doc: Int)
    }

    /** Returns a reusable [ValueFiller] for reading values without repeated allocations. */
    public open fun getValueFiller(): ValueFiller = object : ValueFiller() {
        private var value: Any? = null

        override fun getValue(): Any? = value

        override fun fillValue(doc: Int) {
            value = objectVal(doc)
        }
    }
}

/**
 * Segment-scoped scorer over [values] filtering documents via [matches] using a two-phase
 * iterator, matching Apache Lucene's `org.apache.lucene.queries.function.ValueSourceScorer`.
 */
public abstract class ValueSourceScorer protected constructor(
    readerContext: LeafReaderContext,
    protected val values: FunctionValues,
) {
    private val twoPhase: TwoPhaseIterator = object : TwoPhaseIterator(
        DocIdSetIterator.all(readerContext.reader.maxDoc),
    ) {
        override fun matches(): Boolean = matches(approximation().docID())

        override fun matchCost(): Float = this@ValueSourceScorer.matchCost()
    }

    private val disi: DocIdSetIterator = TwoPhaseIterator.asDocIdSetIterator(twoPhase)

    /** Returns `true` if segment-local [doc] satisfies this scorer's predicate. */
    public abstract fun matches(doc: Int): Boolean

    /** Returns an estimate of the cost of evaluating [matches] per candidate document. */
    public open fun matchCost(): Float = values.cost()

    /** Returns the [DocIdSetIterator] advancing across matching documents in the segment. */
    public fun iterator(): DocIdSetIterator = disi

    /** Returns the backing [TwoPhaseIterator] for conjunction scheduling. */
    public fun twoPhaseIterator(): TwoPhaseIterator = twoPhase

    /** Returns the current document ID. */
    public fun docID(): Int = disi.docID()

    /** Returns the function score for the current document. */
    public fun score(): Float = values.floatVal(docID())

    /** Upper score bound up to [upTo]. */
    public fun getMaxScore(@Suppress("UNUSED_PARAMETER") upTo: Int): Float = Float.POSITIVE_INFINITY
}

/**
 * Factory functions creating [DoubleValuesSource] and [LongValuesSource] from index-reader
 * statistics, matching Apache Lucene's `org.apache.lucene.queries.function.IndexReaderFunctions`.
 */
public object IndexReaderFunctions {
    /** Document frequency of term `[field]:[term]`. */
    public fun docFreq(field: String, term: String): DoubleValuesSource =
        DoubleValuesSource.docFreq(field, term)

    /** Index `maxDoc` (total doc ID bound including deletions). */
    public fun maxDoc(): DoubleValuesSource =
        DoubleValuesSource.maxDoc()

    /** Number of live documents across the index. */
    public fun numDocs(): DoubleValuesSource =
        DoubleValuesSource.numDocs()

    /** Number of deleted documents (`maxDoc - numDocs`) across the index. */
    public fun numDeletedDocs(): DoubleValuesSource =
        DoubleValuesSource.NumDeletedDocs

    /** Sum of total term frequencies across [field]. */
    public fun sumTotalTermFreq(field: String): LongValuesSource =
        LongValuesSource.SumTotalTermFreq(field)

    /** Per-document term frequency of `[field]:[term]`. */
    public fun termFreq(field: String, term: String): DoubleValuesSource =
        DoubleValuesSource.termFreq(field, term)

    /** Corpus-wide total term frequency of `[field]:[term]`. */
    public fun totalTermFreq(field: String, term: String): DoubleValuesSource =
        DoubleValuesSource.totalTermFreq(field, term)

    /** Sum of document frequencies across terms in [field]. */
    public fun sumDocFreq(field: String): DoubleValuesSource =
        DoubleValuesSource.SumDocFreq(field)

    /** Number of documents containing at least one term in [field]. */
    public fun docCount(field: String): DoubleValuesSource =
        DoubleValuesSource.DocCount(field)
}

/**
 * Boolean-backed [FunctionValues] base class converting `true`/`false` to `1`/`0` across numeric
 * types, matching Apache Lucene's `org.apache.lucene.queries.function.docvalues.BoolDocValues`.
 */
public abstract class BoolDocValues(
    protected val vs: ValueSource,
) : FunctionValues() {
    abstract override fun boolVal(doc: Int): Boolean

    override fun byteVal(doc: Int): Byte = if (boolVal(doc)) 1 else 0

    override fun shortVal(doc: Int): Short = if (boolVal(doc)) 1 else 0

    override fun floatVal(doc: Int): Float = if (boolVal(doc)) 1f else 0f

    override fun intVal(doc: Int): Int = if (boolVal(doc)) 1 else 0

    override fun longVal(doc: Int): Long = if (boolVal(doc)) 1L else 0L

    override fun doubleVal(doc: Int): Double = if (boolVal(doc)) 1.0 else 0.0

    override fun strVal(doc: Int): String = boolVal(doc).toString()

    override fun objectVal(doc: Int): Any? = if (exists(doc)) boolVal(doc) else null

    override fun toString(doc: Int): String = "${vs.description()}=${strVal(doc)}"
}

/**
 * Double-backed [FunctionValues] base class converting `doubleVal` across numeric/string/bool
 * accessors, matching Apache Lucene's `org.apache.lucene.queries.function.docvalues.DoubleDocValues`.
 */
public abstract class DoubleDocValues(
    protected val vs: ValueSource,
) : FunctionValues() {
    override fun byteVal(doc: Int): Byte = doubleVal(doc).toInt().toByte()

    override fun shortVal(doc: Int): Short = doubleVal(doc).toInt().toShort()

    override fun floatVal(doc: Int): Float = doubleVal(doc).toFloat()

    override fun intVal(doc: Int): Int = doubleVal(doc).toInt()

    override fun longVal(doc: Int): Long = doubleVal(doc).toLong()

    override fun boolVal(doc: Int): Boolean = doubleVal(doc) != 0.0

    abstract override fun doubleVal(doc: Int): Double

    override fun strVal(doc: Int): String = doubleVal(doc).toString()

    override fun objectVal(doc: Int): Any? = if (exists(doc)) doubleVal(doc) else null

    override fun toString(doc: Int): String = "${vs.description()}=${strVal(doc)}"

    override fun getRangeScorer(
        readerContext: LeafReaderContext,
        lowerVal: String?,
        upperVal: String?,
        includeLower: Boolean,
        includeUpper: Boolean,
    ): ValueSourceScorer {
        val lower = lowerVal?.toDouble() ?: Double.NEGATIVE_INFINITY
        val upper = upperVal?.toDouble() ?: Double.POSITIVE_INFINITY
        return object : ValueSourceScorer(readerContext, this@DoubleDocValues) {
            override fun matches(doc: Int): Boolean {
                if (!exists(doc)) return false
                val v = doubleVal(doc)
                if (v.isNaN()) return false
                val passLow = if (includeLower) v >= lower else v > lower
                val passHigh = if (includeUpper) v <= upper else v < upper
                return passLow && passHigh
            }
        }
    }
}

/**
 * Float-backed [FunctionValues] base class converting `floatVal` across numeric/string/bool
 * accessors, matching Apache Lucene's `org.apache.lucene.queries.function.docvalues.FloatDocValues`.
 */
public abstract class FloatDocValues(
    protected val vs: ValueSource,
) : FunctionValues() {
    override fun byteVal(doc: Int): Byte = floatVal(doc).toInt().toByte()

    override fun shortVal(doc: Int): Short = floatVal(doc).toInt().toShort()

    abstract override fun floatVal(doc: Int): Float

    override fun intVal(doc: Int): Int = floatVal(doc).toInt()

    override fun longVal(doc: Int): Long = floatVal(doc).toLong()

    override fun boolVal(doc: Int): Boolean = floatVal(doc) != 0f

    override fun doubleVal(doc: Int): Double = floatVal(doc).toDouble()

    override fun strVal(doc: Int): String = floatVal(doc).toString()

    override fun objectVal(doc: Int): Any? = if (exists(doc)) floatVal(doc) else null

    override fun toString(doc: Int): String = "${vs.description()}=${strVal(doc)}"
}

/**
 * Int-backed [FunctionValues] base class converting `intVal` across numeric/string/bool
 * accessors and exact integer ranges, matching Apache Lucene's
 * `org.apache.lucene.queries.function.docvalues.IntDocValues`.
 */
public abstract class IntDocValues(
    protected val vs: ValueSource,
) : FunctionValues() {
    override fun byteVal(doc: Int): Byte = intVal(doc).toByte()

    override fun shortVal(doc: Int): Short = intVal(doc).toShort()

    override fun floatVal(doc: Int): Float = intVal(doc).toFloat()

    abstract override fun intVal(doc: Int): Int

    override fun longVal(doc: Int): Long = intVal(doc).toLong()

    override fun doubleVal(doc: Int): Double = intVal(doc).toDouble()

    override fun boolVal(doc: Int): Boolean = intVal(doc) != 0

    override fun strVal(doc: Int): String = intVal(doc).toString()

    override fun objectVal(doc: Int): Any? = if (exists(doc)) intVal(doc) else null

    override fun toString(doc: Int): String = "${vs.description()}=${strVal(doc)}"

    override fun getRangeScorer(
        readerContext: LeafReaderContext,
        lowerVal: String?,
        upperVal: String?,
        includeLower: Boolean,
        includeUpper: Boolean,
    ): ValueSourceScorer {
        var none = false
        val lower = if (lowerVal == null) {
            Int.MIN_VALUE
        } else {
            val parsed = lowerVal.toInt()
            if (includeLower) {
                parsed
            } else if (parsed == Int.MAX_VALUE) {
                none = true
                Int.MAX_VALUE
            } else {
                parsed + 1
            }
        }
        val upper = if (upperVal == null) {
            Int.MAX_VALUE
        } else {
            val parsed = upperVal.toInt()
            if (includeUpper) {
                parsed
            } else if (parsed == Int.MIN_VALUE) {
                none = true
                Int.MIN_VALUE
            } else {
                parsed - 1
            }
        }
        return object : ValueSourceScorer(readerContext, this@IntDocValues) {
            override fun matches(doc: Int): Boolean {
                if (none || !exists(doc)) return false
                val v = intVal(doc)
                return v in lower..upper
            }
        }
    }
}

/**
 * Long-backed [FunctionValues] base class converting `longVal` across numeric/string/bool
 * accessors and exact long ranges, matching Apache Lucene's
 * `org.apache.lucene.queries.function.docvalues.LongDocValues`.
 */
public abstract class LongDocValues(
    protected val vs: ValueSource,
) : FunctionValues() {
    override fun byteVal(doc: Int): Byte = longVal(doc).toByte()

    override fun shortVal(doc: Int): Short = longVal(doc).toShort()

    override fun floatVal(doc: Int): Float = longVal(doc).toFloat()

    override fun intVal(doc: Int): Int = longVal(doc).toInt()

    abstract override fun longVal(doc: Int): Long

    override fun doubleVal(doc: Int): Double = longVal(doc).toDouble()

    override fun boolVal(doc: Int): Boolean = longVal(doc) != 0L

    override fun strVal(doc: Int): String = longVal(doc).toString()

    override fun objectVal(doc: Int): Any? = if (exists(doc)) longVal(doc) else null

    override fun toString(doc: Int): String = "${vs.description()}=${strVal(doc)}"

    /** Parses an external string range bound into a `Long` value. */
    protected open fun externalToLong(extVal: String): Long = extVal.toLong()

    override fun getRangeScorer(
        readerContext: LeafReaderContext,
        lowerVal: String?,
        upperVal: String?,
        includeLower: Boolean,
        includeUpper: Boolean,
    ): ValueSourceScorer {
        var none = false
        val lower = if (lowerVal == null) {
            Long.MIN_VALUE
        } else {
            val parsed = externalToLong(lowerVal)
            if (includeLower) {
                parsed
            } else if (parsed == Long.MAX_VALUE) {
                none = true
                Long.MAX_VALUE
            } else {
                parsed + 1L
            }
        }
        val upper = if (upperVal == null) {
            Long.MAX_VALUE
        } else {
            val parsed = externalToLong(upperVal)
            if (includeUpper) {
                parsed
            } else if (parsed == Long.MIN_VALUE) {
                none = true
                Long.MIN_VALUE
            } else {
                parsed - 1L
            }
        }
        return object : ValueSourceScorer(readerContext, this@LongDocValues) {
            override fun matches(doc: Int): Boolean {
                if (none || !exists(doc)) return false
                val v = longVal(doc)
                return v in lower..upper
            }
        }
    }
}

/**
 * String-backed [FunctionValues] base class, matching Apache Lucene's
 * `org.apache.lucene.queries.function.docvalues.StrDocValues`.
 */
public abstract class StrDocValues(
    protected val vs: ValueSource,
) : FunctionValues() {
    abstract override fun strVal(doc: Int): String?

    override fun objectVal(doc: Int): Any? = if (exists(doc)) strVal(doc) else null

    override fun boolVal(doc: Int): Boolean = exists(doc)

    override fun toString(doc: Int): String = "${vs.description()}='${strVal(doc)}'"
}

/**
 * [FunctionValues] backed by a segment's [SortedDocValues] dictionary with UTF-8 sorted
 * ordinals and range scoring, matching Apache Lucene's
 * `org.apache.lucene.queries.function.docvalues.DocTermsIndexDocValues`.
 */
public abstract class DocTermsIndexDocValues : FunctionValues {
    protected val termsIndex: SortedDocValues
    protected val vs: ValueSource
    private val docToValue: HashMap<Int, String> = HashMap()
    private val distinctTerms: List<String>
    private val termToOrd: HashMap<String, Int> = HashMap()

    /** Opens [field]'s [SortedDocValues] from [context] and indexes its distinct terms. */
    public constructor(
        vs: ValueSource,
        context: LeafReaderContext,
        field: String,
    ) : this(vs, DocValues.getSorted(context.reader, field))

    /** Wraps an explicit [termsIndex] [SortedDocValues] view. */
    protected constructor(
        vs: ValueSource,
        termsIndex: SortedDocValues,
    ) {
        this.vs = vs
        this.termsIndex = termsIndex
        val terms = HashSet<String>()
        while (true) {
            val doc = termsIndex.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            val value = termsIndex.stringValue()
            docToValue[doc] = value
            terms.add(value)
        }
        distinctTerms = terms.sortedWith(::compareStringsUtf8)
        distinctTerms.forEachIndexed { idx, term -> termToOrd[term] = idx }
    }

    /** Returns the UTF-8 dictionary ordinal for [doc], or `-1` if [doc] has no value. */
    protected open fun getOrdForDoc(doc: Int): Int {
        val value = docToValue[doc] ?: return -1
        return termToOrd[value] ?: -1
    }

    /** Maps a user-readable range endpoint into its indexed term representation. */
    protected abstract fun toTerm(readableValue: String): String

    override fun exists(doc: Int): Boolean = getOrdForDoc(doc) >= 0

    override fun ordVal(doc: Int): Int = getOrdForDoc(doc)

    override fun numOrd(): Int = distinctTerms.size

    override fun bytesVal(doc: Int): ByteArray? = strVal(doc)?.encodeToByteArray()

    override fun strVal(doc: Int): String? = docToValue[doc]

    override fun boolVal(doc: Int): Boolean = exists(doc)

    abstract override fun objectVal(doc: Int): Any?

    override fun toString(doc: Int): String = "${vs.description()}=${strVal(doc)}"

    override fun getRangeScorer(
        readerContext: LeafReaderContext,
        lowerVal: String?,
        upperVal: String?,
        includeLower: Boolean,
        includeUpper: Boolean,
    ): ValueSourceScorer {
        val lower = lowerVal?.let { toTerm(it) }
        val upper = upperVal?.let { toTerm(it) }
        return object : ValueSourceScorer(readerContext, this@DocTermsIndexDocValues) {
            override fun matches(doc: Int): Boolean {
                val value = strVal(doc) ?: return false
                val passLower = if (lower == null) {
                    true
                } else {
                    val cmp = compareStringsUtf8(value, lower)
                    if (includeLower) cmp >= 0 else cmp > 0
                }
                val passUpper = if (upper == null) {
                    true
                } else {
                    val cmp = compareStringsUtf8(value, upper)
                    if (includeUpper) cmp <= 0 else cmp < 0
                }
                return passLower && passUpper
            }
        }
    }
}
