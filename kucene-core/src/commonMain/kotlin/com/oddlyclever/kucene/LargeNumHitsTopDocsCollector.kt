package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.LeafReaderContext

/**
 * Collector optimized for requests with a large [requestedHitCount], matching Apache Lucene's
 * sandbox `LargeNumHitsTopDocsCollector`.
 *
 * Hits are appended to an in-memory list until [requestedHitCount] documents have been seen,
 * avoiding priority-queue overhead when total matches fit within the budget. Once more than
 * [requestedHitCount] hits arrive, the buffered hits are promoted to a bounded min-heap so only
 * competitive documents are retained.
 *
 * Calling [topDocs] is non-destructive and may be invoked multiple times.
 */
public class LargeNumHitsTopDocsCollector(
    /** Maximum number of top-scoring hits retained by this collector (must be greater than `0`). */
    public val requestedHitCount: Int,
) : SimpleCollector() {
    init {
        require(requestedHitCount > 0) { "requestedHitCount must be > 0, got $requestedHitCount" }
    }

    private var docBase: Int = 0
    private var scorer: Scorable? = null

    override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE

    override fun doSetNextReader(context: LeafReaderContext) {
        docBase = context.docBase
    }

    override fun setScorer(scorer: Scorable) {
        this.scorer = scorer
    }

    override fun collect(doc: Int) {
        collect(docBase + doc, (scorer?.score() ?: 0f).toDouble())
    }

    private var hits: MutableList<ScoreDoc>? = ArrayList(minOf(requestedHitCount, INITIAL_LIST_CAPACITY))
    private var pq: ScoreDocMinHeap? = null
    private var pqTop: ScoreDoc? = null

    /** Total number of hits passed to [collect] so far. */
    public var totalHits: Int = 0
        private set

    internal val usingPriorityQueue: Boolean
        get() = pq != null

    /**
     * Records a hit for [docId] with [score].
     */
    public fun collect(docId: Int, score: Double) {
        if (totalHits < requestedHitCount) {
            hits!!.add(ScoreDoc(docId, score.toFloat()))
            totalHits++
            return
        }
        val queue = pq ?: ScoreDocMinHeap(requestedHitCount).also { newPq ->
            for (sd in hits!!) newPq.add(sd)
            pq = newPq
            pqTop = newPq.top()
            hits = null
        }
        val top = pqTop!!
        if (score.toFloat() > top.score || (score.toFloat() == top.score && docId < top.docId)) {
            queue.replaceTop(ScoreDoc(docId, score.toFloat()))
            pqTop = queue.top()
        }
        totalHits++
    }

    /**
     * Evaluates [query] against [searcher], collects all matching documents in ascending `docId`
     * order, and returns the resulting [TopDocs].
     */
    public fun collectAll(searcher: IndexSearcher, query: Query): TopDocs {
        val scores = searcher.matchingScores(query)
        for ((docId, score) in scores.entries.sortedBy { it.key }) {
            collect(docId, score)
        }
        return topDocs()
    }

    /** Returns up to [requestedHitCount] highest-scoring hits collected so far. */
    public fun topDocs(): TopDocs = topDocs(minOf(totalHits, requestedHitCount))

    /**
     * Returns up to [howMany] highest-scoring hits collected so far, ordered by descending score
     * and ascending `docId`. Throws [IllegalArgumentException] when [howMany] is negative.
     */
    public fun topDocs(howMany: Int): TopDocs {
        require(howMany >= 0) {
            "Number of hits requested must not be negative but value was $howMany"
        }
        if (howMany == 0) {
            return TopDocs(
                totalHits = 0,
                scoreDocs = emptyList(),
                totalHitsRelation = TotalHitsRelation.EqualTo,
            )
        }
        val limit = minOf(howMany, totalHits)
        val collected = pq?.snapshot() ?: hits.orEmpty()
        val sorted = collected.sortedWith(
            compareByDescending<ScoreDoc> { it.score }.thenBy { it.docId },
        )
        return TopDocs(
            totalHits = totalHits,
            scoreDocs = sorted.take(limit),
            totalHitsRelation = TotalHitsRelation.EqualTo,
        )
    }

    private class ScoreDocMinHeap(maxSize: Int) {
        private val heap = arrayOfNulls<ScoreDoc>(maxSize + 1)
        private var size = 0

        fun top(): ScoreDoc = heap[1]!!

        fun add(element: ScoreDoc) {
            size++
            heap[size] = element
            upHeap(size)
        }

        fun replaceTop(element: ScoreDoc) {
            heap[1] = element
            downHeap(1)
        }

        fun snapshot(): List<ScoreDoc> {
            val out = ArrayList<ScoreDoc>(size)
            for (i in 1..size) out.add(heap[i]!!)
            return out
        }

        private fun lessThan(a: ScoreDoc, b: ScoreDoc): Boolean =
            if (a.score == b.score) a.docId > b.docId else a.score < b.score

        private fun upHeap(origPos: Int) {
            var i = origPos
            val node = heap[i]!!
            var j = i ushr 1
            while (j > 0 && lessThan(node, heap[j]!!)) {
                heap[i] = heap[j]
                i = j
                j = j ushr 1
            }
            heap[i] = node
        }

        private fun downHeap(start: Int) {
            var i = start
            val node = heap[i] ?: return
            var j = i shl 1
            var k = j + 1
            if (k <= size && lessThan(heap[k]!!, heap[j]!!)) j = k
            while (j <= size && lessThan(heap[j]!!, node)) {
                heap[i] = heap[j]
                i = j
                j = i shl 1
                k = j + 1
                if (k <= size && lessThan(heap[k]!!, heap[j]!!)) j = k
            }
            heap[i] = node
        }
    }

    private companion object {
        private const val INITIAL_LIST_CAPACITY = 256
    }
}

/**
 * [CollectorManager] creating [LargeNumHitsTopDocsCollector] instances and merging their results,
 * matching Apache Lucene's sandbox `LargeNumHitsTopDocsCollectorManager`.
 */
public class LargeNumHitsTopDocsCollectorManager(
    /** Maximum number of top-scoring hits retained per search. */
    public val requestedHitCount: Int,
) : CollectorManager<LargeNumHitsTopDocsCollector, TopDocs> {
    init {
        require(requestedHitCount > 0) { "requestedHitCount must be > 0, got $requestedHitCount" }
    }

    override fun newCollector(): LargeNumHitsTopDocsCollector =
        LargeNumHitsTopDocsCollector(requestedHitCount)

    override fun reduce(collectors: Collection<LargeNumHitsTopDocsCollector>): TopDocs =
        TopDocs.merge(requestedHitCount, collectors.map { it.topDocs() })
}
