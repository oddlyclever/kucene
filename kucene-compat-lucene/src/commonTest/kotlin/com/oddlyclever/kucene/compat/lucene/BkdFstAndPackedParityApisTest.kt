package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as FstBytesRef
import com.oddlyclever.kucene.compat.lucene.fst.BytesRefFSTEnum
import com.oddlyclever.kucene.compat.lucene.fst.FST
import com.oddlyclever.kucene.compat.lucene.fst.FSTCompiler
import com.oddlyclever.kucene.compat.lucene.fst.FSTReader
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefFSTEnum
import com.oddlyclever.kucene.compat.lucene.fst.OffHeapFSTStore
import com.oddlyclever.kucene.compat.lucene.fst.OnHeapFSTStore
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.compat.lucene.fst.Util
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.ByteBuffersIndexInput
import com.oddlyclever.kucene.store.ByteBuffersIndexOutput
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class BkdFstAndPackedParityApisTest {
    @Test
    fun testFstAndBkdLuceneNamedAliases() {
        val compiler = FSTCompiler(InputType.Byte1, PositiveIntOutputs)
        compiler.add(FstBytesRef.fromUtf8("cat"), 10L)
        compiler.add(FstBytesRef.fromUtf8("dog"), 25L)
        val fst: FST<Long> = compiler.compileToFst()!!
        assertNotNull(fst.getBytesReader())
        assertTrue(OnHeapFSTStore(ByteArray(0)) is FSTReader)
        assertTrue(OffHeapFSTStore(ByteBuffersIndexInput(ByteBuffersDataOutput().toDataInput(), "fst"), 0L, 0L) is FSTReader)

        assertEquals(10L, Util.get(fst, FstBytesRef.fromUtf8("cat")))
        assertEquals(25L, Util.get(fst, FstBytesRef.fromUtf8("dog")))

        val bytesEnum = BytesRefFSTEnum(fst)
        assertEquals(10L, bytesEnum.next()?.output)
        assertEquals(25L, bytesEnum.next()?.output)

        val intsEnum = IntsRefFSTEnum(fst)
        assertEquals(10L, intsEnum.next()?.output)

        val config = BKDConfig(numDims = 2, numIndexDims = 2, bytesPerDim = 4, maxPointsInLeafNode = 64)
        assertEquals(8, config.packedBytesLength)
    }

    @Test
    fun testDirectWriterAndReaderAllBitWidthsAndBuffers() {
        val widths = DirectPacked.SUPPORTED_BITS_PER_VALUE
        for (bpv in widths) {
            val mask = if (bpv == 64) -1L else (1L shl bpv) - 1L
            val values = LongArray(130) { i ->
                val raw = (i.toLong() * 0x12345L + 7L)
                raw and mask
            }
            val out = ByteArrayDataOutput()
            val writer = DirectWriter.getInstance(out, values.size.toLong(), bpv)
            for (v in values) writer.add(v)
            writer.finish()

            val bytes = out.toByteArray()
            assertEquals(DirectWriter.bytesRequired(values.size.toLong(), bpv).toInt(), bytes.size)

            val slice = ByteBuffersIndexInput(
                ByteBuffersDataOutput().apply { writeBytes(bytes, 0, bytes.size) }.toDataInput(),
                "packed-$bpv",
            )
            val reader = DirectReader.getInstance(slice, bpv)
            val mergeReader = DirectReader.getMergeInstance(slice, bpv, 0L, values.size.toLong())
            for (i in values.indices) {
                assertEquals(values[i], reader.get(i.toLong()), "bpv=$bpv idx=$i")
                assertEquals(values[i], mergeReader.get(i.toLong()), "merge bpv=$bpv idx=$i")
            }
        }
        assertEquals(4, DirectWriter.bitsRequired(15L))
        assertEquals(64, DirectWriter.unsignedBitsRequired(-1L))
        assertFailsWith<IllegalArgumentException> { DirectWriter.bitsRequired(-1L) }
    }

    @Test
    fun testDirectMonotonicWriterReaderAndBinarySearch() {
        val values = LongArray(200) { i -> i.toLong() * 7L + (i % 5) }
        val metaBuf = ByteBuffersDataOutput()
        val dataBuf = ByteBuffersDataOutput()
        val metaOut = ByteBuffersIndexOutput(metaBuf, "meta", "meta")
        val dataOut = ByteBuffersIndexOutput(dataBuf, "data", "data")

        val writer = DirectMonotonicWriter.getInstance(metaOut, dataOut, values.size.toLong(), blockShift = 4)
        for (v in values) writer.add(v)
        writer.finish()

        val metaIn = ByteBuffersIndexInput(metaBuf.toDataInput(), "meta")
        val dataIn = ByteBuffersIndexInput(dataBuf.toDataInput(), "data")
        val meta = DirectMonotonicReader.loadMeta(metaIn, values.size.toLong(), blockShift = 4)
        val reader = DirectMonotonicReader.getInstance(meta, dataIn)

        for (i in values.indices) {
            assertEquals(values[i], reader.get(i.toLong()), "idx=$i")
            assertEquals(i.toLong(), reader.binarySearch(0L, values.size.toLong(), values[i]))
        }
        // Check missing key insertion point
        val miss = reader.binarySearch(0L, values.size.toLong(), -10L)
        assertEquals(-1L, miss)

        // Check all-zero Meta optimization path
        val zeroMetaBuf = ByteBuffersDataOutput()
        val zeroDataBuf = ByteBuffersDataOutput()
        val zmOut = ByteBuffersIndexOutput(zeroMetaBuf, "zmeta", "zmeta")
        val zdOut = ByteBuffersIndexOutput(zeroDataBuf, "zdata", "zdata")
        val zw = DirectMonotonicWriter.getInstance(zmOut, zdOut, 8L, 2)
        repeat(8) { zw.add(0L) }
        zw.finish()
        val zMetaIn = ByteBuffersIndexInput(zeroMetaBuf.toDataInput(), "zmeta")
        val zDataIn = ByteBuffersIndexInput(zeroDataBuf.toDataInput(), "zdata")
        val zMeta = DirectMonotonicReader.loadMeta(zMetaIn, 8L, 2)
        val zReader = DirectMonotonicReader.getInstance(zMeta, zDataIn)
        for (i in 0L until 8L) assertEquals(0L, zReader.get(i))
    }
}
