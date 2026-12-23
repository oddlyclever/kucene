package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.Float16
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Builds an HNSW graph over a field's vectors in the shape [Lucene99HnswVectorsFormat] stores, following
 * Lucene's `HnswGraphBuilder`: each vector gets a random level (geometric, with `1 / ln(maxConn)` scale),
 * is linked to its nearest neighbours found by a beam search of width [beamWidth] on every level it lives
 * on, and neighbour lists are pruned with the diversity heuristic to [maxConn] links ([maxConn] `* 2` on
 * level 0).
 *
 * The graph is not byte-identical to Lucene's (Lucene's insertion order and tie-breaks differ), but it has
 * the same structure, so Lucene searches it as its own. Building is deterministic for a given [seed].
 */
public class HnswGraphBuilder(
    private val maxConn: Int = DEFAULT_MAX_CONN,
    private val beamWidth: Int = DEFAULT_BEAM_WIDTH,
    private val seed: Long = DEFAULT_SEED,
) {
    init {
        require(maxConn >= 1) { "maxConn must be positive" }
        require(beamWidth >= 1) { "beamWidth must be positive" }
    }

    private class Scored(val node: Int, val score: Float)

    /**
     * Builds the graph of [field] (float, float16, or byte vectors), or returns null for a field
     * with no vectors. When [scoreFn] is provided, it supplies pairwise ordinal similarity scores
     * instead of the default arithmetic similarity function.
     */
    public fun build(
        field: FieldVectors,
        scoreFn: ((Int, Int) -> Float)? = null,
    ): HnswGraphData? {
        val size = field.docs.size
        if (size == 0) return null
        val score: (Int, Int) -> Float = scoreFn ?: when (field.encoding) {
            VectorEncoding.Float32 -> {
                val v = field.floatVectors!!
                { a, b -> similarity(field.similarity, v[a], v[b]) }
            }
            VectorEncoding.Byte -> {
                val v = field.byteVectors!!
                val f = v.map { bytes -> FloatArray(bytes.size) { bytes[it].toFloat() } };
                { a, b -> similarity(field.similarity, f[a], f[b]) }
            }
            VectorEncoding.Float16 -> {
                val v = field.float16Vectors!!
                val f = v.map { shorts -> Float16.toFloatArray(shorts) };
                { a, b -> similarity(field.similarity, f[a], f[b]) }
            }
        }
        val random = Random(seed)
        val ml = 1.0 / ln(maxOf(2, maxConn).toDouble())
        val levels = IntArray(size) { floor(-ln(1.0 - random.nextDouble()) * ml).toInt() }
        val numLevels = levels.max() + 1
        // neighbours[level][node] for nodes present on that level
        val neighbours = List(numLevels) { HashMap<Int, MutableList<Scored>>() }
        var entry = -1
        var entryLevel = -1
        for (node in 0 until size) {
            val level = levels[node]
            for (l in 0..level) neighbours[l][node] = ArrayList()
            if (entry < 0) {
                entry = node
                entryLevel = level
                continue
            }
            var eps = listOf(Scored(entry, score(node, entry)))
            for (l in entryLevel downTo level + 1) eps = search(node, eps, 1, l, neighbours, score)
            for (l in minOf(level, entryLevel) downTo 0) {
                val candidates = search(node, eps, beamWidth, l, neighbours, score)
                val cap = if (l == 0) maxConn * 2 else maxConn
                val selected = diverse(candidates, cap, score)
                neighbours[l].getValue(node).addAll(selected)
                for (s in selected) {
                    val list = neighbours[l].getValue(s.node)
                    list += Scored(node, s.score)
                    if (list.size > cap) {
                        val pruned = diverse(list.sortedByDescending { it.score }, cap, score)
                        list.clear()
                        list.addAll(pruned)
                    }
                }
                eps = candidates
            }
            if (level > entryLevel) {
                entry = node
                entryLevel = level
            }
        }
        val nodesByLevel = ArrayList<IntArray>(numLevels)
        val lists = ArrayList<List<IntArray>>(numLevels)
        for (l in 0 until numLevels) {
            // Upper levels list their nodes ascending; Lucene's reader enters at the top level's first node,
            // which is as good an entry as any: every node on a level is linked into that level's graph.
            val nodes = if (l == 0) IntArray(size) { it } else neighbours[l].keys.sorted().toIntArray()
            nodesByLevel += nodes
            lists += nodes.map { n -> neighbours[l].getValue(n).map { it.node }.distinct().sorted().toIntArray() }
        }
        return HnswGraphData(maxConn, nodesByLevel, lists)
    }

    /** Beam search on [level] for the [ef] nodes closest to [query], best first. */
    private fun search(
        query: Int,
        entryPoints: List<Scored>,
        ef: Int,
        level: Int,
        neighbours: List<HashMap<Int, MutableList<Scored>>>,
        score: (Int, Int) -> Float,
    ): List<Scored> {
        val visited = HashSet<Int>()
        val candidates = ArrayList<Scored>()
        val results = ArrayList<Scored>()
        for (e in entryPoints) {
            if (visited.add(e.node)) {
                candidates += e
                results += e
            }
        }
        results.sortByDescending { it.score }
        while (results.size > ef) results.removeAt(results.size - 1)
        while (candidates.isNotEmpty()) {
            var bestIdx = 0
            for (i in 1 until candidates.size) if (candidates[i].score > candidates[bestIdx].score) bestIdx = i
            val current = candidates.removeAt(bestIdx)
            if (results.size >= ef && current.score < results.last().score) break
            for (n in neighbours[level][current.node].orEmpty()) {
                if (!visited.add(n.node)) continue
                val s = score(query, n.node)
                if (results.size < ef || s > results.last().score) {
                    val c = Scored(n.node, s)
                    candidates += c
                    results.add(results.binarySearchDescending(s), c)
                    if (results.size > ef) results.removeAt(results.size - 1)
                }
            }
        }
        return results
    }

    private fun ArrayList<Scored>.binarySearchDescending(s: Float): Int {
        var lo = 0
        var hi = size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (this[mid].score >= s) lo = mid + 1 else hi = mid
        }
        return lo
    }

    /**
     * Lucene's diversity heuristic: walking candidates best first, keep one only if it is closer to the
     * new node than to every neighbour already kept; fill up with the closest rejected ones.
     */
    private fun diverse(candidates: List<Scored>, cap: Int, score: (Int, Int) -> Float): List<Scored> {
        val kept = ArrayList<Scored>()
        for (c in candidates) {
            if (kept.size >= cap) break
            if (kept.all { score(c.node, it.node) < c.score }) kept += c
        }
        if (kept.size < cap) {
            for (c in candidates) {
                if (kept.size >= cap) break
                if (kept.none { it.node == c.node }) kept += c
            }
        }
        return kept
    }

    public companion object {
        /** Lucene's default `M`. */
        public const val DEFAULT_MAX_CONN: Int = 16

        /** Lucene's default `beamWidth` (efConstruction). */
        public const val DEFAULT_BEAM_WIDTH: Int = 100

        /** Lucene's default graph-building seed. */
        public const val DEFAULT_SEED: Long = 42L

        /** Lucene's `VectorSimilarityFunction.compare` score for two vectors (higher is closer). */
        public fun similarity(function: VectorSimilarityFunction, a: FloatArray, b: FloatArray): Float = when (function) {
            VectorSimilarityFunction.Euclidean -> {
                var sum = 0f
                for (i in a.indices) {
                    val d = a[i] - b[i]
                    sum += d * d
                }
                1f / (1f + sum)
            }
            VectorSimilarityFunction.DotProduct -> maxOf((1f + dot(a, b)) / 2f, 0f)
            VectorSimilarityFunction.Cosine -> {
                val denom = sqrt(dot(a, a).toDouble() * dot(b, b).toDouble()).toFloat()
                (1f + (if (denom == 0f) 0f else dot(a, b) / denom)) / 2f
            }
            VectorSimilarityFunction.MaximumInnerProduct -> {
                val d = dot(a, b)
                if (d < 0) 1f / (1f - d) else d + 1f
            }
        }

        private fun dot(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s
        }
    }
}
