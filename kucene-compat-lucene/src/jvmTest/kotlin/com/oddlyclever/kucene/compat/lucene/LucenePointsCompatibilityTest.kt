package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoublePoint
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LatLonPoint
import org.apache.lucene.document.LongPoint
import org.apache.lucene.geo.GeoEncodingUtils
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LucenePointsCompatibilityTest {
    @Test
    fun luceneWrittenPointsReadAndQueriedByKucene() {
        val random = Random(42)
        val totalDocs = 2200
        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig().setUseCompoundFile(false)).use { writer ->
            for (d in 0 until totalDocs) {
                val doc = Document()
                doc.add(IntPoint("i1", random.nextInt(-20_000, 20_000)))
                if (d % 4 == 0) {
                    doc.add(IntPoint("i1", random.nextInt(-20_000, 20_000)))
                }
                doc.add(IntPoint("i2", random.nextInt(-500, 500), random.nextInt(-500, 500)))
                doc.add(LongPoint("l1", random.nextLong(-10_000_000L, 10_000_000L)))
                doc.add(DoublePoint("d1", random.nextDouble(-1000.0, 1000.0)))
                doc.add(LatLonPoint("geo", random.nextDouble(-85.0, 85.0), random.nextDouble(-175.0, 175.0)))
                // Include a low-cardinality field to trigger BKD -2 and -1 leaf modes
                doc.add(IntPoint("lowcard", if (d < 600) 7 else random.nextInt(0, 4)))
                writer.addDocument(doc)
            }
            writer.forceMerge(1)
            writer.commit()
        }

        val kuceneDir = luceneDir.toKucene()
        val segment = SegmentInfos.readLatestCommit(kuceneDir, lucene10SegmentInfoReader).segments.single().info
        val fieldInfos = Lucene94FieldInfosFormat.read(kuceneDir, segment)

        DirectoryReader.open(luceneDir).use { reader ->
            val leaf = reader.leaves().single().reader()
            val searcher = IndexSearcher(reader)
            Lucene90PointsFormat.open(kuceneDir, segment, fieldInfos).use { kPoints ->
                for (name in listOf("i1", "i2", "l1", "d1", "geo", "lowcard")) {
                    val lpv = leaf.getPointValues(name)!!
                    val kpv = kPoints[name]!!
                    assertEquals(lpv.size(), kpv.size, "$name size")
                    assertEquals(lpv.docCount, kpv.docCount, "$name docCount")
                    assertContentEquals(lpv.minPackedValue, kpv.minPackedValue, "$name min")
                    assertContentEquals(lpv.maxPackedValue, kpv.maxPackedValue, "$name max")
                }

                repeat(8) {
                    val iLo = random.nextInt(-25_000, 25_000)
                    val iHi = iLo + random.nextInt(1, 15_000)
                    assertEquals(
                        searchHits(searcher, IntPoint.newRangeQuery("i1", iLo, iHi)),
                        kPoints["i1"]!!.rangeQuery(NumericPointUtils.encodeInt(iLo), NumericPointUtils.encodeInt(iHi)).toList(),
                    )

                    val xLo = random.nextInt(-600, 300)
                    val xHi = xLo + random.nextInt(10, 400)
                    val yLo = random.nextInt(-600, 300)
                    val yHi = yLo + random.nextInt(10, 400)
                    assertEquals(
                        searchHits(searcher, IntPoint.newRangeQuery("i2", intArrayOf(xLo, yLo), intArrayOf(xHi, yHi))),
                        kPoints["i2"]!!.rangeQuery(
                            NumericPointUtils.encodeInt(xLo) + NumericPointUtils.encodeInt(yLo),
                            NumericPointUtils.encodeInt(xHi) + NumericPointUtils.encodeInt(yHi),
                        ).toList(),
                    )

                    val dLo = random.nextDouble(-1200.0, 500.0)
                    val dHi = dLo + random.nextDouble(1.0, 700.0)
                    assertEquals(
                        searchHits(searcher, DoublePoint.newRangeQuery("d1", dLo, dHi)),
                        kPoints["d1"]!!.rangeQuery(NumericPointUtils.encodeDouble(dLo), NumericPointUtils.encodeDouble(dHi)).toList(),
                    )

                    val minLat = random.nextDouble(-80.0, 40.0)
                    val maxLat = minLat + random.nextDouble(1.0, 40.0)
                    val minLon = random.nextDouble(-170.0, 80.0)
                    val maxLon = minLon + random.nextDouble(1.0, 90.0)
                    val geoLo = NumericPointUtils.encodeInt(GeoEncodingUtils.encodeLatitude(minLat)) +
                        NumericPointUtils.encodeInt(GeoEncodingUtils.encodeLongitude(minLon))
                    val geoHi = NumericPointUtils.encodeInt(GeoEncodingUtils.encodeLatitude(maxLat)) +
                        NumericPointUtils.encodeInt(GeoEncodingUtils.encodeLongitude(maxLon))
                    assertEquals(
                        searchHits(searcher, LatLonPoint.newBoxQuery("geo", minLat, maxLat, minLon, maxLon)),
                        kPoints["geo"]!!.rangeQuery(geoLo, geoHi).toList(),
                    )
                }

                // Low-cardinality equality checks across all leaves
                assertEquals(
                    searchHits(searcher, IntPoint.newExactQuery("lowcard", 7)),
                    kPoints["lowcard"]!!.rangeQuery(NumericPointUtils.encodeInt(7), NumericPointUtils.encodeInt(7)).toList(),
                )
            }
        }
    }

    @Test
    fun kuceneWrittenPointsPassLuceneCheckIndexAndQueries() {
        val random = Random(123)
        val totalDocs = 1800
        val i1Vals = IntArray(totalDocs) { random.nextInt(-100_000, 100_000) }
        val i2X = IntArray(totalDocs) { random.nextInt(-1000, 1000) }
        val i2Y = IntArray(totalDocs) { random.nextInt(-1000, 1000) }
        val l1Vals = LongArray(totalDocs) { random.nextLong(-1_000_000_000L, 1_000_000_000L) }
        val dupVals = IntArray(totalDocs) { if (it < 700) 99 else it % 5 }

        val i1Packed = ByteArray(totalDocs * 4).apply {
            for (d in 0 until totalDocs) NumericPointUtils.intToSortableBytes(i1Vals[d], this, d * 4)
        }
        val i2Packed = ByteArray(totalDocs * 8).apply {
            for (d in 0 until totalDocs) {
                NumericPointUtils.intToSortableBytes(i2X[d], this, d * 8)
                NumericPointUtils.intToSortableBytes(i2Y[d], this, d * 8 + 4)
            }
        }
        val l1Packed = ByteArray(totalDocs * 8).apply {
            for (d in 0 until totalDocs) NumericPointUtils.longToSortableBytes(l1Vals[d], this, d * 8)
        }
        val dupPacked = ByteArray(totalDocs * 4).apply {
            for (d in 0 until totalDocs) NumericPointUtils.intToSortableBytes(dupVals[d], this, d * 4)
        }

        val docIds = IntArray(totalDocs) { it }
        val fields = listOf(
            FieldInfo("i1", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4),
            FieldInfo("i2", 1, pointDimensionCount = 2, pointIndexDimensionCount = 2, pointNumBytes = 4),
            FieldInfo("l1", 2, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 8),
            FieldInfo("dup", 3, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4),
        )
        val fieldPoints = listOf(
            FieldPoints(0, BkdConfig(1, 1, 4), docIds, i1Packed),
            FieldPoints(1, BkdConfig(2, 2, 4), docIds, i2Packed),
            FieldPoints(2, BkdConfig(1, 1, 8), docIds, l1Packed),
            FieldPoints(3, BkdConfig(1, 1, 4), docIds, dupPacked),
        )

        val dir = ByteArrayDirectory()
        val id = IndexFileNames.randomId()
        var segment = SegmentInfo(
            name = "_0",
            id = id,
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = totalDocs,
            isCompoundFile = false,
            diagnostics = mapOf("source" to "flush"),
            attributes = mapOf(Lucene90StoredFieldsFormat.MODE_KEY to Lucene90StoredFieldsFormat.BEST_SPEED),
            codecName = "Lucene104",
        )
        Lucene94FieldInfosFormat.write(dir, segment, FieldInfos(fields), Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER)
        Lucene90StoredFieldsFormat.write(dir, segment, List(totalDocs) { emptyList() })
        Lucene90PointsFormat.write(dir, segment, fieldPoints)
        val siName = IndexFileNames.segmentFileName(segment.name, "", Lucene99SegmentInfoFormat.SI_EXTENSION)
        segment = segment.copy(files = dir.listAll().toSet() + siName)
        Lucene99SegmentInfoFormat.write(dir, segment)

        val infos = SegmentInfos(indexCreatedVersionMajor = 10).apply {
            counter = 1
            version = 1
            segments += SegmentCommitInfo(segment, id = IndexFileNames.randomId())
        }
        infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)

        val target = ByteBuffersDirectory()
        dir.copyInto(target)
        val checkOut = ByteArrayOutputStream()
        val status = CheckIndex(target).use { it.setInfoStream(PrintStream(checkOut)); it.checkIndex() }
        assertTrue(status.clean, "CheckIndex failed:\n$checkOut")

        DirectoryReader.open(target).use { reader ->
            val searcher = IndexSearcher(reader)
            repeat(10) {
                val lo = random.nextInt(-110_000, 90_000)
                val hi = lo + random.nextInt(1, 40_000)
                val expected1d = (0 until totalDocs).filter { i1Vals[it] in lo..hi }
                assertEquals(expected1d, searchHits(searcher, IntPoint.newRangeQuery("i1", lo, hi)))

                val x1 = random.nextInt(-1000, 500)
                val x2 = x1 + random.nextInt(10, 600)
                val y1 = random.nextInt(-1000, 500)
                val y2 = y1 + random.nextInt(10, 600)
                val expected2d = (0 until totalDocs).filter { i2X[it] in x1..x2 && i2Y[it] in y1..y2 }
                assertEquals(expected2d, searchHits(searcher, IntPoint.newRangeQuery("i2", intArrayOf(x1, y1), intArrayOf(x2, y2))))

                val lLo = random.nextLong(-1_000_000_000L, 500_000_000L)
                val lHi = lLo + random.nextLong(1L, 700_000_000L)
                val expectedLong = (0 until totalDocs).filter { l1Vals[it] in lLo..lHi }
                assertEquals(expectedLong, searchHits(searcher, LongPoint.newRangeQuery("l1", lLo, lHi)))
            }
            assertEquals(
                (0 until totalDocs).filter { dupVals[it] == 99 },
                searchHits(searcher, IntPoint.newExactQuery("dup", 99)),
            )
        }
    }

    private fun searchHits(searcher: IndexSearcher, query: org.apache.lucene.search.Query): List<Int> {
        val top = searcher.search(query, 10_000)
        return top.scoreDocs.map { it.doc }.sorted()
    }
}
