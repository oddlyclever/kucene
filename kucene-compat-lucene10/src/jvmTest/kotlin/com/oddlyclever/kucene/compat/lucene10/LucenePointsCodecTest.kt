package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.BkdConfig
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldPoints
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LatLonPoint
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.StringField
import org.apache.lucene.geo.GeoEncodingUtils
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LucenePointsCodecTest {
    @Test
    fun lucene104CodecWritesPointsVerifiedByLucene() {
        val random = Random(31)
        val count = 1400
        val idField = FieldInfo("id", 0, omitNorms = true, indexOptions = IndexOptions.Docs)
        val priceField = FieldInfo("price", 1, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4)
        val boxField = FieldInfo("coords", 2, pointDimensionCount = 2, pointIndexDimensionCount = 2, pointNumBytes = 4)

        val idInverter = FieldInverter(idField)
        val prices = IntArray(count) { random.nextInt(-10_000, 10_000) }
        val coordsX = IntArray(count) { random.nextInt(-500, 500) }
        val coordsY = IntArray(count) { random.nextInt(-500, 500) }

        val pricePacked = ByteArray(count * 4)
        val boxPacked = ByteArray(count * 8)
        for (d in 0 until count) {
            idInverter.add(d, listOf(TokenOccurrence("doc$d".encodeToByteArray(), 0)))
            NumericPointUtils.intToSortableBytes(prices[d], pricePacked, d * 4)
            NumericPointUtils.intToSortableBytes(coordsX[d], boxPacked, d * 8)
            NumericPointUtils.intToSortableBytes(coordsY[d], boxPacked, d * 8 + 4)
        }
        val docIds = IntArray(count) { it }
        val data = SegmentData(
            maxDoc = count,
            fields = listOf(idField, priceField, boxField),
            inverted = listOf(idInverter.build()),
            storedFields = List(count) { d -> listOf(StoredFieldValue(0, StoredValue.Text("doc$d"))) },
            points = listOf(
                FieldPoints(1, BkdConfig(1, 1, 4), docIds, pricePacked),
                FieldPoints(2, BkdConfig(2, 2, 4), docIds, boxPacked),
            ),
        )

        for (compound in listOf(false, true)) {
            val dir = ByteArrayDirectory()
            val sci = Lucene104Codec.writeSegment(dir, "_0", data, useCompoundFile = compound)
            val infos = SegmentInfos(indexCreatedVersionMajor = 10).apply {
                counter = 1
                version = 1
                segments += sci
            }
            infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)

            val target = ByteBuffersDirectory()
            dir.copyInto(target)
            val check = ByteArrayOutputStream()
            val status = CheckIndex(target).use { it.setInfoStream(PrintStream(check)); it.checkIndex() }
            assertTrue(status.clean, "CheckIndex failed (compound=$compound):\n$check")

            DirectoryReader.open(target).use { reader ->
                val searcher = IndexSearcher(reader)
                repeat(8) {
                    val lo = random.nextInt(-10_000, 5_000)
                    val hi = lo + random.nextInt(1, 6_000)
                    val expected1d = (0 until count).filter { prices[it] in lo..hi }
                    val actual1d = searcher.search(IntPoint.newRangeQuery("price", lo, hi), count).scoreDocs.map { it.doc }.sorted()
                    assertEquals(expected1d, actual1d, "1D range [$lo,$hi]")

                    val x1 = random.nextInt(-500, 200)
                    val x2 = x1 + random.nextInt(10, 400)
                    val y1 = random.nextInt(-500, 200)
                    val y2 = y1 + random.nextInt(10, 400)
                    val expected2d = (0 until count).filter { coordsX[it] in x1..x2 && coordsY[it] in y1..y2 }
                    val actual2d = searcher.search(
                        IntPoint.newRangeQuery("coords", intArrayOf(x1, y1), intArrayOf(x2, y2)),
                        count,
                    ).scoreDocs.map { it.doc }.sorted()
                    assertEquals(expected2d, actual2d, "2D box")
                }
            }
        }
    }

    @Test
    fun lucene10IndexReaderQueriesLuceneMultiSegmentPointsWithDeletions() {
        val random = Random(55)
        val totalDocs = 3500
        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(1000)).use { w ->
            for (i in 0 until totalDocs) {
                w.addDocument(Document().apply {
                    add(StringField("id", "doc$i", Field.Store.NO))
                    add(IntPoint("i1", random.nextInt(-5000, 5000)))
                    add(LongPoint("l1", random.nextLong(-100_000L, 100_000L)))
                    add(IntPoint("i2", random.nextInt(-200, 200), random.nextInt(-200, 200)))
                    add(LatLonPoint("geo", random.nextDouble(-60.0, 60.0), random.nextDouble(-120.0, 120.0)))
                })
            }
            w.commit()
            for (i in 0 until totalDocs step 29) {
                w.deleteDocuments(Term("id", "doc$i"))
            }
            w.commit()
        }

        Lucene10IndexReader.open(luceneDir.toKucene()).use { kReader ->
            DirectoryReader.open(luceneDir).use { lReader ->
                assertTrue(kReader.segments.size > 1, "expected multi-segment index")
                assertEquals(lReader.numDocs(), kReader.numDocs)
                val searcher = IndexSearcher(lReader)
                repeat(10) {
                    val iLo = random.nextInt(-5000, 3000)
                    val iHi = iLo + random.nextInt(1, 3000)
                    assertContentEquals(
                        searchHits(searcher, IntPoint.newRangeQuery("i1", iLo, iHi)),
                        kReader.pointRangeQuery("i1", NumericPointUtils.encodeInt(iLo), NumericPointUtils.encodeInt(iHi)),
                    )

                    val lLo = random.nextLong(-100_000L, 50_000L)
                    val lHi = lLo + random.nextLong(1L, 80_000L)
                    assertContentEquals(
                        searchHits(searcher, LongPoint.newRangeQuery("l1", lLo, lHi)),
                        kReader.pointRangeQuery("l1", NumericPointUtils.encodeLong(lLo), NumericPointUtils.encodeLong(lHi)),
                    )

                    val x1 = random.nextInt(-200, 100)
                    val x2 = x1 + random.nextInt(10, 150)
                    val y1 = random.nextInt(-200, 100)
                    val y2 = y1 + random.nextInt(10, 150)
                    assertContentEquals(
                        searchHits(searcher, IntPoint.newRangeQuery("i2", intArrayOf(x1, y1), intArrayOf(x2, y2))),
                        kReader.pointRangeQuery(
                            "i2",
                            NumericPointUtils.encodeInt(x1) + NumericPointUtils.encodeInt(y1),
                            NumericPointUtils.encodeInt(x2) + NumericPointUtils.encodeInt(y2),
                        ),
                    )

                    val minLat = random.nextDouble(-60.0, 20.0)
                    val maxLat = minLat + random.nextDouble(1.0, 40.0)
                    val minLon = random.nextDouble(-120.0, 40.0)
                    val maxLon = minLon + random.nextDouble(1.0, 80.0)
                    assertContentEquals(
                        searchHits(searcher, LatLonPoint.newBoxQuery("geo", minLat, maxLat, minLon, maxLon)),
                        kReader.pointRangeQuery(
                            "geo",
                            NumericPointUtils.encodeInt(GeoEncodingUtils.encodeLatitude(minLat)) +
                                NumericPointUtils.encodeInt(GeoEncodingUtils.encodeLongitude(minLon)),
                            NumericPointUtils.encodeInt(GeoEncodingUtils.encodeLatitude(maxLat)) +
                                NumericPointUtils.encodeInt(GeoEncodingUtils.encodeLongitude(maxLon)),
                        ),
                    )
                }
            }
        }
    }

    private fun searchHits(searcher: IndexSearcher, query: org.apache.lucene.search.Query): IntArray =
        searcher.search(query, 10_000).scoreDocs.map { it.doc }.sorted().toIntArray()
}
