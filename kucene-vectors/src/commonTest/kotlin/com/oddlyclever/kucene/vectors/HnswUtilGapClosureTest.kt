package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.store.hppc.IntArrayList
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class HnswUtilGapClosureTest {
    private class SimpleFloatValues(
        private val vectors: List<FloatArray>,
        private val docIds: IntArray = IntArray(vectors.size) { it },
    ) : FloatVectorValues() {
        override fun dimension(): Int = vectors[0].size
        override fun size(): Int = vectors.size
        override fun vectorValue(ord: Int): FloatArray = vectors[ord]
        override fun ordToDoc(ord: Int): Int = docIds[ord]
    }

    @Test
    fun collectionNodesIteratorGraphIsRootedScorersReaderAndComparatorWork() {
        val hppcList = IntArrayList().apply {
            add(10)
            add(20)
            add(30)
            add(40)
        }
        val hppcIter = HnswGraph.CollectionNodesIterator(hppcList)
        assertEquals(4, hppcIter.size())
        assertTrue(hppcIter.hasNext())
        assertEquals(10, hppcIter.nextInt())
        val dest = IntArray(2)
        assertEquals(2, hppcIter.consume(dest))
        assertContentEquals(intArrayOf(20, 30), dest)
        assertEquals(40, hppcIter.nextInt())
        assertFalse(hppcIter.hasNext())
        assertFailsWith<NoSuchElementException> { hppcIter.nextInt() }

        val colIter = HnswGraph.CollectionNodesIterator(listOf(5, 7))
        assertEquals(2, colIter.size())
        assertEquals(5, colIter.nextInt())
        assertEquals(7, colIter.nextInt())
        assertFalse(colIter.hasNext())

        val connectedGraph = OnHeapHnswGraph(maxConnValue = 4, numNodes = 3)
        connectedGraph.addNode(0, 0)
        connectedGraph.addNode(0, 1)
        connectedGraph.addNode(0, 2)
        connectedGraph.tryPromoteNewEntryNode(0, 0, -1)
        connectedGraph.getNeighbors(0, 0).insertSorted(1, 1f)
        connectedGraph.getNeighbors(0, 1).insertSorted(2, 1f)
        assertTrue(HnswUtil.graphIsRooted(connectedGraph))

        val disconnectedGraph = OnHeapHnswGraph(maxConnValue = 4, numNodes = 3)
        disconnectedGraph.addNode(0, 0)
        disconnectedGraph.addNode(0, 1)
        disconnectedGraph.addNode(0, 2)
        disconnectedGraph.tryPromoteNewEntryNode(0, 0, -1)
        disconnectedGraph.getNeighbors(0, 0).insertSorted(1, 1f)
        assertFalse(HnswUtil.graphIsRooted(disconnectedGraph))

        val vecs = listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(1f, 1f))
        val values = SimpleFloatValues(vecs, docIds = intArrayOf(11, 22, 33))
        val randomScorer = object : RandomVectorScorer.AbstractRandomVectorScorer(values) {
            override fun score(node: Int): Float = vecs[node][0]
        }
        assertEquals(3, randomScorer.maxOrd())
        assertEquals(22, randomScorer.ordToDoc(1))
        assertSame(values, randomScorer.values())
        assertEquals(false, randomScorer.getAcceptOrds(Bits.MatchNoBits(40))!!.get(1))

        val updateableScorer = object : UpdateableRandomVectorScorer.AbstractUpdateableRandomVectorScorer(values) {
            private var active = 0
            override fun setScoringOrdinal(node: Int) {
                active = node
            }

            override fun score(node: Int): Float = VectorSimilarity.DotProduct.compare(vecs[active], vecs[node])
        }
        updateableScorer.setScoringOrdinal(1)
        assertEquals(1f, updateableScorer.score(1))
        assertEquals(33, updateableScorer.ordToDoc(2))
        assertSame(values, updateableScorer.values())

        val fieldInfo = FieldInfo(
            name = "vec",
            number = 0,
            vectorDimension = 2,
            vectorEncoding = VectorEncoding.FLOAT32,
            vectorSimilarity = VectorSimilarityKind.DOT_PRODUCT,
        )
        val supplier = object : RandomVectorScorerSupplier {
            override fun scorer(): UpdateableRandomVectorScorer = updateableScorer
            override fun copy(): RandomVectorScorerSupplier = this
        }
        val readerAlias = object : IncrementalHnswGraphMerger(fieldInfo, supplier, M = 4, beamWidth = 8) {
            fun inspect(): HnswGraph = GraphReader(connectedGraph, values, { it }, 3, 3).reader
        }.inspect()
        assertSame(connectedGraph, readerAlias)

        val comparator = ScalarQuantizedVectorSimilarity.ByteVectorComparator { a, b ->
            (a[0].toInt() and 0xFF) - (b[0].toInt() and 0xFF)
        }
        assertTrue(comparator.compare(byteArrayOf(5), byteArrayOf(2)) > 0)
    }
}
