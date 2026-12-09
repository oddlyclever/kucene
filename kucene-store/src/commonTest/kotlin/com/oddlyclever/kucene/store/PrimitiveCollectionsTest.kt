package com.oddlyclever.kucene.store

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PrimitiveCollectionsTest {

    private data class TaggedBytes(val bytes: ByteArray, val tag: Int)
    private data class KeyedItem(val key: Int, val origIdx: Int)

    private class IntSlot(var value: Int = -1) : RollingBuffer.Resettable {
        override fun reset() {
            value = -1
        }
    }

    @Test
    fun testLongHeapOperationsAndBounds() {
        assertFailsWith<IllegalArgumentException> { LongHeap(0) }
        assertFailsWith<IllegalArgumentException> { LongHeap(-5) }

        val empty = LongHeap(2)
        assertFailsWith<IllegalStateException> { empty.pop() }

        val prefilled = LongHeap(4, 17L)
        assertEquals(4, prefilled.size())
        assertEquals(17L, prefilled.top())
        assertEquals(17L, prefilled.pop())
        assertEquals(3, prefilled.size())

        // Unbounded push beyond initialCapacity
        val heap = LongHeap(2)
        val inputs = longArrayOf(42, -5, 100, 7, 7, -99, 13, 0)
        for (v in inputs) {
            heap.push(v)
        }
        assertEquals(inputs.size, heap.size())
        val drained = LongArray(heap.size()) { heap.pop() }
        assertContentEquals(inputs.sortedArray(), drained)

        // insertWithOverflow keeps top-3 largest
        val bounded = LongHeap(3)
        for (v in longArrayOf(10, 5, 20, 3, 15, 25, 12)) {
            bounded.insertWithOverflow(v)
        }
        assertEquals(3, bounded.size())
        val top3 = LongArray(3) { bounded.pop() }
        assertContentEquals(longArrayOf(15, 20, 25), top3)

        // pushAll + clear
        val other = LongHeap(3)
        other.push(9L)
        other.push(2L)
        bounded.pushAll(other)
        assertEquals(2, bounded.size())
        assertEquals(2L, bounded.top())
        bounded.clear()
        assertEquals(0, bounded.size())
    }

    @Test
    fun testTernaryLongHeapOperationsAndBounds() {
        assertFailsWith<IllegalArgumentException> { TernaryLongHeap(0) }
        assertFailsWith<IllegalArgumentException> { TernaryLongHeap(-1, 5L) }

        val zeroSized = TernaryLongHeap(0, 9L)
        assertEquals(0, zeroSized.size())

        val empty = TernaryLongHeap(3)
        assertFailsWith<IllegalStateException> { empty.pop() }

        val heap = TernaryLongHeap(3)
        val rng = Random(1234)
        val values = LongArray(200) { rng.nextLong(-10_000, 10_000) }
        for (v in values) {
            heap.push(v)
        }
        assertEquals(values.size, heap.size())
        val drained = LongArray(heap.size()) { heap.pop() }
        assertContentEquals(values.sortedArray(), drained)

        val bounded = TernaryLongHeap(4)
        for (v in longArrayOf(8, 2, 19, 1, 14, 30, 5, 22)) {
            bounded.insertWithOverflow(v)
        }
        val top4 = LongArray(4) { bounded.pop() }
        assertContentEquals(longArrayOf(14, 19, 22, 30), top4)
    }

    @Test
    fun testSentinelIntSetOperationsAndRehash() {
        val set = SentinelIntSet(5, -1)
        assertEquals(-1, set.emptyVal)
        assertEquals(0, set.size())
        assertFailsWith<IllegalArgumentException> { set.put(-1) }
        assertFailsWith<IllegalArgumentException> { set.find(-1) }

        for (i in 0 until 250) {
            val slot = set.put(i * 3)
            assertEquals(i * 3, set.keys[slot])
            assertTrue(set.exists(i * 3))
            assertFalse(set.exists(i * 3 + 1))
        }
        assertEquals(250, set.size())

        // Duplicate puts do not increase count
        set.put(9)
        assertEquals(250, set.size())

        set.clear()
        assertEquals(0, set.size())
        assertFalse(set.exists(0))
        assertTrue(set.keys.all { it == -1 })

        // Zero sentinel works with negative values
        val zeroSentinel = SentinelIntSet(4, 0)
        val slot = zeroSentinel.put(-42)
        assertEquals(-42, zeroSentinel.keys[slot])
        assertTrue(zeroSentinel.exists(-42))
    }

    @Test
    fun testFrequencyTrackingRingBufferAndCollisions() {
        assertFailsWith<IllegalArgumentException> { FrequencyTrackingRingBuffer(1, -1) }

        val rb = FrequencyTrackingRingBuffer(4, -999)
        assertEquals(4, rb.frequency(-999))

        rb.add(10)
        assertEquals(3, rb.frequency(-999))
        assertEquals(1, rb.frequency(10))

        // Keys colliding modulo table mask (8 or 16) test relocateAdjacentKeys on eviction
        val colliding = intArrayOf(1, 17, 33, 49, 65, 81)
        for (v in colliding) {
            rb.add(v)
        }
        assertEquals(0, rb.frequency(1))
        assertEquals(0, rb.frequency(17))
        assertEquals(1, rb.frequency(33))
        assertEquals(1, rb.frequency(49))
        assertEquals(1, rb.frequency(65))
        assertEquals(1, rb.frequency(81))
        assertEquals(4, rb.asFrequencyMap().values.sum())
    }

    @Test
    fun testRollingBufferReuseGrowthAndReset() {
        var creations = 0
        val rb = object : RollingBuffer<IntSlot>() {
            override fun newInstance(): IntSlot {
                creations++
                return IntSlot()
            }
        }
        assertEquals(-1, rb.getMaxPos())
        assertEquals(0, rb.getBufferSize())

        // Populate within initial capacity 8 and free incrementally so instances are reused
        for (pos in 0 until 20) {
            val slot = rb.get(pos)
            assertEquals(-1, slot.value)
            slot.value = pos * 10
            assertEquals(pos, rb.getMaxPos())
            if (pos >= 3) {
                assertEquals((pos - 2) * 10, rb.get(pos - 2).value)
                rb.freeBefore(pos - 1)
                assertEquals(2, rb.getBufferSize())
            }
        }
        assertTrue(creations <= 8, "Expected slot reuse without growth, created=$creations")

        // Force growth beyond capacity 8 while retaining live entries
        rb.reset()
        assertEquals(-1, rb.getMaxPos())
        assertEquals(0, rb.getBufferSize())
        for (pos in 0 until 30) {
            rb.get(pos).value = pos + 1000
        }
        assertEquals(30, rb.getBufferSize())
        assertEquals(29, rb.getMaxPos())
        for (pos in 0 until 30) {
            assertEquals(pos + 1000, rb.get(pos).value)
        }
    }

    @Test
    fun testStableMSBRadixSorterAndArraySorters() {
        val rng = Random(4242)
        val prefix = ByteArray(25) { 0x2A }
        // Mix small (<= 100) and large (> 100) including subrange [from, to) with from > 0
        for (size in listOf(0, 1, 25, 100, 150, 350)) {
            val arr = Array(size) { idx ->
                val b = when (idx % 4) {
                    0 -> prefix + byteArrayOf((idx % 3).toByte())
                    1 -> prefix + byteArrayOf(0x01, (idx % 2).toByte())
                    2 -> ByteArray(0)
                    else -> byteArrayOf(rng.nextInt(0, 5).toByte(), rng.nextInt(0, 5).toByte())
                }
                TaggedBytes(b, idx)
            }
            val tmp = arrayOfNulls<TaggedBytes>(arr.size)
            val from = minOf(3, arr.size)
            val to = maxOf(from, arr.size - 2)

            val expectedSub = arr.copyOfRange(from, to).sortedWith { a, b ->
                val minLen = minOf(a.bytes.size, b.bytes.size)
                for (k in 0 until minLen) {
                    val c = (a.bytes[k].toInt() and 0xFF) - (b.bytes[k].toInt() and 0xFF)
                    if (c != 0) return@sortedWith c
                }
                a.bytes.size - b.bytes.size
            }

            object : StableMSBRadixSorter(Int.MAX_VALUE) {
                override fun byteAt(i: Int, k: Int): Int {
                    val b = arr[i].bytes
                    return if (k < b.size) b[k].toInt() and 0xFF else -1
                }
                override fun swap(i: Int, j: Int) {
                    val t = arr[i]
                    arr[i] = arr[j]
                    arr[j] = t
                }
                override fun save(i: Int, j: Int) {
                    tmp[j] = arr[i]
                }
                override fun restore(i: Int, j: Int) {
                    for (idx in i until j) {
                        arr[idx] = tmp[idx]!!
                    }
                }
            }.sort(from, to)

            for (i in from until to) {
                assertContentEquals(expectedSub[i - from].bytes, arr[i].bytes)
                assertEquals(expectedSub[i - from].tag, arr[i].tag, "Stability violated at $i for size=$size")
            }
        }

        // ArrayIntroSorter and ArrayTimSorter
        val items = Array(120) { i -> KeyedItem(rng.nextInt(0, 10), i) }
        val expectedStable = items.sortedBy { it.key }.toTypedArray()

        val timArr0 = items.copyOf()
        ArrayTimSorter(timArr0, compareBy { it.key }, 0).sort(0, timArr0.size)
        assertContentEquals(expectedStable, timArr0)

        val timArr64 = items.copyOf()
        ArrayTimSorter(timArr64, compareBy { it.key }, 64).sort(0, timArr64.size)
        assertContentEquals(expectedStable, timArr64)

        val introArr = items.copyOf()
        ArrayIntroSorter(introArr, compareBy { it.key }).sort(0, introArr.size)
        for (i in 1 until introArr.size) {
            assertTrue(introArr[i - 1].key <= introArr[i].key)
        }
    }
}
