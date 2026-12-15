package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext

/**
 * The temporary [Weight] for Kucene's own query types that have not yet moved onto the execution contract of
 * ADR-0004. It scores the whole index once through the searcher's existing evaluator and serves each segment's
 * matches from that result, so these queries compose with application queries in both directions. It is
 * internal, never used by new code, and is deleted once every built-in query has its own weight.
 */
internal class LegacyQueryWeight(
    query: Query,
    private val searcher: IndexSearcher,
    private val boost: Float,
) : Weight(query) {
    /**
     * Whether [boost] folds into this query's similarity weight, as Lucene's similarity-scored queries fold it,
     * rather than multiplying a finished score.
     */
    internal val folds: Boolean = boost != 1f && (
        query is CombinedFieldQuery
        )

    /** The query the evaluator scores: the query itself, or the query wrapped in its boost. */
    private val scored: Query = if (boost == 1f || folds) query else BoostQuery(query, boost)

    /** Every match in the index, keyed by global doc id, computed on first use. */
    internal val scores: Map<Int, Double> by lazy {
        if (folds) searcher.withFoldedBoost(boost) { searcher.scoreQuery(scored) } else searcher.scoreQuery(scored)
    }

    override fun explain(context: LeafReaderContext, doc: Int): Explanation =
        if (folds) {
            searcher.withFoldedBoost(boost) { searcher.explainLeafDoc(scored, context, doc) }
        } else {
            searcher.explainLeafDoc(scored, context, doc)
        }

    override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
        val start = context.docBase
        val end = start + context.reader.maxDoc
        val local = scores.entries.filter { it.key in start until end }.sortedBy { it.key }
        if (local.isEmpty()) return null
        val docs = IntArray(local.size) { local[it].key - start }
        val values = DoubleArray(local.size) { local[it].value }
        return object : ScorerSupplier() {
            override fun get(leadCost: Long): Scorer = ArrayScorer(docs, values)

            override fun cost(): Long = docs.size.toLong()
        }
    }

    override fun count(context: LeafReaderContext): Int {
        val start = context.docBase
        val end = start + context.reader.maxDoc
        return scores.keys.count { it in start until end }
    }

    override fun isCacheable(ctx: LeafReaderContext): Boolean = false
}

/**
 * A [Scorer] over precomputed, ascending segment-local [docs] and their [scores]. Scores are held as doubles so
 * that Kotlin/JS, where `Float` arithmetic stays in double precision, reports them exactly as they were computed
 * rather than rounded by a 32-bit `FloatArray`.
 */
internal class ArrayScorer(
    private val docs: IntArray,
    private val scores: DoubleArray,
) : Scorer() {
    private var index = -1

    private val iterator = object : DocIdSetIterator() {
        override fun docID(): Int = when {
            index < 0 -> -1
            index >= docs.size -> NO_MORE_DOCS
            else -> docs[index]
        }

        override fun nextDoc(): Int {
            if (index < docs.size) index++
            return docID()
        }

        override fun advance(target: Int): Int {
            while (docID() < target) nextDoc()
            return docID()
        }

        override fun cost(): Long = docs.size.toLong()
    }

    override fun docID(): Int = iterator.docID()

    override fun iterator(): DocIdSetIterator = iterator

    override fun score(): Float = scores[index].toFloat()

    override fun getMaxScore(upTo: Int): Float = (scores.maxOrNull() ?: 0.0).toFloat()
}

