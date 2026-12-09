package com.oddlyclever.kucene.store.index

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocIdSetsAndSparseBitSetTest {

    private fun collectAll(iter: DocIdSetIterator?): List<Int> {
        if (iter == null) return emptyList()
        val out = ArrayList<Int>()
        while (true) {
            val d = iter.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            out.add(d)
        }
        return out
    }

    @Test
    fun bitSetOfAndFixedBitSetRangeOperationsWork() {
        val sparse = BitSet.of(IntArrayDocIdSet(intArrayOf(10, 500, 9000, DocIdSetIterator.NO_MORE_DOCS), 3).iterator(), 20_000)
        assertTrue(sparse is SparseFixedBitSet)
        assertEquals(3, sparse.cardinality())
        assertTrue(sparse.get(500))
        assertFalse(sparse.get(501))

        val dense = BitSet.of(DocIdSetIterator.range(0, 100), 100)
        assertTrue(dense is FixedBitSet)
        assertEquals(100, dense.cardinality())

        val fbs = dense as FixedBitSet
        assertTrue(fbs.getAndSet(42))
        fbs.clear(10, 30)
        assertEquals(80, fbs.cardinality())
        assertFalse(fbs.get(15))
        assertTrue(fbs.get(30))

        fbs.flip(15, 20)
        assertEquals(85, fbs.cardinality())
        assertTrue(fbs.get(17))

        fbs.set(20, 30)
        assertEquals(95, fbs.cardinality())
        fbs.clear()
        assertEquals(0, fbs.cardinality())

        val bi = BitSetIterator(SparseFixedBitSet(100).apply { set(3); set(77) })
        assertEquals(listOf(3, 77), collectAll(bi))
        val bds = BitDocIdSet(SparseFixedBitSet(100).apply { set(4); set(19) })
        assertEquals(listOf(4, 19), collectAll(bds.iterator()))
        assertTrue(bds.bits()!!.get(19))
    }

    @Test
    fun sparseFixedBitSetCoversBlocksRangesAndCursors() {
        val sbs = SparseFixedBitSet(20_000)
        assertFalse(sbs.getAndSet(5))
        assertTrue(sbs.getAndSet(5))
        assertFalse(sbs.getAndSet(4096))
        assertFalse(sbs.getAndSet(8193))
        sbs.set(100, 260)
        assertEquals(163, sbs.cardinality())
        assertTrue(sbs.approximateCardinality() > 0)

        assertEquals(5, sbs.nextSetBit(0))
        assertEquals(100, sbs.nextSetBit(6))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, sbs.nextSetBit(6, 100))
        assertEquals(100, sbs.nextSetBit(6, 101))
        assertEquals(8193, sbs.nextSetBit(5000))
        assertEquals(-1, sbs.nextSetBit(8194))

        assertEquals(8193, sbs.prevSetBit(19_999))
        assertEquals(4096, sbs.prevSetBit(8192))
        assertEquals(5, sbs.prevSetBit(99))
        assertEquals(-1, sbs.prevSetBit(4))
        assertEquals(-1, sbs.prevSetBit(-1))

        sbs.clear(105, 4100)
        assertEquals(listOf(5, 100, 101, 102, 103, 104, 8193), collectAll(BitSetIterator(sbs)))

        sbs.clear(5)
        assertFalse(sbs.get(5))
        sbs.clear()
        assertEquals(0, sbs.cardinality())
        assertEquals(-1, sbs.nextSetBit(0))
    }

    @Test
    fun intArrayNotAndRoaringDocIdSetsWorkAcrossEncodings() {
        val arrSet = IntArrayDocIdSet(intArrayOf(2, 7, 15, 100, DocIdSetIterator.NO_MORE_DOCS), 4)
        assertEquals(listOf(2, 7, 15, 100), collectAll(arrSet.iterator()))
        val it = arrSet.iterator()
        assertEquals(15, it.advance(10))
        assertEquals(100, it.advance(100))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, it.advance(101))

        val notSet = NotDocIdSet(6, IntArrayDocIdSet(intArrayOf(0, 2, 5, DocIdSetIterator.NO_MORE_DOCS), 3))
        assertNull(notSet.bits())
        assertEquals(listOf(1, 3, 4), collectAll(notSet.iterator()))
        val nIt = notSet.iterator()
        assertEquals(3, nIt.advance(2))

        val backingFbs = FixedBitSet(5).apply { set(1); set(3) }
        val notWithBits = NotDocIdSet(5, BitDocIdSet(backingFbs))
        assertNotNull(notWithBits.bits())
        assertTrue(notWithBits.bits()!!.get(0))
        assertFalse(notWithBits.bits()!!.get(1))

        // RoaringDocIdSet covering empty, range, sparse, dense bitset, super-dense NOT, and full blocks
        val bEmpty = RoaringDocIdSet.Builder(100).build()
        assertEquals(0, bEmpty.cardinality())
        assertNull(bEmpty.iterator())

        val block = 1 shl 16
        val rb = RoaringDocIdSet.Builder(6 * block)
        // Block 0: contiguous range [10, 20)
        rb.add(10, 20)
        // Block 1: sparse < 4096
        rb.add(block + 5).add(block + 500)
        // Block 2: dense > 4096 (5000 even docs)
        for (i in 0 until 5000) rb.add(2 * block + i * 2)
        // Block 3: super-dense NOT (65536 - 10 docs)
        rb.add(3 * block, 3 * block + 60_000)
        rb.add(3 * block + 60_010, 4 * block)
        // Block 4: skipped/empty
        // Block 5: full block (65536 docs)
        rb.add(5 * block, 6 * block)

        val roaring = rb.build()
        val expectedCard = 10 + 2 + 5000 + (block - 10) + block
        assertEquals(expectedCard, roaring.cardinality())

        val rIter = roaring.iterator()!!
        assertEquals(10, rIter.advance(0))
        assertEquals(block + 5, rIter.advance(20))
        assertEquals(2 * block + 100, rIter.advance(2 * block + 99))
        assertEquals(3 * block + 60_010, rIter.advance(3 * block + 60_000))
        // Cross empty Block 4 straight into Block 5
        assertEquals(5 * block, rIter.advance(4 * block + 100))

        assertFailsWith<IllegalArgumentException> {
            RoaringDocIdSet.Builder(100).add(5).add(5)
        }
    }

    @Test
    fun docIdSetBuilderHandlesEmptySparseDeduplicationAndDenseUpgrade() {
        assertEquals(emptyList(), collectAll(DocIdSetBuilder(100).build().iterator()))

        // Sparse path: unsorted & duplicate doc IDs across grow batches
        val sparseBuilder = DocIdSetBuilder(10_000)
        val a1 = sparseBuilder.grow(4)
        a1.add(intArrayOf(500, 10, 500, 20))
        val a2 = sparseBuilder.grow(2)
        a2.add(5)
        a2.add(10)
        val sparseBuilt = sparseBuilder.build()
        assertTrue(sparseBuilt is IntArrayDocIdSet)
        assertEquals(listOf(5, 10, 20, 500), collectAll(sparseBuilt.iterator()))

        // Dense upgrade path: > maxDoc ushr 7 (e.g. > 7 for maxDoc = 1000)
        val denseBuilder = DocIdSetBuilder(1_000)
        denseBuilder.add(DocIdSetIterator.range(10, 60))
        denseBuilder.grow(2).apply {
            add(5)
            add(500)
        }
        val denseBuilt = denseBuilder.build()
        assertTrue(denseBuilt is BitDocIdSet)
        assertEquals((listOf(5) + (10 until 60).toList() + listOf(500)), collectAll(denseBuilt.iterator()))
    }
}
