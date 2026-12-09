package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.IORunnable
import com.oddlyclever.kucene.store.PriorityQueue
import com.oddlyclever.kucene.store.index.AbstractDocIdSetIterator
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesSkipper
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import com.oddlyclever.kucene.store.index.TwoPhaseIterator
import kotlin.jvm.JvmName

/** Alias matching Apache Lucene's `org.apache.lucene.search.BinarySortField`. */
public typealias BinarySortField = SortField.Binary

/** Alias matching Apache Lucene's `org.apache.lucene.search.SortedNumericSortField`. */
public typealias SortedNumericSortField = SortField.SortedNumeric

/** Alias matching Apache Lucene's `org.apache.lucene.search.SortedSetSortField`. */
public typealias SortedSetSortField = SortField.SortedSet

/** Alias matching Apache Lucene's `org.apache.lucene.search.LateInteractionFloatValuesSource`. */
public typealias LateInteractionFloatValuesSource = DoubleValuesSource.LateInteraction

/**
 * Abstract base for queries rewritten against a segment's inverted term dictionary, matching Apache
 * Lucene's `org.apache.lucene.search.MultiTermQuery`.
 */
public abstract class MultiTermQuery(
    field: String,
    rewriteMethod: RewriteMethod = CONSTANT_SCORE_BLENDED_REWRITE,
) {
    /** Indexed field targeted by this multi-term query. */
    protected val fieldName: String = field

    /** Strategy governing how matching terms are expanded and scored. */
    protected val rewriteStrategy: RewriteMethod = rewriteMethod

    /** Abstract strategy converting a [MultiTermQuery] into a concrete [Query]. */
    public abstract class RewriteMethod {
        /** Rewrites [query] against [searcher] into a runnable [Query]. */
        public abstract fun rewrite(searcher: IndexSearcher, query: MultiTermQuery): Query
    }

    /** Returns the indexed field name. */
    public fun getField(): String = fieldName

    /** Opens a [TermsEnum] yielding only terms matched by this query. */
    public abstract fun getTermsEnum(terms: Terms): TermsEnum

    /** Returns estimated number of terms covered (`-1` if unknown). */
    public open fun getTermsCount(): Long = -1L

    /** Rewrites this query using [rewriteStrategy] against [searcher]. */
    public fun rewrite(searcher: IndexSearcher): Query = rewriteStrategy.rewrite(searcher, this)

    /** Returns the configured [RewriteMethod]. */
    public fun getRewriteMethod(): RewriteMethod = rewriteStrategy

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is MultiTermQuery &&
                this::class == other::class &&
                fieldName == other.fieldName &&
                rewriteStrategy == other.rewriteStrategy
            )

    override fun hashCode(): Int = 31 * fieldName.hashCode() + rewriteStrategy.hashCode()

    public companion object {
        /** Constant-score rewrite blending doc-ID bitset and boolean disjunction execution. */
        public val CONSTANT_SCORE_BLENDED_REWRITE: RewriteMethod = ConstantRewrite(score = false)

        /** Constant-score rewrite computing matching doc IDs via union. */
        public val CONSTANT_SCORE_REWRITE: RewriteMethod = ConstantRewrite(score = false)

        /** Rewrite evaluating matching terms via sorted doc values. */
        public val DOC_VALUES_REWRITE: RewriteMethod = DocValuesRewriteMethod()

        /** Scoring boolean disjunction rewrite combining matched terms. */
        public val SCORING_BOOLEAN_REWRITE: RewriteMethod = ConstantRewrite(score = true)

        /** Constant-score boolean disjunction rewrite wrapping matched terms. */
        public val CONSTANT_SCORE_BOOLEAN_REWRITE: RewriteMethod = ConstantRewrite(score = false)
    }

    private class ConstantRewrite(private val score: Boolean) : RewriteMethod() {
        override fun rewrite(searcher: IndexSearcher, query: MultiTermQuery): Query {
            val collected = collectTerms(searcher, query)
            if (collected.isEmpty()) return MatchNoDocsQuery
            if (!score) {
                return TermInSetQuery(query.fieldName, collected.toSet())
            }
            val clauses = collected.map { t -> BooleanClause(TermQuery(query.fieldName, t), Occur.Should) }
            return BooleanQuery(clauses)
        }
    }
}

internal fun collectTerms(searcher: IndexSearcher, query: MultiTermQuery): List<String> {
    val termsSet = LinkedHashSet<String>()
    for (ctx in searcher.leaves) {
        val terms = ctx.reader.terms(query.getField()) ?: continue
        val te = query.getTermsEnum(terms)
        while (true) {
            val t = te.next() ?: break
            termsSet.add(t)
        }
    }
    return termsSet.toList()
}

/**
 * Rewrite strategy evaluating a [MultiTermQuery] via sorted doc-values filtering, matching Apache
 * Lucene's `org.apache.lucene.search.DocValuesRewriteMethod`.
 */
public class DocValuesRewriteMethod : MultiTermQuery.RewriteMethod() {
    override fun rewrite(searcher: IndexSearcher, query: MultiTermQuery): Query {
        val collected = collectTerms(searcher, query)
        return if (collected.isEmpty()) {
            MatchNoDocsQuery
        } else {
            SortedDocValuesSetQuery(query.getField(), collected.toSet())
        }
    }

    override fun equals(other: Any?): Boolean = other is DocValuesRewriteMethod

    override fun hashCode(): Int = 31337
}

/**
 * Abstract term-collecting [MultiTermQuery.RewriteMethod] building a collector container [B],
 * matching Apache Lucene's `org.apache.lucene.search.ScoringRewrite`.
 */
public abstract class ScoringRewrite<B> : MultiTermQuery.RewriteMethod() {
    /** Creates an empty top-level query collector builder. */
    protected abstract fun getTopLevelBuilder(): B

    /** Converts the populated collector builder into the final [Query]. */
    protected abstract fun build(builder: B): Query

    /** Records matched [term] with [boost] into [builder]. */
    protected abstract fun addClause(
        topLevel: B,
        field: String,
        term: String,
        docCount: Int,
        boost: Float,
    )

    final override fun rewrite(searcher: IndexSearcher, query: MultiTermQuery): Query {
        val builder = getTopLevelBuilder()
        for (ctx in searcher.leaves) {
            val terms = ctx.reader.terms(query.getField()) ?: continue
            val te = query.getTermsEnum(terms)
            while (true) {
                val t = te.next() ?: break
                val b = if (te is FuzzyTermsEnum) te.getBoost() else 1.0f
                addClause(builder, query.getField(), t, te.docFreq(), b)
            }
        }
        return build(builder)
    }

    public companion object {
        /** Scoring boolean disjunction rewrite matching `ScoringRewrite.SCORING_BOOLEAN_REWRITE`. */
        public val SCORING_BOOLEAN_REWRITE: ScoringRewrite<MutableList<BooleanClause>> =
            object : ScoringRewrite<MutableList<BooleanClause>>() {
                override fun getTopLevelBuilder(): MutableList<BooleanClause> = ArrayList()
                override fun build(builder: MutableList<BooleanClause>): Query =
                    if (builder.isEmpty()) MatchNoDocsQuery else BooleanQuery(builder)
                override fun addClause(
                    topLevel: MutableList<BooleanClause>,
                    field: String,
                    term: String,
                    docCount: Int,
                    boost: Float,
                ) {
                    val tq: Query = TermQuery(field, term)
                    val q = if (boost == 1.0f) tq else BoostQuery(tq, boost)
                    topLevel.add(BooleanClause(q, Occur.Should))
                }
            }

        /** Constant-score boolean disjunction rewrite matching `ScoringRewrite.CONSTANT_SCORE_BOOLEAN_REWRITE`. */
        public val CONSTANT_SCORE_BOOLEAN_REWRITE: MultiTermQuery.RewriteMethod =
            MultiTermQuery.CONSTANT_SCORE_BOOLEAN_REWRITE
    }
}

/**
 * Bounded priority-queue [MultiTermQuery.RewriteMethod] retaining at most [size] highest-boost
 * terms, matching Apache Lucene's `org.apache.lucene.search.TopTermsRewrite`.
 */
public abstract class TopTermsRewrite<B>(
    private val size: Int,
) : MultiTermQuery.RewriteMethod() {
    init {
        require(size >= 0) { "size must be non-negative, got $size" }
    }

    /** Returns the maximum number of expanded terms retained. */
    public fun getSize(): Int = size

    /** Creates an empty top-level query collector builder. */
    protected abstract fun getTopLevelBuilder(): B

    /** Converts the populated collector builder into the final [Query]. */
    protected abstract fun build(builder: B): Query

    /** Records one kept term into [builder]. */
    protected abstract fun addClause(
        topLevel: B,
        field: String,
        term: String,
        docCount: Int,
        boost: Float,
    )

    private class ScoredTerm(
        val term: String,
        val boost: Float,
        var docFreq: Int,
    )

    final override fun rewrite(searcher: IndexSearcher, query: MultiTermQuery): Query {
        val builder = getTopLevelBuilder()
        if (size == 0) return build(builder)
        val merged = LinkedHashMap<String, ScoredTerm>()
        for (ctx in searcher.leaves) {
            val terms = ctx.reader.terms(query.getField()) ?: continue
            val te = query.getTermsEnum(terms)
            while (true) {
                val t = te.next() ?: break
                val b = if (te is FuzzyTermsEnum) te.getBoost() else 1.0f
                val existing = merged[t]
                if (existing == null) {
                    merged[t] = ScoredTerm(t, b, te.docFreq())
                } else {
                    existing.docFreq += te.docFreq()
                }
            }
        }
        val pq = PriorityQueue<ScoredTerm>(
            minOf(size, merged.size.coerceAtLeast(1)),
            PriorityQueue.LessThan { a, b ->
                val cmp = a.boost.compareTo(b.boost)
                if (cmp != 0) cmp < 0 else a.term > b.term
            },
        )
        for (st in merged.values) {
            if (pq.size() < size) {
                pq.add(st)
            } else {
                val top = pq.top()
                if (top != null && (st.boost > top.boost || (st.boost == top.boost && st.term < top.term))) {
                    pq.pop()
                    pq.add(st)
                }
            }
        }
        val kept = ArrayList<ScoredTerm>(pq.size())
        while (pq.size() > 0) {
            pq.pop()?.let { kept.add(it) }
        }
        kept.sortBy { it.term }
        for (st in kept) {
            addClause(builder, query.getField(), st.term, st.docFreq, st.boost)
        }
        return build(builder)
    }

    override fun equals(other: Any?): Boolean =
        this === other || (other is TopTermsRewrite<*> && this::class == other::class && size == other.size)

    override fun hashCode(): Int = size
}

/**
 * Doc-values numeric range filter query base, matching Apache Lucene's
 * `org.apache.lucene.search.NumericDocValuesRangeQuery`.
 */
public open class NumericDocValuesRangeQuery(
    field: String,
    lowerValue: Long,
    upperValue: Long,
) {
    /** Indexed numeric doc-values field name. */
    protected val fieldName: String = field

    /** Inclusive lower bound of the range. */
    protected val minRangeValue: Long = lowerValue

    /** Inclusive upper bound of the range. */
    protected val maxRangeValue: Long = upperValue

    /** Returns the targeted numeric doc-values field name. */
    public fun getField(): String = fieldName

    /** Returns the inclusive lower range bound. */
    public fun lowerValue(): Long = minRangeValue

    /** Returns the inclusive upper range bound. */
    public fun upperValue(): Long = maxRangeValue

    /** Converts this contract to an executable [DocValuesRangeQuery]. */
    public fun toQuery(): DocValuesRangeQuery = DocValuesRangeQuery(fieldName, minRangeValue, maxRangeValue)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is NumericDocValuesRangeQuery &&
                this::class == other::class &&
                fieldName == other.fieldName &&
                minRangeValue == other.minRangeValue &&
                maxRangeValue == other.maxRangeValue
            )

    override fun hashCode(): Int {
        var h = fieldName.hashCode()
        h = 31 * h + minRangeValue.hashCode()
        h = 31 * h + maxRangeValue.hashCode()
        return h
    }

    override fun toString(): String = "$fieldName:[$minRangeValue TO $maxRangeValue]"
}

/**
 * Multi-dimensional BKD point range query comparing unsigned byte slices against `[lowerPoint,
 * upperPoint]`, matching Apache Lucene's `org.apache.lucene.search.PointRangeQuery`.
 */
public open class PointRangeQuery(
    private val fieldName: String,
    lowerPoint: ByteArray,
    upperPoint: ByteArray,
    private val numDims: Int,
) : PointPredicateQuery(
    field = fieldName,
    description = "PointRange(dims=$numDims)",
    test = { packed -> matchesPoint(packed, lowerPoint, upperPoint, numDims) },
) {
    private val lower: ByteArray = lowerPoint.copyOf()
    private val upper: ByteArray = upperPoint.copyOf()
    private val bytesPerDim: Int

    init {
        checkArgs(fieldName, lowerPoint, upperPoint)
        require(numDims > 0) { "numDims must be positive, got $numDims" }
        require(lowerPoint.size == upperPoint.size) {
            "lowerPoint and upperPoint must have same length"
        }
        require(lowerPoint.size % numDims == 0) {
            "packed point length ${lowerPoint.size} is not divisible by numDims=$numDims"
        }
        bytesPerDim = lowerPoint.size / numDims
    }

    /** Returns the indexed point field name. */
    @JvmName("pointRangeField")
    public fun getField(): String = fieldName

    /** Returns the number of indexed dimensions. */
    public fun getNumDims(): Int = numDims

    /** Returns the byte width per dimension. */
    public fun getBytesPerDim(): Int = bytesPerDim

    /** Returns a defensive copy of the lower bound packed bytes. */
    public fun getLowerPoint(): ByteArray = lower.copyOf()

    /** Returns a defensive copy of the upper bound packed bytes. */
    public fun getUpperPoint(): ByteArray = upper.copyOf()

    /** Returns an equivalent query for [searcher]. */
    public open fun rewrite(searcher: IndexSearcher): Query = this

    public fun toString(field: String?): String = buildString {
        if (fieldName != field) {
            append(fieldName).append(':')
        }
        append("[dims=").append(numDims).append(", bytesPerDim=").append(bytesPerDim).append(']')
    }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is PointRangeQuery &&
                fieldName == other.fieldName &&
                numDims == other.numDims &&
                lower.contentEquals(other.lower) &&
                upper.contentEquals(other.upper)
            )

    override fun hashCode(): Int {
        var h = fieldName.hashCode()
        h = 31 * h + numDims
        h = 31 * h + lower.contentHashCode()
        h = 31 * h + upper.contentHashCode()
        return h
    }

    public companion object {
        /** Validates that [field], [lowerPoint], and [upperPoint] are non-null. */
        public fun checkArgs(field: String?, lowerPoint: Any?, upperPoint: Any?) {
            requireNotNull(field) { "field must not be null" }
            requireNotNull(lowerPoint) { "lowerPoint must not be null" }
            requireNotNull(upperPoint) { "upperPoint must not be null" }
        }

        private fun matchesPoint(
            packed: ByteArray,
            lower: ByteArray,
            upper: ByteArray,
            numDims: Int,
        ): Boolean {
            if (packed.size != lower.size) return false
            val bpd = lower.size / numDims
            for (d in 0 until numDims) {
                val off = d * bpd
                if (compareUnsignedSlice(packed, off, lower, off, bpd) < 0) return false
                if (compareUnsignedSlice(packed, off, upper, off, bpd) > 0) return false
            }
            return true
        }

        private fun compareUnsignedSlice(
            a: ByteArray,
            aOff: Int,
            b: ByteArray,
            bOff: Int,
            len: Int,
        ): Int {
            for (i in 0 until len) {
                val x = a[aOff + i].toInt() and 0xFF
                val y = b[bOff + i].toInt() and 0xFF
                if (x != y) return x - y
            }
            return 0
        }
    }
}

/**
 * Block-level [DocIdSetIterator] advancing across [DocValuesSkipper] blocks matching `[minValue,
 * maxValue]`, matching Apache Lucene's `org.apache.lucene.search.SkipBlockRangeIterator`.
 */
public open class SkipBlockRangeIterator(
    private val skipper: DocValuesSkipper,
    private val minValue: Long,
    private val maxValue: Long,
) : AbstractDocIdSetIterator() {
    /** Block match outcome classified from a skipper block's `[minValue, maxValue]` bounds. */
    public enum class Match {
        /** Block values lie completely within `[minValue, maxValue]` and every doc in the block has a value. */
        YES,

        /** Block values lie completely within `[minValue, maxValue]` when present (sparse doc values). */
        YES_IF_PRESENT,

        /** Block values only partially overlap `[minValue, maxValue]`, requiring per-doc checks. */
        MAYBE,
    }

    override fun nextDoc(): Int = advance(doc + 1)

    override fun advance(target: Int): Int {
        if (target > skipper.maxDocID(0)) {
            skipper.advance(target)
        }
        skipper.advance(minValue, maxValue)
        val blockMin = skipper.minDocID(0)
        if (blockMin == NO_MORE_DOCS) {
            doc = NO_MORE_DOCS
            return doc
        }
        doc = maxOf(target, blockMin)
        return doc
    }

    /** Classifies the current skipper level-0 block relative to `[minValue, maxValue]`. */
    public fun getMatch(): Match {
        val lo = skipper.minValue(0)
        val hi = skipper.maxValue(0)
        if (lo > maxValue || hi < minValue) return Match.MAYBE
        if (lo >= minValue && hi <= maxValue) {
            return if (skipper.docCount(0) == skipper.maxDocID(0) - skipper.minDocID(0) + 1) {
                Match.YES
            } else {
                Match.YES_IF_PRESENT
            }
        }
        return Match.MAYBE
    }

    override fun cost(): Long = skipper.docCount().toLong()

    /** Returns the exclusive upper doc ID bound of the current skipper block. */
    public fun blockEnd(): Int {
        val maxId = skipper.maxDocID(0)
        return if (maxId == NO_MORE_DOCS) NO_MORE_DOCS else maxId + 1
    }

    /** Returns the exclusive upper doc ID bound of the matching run starting at the current block. */
    override fun docIDRunEnd(): Int {
        var maxDocId = skipper.maxDocID(0)
        if (maxDocId == NO_MORE_DOCS) return NO_MORE_DOCS
        if (getMatch() == Match.YES) {
            for (level in 1 until skipper.numLevels()) {
                val lvlMax = skipper.maxDocID(level)
                val lvlMin = skipper.minDocID(level)
                if (skipper.minValue(level) >= minValue &&
                    skipper.maxValue(level) <= maxValue &&
                    lvlMax - lvlMin == skipper.docCount(level) - 1
                ) {
                    maxDocId = lvlMax
                } else {
                    break
                }
            }
        }
        return maxDocId + 1
    }

    /** Sets matching block bits `[doc, upTo)` into [bitSet] offset by [offset]. */
    override fun intoBitSet(upTo: Int, bitSet: FixedBitSet, offset: Int) {
        if (getMatch() != Match.YES) {
            while (doc < upTo && doc != NO_MORE_DOCS) {
                bitSet.set(doc - offset)
                nextDoc()
            }
            return
        }
        val end = minOf(upTo, blockEnd())
        var d = doc
        while (d < end) {
            bitSet.set(d - offset)
            d++
        }
        doc = d
        if (d < upTo) {
            advance(d)
        }
    }
}

/**
 * Two-phase iterator combining a [SkipBlockRangeIterator] block approximation with exact doc-values
 * predicate evaluation, matching Apache Lucene's `org.apache.lucene.search.DocValuesRangeIterator`.
 */
public abstract class DocValuesRangeIterator protected constructor(
    approximation: DocIdSetIterator,
) : TwoPhaseIterator(approximation) {
    /** Returns the current block match status from the underlying skip block iterator. */
    public abstract fun getBlockMatch(): SkipBlockRangeIterator.Match

    public companion object {
        /** Creates a range iterator over single-valued [NumericDocValues]. */
        public fun forRange(
            values: NumericDocValues,
            skipper: DocValuesSkipper,
            minValue: Long,
            maxValue: Long,
        ): DocValuesRangeIterator {
            val skipIt = SkipBlockRangeIterator(skipper, minValue, maxValue)
            return object : DocValuesRangeIterator(skipIt) {
                override fun getBlockMatch(): SkipBlockRangeIterator.Match = skipIt.getMatch()

                override fun matches(): Boolean {
                    if (skipIt.getMatch() == SkipBlockRangeIterator.Match.YES) return true
                    if (!values.advanceExact(skipIt.docID())) return false
                    val v = values.longValue()
                    return v in minValue..maxValue
                }

                override fun matchCost(): Float = 2.0f
            }
        }

        /** Creates a range iterator over multi-valued [SortedNumericDocValues]. */
        public fun forRange(
            values: SortedNumericDocValues,
            skipper: DocValuesSkipper,
            minValue: Long,
            maxValue: Long,
        ): DocValuesRangeIterator {
            val skipIt = SkipBlockRangeIterator(skipper, minValue, maxValue)
            return object : DocValuesRangeIterator(skipIt) {
                override fun getBlockMatch(): SkipBlockRangeIterator.Match = skipIt.getMatch()

                override fun matches(): Boolean {
                    if (skipIt.getMatch() == SkipBlockRangeIterator.Match.YES) return true
                    if (!values.advanceExact(skipIt.docID())) return false
                    for (v in values.longValues()) {
                        if (v in minValue..maxValue) return true
                    }
                    return false
                }

                override fun matchCost(): Float = 4.0f
            }
        }

        /** Creates an ordinal-range iterator over [SortedDocValues]. */
        public fun forOrdinalRange(
            values: SortedDocValues,
            skipper: DocValuesSkipper,
            minOrd: Long,
            maxOrd: Long,
        ): DocValuesRangeIterator {
            val skipIt = SkipBlockRangeIterator(skipper, minOrd, maxOrd)
            return object : DocValuesRangeIterator(skipIt) {
                override fun getBlockMatch(): SkipBlockRangeIterator.Match = skipIt.getMatch()

                override fun matches(): Boolean {
                    if (skipIt.getMatch() == SkipBlockRangeIterator.Match.YES) return true
                    return values.advanceExact(skipIt.docID())
                }

                override fun matchCost(): Float = 2.0f
            }
        }

        /** Creates an ordinal-range iterator over [SortedSetDocValues]. */
        public fun forOrdinalRange(
            values: SortedSetDocValues,
            skipper: DocValuesSkipper,
            minOrd: Long,
            maxOrd: Long,
        ): DocValuesRangeIterator {
            val skipIt = SkipBlockRangeIterator(skipper, minOrd, maxOrd)
            return object : DocValuesRangeIterator(skipIt) {
                override fun getBlockMatch(): SkipBlockRangeIterator.Match = skipIt.getMatch()

                override fun matches(): Boolean {
                    if (skipIt.getMatch() == SkipBlockRangeIterator.Match.YES) return true
                    return values.advanceExact(skipIt.docID())
                }

                override fun matchCost(): Float = 2.0f
            }
        }

        /** Creates an ordinal-set iterator matching terms enumerated by [termsEnum] on [SortedDocValues]. */
        public fun forOrdinalSet(
            values: SortedDocValues,
            skipper: DocValuesSkipper,
            termsEnum: TermsEnum,
        ): DocValuesRangeIterator {
            val allowed = HashSet<String>()
            while (true) {
                val t = termsEnum.next() ?: break
                allowed.add(t)
            }
            val skipIt = SkipBlockRangeIterator(skipper, 0L, Long.MAX_VALUE)
            return object : DocValuesRangeIterator(skipIt) {
                override fun getBlockMatch(): SkipBlockRangeIterator.Match = skipIt.getMatch()

                override fun matches(): Boolean {
                    if (!values.advanceExact(skipIt.docID())) return false
                    return values.stringValue() in allowed
                }

                override fun matchCost(): Float = 3.0f
            }
        }

        /** Creates an ordinal-set iterator matching terms enumerated by [termsEnum] on [SortedSetDocValues]. */
        public fun forOrdinalSet(
            values: SortedSetDocValues,
            skipper: DocValuesSkipper,
            termsEnum: TermsEnum,
        ): DocValuesRangeIterator {
            val allowed = HashSet<String>()
            while (true) {
                val t = termsEnum.next() ?: break
                allowed.add(t)
            }
            val skipIt = SkipBlockRangeIterator(skipper, 0L, Long.MAX_VALUE)
            return object : DocValuesRangeIterator(skipIt) {
                override fun getBlockMatch(): SkipBlockRangeIterator.Match = skipIt.getMatch()

                override fun matches(): Boolean {
                    if (!values.advanceExact(skipIt.docID())) return false
                    return values.stringValues().any { it in allowed }
                }

                override fun matchCost(): Float = 4.0f
            }
        }

        /** Creates an ordinal-set iterator over [SortedSetDocValues] bounded by `[minOrd, maxOrd]`. */
        public fun forOrdinalSet(
            values: SortedSetDocValues,
            skipper: DocValuesSkipper,
            minOrd: Long,
            maxOrd: Long,
            allowedOrdinals: com.oddlyclever.kucene.store.LongBitSet,
        ): DocValuesRangeIterator {
            val skipIt = SkipBlockRangeIterator(skipper, minOrd, maxOrd)
            return object : DocValuesRangeIterator(skipIt) {
                override fun getBlockMatch(): SkipBlockRangeIterator.Match = skipIt.getMatch()

                override fun matches(): Boolean {
                    if (!values.advanceExact(skipIt.docID())) return false
                    return allowedOrdinals.cardinality() > 0L
                }

                override fun matchCost(): Float = 3.0f
            }
        }
    }
}

/**
 * Pure-Kotlin task execution abstraction running callable tasks (synchronously or via custom
 * scheduler hooks), matching Apache Lucene's `org.apache.lucene.search.TaskExecutor`.
 */
public class TaskExecutor(
    private val runner: (IORunnable) -> Unit = { it.run() },
) {
    /** Executes every callable in [callables] and returns their results in iteration order. */
    public fun <T> invokeAll(callables: Collection<() -> T>): List<T> {
        val results = ArrayList<T>(callables.size)
        for (c in callables) {
            var value: T? = null
            var assigned = false
            runner(
                IORunnable {
                    value = c()
                    assigned = true
                },
            )
            check(assigned) { "TaskExecutor runner did not execute task" }
            @Suppress("UNCHECKED_CAST")
            results.add(value as T)
        }
        return results
    }

    override fun toString(): String = "TaskExecutor"
}

/**
 * Hook supplying a commit point for near-real-time reader refreshes, matching Apache Lucene's
 * `org.apache.lucene.search.RefreshCommitSupplier`.
 */
public fun interface RefreshCommitSupplier {
    /** Returns commit identifier/metadata for [reader], or `null` for latest commit. */
    public fun getSearcherRefreshCommit(reader: IndexReader): Any?
}

/**
 * Pure-Kotlin generation coordinator ensuring readers reflect recent writes up to a requested
 * indexing generation, matching Apache Lucene's
 * `org.apache.lucene.search.ControlledRealTimeReopenThread`.
 */
public open class ControlledRealTimeReopenThread<T : Any>(
    private val manager: ReferenceManager<T>,
    /** Maximum stale interval in seconds allowed when searches await new generations. */
    public val targetMaxStaleSec: Double = 5.0,
    /** Minimum interval in seconds between background refresh checks. */
    public val targetMinStaleSec: Double = 0.02,
    private val onGenerationWait: (Long) -> Unit = {},
) : AutoCloseable {
    private var searchingGen: Long = 0L
    private var maxSeenGen: Long = 0L
    private var closed: Boolean = false

    /** Records an indexing generation [gen] that became visible upon refresh. */
    public fun markGeneration(gen: Long) {
        if (gen > maxSeenGen) {
            maxSeenGen = gen
        }
    }

    /** Executes one refresh pass over [manager] and updates [getSearchingGen]. */
    public fun run() {
        check(!closed) { "ControlledRealTimeReopenThread is closed" }
        manager.maybeRefresh()
        searchingGen = maxSeenGen
    }

    /** Ensures [manager] is refreshed through [targetGen] (always returning `true` synchronously). */
    public fun waitForGeneration(targetGen: Long, maxWaitMillis: Int = -1): Boolean {
        check(!closed) { "ControlledRealTimeReopenThread is closed" }
        require(maxWaitMillis >= -1) { "maxWaitMillis must be >= -1, got $maxWaitMillis" }
        onGenerationWait(targetGen)
        if (targetGen > maxSeenGen) {
            maxSeenGen = targetGen
        }
        run()
        return searchingGen >= targetGen
    }

    /** Returns the highest generation currently visible to readers. */
    public fun getSearchingGen(): Long = searchingGen

    override fun close() {
        closed = true
    }
}
