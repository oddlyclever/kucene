package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.KnnSearchStrategy
import com.oddlyclever.kucene.TopKnnCollector
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HnswCoreAndSearchersTest {
    @Test
    fun floatHeapAndNeighborQueueAndNeighborArray() {
        val fh = FloatHeap(3)
        assertTrue(fh.offer(5f))
        assertTrue(fh.offer(1f))
        assertTrue(fh.offer(3f))
        assertFalse(fh.offer(0.5f))
        assertTrue(fh.offer(4f))
        assertEquals(3, fh.size())
        assertEquals(3f, fh.peek())
        assertEquals(3f, fh.poll())
        assertEquals(4f, fh.poll())
        assertEquals(5f, fh.poll())
        assertFailsWith<IllegalStateException> { fh.poll() }

        // Max-heap tie-breaking: smaller node ID wins equal score (so larger node ID is popped first in minHeap,
        // wait: in maxHeap largest score is popped first, and for equal score smaller node ID is popped first!)
        val maxQ = NeighborQueue(4, maxHeap = true)
        maxQ.add(5, 0.8f)
        maxQ.add(2, 0.8f)
        maxQ.add(7, 0.9f)
        assertEquals(7, maxQ.pop())
        assertEquals(2, maxQ.pop())
        assertEquals(5, maxQ.pop())
        maxQ.setVisitedCount(12)
        maxQ.markIncomplete()
        assertEquals(12, maxQ.visitedCount())
        assertTrue(maxQ.incomplete())

        // NeighborArray diversity pruning with 2D cosine vectors
        val vectors = listOf(
            floatArrayOf(1f, 0f), // node 0 (owner)
            floatArrayOf(0.95f, 0.31f), // node 1
            floatArrayOf(0.85f, 0.52f), // node 2 (redundant with node 1)
            floatArrayOf(0f, -1f), // node 3 (orthogonal, opposite y from node 1 & 2, so diverse)
        )
        val scorer = object : UpdateableRandomVectorScorer {
            private var q = vectors[0]
            override fun setScoringOrdinal(node: Int) {
                q = vectors[node]
            }
            override fun score(node: Int): Float = VectorSimilarity.Cosine.compare(q, vectors[node])
            override fun maxOrd(): Int = vectors.size
        }
        val na = NeighborArray(maxSize = 3, scoresDescOrder = true)
        na.addAndEnsureDiversity(1, VectorSimilarity.Cosine.compare(vectors[0], vectors[1]), 0, scorer)
        na.addAndEnsureDiversity(3, VectorSimilarity.Cosine.compare(vectors[0], vectors[3]), 0, scorer)
        na.addAndEnsureDiversity(2, VectorSimilarity.Cosine.compare(vectors[0], vectors[2]), 0, scorer)
        assertEquals(2, na.size())
        // node 2 was redundant relative to node 1, while diverse node 3 is retained
        val kept = na.nodes().copyOf(na.size()).sorted()
        assertEquals(listOf(1, 3), kept)
    }

    @Test
    fun onHeapHnswGraphSearchUtilAndStrategies() {
        val vecs = listOf(
            floatArrayOf(1f, 0f),
            floatArrayOf(0.9f, 0.1f),
            floatArrayOf(0.7f, 0.7f),
            floatArrayOf(0.1f, 0.9f),
            floatArrayOf(0f, 1f),
        )
        val graph = OnHeapHnswGraph(vecs.size, maxConnValue = 2)
        for (i in vecs.indices) graph.addNode(0, i)
        graph.addNode(1, 0)
        graph.addNode(1, 4)
        graph.trySetNewEntryNode(0, 0)
        graph.tryPromoteNewEntryNode(4, 1, 0)
        assertEquals(4, graph.entryNode())
        assertEquals(2, graph.numLevels())

        fun connect(level: Int, from: Int, to: Int) {
            val s = VectorSimilarity.Cosine.compare(vecs[from], vecs[to])
            graph.getNeighbors(level, from).insertSorted(to, s)
        }
        // Build connected bi-directional chain across level 0 and edge on level 1
        connect(1, 4, 0)
        connect(1, 0, 4)
        for (i in 0 until vecs.size - 1) {
            connect(0, i, i + 1)
            connect(0, i + 1, i)
        }

        assertTrue(HnswUtil.isRooted(graph))
        assertEquals(listOf(5), HnswUtil.componentSizes(graph, 0))
        assertEquals(listOf(2), HnswUtil.componentSizes(graph, 1))

        val query = floatArrayOf(0.98f, 0.02f)
        val scorer = object : RandomVectorScorer {
            override fun score(node: Int): Float = VectorSimilarity.Cosine.compare(query, vecs[node])
            override fun maxOrd(): Int = vecs.size
        }

        // Unfiltered OnHeapHnswGraph search
        val collector = HnswGraphSearcher.search(scorer, topK = 2, graph = graph, acceptOrds = null, visitedLimit = 50)
        val docs = collector.topDocs().scoreDocs.map { it.docId }
        assertEquals(listOf(0, 1), docs)

        // Filtered search (accepts {0, 2} = 40% < 60% -> FilteredHnswGraphSearcher traverses 2-hop via rejected node 1)
        val accept = FixedBitSet(vecs.size).apply { set(0); set(2) }
        val filteredCollector = TopKnnCollector(k = 2, visitLimit = 50)
        HnswGraphSearcher.search(scorer, filteredCollector, graph, accept, filteredDocCount = 2)
        assertEquals(listOf(0, 2), filteredCollector.topDocs().scoreDocs.map { it.docId })

        // Seeded search + OrdinalTranslatedKnnCollector
        val seeds = DocIdSetIterator.all(2) // entry points 0, 1
        val baseCollector = TopKnnCollector(k = 1, visitLimit = 50, searchStrategy = KnnSearchStrategy.Seeded(seeds, 2, KnnSearchStrategy.Hnsw.DEFAULT))
        val translated = OrdinalTranslatedKnnCollector(baseCollector) { ord -> (ord + 1) * 100 }
        HnswGraphSearcher.search(scorer, translated, graph, null, 0)
        assertEquals(100, translated.topDocs().scoreDocs.single().docId)

        // Empty graph is safe no-op
        val emptyCol = TopKnnCollector(2, 10)
        HnswGraphSearcher.search(scorer, emptyCol, HnswGraph.EMPTY, null)
        assertEquals(0, emptyCol.topDocs().scoreDocs.size)
        assertTrue(abs(collector.topDocs().scoreDocs[0].score - VectorSimilarity.Cosine.compare(query, vecs[0])) < 1e-6)
    }

    @Test
    fun disconnectedGraphDetectedByHnswUtil() {
        val graph = OnHeapHnswGraph(4, maxConnValue = 2)
        for (i in 0 until 4) graph.addNode(0, i)
        graph.trySetNewEntryNode(0, 0)
        graph.getNeighbors(0, 0).insertSorted(1, 0.9f)
        graph.getNeighbors(0, 1).insertSorted(0, 0.9f)
        graph.getNeighbors(0, 2).insertSorted(3, 0.8f)
        graph.getNeighbors(0, 3).insertSorted(2, 0.8f)

        assertFalse(HnswUtil.isRooted(graph))
        assertEquals(listOf(2, 2), HnswUtil.componentSizes(graph, 0))
    }
}
