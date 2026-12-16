package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FilteredTermsEnum
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.TermsEnum

/**
 * Produces per-leaf [FixedBitSet] instances identifying matching documents (typically parent
 * documents in block-join queries), matching Apache Lucene's `org.apache.lucene.search.join.BitSetProducer`.
 */
public fun interface BitSetProducer {
    /** Returns the bitset for [context], or `null` if no documents in that leaf match. */
    public fun getBitSet(context: LeafReaderContext): FixedBitSet?
}

/**
 * [BitSetProducer] that evaluates [query] per leaf and caches the resulting [FixedBitSet] per
 * [LeafReader], returning `null` for segments without matches, matching Apache Lucene's
 * `org.apache.lucene.search.join.QueryBitSetProducer`.
 */
public class QueryBitSetProducer(
    /** Filter query evaluated per leaf segment. */
    public val query: Query,
) : BitSetProducer {
    private val cache: MutableMap<LeafReader, FixedBitSet> = HashMap()

    override fun getBitSet(context: LeafReaderContext): FixedBitSet? {
        val reader = context.reader
        val cached = cache[reader]
        val bitSet = if (cached != null) {
            cached
        } else {
            val maxDoc = reader.maxDoc
            val computed = if (maxDoc == 0) {
                SENTINEL
            } else {
                val singleLeaf = object : IndexReader() {
                    private val leavesList = listOf(LeafReaderContext(reader, ord = 0, docBase = 0))
                    override fun leaves(): List<LeafReaderContext> = leavesList
                    override fun doClose() {}
                }
                val docIds = IndexSearcher(singleLeaf).matchingScores(query).keys
                if (docIds.isEmpty()) {
                    SENTINEL
                } else {
                    FixedBitSet(maxDoc).also { bs ->
                        for (docId in docIds) {
                            bs.set(docId)
                        }
                    }
                }
            }
            cache[reader] = computed
            computed
        }
        return if (bitSet === SENTINEL) null else bitSet
    }

    override fun toString(): String = "QueryBitSetProducer($query)"

    override fun equals(other: Any?): Boolean =
        this === other || (other is QueryBitSetProducer && query == other.query)

    override fun hashCode(): Int = 31 * query.hashCode() + 17

    private companion object {
        private val SENTINEL = FixedBitSet(0)
    }
}

/** How a join combines the scores of the documents it joins from, like Lucene's join `ScoreMode`. */
public enum class JoinScoreMode {
    /** No scoring: every joined document scores `1.0` (term join) or `0.0` (block join), times any boost. */
    None,

    /** The average of the joined scores. */
    Avg,

    /** The highest joined score. */
    Max,

    /** The sum of the joined scores. */
    Total,

    /** The lowest joined score. */
    Min,
}

/**
 * Joins documents by term, like Lucene's `JoinUtil.createJoinQuery` with the same searcher on both sides:
 * runs [fromQuery], collects the values of [fromField] in the matching documents, and matches every document
 * that has one of those values indexed as a term in [toField].
 *
 * [fromField] is read from doc values: sorted doc values when [multipleValuesPerDocument] is false, sorted-set
 * doc values when it is true. Each collected value gets the scores of the from-documents holding it combined by
 * [scoreMode]; a to-document then scores its value's score. When a to-document has several collected values,
 * the last one in UTF-8 byte order wins if [multipleValuesPerDocument] is false and the first if it is true, as
 * in Lucene. With [JoinScoreMode.None] every match scores `1.0`.
 */
public data class JoinQuery(
    public val fromField: String,
    public val multipleValuesPerDocument: Boolean,
    public val toField: String,
    public val fromQuery: Query,
    public val scoreMode: JoinScoreMode = JoinScoreMode.None,
) : Query {
    /** Collects the from side when the weight is created, as Lucene's `JoinUtil` does; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, JoinSearch.termJoin(searcher.leaves, this, searcher.scoreQuery(fromQuery)))
}

/**
 * Matches parent documents whose children match [childQuery], like Lucene's `ToParentBlockJoinQuery`.
 *
 * Documents are joined by block: each parent, a document matching [parentsFilter], owns the documents
 * immediately before it back to the previous parent, so blocks must be added with their children first and
 * the parent last, in one call that keeps them contiguous (`addDocuments` on a writer). A parent scores its
 * matching children's scores combined by [scoreMode]; [JoinScoreMode.None] scores `0.0`. Delete whole blocks:
 * a block with only some of its documents deleted joins differently from Lucene.
 *
 * Searching throws [IllegalStateException] if [childQuery] matches a parent document, as Lucene does.
 */
public data class ToParentBlockJoinQuery(
    public val childQuery: Query,
    public val parentsFilter: Query,
    public val scoreMode: JoinScoreMode,
) : Query {
    /** Rewrites [childQuery], wrapping it again when it changes. */
    override fun rewrite(searcher: IndexSearcher): Query {
        val childRewrite = childQuery.rewrite(searcher)
        return if (childRewrite !== childQuery && childRewrite != childQuery) {
            ToParentBlockJoinQuery(childRewrite, parentsFilter, scoreMode)
        } else {
            this
        }
    }

    /** Visits this join query as a leaf in the query tree, matching Lucene's `ToParentBlockJoinQuery.visit`. */
    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }

    /** Scores each parent from its children's scores, the boost passed to the child weight as in Lucene. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, JoinSearch.toParent(searcher.leaves, this, searcher.scoreQuery((if (boost == 1f) childQuery else BoostQuery(childQuery, boost))), searcher.scoreQuery(parentsFilter).keys))


    /** Convenience constructor accepting a Lucene-style [QueryBitSetProducer]. */
    public constructor(
        childQuery: Query,
        parentsFilter: QueryBitSetProducer,
        scoreMode: JoinScoreMode,
    ) : this(childQuery, parentsFilter.query, scoreMode)
}

/**
 * Matches the children of parent documents matching [parentQuery], like Lucene's `ToChildBlockJoinQuery`:
 * the inverse of [ToParentBlockJoinQuery], with the same block layout. Each child scores its parent's score.
 *
 * Searching throws [IllegalStateException] if [parentQuery] matches a document that is not a parent, as
 * Lucene does.
 */
public data class ToChildBlockJoinQuery(
    public val parentQuery: Query,
    public val parentsFilter: Query,
) : Query {
    /** Rewrites [parentQuery], wrapping it again when it changes. */
    override fun rewrite(searcher: IndexSearcher): Query {
        val parentRewrite = parentQuery.rewrite(searcher)
        return if (parentRewrite !== parentQuery && parentRewrite != parentQuery) {
            ToChildBlockJoinQuery(parentRewrite, parentsFilter)
        } else {
            this
        }
    }

    /** Visits this join query as a leaf in the query tree, matching Lucene's `ToChildBlockJoinQuery.visit`. */
    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }

    /** Scores each child with its parent's score, the boost passed to the parent weight as in Lucene. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, JoinSearch.toChild(searcher.leaves, searcher.scoreQuery((if (boost == 1f) parentQuery else BoostQuery(parentQuery, boost))), searcher.scoreQuery(parentsFilter).keys))


    /** Convenience constructor accepting a Lucene-style [QueryBitSetProducer]. */
    public constructor(
        parentQuery: Query,
        parentsFilter: QueryBitSetProducer,
    ) : this(parentQuery, parentsFilter.query)
}

/** The point type a [NumericJoinQuery] joins on, like the `numericType` of Lucene's numeric `JoinUtil.createJoinQuery`. */
public enum class JoinNumericType {
    /** `IntPoint` to-values; from-values are the doc values' low 32 bits. */
    Int,

    /** `LongPoint` to-values. */
    Long,

    /** `FloatPoint` to-values; from-values are raw float bits, as `FloatDocValuesField` stores them. */
    Float,

    /** `DoublePoint` to-values; from-values are raw double bits, as `DoubleDocValuesField` stores them. */
    Double,
}

/**
 * Joins documents by number, like Lucene's numeric `JoinUtil.createJoinQuery`: runs [fromQuery], collects the
 * numeric doc values of [fromField] in the matching documents (sorted-numeric when [multipleValuesPerDocument],
 * numeric otherwise, where a document without a value contributes `0`), and matches every document with a
 * [toField] point of [numericType] equal to one of them. Scores combine as in [JoinQuery]; when a to-document
 * has several matching points, the smallest wins if [multipleValuesPerDocument] and the largest otherwise.
 */
public data class NumericJoinQuery(
    public val fromField: String,
    public val multipleValuesPerDocument: Boolean,
    public val toField: String,
    public val numericType: JoinNumericType,
    public val fromQuery: Query,
    public val scoreMode: JoinScoreMode = JoinScoreMode.None,
) : Query {
    /** Collects the from side when the weight is created; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, JoinSearch.numericJoin(searcher.leaves, this, searcher.scoreQuery(fromQuery)))
}

/**
 * Matches the children of the single parent document [parentDocId] that match [childQuery], scoring as
 * [childQuery] does, like Lucene's `ParentChildrenBlockJoinQuery`. The children are the documents between the
 * previous parent ([parentFilter]) and [parentDocId], in the same segment.
 */
public data class ParentChildrenBlockJoinQuery(
    public val parentFilter: Query,
    public val childQuery: Query,
    public val parentDocId: Int,
) : Query {
    /** Rewrites [childQuery], wrapping it again when it changes. */
    override fun rewrite(searcher: IndexSearcher): Query {
        val childRewrite = childQuery.rewrite(searcher)
        return if (childRewrite !== childQuery && childRewrite != childQuery) {
            ParentChildrenBlockJoinQuery(parentFilter, childRewrite, parentDocId)
        } else {
            this
        }
    }

    /** Visits this join query as a leaf in the query tree, matching Lucene's `ParentChildrenBlockJoinQuery.visit`. */
    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }

    /** Scores the children of one parent, the boost passed to the child weight as in Lucene. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, JoinSearch.parentChildren(searcher.leaves, this, searcher.scoreQuery((if (boost == 1f) childQuery else BoostQuery(childQuery, boost))), searcher.scoreQuery(parentFilter).keys))


    /** Convenience constructor accepting a Lucene-style [QueryBitSetProducer]. */
    public constructor(
        parentFilter: QueryBitSetProducer,
        childQuery: Query,
        parentDocId: Int,
    ) : this(parentFilter.query, childQuery, parentDocId)
}

/**
 * Matches up to [childLimitPerParent] child documents per matched parent document in block-join
 * order, combining parent and child scores with [scoreCombiner], matching Apache Lucene's
 * `ParentsChildrenBlockJoinQuery`.
 */
public class ParentsChildrenBlockJoinQuery(
    public val parentsFilter: Query,
    public val parentQuery: Query,
    public val childQuery: Query,
    public val childLimitPerParent: Int = DEFAULT_CHILD_LIMIT_PER_PARENT,
    public val scoreCombiner: (Float, Float) -> Float = Float::plus,
) : Query {
    /** Rewrites [parentQuery] and [childQuery], wrapping them again when either changes. */
    override fun rewrite(searcher: IndexSearcher): Query {
        val parentRewrite = parentQuery.rewrite(searcher)
        val childRewrite = childQuery.rewrite(searcher)
        return if ((parentRewrite !== parentQuery && parentRewrite != parentQuery) ||
            (childRewrite !== childQuery && childRewrite != childQuery)
        ) {
            ParentsChildrenBlockJoinQuery(parentsFilter, parentRewrite, childRewrite, childLimitPerParent, scoreCombiner)
        } else {
            this
        }
    }

    /** Visits this join query as a leaf in the query tree, matching Lucene's `ParentsChildrenBlockJoinQuery.visit`. */
    override fun visit(visitor: QueryVisitor) {
        visitor.visitLeaf(this)
    }

    /** Scores parents and children with the boost passed to both inner weights. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, 1f, searcher.scoreParentsChildren(this, boost))


    /** Convenience constructor accepting a Lucene-style [QueryBitSetProducer]. */
    public constructor(
        parentsFilter: QueryBitSetProducer,
        parentQuery: Query,
        childQuery: Query,
        childLimitPerParent: Int = DEFAULT_CHILD_LIMIT_PER_PARENT,
        scoreCombiner: (Float, Float) -> Float = Float::plus,
    ) : this(parentsFilter.query, parentQuery, childQuery, childLimitPerParent, scoreCombiner)

    init {
        require(childLimitPerParent > 0) {
            "childLimitPerParent must be > 0, got $childLimitPerParent"
        }
    }

    override fun equals(other: Any?): Boolean =
        other is ParentsChildrenBlockJoinQuery &&
            parentsFilter == other.parentsFilter &&
            parentQuery == other.parentQuery &&
            childQuery == other.childQuery &&
            childLimitPerParent == other.childLimitPerParent

    override fun hashCode(): Int {
        var h = parentsFilter.hashCode()
        h = 31 * h + parentQuery.hashCode()
        h = 31 * h + childQuery.hashCode()
        h = 31 * h + childLimitPerParent
        return h
    }

    override fun toString(): String =
        "ParentsChildrenBlockJoinQuery(parentQuery=$parentQuery, childQuery=$childQuery, limit=$childLimitPerParent)"

    public companion object {
        /** Default unlimited child matches per parent (`Int.MAX_VALUE`). */
        public const val DEFAULT_CHILD_LIMIT_PER_PARENT: Int = Int.MAX_VALUE
    }
}

/**
 * Matches target documents containing any key in [termScores] in inverted [field] and scores
 * each matching document with the corresponding aggregated score, matching Apache Lucene's
 * `TermsIncludingScoreQuery`.
 */
public data class TermsIncludingScoreQuery(
    public val field: String,
    public val multipleValuesPerDocument: Boolean,
    public val termScores: Map<String, Float>,
) : Query {
    /** Scores each match with its collected from-side score; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, JoinSearch.scoreTermsIncludingScore(searcher.leaves, this))
}

/**
 * Matches target documents containing any numeric point in [pointScores] (encoded according to
 * [numericType]) in [field] and scores each matching document with the corresponding aggregated
 * score, matching Apache Lucene's `PointInSetIncludingScoreQuery`.
 */
public data class PointInSetIncludingScoreQuery(
    public val field: String,
    public val numericType: JoinNumericType,
    public val multipleValuesPerDocument: Boolean,
    public val pointScores: Map<Long, Float>,
) : Query {
    /** Scores each match with its collected from-side score; the boost multiplies each score. */
    override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
        precomputedWeight(searcher, this, boost, JoinSearch.scorePointInSetIncludingScore(searcher.leaves, this))
}

/**
 * Query-time join factory supporting both same-index and cross-index joins by collecting join keys
 * and aggregated scores from [fromSearcher], matching Apache Lucene's
 * `org.apache.lucene.search.join.JoinUtil`.
 */
public object JoinUtil {
    /**
     * Executes [fromQuery] against [fromSearcher], aggregates scores per distinct term in
     * [fromField] according to [scoreMode], and returns a [Query] matching [toField].
     */
    public fun createJoinQuery(
        fromField: String,
        multipleValuesPerDocument: Boolean,
        toField: String,
        fromQuery: Query,
        fromSearcher: IndexSearcher,
        scoreMode: JoinScoreMode,
    ): Query {
        val fromScores = fromSearcher.matchingScores(fromQuery)
        if (fromScores.isEmpty()) return MatchNoDocsQuery
        val termScores = JoinSearch.collectTermScores(
            leaves = fromSearcher.leaves,
            fromField = fromField,
            multipleValuesPerDocument = multipleValuesPerDocument,
            scoreMode = scoreMode,
            fromScores = fromScores,
        )
        if (termScores.isEmpty()) return MatchNoDocsQuery
        return if (scoreMode == JoinScoreMode.None) {
            TermInSetQuery(toField, termScores.keys.toSet())
        } else {
            TermsIncludingScoreQuery(
                field = toField,
                multipleValuesPerDocument = multipleValuesPerDocument,
                termScores = termScores.mapValues { it.value.toFloat() },
            )
        }
    }

    /**
     * Executes [fromQuery] against [fromSearcher], aggregates scores per numeric doc value in
     * [fromField] according to [scoreMode], and returns a [Query] matching point field [toField]
     * encoded as [numericType].
     */
    public fun createJoinQuery(
        fromField: String,
        multipleValuesPerDocument: Boolean,
        toField: String,
        numericType: JoinNumericType,
        fromQuery: Query,
        fromSearcher: IndexSearcher,
        scoreMode: JoinScoreMode,
    ): Query {
        val fromScores = fromSearcher.matchingScores(fromQuery)
        if (fromScores.isEmpty()) return MatchNoDocsQuery
        val pointScores = JoinSearch.collectNumericScores(
            leaves = fromSearcher.leaves,
            fromField = fromField,
            multipleValuesPerDocument = multipleValuesPerDocument,
            scoreMode = scoreMode,
            fromScores = fromScores,
        )
        if (pointScores.isEmpty()) return MatchNoDocsQuery
        return PointInSetIncludingScoreQuery(
            field = toField,
            numericType = numericType,
            multipleValuesPerDocument = multipleValuesPerDocument,
            pointScores = pointScores.mapValues { it.value.toFloat() },
        )
    }
}

/**
 * Validates that an index has a structurally valid block-join layout, matching Apache Lucene's
 * `CheckJoinIndex`.
 */
public object CheckJoinIndex {
    private fun allParentDocsInLeaf(ctx: LeafReaderContext, searcher: IndexSearcher, parentsFilter: Query): IntArray {
        if (parentsFilter is TermQuery) {
            val te = ctx.reader.terms(parentsFilter.field)?.iterator() ?: return IntArray(0)
            if (!te.seekExact(parentsFilter.term)) return IntArray(0)
            val postings = te.postings(PostingsEnum.NONE)
            val docs = ArrayList<Int>()
            while (true) {
                val d = postings.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                docs.add(d)
            }
            docs.sort()
            return docs.toIntArray()
        }
        val end = ctx.docBase + ctx.reader.maxDoc
        return searcher.matchingScores(parentsFilter).keys
            .filter { it >= ctx.docBase && it < end }
            .map { it - ctx.docBase }
            .sorted()
            .toIntArray()
    }

    /**
     * Checks every non-empty segment in [searcher] against [parentsFilter], throwing
     * [IllegalStateException] if a segment has no parents, does not end with a parent document,
     * or has a live parent with a deleted child or a deleted parent with a live child.
     */
    public fun check(searcher: IndexSearcher, parentsFilter: Query) {
        for (ctx in searcher.leaves) {
            val maxDoc = ctx.reader.maxDoc
            if (maxDoc == 0) continue
            val parents = allParentDocsInLeaf(ctx, searcher, parentsFilter)
            check(parents.isNotEmpty()) {
                "Every segment should have at least one parent, but leaf ${ctx.docBase} does not have any"
            }
            check(parents.last() == maxDoc - 1) {
                "The last document of a segment must always be a parent, but leaf ${ctx.docBase} has a child as a last doc"
            }
            val live = ctx.reader.liveDocs ?: continue
            var prevParent = -1
            for (parentDoc in parents) {
                val parentIsLive = live.get(parentDoc)
                for (child in (prevParent + 1) until parentDoc) {
                    val childIsLive = live.get(child)
                    check(parentIsLive == childIsLive) {
                        if (parentIsLive) {
                            "Parent doc $parentDoc of segment ${ctx.docBase} is live but has a deleted child document $child"
                        } else {
                            "Parent doc $parentDoc of segment ${ctx.docBase} is deleted but has a live child document $child"
                        }
                    }
                }
                prevParent = parentDoc
            }
        }
    }
}

/** Join evaluation over a searcher's leaves, keyed by index-wide doc id like the rest of [IndexSearcher]. */
internal object JoinSearch {
    fun termJoin(leaves: List<LeafReaderContext>, query: JoinQuery, fromScores: Map<Int, Double>): Map<Int, Double> {
        val termScores = collectTermScores(leaves, query.fromField, query.multipleValuesPerDocument, query.scoreMode, fromScores)
        if (termScores.isEmpty()) return emptyMap()
        return scoreTermMap(leaves, query.toField, query.multipleValuesPerDocument, termScores)
    }

    fun scoreTermsIncludingScore(leaves: List<LeafReaderContext>, query: TermsIncludingScoreQuery): Map<Int, Double> {
        if (query.termScores.isEmpty()) return emptyMap()
        return scoreTermMap(leaves, query.field, query.multipleValuesPerDocument, query.termScores.mapValues { it.value.toDouble() })
    }

    fun collectTermScores(
        leaves: List<LeafReaderContext>,
        fromField: String,
        multipleValuesPerDocument: Boolean,
        scoreMode: JoinScoreMode,
        fromScores: Map<Int, Double>,
    ): Map<String, Double> {
        val scoring = scoreMode != JoinScoreMode.None
        val sums = HashMap<String, Double>()
        val counts = HashMap<String, Int>()
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val docs = fromScores.keys.filter { it >= ctx.docBase && it < end }.sorted()
            if (docs.isEmpty()) continue
            val single = if (multipleValuesPerDocument) null else ctx.reader.sortedDocValues(fromField)
            val multi = if (multipleValuesPerDocument) ctx.reader.sortedSetDocValues(fromField) else null
            for (doc in docs) {
                val local = doc - ctx.docBase
                val values = when {
                    single != null -> if (single.advanceExact(local)) listOf(single.stringValue()) else emptyList()
                    multi != null -> if (multi.advanceExact(local)) multi.stringValues() else emptyList()
                    else -> emptyList()
                }
                val score = fromScores.getValue(doc).toFloat().toDouble()
                for (value in values) {
                    val existing = sums[value]
                    sums[value] = when {
                        existing == null || !scoring -> score
                        scoreMode == JoinScoreMode.Min -> minOf(existing, score)
                        scoreMode == JoinScoreMode.Max -> maxOf(existing, score)
                        else -> existing + score
                    }
                    counts[value] = (counts[value] ?: 0) + 1
                }
            }
        }
        return sums.mapValues { (term, sum) ->
            when (scoreMode) {
                JoinScoreMode.None -> 1.0
                JoinScoreMode.Avg -> (sum / counts.getValue(term)).toFloat().toDouble()
                else -> sum.toFloat().toDouble()
            }
        }
    }

    private fun scoreTermMap(
        leaves: List<LeafReaderContext>,
        toField: String,
        multipleValuesPerDocument: Boolean,
        termScores: Map<String, Double>,
    ): Map<Int, Double> {
        val terms = termScores.keys.sortedWith { a, b -> compareStringsUtf8(a, b) }
        val result = HashMap<Int, Double>()
        for (ctx in leaves) {
            val te = ctx.reader.terms(toField)?.iterator() ?: continue
            val live = ctx.reader.liveDocs
            for (term in terms) {
                if (!te.seekExact(term)) continue
                val score = termScores.getValue(term)
                val postings = te.postings(PostingsEnum.NONE)
                while (true) {
                    val local = postings.nextDoc()
                    if (local == DocIdSetIterator.NO_MORE_DOCS) break
                    if (live != null && !live.get(local)) continue
                    val doc = ctx.docBase + local
                    if (!multipleValuesPerDocument || doc !in result) result[doc] = score
                }
            }
        }
        return result
    }

    fun numericJoin(leaves: List<LeafReaderContext>, query: NumericJoinQuery, fromScores: Map<Int, Double>): Map<Int, Double> {
        val pointScores = collectNumericScores(leaves, query.fromField, query.multipleValuesPerDocument, query.scoreMode, fromScores)
        if (pointScores.isEmpty()) return emptyMap()
        return scoreNumericMap(leaves, query.toField, query.numericType, query.multipleValuesPerDocument, pointScores)
    }

    fun scorePointInSetIncludingScore(
        leaves: List<LeafReaderContext>,
        query: PointInSetIncludingScoreQuery,
    ): Map<Int, Double> {
        if (query.pointScores.isEmpty()) return emptyMap()
        return scoreNumericMap(
            leaves,
            query.field,
            query.numericType,
            query.multipleValuesPerDocument,
            query.pointScores.mapValues { it.value.toDouble() },
        )
    }

    fun collectNumericScores(
        leaves: List<LeafReaderContext>,
        fromField: String,
        multipleValuesPerDocument: Boolean,
        scoreMode: JoinScoreMode,
        fromScores: Map<Int, Double>,
    ): Map<Long, Double> {
        val scoring = scoreMode != JoinScoreMode.None
        val sums = HashMap<Long, Double>()
        val counts = HashMap<Long, Int>()
        for (ctx in leaves) {
            val end = ctx.docBase + ctx.reader.maxDoc
            val docs = fromScores.keys.filter { it >= ctx.docBase && it < end }.sorted()
            if (docs.isEmpty()) continue
            val multi = if (multipleValuesPerDocument) ctx.reader.sortedNumericDocValues(fromField) else null
            val single = if (multipleValuesPerDocument) null else ctx.reader.numericDocValues(fromField)
            for (doc in docs) {
                val local = doc - ctx.docBase
                val values: LongArray = if (multipleValuesPerDocument) {
                    if (multi != null && multi.advanceExact(local)) multi.longValues() else LongArray(0)
                } else {
                    longArrayOf(if (single != null && single.advanceExact(local)) single.longValue() else 0L)
                }
                val score = fromScores.getValue(doc).toFloat().toDouble()
                for (value in values) {
                    val existing = sums[value]
                    sums[value] = when {
                        existing == null || !scoring -> score
                        scoreMode == JoinScoreMode.Min -> minOf(existing, score)
                        scoreMode == JoinScoreMode.Max -> maxOf(existing, score)
                        else -> existing + score
                    }
                    counts[value] = (counts[value] ?: 0) + 1
                }
            }
        }
        return sums.mapValues { (v, sum) ->
            when (scoreMode) {
                JoinScoreMode.None -> 1.0
                JoinScoreMode.Avg -> (sum / counts.getValue(v)).toFloat().toDouble()
                else -> sum.toFloat().toDouble()
            }
        }
    }

    private fun scoreNumericMap(
        leaves: List<LeafReaderContext>,
        toField: String,
        numericType: JoinNumericType,
        multipleValuesPerDocument: Boolean,
        pointScores: Map<Long, Double>,
    ): Map<Int, Double> {
        // The point each join value matches, as the sortable bytes Lucene's Int/Long/Float/DoublePoint encode.
        fun encode(v: kotlin.Long): String = when (numericType) {
            JoinNumericType.Int -> v.toInt().toLong().toString()
            JoinNumericType.Long -> v.toString()
            JoinNumericType.Float -> kotlin.Float.fromBits(v.toInt()).let { f -> if (f == 0f) f.toRawBits().toString() else f.toString() }
            JoinNumericType.Double -> kotlin.Double.fromBits(v).let { d -> if (d == 0.0) d.toRawBits().toString() else d.toString() }
        }
        fun decode(p: ByteArray): String {
            var u = 0L
            for (b in p) u = (u shl 8) or (b.toLong() and 0xFF)
            return when (numericType) {
                JoinNumericType.Int -> (u.toInt() xor kotlin.Int.MIN_VALUE).toLong().toString()
                JoinNumericType.Long -> (u xor kotlin.Long.MIN_VALUE).toString()
                JoinNumericType.Float -> (u.toInt() xor kotlin.Int.MIN_VALUE).let { s -> kotlin.Float.fromBits(s xor ((s shr 31) and 0x7fffffff)) }.let { f -> if (f == 0f) f.toRawBits().toString() else f.toString() }
                JoinNumericType.Double -> (u xor kotlin.Long.MIN_VALUE).let { s -> kotlin.Double.fromBits(s xor ((s shr 63) and 0x7fffffffffffffffL)) }.let { d -> if (d == 0.0) d.toRawBits().toString() else d.toString() }
            }
        }
        val scoreByPoint = HashMap<String, Double>()
        for ((v, sc) in pointScores) {
            scoreByPoint[encode(v)] = sc
        }
        val result = HashMap<Int, Double>()
        val chosen = HashMap<Int, ByteArray>()
        for (ctx in leaves) {
            val live = ctx.reader.liveDocs
            ctx.reader.visitPoints(toField) { local, packed ->
                if (live != null && !live.get(local)) return@visitPoints
                val key = decode(packed)
                val score = scoreByPoint[key] ?: return@visitPoints
                val doc = ctx.docBase + local
                val prev = chosen[doc]
                // Lucene visits points in ascending order: multi-valued joins keep the first match, others the last.
                val take = prev == null || (comparePacked(packed, prev) < 0) == multipleValuesPerDocument
                if (take) {
                    chosen[doc] = packed.copyOf()
                    result[doc] = score
                }
            }
        }
        return result
    }

    private fun comparePacked(a: ByteArray, b: ByteArray): kotlin.Int {
        for (i in a.indices) {
            val c = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (c != 0) return c
        }
        return 0
    }

    fun parentChildren(leaves: List<LeafReaderContext>, query: ParentChildrenBlockJoinQuery, childScores: Map<Int, Double>, parents: Set<Int>): Map<Int, Double> {
        val ctx = leaves.lastOrNull { query.parentDocId >= it.docBase && query.parentDocId < it.docBase + it.reader.maxDoc } ?: return emptyMap()
        if (query.parentDocId == ctx.docBase) return emptyMap()
        val prev = parents.filter { it >= ctx.docBase && it < query.parentDocId }.maxOrNull() ?: (ctx.docBase - 1)
        return childScores.filterKeys { it > prev && it < query.parentDocId }
    }

    /** Parent doc ids per leaf, ascending, from the documents matching the parents filter. */
    private fun parentsByLeaf(leaves: List<LeafReaderContext>, parents: Set<Int>): List<IntArray> = leaves.map { ctx ->
        val end = ctx.docBase + ctx.reader.maxDoc
        parents.filter { it >= ctx.docBase && it < end }.sorted().toIntArray()
    }

    fun toParent(leaves: List<LeafReaderContext>, query: ToParentBlockJoinQuery, childScores: Map<Int, Double>, parents: Set<Int>): Map<Int, Double> {
        val result = HashMap<Int, Double>()
        val byLeaf = parentsByLeaf(leaves, parents)
        for ((i, ctx) in leaves.withIndex()) {
            var start = ctx.docBase
            for (parent in byLeaf[i]) {
                check(parent !in childScores) { "Child query must not match same docs with parent filter. Combine them as must clauses (+) to find a problem doc. docId=$parent" }
                var score = 0.0
                var freq = 0
                for (child in start until parent) {
                    val childScore = childScores[child] ?: continue
                    val s = if (query.scoreMode == JoinScoreMode.None) 0.0 else childScore.toFloat().toDouble()
                    score = when {
                        freq == 0 -> s
                        query.scoreMode == JoinScoreMode.Total || query.scoreMode == JoinScoreMode.Avg -> score + s
                        query.scoreMode == JoinScoreMode.Min -> minOf(score, s)
                        query.scoreMode == JoinScoreMode.Max -> maxOf(score, s)
                        else -> score
                    }
                    freq++
                }
                if (freq > 0) {
                    if (query.scoreMode == JoinScoreMode.Avg) score /= freq
                    result[parent] = score.toFloat().toDouble()
                }
                start = parent + 1
            }
        }
        return result
    }

    fun toChild(leaves: List<LeafReaderContext>, parentScores: Map<Int, Double>, parents: Set<Int>): Map<Int, Double> {
        for (doc in parentScores.keys) {
            check(doc in parents) { "Parent query must not match any docs besides parent filter. Combine them as must (+) and must-not (-) clauses to find a problem doc. docID=$doc" }
        }
        val result = HashMap<Int, Double>()
        val byLeaf = parentsByLeaf(leaves, parents)
        for ((i, ctx) in leaves.withIndex()) {
            val live = ctx.reader.liveDocs
            var start = ctx.docBase
            for (parent in byLeaf[i]) {
                val score = parentScores[parent]
                if (score != null) {
                    for (child in start until parent) {
                        if (live == null || live.get(child - ctx.docBase)) result[child] = score
                    }
                }
                start = parent + 1
            }
        }
        return result
    }

    fun parentsChildren(
        leaves: List<LeafReaderContext>,
        query: ParentsChildrenBlockJoinQuery,
        parentScores: Map<Int, Double>,
        childScores: Map<Int, Double>,
        parents: Set<Int>,
    ): Map<Int, Double> {
        for (doc in parentScores.keys) {
            check(doc in parents) {
                "Parent query must not match any docs besides parent filter. Combine them as must (+) and must-not (-) clauses to find a problem doc. docID=$doc"
            }
        }
        val result = HashMap<Int, Double>()
        val byLeaf = parentsByLeaf(leaves, parents)
        for ((i, ctx) in leaves.withIndex()) {
            var prevParent = ctx.docBase - 1
            for (parent in byLeaf[i]) {
                val pScore = parentScores[parent]
                if (pScore != null && parent > ctx.docBase) {
                    var count = 0
                    for (child in (prevParent + 1) until parent) {
                        if (count >= query.childLimitPerParent) break
                        val cScore = childScores[child] ?: continue
                        result[child] = query.scoreCombiner(pScore.toFloat(), cScore.toFloat()).toDouble()
                        count++
                    }
                }
                prevParent = parent
            }
        }
        return result
    }
}

/**
 * Selects a single aggregated value per parent document from its child block in
 * [NumericDocValues], [SortedNumericDocValues], [SortedDocValues], [SortedSetDocValues], or [Bits],
 * matching Apache Lucene's `org.apache.lucene.search.join.BlockJoinSelector`.
 */
public object BlockJoinSelector {
    /** Aggregation rule selecting either the minimum or maximum child value per parent block. */
    public enum class Type {
        /** Select the minimum value across matching children in the block. */
        MIN,

        /** Select the maximum value across matching children in the block. */
        MAX,
    }

    /**
     * Wraps [docsWithValue] so bit `docID` (which must be set in [parents]) is `true` iff any
     * matching document in [children] belonging to that parent's block has `docsWithValue.get(child) == true`.
     */
    public fun wrap(
        docsWithValue: Bits,
        parents: FixedBitSet,
        children: FixedBitSet,
    ): Bits = object : Bits {
        override val length: Int
            get() = docsWithValue.length

        override fun get(index: Int): Boolean {
            require(parents.get(index)) { "this selector may only be used on parent documents (docID=$index)" }
            if (index == 0) return false
            val firstPotentialChild = parents.prevSetBit(index - 1) + 1
            if (firstPotentialChild == index) return false
            var child = children.nextSetBit(firstPotentialChild, index)
            while (child != DocIdSetIterator.NO_MORE_DOCS) {
                if (docsWithValue.get(child)) return true
                child = children.nextSetBit(child + 1, index)
            }
            return false
        }
    }

    /**
     * Wraps multi-valued [sortedNumerics] so each parent document receives the [selection] (`MIN`
     * or `MAX`) across its [children]'s numeric values. When [childMissingValue] is non-null, any
     * child in the block lacking a value contributes [childMissingValue] to the aggregation.
     */
    public fun wrap(
        sortedNumerics: SortedNumericDocValues,
        selection: Type,
        parents: FixedBitSet,
        children: DocIdSetIterator,
        childMissingValue: Long? = null,
    ): NumericDocValues {
        val flattened = object : NumericDocValues() {
            override fun docID(): Int = sortedNumerics.docID()
            override fun nextDoc(): Int = sortedNumerics.nextDoc()
            override fun advance(target: Int): Int = sortedNumerics.advance(target)
            override fun advanceExact(target: Int): Boolean = sortedNumerics.advanceExact(target)
            override fun cost(): Long = sortedNumerics.cost()
            override fun longValue(): Long {
                val vals = sortedNumerics.longValues()
                return when (selection) {
                    Type.MIN -> vals[0]
                    Type.MAX -> vals[vals.lastIndex]
                }
            }
        }
        return wrap(flattened, selection, parents, children, childMissingValue)
    }

    /**
     * Wraps single-valued [values] over [children] so each parent in [parents] exposes the
     * [selection] (`MIN` or `MAX`) across its children's values.
     */
    public fun wrap(
        values: NumericDocValues,
        selection: Type,
        parents: FixedBitSet,
        children: DocIdSetIterator,
        childMissingValue: Long? = null,
    ): NumericDocValues {
        require(values.docID() == -1) {
            "values iterator was already consumed: values.docID=${values.docID()}"
        }
        return ToParentDocValues.wrap(values, selection, parents, children, childMissingValue)
    }

    /**
     * Wraps multi-valued [sortedSet] so each parent in [parents] receives the [selection] (`MIN`
     * or `MAX`) string value (ordered by unsigned UTF-8 bytes) across its [children]. When
     * [sortMissingLast] is `true`, children lacking a value push missing semantics last; otherwise
     * missing values sort before real strings.
     */
    public fun wrap(
        sortedSet: SortedSetDocValues,
        selection: Type,
        parents: FixedBitSet,
        children: DocIdSetIterator,
        sortMissingLast: Boolean = false,
    ): SortedDocValues {
        val flattened = object : SortedDocValues() {
            override fun docID(): Int = sortedSet.docID()
            override fun nextDoc(): Int = sortedSet.nextDoc()
            override fun advance(target: Int): Int = sortedSet.advance(target)
            override fun advanceExact(target: Int): Boolean = sortedSet.advanceExact(target)
            override fun cost(): Long = sortedSet.cost()

            // Lucene's BlockJoinSelector: the smallest or largest of the document's ordinals.
            override fun ordValue(): Int {
                val n = sortedSet.docValueCount()
                var ord = sortedSet.nextOrd()
                if (selection == Type.MAX) repeat(n - 1) { ord = sortedSet.nextOrd() }
                return ord.toInt()
            }

            override fun lookupOrd(ord: Int): ByteArray = sortedSet.lookupOrd(ord.toLong())

            override fun getValueCount(): Int = sortedSet.getValueCount().toInt()
        }
        return wrap(flattened, selection, parents, children, sortMissingLast)
    }

    /**
     * Wraps single-valued [values] over [children] so each parent in [parents] receives the
     * [selection] (`MIN` or `MAX`) string value across its children.
     */
    public fun wrap(
        values: SortedDocValues,
        selection: Type,
        parents: FixedBitSet,
        children: DocIdSetIterator,
        sortMissingLast: Boolean = false,
    ): SortedDocValues {
        require(values.docID() == -1) {
            "values iterator was already consumed: values.docID=${values.docID()}"
        }
        return ToParentDocValues.wrap(values, selection, parents, children, sortMissingLast)
    }
}

private fun compareUnsignedUtf8(a: String, b: String): Int {
    val ba = a.encodeToByteArray()
    val bb = b.encodeToByteArray()
    val len = minOf(ba.size, bb.size)
    for (i in 0 until len) {
        val ua = ba[i].toUByte().toInt()
        val ub = bb[i].toUByte().toInt()
        if (ua != ub) return ua - ub
    }
    return ba.size - bb.size
}

internal object ToParentDocValues {
    private fun intersectTwo(a: DocIdSetIterator, b: DocIdSetIterator): DocIdSetIterator =
        object : DocIdSetIterator() {
            private var curDoc: Int = -1

            override fun docID(): Int = curDoc

            override fun nextDoc(): Int = advanceToMatch(a.nextDoc())

            override fun advance(target: Int): Int = advanceToMatch(a.advance(target))

            override fun cost(): Long = minOf(a.cost(), b.cost())

            private fun advanceToMatch(initial: Int): Int {
                var doc = initial
                while (doc != NO_MORE_DOCS) {
                    val bDoc = if (b.docID() < doc) b.advance(doc) else b.docID()
                    if (bDoc == NO_MORE_DOCS) {
                        doc = NO_MORE_DOCS
                        break
                    }
                    if (bDoc == doc) break
                    doc = a.advance(bDoc)
                }
                curDoc = doc
                return doc
            }
        }

    private interface Accumulator {
        fun reset()
        fun increment()
        val childrenWithValuesCount: Int
    }

    private class Driver(
        values: DocIdSetIterator,
        private val parents: FixedBitSet,
        children: DocIdSetIterator,
        private val collector: Accumulator,
    ) {
        private val childWithValues: DocIdSetIterator = intersectTwo(children, values)
        var docID: Int = -1
            private set
        var hasChildWithMissingValue: Boolean = false
            private set
        var seen: Boolean = false
            private set

        fun nextDoc(): Int {
            check(docID != DocIdSetIterator.NO_MORE_DOCS) { "Iterator already exhausted" }
            if (childWithValues.docID() <= docID) {
                childWithValues.nextDoc()
            }
            if (childWithValues.docID() == DocIdSetIterator.NO_MORE_DOCS) {
                docID = DocIdSetIterator.NO_MORE_DOCS
                return docID
            }
            require(!parents.get(childWithValues.docID())) {
                "Child document ${childWithValues.docID()} matched both child and parent sets"
            }

            val nextParent = parents.nextSetBit(childWithValues.docID())
            if (nextParent < 0) {
                docID = DocIdSetIterator.NO_MORE_DOCS
                return docID
            }

            collector.reset()
            seen = true
            while (true) {
                val childDoc = childWithValues.nextDoc()
                if (childDoc > nextParent) break
                collector.increment()
            }

            docID = nextParent
            val prevParent = if (docID == 0) -1 else parents.prevSetBit(docID - 1)
            val totalChildren = docID - prevParent - 1
            hasChildWithMissingValue = collector.childrenWithValuesCount < totalChildren
            return docID
        }

        fun advance(target: Int): Int {
            if (target >= parents.length) {
                docID = DocIdSetIterator.NO_MORE_DOCS
                return docID
            }
            if (target == 0) {
                return nextDoc()
            }
            val prevParent = parents.prevSetBit(target - 1)
            if (childWithValues.docID() <= prevParent) {
                childWithValues.advance(prevParent + 1)
            }
            return nextDoc()
        }

        fun advanceExact(targetParentDocID: Int): Boolean {
            require(targetParentDocID >= docID) {
                "target must be after the current document: current=$docID target=$targetParentDocID"
            }
            val previousDocId = docID
            docID = targetParentDocID
            if (targetParentDocID == previousDocId) {
                return seen
            }
            seen = false
            hasChildWithMissingValue = false
            if (!parents.get(targetParentDocID)) {
                return false
            }
            val prevParent = if (docID == 0) -1 else parents.prevSetBit(docID - 1)
            val totalChildren = docID - prevParent - 1
            var childDoc = childWithValues.docID()
            if (childDoc <= prevParent) {
                childDoc = childWithValues.advance(prevParent + 1)
            }
            if (childDoc >= docID) {
                return false
            }

            collector.reset()
            seen = true
            while (true) {
                val next = childWithValues.nextDoc()
                if (next >= docID) break
                collector.increment()
            }
            hasChildWithMissingValue = collector.childrenWithValuesCount < totalChildren
            return true
        }
    }

    fun wrap(
        values: NumericDocValues,
        selection: BlockJoinSelector.Type,
        parents: FixedBitSet,
        children: DocIdSetIterator,
        childMissingValue: Long?,
    ): NumericDocValues = object : NumericDocValues(), Accumulator {
        private var currentValue: Long = 0L
        override var childrenWithValuesCount: Int = 0
            private set
        private val driver = Driver(values, parents, children, this)

        override fun reset() {
            currentValue = values.longValue()
            childrenWithValuesCount = 1
        }

        override fun increment() {
            val v = values.longValue()
            currentValue = when (selection) {
                BlockJoinSelector.Type.MIN -> minOf(currentValue, v)
                BlockJoinSelector.Type.MAX -> maxOf(currentValue, v)
            }
            childrenWithValuesCount++
        }

        override fun docID(): Int = driver.docID
        override fun nextDoc(): Int = driver.nextDoc()
        override fun advance(target: Int): Int = driver.advance(target)
        override fun advanceExact(target: Int): Boolean = driver.advanceExact(target)
        override fun cost(): Long = values.cost()

        override fun longValue(): Long {
            if (childMissingValue != null && driver.hasChildWithMissingValue) {
                return when (selection) {
                    BlockJoinSelector.Type.MIN -> minOf(currentValue, childMissingValue)
                    BlockJoinSelector.Type.MAX -> maxOf(currentValue, childMissingValue)
                }
            }
            return currentValue
        }
    }

    fun wrap(
        values: SortedDocValues,
        selection: BlockJoinSelector.Type,
        parents: FixedBitSet,
        children: DocIdSetIterator,
        sortMissingLast: Boolean,
    ): SortedDocValues = object : SortedDocValues(), Accumulator {
        private var currentOrd: Int = -1
        override var childrenWithValuesCount: Int = 0
            private set
        private val driver = Driver(values, parents, children, this)

        override fun reset() {
            currentOrd = values.ordValue()
            childrenWithValuesCount = 1
        }

        // Ordinals order as their values do, so the smallest or largest ordinal is Lucene's selection.
        override fun increment() {
            val ord = values.ordValue()
            when (selection) {
                BlockJoinSelector.Type.MIN -> if (ord < currentOrd) currentOrd = ord
                BlockJoinSelector.Type.MAX -> if (ord > currentOrd) currentOrd = ord
            }
            childrenWithValuesCount++
        }

        override fun docID(): Int = driver.docID
        override fun nextDoc(): Int = driver.nextDoc()
        override fun advance(target: Int): Int = driver.advance(target)
        override fun advanceExact(target: Int): Boolean = driver.advanceExact(target)
        override fun cost(): Long = values.cost()

        override fun ordValue(): Int = currentOrd

        override fun lookupOrd(ord: Int): ByteArray = values.lookupOrd(ord)

        override fun getValueCount(): Int = values.getValueCount()
    }
}

/**
 * A [FilteredTermsEnum] that seeks cleanly across a sorted set of target [terms] backed by
 * lexicographical UTF-8 byte order, matching Apache Lucene's
 * `org.apache.lucene.search.join.SeekingTermSetTermsEnum`.
 */
public class SeekingTermSetTermsEnum(
    tenum: TermsEnum,
    terms: Collection<String>,
) : FilteredTermsEnum(tenum, startWithSeek = true) {
    private val sortedTerms: List<String> = terms.distinct().sortedWith(::compareUnsignedUtf8)
    private val lastElement: Int = sortedTerms.size - 1
    private val lastTerm: String? = sortedTerms.lastOrNull()
    private var seekTerm: String? = sortedTerms.firstOrNull()
    private var upto: Int = 0

    override fun nextSeekTerm(currentTerm: String?): String? {
        val temp = seekTerm
        seekTerm = null
        return temp
    }

    override fun accept(term: String): AcceptStatus {
        val last = lastTerm ?: return AcceptStatus.END
        if (compareUnsignedUtf8(term, last) > 0) {
            return AcceptStatus.END
        }
        val currentTarget = sortedTerms[upto]
        if (term == currentTarget) {
            return if (upto == lastElement) {
                AcceptStatus.YES
            } else {
                seekTerm = sortedTerms[++upto]
                AcceptStatus.YES_AND_SEEK
            }
        }
        if (upto == lastElement) {
            return AcceptStatus.NO
        }
        var cmp: Int
        do {
            if (upto == lastElement) {
                return AcceptStatus.NO
            }
            seekTerm = sortedTerms[++upto]
            cmp = compareUnsignedUtf8(seekTerm!!, term)
        } while (cmp < 0)
        return if (cmp == 0) {
            if (upto == lastElement) {
                AcceptStatus.YES
            } else {
                seekTerm = sortedTerms[++upto]
                AcceptStatus.YES_AND_SEEK
            }
        } else {
            AcceptStatus.NO_AND_SEEK
        }
    }
}

/**
 * Returns a [FieldComparator] sorting parent documents by their children's values in `field` for
 * [numHits] queue slots (ignoring [pruning] as Lucene's `ToParentBlockJoinSortField.getComparator` does).
 */
public fun ToParentBlockJoinSortField.getComparator(
    numHits: Int,
    @Suppress("UNUSED_PARAMETER") pruning: Pruning = Pruning.NONE,
): FieldComparator<*> {
    require(numHits > 0) { "numHits must be > 0, got $numHits" }
    val parentProducer = QueryBitSetProducer(parentsFilter)
    val childProducer = QueryBitSetProducer(childFilter)
    val maxSel = reverseChildren
    return when (type) {
        BlockJoinSortType.String -> object : SimpleFieldComparator<String?>() {
            private val values = arrayOfNulls<Any?>(numHits)
            private var bottomSlot = 0
            private var topValue: Any? = null
            private var leafKeys: Map<Int, Any> = emptyMap()

            private fun keyForDoc(doc: Int): Any? = leafKeys[doc]

            private fun compareKeys(a: Any?, b: Any?): Int {
                if (a === b) return 0
                if (a === BlockJoinLastSentinel) return 1
                if (b === BlockJoinLastSentinel) return -1
                if (a == null) return if (missingLast) 1 else -1
                if (b == null) return if (missingLast) -1 else 1
                return compareUnsignedUtf8(a as String, b as String)
            }

            override fun compareValues(first: String?, second: String?): Int = compareKeys(first, second)

            override fun compare(slot1: Int, slot2: Int): Int = compareKeys(values[slot1], values[slot2])

            override fun setTopValue(value: String?) {
                topValue = value
            }

            override fun value(slot: Int): String? {
                val raw = values[slot]
                return if (raw === BlockJoinLastSentinel) null else raw as String?
            }

            override fun doSetNextReader(context: LeafReaderContext) {
                leafKeys = extractLeafBlockJoinStringKeys(
                    context = context,
                    field = field,
                    parentProducer = parentProducer,
                    childProducer = childProducer,
                    maxSel = maxSel,
                    childMissingLast = childMissingLast,
                )
            }

            override fun setBottom(slot: Int) {
                bottomSlot = slot
            }

            override fun compareBottom(doc: Int): Int = compareKeys(values[bottomSlot], keyForDoc(doc))

            override fun compareTop(doc: Int): Int = compareKeys(topValue, keyForDoc(doc))

            override fun copy(slot: Int, doc: Int) {
                values[slot] = keyForDoc(doc)
            }
        }

        BlockJoinSortType.Long -> numericBlockJoinComparator<Long>(
            numHits = numHits,
            missingDefault = parentMissingValue?.toLong() ?: 0L,
            extractLeaf = { ctx ->
                extractLeafBlockJoinNumericKeys(ctx, field, parentProducer, childProducer, maxSel, childMissingValue, type)
                    .mapValues { (_, v) -> v as Long }
            },
            compareTyped = { a, b -> a.compareTo(b) },
        )

        BlockJoinSortType.Int -> numericBlockJoinComparator<Int>(
            numHits = numHits,
            missingDefault = parentMissingValue?.toInt() ?: 0,
            extractLeaf = { ctx ->
                extractLeafBlockJoinNumericKeys(ctx, field, parentProducer, childProducer, maxSel, childMissingValue, type)
                    .mapValues { (_, v) -> (v as Long).toInt() }
            },
            compareTyped = { a, b -> a.compareTo(b) },
        )

        BlockJoinSortType.Double -> numericBlockJoinComparator<Double>(
            numHits = numHits,
            missingDefault = parentMissingValue ?: 0.0,
            extractLeaf = { ctx ->
                extractLeafBlockJoinNumericKeys(ctx, field, parentProducer, childProducer, maxSel, childMissingValue, type)
                    .mapValues { (_, v) -> v as Double }
            },
            compareTyped = { a, b -> a.compareTo(b) },
        )

        BlockJoinSortType.Float -> numericBlockJoinComparator<Float>(
            numHits = numHits,
            missingDefault = parentMissingValue?.toFloat() ?: 0f,
            extractLeaf = { ctx ->
                extractLeafBlockJoinNumericKeys(ctx, field, parentProducer, childProducer, maxSel, childMissingValue, type)
                    .mapValues { (_, v) -> (v as Double).toFloat() }
            },
            compareTyped = { a, b -> a.compareTo(b) },
        )
    }
}

private inline fun <T> numericBlockJoinComparator(
    numHits: Int,
    missingDefault: T,
    crossinline extractLeaf: (LeafReaderContext) -> Map<Int, T>,
    crossinline compareTyped: (T, T) -> Int,
): FieldComparator<T> = object : SimpleFieldComparator<T>() {
    private val values = MutableList(numHits) { missingDefault }
    private var bottomSlot = 0
    private var topValue: T = missingDefault
    private var leafKeys: Map<Int, T> = emptyMap()

    override fun compare(slot1: Int, slot2: Int): Int = compareTyped(values[slot1], values[slot2])

    override fun setTopValue(value: T) {
        topValue = value
    }

    override fun value(slot: Int): T = values[slot]

    override fun doSetNextReader(context: LeafReaderContext) {
        leafKeys = extractLeaf(context)
    }

    override fun setBottom(slot: Int) {
        bottomSlot = slot
    }

    override fun compareBottom(doc: Int): Int = compareTyped(values[bottomSlot], leafKeys[doc] ?: missingDefault)

    override fun compareTop(doc: Int): Int = compareTyped(topValue, leafKeys[doc] ?: missingDefault)

    override fun copy(slot: Int, doc: Int) {
        values[slot] = leafKeys[doc] ?: missingDefault
    }
}

private fun extractLeafBlockJoinStringKeys(
    context: LeafReaderContext,
    field: String,
    parentProducer: BitSetProducer,
    childProducer: BitSetProducer,
    maxSel: Boolean,
    childMissingLast: Boolean,
): Map<Int, Any> {
    val parents = parentProducer.getBitSet(context) ?: return emptyMap()
    val children = childProducer.getBitSet(context) ?: return emptyMap()
    val multi = context.reader.sortedSetDocValues(field)
    val single = if (multi == null) context.reader.sortedDocValues(field) else null
    if (multi == null && single == null) return emptyMap()
    val out = HashMap<Int, Any>()
    var prev = -1
    var p = parents.nextSetBit(0)
    while (p != DocIdSetIterator.NO_MORE_DOCS) {
        val totalChildren = p - prev - 1
        var withValues = 0
        var best: String? = null
        var c = if (prev + 1 < p) children.nextSetBit(prev + 1, p) else DocIdSetIterator.NO_MORE_DOCS
        while (c != DocIdSetIterator.NO_MORE_DOCS) {
            val vals = when {
                multi != null -> if (multi.advanceExact(c)) multi.stringValues() else null
                single != null -> if (single.advanceExact(c)) listOf(single.stringValue()) else null
                else -> null
            }
            if (!vals.isNullOrEmpty()) {
                withValues++
                val v = if (maxSel) vals.last() else vals.first()
                best = if (best == null) {
                    v
                } else {
                    val cmp = compareUnsignedUtf8(v, best)
                    if ((maxSel && cmp > 0) || (!maxSel && cmp < 0)) v else best
                }
            }
            c = if (c + 1 < p) children.nextSetBit(c + 1, p) else DocIdSetIterator.NO_MORE_DOCS
        }
        if (best != null) {
            if (withValues < totalChildren) {
                if (childMissingLast && maxSel) {
                    out[p] = BlockJoinLastSentinel
                } else if (childMissingLast || maxSel) {
                    out[p] = best
                }
            } else {
                out[p] = best
            }
        }
        prev = p
        p = if (p + 1 < parents.length) parents.nextSetBit(p + 1) else DocIdSetIterator.NO_MORE_DOCS
    }
    return out
}

private fun extractLeafBlockJoinNumericKeys(
    context: LeafReaderContext,
    field: String,
    parentProducer: BitSetProducer,
    childProducer: BitSetProducer,
    maxSel: Boolean,
    childMissingValue: Double?,
    type: BlockJoinSortType,
): Map<Int, Any> {
    val parents = parentProducer.getBitSet(context) ?: return emptyMap()
    val children = childProducer.getBitSet(context) ?: return emptyMap()
    val multi = context.reader.sortedNumericDocValues(field)
    val single = if (multi == null) context.reader.numericDocValues(field) else null
    if (multi == null && single == null) return emptyMap()
    val cmEncoded = childMissingValue?.let { cm ->
        when (type) {
            BlockJoinSortType.Double -> cm.toRawBits().let { it xor ((it shr 63) and 0x7fffffffffffffffL) }
            BlockJoinSortType.Float -> cm.toFloat().toRawBits().let { (it xor ((it shr 31) and 0x7fffffff)).toLong() }
            else -> cm.toLong()
        }
    }
    val out = HashMap<Int, Any>()
    var prev = -1
    var p = parents.nextSetBit(0)
    while (p != DocIdSetIterator.NO_MORE_DOCS) {
        val totalChildren = p - prev - 1
        var withValues = 0
        var best: Long? = null
        var c = if (prev + 1 < p) children.nextSetBit(prev + 1, p) else DocIdSetIterator.NO_MORE_DOCS
        while (c != DocIdSetIterator.NO_MORE_DOCS) {
            val vals = when {
                multi != null -> if (multi.advanceExact(c)) multi.longValues() else null
                single != null -> if (single.advanceExact(c)) longArrayOf(single.longValue()) else null
                else -> null
            }
            if (vals != null && vals.isNotEmpty()) {
                withValues++
                val v = if (maxSel) vals.last() else vals.first()
                best = if (best == null) v else if (maxSel) maxOf(best, v) else minOf(best, v)
            }
            c = if (c + 1 < p) children.nextSetBit(c + 1, p) else DocIdSetIterator.NO_MORE_DOCS
        }
        if (best != null) {
            if (cmEncoded != null && withValues < totalChildren) {
                best = if (maxSel) maxOf(best, cmEncoded) else minOf(best, cmEncoded)
            }
            out[p] = when (type) {
                BlockJoinSortType.Long -> best
                BlockJoinSortType.Int -> best.toInt().toLong()
                BlockJoinSortType.Double -> Double.fromBits(best xor ((best shr 63) and 0x7fffffffffffffffL))
                BlockJoinSortType.Float -> best.toInt().let { Float.fromBits(it xor ((it shr 31) and 0x7fffffff)) }.toDouble()
                BlockJoinSortType.String -> error("unreachable")
            }
        }
        prev = p
        p = if (p + 1 < parents.length) parents.nextSetBit(p + 1) else DocIdSetIterator.NO_MORE_DOCS
    }
    return out
}
