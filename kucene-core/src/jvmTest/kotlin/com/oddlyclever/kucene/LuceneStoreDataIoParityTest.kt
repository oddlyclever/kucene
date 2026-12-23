package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.IndexOutput
import org.apache.lucene.store.ByteArrayDataInput as LuceneByteArrayDataInput
import org.apache.lucene.store.ByteBuffersDataOutput
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Group-varint encoding, bulk reads and offset alignment match Lucene 10.6 byte for byte (issue #6). */
class LuceneStoreDataIoParityTest {
    @Test
    fun groupVIntsAreWireCompatibleBothWays() {
        val random = Random(6)
        for (limit in listOf(0, 1, 3, 4, 5, 8, 13, 64)) {
            val values = IntArray(limit) {
                when (random.nextInt(5)) {
                    0 -> random.nextInt(0, 256)
                    1 -> random.nextInt(256, 65536)
                    2 -> random.nextInt(65536, 1 shl 24)
                    3 -> random.nextInt()
                    else -> 0
                }
            }
            val lucene = ByteBuffersDataOutput()
            lucene.writeGroupVInts(values, limit)
            val lBytes = lucene.toArrayCopy()
            val kucene = ByteArrayDataOutput()
            kucene.writeGroupVInts(values, limit)
            assertContentEquals(lBytes, kucene.toByteArray(), "limit=$limit")

            val kRead = IntArray(limit)
            ByteArrayDataInput(lBytes).readGroupVInts(kRead, limit)
            assertContentEquals(values, kRead)
            val lRead = IntArray(limit)
            org.apache.lucene.util.GroupVIntUtil.readGroupVInts(LuceneByteArrayDataInput(kucene.toByteArray()), lRead, limit)
            assertContentEquals(values, lRead)
        }
    }

    @Test
    fun bulkReadsMatchLucene() {
        val out = ByteBuffersDataOutput()
        val ints = intArrayOf(1, -2, Int.MAX_VALUE, 0)
        val longs = longArrayOf(Long.MIN_VALUE, 5L)
        val floats = floatArrayOf(1.5f, -0f, Float.NaN)
        ints.forEach(out::writeInt)
        longs.forEach(out::writeLong)
        floats.forEach { out.writeInt(it.toRawBits()) }
        val input = ByteArrayDataInput(out.toArrayCopy())
        val ki = IntArray(6).also { input.readInts(it, 1, 4) }
        val kl = LongArray(2).also { input.readLongs(it, 0, 2) }
        val kf = FloatArray(3).also { input.readFloats(it, 0, 3) }
        assertContentEquals(intArrayOf(0) + ints + intArrayOf(0), ki)
        assertContentEquals(longs, kl)
        assertContentEquals(floats.map { it.toRawBits() }, kf.map { it.toRawBits() })
    }

    @Test
    fun alignOffsetMatchesLucene() {
        for (offset in listOf(0L, 1L, 7L, 8L, 9L, 1023L, 1L shl 40)) {
            for (alignment in listOf(1, 2, 8, 64, 4096)) {
                assertEquals(org.apache.lucene.store.IndexOutput.alignOffset(offset, alignment), IndexOutput.alignOffset(offset, alignment), "$offset/$alignment")
            }
        }
        assertFailsWith<IllegalArgumentException> { IndexOutput.alignOffset(-1, 8) }
        assertFailsWith<IllegalArgumentException> { IndexOutput.alignOffset(1, 3) }
    }
}
