package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class BkdPointUtilsTest {

    @Test
    fun bkdUtilPrefixAndEquality() {
        val a4 = byteArrayOf(0x12, 0x34, 0x56, 0x78)
        val b4 = byteArrayOf(0x12, 0x34, 0x99.toByte(), 0x78)
        assertEquals(2, BKDUtil.commonPrefixLength4(a4, 0, b4, 0))
        assertEquals(2, BKDUtil.getPrefixLengthComparator(4).compare(a4, 0, b4, 0))
        assertEquals(4, BKDUtil.commonPrefixLength4(a4, 0, a4.copyOf(), 0))
        assertFalse(BKDUtil.getEqualsPredicate(4).test(a4, 0, b4, 0))
        assertTrue(BKDUtil.getEqualsPredicate(4).test(a4, 0, a4.copyOf(), 0))

        val a8 = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        val b8 = byteArrayOf(1, 2, 3, 4, 5, 6, 0, 8)
        assertEquals(6, BKDUtil.commonPrefixLength8(a8, 0, b8, 0))
        assertEquals(6, BKDUtil.getPrefixLengthComparator(8).compare(a8, 0, b8, 0))
        assertTrue(BKDUtil.equals8(a8, 0, a8.copyOf(), 0))
        assertFalse(BKDUtil.equals8(a8, 0, b8, 0))

        val a6 = byteArrayOf(10, 20, 30, 40, 50, 60)
        val b6 = byteArrayOf(10, 20, 30, 99, 50, 60)
        assertEquals(3, BKDUtil.getPrefixLengthComparator(6).compare(a6, 0, b6, 0))
        assertFalse(BKDUtil.getEqualsPredicate(6).test(a6, 0, b6, 0))
        assertTrue(BKDUtil.getEqualsPredicate(6).test(a6, 0, a6.copyOf(), 0))
    }

    @Test
    fun heapAndOfflinePointWritersAndReaders() {
        val cfg = BkdConfig(numDims = 2, numIndexDims = 1, bytesPerDim = 4, maxPointsInLeafNode = 8)
        assertEquals(12, cfg.bytesPerDoc)

        val heap = HeapPointWriter(cfg, 4)
        heap.append(byteArrayOf(0, 0, 0, 1, 0, 0, 0, 10), 1)
        heap.append(byteArrayOf(0, 0, 0, 1, 0, 0, 0, 10), 2)
        heap.append(byteArrayOf(0, 0, 0, 2, 0, 0, 0, 20), 3)
        heap.close()

        assertEquals(2, heap.computeCardinality(0, 3, intArrayOf(0, 0)))

        val slice = heap.getReader(1, 2)
        assertTrue(slice.next())
        assertEquals(2, slice.pointValue().docID())
        assertTrue(slice.next())
        assertEquals(3, slice.pointValue().docID())
        assertFalse(slice.next())
        slice.close()

        val dir = ByteArrayDirectory()
        val offline = OfflinePointWriter(cfg, dir, "test", "pts", 3L)
        heap.getReader(0, 3).use { r ->
            while (r.next()) {
                offline.append(r.pointValue())
            }
        }
        offline.close()

        offline.getReader(0, 3, ByteArray(cfg.bytesPerDoc * 2)).use { r ->
            val docs = ArrayList<Int>()
            while (r.next()) {
                docs.add(r.pointValue().docID())
            }
            assertEquals(listOf(1, 2, 3), docs)
        }

        offline.getReader(1, 1).use { r ->
            assertTrue(r.next())
            assertEquals(2, r.pointValue().docID())
            assertFalse(r.next())
        }

        assertFailsWith<IllegalArgumentException> { offline.getReader(2, 5) }
        offline.destroy()
        assertTrue(dir.listAll().isEmpty())
    }

    @Test
    fun bkdRadixSelectorHeapAndOfflinePartitioning() {
        val cfg = BkdConfig(numDims = 2, numIndexDims = 1, bytesPerDim = 4, maxPointsInLeafNode = 16)
        val dir = ByteArrayDirectory()
        val rng = Random(123)
        val count = 80
        val points = List(count) { docId ->
            val v = ByteArray(cfg.packedBytesLength)
            rng.nextBytes(v)
            if (docId % 5 == 0) {
                v[0] = 0x10
                v[1] = 0x20
            }
            v to docId
        }

        val heap = HeapPointWriter(cfg, count)
        for ((v, d) in points) heap.append(v, d)
        heap.close()

        val heapSel = BKDRadixSelector(cfg, maxPointsSortInHeap = 100, tempDir = dir, tempFileNamePrefix = "hp")
        val heapSlices = arrayOfNulls<BKDRadixSelector.PathSlice>(2)
        val splitHeap = heapSel.select(
            BKDRadixSelector.PathSlice(heap, 0L, count.toLong()),
            heapSlices,
            0L,
            count.toLong(),
            40L,
            dim = 0,
            dimCommonPrefix = 0,
        )
        assertEquals(40L, heapSlices[0]!!.count)
        assertEquals(40L, heapSlices[1]!!.count)

        val offline = OfflinePointWriter(cfg, dir, "off", "all", count.toLong())
        for ((v, d) in points) offline.append(v, d)
        offline.close()

        val offSel = BKDRadixSelector(cfg, maxPointsSortInHeap = 12, tempDir = dir, tempFileNamePrefix = "offp")
        val offSlices = arrayOfNulls<BKDRadixSelector.PathSlice>(2)
        val splitOff = offSel.select(
            BKDRadixSelector.PathSlice(offline, 0L, count.toLong()),
            offSlices,
            0L,
            count.toLong(),
            40L,
            dim = 0,
            dimCommonPrefix = 0,
        )
        assertContentEquals(splitHeap, splitOff)

        fun collectLeftDocs(slice: BKDRadixSelector.PathSlice): Set<Int> {
            val out = HashSet<Int>()
            slice.writer.getReader(slice.start, slice.count).use { r ->
                while (r.next()) {
                    val pv = r.pointValue()
                    assertTrue(BKDUtil.readBEInt(pv.packedValue().bytes, pv.packedValue().offset) <= BKDUtil.readBEInt(splitHeap, 0))
                    out.add(pv.docID())
                }
            }
            return out
        }

        val leftDocs = collectLeftDocs(offSlices[0]!!)
        assertEquals(40, leftDocs.size)
        offSlices[0]!!.writer.destroy()
        offSlices[1]!!.writer.destroy()

        heapSel.heapRadixSort(heap, 0, count, dim = 0, commonPrefixLength = 0)
        for (i in 1 until count) {
            val a = heap.getPackedValueSlice(i - 1).packedValue().toByteArray()
            val b = heap.getPackedValueSlice(i).packedValue().toByteArray()
            assertTrue(BKDUtil.readBEInt(a, 0).toUInt() <= BKDUtil.readBEInt(b, 0).toUInt())
        }
    }

    @Test
    fun mutablePointTreeAndUtilsSortAndPartition() {
        val cfg = BkdConfig(numDims = 2, numIndexDims = 1, bytesPerDim = 4, maxPointsInLeafNode = 8)
        val docIds = intArrayOf(5, 2, 9, 1, 4, 2)
        val values = Array(6) { idx ->
            byteArrayOf(
                0,
                0,
                0,
                when (idx) {
                    0, 2 -> 30
                    1, 5 -> 10
                    else -> 20
                },
                0,
                0,
                0,
                (100 - idx * 10).toByte(),
            )
        }
        val tree = object : MutablePointTree() {
            private var savedValue = ByteArray(cfg.packedBytesLength)
            private var savedDoc = 0

            override fun getValue(i: Int, packedValue: BytesRefBuilder) {
                packedValue.copyBytes(values[i])
            }

            override fun getByteAt(i: Int, k: Int): Byte = values[i][k]

            override fun getDocID(i: Int): Int = docIds[i]

            override fun swap(i: Int, j: Int) {
                val tv = values[i]
                values[i] = values[j]
                values[j] = tv
                val td = docIds[i]
                docIds[i] = docIds[j]
                docIds[j] = td
            }

            override fun save(i: Int, j: Int) {
                if (i != j) {
                    savedValue = values[i].copyOf()
                    savedDoc = docIds[i]
                }
            }

            override fun restore(i: Int, j: Int) {
                for (k in j - 1 downTo i + 1) {
                    values[k] = values[k - 1]
                    docIds[k] = docIds[k - 1]
                }
                if (j > i) {
                    values[i] = savedValue.copyOf()
                    docIds[i] = savedDoc
                }
            }

            override fun size(): Long = docIds.size.toLong()

            override fun visitDocValues(visitor: PointIntersectVisitor) {}
        }

        MutablePointTreeReaderUtils.partition(cfg, maxDoc = 10, splitDim = 0, commonPrefixLen = 0, reader = tree, from = 0, to = 6, mid = 3)
        for (i in 0 until 3) {
            assertTrue((values[i][3].toInt() and 0xFF) <= (values[3][3].toInt() and 0xFF))
        }
        for (i in 3 until 6) {
            assertTrue((values[i][3].toInt() and 0xFF) >= (values[3][3].toInt() and 0xFF))
        }

        MutablePointTreeReaderUtils.sortByDim(cfg, sortedDim = 0, commonPrefixLengths = intArrayOf(0, 0), reader = tree, from = 0, to = 6)
        for (i in 1 until 6) {
            assertTrue((values[i - 1][3].toInt() and 0xFF) <= (values[i][3].toInt() and 0xFF))
        }

        MutablePointTreeReaderUtils.sort(cfg, maxDoc = 10, reader = tree, from = 0, to = 6)
        for (i in 1 until 6) {
            val prev = com.oddlyclever.kucene.compat.lucene.fst.BytesRef(values[i - 1])
            val cur = com.oddlyclever.kucene.compat.lucene.fst.BytesRef(values[i])
            val cmp = prev.compareTo(cur)
            assertTrue(cmp < 0 || (cmp == 0 && docIds[i - 1] <= docIds[i]))
        }
    }
}
