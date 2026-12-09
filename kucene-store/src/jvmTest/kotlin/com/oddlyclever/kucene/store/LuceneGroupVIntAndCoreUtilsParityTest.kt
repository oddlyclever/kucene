package com.oddlyclever.kucene.store

import com.oddlyclever.kucene.store.index.DocBaseBitSetIterator
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.store.ByteArrayDataInput as LuceneByteArrayDataInput
import org.apache.lucene.store.ByteBuffersDataOutput as LuceneByteBuffersDataOutput
import org.apache.lucene.util.CollectionUtil as LuceneCollectionUtil
import org.apache.lucene.util.DocBaseBitSetIterator as LuceneDocBaseBitSetIterator
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import org.apache.lucene.util.GroupVIntUtil as LuceneGroupVIntUtil
import org.apache.lucene.util.ToStringUtils as LuceneToStringUtils

class LuceneGroupVIntAndCoreUtilsParityTest {
    @Test
    fun groupVIntWireFormatMatchesLucene106Bidirectionally() {
        val intValues = intArrayOf(
            0, 1, 255, 256,
            65535, 65536, 16777215, 16777216,
            42, 1024, 999_999, Int.MAX_VALUE,
            5, 300, 77_777,
        )
        val scratch = ByteArray(GroupVIntUtil.MAX_LENGTH_PER_GROUP)

        for (limit in intArrayOf(0, 1, 3, 4, 7, 8, intValues.size)) {
            val lOut = LuceneByteBuffersDataOutput()
            LuceneGroupVIntUtil.writeGroupVInts(lOut, scratch, intValues, limit)
            val lBytes = lOut.toArrayCopy()

            val kOut = ByteArrayDataOutput()
            GroupVIntUtil.writeGroupVInts(kOut, scratch, intValues, limit)
            val kBytes = kOut.toByteArray()

            assertContentEquals(lBytes, kBytes, "int[] bytes mismatch at limit=$limit")

            val kRead = IntArray(limit)
            GroupVIntUtil.readGroupVInts(ByteArrayDataInput(lBytes), kRead, limit)
            val lRead = IntArray(limit)
            LuceneGroupVIntUtil.readGroupVInts(LuceneByteArrayDataInput(kBytes), lRead, limit)
            assertContentEquals(lRead, kRead)
        }

        val longValues = LongArray(11) { i ->
            when (i) {
                0 -> 0L
                1 -> 255L
                2 -> 65536L
                3 -> 0xFFFF_FFFFL
                4 -> 1L shl 24
                5 -> 0x8000_0001L
                else -> (i * 12345).toLong()
            }
        }
        for (limit in intArrayOf(0, 4, 7, longValues.size)) {
            val lOut = LuceneByteBuffersDataOutput()
            LuceneGroupVIntUtil.writeGroupVInts(lOut, scratch, longValues, limit)
            val lBytes = lOut.toArrayCopy()

            val kOut = ByteArrayDataOutput()
            GroupVIntUtil.writeGroupVInts(kOut, scratch, longValues, limit)
            val kBytes = kOut.toByteArray()

            assertContentEquals(lBytes, kBytes, "long[] bytes mismatch at limit=$limit")

            val kRead = LongArray(limit)
            GroupVIntUtil.readGroupVInts(ByteArrayDataInput(lBytes), kRead, limit)
            val lRead = LongArray(limit)
            LuceneGroupVIntUtil.readGroupVInts(LuceneByteArrayDataInput(kBytes), lRead, limit)
            assertContentEquals(lRead, kRead)
        }
    }

    @Test
    fun docBaseBitSetIteratorCollectionUtilAndToStringUtilsMatchLucene106() {
        val kBits = FixedBitSet(128).apply {
            set(0)
            set(5)
            set(64)
            set(127)
        }
        val lBits = LuceneFixedBitSet(kBits.toLongArray(), 128)

        val kIter = DocBaseBitSetIterator(kBits, 4L, 256)
        val lIter = LuceneDocBaseBitSetIterator(lBits, 4L, 256)
        while (true) {
            val lDoc = lIter.nextDoc()
            val kDoc = kIter.nextDoc()
            if (lDoc == LuceneDocIdSetIterator.NO_MORE_DOCS) {
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, kDoc)
                break
            }
            assertEquals(lDoc, kDoc)
        }

        val kIter2 = DocBaseBitSetIterator(kBits, 4L, 256)
        val lIter2 = LuceneDocBaseBitSetIterator(lBits, 4L, 256)
        assertEquals(lIter2.advance(300), kIter2.advance(300))
        val kDest = FixedBitSet(200)
        val lDest = LuceneFixedBitSet(200)
        kIter2.intoBitSet(400, kDest, 200)
        lIter2.intoBitSet(400, lDest, 200)
        assertContentEquals(lDest.bits, kDest.toLongArray())

        // CollectionUtil
        val data = listOf(42, 7, 19, 0, -5, 19, 88, 3, 12, 7)
        val kIntro = data.toMutableList()
        val lIntro = ArrayList(data)
        CollectionUtil.introSort(kIntro)
        LuceneCollectionUtil.introSort(lIntro)
        assertEquals(lIntro, kIntro)

        val kTim = data.toMutableList()
        val lTim = ArrayList(data)
        CollectionUtil.timSort(kTim, reverseOrder())
        LuceneCollectionUtil.timSort(lTim, Comparator.reverseOrder())
        assertEquals(lTim, kTim)

        // ToStringUtils
        val raw = byteArrayOf(0, 5, 127, -1)
        val lSb = StringBuilder()
        val kSb = StringBuilder()
        LuceneToStringUtils.byteArray(lSb, raw)
        ToStringUtils.byteArray(kSb, raw)
        assertEquals(lSb.toString(), kSb.toString())

        for (v in longArrayOf(0L, 1L, 0x00FF_1234L, -1L, Long.MIN_VALUE)) {
            assertEquals(LuceneToStringUtils.longHex(v), ToStringUtils.longHex(v))
        }
        assertEquals(
            LuceneToStringUtils.bytesRefToString("lucene".encodeToByteArray()),
            ToStringUtils.bytesRefToString("lucene".encodeToByteArray()),
        )
        assertEquals(
            LuceneToStringUtils.bytesRefToString(byteArrayOf(0x05, 0x7f, -1)),
            ToStringUtils.bytesRefToString(byteArrayOf(0x05, 0x7f, -1)),
        )
    }
}
