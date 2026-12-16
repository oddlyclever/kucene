package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.INPUT_TYPE
import com.oddlyclever.kucene.compat.lucene.fst.IntsRefBuilder
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import org.apache.lucene.store.ByteArrayDataInput as LuceneByteArrayDataInput
import org.apache.lucene.store.ByteArrayDataOutput as LuceneByteArrayDataOutput
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.IntsRefBuilder as LuceneIntsRefBuilder
import org.apache.lucene.util.UnicodeUtil as LuceneUnicodeUtil
import org.apache.lucene.util.bkd.BKDConfig as LuceneBKDConfig
import org.apache.lucene.util.fst.FST as LuceneFST
import org.apache.lucene.util.fst.FSTCompiler as LuceneFSTCompiler
import org.apache.lucene.util.fst.PositiveIntOutputs as LucenePositiveIntOutputs
import org.apache.lucene.util.packed.PackedInts as LucenePackedInts
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneFstPackedBkdGapParityTest {

    @Test
    fun packedIntsFormatsEncodersAndStreamsMatchLucene1060() {
        assertEquals(LucenePackedInts.VERSION_START, PackedInts.VERSION_START)
        assertEquals(LucenePackedInts.VERSION_CURRENT, PackedInts.VERSION_CURRENT)

        for (bpv in listOf(3, 5, 8, 12, 16, 21, 32)) {
            assertEquals(
                LucenePackedInts.Format.PACKED.byteCount(LucenePackedInts.VERSION_CURRENT, 41, bpv),
                PackedInts.Format.PACKED.byteCount(PackedInts.VERSION_CURRENT, 41, bpv),
            )
            assertEquals(
                LucenePackedInts.Format.PACKED_SINGLE_BLOCK.byteCount(LucenePackedInts.VERSION_CURRENT, 41, bpv),
                PackedInts.Format.PACKED_SINGLE_BLOCK.byteCount(PackedInts.VERSION_CURRENT, 41, bpv),
            )
            assertEquals(
                LucenePackedInts.Format.PACKED_SINGLE_BLOCK.overheadPerValue(bpv),
                PackedInts.Format.PACKED_SINGLE_BLOCK.overheadPerValue(bpv),
            )
        }

        val lFb = LucenePackedInts.fastestFormatAndBits(100, 11, LucenePackedInts.FAST)
        val kFb = PackedInts.fastestFormatAndBits(100, 11, PackedInts.FAST)
        assertEquals(lFb.format.id, kFb.format.id)
        assertEquals(lFb.bitsPerValue, kFb.bitsPerValue)

        // Two-way byte-identical stream check: Lucene writer -> Kucene reader, Kucene writer -> Lucene reader
        for (kFmt in listOf(PackedInts.Format.PACKED, PackedInts.Format.PACKED_SINGLE_BLOCK)) {
            val lFmt = LucenePackedInts.Format.byId(kFmt.id)
            val bpv = 12
            val vals = LongArray(47) { (it * 19L) and 4095L }

            val lBuf = ByteArray(1024)
            val lOut = LuceneByteArrayDataOutput(lBuf)
            val lWriter = LucenePackedInts.getWriterNoHeader(lOut, lFmt, vals.size, bpv, LucenePackedInts.DEFAULT_BUFFER_SIZE)
            for (v in vals) lWriter.add(v)
            lWriter.finish()
            val lBytes = lBuf.copyOf(lOut.position)

            val kOut = ByteArrayDataOutput()
            val kWriter = PackedInts.getWriterNoHeader(kOut, kFmt, vals.size, bpv, PackedInts.DEFAULT_BUFFER_SIZE)
            for (v in vals) kWriter.add(v)
            kWriter.finish()
            val kBytes = kOut.toByteArray()

            assertContentEquals(lBytes, kBytes)

            val kIter = PackedInts.getReaderIteratorNoHeader(
                ByteArrayDataInput(lBytes),
                kFmt,
                PackedInts.VERSION_CURRENT,
                vals.size,
                bpv,
                PackedInts.DEFAULT_BUFFER_SIZE,
            )
            val lIter = LucenePackedInts.getReaderIteratorNoHeader(
                LuceneByteArrayDataInput(kBytes),
                lFmt,
                LucenePackedInts.VERSION_CURRENT,
                vals.size,
                bpv,
                LucenePackedInts.DEFAULT_BUFFER_SIZE,
            )
            for (i in vals.indices) {
                assertEquals(vals[i], kIter.next())
                assertEquals(vals[i], lIter.next())
            }
        }
    }

    @Test
    fun fstBuilderCopyUtf8BkdConfigAndFoldCaseMatchLucene1060() {
        val kBkd = BKDConfig.of(2, 2, 8)
        val lBkd = LuceneBKDConfig.of(2, 2, 8, LuceneBKDConfig.DEFAULT_MAX_POINTS_IN_LEAF_NODE)
        assertEquals(lBkd.numDims, kBkd.numDims)
        assertEquals(lBkd.numIndexDims, kBkd.numIndexDims)
        assertEquals(lBkd.bytesPerDim, kBkd.bytesPerDim)
        assertEquals(lBkd.packedBytesLength(), kBkd.packedBytesLength)
        assertEquals(lBkd.packedIndexBytesLength(), kBkd.packedIndexBytesLength)
        assertEquals(lBkd.bytesPerDoc(), kBkd.bytesPerDoc)

        for (cp in listOf('A'.code, 'z'.code, 0x00B5, 0x0130, 0x03C2, 0x1F600)) {
            assertEquals(LuceneUnicodeUtil.foldCase(cp), UnicodeUtil.foldCase(cp))
        }

        val sample = "Zürich-café-🚀"
        val kIrb = IntsRefBuilder().apply { copyUTF8Bytes(BytesRef.fromUtf8(sample)) }
        val lIrb = LuceneIntsRefBuilder().apply { copyUTF8Bytes(LuceneBytesRef(sample)) }
        assertContentEquals(lIrb.toIntsRef().let { it.ints.copyOfRange(it.offset, it.offset + it.length) }, kIrb.toIntsRef().toIntArray())

        val kCompiler = FstCompiler.Builder(INPUT_TYPE.Byte1, PositiveIntOutputs.getSingleton()).build()
        val lCompiler = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, LucenePositiveIntOutputs.getSingleton()).build()
        val scratch = LuceneIntsRefBuilder()
        for ((k, v) in listOf("alpha" to 1L, "beta" to 2L, "gamma" to 3L)) {
            kCompiler.add(BytesRef.fromUtf8(k), v)
            val b = k.encodeToByteArray()
            scratch.clear()
            for (byteVal in b) scratch.append(byteVal.toInt() and 0xFF)
            lCompiler.add(scratch.get(), v)
        }
        val kMeta = kCompiler.compile()!!
        val kFst = Fst.fromFSTReader(kMeta, kCompiler.getFSTReader())!!
        val lFst = LuceneFST.fromFSTReader(lCompiler.compile(), lCompiler.fstReader)!!
        assertEquals(lFst.numBytes(), kFst.numBytes())
        assertEquals(ByteSequenceOutputs.noOutput.toByteArray().toList(), ByteSequenceOutputs.getSingleton().noOutput.toByteArray().toList())
    }
}
