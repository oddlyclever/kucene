package com.oddlyclever.kucene.highlighter

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class SplittingBreakIteratorTest {

    @Test
    fun splittingBreakIteratorWalksSlicesSeparatorsAndEmptySlices() {
        val text = ":hello|world::tail:"
        val iter = SplittingBreakIterator(CustomSeparatorBreakIterator('|'), ':')
        iter.setText(text)

        val forward = ArrayList<Int>()
        forward.add(iter.first())
        while (true) {
            val nxt = iter.next()
            if (nxt == BreakIterator.DONE) break
            forward.add(nxt)
        }
        // Boundaries:
        // "" (0), "hello|world" (1 -> | at 7 -> end 12), "" (13), "tail" (14 -> 18), "" (19)
        assertEquals(listOf(0, 1, 7, 12, 13, 14, 18, 19), forward)

        val backward = ArrayList<Int>()
        backward.add(iter.last())
        while (true) {
            val prev = iter.previous()
            if (prev == BreakIterator.DONE) break
            backward.add(prev)
        }
        assertEquals(forward.reversed(), backward)

        iter.first()
        assertEquals(7, iter.next(2))
        assertEquals(1, iter.next(-1))
        assertEquals(BreakIterator.DONE, iter.next(-5))
    }

    @Test
    fun followingAndPrecedingMatchBoundariesAndValidateBounds() {
        val text = "a:bc:d"
        val iter = SplittingBreakIterator(WholeBreakIterator(), ':')
        iter.setText(text)

        assertEquals(1, iter.following(0))
        assertEquals(2, iter.following(1))
        assertEquals(4, iter.following(2))
        assertEquals(BreakIterator.DONE, iter.following(text.length))

        assertEquals(5, iter.preceding(text.length))
        assertEquals(4, iter.preceding(5))
        assertEquals(2, iter.preceding(4))
        assertEquals(0, iter.preceding(1))
        assertEquals(BreakIterator.DONE, iter.preceding(0))

        assertFailsWith<IllegalArgumentException> { iter.following(-1) }
        assertFailsWith<IllegalArgumentException> { iter.preceding(text.length + 1) }
    }
}
