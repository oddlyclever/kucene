package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.DocBaseBitSetIterator
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.FixedBits
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GroupVIntAndCoreUtilsTest {
    @Test
    fun groupVIntRoundTripsIntsAndLongsAcrossGroupAndTailBoundaries() {
        val sample = intArrayOf(
            0, 1, 255, 256,
            65535, 65536, 16777215, 16777216,
            12, 4096, 1_000_000, Int.MAX_VALUE,
            7, 300, 99_999, 500_000_000,
        )
        val scratch = ByteArray(GroupVIntUtil.MAX_LENGTH_PER_GROUP)

        for (limit in intArrayOf(0, 1, 3, 4, 5, 11, 16)) {
            val out = ByteArrayDataOutput()
            GroupVIntUtil.writeGroupVInts(out, scratch, sample, limit)
            val bytes = out.toByteArray()

            val dst = IntArray(limit)
            GroupVIntUtil.readGroupVInts(ByteArrayDataInput(bytes), dst, limit)
            assertContentEquals(sample.copyOf(limit), dst)

            val longSample = LongArray(limit) { i ->
                if (i == limit - 1 && i > 0) 0xFFFF_FFFFL else sample[i].toLong()
            }
            val lOut = ByteArrayDataOutput()
            GroupVIntUtil.writeGroupVInts(lOut, scratch, longSample, limit)
            val lDst = LongArray(limit)
            GroupVIntUtil.readGroupVInts(ByteArrayDataInput(lOut.toByteArray()), lDst, limit)
            assertContentEquals(longSample, lDst)
        }
    }

    @Test
    fun counterSortersCollectionUtilAndToStringUtilsBehaveCorrectly() {
        val counter = Counter.newCounter(false)
        assertEquals(0L, counter.get())
        assertEquals(128L, counter.addAndGet(128L))
        assertEquals(64L, counter.addAndGet(-64L))
        assertEquals(64L, counter.get())

        val arr = arrayOf("delta", "alpha", "charlie", "bravo", "echo")
        ArrayInPlaceMergeSorter(arr, naturalOrder()).sort(0, arr.size)
        assertContentEquals(arrayOf("alpha", "bravo", "charlie", "delta", "echo"), arr)

        val l1 = mutableListOf(9, 1, 5, 3, 7, 2, 8, 4, 6, 0)
        CollectionUtil.introSort(l1)
        assertEquals((0..9).toList(), l1)

        val l2 = MutableList(100) { i -> (99 - i) % 17 }
        val expected = l2.sortedDescending()
        CollectionUtil.timSort(l2, reverseOrder())
        assertEquals(expected, l2)

        val sb = StringBuilder()
        ToStringUtils.byteArray(sb, byteArrayOf(1, -2, 127))
        assertEquals("b[0]=1,b[1]=-2,b[2]=127", sb.toString())
        assertEquals("0x00000000000000ff", ToStringUtils.longHex(255L))
        assertEquals("0xffffffffffffffff", ToStringUtils.longHex(-1L))
        assertEquals("null", ToStringUtils.bytesRefToString(null))
        assertEquals("hi [68 69]", ToStringUtils.bytesRefToString("hi".encodeToByteArray()))
        assertEquals("[ff fe]", ToStringUtils.bytesRefToString(byteArrayOf(-1, -2)))
    }

    @Test
    fun fixedBitsAndDocBaseBitSetIteratorBehaveCorrectly() {
        val live = FixedBitSet(100).apply {
            set(10)
            set(15)
            set(70)
        }
        val fixedBits = FixedBits(live.toLongArray(), live.length)
        assertTrue(fixedBits.get(15))
        assertFalse(fixedBits.get(16))

        val maskTarget = FixedBitSet(20).apply { set(0, 20) }
        fixedBits.applyMask(maskTarget, 10)
        assertTrue(maskTarget.get(0))
        assertTrue(maskTarget.get(5))
        assertFalse(maskTarget.get(1))

        val tooBig = FixedBitSet(20).apply { set(15) }
        assertFailsWith<IllegalArgumentException> {
            fixedBits.applyMask(tooBig, 90)
        }

        assertFailsWith<IllegalArgumentException> {
            DocBaseBitSetIterator(FixedBitSet(64), 1L, 32)
        }

        val page = FixedBitSet(64).apply {
            set(2)
            set(17)
            set(63)
        }
        val iter = DocBaseBitSetIterator(page, 3L, 128)
        assertEquals(128, iter.getDocBase())
        assertEquals(page, iter.getBitSet())
        assertEquals(130, iter.nextDoc())
        assertEquals(145, iter.advance(140))

        val iter2 = DocBaseBitSetIterator(page, 3L, 128)
        assertEquals(130, iter2.nextDoc())
        val target = FixedBitSet(200)
        iter2.intoBitSet(160, target, 100)
        assertTrue(target.get(30))
        assertTrue(target.get(45))
        assertEquals(191, iter2.docID())
        assertEquals(DocIdSetIterator.NO_MORE_DOCS, iter2.nextDoc())
    }
}
