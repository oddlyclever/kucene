package com.oddlyclever.kucene

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.LatLonShape as LuceneLatLonShape
import org.apache.lucene.document.ShapeField as LuceneShapeField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.XYShape as LuceneXYShape
import org.apache.lucene.geo.Line as LuceneLine
import org.apache.lucene.geo.Polygon as LucenePolygon
import org.apache.lucene.geo.XYLine as LuceneXYLine
import org.apache.lucene.geo.XYPolygon as LuceneXYPolygon
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneShapeDocValuesParityTest {

    @Test
    fun latLonShapeDocValuesWireBytesAndMetadataMatchLucene106() {
        val holeLats = doubleArrayOf(3.0, 3.0, 7.0, 7.0, 3.0)
        val holeLons = doubleArrayOf(3.0, 7.0, 7.0, 3.0, 3.0)
        val outerLats = doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0)
        val outerLons = doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0)
        val lHole = LucenePolygon(holeLats, holeLons)
        val lPoly = LucenePolygon(outerLats, outerLons, lHole)
        val kPoly = Polygon(outerLats, outerLons, listOf(Polygon(holeLats, holeLons)))

        val lConcaveLats = doubleArrayOf(0.0, 0.0, 4.0, 4.0, 10.0, 10.0, 0.0)
        val lConcaveLons = doubleArrayOf(0.0, 10.0, 10.0, 5.0, 5.0, 0.0, 0.0)
        val lConcave = LucenePolygon(lConcaveLats, lConcaveLons)
        val kConcave = Polygon(lConcaveLats, lConcaveLons)

        val lLineLats = doubleArrayOf(10.0, 12.0, 15.5, 18.0)
        val lLineLons = doubleArrayOf(20.0, 22.5, 21.0, 25.0)
        val lLine = LuceneLine(lLineLats, lLineLons)

        val cases = listOf(
            Triple("point", true,
                LuceneLatLonShape.createDocValueField("g", 45.5, -73.6) to
                    LatLonShapeDocValuesField.point("g", 45.5, -73.6)),
            Triple("line", true,
                LuceneLatLonShape.createDocValueField("g", lLine) to
                    LatLonShapeDocValuesField.line("g", lLineLats, lLineLons)),
            Triple("polygonWithHole", true,
                LuceneLatLonShape.createDocValueField("g", lPoly) to
                    LatLonShapeDocValuesField.polygon("g", kPoly)),
            Triple("concavePolygon", false,
                LuceneLatLonShape.createDocValueField("g", lConcave) to
                    LatLonShapeDocValuesField.polygon("g", kConcave)),
        )

        val probeBoxes = listOf(
            LatLonShapeGeometry.Box(1.0, 2.0, 1.0, 2.0),
            LatLonShapeGeometry.Box(4.5, 5.5, 6.0, 8.0),
            LatLonShapeGeometry.Box(-20.0, 50.0, -90.0, 40.0),
            LatLonShapeGeometry.Box(70.0, 80.0, 70.0, 80.0),
        )

        for ((label, requireExactBytes, pair) in cases) {
            val (lField, kField) = pair
            val lBytesRef = lField.binaryValue()
            val lBytes = lBytesRef.bytes.copyOfRange(lBytesRef.offset, lBytesRef.offset + lBytesRef.length)
            val kBytes = kField.binaryValue

            if (requireExactBytes) {
                assertContentEquals(lBytes, kBytes, "Wire bytes mismatch for LatLon $label")
            }

            // Cross-read Lucene bytes -> Kucene, and Kucene bytes -> Lucene
            val kFromLucene = LatLonShapeDocValues(lBytes)
            val kFromKucene = kField.latLonShapeDocValues
            val lFromKucene = LuceneLatLonShape.createLatLonShapeDocValues(LuceneBytesRef(kBytes))

            assertEquals(lField.numberOfTerms(), kField.numberOfTerms(), label)
            assertEquals(lField.highestDimensionType.ordinal, kField.highestDimensionType.ordinal, label)
            assertEquals(lFromKucene.numberOfTerms(), kFromLucene.numberOfTerms(), label)
            assertEquals(lFromKucene.centroid.lat, kFromLucene.centroid.latitude, 0.0, label)
            assertEquals(lFromKucene.centroid.lon, kFromLucene.centroid.longitude, 0.0, label)
            assertEquals(lFromKucene.boundingBox.minLat, kFromLucene.boundingBox.minLatitude, 0.0, label)
            assertEquals(lFromKucene.boundingBox.maxLat, kFromLucene.boundingBox.maxLatitude, 0.0, label)
            assertEquals(lFromKucene.boundingBox.minLon, kFromLucene.boundingBox.minLongitude, 0.0, label)
            assertEquals(lFromKucene.boundingBox.maxLon, kFromLucene.boundingBox.maxLongitude, 0.0, label)
            for (box in probeBoxes) {
                assertEquals(kFromLucene.relate(box), kFromKucene.relate(box), "$label relate $box")
            }
        }

        val lEncodedFields = LuceneLatLonShape.createIndexableFields("g", lConcave)
        val kPacked = LatLonShapeEncoding.polygon(kConcave)
        assertEquals(lEncodedFields.size, kPacked.size)
        val lFromIdx = LuceneLatLonShape.createDocValueField("g", lEncodedFields)
        val kFromPacked = LatLonShapeDocValuesField.fromEncodedTriangles("g", kPacked)
        assertEquals(lFromIdx.numberOfTerms(), kFromPacked.numberOfTerms())
        assertEquals(lFromIdx.highestDimensionType.ordinal, kFromPacked.highestDimensionType.ordinal)
    }

    @Test
    fun xyShapeDocValuesWireBytesAndMetadataMatchLucene106() {
        val convexX = floatArrayOf(0f, 5f, 4f, -1f, 0f)
        val convexY = floatArrayOf(0f, 1f, 6f, 4f, 0f)
        val lConvex = LuceneXYPolygon(convexX, convexY)
        val kConvex = XYPolygon(convexX, convexY)

        val holeX = floatArrayOf(2f, 4f, 4f, 2f, 2f)
        val holeY = floatArrayOf(2f, 2f, 4f, 4f, 2f)
        val outerX = floatArrayOf(0f, 10f, 10f, 0f, 0f)
        val outerY = floatArrayOf(0f, 0f, 10f, 10f, 0f)
        val lPoly = LuceneXYPolygon(outerX, outerY, LuceneXYPolygon(holeX, holeY))
        val kPoly = XYPolygon(outerX, outerY, listOf(XYPolygon(holeX, holeY)))

        val lineX = floatArrayOf(-5f, 0f, 3.5f, 8f)
        val lineY = floatArrayOf(-2f, 1.5f, 1.5f, 7f)
        val lLine = LuceneXYLine(lineX, lineY)

        val cases = listOf(
            Triple("point", true,
                LuceneXYShape.createDocValueField("s", -12.5f, 34.25f) to
                    XYShapeDocValuesField.point("s", -12.5f, 34.25f)),
            Triple("line", true,
                LuceneXYShape.createDocValueField("s", lLine) to
                    XYShapeDocValuesField.line("s", lineX, lineY)),
            Triple("convexQuad", true,
                LuceneXYShape.createDocValueField("s", lConvex) to
                    XYShapeDocValuesField.polygon("s", kConvex)),
            Triple("polygonWithHole", false,
                LuceneXYShape.createDocValueField("s", lPoly) to
                    XYShapeDocValuesField.polygon("s", kPoly)),
        )

        val probeRects = listOf(
            XYShapeGeometry.Rectangle(2.5f, 3.5f, 2.5f, 3.5f),
            XYShapeGeometry.Rectangle(-20f, 50f, -20f, 50f),
            XYShapeGeometry.Rectangle(1f, 2f, 1f, 2f),
            XYShapeGeometry.Rectangle(100f, 110f, 100f, 110f),
        )

        for ((label, requireExactBytes, pair) in cases) {
            val (lField, kField) = pair
            val lBytesRef = lField.binaryValue()
            val lBytes = lBytesRef.bytes.copyOfRange(lBytesRef.offset, lBytesRef.offset + lBytesRef.length)
            val kBytes = kField.binaryValue

            if (requireExactBytes) {
                assertContentEquals(lBytes, kBytes, "Wire bytes mismatch for XY $label")
            }

            val kFromLucene = XYShapeDocValues(lBytes)
            val kFromKucene = kField.xyShapeDocValues
            val lFromKucene = LuceneXYShape.createXYShapeDocValues(LuceneBytesRef(kBytes))

            assertEquals(lField.numberOfTerms(), kField.numberOfTerms(), label)
            assertEquals(lField.highestDimensionType.ordinal, kField.highestDimensionType.ordinal, label)
            assertEquals(lFromKucene.centroid.x, kFromLucene.centroid.x, label)
            assertEquals(lFromKucene.centroid.y, kFromLucene.centroid.y, label)
            assertEquals(lFromKucene.boundingBox.minX, kFromLucene.boundingBox.minX, label)
            assertEquals(lFromKucene.boundingBox.maxX, kFromLucene.boundingBox.maxX, label)
            assertEquals(lFromKucene.boundingBox.minY, kFromLucene.boundingBox.minY, label)
            assertEquals(lFromKucene.boundingBox.maxY, kFromLucene.boundingBox.maxY, label)
            for (rect in probeRects) {
                assertEquals(kFromLucene.relate(rect), kFromKucene.relate(rect), "$label relate $rect")
            }
        }

        val kPacked = XYShapeEncoding.polygon(kConvex)
        val kFromPacked = XYShapeDocValuesField.fromEncodedTriangles("s", kPacked)
        val lFromPacked = LuceneXYShape.createXYShapeDocValues(LuceneBytesRef(kFromPacked.binaryValue))
        assertEquals(kPacked.size, lFromPacked.numberOfTerms())
    }

    @Test
    fun docValuesBoxQueriesMatchLucene106() {
        val holeLats = doubleArrayOf(3.0, 3.0, 7.0, 7.0, 3.0)
        val holeLons = doubleArrayOf(3.0, 7.0, 7.0, 3.0, 3.0)
        val outerLats = doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0)
        val outerLons = doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0)

        val lGeoDocs = listOf(
            "pt_inside" to LuceneLatLonShape.createDocValueField("geo", 5.0, 5.0),
            "line_cross" to LuceneLatLonShape.createDocValueField("geo", LuceneLine(doubleArrayOf(1.0, 12.0), doubleArrayOf(1.0, 12.0))),
            "poly_hole" to LuceneLatLonShape.createDocValueField("geo", LucenePolygon(outerLats, outerLons, LucenePolygon(holeLats, holeLons))),
            "far_away" to LuceneLatLonShape.createDocValueField("geo", -40.0, -60.0),
            "dateline" to LuceneLatLonShape.createDocValueField("geo", 10.0, -175.0),
        )
        val kGeoDocs = listOf(
            "pt_inside" to LatLonShapeDocValuesField.point("geo", 5.0, 5.0),
            "line_cross" to LatLonShapeDocValuesField.line("geo", doubleArrayOf(1.0, 12.0), doubleArrayOf(1.0, 12.0)),
            "poly_hole" to LatLonShapeDocValuesField.polygon("geo", Polygon(outerLats, outerLons, listOf(Polygon(holeLats, holeLons)))),
            "far_away" to LatLonShapeDocValuesField.point("geo", -40.0, -60.0),
            "dateline" to LatLonShapeDocValuesField.point("geo", 10.0, -175.0),
        )

        ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                for ((id, f) in lGeoDocs) {
                    w.addDocument(LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(f)
                    })
                }
                w.addDocument(LuceneDocument().apply { add(LuceneStringField("id", "missing", LuceneField.Store.YES)) })
            }
            val kIdx = InMemoryIndex()
            for ((id, f) in kGeoDocs) {
                kIdx.addDocument(Document.of(StringField("id", id), f))
            }
            kIdx.addDocument(Document.of(StringField("id", "missing")))
            val kReader = kIdx.asReader()
            val kStored = kReader.storedFields()
            val kSearcher = IndexSearcher(kReader)

            DirectoryReader.open(dir).use { r ->
                val lSearcher = LuceneIndexSearcher(r)
                val boxes = listOf(
                    arrayOf(4.0, 6.0, 4.0, 6.0),
                    arrayOf(-1.0, 11.0, -1.0, 11.0),
                    arrayOf(5.0, 15.0, 170.0, -170.0),
                )
                val rels = listOf(
                    LuceneShapeField.QueryRelation.INTERSECTS to ShapeRelation.Intersects,
                    LuceneShapeField.QueryRelation.WITHIN to ShapeRelation.Within,
                    LuceneShapeField.QueryRelation.DISJOINT to ShapeRelation.Disjoint,
                )
                for (box in boxes) {
                    for ((lRel, kRel) in rels) {
                        val lq = LuceneLatLonShape.newSlowDocValuesBoxQuery("geo", lRel, box[0], box[1], box[2], box[3])
                        val kq = LatLonShapeDocValuesQuery("geo", kRel, LatLonShapeGeometry.Box(box[0], box[1], box[2], box[3]))
                        val lIds = lSearcher.search(lq, 20).scoreDocs.map { lSearcher.storedFields().document(it.doc).get("id") }
                        val kIds = kSearcher.search(kq, 20).scoreDocs.map { kStored.document(it.docId).get("id") }
                        assertEquals(lIds, kIds, "LatLon box=${box.toList()} rel=$kRel")
                    }
                }
            }
        }

        // XY doc-values box query parity
        val lXyDocs = listOf(
            "pt" to LuceneXYShape.createDocValueField("xy", 2f, 3f),
            "line" to LuceneXYShape.createDocValueField("xy", LuceneXYLine(floatArrayOf(0f, 12f), floatArrayOf(0f, 12f))),
            "poly" to LuceneXYShape.createDocValueField(
                "xy",
                LuceneXYPolygon(
                    floatArrayOf(0f, 10f, 10f, 0f, 0f),
                    floatArrayOf(0f, 0f, 10f, 10f, 0f),
                    LuceneXYPolygon(floatArrayOf(3f, 7f, 7f, 3f, 3f), floatArrayOf(3f, 3f, 7f, 7f, 3f)),
                ),
            ),
            "far" to LuceneXYShape.createDocValueField("xy", 50f, 50f),
        )
        val kXyDocs = listOf(
            "pt" to XYShapeDocValuesField.point("xy", 2f, 3f),
            "line" to XYShapeDocValuesField.line("xy", floatArrayOf(0f, 12f), floatArrayOf(0f, 12f)),
            "poly" to XYShapeDocValuesField.polygon(
                "xy",
                XYPolygon(
                    floatArrayOf(0f, 10f, 10f, 0f, 0f),
                    floatArrayOf(0f, 0f, 10f, 10f, 0f),
                    listOf(XYPolygon(floatArrayOf(3f, 7f, 7f, 3f, 3f), floatArrayOf(3f, 3f, 7f, 7f, 3f))),
                ),
            ),
            "far" to XYShapeDocValuesField.point("xy", 50f, 50f),
        )

        ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                for ((id, f) in lXyDocs) {
                    w.addDocument(LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(f)
                    })
                }
                w.addDocument(LuceneDocument().apply { add(LuceneStringField("id", "missing", LuceneField.Store.YES)) })
            }
            val kIdx = InMemoryIndex()
            for ((id, f) in kXyDocs) {
                kIdx.addDocument(Document.of(StringField("id", id), f))
            }
            kIdx.addDocument(Document.of(StringField("id", "missing")))
            val kReader = kIdx.asReader()
            val kStored = kReader.storedFields()
            val kSearcher = IndexSearcher(kReader)

            DirectoryReader.open(dir).use { r ->
                val lSearcher = LuceneIndexSearcher(r)
                val boxes = listOf(
                    floatArrayOf(4f, 6f, 4f, 6f),
                    floatArrayOf(-1f, 11f, -1f, 11f),
                    floatArrayOf(1f, 3f, 2f, 4f),
                )
                val rels = listOf(
                    LuceneShapeField.QueryRelation.INTERSECTS to ShapeRelation.Intersects,
                    LuceneShapeField.QueryRelation.WITHIN to ShapeRelation.Within,
                    LuceneShapeField.QueryRelation.DISJOINT to ShapeRelation.Disjoint,
                )
                for (box in boxes) {
                    for ((lRel, kRel) in rels) {
                        val lq = LuceneXYShape.newSlowDocValuesBoxQuery("xy", lRel, box[0], box[1], box[2], box[3])
                        val kq = XYShapeDocValuesQuery("xy", kRel, XYShapeGeometry.Rectangle(box[0], box[1], box[2], box[3]))
                        val lIds = lSearcher.search(lq, 20).scoreDocs.map { lSearcher.storedFields().document(it.doc).get("id") }
                        val kIds = kSearcher.search(kq, 20).scoreDocs.map { kStored.document(it.docId).get("id") }
                        assertEquals(lIds, kIds, "XY box=${box.toList()} rel=$kRel")
                    }
                }
            }
        }
    }
}
