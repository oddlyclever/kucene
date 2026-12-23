package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class RecyclingBlockAllocatorsTest {
    @Test
    fun byteAndIntAllocatorsRecycleRespectMaxBufferAndFreeBlocks() {
        val counter = ByteCounter()
        val byteAlloc = RecyclingByteBlockAllocator(maxBufferedBlocks = 2, bytesUsedCounter = counter)
        assertEquals(2, byteAlloc.maxBufferedBlocks())
        assertEquals(0, byteAlloc.numBufferedBlocks())
        assertEquals(0L, byteAlloc.bytesUsed())

        val b1 = byteAlloc.getByteBlock()
        val b2 = byteAlloc.getByteBlock()
        val b3 = byteAlloc.getByteBlock()
        assertEquals(3L * ByteBlockPool.BYTE_BLOCK_SIZE, byteAlloc.bytesUsed())

        val byteArr = arrayOf<ByteArray?>(b1, b2, b3)
        byteAlloc.recycleByteBlocks(byteArr, 0, 3)
        assertEquals(2, byteAlloc.numBufferedBlocks())
        assertEquals(2L * ByteBlockPool.BYTE_BLOCK_SIZE, byteAlloc.bytesUsed())

        val reused = byteAlloc.getByteBlock()
        assertSame(b2, reused)
        assertEquals(1, byteAlloc.numBufferedBlocks())
        assertEquals(1, byteAlloc.freeBlocks(4))
        assertEquals(0, byteAlloc.numBufferedBlocks())
        assertEquals(1L * ByteBlockPool.BYTE_BLOCK_SIZE, byteAlloc.bytesUsed())

        // Integration with ByteBlockPool
        val pool = ByteBlockPool(byteAlloc)
        pool.nextBuffer()
        pool.nextBuffer()
        pool.reset(zeroFillBuffers = false, reuseFirst = false)
        assertEquals(2, byteAlloc.numBufferedBlocks())

        // RecyclingIntBlockAllocator
        val intCounter = ByteCounter()
        val intAlloc = RecyclingIntBlockAllocator(blockSize = 128, maxBufferedBlocks = 2, bytesUsedCounter = intCounter)
        val i1 = intAlloc.getIntBlock()
        val i2 = intAlloc.getIntBlock()
        val i3 = intAlloc.getIntBlock()
        assertEquals(3L * 128L * 4L, intAlloc.bytesUsed())
        val intArr = arrayOf<IntArray?>(i1, i2, i3)
        intAlloc.recycleIntBlocks(intArr, 0, 3)
        assertEquals(2, intAlloc.numBufferedBlocks())
        assertEquals(2L * 128L * 4L, intAlloc.bytesUsed())
        assertSame(i2, intAlloc.getIntBlock())
        assertEquals(1, intAlloc.freeBlocks(1))
        assertEquals(1L * 128L * 4L, intAlloc.bytesUsed())
    }

    @Test
    fun bytesRefToStringFormatsSlicesAndBuilders() {
        val ref = BytesRef("hello".encodeToByteArray(), 1, 3)
        assertEquals("ell [65 6c 6c]", bytesRefToString(ref))
        val builder = BytesRefBuilder().apply { append(byteArrayOf(0x02, 0x0f)) }
        assertEquals("\u0002\u000f [2 f]", bytesRefToString(builder))
        assertEquals("null", bytesRefToString(null as BytesRef?))
    }
}
