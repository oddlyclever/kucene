package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as KuceneBytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.NoOutputs
import com.oddlyclever.kucene.compat.lucene.fst.OffHeapFstStore
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.store.ByteBuffersDataInput
import org.apache.lucene.store.ByteBuffersDataOutput
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.IntsRef
import org.apache.lucene.util.fst.ByteSequenceOutputs as LuceneByteSequenceOutputs
import org.apache.lucene.util.fst.FST as LuceneFST
import org.apache.lucene.util.fst.FSTCompiler as LuceneFSTCompiler
import org.apache.lucene.util.fst.NoOutputs as LuceneNoOutputs
import org.apache.lucene.util.fst.OffHeapFSTStore as LuceneOffHeapFSTStore
import org.apache.lucene.util.fst.PositiveIntOutputs as LucenePositiveIntOutputs
import org.apache.lucene.util.fst.Util as LuceneFstUtil
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LuceneFstCompatibilityTest {
    private fun buildRichByteCorpus(): List<Pair<ByteArray, ByteArray>> {
        val map = linkedMapOf<String, String>()
        map[""] = "empty-root"
        // Continuous branch ('a'..'p', 16 consecutive)
        for (ch in 'a'..'p') {
            map["c_$ch"] = "cont-$ch"
        }
        // Sparse direct-addressing branch (gaps every 2 over 26 letters)
        for (ch in 'a'..'z' step 2) {
            map["d_$ch"] = "da-$ch"
        }
        // Wide-gap binary-search branch (>12 sparse chars)
        for (code in listOf(33, 40, 48, 57, 65, 77, 90, 95, 97, 109, 122, 126)) {
            map["b_${code.toChar()}"] = "bs-$code"
        }
        // 500 terms with shared prefixes and repeated suffixes to exercise NodeHash
        for (i in 0 until 500) {
            val prefix = "term_${(i / 25).toString().padStart(2, '0')}"
            val suffix = "item_${(i % 25).toString().padStart(2, '0')}"
            map["$prefix/$suffix"] = "out-${i % 17}-$i"
        }
        return map.entries
            .map { it.key.encodeToByteArray() to it.value.encodeToByteArray() }
            .sortedWith { a, b -> KuceneBytesRef(a.first).compareTo(KuceneBytesRef(b.first)) }
    }

    @Test
    fun byteSequenceFstIsByteIdenticalToLucene10AcrossOptions() {
        val entries = buildRichByteCorpus()

        data class Config(
            val allowFixed: Boolean,
            val oversizing: Float,
            val version: Int,
            val suffixRamMB: Double,
        )

        val configs = listOf(
            Config(allowFixed = true, oversizing = 1.0f, version = Fst.VERSION_CURRENT, suffixRamMB = 32.0),
            Config(allowFixed = true, oversizing = -1.0f, version = Fst.VERSION_CURRENT, suffixRamMB = 32.0),
            Config(allowFixed = false, oversizing = 1.0f, version = Fst.VERSION_CURRENT, suffixRamMB = 32.0),
            Config(allowFixed = true, oversizing = 1.0f, version = Fst.VERSION_90, suffixRamMB = 32.0),
            Config(allowFixed = true, oversizing = 1.0f, version = Fst.VERSION_CURRENT, suffixRamMB = 0.0),
        )

        for (cfg in configs) {
            val lCompiler = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, LuceneByteSequenceOutputs.getSingleton())
                .allowFixedLengthArcs(cfg.allowFixed)
                .directAddressingMaxOversizingFactor(cfg.oversizing)
                .setVersion(cfg.version)
                .suffixRAMLimitMB(cfg.suffixRamMB)
                .build()
            val kCompiler = FstCompiler(
                inputType = InputType.Byte1,
                outputs = ByteSequenceOutputs,
                allowFixedLengthArcs = cfg.allowFixed,
                directAddressingMaxOversizingFactor = cfg.oversizing,
                suffixRamLimitMB = cfg.suffixRamMB,
                version = cfg.version,
            )

            for ((k, v) in entries) {
                lCompiler.add(toIntsRef(k), LuceneBytesRef(v))
                kCompiler.add(k, KuceneBytesRef(v))
            }

            val lMeta = assertNotNull(lCompiler.compile())
            val lFst = LuceneFST.fromFSTReader(lMeta, lCompiler.getFSTReader())
            val lMetaOut = ByteBuffersDataOutput()
            val lDataOut = ByteBuffersDataOutput()
            lFst.save(lMetaOut, lDataOut)

            val kFst = assertNotNull(kCompiler.compileToFst())
            val kMetaOut = ByteArrayDataOutput()
            val kDataOut = ByteArrayDataOutput()
            kFst.save(kMetaOut, kDataOut)

            assertContentEquals(lMetaOut.toArrayCopy(), kMetaOut.toByteArray(), "Metadata mismatch for $cfg")
            assertContentEquals(lDataOut.toArrayCopy(), kDataOut.toByteArray(), "FST bytes mismatch for $cfg")
        }
    }

    @Test
    fun positiveIntAndNoOutputsAcrossInputTypesAreByteIdentical() {
        // PositiveIntOutputs BYTE1
        val b1Entries = (0 until 150).map { i ->
            val key = "key-${i.toString().padStart(3, '0')}".encodeToByteArray()
            key to (i.toLong() * 37L)
        }
        assertPositiveIntByteParity(InputType.Byte1, LuceneFST.INPUT_TYPE.BYTE1, b1Entries.map { toIntsRef(it.first) to it.second })

        // PositiveIntOutputs BYTE2
        val b2Entries = (0 until 80).map { i ->
            val ints = intArrayOf(0x0100 + (i / 10), 0x8000 + (i % 10) * 17)
            ints to (i.toLong() + 1L)
        }
        assertPositiveIntByteParity(InputType.Byte2, LuceneFST.INPUT_TYPE.BYTE2, b2Entries.map { IntsRef(it.first, 0, it.first.size) to it.second })

        // PositiveIntOutputs BYTE4
        val b4Entries = (0 until 80).map { i ->
            val ints = intArrayOf(65 + (i / 12), 0x1F600 + (i % 12))
            ints to (i.toLong() * 5L)
        }
        assertPositiveIntByteParity(InputType.Byte4, LuceneFST.INPUT_TYPE.BYTE4, b4Entries.map { IntsRef(it.first, 0, it.first.size) to it.second })

        // NoOutputs BYTE1
        val lNoOut = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, LuceneNoOutputs.getSingleton()).build()
        val kNoOut = FstCompiler(InputType.Byte1, NoOutputs)
        for ((k, _) in b1Entries) {
            lNoOut.add(toIntsRef(k), LuceneNoOutputs.getSingleton().noOutput)
            kNoOut.add(k, Unit)
        }
        val lFst = LuceneFST.fromFSTReader(assertNotNull(lNoOut.compile()), lNoOut.getFSTReader())
        val kFst = assertNotNull(kNoOut.compileToFst())

        val lMetaOut = ByteBuffersDataOutput()
        val lDataOut = ByteBuffersDataOutput()
        lFst.save(lMetaOut, lDataOut)
        val kMetaOut = ByteArrayDataOutput()
        val kDataOut = ByteArrayDataOutput()
        kFst.save(kMetaOut, kDataOut)

        assertContentEquals(lMetaOut.toArrayCopy(), kMetaOut.toByteArray())
        assertContentEquals(lDataOut.toArrayCopy(), kDataOut.toByteArray())
    }

    @Test
    fun crossReadLuceneToKuceneAndKuceneToLuceneOffHeap() {
        val entries = buildRichByteCorpus()

        // 1. Write with Lucene into ByteBuffersDirectory, convert with LuceneTestDirectories.toKucene(), read with Kucene OnHeap & OffHeap
        val luceneDir = ByteBuffersDirectory()
        val lBuilder = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, LuceneByteSequenceOutputs.getSingleton()).build()
        for ((k, v) in entries) {
            lBuilder.add(toIntsRef(k), LuceneBytesRef(v))
        }
        val lFst = LuceneFST.fromFSTReader(assertNotNull(lBuilder.compile()), lBuilder.getFSTReader())
        luceneDir.createOutput("dict.meta", IOContext.DEFAULT).use { mOut ->
            luceneDir.createOutput("dict.fst", IOContext.DEFAULT).use { dOut ->
                lFst.save(mOut, dOut)
            }
        }

        val kDir = luceneDir.toKucene()
        val kMetaBytes = kDir.toByteArray("dict.meta")
        val kOnHeap = Fst.read(ByteArrayDataInput(kMetaBytes), ByteArrayDataInput(kDir.toByteArray("dict.fst")), ByteSequenceOutputs)
        val kMeta = Fst.readMetadata(ByteArrayDataInput(kMetaBytes), ByteSequenceOutputs)
        val kOffHeap = kDir.openInput("dict.fst").let { dataIn ->
            assertNotNull(Fst.fromFstReader(kMeta, OffHeapFstStore(dataIn, 0L, kMeta.numBytes)))
        }

        for (readerFst in listOf(kOnHeap, kOffHeap)) {
            for ((k, v) in entries) {
                assertEquals(KuceneBytesRef(v), readerFst.get(k))
            }
            assertNull(readerFst.get("missing-key".encodeToByteArray()))
        }

        // Verify arc-level parity (first, next loop, readNextArcLabel, and readLastTargetArc)
        val lReader = lFst.bytesReader
        val lRoot = lFst.getFirstArc(LuceneFST.Arc())
        val lBranch = assertNotNull(lFst.findTargetArc('d'.code, lRoot, LuceneFST.Arc(), lReader))
        val lChild = LuceneFST.Arc<LuceneBytesRef>()
        lFst.readFirstTargetArc(lBranch, lChild, lReader)
        val lLabels = mutableListOf(lChild.label())
        while (!lChild.isLast) {
            lFst.readNextArc(lChild, lReader)
            lLabels.add(lChild.label())
        }

        val kReader = kOffHeap.getBytesReader()
        val kRoot = kOffHeap.getFirstArc(Fst.Arc())
        val kBranch = assertNotNull(kOffHeap.findTargetArc('d'.code, kRoot, Fst.Arc(), kReader))
        val kChild = Fst.Arc<KuceneBytesRef>()
        kOffHeap.readFirstTargetArc(kBranch, kChild, kReader)
        val kLabels = mutableListOf(kChild.label)
        while (!kChild.isLast) {
            val peeked = kOffHeap.readNextArcLabel(kChild, kReader)
            kOffHeap.readNextArc(kChild, kReader)
            assertEquals(peeked, kChild.label)
            kLabels.add(kChild.label)
        }
        val kLast = kOffHeap.readLastTargetArc(kBranch, Fst.Arc(), kReader)

        assertEquals(lLabels, kLabels)
        assertEquals(lLabels.last(), kLast.label)
        assertTrue(kLast.isLast)

        // 2. Write with Kucene into ByteArrayDirectory, copyInto() Lucene ByteBuffersDirectory, read with Lucene OffHeapFSTStore
        val kBuildDir = ByteArrayDirectory()
        val kBuilder = FstCompiler(InputType.Byte1, ByteSequenceOutputs)
        for ((k, v) in entries) {
            kBuilder.add(k, KuceneBytesRef(v))
        }
        val builtFst = assertNotNull(kBuilder.compileToFst())
        kBuildDir.createOutput("k.meta").use { mOut ->
            kBuildDir.createOutput("k.fst").use { dOut ->
                builtFst.save(mOut, dOut)
            }
        }

        val luceneTargetDir = ByteBuffersDirectory()
        kBuildDir.copyInto(luceneTargetDir)
        luceneTargetDir.openInput("k.meta", IOContext.DEFAULT).use { mIn ->
            luceneTargetDir.openInput("k.fst", IOContext.DEFAULT).use { dIn ->
                val meta = LuceneFST.readMetadata(mIn, LuceneByteSequenceOutputs.getSingleton())
                val luceneRead = LuceneFST.fromFSTReader(meta, LuceneOffHeapFSTStore(dIn, 0L, meta))
                for ((k, v) in entries) {
                    assertEquals(LuceneBytesRef(v), LuceneFstUtil.get(luceneRead, LuceneBytesRef(k)))
                }
                assertNull(LuceneFstUtil.get(luceneRead, LuceneBytesRef("not-present")))
            }
        }
    }

    private fun assertPositiveIntByteParity(
        kType: InputType,
        lType: LuceneFST.INPUT_TYPE,
        items: List<Pair<IntsRef, Long>>,
    ) {
        val lCompiler = LuceneFSTCompiler.Builder(lType, LucenePositiveIntOutputs.getSingleton()).build()
        val kCompiler = FstCompiler(kType, PositiveIntOutputs)
        for ((intsRef, outVal) in items) {
            lCompiler.add(intsRef, outVal)
            kCompiler.add(intsRef.ints, outVal, intsRef.offset, intsRef.length)
        }
        val lFst = LuceneFST.fromFSTReader(assertNotNull(lCompiler.compile()), lCompiler.getFSTReader())
        val kFst = assertNotNull(kCompiler.compileToFst())

        val lMetaOut = ByteBuffersDataOutput()
        val lDataOut = ByteBuffersDataOutput()
        lFst.save(lMetaOut, lDataOut)
        val kMetaOut = ByteArrayDataOutput()
        val kDataOut = ByteArrayDataOutput()
        kFst.save(kMetaOut, kDataOut)

        assertContentEquals(lMetaOut.toArrayCopy(), kMetaOut.toByteArray(), "PositiveInt meta mismatch ($kType)")
        assertContentEquals(lDataOut.toArrayCopy(), kDataOut.toByteArray(), "PositiveInt bytes mismatch ($kType)")
    }

    private fun toIntsRef(bytes: ByteArray): IntsRef =
        IntsRef(IntArray(bytes.size) { bytes[it].toInt() and 0xFF }, 0, bytes.size)
}
