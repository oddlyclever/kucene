package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as KuceneBytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.compat.lucene.fst.ListOfOutputs
import com.oddlyclever.kucene.compat.lucene.fst.PositiveIntOutputs
import com.oddlyclever.kucene.compat.lucene.fst.UpToTwoPositiveIntOutputs
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import org.apache.lucene.misc.util.fst.ListOfOutputs as LuceneListOfOutputs
import org.apache.lucene.misc.util.fst.UpToTwoPositiveIntOutputs as LuceneUpToTwoPositiveIntOutputs
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.ByteBuffersDataOutput
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.IntsRef as LuceneIntsRef
import org.apache.lucene.util.fst.ByteSequenceOutputs as LuceneByteSequenceOutputs
import org.apache.lucene.util.fst.FST as LuceneFST
import org.apache.lucene.util.fst.FSTCompiler as LuceneFSTCompiler
import org.apache.lucene.util.fst.OffHeapFSTStore as LuceneOffHeapFSTStore
import org.apache.lucene.util.fst.PositiveIntOutputs as LucenePositiveIntOutputs
import org.apache.lucene.util.fst.Util as LuceneFstUtil
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneMiscFstOutputsParityTest {

    private fun toLuceneKey(text: String): LuceneIntsRef {
        val b = text.encodeToByteArray()
        return LuceneIntsRef(IntArray(b.size) { b[it].toInt() and 0xFF }, 0, b.size)
    }

    @Test
    fun upToTwoPositiveIntOutputsFstIsByteIdenticalAndCrossReadable() {
        val entries = listOf(
            "" to 3L,
            "" to 7L,
            "alpha" to 10L,
            "alp" to 5L,
            "beta" to 12L,
            "beta" to 29L,
            "zero" to 0L,
        ).sortedBy { it.first }

        for (share in listOf(true, false)) {
            val lOut = LuceneUpToTwoPositiveIntOutputs.getSingleton(share)
            val kOut = UpToTwoPositiveIntOutputs.getSingleton(share)

            val lBuilder = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, lOut).build()
            val kCompiler = FstCompiler(InputType.Byte1, kOut)
            for ((k, v) in entries) {
                lBuilder.add(toLuceneKey(k), lOut.get(v))
                kCompiler.add(k.encodeToByteArray(), kOut.get(v))
            }

            val lFst = LuceneFST.fromFSTReader(assertNotNull(lBuilder.compile()), lBuilder.getFSTReader())
            val kFst = assertNotNull(kCompiler.compileToFst())

            val lmOut = ByteBuffersDataOutput()
            val ldOut = ByteBuffersDataOutput()
            lFst.save(lmOut, ldOut)
            val kmOut = ByteArrayDataOutput()
            val kdOut = ByteArrayDataOutput()
            kFst.save(kmOut, kdOut)

            val lMetaBytes = lmOut.toArrayCopy()
            val lDataBytes = ldOut.toArrayCopy()
            assertContentEquals(lMetaBytes, kmOut.toByteArray(), "meta mismatch share=$share")
            assertContentEquals(lDataBytes, kdOut.toByteArray(), "data mismatch share=$share")

            val kRead = Fst.read(ByteArrayDataInput(lMetaBytes), ByteArrayDataInput(lDataBytes), kOut)
            assertEquals(kOut.get(3L, 7L), kRead.get("".encodeToByteArray()))
            assertEquals(kOut.get(12L, 29L), kRead.get("beta".encodeToByteArray()))
            assertEquals(10L, kRead.get("alpha".encodeToByteArray()))
            assertEquals(0L, kRead.get("zero".encodeToByteArray()))

            val kMetaBytes = kmOut.toByteArray()
            val kDataBytes = kdOut.toByteArray()
            val tmpDir = ByteBuffersDirectory()
            tmpDir.createOutput("k.meta", IOContext.DEFAULT).use { it.writeBytes(kMetaBytes, kMetaBytes.size) }
            tmpDir.createOutput("k.fst", IOContext.DEFAULT).use { it.writeBytes(kDataBytes, kDataBytes.size) }
            tmpDir.openInput("k.meta", IOContext.DEFAULT).use { mIn ->
                tmpDir.openInput("k.fst", IOContext.DEFAULT).use { dIn ->
                    val lMeta = LuceneFST.readMetadata(mIn, lOut)
                    val lFromK = LuceneFST.fromFSTReader(lMeta, LuceneOffHeapFSTStore(dIn, 0L, lMeta))
                    assertEquals(lOut.get(12L, 29L), LuceneFstUtil.get(lFromK, LuceneBytesRef("beta")))
                }
            }
        }
    }

    @Test
    fun listOfOutputsFstIsByteIdenticalAndCrossReadable() {
        val longEntries = listOf(
            "a" to 1L,
            "a" to 2L,
            "a" to 3L,
            "ab" to 10L,
            "b" to 20L,
            "b" to 25L,
        )
        val lLongOut = LuceneListOfOutputs(LucenePositiveIntOutputs.getSingleton())
        val kLongOut = ListOfOutputs(PositiveIntOutputs)

        val lLongBuilder = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, lLongOut).build()
        val kLongCompiler = FstCompiler(InputType.Byte1, kLongOut)
        for ((k, v) in longEntries) {
            lLongBuilder.add(toLuceneKey(k), v)
            kLongCompiler.add(k.encodeToByteArray(), v)
        }
        val lLongFst = LuceneFST.fromFSTReader(assertNotNull(lLongBuilder.compile()), lLongBuilder.getFSTReader())
        val kLongFst = assertNotNull(kLongCompiler.compileToFst())

        val lmOut = ByteBuffersDataOutput()
        val ldOut = ByteBuffersDataOutput()
        lLongFst.save(lmOut, ldOut)
        val kmOut = ByteArrayDataOutput()
        val kdOut = ByteArrayDataOutput()
        kLongFst.save(kmOut, kdOut)

        assertContentEquals(lmOut.toArrayCopy(), kmOut.toByteArray())
        assertContentEquals(ldOut.toArrayCopy(), kdOut.toByteArray())

        val kRead = Fst.read(ByteArrayDataInput(lmOut.toArrayCopy()), ByteArrayDataInput(ldOut.toArrayCopy()), kLongOut)
        assertEquals(listOf(1L, 2L, 3L), kLongOut.asList(assertNotNull(kRead.get("a".encodeToByteArray()))))
        assertEquals(listOf(10L), kLongOut.asList(assertNotNull(kRead.get("ab".encodeToByteArray()))))

        // ListOfOutputs wrapping ByteSequenceOutputs
        val byteEntries = listOf(
            "cat" to "mammal",
            "cat" to "pet",
            "dog" to "pet",
        )
        val lByteOut = LuceneListOfOutputs(LuceneByteSequenceOutputs.getSingleton())
        val kByteOut = ListOfOutputs(ByteSequenceOutputs)
        val lByteBuilder = LuceneFSTCompiler.Builder(LuceneFST.INPUT_TYPE.BYTE1, lByteOut).build()
        val kByteCompiler = FstCompiler(InputType.Byte1, kByteOut)
        for ((k, v) in byteEntries) {
            lByteBuilder.add(toLuceneKey(k), LuceneBytesRef(v))
            kByteCompiler.add(k.encodeToByteArray(), KuceneBytesRef.fromUtf8(v))
        }
        val lByteFst = LuceneFST.fromFSTReader(assertNotNull(lByteBuilder.compile()), lByteBuilder.getFSTReader())
        val kByteFst = assertNotNull(kByteCompiler.compileToFst())

        val lbmOut = ByteBuffersDataOutput()
        val lbdOut = ByteBuffersDataOutput()
        lByteFst.save(lbmOut, lbdOut)
        val kbmOut = ByteArrayDataOutput()
        val kbdOut = ByteArrayDataOutput()
        kByteFst.save(kbmOut, kbdOut)

        assertContentEquals(lbmOut.toArrayCopy(), kbmOut.toByteArray())
        assertContentEquals(lbdOut.toArrayCopy(), kbdOut.toByteArray())
    }
}
