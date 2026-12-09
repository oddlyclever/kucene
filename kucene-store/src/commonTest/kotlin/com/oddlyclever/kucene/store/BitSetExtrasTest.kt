package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.BitDocIdSet
import com.oddlyclever.kucene.store.index.BitSetIterator
import com.oddlyclever.kucene.store.index.DocIdSet
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class BitSetExtrasTest {

    @Test
    fun fixedBitSetPrevSetBitBoundedNextSetBitAndIteratorWorkAcrossWords() {
        val bits = FixedBitSet(140).apply {
            set(0)
            set(5)
            set(63)
            set(64)
            set(130)
        }

        // prevSetBit across word boundaries
        assertEquals(-1, bits.prevSetBit(-1))
        assertEquals(0, bits.prevSetBit(0))
        assertEquals(0, bits.prevSetBit(4))
        assertEquals(5, bits.prevSetBit(5))
        assertEquals(5, bits.prevSetBit(62))
        assertEquals(63, bits.prevSetBit(63))
        assertEquals(64, bits.prevSetBit(64))
        assertEquals(64, bits.prevSetBit(129))
        assertEquals(130, bits.prevSetBit(130))
        assertEquals(130, bits.prevSetBit(500))

        // bounded nextSetBit(startIndex, upperBound)
        assertEquals(0, bits.nextSetBit(0, 1))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, bits.nextSetBit(1, 5))
        assertEquals(5, bits.nextSetBit(1, 6))
        assertEquals(63, bits.nextSetBit(63, 64))
        assertEquals(64, bits.nextSetBit(64, 130))
        assertEquals(130, bits.nextSetBit(65, 131))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, bits.nextSetBit(131, 140))

        // BitSetIterator nextDoc & advance
        val it = BitSetIterator(bits)
        assertEquals(-1, it.docID())
        assertEquals(5L, it.cost())
        assertEquals(0, it.nextDoc())
        assertEquals(5, it.nextDoc())
        assertEquals(64, it.advance(64))
        assertEquals(130, it.advance(100))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, it.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, it.advance(10))

        val empty = BitSetIterator(FixedBitSet(64))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, empty.nextDoc())
    }

    @Test
    fun docIdSetEmptyAllAndBitDocIdSetContract() {
        val emptyIt = assertNotNull(DocIdSet.EMPTY.iterator())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, emptyIt.nextDoc())
        assertNull(DocIdSet.EMPTY.bits())

        assertFailsWith<IllegalArgumentException> { DocIdSet.all(-1) }
        val all = DocIdSet.all(4)
        val allBits = assertNotNull(all.bits())
        assertEquals(4, allBits.length)
        assertTrue(allBits.get(0))
        assertTrue(allBits.get(3))
        val allIt = assertNotNull(all.iterator())
        assertEquals(listOf(0, 1, 2, 3), buildList {
            while (true) {
                val d = allIt.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                add(d)
            }
        })

        val fbs = FixedBitSet(10).apply { set(2); set(7); set(9) }
        assertFailsWith<IllegalArgumentException> { BitDocIdSet(fbs, -1L) }
        val bitDocIdSet = BitDocIdSet(fbs)
        assertSame(fbs, bitDocIdSet.bits())
        assertFalse(bitDocIdSet.bits()!!.get(1))
        assertTrue(bitDocIdSet.bits()!!.get(7))
        val it = bitDocIdSet.iterator()
        assertEquals(3L, it.cost())
        assertEquals(listOf(2, 7, 9), buildList {
            while (true) {
                val d = it.nextDoc()
                if (d == DocIdSetIterator.NO_MORE_DOCS) break
                add(d)
            }
        })
    }
}
