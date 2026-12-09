package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.KnnSearchStrategy
import com.oddlyclever.kucene.TopKnnCollector
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.TopKnnCollector as LuceneTopKnnCollector
import org.apache.lucene.search.knn.KnnSearchStrategy as LuceneKnnSearchStrategy
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import org.apache.lucene.util.hnsw.FloatHeap as LuceneFloatHeap
import org.apache.lucene.util.hnsw.HnswGraph as LuceneHnswGraph
import org.apache.lucene.util.hnsw.HnswGraphSearcher as LuceneHnswGraphSearcher
import org.apache.lucene.util.hnsw.NeighborArray as LuceneNeighborArray
import org.apache.lucene.util.hnsw.NeighborQueue as LuceneNeighborQueue
import org.apache.lucene.util.hnsw.RandomVectorScorer as LuceneRandomVectorScorer
import org.apache.lucene.util.hnsw.UpdateableRandomVectorScorer as LuceneUpdateableRandomVectorScorer

class LuceneHnswCoreParityTest {
    @Test
    fun floatHeapNeighborQueueAndNeighborArrayMatchLucene106() {
        val random = Random(211)
        val lHeap = LuceneFloatHeap(5)
        val kHeap = FloatHeap(5)
        repeat(20) {
            val v = random.nextFloat() * 100f
            assertEquals(lHeap.offer(v), kHeap.offer(v))
        }
        while (lHeap.size() > 0) {
            assertEquals(lHeap.poll(), kHeap.poll())
        }

        for (maxHeap in listOf(true, false)) {
            val lq = LuceneNeighborQueue(4, maxHeap)
            val kq = NeighborQueue(4, maxHeap)
            val entries = listOf(0 to 0.5f, 3 to 0.5f, 1 to 0.8f, 2 to 0.2f, 4 to 0.9f, 5 to 0.5f)
            for ((n, s) in entries) {
                lq.add(n, s)
                kq.add(n, s)
            }
            while (lq.size() > 0) {
                assertEquals(lq.topScore().toRawBits(), kq.topScore().toRawBits())
                assertEquals(lq.pop(), kq.pop())
            }
        }

        val vecs = List(6) { FloatArray(4) { random.nextFloat() - 0.5f } }
        val lScorer = object : LuceneUpdateableRandomVectorScorer {
            private var q = vecs[0]
            override fun setScoringOrdinal(node: Int) { q = vecs[node] }
            override fun score(node: Int): Float = org.apache.lucene.index.VectorSimilarityFunction.COSINE.compare(q, vecs[node])
            override fun maxOrd(): Int = vecs.size
        }
        val kScorer = object : UpdateableRandomVectorScorer {
            private var q = vecs[0]
            override fun setScoringOrdinal(node: Int) { q = vecs[node] }
            override fun score(node: Int): Float = VectorSimilarity.Cosine.compare(q, vecs[node])
            override fun maxOrd(): Int = vecs.size
        }
        val lNa = LuceneNeighborArray(4, true)
        val kNa = NeighborArray(4, true)
        for (i in 1 until vecs.size) {
            val lSim = org.apache.lucene.index.VectorSimilarityFunction.COSINE.compare(vecs[0], vecs[i])
            val kSim = VectorSimilarity.Cosine.compare(vecs[0], vecs[i])
            lNa.addAndEnsureDiversity(i, lSim, 0, lScorer)
            kNa.addAndEnsureDiversity(i, kSim, 0, kScorer)
        }
        assertEquals(lNa.size(), kNa.size())
        assertEquals(
            lNa.nodes().copyOf(lNa.size()).toList(),
            kNa.nodes().copyOf(kNa.size()).toList(),
        )
    }

    @Test
    fun hnswGraphSearcherAndFilteredSearcherMatchLucene106() {
        val random = Random(99)
        val n = 40
        val vecs = List(n) { FloatArray(6) { random.nextFloat() - 0.5f } }
        val maxConn = 4
        val kGraph = OnHeapHnswGraph(n, maxConn)
        for (i in 0 until n) kGraph.addNode(0, i)
        for (i in 0 until n step 4) kGraph.addNode(1, i)
        kGraph.trySetNewEntryNode(0, 0)
        kGraph.tryPromoteNewEntryNode(0, 1, 0)
        for (i in 0 until n) {
            for (delta in 1..3) {
                val j = (i + delta) % n
                val s = VectorSimilarity.Cosine.compare(vecs[i], vecs[j])
                kGraph.getNeighbors(0, i).insertSorted(j, s)
            }
        }
        val l1 = listOf(0, 4, 8, 12, 16, 20, 24, 28, 32, 36)
        for (idx in l1.indices) {
            val u = l1[idx]
            val v = l1[(idx + 1) % l1.size]
            val s = VectorSimilarity.Cosine.compare(vecs[u], vecs[v])
            kGraph.getNeighbors(1, u).insertSorted(v, s)
            kGraph.getNeighbors(1, v).insertSorted(u, s)
        }

        val lGraph = object : LuceneHnswGraph() {
            private var curNeighbors = IntArray(0)
            private var curIdx = 0
            override fun seek(level: Int, target: Int) {
                val arr = kGraph.getNeighbors(level, target)
                curNeighbors = arr.nodes().copyOf(arr.size())
                curIdx = 0
            }
            override fun size(): Int = kGraph.size()
            override fun nextNeighbor(): Int =
                if (curIdx < curNeighbors.size) curNeighbors[curIdx++] else LuceneDocIdSetIterator.NO_MORE_DOCS
            override fun numLevels(): Int = kGraph.numLevels()
            override fun maxConn(): Int = kGraph.maxConn()
            override fun entryNode(): Int = kGraph.entryNode()
            override fun getNodesOnLevel(level: Int): NodesIterator {
                val iter = kGraph.getNodesOnLevel(level)
                val list = ArrayList<Int>()
                while (iter.hasNext()) list += iter.nextInt()
                return ArrayNodesIterator(list.toIntArray(), list.size)
            }
            override fun neighborCount(): Int = curNeighbors.size
        }

        val query = FloatArray(6) { random.nextFloat() - 0.5f }
        val lScorer = object : LuceneRandomVectorScorer {
            override fun score(node: Int): Float = org.apache.lucene.index.VectorSimilarityFunction.COSINE.compare(query, vecs[node])
            override fun maxOrd(): Int = vecs.size
        }
        val kScorer = object : RandomVectorScorer {
            override fun score(node: Int): Float = VectorSimilarity.Cosine.compare(query, vecs[node])
            override fun maxOrd(): Int = vecs.size
        }

        // Unfiltered search parity
        val lCol = LuceneTopKnnCollector(5, 200)
        val kCol = TopKnnCollector(5, 200)
        LuceneHnswGraphSearcher.search(lScorer, lCol, lGraph, null, 0)
        HnswGraphSearcher.search(kScorer, kCol, kGraph, null, 0)
        val lTop = lCol.topDocs()
        val kTop = kCol.topDocs()
        assertEquals(lTop.scoreDocs.map { it.doc }, kTop.scoreDocs.map { it.docId })
        for (i in kTop.scoreDocs.indices) {
            assertTrue(abs(lTop.scoreDocs[i].score - kTop.scoreDocs[i].score) < 1e-6)
        }

        // Filtered search parity: both standard post-filtering (threshold = 0) and ACORN-1 (threshold = 60)
        val accepted = listOf(1, 5, 9, 13, 17, 21, 25, 29)
        val lAccept = LuceneFixedBitSet(n).apply { accepted.forEach { set(it) } }
        val kAccept = FixedBitSet(n).apply { accepted.forEach { set(it) } }

        val lStdCol = LuceneTopKnnCollector(3, 200, LuceneKnnSearchStrategy.Hnsw(0))
        val kStdCol = TopKnnCollector(3, 200, KnnSearchStrategy.Hnsw(0))
        LuceneHnswGraphSearcher.search(lScorer, lStdCol, lGraph, lAccept, accepted.size)
        HnswGraphSearcher.search(kScorer, kStdCol, kGraph, kAccept, accepted.size)
        val lStdTop = lStdCol.topDocs()
        val kStdTop = kStdCol.topDocs()
        assertEquals(lStdTop.scoreDocs.map { it.doc }, kStdTop.scoreDocs.map { it.docId })
        for (i in kStdTop.scoreDocs.indices) {
            assertTrue(abs(lStdTop.scoreDocs[i].score - kStdTop.scoreDocs[i].score) < 1e-6)
        }

        val lFilteredCol = LuceneTopKnnCollector(3, 200, LuceneKnnSearchStrategy.Hnsw(60))
        val kFilteredCol = TopKnnCollector(3, 200, KnnSearchStrategy.Hnsw(60))
        LuceneHnswGraphSearcher.search(lScorer, lFilteredCol, lGraph, lAccept, accepted.size)
        HnswGraphSearcher.search(kScorer, kFilteredCol, kGraph, kAccept, accepted.size)
        val lFilteredTop = lFilteredCol.topDocs()
        val kFilteredTop = kFilteredCol.topDocs()
        assertEquals(lFilteredTop.scoreDocs.map { it.doc }, kFilteredTop.scoreDocs.map { it.docId })
        for (i in kFilteredTop.scoreDocs.indices) {
            assertTrue(abs(lFilteredTop.scoreDocs[i].score - kFilteredTop.scoreDocs[i].score) < 1e-6)
        }
    }
}
