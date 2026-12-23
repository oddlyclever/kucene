package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.Operations
import com.oddlyclever.kucene.store.automaton.RegExp
import com.oddlyclever.kucene.store.automaton.TooComplexToDeterminizeException
import com.oddlyclever.kucene.store.index.BitSetIterator
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetBuilder
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.SparseFixedBitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StoreUtilGapClosureTest {
    @Test
    fun bitSetMatchNoBitsNextClearBitAndBitSetIteratorWork() {
        val noBits = Bits.MatchNoBits(8)
        assertEquals(8, noBits.length)
        for (i in 0 until 8) {
            assertFalse(noBits.get(i))
        }

        val fixed = FixedBitSet(140)
        fixed.set(0, 10)
        fixed.set(70, 75)
        assertEquals(10, fixed.nextClearBit(0, 140))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, fixed.nextClearBit(0, 10))
        assertEquals(75, fixed.nextClearBit(70, 140))
        assertEquals(fixed, BitSetIterator(fixed).bitSet)

        val fixedIter = BitSetIterator(fixed)
        assertSame(fixed, BitSetIterator.getFixedBitSetOrNull(fixedIter))
        assertNull(BitSetIterator.getSparseFixedBitSetOrNull(fixedIter))
        assertEquals(0, fixedIter.nextDoc())
        assertEquals(10, fixedIter.docIDRunEnd())
        val intoTarget = FixedBitSet(50)
        fixedIter.intoBitSet(10, intoTarget, 0)
        assertEquals(10, intoTarget.cardinality())
        assertEquals(70, fixedIter.docID())
    }

    @Test
    fun sparseFixedBitSetAndDocIdSetBuilderGapApisWork() {
        val sparse = SparseFixedBitSet(10_000)
        sparse.set(5)
        sparse.set(6)
        sparse.set(4100)
        assertEquals(7, sparse.nextClearBit(5))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, sparse.nextClearBit(5, 7))
        assertEquals(4101, sparse.nextClearBit(4100, 5000))

        val sparse2 = SparseFixedBitSet(10_000)
        sparse2.set(6)
        sparse2.set(8200)
        val iter2 = BitSetIterator(sparse2)
        assertSame(sparse2, BitSetIterator.getSparseFixedBitSetOrNull(iter2))
        sparse.or(iter2)
        assertTrue(sparse.get(5) && sparse.get(6) && sparse.get(4100) && sparse.get(8200))

        val dest = FixedBitSet(200)
        dest.set(0, 200)
        SparseFixedBitSet.andNotRange(sparse, 0, dest, 10, 50)
        assertFalse(dest.get(15))
        assertFalse(dest.get(16))
        assertTrue(dest.get(14))
        assertTrue(dest.get(17))

        val denseSource = FixedBitSet(5_000)
        for (i in 0 until 5_000 step 3) denseSource.set(i)
        val unionTarget = SparseFixedBitSet(5_000)
        unionTarget.or(BitSetIterator(denseSource))
        assertTrue(unionTarget.get(0) && unionTarget.get(3000) && !unionTarget.get(1))

        val builder = DocIdSetBuilder(1024)
        builder.expectMore(500L)
        val adder = builder.grow(1)
        adder.add(42)
        val built = builder.build()
        val it = built.iterator()!!
        assertEquals(42, it.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, it.nextDoc())
    }

    @Test
    fun automatonCollectionPriorityQueueUnwrappableAndIoUtilsWork() {
        val auto = Operations.union(
            listOf(
                Automata.makeString("prefix_one_end"),
                Automata.makeString("prefix_two_end"),
            ),
        )
        assertEquals("prefix_", Operations.getCommonPrefixBytesRef(auto).decodeToString())
        assertEquals("_end", Operations.getCommonSuffixBytesRef(auto).decodeToString())

        val re = RegExp("a(b|c)*")
        val wrapped = TooComplexToDeterminizeException(re, TooComplexToDeterminizeException(Automata.makeString("a"), 10))
        assertSame(re, wrapped.regExp)

        val reader = GroupVIntUtil.IntReader { idx -> idx * 10 + 3 }
        assertEquals(23, reader.read(2))

        val map = CollectionUtil.newHashMap<String, Int>(8)
        map["k"] = 1
        assertEquals(1, map["k"])
        val set = CollectionUtil.newHashSet<String>(8)
        set.add("v")
        assertTrue("v" in set)

        val pq = PriorityQueue<Int>(5) { a, b -> a < b }
        pq.add(10)
        pq.add(5)
        pq.add(20)
        assertTrue(pq.remove(10))
        assertFalse(pq.remove(99))
        assertEquals(5, pq.pop())
        assertEquals(20, pq.pop())

        val leaf = "inner"
        val middle = object : Unwrappable<String> {
            override fun unwrap(): String = leaf
        }
        val outer = object : Unwrappable<Any> {
            override fun unwrap(): Any = middle
        }
        assertSame(leaf, Unwrappable.unwrapAll(outer))

        val badClose = AutoCloseable { throw IllegalStateException("close failure") }
        val prior = IllegalArgumentException("prior")
        val combined = IOUtils.closeWhileSuppressingExceptions(prior, badClose)
        assertSame(prior, combined)
        assertEquals(1, combined!!.suppressedExceptions.size)
        assertEquals("ok", IOUtils.requireResourceNonNull("ok", "res"))
        assertFailsWith<IllegalStateException> { IOUtils.requireResourceNonNull<String>(null, "missing") }
        assertFailsWith<IllegalArgumentException> { IOUtils.rethrowAlways(IllegalArgumentException("boom")) }

        val dir = ByteBuffersDirectory()
        dir.createOutput("temp.bin", IOContext.DEFAULT).use { it.writeByte(7) }
        IOUtils.deleteFilesIfExist(dir, "temp.bin", "missing.bin")
        assertFalse("temp.bin" in dir.listAll())
        assertFalse(PrintStreamInfoStream().isSystemStream())
    }

    @Test
    fun fixedBitSetOrMaskAcrossWordBoundaries() {
        val fbs = FixedBitSet(160)
        fbs.orMask(0, 0b1011L, 4)
        fbs.orMask(60, 0b1111_0101L, 8) // crosses word 0 -> word 1 boundary
        assertTrue(fbs.get(0) && fbs.get(1) && !fbs.get(2) && fbs.get(3))
        assertTrue(fbs.get(60) && !fbs.get(61) && fbs.get(62) && !fbs.get(63))
        assertTrue(fbs.get(64) && fbs.get(65) && fbs.get(66) && fbs.get(67))
        assertEquals(9, fbs.cardinality())
        fbs.orMask(156, 0b1010L, 4)
        assertTrue(fbs.get(157) && fbs.get(159))
        assertFailsWith<IllegalArgumentException> { fbs.orMask(-1, 1L, 1) }
        assertFailsWith<IllegalArgumentException> { fbs.orMask(158, 1L, 4) }
    }
}
