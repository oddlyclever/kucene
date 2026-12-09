package com.oddlyclever.kucene.store

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.util.InPlaceMergeSorter as LuceneInPlaceMergeSorter
import org.apache.lucene.util.IntroSelector as LuceneIntroSelector
import org.apache.lucene.util.IntroSorter as LuceneIntroSorter
import org.apache.lucene.util.LSBRadixSorter as LuceneLSBRadixSorter
import org.apache.lucene.util.MSBRadixSorter as LuceneMSBRadixSorter
import org.apache.lucene.util.RadixSelector as LuceneRadixSelector
import org.apache.lucene.util.TimSorter as LuceneTimSorter

class LuceneSortersAndSelectorsParityTest {

    private data class KeyedItem(val key: Int, val origIdx: Int)

    private fun compareUnsignedBytes(a: ByteArray, b: ByteArray): Int {
        val minLen = minOf(a.size, b.size)
        for (i in 0 until minLen) {
            val cmp = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (cmp != 0) return cmp
        }
        return a.size - b.size
    }

    @Test
    fun testIntroSorterParityWithLucene() {
        val rng = Random(101)
        for (size in listOf(0, 1, 2, 16, 17, 40, 41, 150, 800)) {
            val base = IntArray(size) { rng.nextInt(-100, 100) }
            val kuceneArr = base.copyOf()
            val luceneArr = base.copyOf()

            object : IntroSorter() {
                private var pivot = 0
                override fun swap(i: Int, j: Int) {
                    val t = kuceneArr[i]
                    kuceneArr[i] = kuceneArr[j]
                    kuceneArr[j] = t
                }
                override fun setPivot(i: Int) {
                    pivot = kuceneArr[i]
                }
                override fun comparePivot(j: Int): Int = pivot.compareTo(kuceneArr[j])
            }.sort(0, kuceneArr.size)

            object : LuceneIntroSorter() {
                private var pivot = 0
                override fun swap(i: Int, j: Int) {
                    val t = luceneArr[i]
                    luceneArr[i] = luceneArr[j]
                    luceneArr[j] = t
                }
                override fun setPivot(i: Int) {
                    pivot = luceneArr[i]
                }
                override fun comparePivot(j: Int): Int = pivot.compareTo(luceneArr[j])
            }.sort(0, luceneArr.size)

            assertContentEquals(luceneArr, kuceneArr, "IntroSorter parity failed for size=$size")
        }
    }

    @Test
    fun testInPlaceMergeSorterParityWithLucene() {
        val rng = Random(202)
        for (size in listOf(0, 1, 19, 20, 21, 128, 500)) {
            val base = Array(size) { i -> KeyedItem(rng.nextInt(0, 10), i) }
            val kuceneArr = base.copyOf()
            val luceneArr = base.copyOf()

            object : InPlaceMergeSorter() {
                override fun compare(i: Int, j: Int): Int = kuceneArr[i].key.compareTo(kuceneArr[j].key)
                override fun swap(i: Int, j: Int) {
                    val t = kuceneArr[i]
                    kuceneArr[i] = kuceneArr[j]
                    kuceneArr[j] = t
                }
            }.sort(0, kuceneArr.size)

            object : LuceneInPlaceMergeSorter() {
                override fun compare(i: Int, j: Int): Int = luceneArr[i].key.compareTo(luceneArr[j].key)
                override fun swap(i: Int, j: Int) {
                    val t = luceneArr[i]
                    luceneArr[i] = luceneArr[j]
                    luceneArr[j] = t
                }
            }.sort(0, luceneArr.size)

            assertContentEquals(luceneArr, kuceneArr, "InPlaceMergeSorter parity failed for size=$size")
        }
    }

    @Test
    fun testTimSorterParityWithLucene() {
        val rng = Random(303)
        for (maxTempSlots in listOf(0, 16, 256)) {
            for (size in listOf(0, 1, 32, 65, 250, 700)) {
                val base = Array(size) { i -> KeyedItem(rng.nextInt(0, 12), i) }
                val kuceneArr = base.copyOf()
                val luceneArr = base.copyOf()

                object : TimSorter(maxTempSlots) {
                    private val tmp = Array<KeyedItem?>(maxTempSlots) { null }
                    override fun compare(i: Int, j: Int): Int = kuceneArr[i].key.compareTo(kuceneArr[j].key)
                    override fun swap(i: Int, j: Int) {
                        val t = kuceneArr[i]
                        kuceneArr[i] = kuceneArr[j]
                        kuceneArr[j] = t
                    }
                    override fun copy(src: Int, dest: Int) {
                        kuceneArr[dest] = kuceneArr[src]
                    }
                    override fun save(i: Int, len: Int) {
                        for (idx in 0 until len) tmp[idx] = kuceneArr[i + idx]
                    }
                    override fun restore(i: Int, j: Int) {
                        kuceneArr[j] = tmp[i]!!
                    }
                    override fun compareSaved(i: Int, j: Int): Int =
                        tmp[i]!!.key.compareTo(kuceneArr[j].key)
                }.sort(0, kuceneArr.size)

                object : LuceneTimSorter(maxTempSlots) {
                    private val tmp = Array<KeyedItem?>(maxTempSlots) { null }
                    override fun compare(i: Int, j: Int): Int = luceneArr[i].key.compareTo(luceneArr[j].key)
                    override fun swap(i: Int, j: Int) {
                        val t = luceneArr[i]
                        luceneArr[i] = luceneArr[j]
                        luceneArr[j] = t
                    }
                    override fun copy(src: Int, dest: Int) {
                        luceneArr[dest] = luceneArr[src]
                    }
                    override fun save(i: Int, len: Int) {
                        for (idx in 0 until len) tmp[idx] = luceneArr[i + idx]
                    }
                    override fun restore(i: Int, j: Int) {
                        luceneArr[j] = tmp[i]!!
                    }
                    override fun compareSaved(i: Int, j: Int): Int =
                        tmp[i]!!.key.compareTo(luceneArr[j].key)
                }.sort(0, luceneArr.size)

                assertContentEquals(
                    luceneArr,
                    kuceneArr,
                    "TimSorter parity failed for size=$size maxTempSlots=$maxTempSlots"
                )
            }
        }
    }

    @Test
    fun testMSBRadixSorterParityWithLucene() {
        val rng = Random(404)
        for (size in listOf(0, 1, 100, 101, 500, 1200)) {
            val sharedPrefix = ByteArray(26) { 0x42 }
            val base = Array(size) { idx ->
                when (idx % 4) {
                    0 -> ByteArray(0)
                    1 -> sharedPrefix + ByteArray(rng.nextInt(0, 12)) { rng.nextInt(0, 5).toByte() }
                    else -> ByteArray(rng.nextInt(1, 14)) { rng.nextInt(0, 16).toByte() }
                }
            }
            val kuceneArr = Array(size) { base[it].copyOf() }
            val luceneArr = Array(size) { base[it].copyOf() }

            object : MSBRadixSorter(Int.MAX_VALUE) {
                override fun byteAt(i: Int, k: Int): Int {
                    val b = kuceneArr[i]
                    return if (k < b.size) b[k].toInt() and 0xFF else -1
                }
                override fun swap(i: Int, j: Int) {
                    val t = kuceneArr[i]
                    kuceneArr[i] = kuceneArr[j]
                    kuceneArr[j] = t
                }
            }.sort(0, kuceneArr.size)

            object : LuceneMSBRadixSorter(Int.MAX_VALUE) {
                override fun byteAt(i: Int, k: Int): Int {
                    val b = luceneArr[i]
                    return if (k < b.size) b[k].toInt() and 0xFF else -1
                }
                override fun swap(i: Int, j: Int) {
                    val t = luceneArr[i]
                    luceneArr[i] = luceneArr[j]
                    luceneArr[j] = t
                }
            }.sort(0, luceneArr.size)

            for (i in 0 until size) {
                assertContentEquals(luceneArr[i], kuceneArr[i], "MSB mismatch at $i for size=$size")
            }
        }
    }

    @Test
    fun testLSBRadixSorterParityWithLucene() {
        val rng = Random(505)
        val kuceneSorter = LSBRadixSorter()
        val luceneSorter = LuceneLSBRadixSorter()
        for (numBits in listOf(0, 7, 15, 24, 31, 32)) {
            for (len in listOf(0, 1, 29, 30, 31, 250, 900)) {
                val mask = when {
                    numBits == 0 -> 0
                    // Lucene's <30 insertionSort compares signed ints, so for numBits=32 with len<30
                    // only non-negative 31-bit values match across both; >=30 tests full unsigned 32-bit.
                    numBits == 32 && len < 30 -> Int.MAX_VALUE
                    numBits == 32 -> -1
                    else -> (1 shl numBits) - 1
                }
                val base = IntArray(len + 7) { i ->
                    if (i < len) rng.nextInt() and mask else -999 - i
                }
                val kuceneArr = base.copyOf()
                val luceneArr = base.copyOf()
                kuceneSorter.sort(numBits, kuceneArr, len)
                luceneSorter.sort(numBits, luceneArr, len)
                assertContentEquals(
                    luceneArr,
                    kuceneArr,
                    "LSB parity failed for numBits=$numBits len=$len"
                )
            }
        }
    }

    @Test
    fun testIntroSelectorParityWithLucene() {
        val rng = Random(606)
        for (size in listOf(1, 2, 40, 41, 300, 900)) {
            val base = IntArray(size) { rng.nextInt(-30, 30) }
            for (k in listOf(0, size / 4, size / 2, size - 1).distinct()) {
                val kuceneArr = base.copyOf()
                val luceneArr = base.copyOf()

                object : IntroSelector() {
                    private var pivot = 0
                    override fun swap(i: Int, j: Int) {
                        val t = kuceneArr[i]
                        kuceneArr[i] = kuceneArr[j]
                        kuceneArr[j] = t
                    }
                    override fun setPivot(i: Int) {
                        pivot = kuceneArr[i]
                    }
                    override fun comparePivot(j: Int): Int = pivot.compareTo(kuceneArr[j])
                }.select(0, kuceneArr.size, k)

                object : LuceneIntroSelector() {
                    private var pivot = 0
                    override fun swap(i: Int, j: Int) {
                        val t = luceneArr[i]
                        luceneArr[i] = luceneArr[j]
                        luceneArr[j] = t
                    }
                    override fun setPivot(i: Int) {
                        pivot = luceneArr[i]
                    }
                    override fun comparePivot(j: Int): Int = pivot.compareTo(luceneArr[j])
                }.select(0, luceneArr.size, k)

                assertEquals(luceneArr[k], kuceneArr[k], "IntroSelector kth mismatch at k=$k size=$size")
                for (i in 0 until k) {
                    assertTrue(kuceneArr[i] <= kuceneArr[k])
                }
                for (i in k + 1 until size) {
                    assertTrue(kuceneArr[i] >= kuceneArr[k])
                }
            }
        }
    }

    @Test
    fun testRadixSelectorParityWithLucene() {
        val rng = Random(707)
        for (size in listOf(1, 100, 101, 450)) {
            val sharedPrefix = ByteArray(26) { 0x33 }
            val base = Array(size) { idx ->
                when (idx % 4) {
                    0 -> ByteArray(0)
                    1 -> sharedPrefix + ByteArray(rng.nextInt(0, 10)) { rng.nextInt(0, 4).toByte() }
                    else -> ByteArray(rng.nextInt(1, 12)) { rng.nextInt(0, 12).toByte() }
                }
            }
            for (k in listOf(0, size / 3, size / 2, size - 1).distinct()) {
                val kuceneArr = Array(size) { base[it].copyOf() }
                val luceneArr = Array(size) { base[it].copyOf() }

                object : RadixSelector(Int.MAX_VALUE) {
                    override fun byteAt(i: Int, k: Int): Int {
                        val b = kuceneArr[i]
                        return if (k < b.size) b[k].toInt() and 0xFF else -1
                    }
                    override fun swap(i: Int, j: Int) {
                        val t = kuceneArr[i]
                        kuceneArr[i] = kuceneArr[j]
                        kuceneArr[j] = t
                    }
                }.select(0, kuceneArr.size, k)

                object : LuceneRadixSelector(Int.MAX_VALUE) {
                    override fun byteAt(i: Int, k: Int): Int {
                        val b = luceneArr[i]
                        return if (k < b.size) b[k].toInt() and 0xFF else -1
                    }
                    override fun swap(i: Int, j: Int) {
                        val t = luceneArr[i]
                        luceneArr[i] = luceneArr[j]
                        luceneArr[j] = t
                    }
                }.select(0, luceneArr.size, k)

                assertContentEquals(
                    luceneArr[k],
                    kuceneArr[k],
                    "RadixSelector kth mismatch at k=$k size=$size"
                )
                for (i in 0 until k) {
                    assertTrue(compareUnsignedBytes(kuceneArr[i], kuceneArr[k]) <= 0)
                }
                for (i in k + 1 until size) {
                    assertTrue(compareUnsignedBytes(kuceneArr[i], kuceneArr[k]) >= 0)
                }
            }
        }
    }
}
