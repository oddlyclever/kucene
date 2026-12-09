package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.TopKnnCollector
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class HnswGraphBuilderTest {
    private fun unitVecs(count: Int, dims: Int, seed: Long): List<FloatArray> {
        val random = Random(seed)
        return List(count) {
            val v = FloatArray(dims) { random.nextFloat() * 2f - 1f }
            val norm = sqrt(v.fold(0.0) { acc, x -> acc + x * x }).toFloat()
            for (i in v.indices) v[i] /= norm
            v
        }
    }

    private fun dotSupplier(vecs: List<FloatArray>): RandomVectorScorerSupplier =
        object : RandomVectorScorerSupplier {
            override fun scorer(): UpdateableRandomVectorScorer = object : UpdateableRandomVectorScorer {
                private var query = vecs[0]
                override fun setScoringOrdinal(node: Int) { query = vecs[node] }
                override fun score(node: Int): Float = maxOf((1f + VectorUtil.dotProduct(query, vecs[node])) / 2f, 0f)
                override fun maxOrd(): Int = vecs.size
            }

            override fun copy(): RandomVectorScorerSupplier = dotSupplier(vecs)
        }

    @Test
    fun buildsGraphRetrievesNearestNeighborsAndEnforcesFreezeAndAbort() {
        val n = 40
        val vecs = unitVecs(n, 8, 21301L)
        val builder = HnswGraphBuilder.create(
            scorerSupplier = dotSupplier(vecs),
            maxConn = 6,
            beamWidth = 24,
            seed = 42L,
        )
        val graph = builder.build(n)
        assertEquals(n, graph.size())
        assertTrue(graph.numLevels() >= 1)
        assertTrue(graph.entryNode() in 0 until n)

        // Frozen check
        assertFailsWith<IllegalStateException> {
            builder.addGraphNode(n - 1)
        }

        // Verify exact top-1 match for multiple query probes
        for (qIdx in listOf(0, 7, 19, 35)) {
            val query = vecs[qIdx].copyOf()
            val qScorer = object : RandomVectorScorer {
                override fun score(node: Int): Float = maxOf((1f + VectorUtil.dotProduct(query, vecs[node])) / 2f, 0f)
                override fun maxOrd(): Int = vecs.size
            }
            val collector = TopKnnCollector(3, 200)
            HnswGraphSearcher.search(qScorer, collector, graph, null)
            assertEquals(qIdx, collector.topDocs().scoreDocs.first().docId)
        }

        // Seeded level-0 addGraphNode(node, eps) + setAbortCheck guard + abort trigger
        val seededBuilder = HnswGraphBuilder.create(dotSupplier(vecs), maxConn = 4, beamWidth = 16, seed = 42L, graphSize = n)
        for (i in 0 until 10) seededBuilder.addGraphNode(i)
        seededBuilder.addGraphNode(10, setOf(0, 1))
        assertEquals(11, seededBuilder.getGraph().size())

        seededBuilder.setAbortCheck {}
        assertFailsWith<IllegalStateException> { seededBuilder.setAbortCheck {} }

        var count = 0
        val aborting = HnswGraphBuilder.create(dotSupplier(vecs), maxConn = 4, beamWidth = 16, seed = 42L)
        aborting.setAbortCheck { if (++count >= 3) throw RuntimeException("aborted") }
        assertFailsWith<RuntimeException> { aborting.build(10) }
    }

    @Test
    fun initializedBuilderPrunesRepairsAndRebalancesWithIncrementalAdditions() {
        val initialCount = 32
        val totalNew = 10
        val allVecs = unitVecs(initialCount + totalNew, 8, 21302L)
        val initialGraph = HnswGraphBuilder.create(
            scorerSupplier = dotSupplier(allVecs.subList(0, initialCount)),
            maxConn = 4,
            beamWidth = 16,
            seed = 42L,
            graphSize = initialCount,
        ).build(initialCount)

        // Mark 25% of nodes deleted (-1), compact surviving ordinals 0 until survivingCount
        val newOrdMap = IntArray(initialCount) { -1 }
        var nextOrd = 0
        for (i in 0 until initialCount) {
            if (i % 4 != 0) newOrdMap[i] = nextOrd++
        }
        val compactedVecs = ArrayList<FloatArray>(nextOrd + totalNew)
        for (i in 0 until initialCount) {
            if (newOrdMap[i] != -1) compactedVecs += allVecs[i]
        }
        for (i in 0 until totalNew) {
            compactedVecs += allVecs[initialCount + i]
        }

        val totalAfterMerge = compactedVecs.size
        val initializedNodes = FixedBitSet(totalAfterMerge).apply { set(0, nextOrd) }
        val initBuilder = InitializedHnswGraphBuilder.fromGraph(
            scorerSupplier = dotSupplier(compactedVecs),
            beamWidth = 16,
            seed = 42L,
            initializerGraph = initialGraph,
            newOrdMap = newOrdMap,
            initializedNodes = initializedNodes,
            totalNumberOfVectors = totalAfterMerge,
        )
        // Calling addGraphNode for an already-initialized node is a no-op; adding new ones expands the graph
        initBuilder.addGraphNode(0)
        for (ord in nextOrd until totalAfterMerge) {
            initBuilder.addGraphNode(ord)
        }
        val merged = initBuilder.getCompletedGraph()
        assertEquals(totalAfterMerge, merged.size())
        assertTrue(HnswUtil.components(merged, 0).size <= 2)

        val initOnly = InitializedHnswGraphBuilder.initGraph(
            initializerGraph = initialGraph,
            newOrdMap = newOrdMap,
            totalNumberOfVectors = nextOrd,
            beamWidth = 16,
            scorerSupplier = dotSupplier(compactedVecs.subList(0, nextOrd)),
        )
        assertEquals(nextOrd, initOnly.size())
    }

    @Test
    fun computeJoinSetCoversGraphWithoutDegeneratingOnStarShape() {
        val vecs = unitVecs(30, 6, 21303L)
        val built = HnswGraphBuilder.create(dotSupplier(vecs), maxConn = 4, beamWidth = 16, seed = 42L).build(30)
        val join = UpdateGraphsUtils.computeJoinSet(built)
        assertTrue(join.isNotEmpty() && join.size <= 30)

        // Verify level-0 star graph (node 0 hub + 9 degree-1 leaves) only needs hub in join set
        val star = OnHeapHnswGraph(numNodes = 10, maxConnValue = 8)
        for (i in 0 until 10) star.addNode(0, i)
        star.trySetNewEntryNode(0, 0)
        for (leaf in 1 until 10) {
            star.getNeighbors(0, 0).insertSorted(leaf, 0.5f)
            star.getNeighbors(0, leaf).insertSorted(0, 0.5f)
        }
        val starJoin = UpdateGraphsUtils.computeJoinSet(star)
        assertTrue(0 in starJoin)
        assertTrue(starJoin.size < 10)
    }
}
