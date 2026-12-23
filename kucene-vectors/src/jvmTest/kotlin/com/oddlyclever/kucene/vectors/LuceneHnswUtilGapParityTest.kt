package com.oddlyclever.kucene.vectors

import com.oddlyclever.kucene.store.hppc.IntArrayList
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FloatVectorValues
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.apache.lucene.index.FloatVectorValues as LuceneFloatVectorValues
import org.apache.lucene.internal.hppc.IntArrayList as LuceneIntArrayList
import org.apache.lucene.util.Bits as LuceneBits
import org.apache.lucene.util.hnsw.HnswGraph as LuceneHnswGraph
import org.apache.lucene.util.hnsw.RandomVectorScorer as LuceneRandomVectorScorer
import org.apache.lucene.util.hnsw.UpdateableRandomVectorScorer as LuceneUpdateableRandomVectorScorer
import org.apache.lucene.util.quantization.ScalarQuantizedVectorSimilarity as LuceneScalarQuantizedVectorSimilarity

class LuceneHnswUtilGapParityTest {
    @Test
    fun collectionNodesIteratorScorerBasesAndComparatorMatchLucene106() {
        val kList = IntArrayList().apply {
            add(4)
            add(9)
            add(15)
            add(2)
        }
        val lList = LuceneIntArrayList().apply {
            add(4)
            add(9)
            add(15)
            add(2)
        }
        val kIter = HnswGraph.CollectionNodesIterator(kList)
        val lIter = LuceneHnswGraph.CollectionNodesIterator(lList)
        assertEquals(lIter.size(), kIter.size())
        val kConsume = IntArray(2)
        val lConsume = IntArray(2)
        assertEquals(lIter.consume(lConsume), kIter.consume(kConsume))
        assertContentEquals(lConsume, kConsume)
        assertEquals(lIter.nextInt(), kIter.nextInt())
        assertEquals(lIter.nextInt(), kIter.nextInt())
        assertEquals(lIter.hasNext(), kIter.hasNext())

        val rawVecs = listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f), floatArrayOf(0.5f, 0.5f))
        val docMap = intArrayOf(3, 7, 11)
        val kValues = object : FloatVectorValues() {
            override fun dimension(): Int = 2
            override fun size(): Int = rawVecs.size
            override fun vectorValue(ord: Int): FloatArray = rawVecs[ord]
            override fun ordToDoc(ord: Int): Int = docMap[ord]
        }
        val lValues = object : LuceneFloatVectorValues() {
            override fun dimension(): Int = 2
            override fun size(): Int = rawVecs.size
            override fun vectorValue(ord: Int): FloatArray = rawVecs[ord]
            override fun ordToDoc(ord: Int): Int = docMap[ord]
            override fun copy(): LuceneFloatVectorValues = this
        }

        val kScorer = object : RandomVectorScorer.AbstractRandomVectorScorer(kValues) {
            override fun score(node: Int): Float = rawVecs[node][0]
        }
        val lScorer = object : LuceneRandomVectorScorer.AbstractRandomVectorScorer(lValues) {
            override fun score(node: Int): Float = rawVecs[node][0]
        }
        assertEquals(lScorer.maxOrd(), kScorer.maxOrd())
        for (ord in 0 until kValues.size()) {
            assertEquals(lScorer.ordToDoc(ord), kScorer.ordToDoc(ord))
        }
        assertSame(kValues, kScorer.values())
        assertSame(lValues, lScorer.values())

        val kAccept = kScorer.getAcceptOrds(Bits.MatchNoBits(20))!!
        val lAccept = lScorer.getAcceptOrds(LuceneBits.MatchNoBits(20))!!
        for (ord in 0 until kValues.size()) {
            assertEquals(lAccept.get(ord), kAccept.get(ord))
        }

        val kUpd = object : UpdateableRandomVectorScorer.AbstractUpdateableRandomVectorScorer(kValues) {
            private var active = 0
            override fun setScoringOrdinal(node: Int) {
                active = node
            }

            override fun score(node: Int): Float = rawVecs[active][0] + rawVecs[node][1]
        }
        val lUpd = object : LuceneUpdateableRandomVectorScorer.AbstractUpdateableRandomVectorScorer(lValues) {
            private var active = 0
            override fun setScoringOrdinal(node: Int) {
                active = node
            }

            override fun score(node: Int): Float = rawVecs[active][0] + rawVecs[node][1]
        }
        kUpd.setScoringOrdinal(2)
        lUpd.setScoringOrdinal(2)
        assertEquals(lUpd.maxOrd(), kUpd.maxOrd())
        assertEquals(lUpd.score(1), kUpd.score(1))

        val kCmp = ScalarQuantizedVectorSimilarity.ByteVectorComparator { a, b -> (a[0] - b[0]) }
        val lCmp = LuceneScalarQuantizedVectorSimilarity.ByteVectorComparator { a, b -> (a[0] - b[0]) }
        assertEquals(lCmp.compare(byteArrayOf(8), byteArrayOf(3)), kCmp.compare(byteArrayOf(8), byteArrayOf(3)))
    }
}
