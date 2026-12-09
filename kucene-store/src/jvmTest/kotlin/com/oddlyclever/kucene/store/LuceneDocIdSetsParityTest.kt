package com.oddlyclever.kucene.store.index

import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.util.BitSet as LuceneBitSet
import org.apache.lucene.util.DocIdSetBuilder as LuceneDocIdSetBuilder
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import org.apache.lucene.util.NotDocIdSet as LuceneNotDocIdSet
import org.apache.lucene.util.RoaringDocIdSet as LuceneRoaringDocIdSet
import org.apache.lucene.util.SparseFixedBitSet as LuceneSparseFixedBitSet
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneDocIdSetsParityTest {

    private fun drainKucene(iter: DocIdSetIterator?): List<Int> {
        if (iter == null) return emptyList()
        val out = ArrayList<Int>()
        while (true) {
            val d = iter.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            out.add(d)
        }
        return out
    }

    private fun drainLucene(iter: LuceneDocIdSetIterator?): List<Int> {
        if (iter == null) return emptyList()
        val out = ArrayList<Int>()
        while (true) {
            val d = iter.nextDoc()
            if (d == LuceneDocIdSetIterator.NO_MORE_DOCS) break
            out.add(d)
        }
        return out
    }

    @Test
    fun sparseFixedBitSetAndNotDocIdSetMatchLucene106() {
        val len = 16_384
        val kSbs = SparseFixedBitSet(len)
        val lSbs = LuceneSparseFixedBitSet(len)

        val singles = listOf(0, 7, 63, 64, 4095, 4096, 8199, 16_383)
        for (i in singles) {
            kSbs.set(i)
            lSbs.set(i)
        }
        kSbs.set(500, 650)
        lSbs.set(500, 650)
        kSbs.clear(550, 600)
        lSbs.clear(550, 600)

        assertEquals(lSbs.cardinality(), kSbs.cardinality())
        for (probe in listOf(0, 1, 7, 63, 64, 500, 560, 649, 4095, 4096, 8199, 12_000, 16_383)) {
            assertEquals(lSbs.get(probe), kSbs.get(probe), "get($probe)")
            val lNext = lSbs.nextSetBit(probe).let { if (it == LuceneDocIdSetIterator.NO_MORE_DOCS) -1 else it }
            assertEquals(lNext, kSbs.nextSetBit(probe), "nextSetBit($probe)")
            assertEquals(lSbs.prevSetBit(probe), kSbs.prevSetBit(probe), "prevSetBit($probe)")
        }
        assertEquals(lSbs.nextSetBit(100, 640), kSbs.nextSetBit(100, 640))
        assertEquals(lSbs.nextSetBit(550, 600), kSbs.nextSetBit(550, 600))

        // BitSet.of parity
        val kOf = BitSet.of(DocIdSetIterator.range(10, 30), 10_000)
        val lOf = LuceneBitSet.of(LuceneDocIdSetIterator.range(10, 30), 10_000)
        assertEquals(lOf is LuceneSparseFixedBitSet, kOf is SparseFixedBitSet)
        assertEquals(lOf.cardinality(), kOf.cardinality())

        // NotDocIdSet parity
        val innerBitsK = FixedBitSet(20).apply { set(0); set(5); set(6); set(19) }
        val innerBitsL = LuceneFixedBitSet(20).apply { set(0); set(5); set(6); set(19) }
        val kNot = NotDocIdSet(20, BitDocIdSet(innerBitsK))
        val lNot = LuceneNotDocIdSet(20, org.apache.lucene.util.BitDocIdSet(innerBitsL))
        assertEquals(drainLucene(lNot.iterator()), drainKucene(kNot.iterator()))

        val kNotIt = kNot.iterator()
        val lNotIt = lNot.iterator()
        for (target in listOf(0, 5, 11, 19, 25)) {
            assertEquals(lNotIt.advance(target), kNotIt.advance(target), "NotDocIdSet.advance($target)")
        }
    }

    @Test
    fun roaringDocIdSetAndDocIdSetBuilderMatchLucene106() {
        val block = 1 shl 16
        val maxDoc = 4 * block

        val kb = RoaringDocIdSet.Builder(maxDoc)
        val lb = LuceneRoaringDocIdSet.Builder(maxDoc)

        // Block 0: contiguous range
        kb.add(100, 350)
        lb.add(100, 350)
        // Block 1: sparse
        for (d in listOf(block + 1, block + 333, block + 12_345)) {
            kb.add(d)
            lb.add(d)
        }
        // Block 2: dense + super-dense NOT test on block 3
        for (d in 0 until 5_000) {
            kb.add(2 * block + d * 3)
            lb.add(2 * block + d * 3)
        }
        kb.add(3 * block, 4 * block - 5)
        lb.add(3 * block, 4 * block - 5)

        val kr = kb.build()
        val lr = lb.build()
        assertEquals(lr.cardinality(), kr.cardinality())
        assertEquals(drainLucene(lr.iterator()), drainKucene(kr.iterator()))

        val kIt = kr.iterator()!!
        val lIt = lr.iterator()!!
        for (target in listOf(50, 200, block + 10, 2 * block + 100, 3 * block + 1000, maxDoc + 10)) {
            assertEquals(lIt.advance(target), kIt.advance(target), "Roaring.advance($target)")
        }

        // DocIdSetBuilder dense path parity
        val kDsb = DocIdSetBuilder(1024)
        val lDsb = LuceneDocIdSetBuilder(1024)
        val batch = intArrayOf(500, 12, 500, 3, 999, 100, 101, 102, 103, 104, 105, 106, 107)
        val kAdder = kDsb.grow(batch.size)
        val lAdder = lDsb.grow(batch.size)
        for (d in batch) {
            kAdder.add(d)
            lAdder.add(d)
        }
        assertEquals(drainLucene(lDsb.build().iterator()), drainKucene(kDsb.build().iterator()))
    }
}
