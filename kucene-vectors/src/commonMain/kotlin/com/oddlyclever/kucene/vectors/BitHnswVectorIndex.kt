package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.ScoreDoc
import com.oddlyclever.kucene.TopDocs
import kotlin.math.ln
import kotlin.random.Random

/**
 * Nearest-neighbour packed bit-vector index returning ranked [TopDocs] compatible with `:kucene-core`.
 *
 * Vectors are packed big- or little-endian bytes of length [dimensions] representing [bitDimensions]
 * (`dimensions * 8`) binary features, scored by Hamming similarity
 * `(bitDimensions - xorBitCount(a, b)) / bitDimensions`.
 */
public interface BitVectorIndex {
    /** Fixed byte length of each packed bit vector. */
    public val dimensions: Int

    /** Total number of bit features per vector (`dimensions * 8`). */
    public val bitDimensions: Int

    /** Number of vectors currently stored in the index. */
    public val size: Int

    /**
     * Adds packed bit [vector] associated with [docId] to the index.
     *
     * @throws IllegalArgumentException if [docId] is already indexed or `vector.size != dimensions`.
     */
    public fun add(docId: Int, vector: ByteArray)

    /** Returns up to [topK] nearest neighbours to [query], ordered by descending Hamming similarity. */
    public fun search(query: ByteArray, topK: Int = 10): TopDocs
}

/**
 * Pure-Kotlin Hierarchical Navigable Small World (HNSW) approximate nearest-neighbour index over
 * packed binary bit vectors, scoring pairs by `(bitDimensions - VectorUtil.xorBitCount(a, b)) / bitDimensions`.
 *
 * Neighbours are selected using the HNSW diversity heuristic, capping upper layers at
 * [maxConnections] links and layer 0 at `2 * maxConnections`. Zero-filled bit vectors (`0x00`) are
 * valid inputs. Each [docId] may be added at most once. Not thread-safe: synchronise external callers
 * when mutating and searching concurrently.
 *
 * @param dimensions fixed packed byte length per vector (`bitDimensions = dimensions * 8`).
 * @param maxConnections maximum neighbours retained per node on upper layers (`M`).
 * @param efConstruction candidate pool size during graph construction.
 * @param efSearch candidate pool size during search, raised to `topK` when larger.
 * @param seed seed for layer level sampling.
 */
public class BitHnswVectorIndex(
    override val dimensions: Int,
    private val maxConnections: Int = 16,
    private val efConstruction: Int = 100,
    private val efSearch: Int = 50,
    seed: Long = 42L,
) : BitVectorIndex {
    init {
        require(dimensions > 0) { "dimensions must be positive" }
        require(maxConnections > 1) { "maxConnections must be greater than 1" }
        require(efConstruction >= maxConnections) { "efConstruction must be >= maxConnections" }
        require(efSearch >= 1) { "efSearch must be positive" }
    }

    private class Node(
        val docId: Int,
        val vector: ByteArray,
        val level: Int,
    ) {
        val neighbors: Array<MutableList<Int>> = Array(level + 1) { mutableListOf() }
    }

    private class Candidate(
        val nodeIndex: Int,
        val score: Float,
    )

    override val bitDimensions: Int = dimensions * 8
    private val bitDimensionsFloat: Float = bitDimensions.toFloat()

    private val nodes = mutableListOf<Node>()
    private val docIds = HashSet<Int>()
    private val random = Random(seed)
    private val levelMultiplier = 1.0 / ln(maxConnections.toDouble())
    private var entryNodeIndex: Int = -1
    private var maxLevel: Int = -1

    override val size: Int get() = nodes.size

    override fun add(docId: Int, vector: ByteArray) {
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

    override fun search(query: ByteArray, topK: Int): TopDocs =
        searchInternal(query, topK, acceptDocs = null)

    /**
     * Returns up to [topK] nearest neighbours to [query] whose `docId` is accepted by
     * [acceptDocs], ordered by descending Hamming similarity. Expands graph search across
     * unaccepted nodes to preserve connectivity and falls back to scanning unvisited accepted
     * nodes if fewer than [topK] accepted results are found.
     */
    public fun search(
        query: ByteArray,
        topK: Int = 10,
        acceptDocs: (Int) -> Boolean,
    ): TopDocs = searchInternal(query, topK, acceptDocs)

    private fun searchInternal(
        query: ByteArray,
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

    private fun score(a: ByteArray, b: ByteArray): Float =
        (bitDimensions - VectorUtil.xorBitCount(a, b)) / bitDimensionsFloat

    private fun validateVector(vector: ByteArray) {
        require(vector.size == dimensions) {
            "Expected $dimensions byte dimensions, got ${vector.size}"
        }
    }

    private fun sampleLevel(): Int {
        val u = random.nextDouble().coerceIn(1e-12, 1.0)
        return (-ln(u) * levelMultiplier).toInt()
    }

    private fun greedySearchLayer(
        query: ByteArray,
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

    private fun searchLayer(
        query: ByteArray,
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
        query: ByteArray,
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
