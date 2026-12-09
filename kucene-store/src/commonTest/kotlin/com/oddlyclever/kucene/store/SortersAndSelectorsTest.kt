package com.oddlyclever.kucene.store

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SortersAndSelectorsTest {

    private data class KeyedItem(val key: Int, val originalIndex: Int)

    private fun intIntroSorter(arr: IntArray): IntroSorter = object : IntroSorter() {
        private var pivot = 0
        override fun swap(i: Int, j: Int) {
            val t = arr[i]
            arr[i] = arr[j]
            arr[j] = t
        }
        override fun setPivot(i: Int) {
            pivot = arr[i]
        }
        override fun comparePivot(j: Int): Int = pivot.compareTo(arr[j])
    }

    private fun keyedInPlaceMergeSorter(arr: Array<KeyedItem>): InPlaceMergeSorter =
        object : InPlaceMergeSorter() {
            override fun compare(i: Int, j: Int): Int = arr[i].key.compareTo(arr[j].key)
            override fun swap(i: Int, j: Int) {
                val t = arr[i]
                arr[i] = arr[j]
                arr[j] = t
            }
        }

    private fun keyedTimSorter(arr: Array<KeyedItem>, maxTempSlots: Int): TimSorter =
        object : TimSorter(maxTempSlots) {
            private val temp = Array<KeyedItem?>(maxTempSlots) { null }
            override fun compare(i: Int, j: Int): Int = arr[i].key.compareTo(arr[j].key)
            override fun swap(i: Int, j: Int) {
                val t = arr[i]
                arr[i] = arr[j]
                arr[j] = t
            }
            override fun copy(src: Int, dest: Int) {
                arr[dest] = arr[src]
            }
            override fun save(i: Int, len: Int) {
                for (k in 0 until len) {
                    temp[k] = arr[i + k]
                }
            }
            override fun restore(i: Int, j: Int) {
                arr[j] = temp[i]!!
            }
            override fun compareSaved(i: Int, j: Int): Int =
                temp[i]!!.key.compareTo(arr[j].key)
        }

    private fun byteArrayMsbSorter(arr: Array<ByteArray>, maxLength: Int = Int.MAX_VALUE): MSBRadixSorter =
        object : MSBRadixSorter(maxLength) {
            override fun byteAt(i: Int, k: Int): Int {
                val bytes = arr[i]
                return if (k < bytes.size) bytes[k].toInt() and 0xFF else -1
            }
            override fun swap(i: Int, j: Int) {
                val t = arr[i]
                arr[i] = arr[j]
                arr[j] = t
            }
        }

    private fun intIntroSelector(arr: IntArray): IntroSelector = object : IntroSelector() {
        private var pivot = 0
        override fun swap(i: Int, j: Int) {
            val t = arr[i]
            arr[i] = arr[j]
            arr[j] = t
        }
        override fun setPivot(i: Int) {
            pivot = arr[i]
        }
        override fun comparePivot(j: Int): Int = pivot.compareTo(arr[j])
    }

    private fun byteArrayRadixSelector(arr: Array<ByteArray>, maxLength: Int = Int.MAX_VALUE): RadixSelector =
        object : RadixSelector(maxLength) {
            override fun byteAt(i: Int, k: Int): Int {
                val bytes = arr[i]
                return if (k < bytes.size) bytes[k].toInt() and 0xFF else -1
            }
            override fun swap(i: Int, j: Int) {
                val t = arr[i]
                arr[i] = arr[j]
                arr[j] = t
            }
        }

    private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val cmp = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (cmp != 0) return cmp
        }
        return a.size - b.size
    }

    @Test
    fun testIntroSorterRangesAndEdgeCases() {
        val empty = IntArray(0)
        intIntroSorter(empty).sort(0, 0)

        assertFailsWith<IllegalArgumentException> {
            intIntroSorter(IntArray(4)).sort(3, 1)
        }

        val rng = Random(42)
        for (size in listOf(0, 1, 2, 15, 16, 17, 40, 41, 250)) {
            val actual = IntArray(size) { rng.nextInt(-50, 50) }
            val expected = actual.sortedArray()
            intIntroSorter(actual).sort(0, actual.size)
            assertContentEquals(expected, actual, "IntroSorter failed for size=$size")
        }

        // Subrange leaves outer elements untouched
        val partial = intArrayOf(99, 88, 5, 1, 4, 2, 3, -7, -9)
        intIntroSorter(partial).sort(2, 7)
        assertContentEquals(intArrayOf(99, 88, 1, 2, 3, 4, 5, -7, -9), partial)
    }

    @Test
    fun testInPlaceMergeSorterAndStability() {
        val rng = Random(123)
        for (size in listOf(0, 1, 19, 20, 21, 150, 513)) {
            val arr = Array(size) { i -> KeyedItem(rng.nextInt(0, 12), i) }
            keyedInPlaceMergeSorter(arr).sort(0, arr.size)
            for (i in 1 until arr.size) {
                assertTrue(arr[i - 1].key <= arr[i].key, "Not sorted at $i for size=$size")
                if (arr[i - 1].key == arr[i].key) {
                    assertTrue(
                        arr[i - 1].originalIndex < arr[i].originalIndex,
                        "Stability violated at $i for size=$size"
                    )
                }
            }
        }
    }

    @Test
    fun testTimSorterWithVariousTempSlotsAndPatterns() {
        val rng = Random(999)
        for (maxTempSlots in listOf(0, 8, 256)) {
            for (size in listOf(0, 1, 2, 31, 64, 150, 600)) {
                val arr = Array(size) { i -> KeyedItem(rng.nextInt(0, 15), i) }
                keyedTimSorter(arr, maxTempSlots).sort(0, arr.size)
                for (i in 1 until arr.size) {
                    assertTrue(arr[i - 1].key <= arr[i].key)
                    if (arr[i - 1].key == arr[i].key) {
                        assertTrue(arr[i - 1].originalIndex < arr[i].originalIndex)
                    }
                }
            }
            // Reverse descending run preserves stability
            val descending = Array(100) { i -> KeyedItem(99 - i, i) }
            keyedTimSorter(descending, maxTempSlots).sort(0, descending.size)
            for (i in 0 until 100) {
                assertEquals(i, descending[i].key)
            }
            // Equal elements preserve original index order even after reverse-run logic
            val equalPairs = Array(80) { i -> KeyedItem(i / 4, i) }
            equalPairs.reverse()
            val expected = equalPairs.sortedWith(compareBy { it.key }).toTypedArray()
            keyedTimSorter(equalPairs, maxTempSlots).sort(0, equalPairs.size)
            assertContentEquals(expected, equalPairs)
        }
    }

    @Test
    fun testMSBRadixSorterCommonPrefixesAndFallback() {
        val rng = Random(77)
        // Small fallback (<= 100) and large (> 100) with long common prefixes + >8 depth
        for (size in listOf(0, 1, 15, 100, 101, 450)) {
            val sharedPrefix = ByteArray(28) { 0x5A }
            val arr = Array(size) { idx ->
                when (idx % 5) {
                    0 -> ByteArray(0)
                    1 -> sharedPrefix + ByteArray(rng.nextInt(0, 14)) { rng.nextInt(0, 4).toByte() }
                    2 -> byteArrayOf(0xFF.toByte(), rng.nextInt(0, 256).toByte())
                    else -> ByteArray(rng.nextInt(1, 16)) { rng.nextInt(0, 8).toByte() }
                }
            }
            val expected = arr.sortedWith { a, b -> compareUnsignedBytes(a, b) }.toTypedArray()
            byteArrayMsbSorter(arr).sort(0, arr.size)
            assertEquals(expected.size, arr.size)
            for (i in arr.indices) {
                assertContentEquals(expected[i], arr[i], "Mismatch at index $i for size=$size")
            }
        }
    }

    @Test
    fun testLSBRadixSorterUnsignedAndSubarray() {
        val sorter = LSBRadixSorter()
        assertFailsWith<IllegalArgumentException> {
            sorter.sort(33, IntArray(40), 40)
        }
        assertFailsWith<IllegalArgumentException> {
            sorter.sort(-1, IntArray(40), 40)
        }

        // Empty and single
        sorter.sort(0, IntArray(0), 0)
        val one = intArrayOf(42)
        sorter.sort(8, one, 1)
        assertContentEquals(intArrayOf(42), one)

        // Unsigned 32-bit sorting with high bit set, keeping tail after len untouched
        val arr = IntArray(120)
        val rng = Random(314)
        for (i in 0 until 100) {
            arr[i] = when (i % 4) {
                0 -> rng.nextInt()
                1 -> -1 // 0xFFFF_FFFF unsigned max
                2 -> Int.MIN_VALUE // 0x8000_0000 unsigned
                else -> 0
            }
        }
        for (i in 100 until 120) {
            arr[i] = -777 - i
        }
        val expectedSortedPrefix = arr.copyOfRange(0, 100).sortedBy { it.toUInt() }.toIntArray()
        sorter.sort(32, arr, 100)
        assertContentEquals(expectedSortedPrefix, arr.copyOfRange(0, 100))
        for (i in 100 until 120) {
            assertEquals(-777 - i, arr[i])
        }
    }

    @Test
    fun testIntroSelectorSelectsKthAndThrowsOnInvalidBounds() {
        assertFailsWith<IllegalArgumentException> {
            intIntroSelector(IntArray(5)).select(1, 4, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            intIntroSelector(IntArray(5)).select(1, 4, 4)
        }

        val rng = Random(555)
        for (size in listOf(1, 2, 10, 41, 200)) {
            val base = IntArray(size) { rng.nextInt(-20, 20) }
            val sorted = base.sortedArray()
            val sampleKs = listOf(0, size / 2, size - 1).distinct()
            for (k in sampleKs) {
                val arr = base.copyOf()
                intIntroSelector(arr).select(0, arr.size, k)
                assertEquals(sorted[k], arr[k], "k=$k failed for size=$size")
                for (i in 0 until k) {
                    assertTrue(arr[i] <= arr[k])
                }
                for (i in k + 1 until arr.size) {
                    assertTrue(arr[i] >= arr[k])
                }
            }
        }
    }

    @Test
    fun testRadixSelectorPartitionsWithSharedPrefixesAndFallback() {
        assertFailsWith<IllegalArgumentException> {
            byteArrayRadixSelector(Array(4) { ByteArray(1) }).select(1, 3, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            byteArrayRadixSelector(Array(4) { ByteArray(1) }).select(1, 3, 3)
        }

        val rng = Random(808)
        for (size in listOf(1, 25, 100, 101, 350)) {
            val prefix = ByteArray(26) { 0x11 }
            val base = Array(size) { idx ->
                when (idx % 4) {
                    0 -> prefix + ByteArray(rng.nextInt(0, 12)) { rng.nextInt(0, 3).toByte() }
                    1 -> ByteArray(0)
                    else -> ByteArray(rng.nextInt(1, 10)) { rng.nextInt(0, 6).toByte() }
                }
            }
            val sorted = base.sortedWith { a, b -> compareUnsignedBytes(a, b) }
            val sampleKs = listOf(0, size / 3, size / 2, size - 1).distinct()
            for (k in sampleKs) {
                val arr = Array(size) { base[it].copyOf() }
                byteArrayRadixSelector(arr).select(0, arr.size, k)
                assertContentEquals(sorted[k], arr[k], "RadixSelector mismatch at k=$k size=$size")
                for (i in 0 until k) {
                    assertTrue(compareUnsignedBytes(arr[i], arr[k]) <= 0)
                }
                for (i in k + 1 until arr.size) {
                    assertTrue(compareUnsignedBytes(arr[i], arr[k]) >= 0)
                }
            }
        }
    }
}
