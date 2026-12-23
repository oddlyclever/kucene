package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as KuceneBytesRef
import com.oddlyclever.kucene.compat.lucene.fst.CharSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.IntSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef as KuceneIntsRef
import com.oddlyclever.kucene.compat.lucene.fst.PairOutputs
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.ByteBuffersDataOutput
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.CharsRef as LuceneCharsRef
import org.apache.lucene.util.IntsRef as LuceneIntsRef
import org.apache.lucene.util.fst.ByteSequenceOutputs as LuceneByteSequenceOutputs
import org.apache.lucene.util.fst.CharSequenceOutputs as LuceneCharSequenceOutputs
import org.apache.lucene.util.fst.FST as LuceneFST
import org.apache.lucene.util.fst.FSTCompiler as LuceneFSTCompiler
import org.apache.lucene.util.fst.IntSequenceOutputs as LuceneIntSequenceOutputs
import org.apache.lucene.util.fst.PairOutputs as LucenePairOutputs
import org.apache.lucene.util.fst.PositiveIntOutputs as LucenePositiveIntOutputs
import org.apache.lucene.util.fst.Util as LuceneFstUtil
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneFstExtraOutputsCompatibilityTest {

    private fun toLuceneKey(text: String): LuceneIntsRef {
        val b = text.encodeToByteArray()
        return LuceneIntsRef(IntArray(b.size) { b[it].toInt() and 0xFF }, 0, b.size)
    }

    @Test
    fun charSequenceOutputsFstIsByteIdenticalAndCrossReadable() {
        val entries = listOf(
            "" to "root",
            "a" to "alpha",
            "ab" to "alphabet",
            "abc" to "alphabet-c",
            "b" to "",
            "ba" to "caf\u00e9",
            "z" to "end-\ud83d\ude80",
        )

        val lBuilder = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, LuceneCharSequenceOutputs.getSingleton()).build()
        val kCompiler = FstCompiler(InputType.Byte1, CharSequenceOutputs)
        for ((k, v) in entries) {
            lBuilder.add(toLuceneKey(k), LuceneCharsRef(v))
            kCompiler.add(k.encodeToByteArray(), v)
        }
        val lFst = LuceneFST.fromFSTReader(assertNotNull(lBuilder.compile()), lBuilder.getFSTReader())
        val kFst = assertNotNull(kCompiler.compileToFst())

        val lMetaOut = ByteBuffersDataOutput()
        val lDataOut = ByteBuffersDataOutput()
        lFst.save(lMetaOut, lDataOut)

        val kMetaOut = ByteArrayDataOutput()
        val kDataOut = ByteArrayDataOutput()
        kFst.save(kMetaOut, kDataOut)

        val lMetaBytes = lMetaOut.toArrayCopy()
        val lDataBytes = lDataOut.toArrayCopy()
        val kMetaBytes = kMetaOut.toByteArray()
        val kDataBytes = kDataOut.toByteArray()

        assertContentEquals(lMetaBytes, kMetaBytes)
        assertContentEquals(lDataBytes, kDataBytes)

        val kFromL = Fst.read(ByteArrayDataInput(lMetaBytes), ByteArrayDataInput(lDataBytes), CharSequenceOutputs)
        val tmpDir = ByteBuffersDirectory()
        tmpDir.createOutput("k.meta", IOContext.DEFAULT).use { it.writeBytes(kMetaBytes, kMetaBytes.size) }
        tmpDir.createOutput("k.fst", IOContext.DEFAULT).use { it.writeBytes(kDataBytes, kDataBytes.size) }
        tmpDir.openInput("k.meta", IOContext.DEFAULT).use { mIn ->
            tmpDir.openInput("k.fst", IOContext.DEFAULT).use { dIn ->
                val lMeta = LuceneFST.readMetadata(mIn, LuceneCharSequenceOutputs.getSingleton())
                val lFromK = LuceneFST.fromFSTReader(
                    lMeta,
                    org.apache.lucene.util.fst.OffHeapFSTStore(dIn, 0L, lMeta),
                )
                for ((k, v) in entries) {
                    assertEquals(v, kFromL.get(k.encodeToByteArray()))
                    assertEquals(LuceneCharsRef(v), LuceneFstUtil.get(lFromK, LuceneBytesRef(k)))
                }
            }
        }
    }

    @Test
    fun intSequenceAndPairOutputsFstAreByteIdenticalAndCrossReadable() {
        // IntSequenceOutputs
        val intEntries = listOf(
            "" to intArrayOf(),
            "alpha" to intArrayOf(1, 2, 3),
            "alps" to intArrayOf(1, 2, 99),
            "beta" to intArrayOf(40, 50),
        )
        val liBuilder = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, LuceneIntSequenceOutputs.getSingleton()).build()
        val kiCompiler = FstCompiler(InputType.Byte1, IntSequenceOutputs)
        for ((k, arr) in intEntries) {
            liBuilder.add(toLuceneKey(k), LuceneIntsRef(arr, 0, arr.size))
            kiCompiler.add(k.encodeToByteArray(), KuceneIntsRef(arr))
        }
        val liFst = LuceneFST.fromFSTReader(assertNotNull(liBuilder.compile()), liBuilder.getFSTReader())
        val kiFst = assertNotNull(kiCompiler.compileToFst())
        val liM = ByteBuffersDataOutput()
        val liD = ByteBuffersDataOutput()
        liFst.save(liM, liD)
        val kiM = ByteArrayDataOutput()
        val kiD = ByteArrayDataOutput()
        kiFst.save(kiM, kiD)
        assertContentEquals(liM.toArrayCopy(), kiM.toByteArray())
        assertContentEquals(liD.toArrayCopy(), kiD.toByteArray())

        // PairOutputs<Long, BytesRef>
        val lPairOut = LucenePairOutputs(LucenePositiveIntOutputs.getSingleton(), LuceneByteSequenceOutputs.getSingleton())
        val kPairOut = PairOutputs(PositiveIntOutputs, ByteSequenceOutputs)
        val pairEntries = listOf(
            Triple("a", 0L, ""),
            Triple("ab", 10L, "p1"),
            Triple("abc", 15L, "p1-sub"),
            Triple("b", 10L, "other"),
        )
        val lpBuilder = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, lPairOut).build()
        val kpCompiler = FstCompiler(InputType.Byte1, kPairOut)
        for ((k, n, s) in pairEntries) {
            lpBuilder.add(toLuceneKey(k), lPairOut.newPair(n, LuceneBytesRef(s)))
            kpCompiler.add(k.encodeToByteArray(), kPairOut.newPair(n, KuceneBytesRef.fromUtf8(s)))
        }
        val lpFst = LuceneFST.fromFSTReader(assertNotNull(lpBuilder.compile()), lpBuilder.getFSTReader())
        val kpFst = assertNotNull(kpCompiler.compileToFst())
        val lpM = ByteBuffersDataOutput()
        val lpD = ByteBuffersDataOutput()
        lpFst.save(lpM, lpD)
        val kpM = ByteArrayDataOutput()
        val kpD = ByteArrayDataOutput()
        kpFst.save(kpM, kpD)

        val lBytesM = lpM.toArrayCopy()
        val lBytesD = lpD.toArrayCopy()
        assertContentEquals(lBytesM, kpM.toByteArray())
        assertContentEquals(lBytesD, kpD.toByteArray())

        val kRead = Fst.read(ByteArrayDataInput(lBytesM), ByteArrayDataInput(lBytesD), kPairOut)
        for ((k, n, s) in pairEntries) {
            assertEquals(kPairOut.newPair(n, KuceneBytesRef.fromUtf8(s)), kRead.get(k.encodeToByteArray()))
        }
    }
}
