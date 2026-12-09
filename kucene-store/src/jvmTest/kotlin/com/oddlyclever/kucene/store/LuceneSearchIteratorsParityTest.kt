package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.AbstractDocIdSetIterator
import com.oddlyclever.kucene.store.index.BitSetIterator as KuceneBitSetIterator
import com.oddlyclever.kucene.store.index.ConjunctionUtils as KuceneConjunctionUtils
import com.oddlyclever.kucene.store.index.DisiPriorityQueue as KuceneDisiPriorityQueue
import com.oddlyclever.kucene.store.index.DisiWrapper as KuceneDisiWrapper
import com.oddlyclever.kucene.store.index.DisjunctionDISIApproximation as KuceneDisjunctionDISIApproximation
import com.oddlyclever.kucene.store.index.DocIdSetIterator as KuceneDocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet as KuceneFixedBitSet
import com.oddlyclever.kucene.store.index.TwoPhaseIterator as KuceneTwoPhaseIterator
import org.apache.lucene.search.ConjunctionUtils as LuceneConjunctionUtils
import org.apache.lucene.search.DisiPriorityQueue as LuceneDisiPriorityQueue
import org.apache.lucene.search.DisiWrapper as LuceneDisiWrapper
import org.apache.lucene.search.DisjunctionDISIApproximation as LuceneDisjunctionDISIApproximation
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.Scorer as LuceneScorer
import org.apache.lucene.search.TwoPhaseIterator as LuceneTwoPhaseIterator
import org.apache.lucene.util.BitSetIterator as LuceneBitSetIterator
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneSearchIteratorsParityTest {

    private fun toPairBitSets(length: Int, seed: Int): Pair<LuceneFixedBitSet, KuceneFixedBitSet> {
        val rng = Random(seed)
        val l = LuceneFixedBitSet(length)
        val k = KuceneFixedBitSet(length)
        for (i in 0 until length) {
            if (rng.nextInt(3) == 0) {
                l.set(i)
                k.set(i)
            }
        }
        return l to k
    }

    private fun luceneScorerFromIterator(
        disi: LuceneDocIdSetIterator,
        tpi: LuceneTwoPhaseIterator? = null,
    ): LuceneScorer = object : LuceneScorer() {
        override fun docID(): Int = iterator().docID()
        override fun iterator(): LuceneDocIdSetIterator =
            if (tpi != null) LuceneTwoPhaseIterator.asDocIdSetIterator(tpi) else disi

        override fun twoPhaseIterator(): LuceneTwoPhaseIterator? = tpi
        override fun getMaxScore(upTo: Int): Float = 1f
        override fun score(): Float = 1f
    }

    private fun arrayDisiPair(docs: IntArray, cost: Long = docs.size.toLong()):
        Pair<LuceneDocIdSetIterator, KuceneDocIdSetIterator> {
        val l = object : LuceneDocIdSetIterator() {
            private var doc = -1
            private var idx = 0
            override fun docID(): Int = doc
            override fun nextDoc(): Int {
                doc = if (idx < docs.size) docs[idx++] else NO_MORE_DOCS
                return doc
            }
            override fun advance(target: Int): Int {
                while (idx < docs.size && docs[idx] < target) idx++
                doc = if (idx < docs.size) docs[idx++] else NO_MORE_DOCS
                return doc
            }
            override fun cost(): Long = cost
        }
        val k = object : AbstractDocIdSetIterator() {
            private var idx = 0
            override fun nextDoc(): Int {
                doc = if (idx < docs.size) docs[idx++] else NO_MORE_DOCS
                return doc
            }
            override fun advance(target: Int): Int {
                while (idx < docs.size && docs[idx] < target) idx++
                doc = if (idx < docs.size) docs[idx++] else NO_MORE_DOCS
                return doc
            }
            override fun cost(): Long = cost
        }
        return l to k
    }

    @Test
    fun fixedBitSetIntoArrayAndApplyMaskMatchLucene106() {
        val (lA, kA) = toPairBitSets(300, seed = 42)
        val (lB, kB) = toPairBitSets(300, seed = 99)

        val lOr = LuceneFixedBitSet(lA.bits.copyOf(), 300).apply { or(lB) }
        val kOr = KuceneFixedBitSet(kA.toLongArray(), 300).apply { or(kB) }
        assertContentEquals(lOr.bits, kOr.toLongArray())

        val lAnd = LuceneFixedBitSet(lA.bits.copyOf(), 300).apply { and(lB) }
        val kAnd = KuceneFixedBitSet(kA.toLongArray(), 300).apply { and(kB) }
        assertContentEquals(lAnd.bits, kAnd.toLongArray())

        val lXor = LuceneFixedBitSet(lA.bits.copyOf(), 300).apply { xor(lB) }
        val kXor = KuceneFixedBitSet(kA.toLongArray(), 300).apply { xor(kB) }
        assertContentEquals(lXor.bits, kXor.toLongArray())

        for ((from, to, cap) in listOf(
            Triple(0, 300, 300),
            Triple(5, 295, 300),
            Triple(64, 128, 64),
            Triple(7, 200, 11),
            Triple(65, 90, 50),
        )) {
            val lArr = IntArray(cap)
            val kArr = IntArray(cap)
            val lCount = lA.intoArray(from, to, 100, lArr)
            val kCount = kA.intoArray(from, to, 100, kArr)
            assertEquals(lCount, kCount)
            assertContentEquals(lArr, kArr)
        }

        val (lCandBase, kCandBase) = toPairBitSets(140, seed = 77)
        for (offset in listOf(0, 5, 64, 71)) {
            val lCand = LuceneFixedBitSet(lCandBase.bits.copyOf(), 140)
            val kCand = KuceneFixedBitSet(kCandBase.toLongArray(), 140)
            lA.applyMask(lCand, offset)
            kA.applyMask(kCand, offset)
            assertContentEquals(lCand.bits, kCand.toLongArray(), "applyMask mismatch for offset=$offset")
        }
    }

    @Test
    fun disiPriorityQueueMatchesLucene106() {
        val docsList = listOf(
            intArrayOf(3, 10, 20),
            intArrayOf(1, 10, 25),
            intArrayOf(3, 15, 30),
            intArrayOf(5, 10, 20),
            intArrayOf(1, 9, 30),
        )
        for (cap in listOf(2, 5)) {
            val count = minOf(cap, docsList.size)
            val lPq = LuceneDisiPriorityQueue.ofMaxSize(cap)
            val kPq = KuceneDisiPriorityQueue.ofMaxSize(cap)
            val pairs = (0 until count).map { i -> arrayDisiPair(docsList[i]) }
            val lWrappers = pairs.map { (l, _) ->
                LuceneDisiWrapper(luceneScorerFromIterator(l), false).apply { doc = iterator.nextDoc() }
            }.toTypedArray()
            val kWrappers = pairs.map { (_, k) ->
                KuceneDisiWrapper(k).apply { doc = iterator.nextDoc() }
            }.toTypedArray()

            lPq.addAll(lWrappers, 0, count)
            kPq.addAll(kWrappers, 0, count)

            val lOut = ArrayList<Int>()
            val kOut = ArrayList<Int>()
            while (lPq.size() > 0 && kPq.size() > 0) {
                assertEquals(lPq.top()!!.doc, kPq.top()!!.doc)
                assertEquals(lPq.top2()?.doc, kPq.top2()?.doc)
                var lw = lPq.topList()
                while (lw != null) {
                    lOut.add(lw.doc)
                    val nd = lw.iterator.nextDoc()
                    lw.doc = nd
                    if (nd == LuceneDocIdSetIterator.NO_MORE_DOCS) lPq.pop() else lPq.updateTop()
                    lw = lw.next
                }
                var kw = kPq.topList()
                while (kw != null) {
                    kOut.add(kw.doc)
                    val nd = kw.iterator.nextDoc()
                    kw.doc = nd
                    if (nd == KuceneDocIdSetIterator.NO_MORE_DOCS) kPq.pop() else kPq.updateTop()
                    kw = kw.next
                }
            }
            assertEquals(lOut, kOut)
        }
    }

    @Test
    fun disjunctionApproximationMatchesLucene106() {
        val specs = listOf(
            intArrayOf(0, 5, 10, 100, 4500) to 5L,
            intArrayOf(2, 5, 50, 4500) to 50L,
            intArrayOf(1, 5, 200, 4600) to 500L,
            intArrayOf(4, 10, 4500, 4700) to 2000L,
        )
        for (leadCost in listOf(1L, 10L, 100L, 5000L, Long.MAX_VALUE)) {
            val lWrappers = specs.map { (docs, c) ->
                LuceneDisiWrapper(luceneScorerFromIterator(arrayDisiPair(docs, c).first), false)
            }
            val kWrappers = specs.map { (docs, c) ->
                KuceneDisiWrapper(arrayDisiPair(docs, c).second)
            }
            val lDisj = LuceneDisjunctionDISIApproximation.of(lWrappers, leadCost)
            val kDisj = KuceneDisjunctionDISIApproximation.of(kWrappers, leadCost)
            assertEquals(lDisj.cost(), kDisj.cost())

            val lDocs = ArrayList<Int>()
            val kDocs = ArrayList<Int>()
            while (true) {
                val ld = lDisj.nextDoc()
                val kd = kDisj.nextDoc()
                assertEquals(ld, kd)
                if (ld == LuceneDocIdSetIterator.NO_MORE_DOCS) break
                lDocs.add(ld)
                kDocs.add(kd)
                assertEquals(lDisj.docIDRunEnd(), kDisj.docIDRunEnd())
            }
            assertEquals(lDocs, kDocs)

            val lArrDisj = LuceneDisjunctionDISIApproximation.of(
                specs.map { (docs, c) -> LuceneDisiWrapper(luceneScorerFromIterator(arrayDisiPair(docs, c).first), false) },
                leadCost,
            )
            val kArrDisj = KuceneDisjunctionDISIApproximation.of(
                specs.map { (docs, c) -> KuceneDisiWrapper(arrayDisiPair(docs, c).second) },
                leadCost,
            )
            assertEquals(lArrDisj.nextDoc(), kArrDisj.nextDoc())
            val lBuf = IntArray(4)
            val kBuf = IntArray(4)
            while (true) {
                val ln = lArrDisj.intoArray(5000, lBuf)
                val kn = kArrDisj.intoArray(5000, kBuf)
                assertEquals(ln, kn)
                if (ln == 0) break
                assertContentEquals(lBuf.copyOf(ln), kBuf.copyOf(kn))
            }
        }
    }

    @Test
    fun conjunctionUtilsWithTwoPhaseAndBitSetsMatchesLucene106() {
        val (lMask, kMask) = toPairBitSets(120, seed = 7)
        val approxDocs1 = intArrayOf(1, 3, 7, 15, 31, 63, 77, 100)
        val approxDocs2 = intArrayOf(3, 7, 15, 25, 31, 63, 88, 100)

        val lA1 = arrayDisiPair(approxDocs1).first
        val kA1 = arrayDisiPair(approxDocs1).second
        val lTpi = object : LuceneTwoPhaseIterator(lA1) {
            override fun matches(): Boolean = approximation().docID() % 2 == 1
            override fun matchCost(): Float = 3f
        }
        val kTpi = object : KuceneTwoPhaseIterator(kA1) {
            override fun matches(): Boolean = approximation().docID() % 2 == 1
            override fun matchCost(): Float = 3f
        }

        val lConj = LuceneConjunctionUtils.intersectIterators(
            listOf(
                LuceneTwoPhaseIterator.asDocIdSetIterator(lTpi),
                arrayDisiPair(approxDocs2).first,
                LuceneBitSetIterator(lMask, 80L),
            ),
        )
        val kConj = KuceneConjunctionUtils.intersectIterators(
            listOf(
                KuceneTwoPhaseIterator.asDocIdSetIterator(kTpi),
                arrayDisiPair(approxDocs2).second,
                KuceneBitSetIterator(kMask, 80L),
            ),
        )

        val lOut = ArrayList<Int>()
        val kOut = ArrayList<Int>()
        while (true) {
            val ld = lConj.nextDoc()
            val kd = kConj.nextDoc()
            assertEquals(ld, kd)
            if (ld == LuceneDocIdSetIterator.NO_MORE_DOCS) break
            lOut.add(ld)
            kOut.add(kd)
        }
        assertEquals(lOut, kOut)
    }
}
