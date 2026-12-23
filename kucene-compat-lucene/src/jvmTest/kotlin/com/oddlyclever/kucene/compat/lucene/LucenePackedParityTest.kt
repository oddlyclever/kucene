package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.store.ByteArrayDataInput as LuceneByteArrayDataInput
import org.apache.lucene.store.ByteArrayDataOutput as LuceneByteArrayDataOutput
import org.apache.lucene.store.ByteBuffersDirectory as LuceneByteBuffersDirectory
import org.apache.lucene.store.IOContext as LuceneIOContext
import org.apache.lucene.util.packed.BlockPackedReaderIterator as LuceneBlockPackedReaderIterator
import org.apache.lucene.util.packed.BlockPackedWriter as LuceneBlockPackedWriter
import org.apache.lucene.util.packed.GrowableWriter as LuceneGrowableWriter
import org.apache.lucene.util.packed.MonotonicBlockPackedReader as LuceneMonotonicBlockPackedReader
import org.apache.lucene.util.packed.MonotonicBlockPackedWriter as LuceneMonotonicBlockPackedWriter
import org.apache.lucene.util.packed.PackedDataInput as LucenePackedDataInput
import org.apache.lucene.util.packed.PackedDataOutput as LucenePackedDataOutput
import org.apache.lucene.util.packed.PackedInts as LucenePackedInts
import org.apache.lucene.util.packed.PackedLongValues as LucenePackedLongValues
import org.apache.lucene.util.packed.PagedGrowableWriter as LucenePagedGrowableWriter
import org.apache.lucene.util.packed.PagedMutable as LucenePagedMutable

class LucenePackedParityTest {

    private fun ByteArrayDirectory.readAll(name: String): ByteArray =
        openInput(name).use { inp ->
            ByteArray(inp.length.toInt()).also { buf -> inp.readBytes(buf, 0, buf.size) }
        }

    @Test
    fun testPackedDataIoCrossWireParity() {
        val widths = intArrayOf(1, 4, 7, 11, 16, 23, 37, 64)
        val vals = longArrayOf(1L, 9L, 77L, 1900L, 45_000L, 0x7A_BCDE, 0x1F_0000_0001L, -123_456_789L)

        // Kucene writes -> Lucene reads
        val kDir = ByteArrayDirectory()
        kDir.createOutput("k.bin").use { out ->
            val pOut = PackedDataOutput(out)
            for (i in widths.indices) pOut.writeLong(vals[i], widths[i])
            pOut.flush()
        }
        val kBytes = kDir.readAll("k.bin")
        val lIn = LucenePackedDataInput(LuceneByteArrayDataInput(kBytes))
        for (i in widths.indices) {
            assertEquals(vals[i], lIn.readLong(widths[i]))
        }

        // Lucene writes -> Kucene reads, exact byte parity
        val lBuf = ByteArray(128)
        val lBOut = LuceneByteArrayDataOutput(lBuf)
        val lpOut = LucenePackedDataOutput(lBOut)
        for (i in widths.indices) lpOut.writeLong(vals[i], widths[i])
        lpOut.flush()
        assertContentEquals(lBuf.copyOf(lBOut.position), kBytes)
    }

    @Test
    fun testBlockPackedCrossWireAndByteParity() {
        val rng = Random(5150)
        val values = LongArray(210) { idx ->
            when {
                idx < 64 -> 17L
                idx < 128 -> -200L + idx * 3L
                else -> rng.nextLong(-5_000_000L, 5_000_000L)
            }
        }

        val kDir = ByteArrayDirectory()
        kDir.createOutput("k_bp.bin").use { out ->
            val w = BlockPackedWriter(out, 64)
            for (v in values) w.add(v)
            w.finish()
        }
        val kBytes = kDir.readAll("k_bp.bin")

        val lDir = LuceneByteBuffersDirectory()
        lDir.createOutput("l_bp.bin", LuceneIOContext.DEFAULT).use { out ->
            val w = LuceneBlockPackedWriter(out, 64)
            for (v in values) w.add(v)
            w.finish()
        }
        val lBytes = lDir.openInput("l_bp.bin", LuceneIOContext.DEFAULT).use { inp ->
            ByteArray(inp.length().toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        assertContentEquals(lBytes, kBytes, "BlockPackedWriter wire bytes must match Lucene 10.6 byte-for-byte")

        // Cross-read: Lucene reads Kucene stream, Kucene reads Lucene stream
        val lIter = LuceneBlockPackedReaderIterator(
            LuceneByteArrayDataInput(kBytes),
            LucenePackedInts.VERSION_CURRENT,
            64,
            values.size.toLong(),
        )
        for (i in values.indices) {
            assertEquals(values[i], lIter.next())
        }

        kDir.createOutput("from_l.bin").use { it.writeBytes(lBytes, 0, lBytes.size) }
        kDir.openInput("from_l.bin").use { inp ->
            val kIter = BlockPackedReaderIterator(inp, PackedInts.VERSION_CURRENT, 64, values.size.toLong())
            kIter.skip(70L)
            assertEquals(values[70], kIter.next())
            for (i in 71 until values.size) {
                assertEquals(values[i], kIter.next())
            }
        }
    }

    @Test
    fun testMonotonicBlockPackedCrossWireAndByteParity() {
        val rng = Random(6161)
        val mono = LongArray(195)
        var acc = 42L
        for (i in mono.indices) {
            acc += rng.nextLong(0L, 15L)
            mono[i] = acc
        }

        val kDir = ByteArrayDirectory()
        kDir.createOutput("k_mbp.bin").use { out ->
            val w = MonotonicBlockPackedWriter(out, 64)
            for (v in mono) w.add(v)
            w.finish()
        }
        val kBytes = kDir.readAll("k_mbp.bin")

        val lDir = LuceneByteBuffersDirectory()
        lDir.createOutput("l_mbp.bin", LuceneIOContext.DEFAULT).use { out ->
            val w = LuceneMonotonicBlockPackedWriter(out, 64)
            for (v in mono) w.add(v)
            w.finish()
        }
        val lBytes = lDir.openInput("l_mbp.bin", LuceneIOContext.DEFAULT).use { inp ->
            ByteArray(inp.length().toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        assertContentEquals(lBytes, kBytes, "MonotonicBlockPackedWriter wire bytes must match Lucene 10.6 byte-for-byte")

        // Cross-read: Lucene reads Kucene bytes, Kucene reads Lucene bytes
        val kAsLuceneDir = LuceneByteBuffersDirectory()
        kAsLuceneDir.createOutput("k_copy.bin", LuceneIOContext.DEFAULT).use {
            it.writeBytes(kBytes, 0, kBytes.size)
        }
        kAsLuceneDir.openInput("k_copy.bin", LuceneIOContext.DEFAULT).use { inp ->
            val lReader = LuceneMonotonicBlockPackedReader.of(
                inp,
                LucenePackedInts.VERSION_CURRENT,
                64,
                mono.size.toLong(),
            )
            for (i in mono.indices) {
                assertEquals(mono[i], lReader.get(i.toLong()))
            }
        }

        kDir.createOutput("l_copy.bin").use { it.writeBytes(lBytes, 0, lBytes.size) }
        kDir.openInput("l_copy.bin").use { inp ->
            val kReader = MonotonicBlockPackedReader.of(inp, PackedInts.VERSION_CURRENT, 64, mono.size.toLong())
            for (i in mono.indices) {
                assertEquals(mono[i], kReader.get(i.toLong()))
            }
        }
    }

    @Test
    fun testPackedLongValuesGrowableAndPagedParity() {
        val rng = Random(7272)
        val kp = PackedLongValues.packedBuilder(64, PackedInts.COMPACT)
        val lp = LucenePackedLongValues.packedBuilder(64, LucenePackedInts.COMPACT)
        val km = PackedLongValues.monotonicBuilder(64, PackedInts.COMPACT)
        val lm = LucenePackedLongValues.monotonicBuilder(64, LucenePackedInts.COMPACT)

        var monoVal = 10L
        repeat(200) {
            val v = rng.nextLong(0L, 1_000_000L)
            kp.add(v)
            lp.add(v)
            monoVal += rng.nextLong(0L, 7L)
            km.add(monoVal)
            lm.add(monoVal)
        }
        val kPacked = kp.build()
        val lPacked = lp.build()
        val kMono = km.build()
        val lMono = lm.build()
        for (i in 0L until 200L) {
            assertEquals(lPacked.get(i), kPacked.get(i))
            assertEquals(lMono.get(i), kMono.get(i))
        }

        val kGw = GrowableWriter(2, 50, PackedInts.DEFAULT)
        val lGw = LuceneGrowableWriter(2, 50, LucenePackedInts.DEFAULT)
        val kPm = PagedMutable(140L, 64, 12, PackedInts.DEFAULT)
        val lPm = LucenePagedMutable(140L, 64, 12, LucenePackedInts.DEFAULT)
        val kPgw = PagedGrowableWriter(140L, 64, 3, PackedInts.DEFAULT)
        val lPgw = LucenePagedGrowableWriter(140L, 64, 3, LucenePackedInts.DEFAULT)
        for (i in 0 until 50) {
            val v = if (i == 49) -77L else rng.nextLong(0L, 100_000L)
            kGw.set(i, v)
            lGw.set(i, v)
            assertEquals(lGw.get(i), kGw.get(i))
        }
        for (i in 0L until 140L) {
            val v = rng.nextLong(0L, 4000L)
            kPm.set(i, v)
            lPm.set(i, v)
            kPgw.set(i, if (i == 139L) -12L else v)
            lPgw.set(i, if (i == 139L) -12L else v)
        }
        for (i in 0L until 140L) {
            assertEquals(lPm.get(i), kPm.get(i))
            assertEquals(lPgw.get(i), kPgw.get(i))
        }
    }
}
