package com.oddlyclever.kucene.store

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.apache.lucene.util.ArrayUtil as LuceneArrayUtil
import org.apache.lucene.util.FrequencyTrackingRingBuffer as LuceneFrequencyTrackingRingBuffer
import org.apache.lucene.util.LongHeap as LuceneLongHeap
import org.apache.lucene.util.RollingBuffer as LuceneRollingBuffer
import org.apache.lucene.util.SentinelIntSet as LuceneSentinelIntSet
import org.apache.lucene.util.StableMSBRadixSorter as LuceneStableMSBRadixSorter
import org.apache.lucene.util.TernaryLongHeap as LuceneTernaryLongHeap

class LucenePrimitiveCollectionsParityTest {

    private data class TaggedBytes(val bytes: ByteArray, val tag: Int)
    private data class KeyedItem(val key: Int, val origIdx: Int)

    private class KuceneSlot(var value: Int = -1) : RollingBuffer.Resettable {
        override fun reset() {
            value = -1
        }
    }

    private class LuceneSlot(var value: Int = -1) : LuceneRollingBuffer.Resettable {
        override fun reset() {
            value = -1
        }
    }

    @Test
    fun testLongHeapParityWithLucene() {
        val rng = Random(11)
        val kucene = LongHeap(5)
        val lucene = LuceneLongHeap(5)

        for (step in 0 until 200) {
            val v = rng.nextLong(-500, 500)
            assertEquals(lucene.push(v), kucene.push(v))
            assertEquals(lucene.size(), kucene.size())
            assertEquals(lucene.top(), kucene.top())
            if (step % 5 == 0 && kucene.size() > 0) {
                assertEquals(lucene.pop(), kucene.pop())
            }
            if (step % 7 == 0 && kucene.size() > 0) {
                val u = rng.nextLong(-500, 500)
                assertEquals(lucene.updateTop(u), kucene.updateTop(u))
            }
        }
        while (lucene.size() > 0) {
            assertEquals(lucene.pop(), kucene.pop())
        }

        // insertWithOverflow + pushAll parity
        val kBounded = LongHeap(7)
        val lBounded = LuceneLongHeap(7)
        for (step in 0 until 50) {
            val v = rng.nextLong(-100, 100)
            assertEquals(lBounded.insertWithOverflow(v), kBounded.insertWithOverflow(v))
            assertEquals(lBounded.size(), kBounded.size())
            assertEquals(lBounded.top(), kBounded.top())
        }
        val kOther = LongHeap(3, 19L)
        val lOther = LuceneLongHeap(3, 19L)
        kBounded.pushAll(kOther)
        lBounded.pushAll(lOther)
        while (lBounded.size() > 0) {
            assertEquals(lBounded.pop(), kBounded.pop())
        }
    }

    @Test
    fun testTernaryLongHeapParityWithLucene() {
        val rng = Random(22)
        val kucene = TernaryLongHeap(6)
        val lucene = LuceneTernaryLongHeap(6)

        for (step in 0 until 250) {
            val v = rng.nextLong(-1000, 1000)
            assertEquals(lucene.push(v), kucene.push(v))
            assertEquals(lucene.size(), kucene.size())
            assertEquals(lucene.top(), kucene.top())
            if (step % 4 == 0 && kucene.size() > 0) {
                assertEquals(lucene.pop(), kucene.pop())
            }
            if (step % 9 == 0 && kucene.size() > 0) {
                val u = rng.nextLong(-1000, 1000)
                assertEquals(lucene.updateTop(u), kucene.updateTop(u))
            }
        }
        while (lucene.size() > 0) {
            assertEquals(lucene.pop(), kucene.pop())
        }

        val kBounded = TernaryLongHeap(5)
        val lBounded = LuceneTernaryLongHeap(5)
        for (step in 0 until 60) {
            val v = rng.nextLong(-50, 50)
            assertEquals(lBounded.insertWithOverflow(v), kBounded.insertWithOverflow(v))
        }
        while (lBounded.size() > 0) {
            assertEquals(lBounded.pop(), kBounded.pop())
        }
    }

    @Test
    fun testSentinelIntSetParityWithLucene() {
        val rng = Random(33)
        val kSet = SentinelIntSet(7, -1)
        val lSet = LuceneSentinelIntSet(7, -1)
        assertEquals(lSet.keys.size, kSet.keys.size)
        assertEquals(lSet.rehashCount, kSet.rehashCount)

        for (step in 0 until 500) {
            val key = rng.nextInt(0, 300)
            assertEquals(lSet.find(key), kSet.find(key))
            assertEquals(lSet.exists(key), kSet.exists(key))
            assertEquals(lSet.put(key), kSet.put(key))
            assertEquals(lSet.size(), kSet.size())
            assertEquals(lSet.keys.size, kSet.keys.size)
            assertEquals(lSet.rehashCount, kSet.rehashCount)
        }
        assertContentEquals(lSet.keys, kSet.keys)

        kSet.clear()
        lSet.clear()
        assertContentEquals(lSet.keys, kSet.keys)
    }

    @Test
    fun testFrequencyTrackingRingBufferParityWithLucene() {
        val rng = Random(44)
        for (maxSize in listOf(2, 5, 16, 64)) {
            val kRb = FrequencyTrackingRingBuffer(maxSize, -1)
            val lRb = LuceneFrequencyTrackingRingBuffer(maxSize, -1)
            val probeKeys = (-1..40).toList() + listOf(1025, 2049, 4097)
            for (step in 0 until 400) {
                val key = if (step % 5 == 0) 1 + 1024 * rng.nextInt(0, 5) else rng.nextInt(0, 30)
                kRb.add(key)
                lRb.add(key)
                for (probe in probeKeys) {
                    assertEquals(lRb.frequency(probe), kRb.frequency(probe))
                }
            }
        }
    }

    @Test
    fun testRollingBufferParityWithLucene() {
        val kRb = object : RollingBuffer<KuceneSlot>() {
            override fun newInstance(): KuceneSlot = KuceneSlot()
        }
        val lRb = object : LuceneRollingBuffer<LuceneSlot>() {
            override fun newInstance(): LuceneSlot = LuceneSlot()
        }

        val rng = Random(55)
        var minLive = 0
        for (step in 0 until 200) {
            val pos = minLive + rng.nextInt(0, 12)
            val ks = kRb.get(pos)
            val ls = lRb.get(pos)
            assertEquals(ls.value, ks.value)
            assertEquals(lRb.maxPos, kRb.getMaxPos())
            assertEquals(lRb.bufferSize, kRb.getBufferSize())
            if (ks.value == -1) {
                ks.value = pos * 3 + 1
                ls.value = pos * 3 + 1
            }
            if (step % 3 == 0 && minLive < kRb.getMaxPos()) {
                minLive += rng.nextInt(1, maxOf(2, (kRb.getMaxPos() - minLive) / 2 + 1))
                kRb.freeBefore(minLive)
                lRb.freeBefore(minLive)
                assertEquals(lRb.bufferSize, kRb.getBufferSize())
            }
            if (step % 47 == 0) {
                kRb.reset()
                lRb.reset()
                minLive = 0
                assertEquals(lRb.maxPos, kRb.getMaxPos())
                assertEquals(lRb.bufferSize, kRb.getBufferSize())
            }
        }
    }

    @Test
    fun testStableMSBRadixAndArraySortersParityWithLucene() {
        val rng = Random(66)
        val sharedPrefix = ByteArray(27) { 0x55 }
        for (size in listOf(0, 1, 50, 101, 400)) {
            val base = Array(size) { idx ->
                val b = when (idx % 4) {
                    0 -> sharedPrefix + byteArrayOf((idx % 4).toByte())
                    1 -> ByteArray(0)
                    else -> ByteArray(rng.nextInt(1, 12)) { rng.nextInt(0, 5).toByte() }
                }
                TaggedBytes(b, idx)
            }
            val kArr = base.copyOf()
            val lArr = base.copyOf()
            val kTmp = arrayOfNulls<TaggedBytes>(size)
            val lTmp = arrayOfNulls<TaggedBytes>(size)
            val from = minOf(5, size)
            val to = maxOf(from, size - 3)

            object : StableMSBRadixSorter(Int.MAX_VALUE) {
                override fun byteAt(i: Int, k: Int): Int {
                    val b = kArr[i].bytes
                    return if (k < b.size) b[k].toInt() and 0xFF else -1
                }
                override fun swap(i: Int, j: Int) {
                    val t = kArr[i]
                    kArr[i] = kArr[j]
                    kArr[j] = t
                }
                override fun save(i: Int, j: Int) {
                    kTmp[j] = kArr[i]
                }
                override fun restore(i: Int, j: Int) {
                    for (idx in i until j) kArr[idx] = kTmp[idx]!!
                }
            }.sort(from, to)

            object : LuceneStableMSBRadixSorter(Int.MAX_VALUE) {
                override fun byteAt(i: Int, k: Int): Int {
                    val b = lArr[i].bytes
                    return if (k < b.size) b[k].toInt() and 0xFF else -1
                }
                override fun swap(i: Int, j: Int) {
                    val t = lArr[i]
                    lArr[i] = lArr[j]
                    lArr[j] = t
                }
                override fun save(i: Int, j: Int) {
                    lTmp[j] = lArr[i]
                }
                override fun restore(i: Int, j: Int) {
                    for (idx in i until j) lArr[idx] = lTmp[idx]!!
                }
            }.sort(from, to)

            for (i in 0 until size) {
                assertContentEquals(lArr[i].bytes, kArr[i].bytes, "bytes differ at $i size=$size")
                assertEquals(lArr[i].tag, kArr[i].tag, "stability tag differs at $i size=$size")
            }
        }

        // ArrayIntroSorter & ArrayTimSorter vs Lucene ArrayUtil.introSort / timSort
        val items = Array(300) { i -> KeyedItem(rng.nextInt(0, 15), i) }
        val cmp = compareBy<KeyedItem> { it.key }

        val kTim = items.copyOf()
        val lTim = items.copyOf()
        ArrayTimSorter(kTim, cmp, 64).sort(0, kTim.size)
        LuceneArrayUtil.timSort(lTim, cmp)
        assertContentEquals(lTim, kTim)

        val kIntro = items.copyOf()
        val lIntro = items.copyOf()
        ArrayIntroSorter(kIntro, cmp).sort(0, kIntro.size)
        LuceneArrayUtil.introSort(lIntro, cmp)
        for (i in 1 until kIntro.size) {
            assertTrue(kIntro[i - 1].key <= kIntro[i].key)
            assertEquals(lIntro[i].key, kIntro[i].key)
        }
    }
}
