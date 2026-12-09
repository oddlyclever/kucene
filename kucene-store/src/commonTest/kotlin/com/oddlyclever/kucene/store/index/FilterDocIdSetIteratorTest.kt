package com.oddlyclever.kucene.store.index

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class FilterDocIdSetIteratorTest {

    private class ArrayDocIdSetIterator(private val docs: IntArray) : DocIdSetIterator() {
        private var index = -1

        override fun docID(): Int = when {
            index < 0 -> -1
            index >= docs.size -> NO_MORE_DOCS
            else -> docs[index]
        }

        override fun nextDoc(): Int {
            index++
            return docID()
        }

        override fun advance(target: Int): Int {
            if (index < 0) index = 0
            while (index < docs.size && docs[index] < target) {
                index++
            }
            return docID()
        }

        override fun cost(): Long = docs.size.toLong()
    }

    @Test
    fun filterDocIdSetIteratorDelegatesAllMethods() {
        val delegate = ArrayDocIdSetIterator(intArrayOf(2, 5, 9))
        val wrapper = FilterDocIdSetIterator(delegate)

        assertSame(delegate, wrapper.getDelegate())
        assertEquals(-1, wrapper.docID())
        assertEquals(3L, wrapper.cost())
        assertEquals(2, wrapper.nextDoc())
        assertEquals(2, wrapper.docID())
        assertEquals(9, wrapper.advance(6))
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, wrapper.nextDoc())
    }

    @Test
    fun filteredDocIdSetIteratorFiltersNextDocAndAdvance() {
        val delegate = ArrayDocIdSetIterator(intArrayOf(1, 2, 3, 4, 6, 7, 8, 10))
        val evenOnly = object : FilteredDocIdSetIterator(delegate) {
            override fun match(doc: Int): Boolean = doc % 2 == 0
        }

        assertSame(delegate, evenOnly.getDelegate())
        assertEquals(-1, evenOnly.docID())
        assertEquals(8L, evenOnly.cost())
        assertEquals(2, evenOnly.nextDoc())
        assertEquals(4, evenOnly.nextDoc())
        // Advance to 7 (does not match), should land on 8.
        assertEquals(8, evenOnly.advance(7))
        assertEquals(8, evenOnly.docID())
        assertEquals(10, evenOnly.nextDoc())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, evenOnly.advance(11))
    }
}
