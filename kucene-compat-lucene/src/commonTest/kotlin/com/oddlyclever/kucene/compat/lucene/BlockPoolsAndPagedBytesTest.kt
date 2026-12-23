package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BlockPoolsAndPagedBytesTest {

    @Test
    fun testBytesRefBuilderOperations() {
        val builder = BytesRefBuilder()
        assertEquals(0, builder.length())

        builder.append(0x41.toByte())
        builder.append(byteArrayOf(0x42, 0x43, 0x44), offset = 1, length = 2)
        builder.append(BytesRef.fromUtf8("!"))
        assertEquals("ACD!", builder.get().utf8ToString())

        val copy = builder.toBytesRef()
        builder.setByteAt(0, 'Z'.code.toByte())
        assertEquals("ACD!", copy.utf8ToString())
        assertEquals("ZCD!", builder.get().utf8ToString())

        builder.copyChars("hello-kucene")
        assertEquals("hello-kucene", builder.get().utf8ToString())

        builder.setLength(5)
        assertEquals("hello", builder.get().utf8ToString())

        val other = BytesRefBuilder()
        other.copyBytes(BytesRef.fromUtf8("-world"))
        builder.append(other)
        assertEquals("hello-world", builder.get().utf8ToString())

        builder.clear()
        assertEquals(0, builder.length())
    }

    @Test
    fun testByteBlockPoolAndIntBlockPoolAcrossBoundaries() {
        val counter = ByteCounter()
        val pool = ByteBlockPool(ByteBlockPool.DirectTrackingAllocator(counter))
        assertEquals(0L, pool.getPosition())

        // Append payload spanning 2 blocks (> 32 KiB)
        val payload = ByteArray(40_000) { (it * 13 + 7).toByte() }
        pool.append(payload)
        assertEquals(40_000L, pool.getPosition())
        assertEquals(2L * ByteBlockPool.BYTE_BLOCK_SIZE, counter.get())

        assertEquals(payload[0], pool.readByte(0L))
        assertEquals(payload[39_999], pool.readByte(39_999L))

        val crossSlice = pool.getBytesRef(ByteBlockPool.BYTE_BLOCK_SIZE - 50L, 120)
        assertContentEquals(
            payload.copyOfRange(ByteBlockPool.BYTE_BLOCK_SIZE - 50, ByteBlockPool.BYTE_BLOCK_SIZE + 70),
            crossSlice.toByteArray(),
        )

        // Copy from srcPool into dstPool
        val dst = ByteBlockPool()
        dst.append(pool, ByteBlockPool.BYTE_BLOCK_SIZE - 10L, 25)
        val copied = ByteArray(25)
        dst.readBytes(0L, copied, 0, 25)
        assertContentEquals(
            payload.copyOfRange(ByteBlockPool.BYTE_BLOCK_SIZE - 10, ByteBlockPool.BYTE_BLOCK_SIZE + 15),
            copied,
        )

        // Reset reusing first buffer zeroes it
        pool.reset(zeroFillBuffers = true, reuseFirst = true)
        assertEquals(ByteBlockPool.BYTE_BLOCK_SIZE.toLong(), counter.get())
        assertEquals(0L, pool.getPosition())
        assertEquals(0.toByte(), pool.buffer!![0])

        pool.reset(zeroFillBuffers = false, reuseFirst = false)
        assertEquals(0L, counter.get())

        // IntBlockPool
        val intPool = IntBlockPool()
        intPool.nextBuffer()
        for (i in 0 until IntBlockPool.INT_BLOCK_SIZE + 10) {
            if (intPool.intUpto == IntBlockPool.INT_BLOCK_SIZE) {
                intPool.nextBuffer()
            }
            intPool.buffer!![intPool.intUpto++] = i
        }
        assertEquals(IntBlockPool.INT_BLOCK_SIZE, intPool.intOffset)
        assertEquals(10, intPool.intUpto)
        assertEquals(IntBlockPool.INT_BLOCK_SIZE + 9, intPool.buffers[1]!![9])
        intPool.reset(zeroFillBuffers = true, reuseFirst = true)
        assertEquals(0, intPool.intOffset)
        assertEquals(0, intPool.intUpto)
        assertEquals(0, intPool.buffers[0]!![0])
    }

    @Test
    fun testBytesRefBlockPoolAndHash() {
        val blockPool = BytesRefBlockPool()
        assertFailsWith<MaxBytesLengthExceededException> {
            blockPool.addBytesRef(BytesRef(ByteArray(ByteBlockPool.BYTE_BLOCK_SIZE - 1)))
        }

        val hash = BytesRefHash()
        val idA = hash.add(BytesRef.fromUtf8("beta"))
        val idB = hash.add(BytesRef.fromUtf8("alpha"))
        val dupA = hash.add(BytesRef.fromUtf8("beta"))
        assertEquals(0, idA)
        assertEquals(1, idB)
        assertEquals(-1, dupA)
        assertEquals(0, hash.find(BytesRef.fromUtf8("beta")))
        assertEquals(1, hash.find(BytesRef.fromUtf8("alpha")))
        assertEquals(-1, hash.find(BytesRef.fromUtf8("missing")))

        // Add enough entries to trigger multiple rehashes and include > 128 byte entries
        for (i in 0 until 200) {
            val s = if (i % 10 == 0) "long-" + "x".repeat(200) + "-$i" else "item-$i"
            assertEquals(2 + i, hash.add(BytesRef.fromUtf8(s)))
        }
        assertEquals(202, hash.size())

        val sorted = hash.sort()
        for (i in 1 until hash.size()) {
            assertTrue(hash.get(sorted[i - 1]) < hash.get(sorted[i]))
        }

        hash.clear()
        hash.reinit()
        assertEquals(0, hash.size())
        assertEquals(0, hash.addByPoolOffset(16))
        assertEquals(-1, hash.addByPoolOffset(16))
        assertEquals(16, hash.byteStart(0))
    }

    @Test
    fun testPagedBytesReadersWritersAndPrefixEncoding() {
        val paged = PagedBytes(blockBits = 6) // 64-byte pages
        val out = paged.getDataOutput()
        val raw = ByteArray(200) { (it * 5 + 1).toByte() }
        out.writeByte(raw[0])
        out.writeBytes(raw, 1, raw.size - 1)
        assertEquals(200L, out.getPosition())

        assertFailsWith<IllegalStateException> { paged.getDataInput() }
        val reader = paged.freeze(trim = true)
        assertFailsWith<IllegalStateException> { paged.freeze(trim = false) }
        assertFailsWith<IllegalStateException> { paged.getDataOutput() }

        assertEquals(raw[75], reader.getByte(75L))
        // Cross-page slice
        assertContentEquals(raw.copyOfRange(55, 85), reader.fillSlice(55L, 30).toByteArray())

        val input = paged.getDataInput()
        val buf = ByteArray(100)
        input.readBytes(buf, 0, 100)
        assertContentEquals(raw.copyOfRange(0, 100), buf)
        val clone = input.clone()
        clone.skipBytes(50)
        assertEquals(150L, clone.getPosition())
        assertEquals(raw[150], clone.readByte())

        // Length-prefix encoding (< 128 and >= 128 bytes)
        val prefixPaged = PagedBytes(blockBits = 10) // 1024-byte pages
        val small = BytesRef.fromUtf8("short")
        val large = BytesRef(ByteArray(300) { (it and 0x7F).toByte() })
        val p1 = prefixPaged.copyUsingLengthPrefix(small)
        val p2 = prefixPaged.copyUsingLengthPrefix(large)
        val pReader = prefixPaged.freeze(trim = false)
        assertEquals(small, pReader.fill(p1))
        assertEquals(large, pReader.fill(p2))

        // IndexInput copy
        val dir = ByteArrayDirectory()
        dir.createOutput("data.bin").use { o ->
            o.writeBytes(raw, 0, raw.size)
        }
        val fromInput = PagedBytes(blockBits = 6)
        dir.openInput("data.bin").use { inp ->
            fromInput.copy(inp, raw.size.toLong())
        }
        val r2 = fromInput.freeze(trim = true)
        assertContentEquals(raw.copyOfRange(50, 90), r2.fillSlice(50L, 40).toByteArray())
    }

    @Test
    fun testBytesRefArrayAndFixedLengthArray() {
        val counter = ByteCounter()
        val array = BytesRefArray(counter)
        val inputs = listOf("delta", "alpha", "charlie", "alpha", "bravo")
        for ((idx, s) in inputs.withIndex()) {
            assertEquals(idx, array.append(BytesRef.fromUtf8(s)))
        }
        assertEquals(5, array.size())
        assertEquals("charlie", array.get(2).utf8ToString())

        val stableState = array.sort(naturalOrder(), stable = true)
        val it = array.iterator(stableState)
        val seen = mutableListOf<Pair<String, Int>>()
        while (true) {
            val next = it.next() ?: break
            seen.add(next.utf8ToString() to it.ord())
        }
        assertEquals(
            listOf("alpha" to 1, "alpha" to 3, "bravo" to 4, "charlie" to 2, "delta" to 0),
            seen,
        )

        // Reverse comparator
        val revIt = array.iterator(reverseOrder())
        val revSeen = mutableListOf<String>()
        while (true) {
            val next = revIt.next() ?: break
            revSeen.add(next.utf8ToString())
        }
        assertEquals(listOf("delta", "charlie", "bravo", "alpha", "alpha"), revSeen)

        array.clear()
        assertEquals(0, array.size())
        assertNull(array.iterator().next())

        // FixedLengthBytesRefArray
        val fixed = FixedLengthBytesRefArray(valueLength = 4)
        assertFailsWith<IllegalArgumentException> {
            fixed.append(BytesRef.fromUtf8("abc"))
        }
        val rng = Random(909)
        val values = List(120) {
            ByteArray(4) { rng.nextInt(0, 256).toByte() }
        }
        for ((idx, b) in values.withIndex()) {
            assertEquals(idx, fixed.append(BytesRef(b)))
        }
        val fit = fixed.iterator(naturalOrder())
        val sortedActual = mutableListOf<ByteArray>()
        while (true) {
            val next = fit.next() ?: break
            sortedActual.add(next.toByteArray())
        }
        val sortedExpected = values.map { BytesRef(it) }.sorted()
        assertEquals(sortedExpected.size, sortedActual.size)
        for (i in sortedExpected.indices) {
            assertContentEquals(sortedExpected[i].toByteArray(), sortedActual[i])
        }
    }
}
