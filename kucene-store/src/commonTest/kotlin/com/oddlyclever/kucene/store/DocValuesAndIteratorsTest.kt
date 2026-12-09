package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.BitSetIterator
import com.oddlyclever.kucene.store.index.ConjunctionUtils
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValues
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedDocValues
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame

class DocValuesAndIteratorsTest {

    @Test
    fun docIdSetIteratorFactoriesAndConjunctionUtilsWork() {
        val empty = DocIdSetIterator.empty()
        assertEquals(-1, empty.docID())
        assertEquals(0L, empty.cost())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, empty.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, empty.advance(0))

        val all = DocIdSetIterator.all(3)
        assertEquals(3L, all.cost())
        assertEquals(0, all.nextDoc())
        assertEquals(2, all.advance(2))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, all.nextDoc())

        val range = DocIdSetIterator.range(2, 6)
        assertEquals(4L, range.cost())
        assertEquals(2, range.nextDoc())
        assertEquals(4, range.advance(4))
        assertEquals(5, range.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, range.nextDoc())

        assertFailsWith<IllegalArgumentException> { DocIdSetIterator.all(-1) }
        assertFailsWith<IllegalArgumentException> { DocIdSetIterator.range(-1, 5) }
        assertFailsWith<IllegalArgumentException> { DocIdSetIterator.range(5, 5) }

        val b1 = FixedBitSet(10).apply { set(1); set(3); set(5); set(7) }
        val b2 = FixedBitSet(10).apply { set(3); set(5); set(9) }
        val b3 = FixedBitSet(10).apply { set(0); set(5); set(7) }
        val conj = ConjunctionUtils.intersectIterators(
            listOf(BitSetIterator(b1), BitSetIterator(b2), BitSetIterator(b3)),
        )
        assertEquals(5, conj.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, conj.nextDoc())

        assertFailsWith<IllegalArgumentException> {
            ConjunctionUtils.intersectIterators(listOf(BitSetIterator(b1)))
        }
    }

    @Test
    fun docValuesEmptyAndSingletonRoundtripsWork() {
        val eb = DocValues.emptyBinary()
        val en = DocValues.emptyNumeric()
        val es = DocValues.emptySorted()
        val esn = DocValues.emptySortedNumeric()
        val ess = DocValues.emptySortedSet()
        assertFalse(eb.advanceExact(0))
        assertFalse(en.advanceExact(0))
        assertFalse(es.advanceExact(0))
        assertFalse(esn.advanceExact(0))
        assertFalse(ess.advanceExact(0))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, en.nextDoc())

        val num = object : NumericDocValues() {
            private var cur = -1
            override fun docID() = cur
            override fun nextDoc() = if (++cur == 0) 0 else NO_MORE_DOCS.also { cur = it }
            override fun advance(target: Int) = if (target <= 0) 0.also { cur = 0 } else NO_MORE_DOCS.also { cur = it }
            override fun advanceExact(target: Int) = (target == 0).also { cur = target }
            override fun longValue() = 42L
            override fun cost() = 1L
        }
        val wrappedNum = DocValues.singleton(num)
        assertSame(num, DocValues.unwrapSingleton(wrappedNum))
        assertNull(DocValues.unwrapSingleton(esn))

        val sorted = object : SortedDocValues() {
            private var cur = -1
            override fun docID() = cur
            override fun nextDoc() = if (++cur == 0) 0 else NO_MORE_DOCS.also { cur = it }
            override fun advance(target: Int) = if (target <= 0) 0.also { cur = 0 } else NO_MORE_DOCS.also { cur = it }
            override fun advanceExact(target: Int) = (target == 0).also { cur = target }
            override fun stringValue() = "abc"
            override fun cost() = 1L
        }
        val wrappedSorted = DocValues.singleton(sorted)
        assertSame(sorted, DocValues.unwrapSingleton(wrappedSorted))
        assertNull(DocValues.unwrapSingleton(ess))
    }
}
