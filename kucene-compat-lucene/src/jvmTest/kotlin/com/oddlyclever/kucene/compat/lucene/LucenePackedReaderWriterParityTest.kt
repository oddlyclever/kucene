package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.ByteBuffersIndexInput
import com.oddlyclever.kucene.store.ByteBuffersIndexOutput
import org.apache.lucene.store.ByteBuffersDataOutput as LuceneByteBuffersDataOutput
import org.apache.lucene.store.ByteBuffersIndexInput as LuceneByteBuffersIndexInput
import org.apache.lucene.store.ByteBuffersIndexOutput as LuceneByteBuffersIndexOutput
import org.apache.lucene.util.packed.DirectMonotonicReader as LuceneDirectMonotonicReader
import org.apache.lucene.util.packed.DirectMonotonicWriter as LuceneDirectMonotonicWriter
import org.apache.lucene.util.packed.DirectReader as LuceneDirectReader
import org.apache.lucene.util.packed.DirectWriter as LuceneDirectWriter
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LucenePackedReaderWriterParityTest {
    @Test
    fun testDirectWriterAndReaderWireParityWithLucene() {
        val widths = intArrayOf(1, 2, 4, 8, 12, 16, 20, 24, 28, 32, 48)
        for (bpv in widths) {
            val mask = if (bpv == 64) -1L else (1L shl bpv) - 1L
            val values = LongArray(95) { i -> ((i.toLong() * 31L + 13L) and mask) }

            val kOut = ByteBuffersDataOutput()
            val kw = DirectWriter.getInstance(kOut, values.size.toLong(), bpv)
            for (v in values) kw.add(v)
            kw.finish()
            val kBytes = ByteArray(kOut.size().toInt())
            kOut.toDataInput().readBytes(kBytes, 0, kBytes.size)

            val lOut = LuceneByteBuffersDataOutput()
            val lw = LuceneDirectWriter.getInstance(lOut, values.size.toLong(), bpv)
            for (v in values) lw.add(v)
            lw.finish()
            val lBytes = lOut.toArrayCopy()

            assertContentEquals(lBytes, kBytes, "Wire bytes differ for bpv=$bpv")

            // Cross-read Lucene bytes via Kucene DirectReader
            val kInput = ByteBuffersIndexInput(
                ByteBuffersDataOutput().apply { writeBytes(lBytes, 0, lBytes.size) }.toDataInput(),
                "cross",
            )
            val kReader = DirectReader.getInstance(kInput, bpv)
            for (i in values.indices) {
                assertEquals(values[i], kReader.get(i.toLong()), "Kucene reading Lucene bpv=$bpv idx=$i")
            }

            // Cross-read Kucene bytes via Lucene DirectReader
            val lBufOut = LuceneByteBuffersDataOutput().apply { writeBytes(kBytes, 0, kBytes.size) }
            val lInput = LuceneByteBuffersIndexInput(lBufOut.toDataInput(), "cross")
            val lReader = LuceneDirectReader.getInstance(lInput.randomAccessSlice(0L, kBytes.size.toLong()), bpv)
            for (i in values.indices) {
                assertEquals(values[i], lReader.get(i.toLong()), "Lucene reading Kucene bpv=$bpv idx=$i")
            }
        }
    }

    @Test
    fun testDirectMonotonicWireParityWithLucene() {
        val values = LongArray(150) { i -> i.toLong() * 11L + (i % 7) }
        val blockShift = 4

        val kMetaBuf = ByteBuffersDataOutput()
        val kDataBuf = ByteBuffersDataOutput()
        val kMetaOut = ByteBuffersIndexOutput(kMetaBuf, "meta", "meta")
        val kDataOut = ByteBuffersIndexOutput(kDataBuf, "data", "data")
        val kw = DirectMonotonicWriter.getInstance(kMetaOut, kDataOut, values.size.toLong(), blockShift)
        for (v in values) kw.add(v)
        kw.finish()
        val kMetaBytes = ByteArray(kMetaBuf.size().toInt()).also {
            kMetaBuf.toDataInput().readBytes(it, 0, it.size)
        }
        val kDataBytes = ByteArray(kDataBuf.size().toInt()).also {
            kDataBuf.toDataInput().readBytes(it, 0, it.size)
        }

        val lMetaBuf = LuceneByteBuffersDataOutput()
        val lDataBuf = LuceneByteBuffersDataOutput()
        val lMetaOut = LuceneByteBuffersIndexOutput(lMetaBuf, "meta", "meta")
        val lDataOut = LuceneByteBuffersIndexOutput(lDataBuf, "data", "data")
        val lw = LuceneDirectMonotonicWriter.getInstance(lMetaOut, lDataOut, values.size.toLong(), blockShift)
        for (v in values) lw.add(v)
        lw.finish()
        val lMetaBytes = lMetaBuf.toArrayCopy()
        val lDataBytes = lDataBuf.toArrayCopy()

        assertContentEquals(lMetaBytes, kMetaBytes, "Monotonic meta bytes differ")
        assertContentEquals(lDataBytes, kDataBytes, "Monotonic data bytes differ")

        // Cross-read Lucene output with Kucene DirectMonotonicReader
        val kMetaIn = ByteBuffersIndexInput(
            ByteBuffersDataOutput().apply { writeBytes(lMetaBytes, 0, lMetaBytes.size) }.toDataInput(),
            "lm",
        )
        val kDataIn = ByteBuffersIndexInput(
            ByteBuffersDataOutput().apply { writeBytes(lDataBytes, 0, lDataBytes.size) }.toDataInput(),
            "ld",
        )
        val kMeta = DirectMonotonicReader.loadMeta(kMetaIn, values.size.toLong(), blockShift)
        val kMono = DirectMonotonicReader.getInstance(kMeta, kDataIn)

        val lMetaIn = LuceneByteBuffersIndexInput(
            LuceneByteBuffersDataOutput().apply { writeBytes(kMetaBytes, 0, kMetaBytes.size) }.toDataInput(),
            "km",
        )
        val lDataIn = LuceneByteBuffersIndexInput(
            LuceneByteBuffersDataOutput().apply { writeBytes(kDataBytes, 0, kDataBytes.size) }.toDataInput(),
            "kd",
        )
        val lMeta = LuceneDirectMonotonicReader.loadMeta(lMetaIn, values.size.toLong(), blockShift)
        val lMono = LuceneDirectMonotonicReader.getInstance(lMeta, lDataIn.randomAccessSlice(0L, kDataBytes.size.toLong()))

        for (i in values.indices) {
            assertEquals(values[i], kMono.get(i.toLong()))
            assertEquals(values[i], lMono.get(i.toLong()))
            assertEquals(
                lMono.binarySearch(0L, values.size.toLong(), values[i]),
                kMono.binarySearch(0L, values.size.toLong(), values[i]),
            )
        }
        assertEquals(
            lMono.binarySearch(0L, values.size.toLong(), 77777L),
            kMono.binarySearch(0L, values.size.toLong(), 77777L),
        )
    }
}
