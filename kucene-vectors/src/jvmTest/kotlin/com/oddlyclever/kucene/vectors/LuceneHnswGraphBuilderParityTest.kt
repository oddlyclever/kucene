package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.TopKnnCollector
import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.lucene.index.VectorSimilarityFunction as LuceneSimilarity
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.TopKnnCollector as LuceneTopKnnCollector
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import org.apache.lucene.util.hnsw.HnswGraph as LuceneHnswGraph
import org.apache.lucene.util.hnsw.HnswGraphBuilder as LuceneHnswGraphBuilder
import org.apache.lucene.util.hnsw.HnswGraphSearcher as LuceneHnswGraphSearcher
import org.apache.lucene.util.hnsw.InitializedHnswGraphBuilder as LuceneInitializedHnswGraphBuilder
import org.apache.lucene.util.hnsw.RandomVectorScorer as LuceneRandomVectorScorer
import org.apache.lucene.util.hnsw.RandomVectorScorerSupplier as LuceneRandomVectorScorerSupplier
import org.apache.lucene.util.hnsw.UpdateGraphsUtils as LuceneUpdateGraphsUtils
import org.apache.lucene.util.hnsw.UpdateableRandomVectorScorer as LuceneUpdateableRandomVectorScorer

class LuceneHnswGraphBuilderParityTest {
    private fun unitVecs(count: Int, dims: Int, seed: Long): List<FloatArray> {
        val random = Random(seed)
        return List(count) {
            val v = FloatArray(dims) { random.nextFloat() * 2f - 1f }
            val norm = sqrt(v.fold(0.0) { acc, x -> acc + x * x }).toFloat()
            for (i in v.indices) v[i] /= norm
            v
        }
    }

    private fun kSupplier(vecs: List<FloatArray>): RandomVectorScorerSupplier =
        object : RandomVectorScorerSupplier {
            override fun scorer(): UpdateableRandomVectorScorer = object : UpdateableRandomVectorScorer {
                private var query = vecs[0]
                override fun setScoringOrdinal(node: Int) { query = vecs[node] }
                override fun score(node: Int): Float = maxOf((1f + VectorUtil.dotProduct(query, vecs[node])) / 2f, 0f)
                override fun maxOrd(): Int = vecs.size
            }

            override fun copy(): RandomVectorScorerSupplier = kSupplier(vecs)
        }

    private fun lSupplier(vecs: List<FloatArray>): LuceneRandomVectorScorerSupplier =
        object : LuceneRandomVectorScorerSupplier {
            override fun scorer(): LuceneUpdateableRandomVectorScorer = object : LuceneUpdateableRandomVectorScorer {
                private var query = vecs[0]
                override fun setScoringOrdinal(node: Int) { query = vecs[node] }
                override fun score(node: Int): Float = LuceneSimilarity.DOT_PRODUCT.compare(query, vecs[node])
                override fun maxOrd(): Int = vecs.size
            }

            override fun copy(): LuceneRandomVectorScorerSupplier = lSupplier(vecs)
        }

    private fun assertGraphStructureEquals(lGraph: LuceneHnswGraph, kGraph: HnswGraph) {
        assertEquals(lGraph.size(), kGraph.size())
        assertEquals(lGraph.numLevels(), kGraph.numLevels())
        assertEquals(lGraph.entryNode(), kGraph.entryNode())
        for (level in 0 until lGraph.numLevels()) {
            val lNodes = ArrayList<Int>()
            val lIter = lGraph.getNodesOnLevel(level)
            while (lIter.hasNext()) lNodes += lIter.nextInt()

            val kNodes = ArrayList<Int>()
            val kIter = kGraph.getNodesOnLevel(level)
            while (kIter.hasNext()) kNodes += kIter.nextInt()

            assertEquals(lNodes.sorted(), kNodes.sorted(), "Level $level node set mismatch")
            for (node in lNodes) {
                lGraph.seek(level, node)
                val lNbrs = ArrayList<Int>()
                while (true) {
                    val n = lGraph.nextNeighbor()
                    if (n == LuceneDocIdSetIterator.NO_MORE_DOCS) break
                    lNbrs += n
                }
                kGraph.seek(level, node)
                val kNbrs = ArrayList<Int>()
                while (true) {
                    val n = kGraph.nextNeighbor()
                    if (n == com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS) break
                    kNbrs += n
                }
                assertEquals(lNbrs, kNbrs, "Neighbors mismatch at level=$level node=$node")
            }
        }
    }

    @Test
    fun buildInitializedAndComputeJoinSetMatchLucene106Exactly() {
        val initialCount = 60
        val addedCount = 10
        val allVecs = unitVecs(initialCount + addedCount, 8, 106213L)
        val initialVecs = allVecs.subList(0, initialCount)

        // 1. Fresh build parity (M=6, beamWidth=24, seed=42L)
        val lBuilt = LuceneHnswGraphBuilder.create(lSupplier(initialVecs), 6, 24, 42L).build(initialCount)
        val kBuilt = HnswGraphBuilder.create(kSupplier(initialVecs), 6, 24, 42L).build(initialCount)
        assertGraphStructureEquals(lBuilt, kBuilt)

        // 2. computeJoinSet parity on built graph
        val lJoinSet = LuceneUpdateGraphsUtils.computeJoinSet(lBuilt).toArray().toSet()
        val kJoinSet = UpdateGraphsUtils.computeJoinSet(kBuilt)
        assertEquals(lJoinSet, kJoinSet)

        // 3. InitializedHnswGraphBuilder parity with 25% deletions + 10 added nodes
        val newOrdMap = IntArray(initialCount) { -1 }
        var surviving = 0
        for (i in 0 until initialCount) {
            if (i % 4 != 0) newOrdMap[i] = surviving++
        }
        val compactedVecs = ArrayList<FloatArray>(surviving + addedCount)
        for (i in 0 until initialCount) {
            if (newOrdMap[i] != -1) compactedVecs += initialVecs[i]
        }
        for (i in 0 until addedCount) {
            compactedVecs += allVecs[initialCount + i]
        }
        val total = compactedVecs.size

        val lInitBits = LuceneFixedBitSet(total).apply { set(0, surviving) }
        val kInitBits = FixedBitSet(total).apply { set(0, surviving) }
        val lInitBuilder = LuceneInitializedHnswGraphBuilder.fromGraph(
            lSupplier(compactedVecs), 24, 42L, lBuilt, newOrdMap, lInitBits, total,
        )
        val kInitBuilder = InitializedHnswGraphBuilder.fromGraph(
            kSupplier(compactedVecs), 24, 42L, kBuilt, newOrdMap, kInitBits, total,
        )
        for (ord in 0 until total) {
            lInitBuilder.addGraphNode(ord)
            kInitBuilder.addGraphNode(ord)
        }
        val lMerged = lInitBuilder.getCompletedGraph()
        val kMerged = kInitBuilder.getCompletedGraph()
        assertGraphStructureEquals(lMerged, kMerged)

        // 4. Search parity over merged graphs
        val query = unitVecs(1, 8, 9999L)[0]
        val lQueryScorer = object : LuceneRandomVectorScorer {
            override fun score(node: Int): Float = LuceneSimilarity.DOT_PRODUCT.compare(query, compactedVecs[node])
            override fun maxOrd(): Int = total
        }
        val kQueryScorer = object : RandomVectorScorer {
            override fun score(node: Int): Float = maxOf((1f + VectorUtil.dotProduct(query, compactedVecs[node])) / 2f, 0f)
            override fun maxOrd(): Int = total
        }
        val lCol = LuceneTopKnnCollector(5, 200)
        val kCol = TopKnnCollector(5, 200)
        LuceneHnswGraphSearcher.search(lQueryScorer, lCol, lMerged, null, 0)
        HnswGraphSearcher.search(kQueryScorer, kCol, kMerged, null, 0)
        assertEquals(lCol.topDocs().scoreDocs.map { it.doc }, kCol.topDocs().scoreDocs.map { it.docId })

        // 5. Degenerate star graph join-set parity
        val kStar = OnHeapHnswGraph(numNodes = 12, maxConnValue = 8)
        for (i in 0 until 12) {
            kStar.addNode(0, i)
        }
        kStar.trySetNewEntryNode(0, 0)
        for (leaf in 1 until 12) {
            kStar.getNeighbors(0, 0).insertSorted(leaf, 0.5f)
            kStar.getNeighbors(0, leaf).insertSorted(0, 0.5f)
        }
        val lStar = object : LuceneHnswGraph() {
            private var curNeighbors = IntArray(0)
            private var curIdx = 0
            override fun seek(level: Int, target: Int) {
                val arr = kStar.getNeighbors(level, target)
                curNeighbors = arr.nodes().copyOf(arr.size())
                curIdx = 0
            }
            override fun size(): Int = kStar.size()
            override fun nextNeighbor(): Int =
                if (curIdx < curNeighbors.size) curNeighbors[curIdx++] else LuceneDocIdSetIterator.NO_MORE_DOCS
            override fun numLevels(): Int = kStar.numLevels()
            override fun maxConn(): Int = kStar.maxConn()
            override fun entryNode(): Int = kStar.entryNode()
            override fun getNodesOnLevel(level: Int): NodesIterator {
                val iter = kStar.getNodesOnLevel(level)
                val list = ArrayList<Int>()
                while (iter.hasNext()) list += iter.nextInt()
                return ArrayNodesIterator(list.toIntArray(), list.size)
            }
            override fun neighborCount(): Int = curNeighbors.size
        }
        assertEquals(
            LuceneUpdateGraphsUtils.computeJoinSet(lStar).toArray().toSet(),
            UpdateGraphsUtils.computeJoinSet(kStar),
        )
    }
}
