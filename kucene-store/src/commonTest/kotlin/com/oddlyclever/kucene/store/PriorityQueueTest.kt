package com.oddlyclever.kucene.store

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PriorityQueueTest {

    private data class MutableBox(var value: Int, var tag: String)

    @Test
    fun basicHeapOperationsOverflowDrainAndIterator() {
        val pq = PriorityQueue.usingComparator<Int>(3, naturalOrder())
        assertEquals(0, pq.size())
        assertNull(pq.top())
        assertNull(pq.pop())

        assertNull(pq.insertWithOverflow(50))
        assertNull(pq.insertWithOverflow(20))
        assertNull(pq.insertWithOverflow(40))
        assertEquals(20, pq.top())
        assertEquals(3, pq.size())

        // Smaller element rejected immediately
        assertEquals(10, pq.insertWithOverflow(10))
        assertEquals(20, pq.top())

        // Larger element evicts previous top (20)
        assertEquals(20, pq.insertWithOverflow(60))
        assertEquals(40, pq.top())

        val iterated = pq.toList().sorted()
        assertEquals(listOf(40, 50, 60), iterated)

        val it = pq.iterator()
        while (it.hasNext()) it.next()
        assertFailsWith<NoSuchElementException> { it.next() }

        assertEquals(listOf(60, 50, 40), pq.drainToListHighestFirst())
        assertEquals(0, pq.size())

        pq.addAll(listOf(30, 10, 20))
        assertEquals(listOf(10, 20, 30), pq.drainToListLowestFirst())

        pq.add(1)
        pq.add(2)
        pq.add(3)
        assertFailsWith<IndexOutOfBoundsException> { pq.add(4) }
        pq.clear()
        assertEquals(0, pq.size())
        assertNull(pq.top())
    }

    @Test
    fun sentinelPrePopulationAndZeroCapacityWorkProperly() {
        val zero = PriorityQueue.usingLessThan<Int>(0) { a, b -> a < b }
        assertEquals(0, zero.size())
        assertNull(zero.top())
        assertEquals(42, zero.insertWithOverflow(42))
        assertFailsWith<IndexOutOfBoundsException> { zero.add(1) }

        val pq = PriorityQueue.usingLessThan(
            maxSize = 3,
            sentinelObjectSupplier = { MutableBox(Int.MIN_VALUE, "sentinel") },
        ) { a, b -> a.value < b.value }
        assertEquals(3, pq.size())
        assertEquals(Int.MIN_VALUE, pq.top()?.value)

        pq.top()!!.apply {
            value = 10
            tag = "a"
        }
        pq.updateTop()
        pq.top()!!.apply {
            value = 30
            tag = "c"
        }
        pq.updateTop()
        pq.top()!!.apply {
            value = 20
            tag = "b"
        }
        pq.updateTop()

        assertEquals(10, pq.top()?.value)
        pq.updateTop(MutableBox(40, "d"))
        assertEquals(listOf(20, 30, 40), pq.drainToListLowestFirst().map { it.value })
    }
}
