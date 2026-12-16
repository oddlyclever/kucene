package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.KnnCollector
import com.oddlyclever.kucene.KnnSearchStrategy
import com.oddlyclever.kucene.TopKnnCollector
import com.oddlyclever.kucene.store.index.BitSet
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.SparseFixedBitSet
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Connectivity and component inspection utilities for [HnswGraph], matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.HnswUtil`.
 */
public object HnswUtil {
    /** A connected subgraph starting at [start] with [size] vertices. */
    public data class Component(
        public val start: Int,
        public val size: Int,
    )

    /** Returns `true` if every level of [graph] is reachable in a single connected component. */
    public fun isRooted(graph: HnswGraph): Boolean {
        for (level in 0 until graph.numLevels()) {
            if (components(graph, level).size > 1) return false
        }
        return true
    }

    /** Alias for [isRooted], matching Lucene 10.6's `HnswUtil.graphIsRooted`. */
    public fun graphIsRooted(graph: HnswGraph): Boolean = isRooted(graph)

    /** Returns the vertex counts of each connected component on [level]. */
    public fun componentSizes(graph: HnswGraph, level: Int = 0): List<Int> =
        components(graph, level).map { it.size }

    /**
     * Computes connected components on [level] starting from upper-level entry points (or
     * `entryNode()` on the top level), optionally recording non-full nodes in [notFullyConnected].
     */
    public fun components(
        graph: HnswGraph,
        level: Int,
        notFullyConnected: FixedBitSet? = null,
        maxConn: Int = 0,
    ): List<Component> {
        if (graph.size() == 0) return emptyList()
        require(level < graph.numLevels()) {
            "Level $level too large for graph with ${graph.numLevels()} levels"
        }
        val graphSize = graph.size()
        val connectedNodes = FixedBitSet(graphSize)
        val components = ArrayList<Component>()
        var total = 0
        val entryPoints: HnswGraph.NodesIterator = if (level == graph.numLevels() - 1) {
            HnswGraph.ArrayNodesIterator(intArrayOf(graph.entryNode()))
        } else {
            graph.getNodesOnLevel(level + 1)
        }
        while (entryPoints.hasNext()) {
            val ep = entryPoints.nextInt()
            if (ep in 0 until graphSize) {
                val component = markRooted(graph, level, connectedNodes, notFullyConnected, maxConn, ep)
                total += component.size
            }
        }
        val firstStart = if (notFullyConnected != null) {
            notFullyConnected.nextSetBit(0)
        } else {
            connectedNodes.nextSetBit(0)
        }
        if (total > 0) {
            components += Component(start = maxOf(0, firstStart), size = total)
        }
        if (level == 0) {
            var nextClear = nextClearBit(connectedNodes, 0, graphSize)
            while (nextClear < graphSize) {
                val component = markRooted(graph, level, connectedNodes, notFullyConnected, maxConn, nextClear)
                components += component
                total += component.size
                nextClear = nextClearBit(connectedNodes, component.start + 1, graphSize)
            }
        } else {
            val nodes = graph.getNodesOnLevel(level)
            while (nodes.hasNext()) {
                val nextClear = nodes.nextInt()
                if (connectedNodes.get(nextClear)) continue
                val component = markRooted(graph, level, connectedNodes, notFullyConnected, maxConn, nextClear)
                components += component
                total += component.size
            }
        }
        return components
    }

    private fun nextClearBit(bits: FixedBitSet, fromIndex: Int, limit: Int): Int {
        var i = fromIndex
        while (i < limit && bits.get(i)) i++
        return i
    }

    private fun markRooted(
        graph: HnswGraph,
        level: Int,
        connectedNodes: FixedBitSet,
        notFullyConnected: FixedBitSet?,
        maxConn: Int,
        entryPoint: Int,
    ): Component {
        if (connectedNodes.getAndSet(entryPoint)) {
            return Component(entryPoint, 0)
        }
        val stack = ArrayDeque<Int>()
        stack.addLast(entryPoint)
        var size = 1
        while (stack.isNotEmpty()) {
            val node = stack.removeLast()
            graph.seek(level, node)
            val count = graph.neighborCount()
            if (notFullyConnected != null && count < maxConn) {
                notFullyConnected.set(node)
            }
            while (true) {
                val friend = graph.nextNeighbor()
                if (friend == DocIdSetIterator.NO_MORE_DOCS) break
                if (!connectedNodes.getAndSet(friend)) {
                    size++
                    stack.addLast(friend)
                }
            }
        }
        return Component(entryPoint, size)
    }
}

/**
 * Base class for HNSW graph searchers, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.AbstractHnswGraphSearcher`.
 */
public abstract class AbstractHnswGraphSearcher {
    internal abstract fun searchLevel(
        results: KnnCollector,
        scorer: RandomVectorScorer,
        level: Int,
        eps: IntArray,
        graph: HnswGraph,
        acceptOrds: Bits?,
    )

    internal abstract fun findBestEntryPoint(
        scorer: RandomVectorScorer,
        graph: HnswGraph,
        collector: KnnCollector,
    ): IntArray

    /**
     * Searches [graph] for the nearest neighbors according to [scorer], collecting accepted results
     * in [results].
     */
    public open fun search(
        results: KnnCollector,
        scorer: RandomVectorScorer,
        graph: HnswGraph,
        acceptOrds: Bits?,
    ) {
        if (graph.size() == 0 || graph.numLevels() == 0) return
        val eps = findBestEntryPoint(scorer, graph, results)
        if (eps.isEmpty() || eps[0] == UNK_EP) return
        searchLevel(results, scorer, 0, eps, graph, acceptOrds)
    }

    protected companion object {
        internal const val UNK_EP: Int = -1

        /** Evaluates initial entry points and seeds [candidates] and [results]. */
        public fun scoreEntryPoints(
            results: KnnCollector,
            scorer: RandomVectorScorer,
            visited: BitSet,
            eps: IntArray,
            acceptOrds: Bits?,
            candidates: NeighborQueue,
            scores: FloatArray,
        ) {
            if (eps.isEmpty()) return
            scorer.bulkScore(eps, scores, eps.size)
            results.incVisitedCount(eps.size)
            for (i in eps.indices) {
                val ep = eps[i]
                val s = scores[i]
                visited.set(ep)
                candidates.add(ep, s)
                if (acceptOrds == null || acceptOrds.get(ep)) {
                    results.collect(ep, s)
                }
            }
        }
    }
}

/**
 * Multi-level HNSW graph searcher matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.HnswGraphSearcher`.
 */
public open class HnswGraphSearcher(
    protected val candidates: NeighborQueue,
    protected var visited: BitSet,
) : AbstractHnswGraphSearcher() {
    protected var bulkNodes: IntArray? = null
    protected var bulkScores: FloatArray? = null

    internal override fun findBestEntryPoint(
        scorer: RandomVectorScorer,
        graph: HnswGraph,
        collector: KnnCollector,
    ): IntArray {
        var currentEp = graph.entryNode()
        if (currentEp == UNK_EP || graph.numLevels() == 1) {
            return intArrayOf(currentEp)
        }
        val size = getGraphSize(graph)
        prepareScratchState(size, maxOf(1, graph.maxConn()) * 2)
        var currentScore = scorer.score(currentEp)
        collector.incVisitedCount(1)
        for (level in graph.numLevels() - 1 downTo 1) {
            var foundBetter = true
            visited.set(currentEp)
            while (foundBetter) {
                foundBetter = false
                graphSeek(graph, level, currentEp)
                var numNodes = 0
                while (true) {
                    val friendOrd = graphNextNeighbor(graph)
                    if (friendOrd == DocIdSetIterator.NO_MORE_DOCS) break
                    if (visited.getAndSet(friendOrd)) continue
                    if (collector.earlyTerminated()) {
                        return intArrayOf(UNK_EP)
                    }
                    ensureBulkCapacity(numNodes + 1)
                    bulkNodes!![numNodes++] = friendOrd
                }
                if (numNodes > 0) {
                    val maxScore = scorer.bulkScore(bulkNodes!!, bulkScores!!, numNodes)
                    collector.incVisitedCount(numNodes)
                    if (maxScore > currentScore) {
                        for (i in 0 until numNodes) {
                            val s = bulkScores!![i]
                            if (s > currentScore) {
                                currentScore = s
                                currentEp = bulkNodes!![i]
                                foundBetter = true
                            }
                        }
                    }
                }
            }
        }
        return if (collector.earlyTerminated()) intArrayOf(UNK_EP) else intArrayOf(currentEp)
    }

    internal override fun searchLevel(
        results: KnnCollector,
        scorer: RandomVectorScorer,
        level: Int,
        eps: IntArray,
        graph: HnswGraph,
        acceptOrds: Bits?,
    ) {
        val size = getGraphSize(graph)
        prepareScratchState(size, maxOf(1, graph.maxConn()) * 2)
        if (bulkScores == null || bulkScores!!.size < eps.size) {
            bulkScores = FloatArray(eps.size)
        }
        if (results.earlyTerminated()) return
        scoreEntryPoints(results, scorer, visited, eps, acceptOrds, candidates, bulkScores!!)
        if (results.earlyTerminated()) return

        var minAcceptedSimilarity = floatNextUp(results.minCompetitiveSimilarity())
        var shouldExploreMinSim = true
        while (candidates.size() > 0 && !results.earlyTerminated()) {
            val topCandidateSimilarity = candidates.topScore()
            if (topCandidateSimilarity < minAcceptedSimilarity) {
                if (shouldExploreMinSim && floatNextUp(topCandidateSimilarity) == minAcceptedSimilarity) {
                    shouldExploreMinSim = false
                } else {
                    break
                }
            }

            val topCandidateNode = candidates.pop()
            graphSeek(graph, level, topCandidateNode)
            var numNodes = 0
            while (true) {
                val friendOrd = graphNextNeighbor(graph)
                if (friendOrd == DocIdSetIterator.NO_MORE_DOCS) break
                if (visited.getAndSet(friendOrd)) continue
                if (results.earlyTerminated()) break
                ensureBulkCapacity(numNodes + 1)
                bulkNodes!![numNodes++] = friendOrd
            }

            val remainingBudget = (results.visitLimit() - results.visitedCount()).coerceAtLeast(0L)
            numNodes = minOf(numNodes.toLong(), remainingBudget).toInt()
            if (numNodes > 0) {
                results.incVisitedCount(numNodes)
                if (scorer.bulkScore(bulkNodes!!, bulkScores!!, numNodes) > results.minCompetitiveSimilarity()) {
                    for (i in 0 until numNodes) {
                        val node = bulkNodes!![i]
                        val s = bulkScores!![i]
                        if (s >= minAcceptedSimilarity) {
                            candidates.add(node, s)
                            if (acceptOrds == null || acceptOrds.get(node)) {
                                if (results.collect(node, s)) {
                                    val oldMin = minAcceptedSimilarity
                                    minAcceptedSimilarity = floatNextUp(results.minCompetitiveSimilarity())
                                    if (minAcceptedSimilarity > oldMin) {
                                        shouldExploreMinSim = true
                                    }
                                }
                            }
                        }
                    }
                }
            }
            results.getSearchStrategy()?.nextVectorsBlock()
        }
    }

    internal open fun graphSeek(graph: HnswGraph, level: Int, targetNode: Int) {
        graph.seek(level, targetNode)
    }

    internal open fun graphNextNeighbor(graph: HnswGraph): Int = graph.nextNeighbor()

    private fun prepareScratchState(capacity: Int, bulkScoreSize: Int) {
        candidates.clear()
        if (visited.length < capacity) {
            visited = FixedBitSet(capacity)
        } else {
            visited.clear()
        }
        ensureBulkCapacity(bulkScoreSize)
    }

    protected fun ensureBulkCapacity(required: Int) {
        if (bulkNodes == null || bulkNodes!!.size < required) {
            bulkNodes = IntArray(required)
            bulkScores = FloatArray(required)
        }
    }

    private class OnHeapHnswGraphSearcher(
        candidates: NeighborQueue,
        visited: BitSet,
    ) : HnswGraphSearcher(candidates, visited) {
        private var cur: NeighborArray? = null
        private var upto: Int = -1

        override fun graphSeek(graph: HnswGraph, level: Int, targetNode: Int) {
            cur = (graph as OnHeapHnswGraph).getNeighbors(level, targetNode)
            upto = -1
        }

        override fun graphNextNeighbor(graph: HnswGraph): Int {
            val neighbors = cur ?: return DocIdSetIterator.NO_MORE_DOCS
            return if (++upto < neighbors.size()) neighbors.nodes()[upto] else DocIdSetIterator.NO_MORE_DOCS
        }
    }

    public companion object {
        /** Estimates expected visited nodes (`floor(ln(graphSize) * k)`). */
        public fun expectedVisitedNodes(k: Int, graphSize: Int): Int =
            if (graphSize <= 1) 0 else (ln(graphSize.toDouble()) * k).toInt()

        /** Selects either a [SparseFixedBitSet] or [FixedBitSet] sized for visiting [graphSize] nodes. */
        public fun createBitSet(k: Int, graphSize: Int): BitSet {
            if (graphSize <= 0) return FixedBitSet(0)
            return if (expectedVisitedNodes(k, graphSize) < (graphSize ushr 7)) {
                SparseFixedBitSet(graphSize)
            } else {
                FixedBitSet(graphSize)
            }
        }

        /** Searches [graph], deriving filtered cardinality automatically when [acceptOrds] is a [BitSet]. */
        public fun search(
            scorer: RandomVectorScorer,
            knnCollector: KnnCollector,
            graph: HnswGraph,
            acceptOrds: Bits?,
        ) {
            val filteredDocCount = if (acceptOrds is BitSet) {
                minOf(acceptOrds.approximateCardinality(), graph.size())
            } else {
                0
            }
            search(scorer, knnCollector, graph, acceptOrds, filteredDocCount)
        }

        /**
         * Searches [graph] using [scorer], automatically selecting [FilteredHnswGraphSearcher] and
         * [SeededHnswGraphSearcher] when appropriate for [knnCollector]'s strategy and [filteredDocCount].
         */
        public fun search(
            scorer: RandomVectorScorer,
            knnCollector: KnnCollector,
            graph: HnswGraph,
            acceptOrds: Bits?,
            filteredDocCount: Int,
        ) {
            if (graph.size() == 0 || graph.numLevels() == 0) return
            require(filteredDocCount in 0..graph.size()) {
                "filteredDocCount ($filteredDocCount) out of range [0, ${graph.size()}]"
            }
            val strategy = knnCollector.getSearchStrategy()
            val hnswStrategy: KnnSearchStrategy.Hnsw = when {
                strategy is KnnSearchStrategy.Hnsw -> strategy
                strategy is KnnSearchStrategy.Seeded && strategy.originalStrategy is KnnSearchStrategy.Hnsw ->
                    strategy.originalStrategy as KnnSearchStrategy.Hnsw
                else -> KnnSearchStrategy.Hnsw.DEFAULT
            }

            val innerSearcher: AbstractHnswGraphSearcher = if (
                acceptOrds != null &&
                graph.maxConn() != HnswGraph.UNKNOWN_MAX_CONN &&
                filteredDocCount > 0 &&
                filteredDocCount < graph.size() &&
                hnswStrategy.useFilteredSearch(filteredDocCount.toFloat() / graph.size())
            ) {
                FilteredHnswGraphSearcher.create(knnCollector.k(), graph, filteredDocCount, acceptOrds)
            } else {
                HnswGraphSearcher(
                    NeighborQueue(knnCollector.k(), maxHeap = true),
                    createBitSet(knnCollector.k(), getGraphSize(graph)),
                )
            }

            val graphSearcher: AbstractHnswGraphSearcher = if (
                strategy is KnnSearchStrategy.Seeded && strategy.numberOfEntryPoints > 0
            ) {
                SeededHnswGraphSearcher.fromEntryPoints(
                    innerSearcher,
                    strategy.numberOfEntryPoints,
                    strategy.entryPoints,
                    graph.size(),
                )
            } else {
                innerSearcher
            }

            graphSearcher.search(knnCollector, scorer, graph, acceptOrds)
        }

        /** Thread-safe search helper over an [OnHeapHnswGraph] using a non-mutating cursor. */
        public fun search(
            scorer: RandomVectorScorer,
            topK: Int,
            graph: OnHeapHnswGraph,
            acceptOrds: Bits?,
            visitedLimit: Int,
        ): KnnCollector {
            val collector = TopKnnCollector(topK, visitedLimit)
            if (graph.size() == 0 || graph.numLevels() == 0) return collector
            val searcher = OnHeapHnswGraphSearcher(
                NeighborQueue(topK, maxHeap = true),
                createBitSet(topK, getGraphSize(graph)),
            )
            searcher.search(collector, scorer, graph, acceptOrds)
            return collector
        }

        internal fun getGraphSize(graph: HnswGraph): Int = graph.maxNodeId() + 1

        internal fun floatNextUp(f: Float): Float {
            if (f.isNaN() || f == Float.POSITIVE_INFINITY) return f
            val v = f + 0.0f
            return Float.fromBits(v.toRawBits() + if (v >= 0.0f) 1 else -1)
        }
    }
}

/**
 * ACORN-1-inspired filtered HNSW searcher expanding 2-hop neighbors around rejected nodes,
 * matching Apache Lucene 10.6's `org.apache.lucene.util.hnsw.FilteredHnswGraphSearcher`.
 */
public class FilteredHnswGraphSearcher private constructor(
    candidates: NeighborQueue,
    visited: BitSet,
    filterSize: Int,
    graph: HnswGraph,
) : HnswGraphSearcher(candidates, visited) {
    private val maxExplorationMultiplier: Int
    private val minToScore: Int

    init {
        val maxConn = graph.maxConn()
        require(maxConn > 0) { "graph must have known max connections" }
        val filterRatio = filterSize.toDouble() / graph.size().toDouble()
        maxExplorationMultiplier = minOf(1.0 / filterRatio, maxConn / 2.0).roundToInt().coerceAtLeast(1)
        minToScore = minOf(maxOf(0.0, 1.0 / filterRatio - (2.0 * maxConn)), maxConn.toDouble())
            .roundToInt()
    }

    internal override fun searchLevel(
        results: KnnCollector,
        scorer: RandomVectorScorer,
        level: Int,
        eps: IntArray,
        graph: HnswGraph,
        acceptOrds: Bits?,
    ) {
        require(level == 0) { "Filtered search only works on the base level" }
        val effectiveAccept = requireNotNull(acceptOrds) { "acceptOrds must not be null" }
        candidates.clear()
        visited.clear()
        if (bulkScores == null || bulkScores!!.size < eps.size) {
            bulkScores = FloatArray(eps.size)
        }
        if (results.earlyTerminated()) return
        scoreEntryPoints(results, scorer, visited, eps, effectiveAccept, candidates, bulkScores!!)
        if (results.earlyTerminated()) return

        val queueCap = maxOf(1, graph.maxConn() * 2 * maxExplorationMultiplier)
        val toScore = IntArrayQueue(queueCap)
        val toExplore = IntArrayQueue(queueCap)

        var minAcceptedSimilarity = floatNextUp(results.minCompetitiveSimilarity())
        while (candidates.size() > 0 && !results.earlyTerminated()) {
            val topCandidateSimilarity = candidates.topScore()
            if (minAcceptedSimilarity > topCandidateSimilarity) {
                break
            }
            val topCandidateNode = candidates.pop()
            graphSeek(graph, level, topCandidateNode)
            val neighborCount = graph.neighborCount()
            toScore.clear()
            toExplore.clear()
            while (true) {
                val friendOrd = graphNextNeighbor(graph)
                if (friendOrd == DocIdSetIterator.NO_MORE_DOCS || toScore.isFull()) break
                if (visited.getAndSet(friendOrd)) continue
                if (effectiveAccept.get(friendOrd)) {
                    toScore.add(friendOrd)
                } else if (!toExplore.isFull()) {
                    toExplore.add(friendOrd)
                }
            }

            if (neighborCount > 0) {
                val filteredAmount = toExplore.count() / neighborCount.toFloat()
                val denom = 1f - filteredAmount
                val ratio = if (denom <= 0f) maxExplorationMultiplier.toFloat() else minOf(maxExplorationMultiplier.toFloat(), 1f / denom)
                val maxToScoreCount = (neighborCount * ratio).toInt()
                val maxAdditionalToExplore = toExplore.capacity() - 1
                var totalExplored = toScore.count() + toExplore.count()
                if (toScore.count() < maxToScoreCount && filteredAmount > EXPANDED_EXPLORATION_LAMBDA) {
                    while (true) {
                        val exploreFriend = toExplore.poll()
                        if (exploreFriend == DocIdSetIterator.NO_MORE_DOCS ||
                            totalExplored >= maxAdditionalToExplore ||
                            toScore.count() >= maxToScoreCount
                        ) {
                            break
                        }
                        graphSeek(graph, level, exploreFriend)
                        while (toScore.count() < maxToScoreCount) {
                            val fof = graphNextNeighbor(graph)
                            if (fof == DocIdSetIterator.NO_MORE_DOCS) break
                            if (visited.getAndSet(fof)) continue
                            totalExplored++
                            if (effectiveAccept.get(fof)) {
                                if (!toScore.isFull()) toScore.add(fof)
                            } else if (totalExplored < maxAdditionalToExplore &&
                                toScore.count() < minToScore &&
                                !toExplore.isFull()
                            ) {
                                toExplore.add(fof)
                            }
                        }
                    }
                }
            }

            val remaining = (results.visitLimit() - results.visitedCount()).coerceAtLeast(0L)
            val numToScore = minOf(toScore.count().toLong(), remaining).toInt()
            if (numToScore > 0) {
                if (bulkScores == null || bulkScores!!.size < numToScore) {
                    bulkScores = FloatArray(numToScore)
                }
                val maxScore = scorer.bulkScore(toScore.nodes, bulkScores!!, numToScore)
                results.incVisitedCount(numToScore)
                if (maxScore > minAcceptedSimilarity) {
                    for (i in 0 until numToScore) {
                        val friendSim = bulkScores!![i]
                        if (friendSim > minAcceptedSimilarity) {
                            val ord = toScore.nodes[i]
                            candidates.add(ord, friendSim)
                            if (results.collect(ord, friendSim)) {
                                minAcceptedSimilarity = floatNextUp(results.minCompetitiveSimilarity())
                            }
                        }
                    }
                }
            }
            results.getSearchStrategy()?.nextVectorsBlock()
        }
    }

    private class IntArrayQueue(capacity: Int) {
        val nodes: IntArray = IntArray(capacity)
        private var upto: Int = 0
        private var size: Int = 0

        fun capacity(): Int = nodes.size
        fun count(): Int = size - upto
        fun isFull(): Boolean = size == nodes.size
        fun add(node: Int) {
            nodes[size++] = node
        }
        fun poll(): Int = if (upto == size) DocIdSetIterator.NO_MORE_DOCS else nodes[upto++]
        fun clear() {
            upto = 0
            size = 0
        }
    }

    public companion object {
        private const val EXPANDED_EXPLORATION_LAMBDA: Float = 0.10f

        /** Creates a [FilteredHnswGraphSearcher] tuned to [filterSize] and [graph]. */
        public fun create(
            k: Int,
            graph: HnswGraph,
            filterSize: Int,
            acceptOrds: Bits,
        ): FilteredHnswGraphSearcher {
            val graphSize = getGraphSize(graph)
            require(filterSize > 0 && filterSize < graphSize) {
                "filterSize must be > 0 and < graph size ($graphSize), got $filterSize"
            }
            val approxRatio = filterSize.toFloat() / graphSize.toFloat()
            val totalOps = ln(maxOf(2, graphSize).toDouble()) * k
            val approxVisited = (totalOps / approxRatio).toInt()
            val bitSet: BitSet = if (approxVisited < (graphSize ushr 7)) {
                SparseFixedBitSet(graphSize)
            } else {
                FixedBitSet(graphSize)
            }
            return FilteredHnswGraphSearcher(
                NeighborQueue(k, maxHeap = true),
                bitSet,
                filterSize,
                graph,
            )
        }
    }
}

/**
 * HNSW searcher starting level-0 beam search from externally provided seed entry points,
 * matching Apache Lucene 10.6's `SeededHnswGraphSearcher`.
 */
public class SeededHnswGraphSearcher(
    private val delegate: AbstractHnswGraphSearcher,
    private val entryPoints: IntArray,
) : AbstractHnswGraphSearcher() {
    internal override fun findBestEntryPoint(
        scorer: RandomVectorScorer,
        graph: HnswGraph,
        collector: KnnCollector,
    ): IntArray =
        if (entryPoints.isEmpty()) delegate.findBestEntryPoint(scorer, graph, collector) else entryPoints

    internal override fun searchLevel(
        results: KnnCollector,
        scorer: RandomVectorScorer,
        level: Int,
        eps: IntArray,
        graph: HnswGraph,
        acceptOrds: Bits?,
    ) {
        delegate.searchLevel(results, scorer, level, eps, graph, acceptOrds)
    }

    public companion object {
        /** Materializes up to [numberOfEntryPoints] valid ordinals `< graphSize` from [entryPoints]. */
        public fun fromEntryPoints(
            delegate: AbstractHnswGraphSearcher,
            numberOfEntryPoints: Int,
            entryPoints: DocIdSetIterator,
            graphSize: Int,
        ): SeededHnswGraphSearcher {
            val list = ArrayList<Int>(numberOfEntryPoints)
            while (list.size < numberOfEntryPoints) {
                val doc = entryPoints.nextDoc()
                if (doc == DocIdSetIterator.NO_MORE_DOCS || doc >= graphSize) break
                list += doc
            }
            return SeededHnswGraphSearcher(delegate, list.toIntArray())
        }
    }
}
