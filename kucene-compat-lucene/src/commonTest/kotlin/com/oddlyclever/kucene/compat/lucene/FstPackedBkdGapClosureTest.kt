package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.CharSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.FST
import com.oddlyclever.kucene.compat.lucene.fst.FSTMetadata
import com.oddlyclever.kucene.compat.lucene.fst.FSTPath
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.INPUT_TYPE
import com.oddlyclever.kucene.compat.lucene.fst.IntSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.NoOutputs
import com.oddlyclever.kucene.compat.lucene.fst.OffHeapFstStore
import com.oddlyclever.kucene.compat.lucene.fst.OnHeapFstStore
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FstPackedBkdGapClosureTest {

    @Test
    fun fstOutputsSingletonsBuilderStoresAndIntsRefCopyUtf8Work() {
        assertSame(ByteSequenceOutputs, ByteSequenceOutputs.getSingleton())
        assertSame(PositiveIntOutputs, PositiveIntOutputs.getSingleton())
        assertSame(NoOutputs, NoOutputs.getSingleton())
        assertSame(CharSequenceOutputs, CharSequenceOutputs.getSingleton())
        assertSame(IntSequenceOutputs, IntSequenceOutputs.getSingleton())

        val irb = IntsRefBuilder()
        irb.copyUTF8Bytes(BytesRef.fromUtf8("café🚀"))
        assertEquals(listOf('c'.code, 'a'.code, 'f'.code, 'é'.code, 0x1F680), irb.toIntsRef().toIntArray().toList())

        val builder = FstCompiler.Builder(INPUT_TYPE.Byte4, PositiveIntOutputs.getSingleton())
            .allowFixedLengthArcs(true)
            .directAddressingMaxOversizingFactor(1.0f)
            .suffixRAMLimitMB(16.0)
            .setVersion(Fst.VERSION_CURRENT)
        val compiler = builder.build()
        assertEquals(1.0f, compiler.directAddressingMaxOversizingFactor)

        val k1 = IntsRefBuilder().apply { copyUTF8Bytes(BytesRef.fromUtf8("alpha")) }
        val k2 = IntsRefBuilder().apply { copyUTF8Bytes(BytesRef.fromUtf8("beta")) }
        compiler.add(k1.toIntsRef(), 11L)
        compiler.add(k2.toIntsRef(), 23L)
        assertTrue(compiler.fstSizeInBytes() > 0L)
        assertEquals(compiler.fstSizeInBytes(), compiler.fstRamBytesUsed())

        val meta: FSTMetadata<Long> = assertNotNull(compiler.compile())
        val fst: FST<Long> = assertNotNull(Fst.fromFSTReader(meta, compiler.getFSTReader()))
        assertEquals(meta.numBytes, fst.numBytes())
        assertEquals(11L, fst.get(k1.toIntsRef().toIntArray()))
        assertEquals(23L, fst.get(k2.toIntsRef().toIntArray()))

        assertSame(compiler.getFSTReader(), compiler.getOnHeapReaderWriter())
        val onHeap = OnHeapFstStore(ByteArray(12))
        assertEquals(12L, onHeap.size())

        val dir = ByteArrayDirectory()
        dir.createOutput("fst.bin").use { out ->
            fst.save(ByteArrayDataOutput(), out)
        }
        dir.openInput("fst.bin").use { inp ->
            val offHeap = OffHeapFstStore(inp, 0L, inp.length)
            assertEquals(inp.length, offHeap.size())
        }

        // Verify FSTPath typealias compiles cleanly
        val arc = Fst.Arc<Long>()
        val path = FSTPath(0L, fst.getFirstArc(arc), IntsRefBuilder(), 1.0f, null, 0)
        assertEquals(0L, path.output)
    }

    @Test
    fun packedIntsFormatsEncodersDecodersWritersAndIteratorsRoundTrip() {
        PackedInts.checkVersion(PackedInts.VERSION_CURRENT)
        assertFailsWith<IllegalArgumentException> { PackedInts.checkVersion(1) }
        assertFailsWith<IllegalArgumentException> { PackedInts.checkVersion(99) }

        assertEquals(PackedInts.Format.PACKED, PackedInts.Format.byId(0))
        assertEquals(PackedInts.Format.PACKED_SINGLE_BLOCK, PackedInts.Format.byId(1))
        assertFailsWith<IllegalArgumentException> { PackedInts.Format.byId(99) }

        assertTrue(PackedInts.Format.PACKED.isSupported(13))
        assertTrue(PackedInts.Format.PACKED_SINGLE_BLOCK.isSupported(12))
        assertFalse(PackedInts.Format.PACKED_SINGLE_BLOCK.isSupported(13))
        assertEquals(0f, PackedInts.Format.PACKED.overheadRatio(5))
        assertTrue(PackedInts.Format.PACKED_SINGLE_BLOCK.overheadPerValue(10) > 0f)

        val fb = PackedInts.fastestFormatAndBits(100, 13, PackedInts.DEFAULT)
        assertEquals(PackedInts.Format.PACKED, fb.format)
        assertEquals(16, fb.bitsPerValue)

        val nullReader = PackedInts.NullReader.forCount(17)
        assertEquals(17, nullReader.size())
        assertEquals(0L, nullReader.get(10))

        for (format in listOf(PackedInts.Format.PACKED, PackedInts.Format.PACKED_SINGLE_BLOCK)) {
            val bpv = 5
            val values = LongArray(73) { (it * 7 % 31).toLong() }
            val out = ByteArrayDataOutput()
            val writer = PackedInts.getWriterNoHeader(out, format, values.size, bpv, PackedInts.DEFAULT_BUFFER_SIZE)
            assertEquals(-1, writer.ord())
            for (v in values) writer.add(v)
            assertEquals(values.size - 1, writer.ord())
            writer.finish()

            val bytes = out.toByteArray()
            assertEquals(format.byteCount(PackedInts.VERSION_CURRENT, values.size, bpv), bytes.size.toLong())

            val reader = PackedInts.getReaderIteratorNoHeader(
                ByteArrayDataInput(bytes),
                format,
                PackedInts.VERSION_CURRENT,
                values.size,
                bpv,
                PackedInts.DEFAULT_BUFFER_SIZE,
            )
            val decoded = LongArray(values.size)
            for (i in values.indices) {
                decoded[i] = reader.next()
                assertEquals(i, reader.ord())
            }
            assertContentEquals(values, decoded)

            // Also verify Encoder/Decoder long[] and byte[] block overloads
            val encoder = PackedInts.getEncoder(format, PackedInts.VERSION_CURRENT, bpv)
            val decoder = PackedInts.getDecoder(format, PackedInts.VERSION_CURRENT, bpv)
            val count = encoder.byteValueCount() * 2
            val srcInt = IntArray(count) { (it * 3) and 31 }
            val blkBytes = ByteArray(encoder.byteBlockCount() * 2)
            val dstInt = IntArray(count)
            encoder.encode(srcInt, 0, blkBytes, 0, 2)
            decoder.decode(blkBytes, 0, dstInt, 0, 2)
            assertContentEquals(srcInt, dstInt)

            val mut = PackedInts.getMutable(values.size, bpv, format)
            for (i in values.indices) mut.set(i, values[i])
            assertEquals(values[19], mut.get(19))
        }
    }

    @Test
    fun bkdConfigOfPointValuesAccessorsWriterMergeBlockPoolsAndUnicodeFoldCaseWork() {
        val cfg1 = BKDConfig.of(1, 1, 4)
        val cfg2 = BKDConfig.of(1, 1, 4)
        assertSame(cfg1, cfg2)
        assertEquals(4, cfg1.packedBytesLength)
        assertEquals(4, cfg1.packedIndexBytesLength)
        assertEquals(8, cfg1.bytesPerDoc)

        val dir = ByteArrayDirectory()
        val p1 = FieldPoints.fromPairs(0, cfg1, listOf(0 to NumericPointUtils.encodeInt(10), 1 to NumericPointUtils.encodeInt(20)))
        val p2 = FieldPoints.fromPairs(0, cfg1, listOf(0 to NumericPointUtils.encodeInt(30)))

        BkdWriter(cfg1).use { bw ->
            dir.createOutput("s1.kdm").use { m ->
                dir.createOutput("s1.kdi").use { i ->
                    dir.createOutput("s1.kdd").use { d ->
                        assertTrue(bw.writeField(p1, m, i, d))
                    }
                }
            }
            dir.createOutput("s2.kdm").use { m ->
                dir.createOutput("s2.kdi").use { i ->
                    dir.createOutput("s2.kdd").use { d ->
                        assertTrue(bw.writeField(p2, m, i, d))
                    }
                }
            }
        }

        val r1 = BkdReader(dir.openInput("s1.kdm"), dir.openInput("s1.kdi"), dir.openInput("s1.kdd"))
        val r2 = BkdReader(dir.openInput("s2.kdm"), dir.openInput("s2.kdi"), dir.openInput("s2.kdd"))
        assertEquals(1, r1.getNumDimensions())
        assertEquals(1, r1.getNumIndexDimensions())
        assertEquals(4, r1.getBytesPerDimension())
        assertEquals(2L, r1.size())
        assertEquals(2, r1.docCount)
        assertNotNull(r1.getPointTree())

        // Merge with doc 1 in r1 deleted (-1) and r2 doc 0 shifted to doc 1
        BkdWriter(cfg1).use { bw ->
            dir.createOutput("m.kdm").use { m ->
                dir.createOutput("m.kdi").use { i ->
                    dir.createOutput("m.kdd").use { d ->
                        assertTrue(bw.merge(m, i, d, listOf(r1, r2), listOf({ dId -> if (dId == 1) -1 else dId }, { dId -> dId + 1 })))
                    }
                }
            }
        }
        val merged = BkdReader(dir.openInput("m.kdm"), dir.openInput("m.kdi"), dir.openInput("m.kdd"))
        assertEquals(2L, merged.size())
        assertContentEquals(NumericPointUtils.encodeInt(10), merged.minPackedValue)
        assertContentEquals(NumericPointUtils.encodeInt(30), merged.maxPackedValue)

        // BlockPools + BytesRefHash AutoCloseable + UnicodeUtil.foldCase
        val pool = BytesRefBlockPool()
        val off = pool.addBytesRef(BytesRef.fromUtf8("hello"))
        val brb = BytesRefBuilder()
        pool.fillBytesRef(brb, off)
        assertEquals("hello", brb.get().utf8ToString())

        val hash = BytesRefHash()
        hash.add(BytesRef.fromUtf8("one"))
        hash.close()
        hash.reinit()
        assertEquals(0, hash.add(BytesRef.fromUtf8("two")))

        assertEquals('a'.code, UnicodeUtil.foldCase('A'.code))
        assertEquals(0x03BC, UnicodeUtil.foldCase(0x00B5))
    }
}
