package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext

/**
 * Abstract base class for queries in the Indri search-engine family, providing shared clause
 * storage, iteration, equality, hashing, and formatting, matching Apache Lucene's
 * `org.apache.lucene.search.IndriQuery`.
 *
 * @property clauses boolean clauses combined by this query.
 */
public sealed class IndriQuery(
    public val clauses: List<BooleanClause>,
) : Query, Iterable<BooleanClause> {
    /** Iterates over [clauses] in declaration order. */
    override fun iterator(): Iterator<BooleanClause> = clauses.iterator()

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other == null || this::class != other::class) return false
        other as IndriQuery
        return clauses == other.clauses
    }

    override fun hashCode(): Int {
        val h = clauses.hashCode()
        return if (h == 0) 1 else h
    }

    override fun toString(): String = buildString {
        for (i in clauses.indices) {
            val c = clauses[i]
            val occurPrefix = when (c.occur) {
                Occur.Must -> "+"
                Occur.Filter -> "#"
                Occur.Should -> ""
                Occur.MustNot -> "-"
            }
            append(occurPrefix)
            val sub = c.query
            if (sub is BooleanQuery) {
                append('(').append(sub).append(')')
            } else {
                append(sub)
            }
            if (i != clauses.lastIndex) {
                append(' ')
            }
        }
    }
}

/**
 * Combines sub-queries using Indri's weighted smoothing-average operator, matching Apache Lucene's
 * `org.apache.lucene.search.IndriAndQuery`.
 *
 * On each segment, only clauses with at least one live matching document on that segment are
 * active. When a single clause is active, its direct score is returned (matching Lucene's
 * `IndriAndWeight.getScorer`); when multiple clauses are active, each candidate document in the
 * disjunction is scored as:
 *
 * `sum(boost_i * (matches_i ? score_i : smoothingScore_i)) / sum(boost_i)`
 *
 * For term clauses, `smoothingScore_i` evaluates `similarity.score(0, norm)` (the term's Dirichlet
 * smoothing floor in that document), and nested [IndriAndQuery] clauses recursively apply the same
 * formula.
 *
 * **Parity note against Apache Lucene 10.6.0:** Kucene evaluates the Metzler-Croft /
 * `IndriAndScorer` smoothing-average formula directly for multi-clause queries, whereas Apache
 * Lucene 10.6.0's `IndriAndScorer.scoreDoc` guards sub-scorers with `instanceof IndriScorer`
 * (which `TermScorer` does not extend) and thus yields `0.0` for multi-term `IndriAndQuery`
 * queries. Matched document ID sets and single-active-clause scores match Lucene 10.6.0 identically.
 */
public class IndriAndQuery(
    clauses: List<BooleanClause>,
) : IndriQuery(clauses) {
    /** Convenience vararg constructor delegating to [IndriAndQuery]. */
    public constructor(vararg clauses: BooleanClause) : this(clauses.toList())

    /** Scores with Indri's smoothing when the weight is created; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreIndriAnd(this))
}

/**
 * Optional hook supplying a richer non-match [Explanation] when a document is absent from a
 * [DocAndScoreQuery], matching Apache Lucene's `DocAndScoreQuery.NoMatchExplainer`.
 */
public fun interface NoMatchExplainer {
    /**
     * Explains why local document [doc] in [context] did not match within the [topN] precomputed
     * documents, or returns `null` to fall back to the generic non-match message.
     */
    public fun explain(context: LeafReaderContext, doc: Int, topN: Int): Explanation?
}

/**
 * A query wrapping precomputed global document IDs and scores (typically produced by a
 * vector/nearest-neighbor pre-pass), bound to the [IndexReader] they were collected against,
 * matching Apache Lucene's `org.apache.lucene.search.DocAndScoreQuery`.
 *
 * Evaluating or explaining this query against any other [IndexReader] throws
 * [IllegalStateException].
 *
 * @property maxScore score of the highest-ranked hit captured from the input `topK` before doc-ID sorting.
 * @property visited total hit count (`totalHits`) reported by the originating search.
 * @property reentryCount purely informational count of leaves re-entered when producing this query.
 */
public class DocAndScoreQuery internal constructor(
    internal val internalDocs: IntArray,
    internal val internalScores: FloatArray,
    public val maxScore: Float,
    internal val segmentStarts: IntArray,
    public val visited: Long,
    internal val contextIdentity: Any,
    public val reentryCount: Int,
    internal val noMatchExplainer: NoMatchExplainer? = null,
) : Query {
    /** Serves its fixed documents and scores; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreDocAndScore(this))

    /** Sorted ascending global document IDs matched by this query. */
    public val docs: IntArray get() = internalDocs.copyOf()

    /** Precomputed float scores aligned positionally with [docs]. */
    public val scores: FloatArray get() = internalScores.copyOf()

    /** Number of precomputed documents matched by this query. */
    public val size: Int get() = internalDocs.size

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DocAndScoreQuery) return false
        return contextIdentity === other.contextIdentity &&
            internalDocs.contentEquals(other.internalDocs) &&
            internalScores.contentEquals(other.internalScores)
    }

    override fun hashCode(): Int {
        var result = contextIdentity.hashCode()
        result = 31 * result + internalDocs.contentHashCode()
        result = 31 * result + internalScores.contentHashCode()
        return result
    }

    override fun toString(): String = "DocAndScoreQuery[${internalDocs.size} doc(s), maxScore=$maxScore]"

    public companion object {
        /**
         * Creates a [DocAndScoreQuery] matching the exact documents and scores in [topK].
         *
         * The entries of [topK] are expected in descending score order so `topK.scoreDocs[0].score`
         * captures [maxScore] before the documents are sorted into ascending doc-ID order, matching
         * Lucene's `DocAndScoreQuery.createDocAndScoreQuery`.
         *
         * @param reader the [IndexReader] whose global document IDs [topK] addresses.
         * @param topK non-empty search results to wrap.
         * @param reentryCount optional informational leaf re-entry count recorded on the query.
         * @param noMatchExplainer optional hook explaining documents not present in [topK].
         */
        public fun createDocAndScoreQuery(
            reader: IndexReader,
            topK: TopDocs,
            reentryCount: Int = 0,
            noMatchExplainer: NoMatchExplainer? = null,
        ): DocAndScoreQuery {
            require(topK.scoreDocs.isNotEmpty()) { "topK must be non-empty" }
            val maxScore = topK.scoreDocs[0].score.toFloat()
            val sorted = topK.scoreDocs.sortedBy { it.docId }
            val docs = IntArray(sorted.size) { sorted[it].docId }
            val scores = FloatArray(sorted.size) { sorted[it].score.toFloat() }
            val segmentStarts = findSegmentStarts(reader.leaves(), docs)
            return DocAndScoreQuery(
                internalDocs = docs,
                internalScores = scores,
                maxScore = maxScore,
                segmentStarts = segmentStarts,
                visited = topK.totalHits.toLong(),
                contextIdentity = reader,
                reentryCount = reentryCount,
                noMatchExplainer = noMatchExplainer,
            )
        }

        /**
         * Computes the index offsets within ascending [docs] where each segment in [leaves] begins
         * (with a sentinel final element equal to `docs.size`), matching Lucene's
         * `DocAndScoreQuery.findSegmentStarts`.
         */
        public fun findSegmentStarts(leaves: List<LeafReaderContext>, docs: IntArray): IntArray {
            val starts = IntArray(leaves.size + 1)
            starts[starts.lastIndex] = docs.size
            if (starts.size <= 2) {
                return starts
            }
            var resultIndex = 0
            for (i in 1 until starts.lastIndex) {
                val upper = leaves[i].docBase
                val found = binarySearchInt(docs, resultIndex, docs.size, upper)
                resultIndex = if (found < 0) -1 - found else found
                starts[i] = resultIndex
            }
            return starts
        }
    }
}

/**
 * A numeric range query over `[lowerValue, upperValue]` (inclusive) that binary-searches the
 * primary numeric index sort (`INT` or `LONG`) on each segment when eligible, and delegates to
 * [fallbackQuery] on segments where the index-sort optimization does not apply (unsorted segment,
 * different primary sort field, multi-valued doc values, or block-indexed segment), matching Apache
 * Lucene's `org.apache.lucene.search.IndexSortSortedNumericDocValuesRangeQuery`.
 *
 * @property field indexed field name.
 * @property lowerValue inclusive lower bound.
 * @property upperValue inclusive upper bound.
 * @property fallbackQuery equivalent range query executed on ineligible segments (and used for explanations/matches).
 */
public data class IndexSortSortedNumericDocValuesRangeQuery(
    public val field: String,
    public val lowerValue: Long,
    public val upperValue: Long,
    public val fallbackQuery: Query,
) : Query {
    /** Matches the sorted range with a constant score of the boost. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, searcher.scoreIndexSortNumericRange(this))


    /**
     * Simplifies this query when `[lowerValue, upperValue]` covers the full `Long` range or when
     * [fallbackQuery] is already a terminal [MatchAllDocsQuery], [MatchNoDocsQuery], or
     * [FieldExistsQuery], matching Lucene's `IndexSortSortedNumericDocValuesRangeQuery.rewrite`.
     */
    public fun rewrite(): Query {
        if (lowerValue == Long.MIN_VALUE && upperValue == Long.MAX_VALUE) {
            return FieldExistsQuery(field)
        }
        if (fallbackQuery is MatchAllDocsQuery ||
            fallbackQuery is MatchNoDocsQuery ||
            fallbackQuery is FieldExistsQuery
        ) {
            return fallbackQuery
        }
        return this
    }

    /**
     * Returns `true` when [leaf] satisfies all preconditions for binary-searching the numeric index
     * sort instead of evaluating [fallbackQuery]: no block indexing, primary `INT`/`LONG` index sort
     * on [field], and single-valued numeric doc values present for [field].
     */
    public fun canUseIndexSort(leaf: LeafReader): Boolean {
        if (leaf.hasBlocks) return false
        val primarySort = leaf.primaryNumericIndexSort ?: return false
        if (primarySort.field != field) return false
        return leaf.singleValuedNumericDocValues(field) != null
    }

    override fun toString(): String = "$field:[$lowerValue TO $upperValue]"
}

internal fun binarySearchInt(array: IntArray, fromIndex: Int, toIndex: Int, key: Int): Int {
    var lo = fromIndex
    var hi = toIndex - 1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        val midVal = array[mid]
        when {
            midVal < key -> lo = mid + 1
            midVal > key -> hi = mid - 1
            else -> return mid
        }
    }
    return -(lo + 1)
}
