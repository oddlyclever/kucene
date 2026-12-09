package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.codecs.MutablePointTree as LuceneMutablePointTree
import org.apache.lucene.index.PointValues
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import org.apache.lucene.util.bkd.BKDConfig as LuceneBKDConfig
import org.apache.lucene.util.bkd.BKDRadixSelector as LuceneBKDRadixSelector
import org.apache.lucene.util.bkd.HeapPointWriter as LuceneHeapPointWriter
import org.apache.lucene.util.bkd.MutablePointTreeReaderUtils as LuceneMutablePointTreeReaderUtils
import org.apache.lucene.util.bkd.OfflinePointWriter as LuceneOfflinePointWriter
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneBkdPointUtilsParityTest {

    @Test
    fun offlinePointWriterAndReaderInteroperateWithLucene106() {
        val kCfg = BkdConfig(numDims = 2, numIndexDims = 1, bytesPerDim = 4, maxPointsInLeafNode = 16)
        val lCfg = LuceneBKDConfig(2, 1, 4, 16)
        val rng = Random(7)
        val pts = List(25) { docId ->
            ByteArray(kCfg.packedBytesLength).also { rng.nextBytes(it) } to (docId * 3 + 1)
        }

        // 1) Kucene writes -> Lucene reads (including CodecUtil footer verification)
        val kDir = ByteArrayDirectory()
        val kOutName: String
        OfflinePointWriter(kCfg, kDir, "k", "pts", pts.size.toLong()).use { kw ->
            kOutName = kw.name
            for ((v, d) in pts) kw.append(v, d)
        }
        val kFileBytes = kDir.openInput(kOutName).use { inp ->
            ByteArray(inp.length.toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        val lDir = ByteBuffersDirectory()
        lDir.createOutput(kOutName, IOContext.DEFAULT).use { lo ->
            lo.writeBytes(kFileBytes, 0, kFileBytes.size)
        }
        val lReader = org.apache.lucene.util.bkd.OfflinePointReader(
            lCfg,
            lDir,
            kOutName,
            0L,
            pts.size.toLong(),
            ByteArray(lCfg.bytesPerDoc() * 4),
        )
        lReader.use { lr ->
            for ((v, d) in pts) {
                assertTrue(lr.next())
                val pv = lr.pointValue()
                assertEquals(d, pv.docID())
                val got = ByteArray(lCfg.packedBytesLength())
                val ref = pv.packedValue()
                System.arraycopy(ref.bytes, ref.offset, got, 0, got.size)
                assertContentEquals(v, got)
            }
            assertFalse(lr.next())
        }

        // 2) Lucene writes -> Kucene reads (including CodecUtil footer verification)
        val lOutName: String
        LuceneOfflinePointWriter(lCfg, lDir, "l", "pts", pts.size.toLong()).use { lw ->
            lOutName = lw.name
            for ((v, d) in pts) lw.append(v, d)
        }
        val lFileBytes = lDir.openInput(lOutName, IOContext.READONCE).use { inp ->
            ByteArray(inp.length().toInt()).also { inp.readBytes(it, 0, it.size) }
        }
        val kDir2 = ByteArrayDirectory()
        kDir2.createOutput(lOutName).use { ko -> ko.writeBytes(lFileBytes, 0, lFileBytes.size) }
        OfflinePointReader(
            kCfg,
            kDir2,
            lOutName,
            0L,
            pts.size.toLong(),
            ByteArray(kCfg.bytesPerDoc * 3),
        ).use { kr ->
            for ((v, d) in pts) {
                assertTrue(kr.next())
                val pv = kr.pointValue()
                assertEquals(d, pv.docID())
                assertContentEquals(v, pv.packedValue().toByteArray())
            }
            assertFalse(kr.next())
        }
    }

    @Test
    fun heapPointWriterAndRadixSelectorMatchLucene106() {
        val kCfg = BkdConfig(numDims = 2, numIndexDims = 1, bytesPerDim = 4, maxPointsInLeafNode = 16)
        val lCfg = LuceneBKDConfig(2, 1, 4, 16)
        val rng = Random(99)
        val count = 60
        val pts = List(count) { i ->
            ByteArray(kCfg.packedBytesLength).also {
                rng.nextBytes(it)
                if (i % 4 == 0) {
                    it[0] = 0x22
                    it[1] = 0x33
                }
            } to (count - i)
        }

        val kHeap = HeapPointWriter(kCfg, count)
        val lHeap = LuceneHeapPointWriter(lCfg, count)
        for ((v, d) in pts) {
            kHeap.append(v, d)
            lHeap.append(v, d)
        }
        kHeap.close()
        lHeap.close()

        val lDir = ByteBuffersDirectory()
        val kDir = ByteArrayDirectory()
        val lSel = LuceneBKDRadixSelector(lCfg, 100, lDir, "ls")
        val kSel = BKDRadixSelector(kCfg, 100, kDir, "ks")

        val lSlices = arrayOfNulls<LuceneBKDRadixSelector.PathSlice>(2)
        val kSlices = arrayOfNulls<BKDRadixSelector.PathSlice>(2)
        val lSplit = lSel.select(LuceneBKDRadixSelector.PathSlice(lHeap, 0, count.toLong()), lSlices, 0, count.toLong(), 30, 0, 0)
        val kSplit = kSel.select(BKDRadixSelector.PathSlice(kHeap, 0, count.toLong()), kSlices, 0, count.toLong(), 30, 0, 0)
        assertContentEquals(lSplit, kSplit)

        lSel.heapRadixSort(lHeap, 0, count, 0, 0)
        kSel.heapRadixSort(kHeap, 0, count, 0, 0)
        assertEquals(
            lHeap.computeCardinality(0, count, intArrayOf(0, 0)),
            kHeap.computeCardinality(0, count, intArrayOf(0, 0)),
        )
        for (i in 0 until count) {
            val lPv = lHeap.getPackedValueSlice(i)
            val kPv = kHeap.getPackedValueSlice(i)
            assertEquals(lPv.docID(), kPv.docID())
            val lBytes = ByteArray(lCfg.packedBytesLength())
            val ref = lPv.packedValue()
            System.arraycopy(ref.bytes, ref.offset, lBytes, 0, lBytes.size)
            assertContentEquals(lBytes, kPv.packedValue().toByteArray())
        }
    }

    @Test
    fun mutablePointTreeReaderUtilsMatchesLucene106() {
        val kCfg = BkdConfig(numDims = 2, numIndexDims = 1, bytesPerDim = 4, maxPointsInLeafNode = 8)
        val lCfg = LuceneBKDConfig(2, 1, 4, 8)
        val rng = Random(5150)
        val n = 40
        val initDocs = IntArray(n) { rng.nextInt(100) }
        val initVals = Array(n) {
            ByteArray(kCfg.packedBytesLength).also {
                rng.nextBytes(it)
                it[0] = 0x11
            }
        }

        val lDocs = initDocs.copyOf()
        val lVals = Array(n) { initVals[it].copyOf() }
        val lTree = object : LuceneMutablePointTree() {
            var tmpVal = ByteArray(0)
            var tmpDoc = 0
            override fun getValue(i: Int, packedValue: LuceneBytesRef) {
                packedValue.bytes = lVals[i]
                packedValue.offset = 0
                packedValue.length = lVals[i].size
            }
            override fun getByteAt(i: Int, k: Int): Byte = lVals[i][k]
            override fun getDocID(i: Int): Int = lDocs[i]
            override fun swap(i: Int, j: Int) {
                val tv = lVals[i]; lVals[i] = lVals[j]; lVals[j] = tv
                val td = lDocs[i]; lDocs[i] = lDocs[j]; lDocs[j] = td
            }
            override fun save(i: Int, j: Int) {
                tmpVal = lVals[i].copyOf(); tmpDoc = lDocs[i]
            }
            override fun restore(i: Int, j: Int) {
                for (k in j - 1 downTo i + 1) { lVals[k] = lVals[k - 1]; lDocs[k] = lDocs[k - 1] }
                if (j > i) { lVals[i] = tmpVal.copyOf(); lDocs[i] = tmpDoc }
            }
            override fun size(): Long = n.toLong()
            override fun visitDocValues(visitor: PointValues.IntersectVisitor) {}
        }

        val kDocs = initDocs.copyOf()
        val kVals = Array(n) { initVals[it].copyOf() }
        val kTree = object : MutablePointTree() {
            var tmpVal = ByteArray(0)
            var tmpDoc = 0
            override fun getValue(i: Int, packedValue: BytesRefBuilder) {
                packedValue.copyBytes(kVals[i])
            }
            override fun getByteAt(i: Int, k: Int): Byte = kVals[i][k]
            override fun getDocID(i: Int): Int = kDocs[i]
            override fun swap(i: Int, j: Int) {
                val tv = kVals[i]; kVals[i] = kVals[j]; kVals[j] = tv
                val td = kDocs[i]; kDocs[i] = kDocs[j]; kDocs[j] = td
            }
            override fun save(i: Int, j: Int) {
                tmpVal = kVals[i].copyOf(); tmpDoc = kDocs[i]
            }
            override fun restore(i: Int, j: Int) {
                for (k in j - 1 downTo i + 1) { kVals[k] = kVals[k - 1]; kDocs[k] = kDocs[k - 1] }
                if (j > i) { kVals[i] = tmpVal.copyOf(); kDocs[i] = tmpDoc }
            }
            override fun size(): Long = n.toLong()
            override fun visitDocValues(visitor: PointIntersectVisitor) {}
        }

        LuceneMutablePointTreeReaderUtils.partition(lCfg, 100, 0, 1, lTree, 0, n, 20, LuceneBytesRef(), LuceneBytesRef())
        MutablePointTreeReaderUtils.partition(kCfg, 100, 0, 1, kTree, 0, n, 20)
        assertContentEquals(lVals[20].copyOfRange(0, 4), kVals[20].copyOfRange(0, 4))

        LuceneMutablePointTreeReaderUtils.sortByDim(lCfg, 0, intArrayOf(1, 0), lTree, 0, n, LuceneBytesRef(), LuceneBytesRef())
        MutablePointTreeReaderUtils.sortByDim(kCfg, 0, intArrayOf(1, 0), kTree, 0, n)
        for (i in 0 until n) {
            assertEquals(lDocs[i], kDocs[i])
            assertContentEquals(lVals[i], kVals[i])
        }

        LuceneMutablePointTreeReaderUtils.sort(lCfg, 100, lTree, 0, n)
        MutablePointTreeReaderUtils.sort(kCfg, 100, kTree, 0, n)
        for (i in 0 until n) {
            assertEquals(lDocs[i], kDocs[i])
            assertContentEquals(lVals[i], kVals[i])
        }
    }
}
