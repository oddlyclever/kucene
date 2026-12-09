package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.ScoreDoc
import com.oddlyclever.kucene.TopDocs
import kotlin.math.ln
import kotlin.random.Random

/**
 * Nearest-neighbour vector index returning ranked [TopDocs] compatible with `:kucene-core`.
 */
public interface VectorIndex {
    /** Fixed vector dimensionality required for all indexed and query vectors. */
    public val dimensions: Int

    /** Similarity metric used to compare vectors. */
    public val similarity: VectorSimilarity

    /** Number of vectors currently stored in the index. */
    public val size: Int

    /**
     * Adds [vector] associated with [docId] to the index.
     *
     * @throws IllegalArgumentException if [docId] is already in the index, or [vector] has the wrong
     * dimensions, a non-finite value, or zero magnitude under [VectorSimilarity.Cosine].
     */
    public fun add(docId: Int, vector: FloatArray)

    /** Returns up to [topK] nearest neighbours to [query], ordered by descending similarity. */
    public fun search(query: FloatArray, topK: Int = 10): TopDocs
}

/**
 * Pure-Kotlin Hierarchical Navigable Small World (HNSW) approximate nearest-neighbour index.
 *
 * Neighbours are chosen with the HNSW diversity heuristic, as in Apache Lucene: a candidate is linked
 * only if it is closer to the new node than to every neighbour already chosen, which keeps the graph
 * navigable on clustered data. Each layer keeps at most [maxConnections] neighbours per node, and
 * layer 0 twice that. Each docId may be added once. Not thread-safe: synchronise access externally
 * if adding and searching from several threads.
 *
 * @param maxConnections neighbours kept per node on upper layers (`M` in the HNSW paper).
 * @param efConstruction candidate list size while inserting; larger builds a better graph, slower.
 * @param efSearch candidate list size while searching, raised to `topK` when that is larger.
 * @param seed seed for level sampling, so the same inserts always build the same graph.
 */
public class HnswVectorIndex(
    override val dimensions: Int,
    override val similarity: VectorSimilarity = VectorSimilarity.Cosine,
    private val maxConnections: Int = 16,
    private val efConstruction: Int = 100,
    private val efSearch: Int = 50,
    seed: Long = 42L,
) : VectorIndex {
    init {
        require(dimensions > 0) { "dimensions must be positive" }
        require(maxConnections > 1) { "maxConnections must be greater than 1" }
        require(efConstruction >= maxConnections) { "efConstruction must be >= maxConnections" }
        require(efSearch >= 1) { "efSearch must be positive" }
    }

    private class Node(
        val docId: Int,
        val vector: FloatArray,
        val level: Int,
    ) {
        val neighbors: Array<MutableList<Int>> = Array(level + 1) { mutableListOf() }
    }

    private class Candidate(
        val nodeIndex: Int,
        val score: Float,
    )

    private val nodes = mutableListOf<Node>()
    private val docIds = HashSet<Int>()
    private val random = Random(seed)
    private val levelMultiplier = 1.0 / ln(maxConnections.toDouble())
    private var entryNodeIndex: Int = -1
    private var maxLevel: Int = -1

    override val size: Int get() = nodes.size

    override fun add(docId: Int, vector: FloatArray) {
        validateVector(vector)
        require(docId !in docIds) { "docId $docId is already in the index" }
        docIds.add(docId)
        val level = sampleLevel()
        val nodeIndex = nodes.size
        val node = Node(docId = docId, vector = vector.copyOf(), level = level)
        nodes.add(node)

        if (entryNodeIndex == -1) {
            entryNodeIndex = nodeIndex
            maxLevel = level
            return
        }

        var currentEntry = entryNodeIndex
        var currentScore = score(node.vector, nodes[currentEntry].vector)

        // Greedy descent across layers strictly above the new node's level.
        for (layer in maxLevel downTo level + 1) {
            val best = greedySearchLayer(node.vector, currentEntry, currentScore, layer)
            currentEntry = best.nodeIndex
            currentScore = best.score
        }

        for (layer in minOf(level, maxLevel) downTo 0) {
            val maxM = maxConnectionsAt(layer)
            val candidates = searchLayer(node.vector, currentEntry, efConstruction, layer)
            for (selected in selectDiverse(candidates, maxM)) {
                node.neighbors[layer].add(selected)
                val neighborList = nodes[selected].neighbors[layer]
                neighborList.add(nodeIndex)
                if (neighborList.size > maxM) pruneOne(selected, layer)
            }
            currentEntry = candidates[0].nodeIndex
        }

        if (level > maxLevel) {
            entryNodeIndex = nodeIndex
            maxLevel = level
        }
    }

    override fun search(query: FloatArray, topK: Int): TopDocs =
        searchInternal(query, topK, acceptDocs = null)

    /**
     * Returns up to [topK] nearest neighbours to [query] whose `docId` is accepted by
     * [acceptDocs], ordered by descending similarity. Expands graph search across unaccepted nodes
     * so graph connectivity is preserved and falls back to exact scan over unvisited accepted nodes
     * if fewer than [topK] accepted results are reached.
     */
    public fun search(
        query: FloatArray,
        topK: Int = 10,
        acceptDocs: (Int) -> Boolean,
    ): TopDocs = searchInternal(query, topK, acceptDocs)

    private fun searchInternal(
        query: FloatArray,
        topK: Int,
        acceptDocs: ((Int) -> Boolean)?,
    ): TopDocs {
        require(topK >= 0) { "topK must be non-negative" }
        validateVector(query)
        if (nodes.isEmpty() || topK == 0) {
            return TopDocs(totalHits = 0, scoreDocs = emptyList())
        }

        var currentEntry = entryNodeIndex
        var currentScore = score(query, nodes[currentEntry].vector)

        for (layer in maxLevel downTo 1) {
            val best = greedySearchLayer(query, currentEntry, currentScore, layer)
            currentEntry = best.nodeIndex
            currentScore = best.score
        }

        val ef = maxOf(efSearch, topK)
        val candidates = if (acceptDocs == null) {
            searchLayer(query, currentEntry, ef, layer = 0)
        } else {
            searchLayerFiltered(query, currentEntry, ef, topK, acceptDocs)
        }
        val scoreDocs = candidates
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { nodes[it.nodeIndex].docId })
            .take(topK)
            .map { ScoreDoc(docId = nodes[it.nodeIndex].docId, score = it.score.toDouble()) }

        return TopDocs(totalHits = scoreDocs.size, scoreDocs = scoreDocs)
    }

    private fun maxConnectionsAt(layer: Int): Int = if (layer == 0) maxConnections * 2 else maxConnections

    private fun score(a: FloatArray, b: FloatArray): Float = similarity.scoreUnchecked(a, b)

    private fun validateVector(vector: FloatArray) {
        require(vector.size == dimensions) {
            "Expected $dimensions dimensions, got ${vector.size}"
        }
        checkFinite(vector)
        if (similarity == VectorSimilarity.Cosine) {
            require(!isZeroVector(vector)) {
                "Cosine similarity requires non-zero vector magnitude"
            }
        }
    }

    private fun sampleLevel(): Int {
        val u = random.nextDouble().coerceIn(1e-12, 1.0)
        return (-ln(u) * levelMultiplier).toInt()
    }

    private fun greedySearchLayer(
        query: FloatArray,
        startNode: Int,
        startScore: Float,
        layer: Int,
    ): Candidate {
        var current = startNode
        var bestScore = startScore
        var improved = true
        while (improved) {
            improved = false
            for (neighbor in nodes[current].neighbors[layer]) {
                val s = score(query, nodes[neighbor].vector)
                if (s > bestScore) {
                    bestScore = s
                    current = neighbor
                    improved = true
                }
            }
        }
        return Candidate(current, bestScore)
    }

    /** Best-first search of one layer; returns up to [ef] nodes, best first. */
    private fun searchLayer(
        query: FloatArray,
        entryIndex: Int,
        ef: Int,
        layer: Int,
    ): List<Candidate> {
        val visited = BooleanArray(nodes.size)
        visited[entryIndex] = true

        val entryScore = score(query, nodes[entryIndex].vector)
        val candidates = ScoreHeap(maxFirst = true)
        val results = ScoreHeap(maxFirst = false)
        candidates.push(entryIndex, entryScore)
        results.push(entryIndex, entryScore)

        while (candidates.size > 0) {
            val currentScore = candidates.topScore()
            val current = candidates.pop()
            if (results.size >= ef && currentScore < results.topScore()) break

            for (neighbor in nodes[current].neighbors[layer]) {
                if (visited[neighbor]) continue
                visited[neighbor] = true
                val s = score(query, nodes[neighbor].vector)
                if (results.size < ef || s > results.topScore()) {
                    candidates.push(neighbor, s)
                    results.push(neighbor, s)
                    if (results.size > ef) results.pop()
                }
            }
        }

        val out = ArrayList<Candidate>(results.size)
        while (results.size > 0) {
            val s = results.topScore()
            out.add(Candidate(results.pop(), s))
        }
        out.reverse()
        return out
    }

    private fun searchLayerFiltered(
        query: FloatArray,
        entryIndex: Int,
        ef: Int,
        topK: Int,
        acceptDocs: (Int) -> Boolean,
    ): List<Candidate> {
        val visited = BooleanArray(nodes.size)
        visited[entryIndex] = true

        val entryScore = score(query, nodes[entryIndex].vector)
        val candidates = ScoreHeap(maxFirst = true)
        val results = ScoreHeap(maxFirst = false)
        candidates.push(entryIndex, entryScore)
        if (acceptDocs(nodes[entryIndex].docId)) {
            results.push(entryIndex, entryScore)
        }

        while (candidates.size > 0) {
            val currentScore = candidates.topScore()
            val current = candidates.pop()
            if (results.size >= ef && currentScore < results.topScore()) break

            for (neighbor in nodes[current].neighbors[0]) {
                if (visited[neighbor]) continue
                visited[neighbor] = true
                val s = score(query, nodes[neighbor].vector)
                if (results.size < ef || s > results.topScore()) {
                    candidates.push(neighbor, s)
                    if (acceptDocs(nodes[neighbor].docId)) {
                        results.push(neighbor, s)
                        if (results.size > ef) results.pop()
                    }
                }
            }
        }

        if (results.size < topK) {
            for (i in nodes.indices) {
                if (visited[i]) continue
                if (!acceptDocs(nodes[i].docId)) continue
                val s = score(query, nodes[i].vector)
                if (results.size < ef || s > results.topScore()) {
                    results.push(i, s)
                    if (results.size > ef) results.pop()
                }
            }
        }

        val out = ArrayList<Candidate>(results.size)
        while (results.size > 0) {
            val s = results.topScore()
            out.add(Candidate(results.pop(), s))
        }
        out.reverse()
        return out
    }

    /**
     * The HNSW diversity heuristic: walks [candidates] best first and keeps one only if it is closer
     * to the node being linked than to every candidate already kept, up to [maxM].
     */
    private fun selectDiverse(candidates: List<Candidate>, maxM: Int): List<Int> {
        val selected = ArrayList<Int>(maxM)
        for (candidate in candidates) {
            if (selected.size >= maxM) break
            val vector = nodes[candidate.nodeIndex].vector
            if (selected.all { score(vector, nodes[it].vector) < candidate.score }) {
                selected.add(candidate.nodeIndex)
            }
        }
        return selected
    }

    /**
     * Drops one neighbour of [nodeIndex] at [layer] after an overflow, as Lucene does: the worst
     * neighbour that is closer to a better neighbour than to [nodeIndex], or the worst one outright.
     */
    private fun pruneOne(nodeIndex: Int, layer: Int) {
        val node = nodes[nodeIndex]
        val list = node.neighbors[layer]
        val ranked = list
            .map { Candidate(it, score(node.vector, nodes[it].vector)) }
            .sortedWith(compareByDescending<Candidate> { it.score }.thenBy { it.nodeIndex })
        var drop = ranked.last().nodeIndex
        for (i in ranked.indices.reversed()) {
            val vector = nodes[ranked[i].nodeIndex].vector
            val nonDiverse = (0 until i).any { score(vector, nodes[ranked[it].nodeIndex].vector) >= ranked[i].score }
            if (nonDiverse) {
                drop = ranked[i].nodeIndex
                break
            }
        }
        list.remove(drop)
    }
}

/**
 * A binary heap of node indexes keyed by score: largest score on top when [maxFirst], else smallest.
 */
internal class ScoreHeap(private val maxFirst: Boolean) {
    private var nodes = IntArray(16)
    private var scores = FloatArray(16)
    var size: Int = 0
        private set

    fun topScore(): Float = scores[0]

    fun push(node: Int, score: Float) {
        if (size == nodes.size) {
            nodes = nodes.copyOf(size * 2)
            scores = scores.copyOf(size * 2)
        }
        var i = size++
        while (i > 0) {
            val parent = (i - 1) / 2
            if (!above(score, scores[parent])) break
            nodes[i] = nodes[parent]
            scores[i] = scores[parent]
            i = parent
        }
        nodes[i] = node
        scores[i] = score
    }

    /** Removes the top entry and returns its node index. */
    fun pop(): Int {
        val top = nodes[0]
        size--
        if (size > 0) {
            val node = nodes[size]
            val score = scores[size]
            var i = 0
            while (true) {
                val left = 2 * i + 1
                if (left >= size) break
                val right = left + 1
                val child = if (right < size && above(scores[right], scores[left])) right else left
                if (!above(scores[child], score)) break
                nodes[i] = nodes[child]
                scores[i] = scores[child]
                i = child
            }
            nodes[i] = node
            scores[i] = score
        }
        return top
    }

    private fun above(a: Float, b: Float): Boolean = if (maxFirst) a > b else a < b
}

/**
 * Combines multiple ranked [TopDocs] lists (for example BM25 hits from `:kucene-core` and vector
 * hits from [HnswVectorIndex]) using Reciprocal Rank Fusion: `sum(1.0 / (k + rank))`.
 *
 * Every list must number documents the same way, for example by using the docId that
 * `InMemoryIndex.addDocument` returned as the vector's docId. A docId listed twice in one input
 * counts twice.
 */
public fun fuseReciprocalRank(
    vararg results: TopDocs,
    k: Int = 60,
    topN: Int = 10,
): TopDocs {
    require(k > 0) { "k must be positive" }
    require(topN >= 0) { "topN must be non-negative" }
    if (topN == 0) return TopDocs(totalHits = 0, scoreDocs = emptyList())

    val scores = mutableMapOf<Int, Double>()
    for (topDocs in results) {
        for ((index, hit) in topDocs.scoreDocs.withIndex()) {
            val rank = index + 1
            scores[hit.docId] = (scores[hit.docId] ?: 0.0) + (1.0 / (k + rank))
        }
    }

    val ranked = scores.entries
        .sortedWith(compareByDescending<Map.Entry<Int, Double>> { it.value }.thenBy { it.key })
        .take(topN)
        .map { ScoreDoc(docId = it.key, score = it.value) }

    return TopDocs(totalHits = scores.size, scoreDocs = ranked)
}
