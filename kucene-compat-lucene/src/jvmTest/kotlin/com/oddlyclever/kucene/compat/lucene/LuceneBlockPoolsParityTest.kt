package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.util.ByteBlockPool as LuceneByteBlockPool
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.BytesRefArray as LuceneBytesRefArray
import org.apache.lucene.util.BytesRefBuilder as LuceneBytesRefBuilder
import org.apache.lucene.util.BytesRefHash as LuceneBytesRefHash
import org.apache.lucene.util.Counter as LuceneCounter
import org.apache.lucene.util.FixedLengthBytesRefArray as LuceneFixedLengthBytesRefArray
import org.apache.lucene.util.IntBlockPool as LuceneIntBlockPool
import org.apache.lucene.util.PagedBytes as LucenePagedBytes

class LuceneBlockPoolsParityTest {

    @Test
    fun testByteBlockPoolAndIntBlockPoolParityWithLucene() {
        val kCounter = ByteCounter()
        val lCounter = LuceneCounter.newCounter()
        val kPool = ByteBlockPool(ByteBlockPool.DirectTrackingAllocator(kCounter))
        val lPool = LuceneByteBlockPool(LuceneByteBlockPool.DirectTrackingAllocator(lCounter))

        val rng = Random(1010)
        repeat(40) {
            val chunk = ByteArray(rng.nextInt(500, 2500)) { rng.nextInt().toByte() }
            kPool.append(chunk)
            lPool.append(chunk)
            assertEquals(lCounter.get(), kCounter.get())
            assertEquals(lPool.position, kPool.getPosition())
            assertEquals(lPool.byteUpto, kPool.byteUpto)
            assertEquals(lPool.byteOffset, kPool.byteOffset)
        }

        val total = kPool.getPosition().toInt()
        val kRead = ByteArray(total)
        val lRead = ByteArray(total)
        kPool.readBytes(0L, kRead, 0, total)
        lPool.readBytes(0L, lRead, 0, total)
        assertContentEquals(lRead, kRead)

        kPool.reset(zeroFillBuffers = true, reuseFirst = true)
        lPool.reset(true, true)
        assertEquals(lCounter.get(), kCounter.get())

        val kIntPool = IntBlockPool()
        val lIntPool = LuceneIntBlockPool()
        repeat(20_000) { idx ->
            if (kIntPool.intUpto == IntBlockPool.INT_BLOCK_SIZE) {
                kIntPool.nextBuffer()
                lIntPool.nextBuffer()
            }
            kIntPool.buffer!![kIntPool.intUpto++] = idx
            lIntPool.buffer[lIntPool.intUpto++] = idx
        }
        assertEquals(lIntPool.intOffset, kIntPool.intOffset)
        assertEquals(lIntPool.intUpto, kIntPool.intUpto)
        assertContentEquals(lIntPool.buffers[2], kIntPool.buffers[2])
    }

    @Test
    fun testBytesRefHashParityWithLucene() {
        val kHash = BytesRefHash()
        val lHash = LuceneBytesRefHash()
        val rng = Random(2020)
        val keys = List(300) {
            val len = if (it % 20 == 0) 210 else rng.nextInt(0, 20)
            ByteArray(len) { rng.nextInt(0, 6).toByte() }
        }

        for (raw in keys) {
            val kId = kHash.add(BytesRef(raw))
            val lId = lHash.add(LuceneBytesRef(raw))
            assertEquals(lId, kId)
            assertEquals(lHash.size(), kHash.size())
            assertEquals(lHash.byteStart(if (kId >= 0) kId else -kId - 1), kHash.byteStart(if (kId >= 0) kId else -kId - 1))
        }

        val lSpare = LuceneBytesRef()
        for (raw in keys) {
            val kFound = kHash.find(BytesRef(raw))
            val lFound = lHash.find(LuceneBytesRef(raw))
            assertEquals(lFound, kFound)
            assertContentEquals(lHash.get(lFound, lSpare).let {
                it.bytes.copyOfRange(it.offset, it.offset + it.length)
            }, kHash.get(kFound).toByteArray())
        }

        val kSorted = kHash.sort()
        val lSorted = lHash.sort()
        assertContentEquals(lSorted.copyOfRange(0, lHash.size()), kSorted.copyOfRange(0, kHash.size()))
    }

    @Test
    fun testPagedBytesParityWithLucene() {
        val rng = Random(3030)
        val kPaged = PagedBytes(blockBits = 8) // 256-byte pages
        val lPaged = LucenePagedBytes(8)

        val entries = List(60) { idx ->
            val len = if (idx % 7 == 0) rng.nextInt(128, 220) else rng.nextInt(0, 50)
            ByteArray(len) { rng.nextInt().toByte() }
        }
        val kPtrs = LongArray(entries.size)
        val lPtrs = LongArray(entries.size)
        for ((idx, b) in entries.withIndex()) {
            kPtrs[idx] = kPaged.copyUsingLengthPrefix(BytesRef(b))
            lPtrs[idx] = lPaged.copyUsingLengthPrefix(LuceneBytesRef(b))
            assertEquals(lPtrs[idx], kPtrs[idx])
        }

        val kReader = kPaged.freeze(trim = true)
        val lReader = lPaged.freeze(true)
        val lSpare = LuceneBytesRef()
        for (idx in entries.indices) {
            lReader.fill(lSpare, lPtrs[idx])
            val lBytes = lSpare.bytes.copyOfRange(lSpare.offset, lSpare.offset + lSpare.length)
            assertContentEquals(lBytes, kReader.fill(kPtrs[idx]).toByteArray())
        }

        // DataOutput + DataInput parity
        val kStreamPaged = PagedBytes(blockBits = 6)
        val lStreamPaged = LucenePagedBytes(6)
        val kOut = kStreamPaged.getDataOutput()
        val lOut = lStreamPaged.getDataOutput()
        val blob = ByteArray(500) { rng.nextInt().toByte() }
        kOut.writeBytes(blob, 0, blob.size)
        lOut.writeBytes(blob, 0, blob.size)
        assertEquals(lOut.position, kOut.getPosition())

        val kStreamReader = kStreamPaged.freeze(trim = false)
        val lStreamReader = lStreamPaged.freeze(false)
        lStreamReader.fillSlice(lSpare, 58L, 25)
        assertContentEquals(
            lSpare.bytes.copyOfRange(lSpare.offset, lSpare.offset + lSpare.length),
            kStreamReader.fillSlice(58L, 25).toByteArray(),
        )

        val kIn = kStreamPaged.getDataInput()
        val lIn = lStreamPaged.getDataInput()
        kIn.skipBytes(130L)
        lIn.skipBytes(130L)
        assertEquals(lIn.position, kIn.getPosition())
        val kChunk = ByteArray(200)
        val lChunk = ByteArray(200)
        kIn.readBytes(kChunk, 0, 200)
        lIn.readBytes(lChunk, 0, 200)
        assertContentEquals(lChunk, kChunk)
    }

    @Test
    fun testBytesRefArrayAndFixedLengthArrayParityWithLucene() {
        val rng = Random(4040)
        val kCounter = ByteCounter()
        val lCounter = LuceneCounter.newCounter()
        val kArr = BytesRefArray(kCounter)
        val lArr = LuceneBytesRefArray(lCounter)

        val items = List(180) {
            ByteArray(rng.nextInt(0, 16)) { rng.nextInt(0, 5).toByte() }
        }
        for (raw in items) {
            assertEquals(lArr.append(LuceneBytesRef(raw)), kArr.append(BytesRef(raw)))
        }

        // Stable natural order parity (preserves equal ordinals identically)
        val kState = kArr.sort(naturalOrder(), stable = true)
        val lState = lArr.sort(Comparator.naturalOrder(), true)
        val kIt = kArr.iterator(kState)
        val lIt = lArr.iterator(lState)
        while (true) {
            val lNext = lIt.next()
            val kNext = kIt.next()
            if (lNext == null) {
                assertEquals(null, kNext)
                break
            }
            assertContentEquals(lNext.bytes.copyOfRange(lNext.offset, lNext.offset + lNext.length), kNext!!.toByteArray())
            assertEquals(lIt.ord(), kIt.ord())
        }

        // FixedLengthBytesRefArray parity
        val kFixed = FixedLengthBytesRefArray(6)
        val lFixed = LuceneFixedLengthBytesRefArray(6)
        val lBuilder = LuceneBytesRefBuilder()
        repeat(150) {
            val raw = ByteArray(6) { rng.nextInt(0, 10).toByte() }
            assertEquals(lFixed.append(LuceneBytesRef(raw)), kFixed.append(BytesRef(raw)))
        }
        val kfIt = kFixed.iterator(naturalOrder())
        val lfIt = lFixed.iterator(Comparator.naturalOrder())
        while (true) {
            val lNext = lfIt.next()
            val kNext = kfIt.next()
            if (lNext == null) {
                assertEquals(null, kNext)
                break
            }
            lBuilder.copyBytes(lNext)
            assertContentEquals(lBuilder.get().bytes.copyOfRange(0, 6), kNext!!.toByteArray())
        }
    }
}
