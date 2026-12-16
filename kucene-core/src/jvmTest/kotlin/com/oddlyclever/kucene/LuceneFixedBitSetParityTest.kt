package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** `FixedBitSet` operations added for issue #3 behave as Lucene 10.6's do, on random sets. */
class LuceneFixedBitSetParityTest {
    private fun pair(random: Random, numBits: Int, density: Double): Pair<FixedBitSet, LuceneFixedBitSet> {
        val k = FixedBitSet(numBits)
        val l = LuceneFixedBitSet(numBits)
        for (i in 0 until numBits) if (random.nextDouble() < density) {
            k.set(i)
            l.set(i)
        }
        return k to l
    }

    private fun same(k: FixedBitSet, l: LuceneFixedBitSet, label: String) {
        assertEquals(l.length(), k.numBits, label)
        for (i in 0 until l.length()) assertEquals(l.get(i), k.get(i), "$label bit $i")
    }

    @Test
    fun operationsMatchLucene() {
        val random = Random(3)
        repeat(200) { round ->
            val n1 = 1 + random.nextInt(300)
            val n2 = 1 + random.nextInt(300)
            val d = listOf(0.0, 0.05, 0.5, 0.95, 1.0).random(random)
            val (ka, la) = pair(random, n1, d)
            val (kb, lb) = pair(random, n2, listOf(0.0, 0.3, 0.9).random(random))
            assertEquals(LuceneFixedBitSet.intersectionCount(la, lb), FixedBitSet.intersectionCount(ka, kb), "intersectionCount $round")
            assertEquals(LuceneFixedBitSet.unionCount(la, lb), FixedBitSet.unionCount(ka, kb), "unionCount $round")
            assertEquals(LuceneFixedBitSet.andNotCount(la, lb), FixedBitSet.andNotCount(ka, kb), "andNotCount $round")
            assertEquals(la.intersects(lb), ka.intersects(kb), "intersects $round")
            assertEquals(la.scanIsEmpty(), ka.scanIsEmpty(), "scanIsEmpty $round")
            for (i in 0 until n1) {
                val lNext = la.nextClearBit(i)
                assertEquals(lNext, ka.nextClearBit(i), "nextClearBit($i) $round")
                val upper = i + 1 + random.nextInt(n1 - i)
                assertEquals(la.nextClearBit(i, upper), ka.nextClearBit(i, upper), "nextClearBit($i,$upper) $round")
            }
            val idx = random.nextInt(n1)
            assertEquals(la.getAndClear(idx), ka.getAndClear(idx), "getAndClear $round")
            same(ka, la, "after getAndClear $round")

            val (kc, lc) = pair(random, n1, 0.5)
            kc.andNot(kb)
            lc.andNot(lb)
            same(kc, lc, "andNot $round")

            val len = random.nextInt(minOf(n1, n2) + 1)
            val sFrom = random.nextInt(n2 - len + 1)
            val dFrom = random.nextInt(n1 - len + 1)
            val (kd, ld) = pair(random, n1, 0.2)
            FixedBitSet.orRange(kb, sFrom, kd, dFrom, len)
            LuceneFixedBitSet.orRange(lb, sFrom, ld, dFrom, len)
            same(kd, ld, "orRange $round")

            val desired = random.nextInt(600)
            val kg = FixedBitSet.ensureCapacity(ka, desired)
            val lg = LuceneFixedBitSet.ensureCapacity(la, desired)
            same(kg, lg, "ensureCapacity $round")
            same(FixedBitSet.copyOf(ka.asReadOnlyBits()), LuceneFixedBitSet.copyOf(la.asReadOnlyBits()), "copyOf $round")
            assertEquals(LuceneFixedBitSet.bits2words(n1), FixedBitSet.bits2words(n1))
        }
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, FixedBitSet(64).apply { set(0, 64) }.nextClearBit(0))
    }
}
