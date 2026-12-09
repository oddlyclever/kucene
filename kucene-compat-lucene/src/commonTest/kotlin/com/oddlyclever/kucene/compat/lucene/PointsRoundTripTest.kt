package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PointsRoundTripTest {
    private val baseSegment = SegmentInfo(
        name = "_0",
        id = ByteArray(16) { (it + 1).toByte() },
        version = LuceneVersion.LUCENE_10_6_0,
        minVersion = LuceneVersion.LUCENE_10_6_0,
        maxDoc = 50_000_000,
        isCompoundFile = false,
        attributes = emptyMap(),
        codecName = "Lucene104",
    )

    @Test
    fun numericPointUtilsPreservesOrder() {
        val ints = listOf(Int.MIN_VALUE, -1_000_000, -1, 0, 1, 42, Int.MAX_VALUE)
        for (v in ints) {
            assertEquals(v, NumericPointUtils.sortableBytesToInt(NumericPointUtils.encodeInt(v)))
        }
        for (i in 0 until ints.lastIndex) {
            assertTrue(compareBytesUnsigned(NumericPointUtils.encodeInt(ints[i]), NumericPointUtils.encodeInt(ints[i + 1])) < 0)
        }

        val longs = listOf(Long.MIN_VALUE, -9_000_000_000L, -1L, 0L, 1L, 9_000_000_000L, Long.MAX_VALUE)
        for (v in longs) {
            assertEquals(v, NumericPointUtils.sortableBytesToLong(NumericPointUtils.encodeLong(v)))
        }
        for (i in 0 until longs.lastIndex) {
            assertTrue(compareBytesUnsigned(NumericPointUtils.encodeLong(longs[i]), NumericPointUtils.encodeLong(longs[i + 1])) < 0)
        }

        val floats = listOf(Float.NEGATIVE_INFINITY, -100.5f, -0.0f, 0.0f, 0.5f, 100.5f, Float.POSITIVE_INFINITY, Float.NaN)
        for (v in floats) {
            val decoded = NumericPointUtils.sortableBytesToFloat(NumericPointUtils.encodeFloat(v))
            assertEquals(v.toBits(), decoded.toBits())
        }
        for (i in 0 until floats.lastIndex) {
            assertTrue(compareBytesUnsigned(NumericPointUtils.encodeFloat(floats[i]), NumericPointUtils.encodeFloat(floats[i + 1])) < 0)
        }

        val doubles = listOf(Double.NEGATIVE_INFINITY, -1e9, -0.0, 0.0, 1e-9, 1e9, Double.POSITIVE_INFINITY, Double.NaN)
        for (v in doubles) {
            val decoded = NumericPointUtils.sortableBytesToDouble(NumericPointUtils.encodeDouble(v))
            assertEquals(v.toBits(), decoded.toBits())
        }
        for (i in 0 until doubles.lastIndex) {
            assertTrue(compareBytesUnsigned(NumericPointUtils.encodeDouble(doubles[i]), NumericPointUtils.encodeDouble(doubles[i + 1])) < 0)
        }
    }

    @Test
    fun oneDimUnbalancedMultiLeafRoundTrip() {
        val random = Random(17)
        for (totalPoints in listOf(1, 512, 1400, 2500)) {
            val docIds = IntArray(totalPoints) { (it * 3) % 2100 }
            val values = IntArray(totalPoints) { random.nextInt(-50_000, 50_000) }
            val packed = ByteArray(totalPoints * 4)
            for (i in 0 until totalPoints) {
                NumericPointUtils.intToSortableBytes(values[i], packed, i * 4)
            }
            val config = BkdConfig(numDims = 1, numIndexDims = 1, bytesPerDim = 4)
            val fi = FieldInfo("n", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4)
            val dir = ByteArrayDirectory()
            Lucene90PointsFormat.write(dir, baseSegment, listOf(FieldPoints(0, config, docIds, packed)))

            Lucene90PointsFormat.open(dir, baseSegment, FieldInfos(listOf(fi))).use { reader ->
                val pv = reader["n"]!!
                assertEquals(totalPoints.toLong(), pv.size)
                assertEquals(docIds.toSet().size, pv.docCount)
                assertEquals(values.min(), NumericPointUtils.sortableBytesToInt(pv.minPackedValue))
                assertEquals(values.max(), NumericPointUtils.sortableBytesToInt(pv.maxPackedValue))

                val treeClone = pv.pointTree().clone()
                assertEquals(totalPoints.toLong(), treeClone.size())

                repeat(15) {
                    val a = random.nextInt(-60_000, 60_000)
                    val b = random.nextInt(-60_000, 60_000)
                    val lo = minOf(a, b)
                    val hi = maxOf(a, b)
                    val expected = (0 until totalPoints)
                        .filter { values[it] in lo..hi }
                        .map { docIds[it] }
                        .distinct()
                        .sorted()
                        .toIntArray()
                    val actual = pv.rangeQuery(NumericPointUtils.encodeInt(lo), NumericPointUtils.encodeInt(hi))
                    assertContentEquals(expected, actual, "total=$totalPoints range=[$lo,$hi]")
                }
            }
        }
    }

    @Test
    fun multiDimAndSelectiveIndexDimsRoundTrip() {
        val random = Random(99)
        // 3D points where only 2 dimensions are indexed in inner nodes, small leaf size for deep tree.
        val config = BkdConfig(numDims = 3, numIndexDims = 2, bytesPerDim = 4, maxPointsInLeafNode = 32)
        val count = 350
        val docIds = IntArray(count) { it }
        val coords = Array(count) { IntArray(3) { random.nextInt(-1000, 1000) } }
        val packed = ByteArray(count * 12)
        for (i in 0 until count) {
            NumericPointUtils.intToSortableBytes(coords[i][0], packed, i * 12)
            NumericPointUtils.intToSortableBytes(coords[i][1], packed, i * 12 + 4)
            NumericPointUtils.intToSortableBytes(coords[i][2], packed, i * 12 + 8)
        }
        val fi = FieldInfo("box", 3, pointDimensionCount = 3, pointIndexDimensionCount = 2, pointNumBytes = 4)
        val dir = ByteArrayDirectory()
        Lucene90PointsFormat.write(dir, baseSegment, listOf(FieldPoints(3, config, docIds, packed)))

        Lucene90PointsFormat.open(dir, baseSegment, FieldInfos(listOf(fi))).use { reader ->
            val pv = reader["box"]!!
            assertEquals(count.toLong(), pv.size)
            assertEquals(count, pv.docCount)

            val collected = LinkedHashMap<Int, List<Int>>()
            pv.intersect(
                object : PointIntersectVisitor {
                    override fun visit(docId: Int) = error("only CellCrossesQuery expected")
                    override fun visit(docId: Int, packedValue: ByteArray) {
                        collected[docId] = listOf(
                            NumericPointUtils.sortableBytesToInt(packedValue, 0),
                            NumericPointUtils.sortableBytesToInt(packedValue, 4),
                            NumericPointUtils.sortableBytesToInt(packedValue, 8),
                        )
                    }

                    override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                        PointRelation.CellCrossesQuery
                },
            )
            assertEquals(count, collected.size)
            for (d in 0 until count) {
                assertEquals(coords[d].toList(), collected[d], "mismatch for doc $d")
            }

            repeat(15) {
                val x1 = random.nextInt(-1100, 1100)
                val x2 = random.nextInt(-1100, 1100)
                val y1 = random.nextInt(-1100, 1100)
                val y2 = random.nextInt(-1100, 1100)
                val xLo = minOf(x1, x2)
                val xHi = maxOf(x1, x2)
                val yLo = minOf(y1, y2)
                val yHi = maxOf(y1, y2)
                val lo = NumericPointUtils.encodeInt(xLo) + NumericPointUtils.encodeInt(yLo)
                val hi = NumericPointUtils.encodeInt(xHi) + NumericPointUtils.encodeInt(yHi)
                val expected = (0 until count)
                    .filter { coords[it][0] in xLo..xHi && coords[it][1] in yLo..yHi }
                    .sorted()
                    .toIntArray()
                assertContentEquals(expected, pv.rangeQuery(lo, hi))
            }
        }
    }

    @Test
    fun allDocIdEncodingsAndLeafCardinalitiesRoundTrip() {
        val random = Random(7)
        val cases = listOf(
            IntArray(100) { 40 + it }, // continuous
            IntArray(100) { it * 5 }, // bitset
            IntArray(101) { 50_000 + ((it * 13) % 900) }, // delta-16 odd count
            IntArray(199) { (it * 9_973) % 1_500_000 }, // bpv21 (with tail < 3)
            IntArray(170) { 2_200_000 + (it * 7_919) % 10_000_000 }, // bpv24
            IntArray(130) { 20_000_000 + (it * 104_729) % 25_000_000 }, // bpv32
        )
        for (version in listOf(BkdConfig.VERSION_META_FILE, BkdConfig.VERSION_CURRENT)) {
            val codec = BkdDocIds(512, version)
            for ((idx, docs) in cases.withIndex()) {
                val out = ByteArrayDataOutput()
                codec.writeDocIds(docs, 0, docs.size, out)
                val dir = ByteArrayDirectory()
                dir.createOutput("docs").use { o -> o.writeBytes(out.toByteArray()) }
                val decoded = IntArray(docs.size)
                dir.openInput("docs").use { inp -> codec.readInts(inp, docs.size, decoded) }
                assertContentEquals(docs, decoded, "version=$version case=$idx")
            }
        }

        // Leaf cardinalities: all-equal (-1), low-cardinality (-2), high-cardinality (>=0)
        val config = BkdConfig(1, 1, 8, maxPointsInLeafNode = 512)
        val equalDocs = IntArray(200) { it }
        val equalVals = ByteArray(200 * 8).apply {
            val v = NumericPointUtils.encodeLong(777L)
            for (i in 0 until 200) v.copyInto(this, i * 8)
        }
        val lowCardDocs = IntArray(300) { (it * 11) % 350 }
        val lowChoices = listOf(10L, 20L, 30L).map { NumericPointUtils.encodeLong(it) }
        val lowCardVals = ByteArray(300 * 8).apply {
            for (i in 0 until 300) lowChoices[i % 3].copyInto(this, i * 8)
        }
        val highCardDocs = IntArray(300) { it }
        val highCardVals = ByteArray(300 * 8).apply {
            for (i in 0 until 300) NumericPointUtils.longToSortableBytes(random.nextLong(0L, 1_000_000L), this, i * 8)
        }
        val infos = FieldInfos(
            listOf(
                FieldInfo("eq", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 8),
                FieldInfo("lo", 1, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 8),
                FieldInfo("hi", 2, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 8),
            ),
        )
        for (fmtVer in listOf(Lucene90PointsFormat.VERSION_START, Lucene90PointsFormat.VERSION_CURRENT)) {
            val dir = ByteArrayDirectory()
            Lucene90PointsFormat.write(
                dir,
                baseSegment,
                listOf(
                    FieldPoints(0, config, equalDocs, equalVals),
                    FieldPoints(1, config, lowCardDocs, lowCardVals),
                    FieldPoints(2, config, highCardDocs, highCardVals),
                ),
                version = fmtVer,
            )
            Lucene90PointsFormat.open(dir, baseSegment, infos).use { reader ->
                assertEquals(200L, reader["eq"]!!.size)
                assertContentEquals(equalDocs, reader["eq"]!!.rangeQuery(NumericPointUtils.encodeLong(777L), NumericPointUtils.encodeLong(777L)))
                assertEquals(300L, reader["lo"]!!.size)
                assertContentEquals(
                    (0 until 300).filter { it % 3 == 1 }.map { lowCardDocs[it] }.distinct().sorted().toIntArray(),
                    reader["lo"]!!.rangeQuery(NumericPointUtils.encodeLong(20L), NumericPointUtils.encodeLong(20L)),
                )
                assertEquals(300L, reader["hi"]!!.size)
            }
        }
    }

    @Test
    fun emptyFieldsWritesValidHeaderAndFooter() {
        val dir = ByteArrayDirectory()
        val fi = FieldInfo("empty", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4)
        Lucene90PointsFormat.write(
            dir,
            baseSegment,
            listOf(FieldPoints(0, BkdConfig(1, 1, 4), IntArray(0), ByteArray(0))),
        )
        Lucene90PointsFormat.open(dir, baseSegment, FieldInfos(listOf(fi))).use { reader ->
            assertNull(reader["empty"])
        }
    }

    private fun compareBytesUnsigned(a: ByteArray, b: ByteArray): Int {
        for (i in a.indices) {
            val cmp = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (cmp != 0) return cmp
        }
        return 0
    }
}
