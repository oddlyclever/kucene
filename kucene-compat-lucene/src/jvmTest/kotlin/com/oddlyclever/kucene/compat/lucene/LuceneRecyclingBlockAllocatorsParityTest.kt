package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.lucene.util.ByteBlockPool as LuceneByteBlockPool
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.Counter as LuceneCounter
import org.apache.lucene.util.RecyclingByteBlockAllocator as LuceneRecyclingByteBlockAllocator
import org.apache.lucene.util.RecyclingIntBlockAllocator as LuceneRecyclingIntBlockAllocator
import org.apache.lucene.util.ToStringUtils as LuceneToStringUtils

class LuceneRecyclingBlockAllocatorsParityTest {
    @Test
    fun recyclingAllocatorsAndBytesRefToStringMatchLucene106() {
        val lByteAlloc = LuceneRecyclingByteBlockAllocator(3, LuceneCounter.newCounter(false))
        val kByteAlloc = RecyclingByteBlockAllocator(3, ByteCounter())

        val lBlocks = Array<ByteArray?>(5) { lByteAlloc.getByteBlock() }
        val kBlocks = Array<ByteArray?>(5) { kByteAlloc.getByteBlock() }
        assertEquals(lByteAlloc.bytesUsed(), kByteAlloc.bytesUsed())

        lByteAlloc.recycleByteBlocks(lBlocks, 0, 5)
        kByteAlloc.recycleByteBlocks(kBlocks, 0, 5)
        assertEquals(lByteAlloc.numBufferedBlocks(), kByteAlloc.numBufferedBlocks())
        assertEquals(lByteAlloc.bytesUsed(), kByteAlloc.bytesUsed())

        assertEquals(lByteAlloc.freeBlocks(2), kByteAlloc.freeBlocks(2))
        assertEquals(lByteAlloc.numBufferedBlocks(), kByteAlloc.numBufferedBlocks())
        assertEquals(lByteAlloc.bytesUsed(), kByteAlloc.bytesUsed())

        val lIntAlloc = LuceneRecyclingIntBlockAllocator(256, 2, LuceneCounter.newCounter(false))
        val kIntAlloc = RecyclingIntBlockAllocator(256, 2, ByteCounter())
        val li = Array<IntArray?>(4) { lIntAlloc.getIntBlock() }
        val ki = Array<IntArray?>(4) { kIntAlloc.getIntBlock() }
        assertEquals(lIntAlloc.bytesUsed(), kIntAlloc.bytesUsed())
        lIntAlloc.recycleIntBlocks(li, 0, 4)
        kIntAlloc.recycleIntBlocks(ki, 0, 4)
        assertEquals(lIntAlloc.numBufferedBlocks(), kIntAlloc.numBufferedBlocks())
        assertEquals(lIntAlloc.bytesUsed(), kIntAlloc.bytesUsed())
        assertEquals(lIntAlloc.freeBlocks(5), kIntAlloc.freeBlocks(5))
        assertEquals(lIntAlloc.bytesUsed(), kIntAlloc.bytesUsed())

        assertEquals(LuceneByteBlockPool.BYTE_BLOCK_SIZE, ByteBlockPool.BYTE_BLOCK_SIZE)
        assertEquals(
            LuceneToStringUtils.bytesRefToString(LuceneBytesRef(byteArrayOf(0x03, 0x61, 0x62), 1, 2)),
            bytesRefToString(BytesRef(byteArrayOf(0x03, 0x61, 0x62), 1, 2)),
        )
        assertEquals(
            LuceneToStringUtils.bytesRefToString(LuceneBytesRef(byteArrayOf(-1, 5, 10))),
            bytesRefToString(BytesRef(byteArrayOf(-1, 5, 10))),
        )
    }
}
