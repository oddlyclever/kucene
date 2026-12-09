package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.DenseLiveDocs
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.SparseFixedBitSet
import com.oddlyclever.kucene.store.index.SparseLiveDocs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LiveDocsAndCollectionHelpersTest {
    @Test
    fun denseAndSparseLiveDocsBehavior() {
        val denseBits = FixedBitSet(10)
        denseBits.set(0, 8)
        denseBits.clear(2)
        denseBits.clear(5)
        val dense = DenseLiveDocs.builder(denseBits, 8).build()
        assertEquals(8, dense.length)
        assertEquals(2, dense.deletedCount())
        assertTrue(dense.get(0))
        assertFalse(dense.get(2))

        val liveIter = dense.liveDocsIterator()
        val liveList = ArrayList<Int>()
        while (true) {
            val d = liveIter.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            liveList += d
        }
        assertContentEquals(intArrayOf(0, 1, 3, 4, 6, 7), liveList.toIntArray())

        val delIter = dense.deletedDocsIterator()
        val delList = ArrayList<Int>()
        while (true) {
            val d = delIter.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            delList += d
        }
        assertContentEquals(intArrayOf(2, 5), delList.toIntArray())

        val mask = FixedBitSet(8)
        mask.set(1)
        mask.set(2)
        mask.set(5)
        mask.set(6)
        dense.applyMask(mask, 0)
        assertTrue(mask.get(1))
        assertFalse(mask.get(2))
        assertFalse(mask.get(5))
        assertTrue(mask.get(6))

        val outOfBoundsMask = FixedBitSet(8).apply { set(7) }
        assertFailsWith<IllegalArgumentException> { dense.applyMask(outOfBoundsMask, 2) }
        assertFailsWith<IllegalArgumentException> { DenseLiveDocs.builder(denseBits, 8).withDeletedCount(1).build() }

        val sparseDeleted = SparseFixedBitSet(10)
        sparseDeleted.set(2)
        sparseDeleted.set(5)
        val sparse = SparseLiveDocs.builder(sparseDeleted, 8).withDeletedCount(2).build()
        assertEquals(2, sparse.deletedCount())
        for (doc in 0 until 8) {
            assertEquals(dense.get(doc), sparse.get(doc))
        }
        val mask2 = FixedBitSet(8).apply {
            set(1)
            set(2)
            set(5)
            set(6)
        }
        sparse.applyMask(mask2, 0)
        assertContentEquals(mask.toLongArray(), mask2.toLongArray())
    }

    @Test
    fun mergedIteratorMapOfSetsSetOnceRefCountAndFilterIterator() {
        val mDedup = MergedIterator(
            listOf(1, 3, 5, 7).iterator(),
            listOf(2, 3, 6, 7).iterator(),
            emptyList<Int>().iterator(),
        )
        assertEquals(listOf(1, 2, 3, 5, 6, 7), mDedup.asSequence().toList())
        assertFailsWith<NoSuchElementException> { mDedup.next() }

        val mAll = MergedIterator(
            false,
            listOf(1, 3).iterator(),
            listOf(1, 2, 3).iterator(),
        )
        assertEquals(listOf(1, 1, 2, 3, 3), mAll.asSequence().toList())

        val map = MapOfSets<String, Int>(HashMap())
        assertEquals(1, map.put("a", 10))
        assertEquals(1, map.put("a", 10))
        assertEquals(3, map.putAll("a", listOf(20, 30, 10)))
        assertEquals<Set<Int>?>(setOf(10, 20, 30), map.getMap()["a"])

        val once = SetOnce<String>()
        assertNull(once.get())
        assertTrue(once.trySet("first"))
        assertFalse(once.trySet("second"))
        assertEquals("first", once.get())
        assertFailsWith<SetOnce.AlreadySetException> { once.set("third") }
        assertEquals("preset", SetOnce("preset").get())

        var released = 0
        val rc = object : RefCount<String>("resource") {
            override fun release() {
                released++
            }
        }
        assertEquals(1, rc.getRefCount())
        rc.incRef()
        assertEquals(2, rc.getRefCount())
        rc.decRef()
        assertEquals(0, released)
        rc.decRef()
        assertEquals(1, released)
        assertEquals(0, rc.getRefCount())
        assertFailsWith<IllegalStateException> { rc.incRef() }
        assertFailsWith<IllegalStateException> { rc.decRef() }

        val evens = object : FilterIterator<Number, Int>(listOf(1, 2, 3, 4, 5).iterator()) {
            override fun predicateFunction(item: Int): Boolean = item % 2 == 0
        }
        assertEquals(listOf<Number>(2, 4), evens.asSequence().toList())
        assertFailsWith<NoSuchElementException> { evens.next() }
    }
}
