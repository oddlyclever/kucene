package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator

/**
 * Splits [terms] into rare and common ones by document frequency and requires the rare ones, like Lucene's
 * `CommonTermsQuery`: a term whose document frequency exceeds [maxTermFrequency] (an absolute count when at
 * least `1`, otherwise a fraction of the index's documents) is high-frequency. Low-frequency terms are joined
 * with [lowFreqOccur] and must match as a group; high-frequency terms, joined with [highFreqOccur], only add to
 * the score, unless there are no low-frequency terms. Each group's minimum-should-match is an absolute count
 * when at least `1`, otherwise a fraction of the group's clauses, as in Lucene.
 */
public data class CommonTermsQuery(
    public val field: String,
    public val terms: List<String>,
    public val maxTermFrequency: Float,
    public val highFreqOccur: Occur = Occur.Should,
    public val lowFreqOccur: Occur = Occur.Should,
    public val lowFreqMinimumNumberShouldMatch: Float = 0f,
    public val highFreqMinimumNumberShouldMatch: Float = 0f,
    public val lowFreqBoost: Float = 1f,
    public val highFreqBoost: Float = 1f,
) : Query {
    /** Scores as the boolean query it builds from the index's document frequencies, as Lucene's rewrite does. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        searcher.createWeight(rewrite({ searcher.globalDocFreq(field, it) }, searcher.reader.maxDoc), scoreMode, boost)


    init {
        require(highFreqOccur != Occur.MustNot) { "highFreqOccur should be MUST or SHOULD but was MUST_NOT" }
        require(lowFreqOccur != Occur.MustNot) { "lowFreqOccur should be MUST or SHOULD but was MUST_NOT" }
    }

    internal fun rewrite(docFreq: (String) -> Int, maxDoc: Int): Query {
        if (terms.isEmpty()) return MatchNoDocsQuery
        if (terms.size == 1) return TermQuery(field, terms[0])
        val low = ArrayList<Query>()
        val high = ArrayList<Query>()
        for (t in terms) {
            val df = docFreq(t)
            val isHigh = df > 0 && ((maxTermFrequency >= 1f && df > maxTermFrequency) || df > kotlin.math.ceil((maxTermFrequency * maxDoc.toFloat()).toDouble()).toInt())
            if (isHigh) high += TermQuery(field, t) else low += TermQuery(field, t)
        }
        fun msm(value: Float, n: Int): Int =
            if (value >= 1f || value == 0f) value.toInt() else kotlin.math.floor(value * n + 0.5f).toInt()
        var highOccur = highFreqOccur
        val lowMsm = if (lowFreqOccur == Occur.Should && low.isNotEmpty()) msm(lowFreqMinimumNumberShouldMatch, low.size) else 0
        val highMsm = if (highFreqOccur == Occur.Should && high.isNotEmpty()) msm(highFreqMinimumNumberShouldMatch, high.size) else 0
        if (low.isEmpty() && highMsm == 0 && highOccur != Occur.Must) highOccur = Occur.Must
        val clauses = ArrayList<BooleanClause>()
        if (low.isNotEmpty()) {
            clauses += BooleanClause(BoostQuery(BooleanQuery(low.map { BooleanClause(it, lowFreqOccur) }, lowMsm), lowFreqBoost), Occur.Must)
        }
        if (high.isNotEmpty()) {
            clauses += BooleanClause(BoostQuery(BooleanQuery(high.map { BooleanClause(it, highOccur) }, highMsm), highFreqBoost), Occur.Should)
        }
        return BooleanQuery(clauses)
    }
}

/**
 * Per-document 64-bit integer value cursor produced by [LongValuesSource], matching Apache
 * Lucene's `org.apache.lucene.search.LongValues`.
 */
public abstract class LongValues {
    /** Returns the long value for the current document positioned by [advanceExact]. */
    public abstract fun longValue(): Long

    /**
     * Advances to [doc], returning `true` if the document has a value (`longValue()` is valid).
     * Must be called with non-decreasing document IDs within a segment.
     */
    public abstract fun advanceExact(doc: Int): Boolean

    public companion object {
        /** Empty [LongValues] instance with no values for any document. */
        public val EMPTY: LongValues = object : LongValues() {
            override fun longValue(): Long {
                throw UnsupportedOperationException("LongValues.EMPTY has no values")
            }

            override fun advanceExact(doc: Int): Boolean = false
        }
    }
}

/** A per-document whole number for [CoveringQuery], like Lucene's `LongValuesSource`. */
public sealed class LongValuesSource {
    /** The same [value] for every document. */
    public data class Constant(public val value: Long) : LongValuesSource()

    /** The numeric doc-values [field]; documents without a value have none. */
    public data class Field(public val field: String) : LongValuesSource()

    /** Index-wide sum of total term frequencies for [field], matching `IndexReaderFunctions.sumTotalTermFreq`. */
    public data class SumTotalTermFreq(public val field: String) : LongValuesSource()

    /** Values read from a [ValueSource] via [ValueSource.asLongValuesSource]. */
    public data class FromValueSource(public val valueSource: ValueSource) : LongValuesSource()

    /** Values converted from a [DoubleValuesSource] via `toLongValuesSource` or `toSortableLongDoubleValuesSource`. */
    public data class FromDoubleValuesSource(
        public val source: DoubleValuesSource,
        public val sortable: Boolean = false,
    ) : LongValuesSource()

    /** Returns `true` if computing values depends on query relevance scores, matching Lucene's `LongValuesSource.needsScores`. */
    public fun needsScores(): Boolean = when (this) {
        is FromDoubleValuesSource -> source.needsScores()
        else -> false
    }

    /** Wraps this source as a [DoubleValuesSource], matching Lucene's `LongValuesSource.toDoubleValuesSource`. */
    public fun toDoubleValuesSource(): DoubleValuesSource = DoubleValuesSource.FromLongValuesSource(this)

    /** Returns a [SortField] sorting by this source's values, matching Lucene's `LongValuesSource.getSortField`. */
    public fun getSortField(reverse: Boolean): SortField = SortField.Values(toDoubleValuesSource(), reverse)

    public companion object {
        /** A constant, like Lucene's `LongValuesSource.constant`. */
        public fun constant(value: Long): LongValuesSource = Constant(value)

        /** A long-valued numeric doc-values field, like Lucene's `LongValuesSource.fromLongField`. */
        public fun fromLongField(field: String): LongValuesSource = Field(field)

        /** An int-valued numeric doc-values field, like Lucene's `LongValuesSource.fromIntField`. */
        public fun fromIntField(field: String): LongValuesSource = Field(field)
    }
}

/**
 * Matches documents that match at least [minimumNumberMatch] of [queries], a per-document number, like Lucene's
 * sandbox `CoveringQuery`; a document without a value matches nothing, and values below `1` count as `1`.
 * A match scores the sum of its matching queries' scores.
 */
public data class CoveringQuery(public val queries: List<Query>, public val minimumNumberMatch: LongValuesSource) : Query {
    /** Sums the matching clauses' scores, the boost folded into each clause's similarity weight. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, searcher.withFoldedBoost(boost) { searcher.scoreCovering(this) })
}

/** A closed range of 64-bit integers for [LongMultiRangeQuery]. */
public data class LongPointRange(public val min: Long, public val max: Long) {
    init {
        require(max >= min) { "Upper value of range should be greater than lower value of range" }
    }
}

/** A closed range of doubles for [DoubleMultiRangeQuery]. */
public data class DoublePointRange(public val min: Double, public val max: Double) {
    init {
        require(max >= min) { "Upper value of range should be greater than lower value of range" }
    }
}

/**
 * Matches documents whose 64-bit integer point in [field] lies in any of [ranges], with constant score `1.0`, like
 * Lucene's sandbox `LongPointMultiRangeBuilder` query for one dimension.
 */
public data class LongMultiRangeQuery(public val field: String, public val ranges: List<LongPointRange>) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { ctx ->
            ranges.flatMap { r ->
                val it = ctx.reader.longPointRange(field, r.min, r.max) ?: return@flatMap emptyList<Int>()
                generateSequence { it.nextDoc().takeIf { d -> d != DocIdSetIterator.NO_MORE_DOCS } }.toList()
            }.asSequence()
        }
}

/**
 * Matches documents whose double point in [field] lies in any of [ranges], with constant score `1.0`, like
 * Lucene's sandbox `DoublePointMultiRangeBuilder` query for one dimension.
 */
public data class DoubleMultiRangeQuery(public val field: String, public val ranges: List<DoublePointRange>) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { ctx ->
            ranges.flatMap { r ->
                val it = ctx.reader.doublePointRange(field, r.min, r.max) ?: return@flatMap emptyList<Int>()
                generateSequence { it.nextDoc().takeIf { d -> d != DocIdSetIterator.NO_MORE_DOCS } }.toList()
            }.asSequence()
        }
}

/** One position of a [PhraseWildcardQuery]: a single term, or a multi-term query expanded to its terms. */
public sealed interface PhraseWildcardTerm {
    /** An exact term. */
    public data class Single(public val term: String) : PhraseWildcardTerm

    /** Any term [query] (a prefix, wildcard, regexp, automaton, fuzzy or term-range query on the same field) matches. */
    public data class Multi(public val query: Query) : PhraseWildcardTerm {
        init {
            require(
                query is PrefixQuery ||
                    query is WildcardQuery ||
                    query is RegexpQuery ||
                    query is AutomatonQuery ||
                    query is FuzzyQuery ||
                    query is TermRangeQuery,
            ) {
                "a multi-term position needs a prefix, wildcard, regexp, automaton, fuzzy or term-range query"
            }
        }
    }
}

/**
 * A phrase whose positions may be multi-term queries, like Lucene's sandbox `PhraseWildcardQuery`. At most
 * [maxMultiTermExpansions] expansions are used across all multi-term positions and segments, segments being
 * visited smallest first; with [segmentOptimizationEnabled], a segment missing any term is skipped for the
 * remaining positions, as Lucene does. Scores like a phrase over the collected terms' statistics.
 */
public data class PhraseWildcardQuery(
    public val field: String,
    public val terms: List<PhraseWildcardTerm>,
    public val slop: Int = 0,
    public val maxMultiTermExpansions: Int,
    public val segmentOptimizationEnabled: Boolean = true,
) : Query {
    /** Scores the expanded phrase with the boost folded into its similarity weight. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, searcher.withFoldedBoost(boost) { searcher.scorePhraseWildcard(this) })

    /** Builds a [PhraseWildcardQuery] one position at a time, like Lucene's `PhraseWildcardQuery.Builder`. */
    public class Builder(
        private val field: String,
        private val maxMultiTermExpansions: Int,
        private val segmentOptimizationEnabled: Boolean = true,
    ) {
        private val terms = ArrayList<PhraseWildcardTerm>()
        private var slop = 0

        /** Adds an exact [term] at the next position. */
        public fun addTerm(term: String): Builder = apply { terms += PhraseWildcardTerm.Single(term) }

        /** Adds a multi-term [query] on this builder's field at the next position. */
        public fun addMultiTerm(query: Query): Builder = apply { terms += PhraseWildcardTerm.Multi(query) }

        /** Sets the phrase slop. */
        public fun setSlop(slop: Int): Builder = apply { this.slop = slop }

        /** The query built so far. */
        public fun build(): PhraseWildcardQuery = PhraseWildcardQuery(field, terms.toList(), slop, maxMultiTermExpansions, segmentOptimizationEnabled)
    }

    init {
        require(slop >= 0) { "slop value cannot be negative" }
    }
}

/** Whether [term] is one of the terms a multi-term [PhraseWildcardQuery] position expands to. */
public fun matchesPhraseWildcard(position: PhraseWildcardTerm.Multi, term: String): Boolean = matchesMultiTermQuery(position.query, term)

/**
 * Matches documents with a numeric or sorted-numeric doc value in [field] inside any of [ranges] (inclusive), with
 * constant score `1.0`, like Lucene's sandbox `DocValuesMultiRangeQuery.SortedNumericStabbingBuilder`.
 */
public data class NumericDocValuesMultiRangeQuery(public val field: String, public val ranges: List<LongPointRange>) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { ctx -> ranges.flatMap { r -> searcher.docValuesRangeLeafDocs(DocValuesRangeQuery(field, r.min, r.max))(ctx).toList() }.asSequence() }
}

/**
 * Matches documents with a sorted or sorted-set doc value in [field] inside any of [ranges] (inclusive bounds, UTF-8
 * byte order), with constant score `1.0`, like Lucene's sandbox `DocValuesMultiRangeQuery.SortedSetStabbingBuilder`.
 */
public data class SortedDocValuesMultiRangeQuery(public val field: String, public val ranges: List<Pair<String, String>>) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { ctx -> ranges.flatMap { (lo, hi) -> searcher.sortedDocValuesRangeLeafDocs(SortedDocValuesRangeQuery(field, lo, hi))(ctx).toList() }.asSequence() }
}

/**
 * Union of multiple long ranges evaluated against a `SortedNumericDocValues` (or `NumericDocValues`)
 * field after merging overlapping clauses into sorted disjoint [sortedClauses], matching Apache
 * Lucene's `org.apache.lucene.sandbox.search.SortedNumericDocValuesMultiRangeQuery`.
 */
public class SortedNumericDocValuesMultiRangeQuery(
    /** Doc-values field name. */
    public val fieldName: String,
    clauses: List<LongPointRange>,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { ctx -> sortedClauses.flatMap { r -> searcher.docValuesRangeLeafDocs(DocValuesRangeQuery(fieldName, r.min, r.max))(ctx).toList() }.asSequence() }


    /** Sorted non-overlapping normalized inclusive ranges evaluated by this query. */
    public val sortedClauses: List<LongPointRange> = resolveOverlaps(clauses)

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is SortedNumericDocValuesMultiRangeQuery &&
                fieldName == other.fieldName &&
                sortedClauses == other.sortedClauses
            )

    override fun hashCode(): Int = 31 * fieldName.hashCode() + sortedClauses.hashCode()

    override fun toString(): String = "$fieldName:$sortedClauses"

    private companion object {
        private data class Edge(
            val value: Long,
            val range: LongPointRange,
            val isPoint: Boolean,
            val isUpper: Boolean,
        )

        fun resolveOverlaps(clauses: List<LongPointRange>): List<LongPointRange> {
            val out = ArrayList<LongPointRange>()
            val edges = ArrayList<Edge>(clauses.size * 2)
            for (r in clauses) {
                when {
                    r.min == r.max -> edges.add(Edge(r.min, r, isPoint = true, isUpper = false))
                    r.min < r.max -> {
                        edges.add(Edge(r.min, r, isPoint = false, isUpper = false))
                        edges.add(Edge(r.max, r, isPoint = false, isUpper = true))
                    }
                }
            }
            edges.sortWith(compareBy<Edge> { it.value }.thenByDescending { it.isPoint })
            var depth = 0
            var startVal = 0L
            for (i in edges.indices) {
                val e = edges[i]
                if (depth == 0 && e.isPoint) {
                    if (i < edges.lastIndex && e.value == edges[i + 1].value) {
                        continue
                    }
                    out.add(e.range)
                }
                if (!e.isPoint) {
                    if (!e.isUpper) {
                        depth++
                        if (depth == 1) startVal = e.value
                    } else {
                        depth--
                        if (depth == 0) {
                            out.add(LongPointRange(startVal, e.value))
                        }
                    }
                }
            }
            return out
        }
    }
}

/**
 * Union of multiple UTF-8 byte ranges evaluated against a `SortedSetDocValues` (or
 * `SortedDocValues`) field, matching Apache Lucene's
 * `org.apache.lucene.sandbox.search.SortedSetDocValuesMultiRangeQuery`.
 */
public class SortedSetDocValuesMultiRangeQuery(
    /** Doc-values field name. */
    public val fieldName: String,
    clauses: List<Pair<String, String>>,
) : Query {
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        constantLeafWeight(this, boost) { ctx -> rangeClauses.flatMap { (lo, hi) -> searcher.sortedDocValuesRangeLeafDocs(SortedDocValuesRangeQuery(fieldName, lo, hi))(ctx).toList() }.asSequence() }


    /** Inclusive dictionary ordinal interval resolved for one or more merged clauses. */
    public class OrdRange(
        /** Lower dictionary ordinal (inclusive). */
        public val lower: Long,
        /** Upper dictionary ordinal (inclusive). */
        public var upper: Long,
    )

    /** Sorted list of valid inclusive `[lower, upper]` clauses in unsigned UTF-8 byte order. */
    public val rangeClauses: List<Pair<String, String>> = clauses
        .filter { (lo, hi) -> compareUnsignedUtf8(lo, hi) <= 0 }
        .sortedWith { a, b ->
            val cmpFirst = compareUnsignedUtf8(a.first, b.first)
            if (cmpFirst != 0) cmpFirst else compareUnsignedUtf8(a.second, b.second)
        }

    override fun equals(other: Any?): Boolean =
        this === other || (
            other is SortedSetDocValuesMultiRangeQuery &&
                fieldName == other.fieldName &&
                rangeClauses == other.rangeClauses
            )

    override fun hashCode(): Int = 31 * fieldName.hashCode() + rangeClauses.hashCode()

    override fun toString(): String = "$fieldName:$rangeClauses"

    private companion object {
        fun compareUnsignedUtf8(a: String, b: String): Int = compareGroupingOrRangeUtf8(a, b)
    }
}

private fun compareGroupingOrRangeUtf8(a: String, b: String): Int {
    val ab = a.encodeToByteArray()
    val bb = b.encodeToByteArray()
    val min = minOf(ab.size, bb.size)
    for (i in 0 until min) {
        val cmp = (ab[i].toInt() and 0xFF) - (bb[i].toInt() and 0xFF)
        if (cmp != 0) return cmp
    }
    return ab.size.compareTo(bb.size)
}

/**
 * Builder namespace for multi-range doc-values stabbing queries, matching Apache Lucene's
 * `org.apache.lucene.sandbox.search.DocValuesMultiRangeQuery`.
 */
public object DocValuesMultiRangeQuery {
    /**
     * Builder for [SortedNumericDocValuesMultiRangeQuery] (or [MatchNoDocsQuery] when no valid
     * range clause was added), matching Lucene's
     * `DocValuesMultiRangeQuery.SortedNumericStabbingBuilder`.
     */
    public open class SortedNumericStabbingBuilder(
        /** Doc-values field name. */
        protected val fieldName: String,
    ) {
        protected val clauses: MutableList<LongPointRange> = ArrayList()

        /** Adds inclusive numeric range `[lowerValue, upperValue]`, ignoring inverted ranges. */
        public fun add(lowerValue: Long, upperValue: Long): SortedNumericStabbingBuilder {
            if (upperValue >= lowerValue) {
                clauses.add(LongPointRange(lowerValue, upperValue))
            }
            return this
        }

        /** Builds the query, returning [MatchNoDocsQuery] if no valid clauses were added. */
        public fun build(): Query =
            if (clauses.isEmpty()) MatchNoDocsQuery else createSortedNumericDocValuesMultiRangeQuery()

        /** Factory hook matching Lucene's `createSortedNumericDocValuesMultiRangeQuery()`. */
        protected open fun createSortedNumericDocValuesMultiRangeQuery(): Query =
            SortedNumericDocValuesMultiRangeQuery(fieldName, clauses)
    }

    /**
     * Builder for [SortedSetDocValuesMultiRangeQuery] (or [MatchNoDocsQuery] when no valid range
     * clause was added), matching Lucene's `DocValuesMultiRangeQuery.SortedSetStabbingBuilder`.
     */
    public open class SortedSetStabbingBuilder(
        /** Doc-values field name. */
        protected val fieldName: String,
    ) {
        protected val clauses: MutableList<Pair<String, String>> = ArrayList()

        /** Adds inclusive UTF-8 range `[lowerValue, upperValue]`, ignoring inverted ranges. */
        public fun add(lowerValue: String, upperValue: String): SortedSetStabbingBuilder {
            if (compareGroupingOrRangeUtf8(lowerValue, upperValue) <= 0) {
                clauses.add(lowerValue to upperValue)
            }
            return this
        }

        /** Adds inclusive UTF-8 byte range `[lowerValue, upperValue]`, ignoring inverted ranges. */
        public fun add(lowerValue: ByteArray, upperValue: ByteArray): SortedSetStabbingBuilder =
            add(lowerValue.decodeToString(), upperValue.decodeToString())

        /** Adds an exact single-value clause `[singleValue, singleValue]`. */
        public fun add(singleValue: String): SortedSetStabbingBuilder = add(singleValue, singleValue)

        /** Adds an exact single-value UTF-8 byte clause `[singleValue, singleValue]`. */
        public fun add(singleValue: ByteArray): SortedSetStabbingBuilder =
            add(singleValue.decodeToString())

        /** Builds the query, returning [MatchNoDocsQuery] if no valid clauses were added. */
        public fun build(): Query =
            if (clauses.isEmpty()) MatchNoDocsQuery else createSortedSetDocValuesMultiRangeQuery()

        /** Factory hook matching Lucene's `createSortedSetDocValuesMultiRangeQuery()`. */
        protected open fun createSortedSetDocValuesMultiRangeQuery(): Query =
            SortedSetDocValuesMultiRangeQuery(fieldName, clauses)
    }
}
