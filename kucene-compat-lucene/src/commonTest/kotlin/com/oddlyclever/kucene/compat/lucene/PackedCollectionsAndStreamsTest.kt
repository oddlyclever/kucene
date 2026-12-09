package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PackedCollectionsAndStreamsTest {

    @Test
    fun testPackedMutableAndGrowableWriterAcrossBitWidths() {
        for (bpv in listOf(1, 2, 3, 5, 7, 8, 13, 21, 32, 47, 63, 64)) {
            val mask = if (bpv == 64) -1L else PackedInts.maxValue(bpv)
            val m = PackedInts.getMutable(100, bpv)
            val expected = LongArray(100) { idx ->
                val raw = idx.toLong() * 0x9E3779B97F4A7C15UL.toLong() + bpv
                raw and mask
            }
            for (i in expected.indices) {
                m.set(i, expected[i])
            }
            for (i in expected.indices) {
                assertEquals(expected[i], m.get(i), "Mismatch at i=$i bpv=$bpv")
            }
        }

        // GrowableWriter grows across positive and negative values
        val gw = GrowableWriter(1, 10)
        assertEquals(1, gw.getBitsPerValue())
        gw.set(0, 1L)
        gw.set(1, 255L)
        assertEquals(8, gw.getBitsPerValue())
        gw.set(2, -42L)
        assertEquals(64, gw.getBitsPerValue())
        assertEquals(1L, gw.get(0))
        assertEquals(255L, gw.get(1))
        assertEquals(-42L, gw.get(2))

        val resized = gw.resize(15)
        assertEquals(15, resized.size())
        assertEquals(-42L, resized.get(2))
        assertEquals(0L, resized.get(14))
    }

    @Test
    fun testPackedDataIoAndPagedMutables() {
        val dir = ByteArrayDirectory()
        val widths = intArrayOf(1, 3, 7, 12, 17, 32, 41, 64)
        val vals = longArrayOf(1L, 5L, 111L, 3000L, 99_999L, 0xCAFEBABEL, 0x123_4567_89ABL, -777_777_777L)
        dir.createOutput("bits.bin").use { out ->
            val bitOut = PackedDataOutput(out)
            for (i in widths.indices) {
                bitOut.writeLong(vals[i], widths[i])
            }
            bitOut.flush()
            bitOut.writeLong(13L, 4)
            bitOut.flush()
        }
        dir.openInput("bits.bin").use { inp ->
            val bitIn = PackedDataInput(inp)
            for (i in widths.indices) {
                assertEquals(vals[i], bitIn.readLong(widths[i]))
            }
            bitIn.skipToNextByte()
            assertEquals(13L, bitIn.readLong(4))
        }

        val pm = PagedMutable(size = 150L, pageSize = 64, bitsPerValue = 16)
        pm.set(0L, 11L)
        pm.set(64L, 222L)
        pm.set(149L, 65_535L)
        val pmResized = pm.grow(200L)
        assertTrue(pmResized.size() >= 200L)
        assertEquals(11L, pmResized.get(0L))
        assertEquals(222L, pmResized.get(64L))
        assertEquals(65_535L, pmResized.get(149L))

        val pgw = PagedGrowableWriter(size = 140L, pageSize = 64, startBitsPerValue = 2)
        pgw.set(10L, 3L)
        pgw.set(70L, 50_000L)
        pgw.set(139L, -999L)
        val pgwGrown = pgw.grow()
        assertEquals(3L, pgwGrown.get(10L))
        assertEquals(50_000L, pgwGrown.get(70L))
        assertEquals(-999L, pgwGrown.get(139L))
    }

    @Test
    fun testPackedLongValuesBuildersAndIterators() {
        val rng = Random(4242)
        val packedBuilder = PackedLongValues.packedBuilder(pageSize = 64)
        val deltaBuilder = PackedLongValues.deltaPackedBuilder(pageSize = 64)
        val monoBuilder = PackedLongValues.monotonicBuilder(pageSize = 64)

        val raw = LongArray(200) { rng.nextLong(0L, 500_000L) }
        val deltaBase = LongArray(200) { 10_000_000L + rng.nextLong(-50L, 500L) }
        val mono = LongArray(200)
        var acc = 100L
        for (i in mono.indices) {
            acc += rng.nextLong(0L, 12L)
            mono[i] = acc
        }

        for (v in raw) packedBuilder.add(v)
        packedBuilder.add(77L, 5)
        for (v in deltaBase) deltaBuilder.add(v)
        for (v in mono) monoBuilder.add(v)

        val p = packedBuilder.build()
        val d = deltaBuilder.build()
        val m = monoBuilder.build()
        assertEquals(205L, p.size())
        assertEquals(200L, d.size())
        assertEquals(200L, m.size())

        assertFailsWith<IllegalStateException> { packedBuilder.add(1L) }

        for (i in raw.indices) assertEquals(raw[i], p.get(i.toLong()))
        for (i in 200 until 205) assertEquals(77L, p.get(i.toLong()))

        val dIter = d.iterator()
        for (i in deltaBase.indices) {
            assertTrue(dIter.hasNext())
            assertEquals(deltaBase[i], dIter.next())
            assertEquals(deltaBase[i], d.get(i.toLong()))
        }
        assertFalse(dIter.hasNext())

        val mIter = m.iterator()
        for (i in mono.indices) {
            assertTrue(mIter.hasNext())
            assertEquals(mono[i], mIter.next())
            assertEquals(mono[i], m.get(i.toLong()))
        }
        assertFalse(mIter.hasNext())
    }

    @Test
    fun testBlockPackedAndMonotonicStreams() {
        val dir = ByteArrayDirectory()
        val rng = Random(8888)
        val values = LongArray(205) { idx ->
            when {
                idx < 64 -> 42L // all equal block (bpv=0)
                idx < 128 -> -1000L + idx // negative cluster
                else -> rng.nextLong(-10_000_000_000L, 10_000_000_000L) // wide values + partial block
            }
        }

        dir.createOutput("bp.bin").use { out ->
            val writer = BlockPackedWriter(out, blockSize = 64)
            for (v in values) writer.add(v)
            assertEquals(values.size.toLong(), writer.ord())
            writer.finish()
        }

        dir.openInput("bp.bin").use { inp ->
            val reader = BlockPackedReaderIterator(inp, PackedInts.VERSION_CURRENT, 64, values.size.toLong())
            reader.skip(70L)
            assertEquals(70L, reader.ord())
            assertEquals(values[70], reader.next())
            val batch = reader.next(200)
            assertContentEquals(values.copyOfRange(71, 128), batch)
            val tail = mutableListOf<Long>()
            while (reader.ord() < values.size) {
                tail.add(reader.next())
            }
            assertContentEquals(values.copyOfRange(128, values.size), tail.toLongArray())
        }

        // MonotonicBlockPackedWriter / Reader
        val mono = LongArray(150)
        var cur = 500L
        for (i in mono.indices) {
            cur += rng.nextLong(0L, 9L)
            mono[i] = cur
        }
        dir.createOutput("mbp.bin").use { out ->
            val writer = MonotonicBlockPackedWriter(out, blockSize = 64)
            for (v in mono) writer.add(v)
            writer.finish()
        }
        dir.openInput("mbp.bin").use { inp ->
            val mr = MonotonicBlockPackedReader.of(inp, PackedInts.VERSION_CURRENT, 64, mono.size.toLong())
            assertEquals(mono.size.toLong(), mr.size())
            for (i in mono.indices) {
                assertEquals(mono[i], mr.get(i.toLong()))
            }
        }
    }
}
