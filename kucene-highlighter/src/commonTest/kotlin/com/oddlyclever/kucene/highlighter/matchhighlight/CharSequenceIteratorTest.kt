package com.oddlyclever.kucene.highlighter.matchhighlight

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CharSequenceIteratorTest {
    @Test
    fun forwardBackwardBoundsCopyAndEmpty() {
        val it = CharSequenceIterator("abc")
        assertEquals(0, it.getBeginIndex())
        assertEquals(3, it.getEndIndex())
        assertEquals('a', it.current())
        assertEquals('b', it.next())
        assertEquals(1, it.getIndex())
        val copy = it.copy()
        assertEquals('c', it.next())
        assertEquals(CharSequenceIterator.DONE, it.next())
        assertEquals(3, it.getIndex())
        assertEquals('c', it.previous())
        assertEquals('c', it.last())
        assertEquals('a', it.first())
        assertEquals(CharSequenceIterator.DONE, it.previous())
        assertEquals('b', it.setIndex(1))
        assertEquals('b', copy.current())

        assertFailsWith<IllegalArgumentException> { it.setIndex(-1) }
        assertFailsWith<IllegalArgumentException> { it.setIndex(4) }

        val empty = CharSequenceIterator("")
        assertEquals(CharSequenceIterator.DONE, empty.first())
        assertEquals(CharSequenceIterator.DONE, empty.last())
        assertEquals(CharSequenceIterator.DONE, empty.next())
        assertEquals(CharSequenceIterator.DONE, empty.previous())
    }
}
