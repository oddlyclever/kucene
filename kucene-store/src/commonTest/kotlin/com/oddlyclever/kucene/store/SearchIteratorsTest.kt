package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.AbstractDocIdSetIterator
import com.oddlyclever.kucene.store.index.BitSet
import com.oddlyclever.kucene.store.index.BitSetIterator
import com.oddlyclever.kucene.store.index.ConjunctionUtils
import com.oddlyclever.kucene.store.index.DisiPriorityQueue
import com.oddlyclever.kucene.store.index.DisiWrapper
import com.oddlyclever.kucene.store.index.DisjunctionDISIApproximation
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.SparseFixedBitSet
import com.oddlyclever.kucene.store.index.TwoPhaseIterator
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SearchIteratorsTest {

    private fun intArrayIterator(vararg docs: Int, cost: Long = docs.size.toLong()): DocIdSetIterator =
        object : AbstractDocIdSetIterator() {
            private var idx = 0

            override fun nextDoc(): Int {
                doc = if (idx < docs.size) docs[idx++] else NO_MORE_DOCS
                return doc
            }

            override fun advance(target: Int): Int {
                while (idx < docs.size && docs[idx] < target) {
                    idx++
                }
                doc = if (idx < docs.size) docs[idx++] else NO_MORE_DOCS
                return doc
            }

            override fun cost(): Long = cost
        }

    @Test
    fun fixedBitSetBulkOpsApplyMaskAndIntoArray() {
        val a = FixedBitSet(140)
        val b = FixedBitSet(140)
        a.set(1)
        a.set(63)
        a.set(64)
        a.set(130)
        b.set(1)
        b.set(64)
        b.set(100)

        val orCopy = FixedBitSet(a.toLongArray(), 140).apply { or(b) }
        assertTrue(orCopy.get(1) && orCopy.get(63) && orCopy.get(64) && orCopy.get(100) && orCopy.get(130))

        val andCopy = FixedBitSet(a.toLongArray(), 140).apply { and(b) }
        assertEquals(2, andCopy.cardinality())
        assertTrue(andCopy.get(1) && andCopy.get(64))

        val xorCopy = FixedBitSet(a.toLongArray(), 140).apply { xor(b) }
        assertTrue(!xorCopy.get(1) && xorCopy.get(63) && !xorCopy.get(64) && xorCopy.get(100) && xorCopy.get(130))

        val extracted = IntArray(10)
        val count = a.intoArray(1, 131, 1000, extracted)
        assertEquals(4, count)
        assertContentEquals(intArrayOf(1001, 1063, 1064, 1130), extracted.copyOf(count))

        val capped = IntArray(2)
        assertEquals(2, a.intoArray(1, 131, 0, capped))
        assertContentEquals(intArrayOf(1, 63), capped)

        val visited = ArrayList<Int>()
        a.forEach(1, 131, 10) { visited.add(it) }
        assertEquals(listOf(11, 73, 74, 140), visited)

        val mask = FixedBitSet(100).apply {
            set(12)
            set(65)
            set(90)
        }
        val target = FixedBitSet(32).apply {
            set(2)
            set(10)
            set(30)
        }
        mask.applyMask(target, 10)
        assertTrue(target.get(2))
        assertFalse(target.get(10))
        assertFalse(target.get(30))

        val oobTarget = FixedBitSet(20).apply { set(15) }
        assertFailsWith<IllegalArgumentException> { mask.applyMask(oobTarget, 90) }

        val sparseMask: BitSet = SparseFixedBitSet(100).apply { set(15) }
        val target2 = FixedBitSet(20).apply {
            set(5)
            set(6)
        }
        sparseMask.applyMask(target2, 10)
        assertTrue(target2.get(5))
        assertFalse(target2.get(6))
    }

    @Test
    fun docIdSetIteratorAndTwoPhaseIteratorBehavior() {
        val range = DocIdSetIterator.range(10, 20)
        assertEquals(10, range.nextDoc())
        assertEquals(20, range.docIDRunEnd())
        val out = IntArray(4)
        assertEquals(4, range.intoArray(20, out))
        assertContentEquals(intArrayOf(10, 11, 12, 13), out)
        assertEquals(14, range.docID())

        val bs = FixedBitSet(16)
        range.intoBitSet(18, bs, 10)
        for (i in 4 until 8) assertTrue(bs.get(i))
        assertEquals(18, range.docID())

        val tpi = object : TwoPhaseIterator(intArrayIterator(1, 2, 3, 4, 5, 6)) {
            override fun matches(): Boolean = approximation().docID() % 2 == 0
            override fun matchCost(): Float = 2.5f
        }
        val wrapped = TwoPhaseIterator.asDocIdSetIterator(tpi)
        assertSame(tpi, TwoPhaseIterator.unwrap(wrapped))
        assertNull(TwoPhaseIterator.unwrap(intArrayIterator(1)))

        val matched = ArrayList<Int>()
        var d = wrapped.nextDoc()
        while (d != DocIdSetIterator.NO_MORE_DOCS) {
            matched.add(d)
            d = wrapped.nextDoc()
        }
        assertEquals(listOf(2, 4, 6), matched)

        val tpiMask = object : TwoPhaseIterator(intArrayIterator(2, 4, 5, 6)) {
            override fun matches(): Boolean = approximation().docID() != 4
            override fun matchCost(): Float = 1f
        }
        val candidate = FixedBitSet(10).apply {
            set(2)
            set(3)
            set(4)
            set(6)
        }
        tpiMask.applyMask(7, candidate, 0)
        assertTrue(candidate.get(2))
        assertFalse(candidate.get(3))
        assertFalse(candidate.get(4))
        assertTrue(candidate.get(6))
    }

    @Test
    fun disiPriorityQueue2AndNOrdering() {
        val pq2 = DisiPriorityQueue.ofMaxSize(2)
        val w1 = DisiWrapper(intArrayIterator(1)).apply { doc = 10 }
        val w2 = DisiWrapper(intArrayIterator(2)).apply { doc = 5 }
        val w3 = DisiWrapper(intArrayIterator(3)).apply { doc = 5 }
        assertSame(w1, pq2.add(w1))
        assertSame(w2, pq2.add(w2))
        assertSame(w1, pq2.top2())
        assertEquals(2, pq2.size())
        assertFailsWith<IllegalStateException> { pq2.add(w3) }

        w2.doc = 10
        pq2.updateTop()
        var ties = 0
        var cur = pq2.topList()
        while (cur != null) {
            assertEquals(10, cur.doc)
            ties++
            cur = cur.next
        }
        assertEquals(2, ties)
        assertSame(w2, pq2.pop())
        assertEquals(1, pq2.size())
        pq2.clear()
        assertEquals(0, pq2.size())

        val pqN = DisiPriorityQueue.ofMaxSize(5)
        val wrappers = Array(5) { idx ->
            DisiWrapper(intArrayIterator(idx)).apply { doc = 20 - idx }
        }
        pqN.addAll(wrappers, 0, wrappers.size)
        assertEquals(5, pqN.size())
        assertEquals(16, pqN.top()!!.doc)
        assertEquals(17, pqN.top2()!!.doc)

        wrappers[4].doc = 17
        pqN.updateTop()
        val tied = ArrayList<Int>()
        var node = pqN.topList()
        while (node != null) {
            tied.add(node.doc)
            node = node.next
        }
        assertEquals(listOf(17, 17), tied)
        assertEquals(17, pqN.pop()!!.doc)
        assertEquals(17, pqN.pop()!!.doc)
        assertEquals(18, pqN.pop()!!.doc)
        pqN.clear()
        assertEquals(0, pqN.size())
    }

    @Test
    fun disjunctionApproximationAndConjunctionUtils() {
        val wA = DisiWrapper(intArrayIterator(1, 5, 10, cost = 3))
        val wB = DisiWrapper(intArrayIterator(2, 5, 20, cost = 100))
        val wC = DisiWrapper(intArrayIterator(3, 5, 30, cost = 200))
        val disjSmallLead = DisjunctionDISIApproximation.of(listOf(wA, wB, wC), leadCost = 10L)
        assertEquals(303L, disjSmallLead.cost())

        val disjDocs = ArrayList<Int>()
        var doc = disjSmallLead.nextDoc()
        while (doc != DocIdSetIterator.NO_MORE_DOCS) {
            disjDocs.add(doc)
            doc = disjSmallLead.nextDoc()
        }
        assertEquals(listOf(1, 2, 3, 5, 10, 20, 30), disjDocs)

        val arr = IntArray(16)
        val disjArray = DisjunctionDISIApproximation.of(
            listOf(
                DisiWrapper(DocIdSetIterator.range(0, 5000)),
                DisiWrapper(intArrayIterator(4999, 5005, cost = 2)),
            ),
            leadCost = 10L,
        )
        assertEquals(0, disjArray.nextDoc())
        val loaded = disjArray.intoArray(5010, arr)
        assertEquals(16, loaded)
        assertContentEquals(IntArray(16) { it }, arr)

        val evalOrder = ArrayList<String>()
        val expensiveTpi = object : TwoPhaseIterator(intArrayIterator(1, 2, 4, 6)) {
            override fun matches(): Boolean {
                evalOrder.add("expensive:${approximation().docID()}")
                return approximation().docID() == 4 || approximation().docID() == 6
            }

            override fun matchCost(): Float = 100f
        }
        val cheapTpi = object : TwoPhaseIterator(intArrayIterator(2, 3, 4, 6)) {
            override fun matches(): Boolean {
                evalOrder.add("cheap:${approximation().docID()}")
                return approximation().docID() == 4
            }

            override fun matchCost(): Float = 2f
        }
        val bs = FixedBitSet(10).apply {
            set(2)
            set(4)
            set(6)
        }
        val conj = ConjunctionUtils.intersectIterators(
            listOf(
                TwoPhaseIterator.asDocIdSetIterator(expensiveTpi),
                ConjunctionUtils.intersectIterators(
                    listOf(
                        TwoPhaseIterator.asDocIdSetIterator(cheapTpi),
                        BitSetIterator(bs, costValue = 9L),
                    ),
                ),
            ),
        )
        val out = ArrayList<Int>()
        var cd = conj.nextDoc()
        while (cd != DocIdSetIterator.NO_MORE_DOCS) {
            out.add(cd)
            cd = conj.nextDoc()
        }
        assertEquals(listOf(4), out)
        assertEquals(listOf("cheap:2", "cheap:4", "expensive:4", "cheap:6"), evalOrder)

        val misA = intArrayIterator(1, 2).also { it.nextDoc() }
        val misB = intArrayIterator(1, 2)
        assertFailsWith<IllegalArgumentException> {
            ConjunctionUtils.createConjunction(listOf(misA, misB), emptyList())
        }
    }
}
