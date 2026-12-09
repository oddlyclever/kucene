package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.KnnCollector
import com.oddlyclever.kucene.KnnSearchStrategy
import com.oddlyclever.kucene.TopDocs
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.TernaryLongHeap
import com.oddlyclever.kucene.store.index.BitSet
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import kotlin.math.ln
import kotlin.math.pow

/**
 * Pure-Kotlin SplitMix64 PRNG matching `java.util.SplittableRandom(long)` bit-for-bit across JVM,
 * Native, and JS targets for deterministic HNSW level assignment and graph rebalancing.
 */
internal class SplitMix64Random(private var seed: Long) {
    fun nextLong(): Long {
        seed += GOLDEN_GAMMA
        var z = seed
        z = (z xor (z ushr 30)) * -4658895280553007687L
        z = (z xor (z ushr 27)) * -7723592293110705685L
        return z xor (z ushr 31)
    }

    fun nextDouble(): Double = (nextLong() ushr 11).toDouble() * DOUBLE_UNIT

    companion object {
        private const val GOLDEN_GAMMA: Long = -7046029254386353131L
        private const val DOUBLE_UNIT: Double = 1.0 / (1L shl 53).toDouble()
    }
}

/**
 * Graph cover utilities for merging and updating HNSW graphs, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.UpdateGraphsUtils`.
 */
public object UpdateGraphsUtils {
    /**
     * Selects a small join set of vertex ordinals whose neighborhoods best cover level 0 of [graph]
     * for seeded incremental graph merging.
     */
    public fun computeJoinSet(graph: HnswGraph): Set<Int> {
        val size = graph.size()
        if (size == 0) return emptySet()
        val heap = TernaryLongHeap(size)
        val j = LinkedHashSet<Int>()
        val stale = BooleanArray(size)
        val counts = ShortArray(size)
        var gExit = 0L
        for (v in 0 until size) {
            graph.seek(0, v)
            val degree = graph.neighborCount()
            val k = coverage(degree)
            gExit += k
            val gain = k + degree
            heap.push(encode(gain, v))
        }

        var gTot = 0L
        while (gTot < gExit && heap.size() > 0) {
            val el = heap.pop()
            val gain = decodeValue1(el)
            val v = decodeValue2(el)
            graph.seek(0, v)
            val degree = graph.neighborCount()
            val ns = IntArray(degree)
            var i = 0
            while (true) {
                val u = graph.nextNeighbor()
                if (u == DocIdSetIterator.NO_MORE_DOCS) break
                if (i < ns.size) ns[i++] = u
            }
            val actualNs = if (i == ns.size) ns else ns.copyOf(i)
            val k = coverage(degree)
            if (stale[v]) {
                var newGain = maxOf(0, k - counts[v].toInt())
                for (u in actualNs) {
                    if (counts[u].toInt() < k && !j.contains(u)) {
                        newGain += 1
                    }
                }
                if (newGain > 0) {
                    heap.push(encode(newGain, v))
                    stale[v] = false
                }
            } else {
                j.add(v)
                gTot += gain
                val markNeighboursStale = counts[v].toInt() < k
                for (u in actualNs) {
                    if (markNeighboursStale) {
                        stale[u] = true
                    }
                    if (counts[u].toInt() < (k - 1)) {
                        graph.seek(0, u)
                        while (true) {
                            val uu = graph.nextNeighbor()
                            if (uu == DocIdSetIterator.NO_MORE_DOCS) break
                            stale[uu] = true
                        }
                    }
                    counts[u] = (counts[u] + 1).toShort()
                }
            }
        }
        return j
    }

    private fun coverage(degree: Int): Int {
        val k = if (degree < 9) 2 else (degree + 3) / 4
        return minOf(k, degree)
    }

    private fun encode(value1: Int, value2: Int): Long =
        ((-value1).toLong() shl 32) or (value2.toLong() and 0xFFFF_FFFFL)

    private fun decodeValue1(encoded: Long): Int = -(encoded shr 32).toInt()

    private fun decodeValue2(encoded: Long): Int = encoded.toInt()
}

/**
 * Contract for building an [OnHeapHnswGraph], matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.HnswBuilder`.
 */
public interface HnswBuilder {
    /** Adds all ordinals `0 until maxOrd` to the graph and freezes/returns the completed graph. */
    public fun build(maxOrd: Int): OnHeapHnswGraph

    /** Inserts [node] into the graph. */
    public fun addGraphNode(node: Int)

    /** Inserts [node] into the graph using [eps] as initial entry points on level 0. */
    public fun addGraphNode(node: Int, eps: Set<Int>)

    /** Registers a one-time abort check callback invoked during graph construction. */
    public fun setAbortCheck(abortCheck: () -> Unit)

    /** Attaches an optional diagnostic [InfoStream] for construction/merge logging. */
    public fun setInfoStream(infoStream: InfoStream) {}

    /** Returns the underlying mutable [OnHeapHnswGraph] (not yet frozen). */
    public fun getGraph(): OnHeapHnswGraph

    /** Finalizes and freezes the graph, disallowing subsequent modifications. */
    public fun getCompletedGraph(): OnHeapHnswGraph
}

/**
 * Single-threaded HNSW graph builder with diversity pruning and SplitMix64 hierarchical level
 * assignment, matching Apache Lucene 10.6's `org.apache.lucene.util.hnsw.HnswGraphBuilder`.
 */
public open class HnswGraphBuilder : HnswBuilder {
    /** Maximum connections allowed per upper-layer node (`2 * M` on level 0). */
    protected val M: Int
    private val ml: Double

    private val bulkScoreNodes: IntArray = IntArray(MAX_BULK_SCORE_NODES)
    private val bulkScores: FloatArray = FloatArray(MAX_BULK_SCORE_NODES)
    private val random: SplitMix64Random

    /** Scorer updated to each candidate node ordinal during insertion and diversity pruning. */
    protected val scorer: UpdateableRandomVectorScorer

    /** Graph searcher used while navigating upper and target layers during node insertion. */
    protected val graphSearcher: HnswGraphSearcher

    private val entryCandidates: GraphBuilderKnnCollector

    /** Reusable candidate beam collector for selecting neighbors on levels `<= nodeLevel`. */
    protected val beamCandidates: GraphBuilderKnnCollector
    private val beamCandidates0: GraphBuilderKnnCollector

    /** Target mutable graph populated by this builder. */
    protected val hnsw: OnHeapHnswGraph

    private var abortCheck: (() -> Unit)? = null

    /** Whether [getCompletedGraph] / [finish] has frozen this builder against further writes. */
    protected var frozen: Boolean = false

    /** Diagnostic logging stream attached by [setInfoStream]. */
    protected var diagnosticStream: InfoStream = InfoStream.getDefault()

    protected constructor(
        scorerSupplier: RandomVectorScorerSupplier,
        maxConn: Int,
        beamWidth: Int,
        seed: Long,
        graphSize: Int,
    ) : this(
        scorerSupplier = scorerSupplier,
        beamWidth = beamWidth,
        seed = seed,
        hnsw = OnHeapHnswGraph(if (graphSize < 0) 0 else graphSize, maxConn),
    )

    protected constructor(
        scorerSupplier: RandomVectorScorerSupplier,
        beamWidth: Int,
        seed: Long,
        hnsw: OnHeapHnswGraph,
    ) : this(
        scorerSupplier = scorerSupplier,
        beamWidth = beamWidth,
        seed = seed,
        hnsw = hnsw,
        graphSearcher = HnswGraphSearcher(
            NeighborQueue(beamWidth, maxHeap = true),
            HnswGraphSearcher.createBitSet(beamWidth, HnswGraphSearcher.getGraphSize(hnsw)),
        ),
    )

    protected constructor(
        scorerSupplier: RandomVectorScorerSupplier,
        beamWidth: Int,
        seed: Long,
        hnsw: OnHeapHnswGraph,
        graphSearcher: HnswGraphSearcher,
    ) {
        require(hnsw.maxConn() > 0) { "M (max connections) must be positive" }
        require(beamWidth > 0) { "beamWidth must be positive" }
        this.M = hnsw.maxConn()
        this.scorer = scorerSupplier.scorer()
        this.ml = if (M == 1) 1.0 else 1.0 / ln(M.toDouble())
        this.random = SplitMix64Random(seed)
        this.hnsw = hnsw
        this.graphSearcher = graphSearcher
        this.entryCandidates = GraphBuilderKnnCollector(1)
        this.beamCandidates = GraphBuilderKnnCollector(beamWidth)
        this.beamCandidates0 = GraphBuilderKnnCollector(maxOf(1, minOf(beamWidth / 2, M * 3)))
    }

    override fun build(maxOrd: Int): OnHeapHnswGraph {
        check(!frozen) { "This HnswGraphBuilder is frozen and cannot be updated" }
        addVectors(0, maxOrd)
        return getCompletedGraph()
    }

    override fun setAbortCheck(abortCheck: () -> Unit) {
        check(this.abortCheck == null) { "abort check was already set" }
        this.abortCheck = abortCheck
    }

    override fun setInfoStream(infoStream: InfoStream) {
        this.diagnosticStream = infoStream
    }

    /** Invokes the registered abort check if one has been configured. */
    protected fun maybeAbort() {
        abortCheck?.invoke()
    }

    override fun getCompletedGraph(): OnHeapHnswGraph {
        if (!frozen) {
            finish()
        }
        return getGraph()
    }

    override fun getGraph(): OnHeapHnswGraph = hnsw

    /** Inserts vector ordinals in `[minOrd, maxOrd)` sequentially into the graph. */
    protected fun addVectors(minOrd: Int, maxOrd: Int) {
        check(!frozen) { "This HnswGraphBuilder is frozen and cannot be updated" }
        for (node in minOrd until maxOrd) {
            addGraphNode(node)
        }
    }

    override fun addGraphNode(node: Int) {
        scorer.setScoringOrdinal(node)
        addGraphNodeInternal(node, scorer, null)
    }

    override fun addGraphNode(node: Int, eps: Set<Int>) {
        scorer.setScoringOrdinal(node)
        addGraphNodeInternal(node, scorer, eps)
    }

    private fun addGraphNodeInternal(node: Int, scorer: UpdateableRandomVectorScorer, eps0: Set<Int>?) {
        check(!frozen) { "Graph builder is already frozen" }
        maybeAbort()
        val nodeLevel = getRandomGraphLevel(ml, random)
        for (level in nodeLevel downTo 0) {
            hnsw.addNode(level, node)
        }
        if (hnsw.trySetNewEntryNode(node, nodeLevel)) {
            return
        }

        var lowestUnsetLevel = 0
        while (true) {
            val curMaxLevel = hnsw.numLevels() - 1
            var eps = intArrayOf(hnsw.entryNode())

            var candidates: GraphBuilderKnnCollector = entryCandidates
            for (level in curMaxLevel downTo nodeLevel + 1) {
                candidates.clear()
                graphSearcher.searchLevel(candidates, scorer, level, eps, hnsw, null)
                eps[0] = candidates.popNode()
            }

            candidates = beamCandidates
            val scratchCount = minOf(nodeLevel, curMaxLevel) - lowestUnsetLevel + 1
            val scratchPerLevel = arrayOfNulls<NeighborArray>(scratchCount)
            for (i in scratchCount - 1 downTo 0) {
                val level = i + lowestUnsetLevel
                candidates.clear()
                if (level == 0 && eps0 != null && eps0.isNotEmpty()) {
                    eps = eps0.toIntArray()
                    candidates = beamCandidates0
                }
                graphSearcher.searchLevel(candidates, scorer, level, eps, hnsw, null)
                eps = candidates.popUntilNearestKNodes()
                val scratch = NeighborArray(maxOf(candidates.k(), M + 1), scoresDescOrder = false)
                popToScratch(candidates, scratch)
                scratchPerLevel[i] = scratch
            }

            for (i in 0 until scratchCount) {
                addDiverseNeighbors(i + lowestUnsetLevel, node, scratchPerLevel[i]!!, scorer, isLinkRepair = false)
            }
            lowestUnsetLevel += scratchCount
            if (lowestUnsetLevel == nodeLevel + 1) {
                return
            }
            if (hnsw.tryPromoteNewEntryNode(node, nodeLevel, curMaxLevel)) {
                return
            }
            check(hnsw.numLevels() != curMaxLevel + 1) {
                "Failed to promote node $node at level $nodeLevel when max level $curMaxLevel did not change"
            }
        }
    }

    internal fun addDiverseNeighbors(
        level: Int,
        node: Int,
        candidates: NeighborArray,
        scorer: UpdateableRandomVectorScorer,
        isLinkRepair: Boolean,
    ) {
        val neighbors = hnsw.getNeighbors(level, node)
        val maxConnOnLevel = if (level == 0) M * 2 else M
        val mask = selectAndLinkDiverse(node, neighbors, candidates, maxConnOnLevel, scorer, isLinkRepair)
        for (i in 0 until candidates.size()) {
            if (!mask[i]) continue
            val nbr = candidates.nodes()[i]
            updateNeighbor(
                hnsw.getNeighbors(level, nbr),
                node,
                candidates.getScores(i),
                nbr,
                scorer,
                isLinkRepair,
            )
        }
    }

    private fun updateNeighbor(
        nbrsOfNbr: NeighborArray,
        node: Int,
        score: Float,
        nbr: Int,
        scorer: UpdateableRandomVectorScorer,
        isLinkRepair: Boolean,
    ) {
        if (isLinkRepair) {
            for (j in 0 until nbrsOfNbr.size()) {
                if (nbrsOfNbr.nodes()[j] == node) return
            }
        }
        nbrsOfNbr.addAndEnsureDiversity(node, score, nbr, scorer)
    }

    private fun selectAndLinkDiverse(
        node: Int,
        neighbors: NeighborArray,
        candidates: NeighborArray,
        maxConnOnLevel: Int,
        scorer: UpdateableRandomVectorScorer,
        isLinkRepair: Boolean,
    ): BooleanArray {
        val mask = BooleanArray(candidates.size())
        var i = candidates.size() - 1
        while (neighbors.size() < maxConnOnLevel && i >= 0) {
            val cNode = candidates.nodes()[i]
            if (node == cNode) {
                i--
                continue
            }
            val cScore = candidates.getScores(i)
            scorer.setScoringOrdinal(cNode)
            if (diversityCheck(cScore, neighbors, scorer)) {
                mask[i] = true
                if (isLinkRepair) {
                    if (contains(neighbors, cNode)) {
                        i--
                        continue
                    }
                    neighbors.addOutOfOrder(cNode, cScore)
                } else {
                    neighbors.addInOrder(cNode, cScore)
                }
            }
            i--
        }
        return mask
    }

    private fun diversityCheck(
        score: Float,
        neighbors: NeighborArray,
        scorer: RandomVectorScorer,
    ): Boolean {
        if (neighbors.size() == 0) return true
        val bulkScoreChunk = minOf((neighbors.size() + 1) / 2, bulkScoreNodes.size)
        var scored = 0
        while (scored < neighbors.size()) {
            val chunkSize = minOf(bulkScoreChunk, neighbors.size() - scored)
            neighbors.nodes().copyInto(
                destination = bulkScoreNodes,
                destinationOffset = 0,
                startIndex = scored,
                endIndex = scored + chunkSize,
            )
            if (scorer.bulkScore(bulkScoreNodes, bulkScores, chunkSize) >= score) {
                return false
            }
            scored += bulkScoreChunk
        }
        return true
    }

    /** Marks the graph build finished and freezes this builder against further updates. */
    internal fun finish() {
        frozen = true
    }

    internal fun fixDisconnectedNodes(
        disconnectedNodes: IntArray,
        level: Int,
        scorer: UpdateableRandomVectorScorer,
    ) {
        val beamWidth = beamCandidates.k()
        val candidates = GraphBuilderKnnCollector(beamWidth)
        val scratchArray = NeighborArray(maxOf(beamWidth, M + 1), scoresDescOrder = false)

        for (node in disconnectedNodes) {
            maybeAbort()
            scorer.setScoringOrdinal(node)
            val existingNeighbors = hnsw.getNeighbors(level, node)
            val entryPoints = existingNeighbors.nodes().copyOf(existingNeighbors.size())
            if (entryPoints.isNotEmpty()) {
                graphSearcher.searchLevel(candidates, scorer, level, entryPoints, hnsw, null)
                popToScratch(candidates, scratchArray)
                addDiverseNeighbors(level, node, scratchArray, scorer, isLinkRepair = true)
            } else {
                addConnections(node, level, scorer)
            }
            scratchArray.clear()
            candidates.clear()
        }
    }

    internal fun addConnections(
        node: Int,
        targetLevel: Int,
        scorer: UpdateableRandomVectorScorer,
    ) {
        val entry = hnsw.entryNode()
        if (entry == -1) return
        val beamWidth = beamCandidates.k()
        val candidates = GraphBuilderKnnCollector(beamWidth)
        val eps = intArrayOf(entry)
        for (level in hnsw.numLevels() - 1 downTo targetLevel + 1) {
            graphSearcher.searchLevel(candidates, scorer, level, eps, hnsw, null)
            eps[0] = candidates.popNode()
            candidates.clear()
        }
        graphSearcher.searchLevel(candidates, scorer, targetLevel, eps, hnsw, null)
        val scratchArray = NeighborArray(maxOf(beamWidth, M + 1), scoresDescOrder = false)
        popToScratch(candidates, scratchArray)
        addDiverseNeighbors(targetLevel, node, scratchArray, scorer, isLinkRepair = true)
    }

    /**
     * Specialized bounded collector used during HNSW graph construction (does not support
     * [topDocs]), matching Lucene 10.6's `HnswGraphBuilder.GraphBuilderKnnCollector`.
     */
    public class GraphBuilderKnnCollector(
        private val kValue: Int,
    ) : KnnCollector {
        private val queue: NeighborQueue = NeighborQueue(kValue, maxHeap = false)
        private var visited: Long = 0L

        /** Number of candidate entries currently buffered. */
        public fun size(): Int = queue.size()

        /** Pops and returns the lowest-scoring candidate node currently in the buffer. */
        public fun popNode(): Int = queue.pop()

        /** Trims the buffer to at most [k] entries and returns their node IDs. */
        public fun popUntilNearestKNodes(): IntArray {
            while (size() > k()) {
                queue.pop()
            }
            return queue.nodes()
        }

        /** Returns the score at the top (worst end) of the min-heap. */
        public fun minimumScore(): Float = queue.topScore()

        /** Empties all buffered candidates and resets [visitedCount] to `0`. */
        public fun clear() {
            queue.clear()
            visited = 0L
        }

        override fun earlyTerminated(): Boolean = false

        override fun incVisitedCount(count: Int) {
            visited += count
        }

        override fun visitedCount(): Long = visited

        override fun visitLimit(): Long = Long.MAX_VALUE

        override fun k(): Int = kValue

        override fun collect(docId: Int, similarity: Float): Boolean =
            queue.insertWithOverflow(docId, similarity)

        override fun minCompetitiveSimilarity(): Float =
            if (queue.size() >= k()) queue.topScore() else Float.NEGATIVE_INFINITY

        override fun topDocs(): TopDocs {
            throw IllegalArgumentException("GraphBuilderKnnCollector does not support topDocs()")
        }

        override fun getSearchStrategy(): KnnSearchStrategy? = null
    }

    public companion object {
        /** Default maximum upper-layer connections per node (`16`). */
        public const val DEFAULT_MAX_CONN: Int = 16

        /** Default construction search beam width (`100`). */
        public const val DEFAULT_BEAM_WIDTH: Int = 100

        /** Default random seed (`42L`) matching Lucene 10.6's `HnswGraphBuilder.randSeed`. */
        public const val DEFAULT_RAND_SEED: Long = 42L

        /** Diagnostic component identifier matching Lucene 10.6 (`"HNSW"`). */
        public const val HNSW_COMPONENT: String = "HNSW"

        private const val MAX_BULK_SCORE_NODES: Int = 8

        /** Creates a new [HnswGraphBuilder] with [maxConn], [beamWidth], [seed], and optional [graphSize]. */
        public fun create(
            scorerSupplier: RandomVectorScorerSupplier,
            maxConn: Int = DEFAULT_MAX_CONN,
            beamWidth: Int = DEFAULT_BEAM_WIDTH,
            seed: Long = DEFAULT_RAND_SEED,
            graphSize: Int = -1,
        ): HnswGraphBuilder = HnswGraphBuilder(scorerSupplier, maxConn, beamWidth, seed, graphSize)

        internal fun popToScratch(candidates: GraphBuilderKnnCollector, scratch: NeighborArray) {
            scratch.clear()
            val candidateCount = candidates.size()
            for (i in 0 until candidateCount) {
                val sim = candidates.minimumScore()
                scratch.addInOrder(candidates.popNode(), sim)
            }
        }

        private fun contains(array: NeighborArray, node: Int): Boolean {
            for (i in 0 until array.size()) {
                if (array.nodes()[i] == node) return true
            }
            return false
        }

        private fun getRandomGraphLevel(ml: Double, random: SplitMix64Random): Int {
            var randDouble: Double
            do {
                randDouble = random.nextDouble()
            } while (randDouble == 0.0)
            return (-ln(randDouble) * ml).toInt()
        }
    }
}

/**
 * [HnswGraphBuilder] initialized from an existing [HnswGraph] with ordinal remapping, deleted-node
 * pruning, disconnected-node repair, and level rebalancing, matching Apache Lucene 10.6's
 * `org.apache.lucene.util.hnsw.InitializedHnswGraphBuilder`.
 */
public class InitializedHnswGraphBuilder private constructor(
    scorerSupplier: RandomVectorScorerSupplier,
    beamWidth: Int,
    private val seed: Long,
    initializedGraph: OnHeapHnswGraph,
    private val initializedNodes: BitSet?,
) : HnswGraphBuilder(scorerSupplier, beamWidth, seed, initializedGraph) {
    private lateinit var levelToNodes: Array<MutableList<Int>>
    private var hasDeletes: Boolean = false

    private fun initializeFromGraph(initializerGraph: HnswGraph, newOrdMap: IntArray) {
        hasDeletes = false
        val disconnectedNodesByLevel = copyAndPruneGraphStructure(initializerGraph, newOrdMap)
        if (hasDeletes) {
            repairDisconnectedNodes(disconnectedNodesByLevel, initializerGraph.numLevels())
            rebalanceGraph()
        }
    }

    private fun copyAndPruneGraphStructure(
        initializerGraph: HnswGraph,
        newOrdMap: IntArray,
    ): Array<IntArray?> {
        val numLevels = initializerGraph.numLevels()
        levelToNodes = Array(numLevels) { ArrayList() }
        val disconnectedNodesByLevel = arrayOfNulls<IntArray>(numLevels)

        for (level in numLevels - 1 downTo 0) {
            val levelList = levelToNodes[level]
            val disconnected = ArrayList<Int>()
            val it = initializerGraph.getNodesOnLevel(level)
            while (it.hasNext()) {
                maybeAbort()
                val oldOrd = it.nextInt()
                val newOrd = newOrdMap[oldOrd]
                if (newOrd == -1) {
                    hasDeletes = true
                    continue
                }
                hnsw.addNode(level, newOrd)
                levelList.add(newOrd)
                hnsw.trySetNewEntryNode(newOrd, level)

                val newNeighbors = hnsw.getNeighbors(level, newOrd)
                initializerGraph.seek(level, oldOrd)
                var oldNeighborCount = 0
                while (true) {
                    val oldNeighbor = initializerGraph.nextNeighbor()
                    if (oldNeighbor == DocIdSetIterator.NO_MORE_DOCS) break
                    oldNeighborCount++
                    val newNeighbor = newOrdMap[oldNeighbor]
                    if (newNeighbor != -1) {
                        newNeighbors.addOutOfOrder(newNeighbor, Float.NaN)
                    }
                }

                val maxConnOnLevel = newNeighbors.maxSize() - 1
                if (newNeighbors.size() < oldNeighborCount * DISCONNECTED_NODE_FACTOR ||
                    (newNeighbors.size() < oldNeighborCount &&
                        newNeighbors.size() < maxConnOnLevel * CUMULATIVE_DEGREE_FLOOR_FACTOR)
                ) {
                    disconnected.add(newOrd)
                }
            }
            if (disconnected.isNotEmpty()) {
                disconnectedNodesByLevel[level] = disconnected.toIntArray()
            }
        }
        return disconnectedNodesByLevel
    }

    private fun repairDisconnectedNodes(
        disconnectedNodesByLevel: Array<IntArray?>,
        numLevels: Int,
    ) {
        for (level in numLevels - 1 downTo 0) {
            val disconnectedNodes = disconnectedNodesByLevel[level] ?: continue
            fixDisconnectedNodes(disconnectedNodes, level, scorer)
        }
    }

    internal fun rebalanceGraph() {
        val random = SplitMix64Random(seed)
        val size = hnsw.size()
        val invMaxConn = 1.0 / M
        var level = 1
        while (true) {
            val maxNodesAtLevel = (size * invMaxConn.pow(level)).toInt()
            if (maxNodesAtLevel <= 0) break

            var currentNodesAtLevel = 0
            if (level >= levelToNodes.size) {
                levelToNodes = Array(level + 1) { idx ->
                    if (idx < levelToNodes.size) levelToNodes[idx] else ArrayList()
                }
            } else {
                currentNodesAtLevel = levelToNodes[level].size
            }

            if (currentNodesAtLevel < maxNodesAtLevel) {
                val lowerNodes = levelToNodes[level - 1]
                for (node in lowerNodes) {
                    if (currentNodesAtLevel >= maxNodesAtLevel) break
                    if (random.nextDouble() < invMaxConn && !hnsw.nodeExistAtLevel(level, node)) {
                        maybeAbort()
                        scorer.setScoringOrdinal(node)
                        hnsw.addNode(level, node)
                        if (currentNodesAtLevel == 0) {
                            hnsw.tryPromoteNewEntryNode(node, level, hnsw.numLevels() - 1)
                        } else {
                            addConnections(node, level, scorer)
                        }
                        levelToNodes[level].add(node)
                        currentNodesAtLevel++
                    }
                }
            }
            level++
        }
    }

    override fun addGraphNode(node: Int) {
        if (initializedNodes != null && initializedNodes.get(node)) {
            return
        }
        super.addGraphNode(node)
    }

    public companion object {
        private const val DISCONNECTED_NODE_FACTOR: Double = 0.85
        private const val CUMULATIVE_DEGREE_FLOOR_FACTOR: Double = 0.5

        /**
         * Creates an [InitializedHnswGraphBuilder] pre-populated from [initializerGraph] with
         * ordinal remapping [newOrdMap] (`-1` marks deleted nodes).
         */
        public fun fromGraph(
            scorerSupplier: RandomVectorScorerSupplier,
            beamWidth: Int,
            seed: Long,
            initializerGraph: HnswGraph,
            newOrdMap: IntArray,
            initializedNodes: BitSet?,
            totalNumberOfVectors: Int,
            abortCheck: (() -> Unit)? = null,
        ): InitializedHnswGraphBuilder {
            val builder = InitializedHnswGraphBuilder(
                scorerSupplier = scorerSupplier,
                beamWidth = beamWidth,
                seed = seed,
                initializedGraph = OnHeapHnswGraph(
                    numNodes = totalNumberOfVectors,
                    maxConnValue = initializerGraph.maxConn(),
                ),
                initializedNodes = initializedNodes,
            )
            if (abortCheck != null) {
                builder.setAbortCheck(abortCheck)
            }
            builder.initializeFromGraph(initializerGraph, newOrdMap)
            return builder
        }

        /**
         * Convenience helper returning an initialized [OnHeapHnswGraph] with deleted nodes pruned,
         * disconnected nodes repaired, and upper layers rebalanced.
         */
        public fun initGraph(
            initializerGraph: HnswGraph,
            newOrdMap: IntArray,
            totalNumberOfVectors: Int,
            beamWidth: Int,
            scorerSupplier: RandomVectorScorerSupplier,
            abortCheck: (() -> Unit)? = null,
        ): OnHeapHnswGraph =
            fromGraph(
                scorerSupplier = scorerSupplier,
                beamWidth = beamWidth,
                seed = DEFAULT_RAND_SEED,
                initializerGraph = initializerGraph,
                newOrdMap = newOrdMap,
                initializedNodes = null,
                totalNumberOfVectors = totalNumberOfVectors,
                abortCheck = abortCheck,
            ).getGraph()
    }
}
