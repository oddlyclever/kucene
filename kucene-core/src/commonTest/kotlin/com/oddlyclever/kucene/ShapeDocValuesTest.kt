package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ShapeDocValuesTest {

    @Test
    fun latLonShapeDocValuesRoundTripMetadataAndRelations() {
        val pointDv = LatLonShapeDocValues.fromPoint(45.5, -73.6)
        assertEquals(ShapeDocValues.VERSION, pointDv.version)
        assertEquals(1, pointDv.numberOfTerms())
        assertEquals(ShapeComponentType.POINT, pointDv.highestDimension)
        val pointDecoded = LatLonShapeDocValues(pointDv.binaryValue())
        assertEquals(pointDv, pointDecoded)
        assertEquals(pointDv.centroid, pointDecoded.centroid)
        assertEquals(pointDv.boundingBox, pointDecoded.boundingBox)
        assertEquals(
            ShapeDocValuesRelation.CELL_INSIDE_QUERY,
            pointDv.relate(LatLonShapeGeometry.Box(40.0, 50.0, -80.0, -70.0)),
        )
        assertEquals(
            ShapeDocValuesRelation.CELL_OUTSIDE_QUERY,
            pointDv.relate(LatLonShapeGeometry.Box(0.0, 10.0, 0.0, 10.0)),
        )

        val lineDv = LatLonShapeDocValues.fromLine(
            doubleArrayOf(10.0, 12.0, 14.0),
            doubleArrayOf(20.0, 22.0, 25.0),
        )
        assertEquals(2, lineDv.numberOfTerms())
        assertEquals(ShapeComponentType.LINE, lineDv.highestDimension)
        val lineDecoded = LatLonShapeDocValues.fromBinaryValue(lineDv.binaryValue())
        assertContentEquals(lineDv.binaryValue(), lineDecoded.binaryValue())
        assertEquals(lineDv.boundingBox, lineDecoded.boundingBox)
        assertEquals(
            ShapeDocValuesRelation.CELL_CROSSES_QUERY,
            lineDv.relate(LatLonShapeGeometry.Box(11.0, 13.0, 21.0, 26.0)),
        )

        val outerPoly = Polygon(
            lats = doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0),
            lons = doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0),
            holes = listOf(
                Polygon(
                    lats = doubleArrayOf(3.0, 3.0, 7.0, 7.0, 3.0),
                    lons = doubleArrayOf(3.0, 7.0, 7.0, 3.0, 3.0),
                ),
            ),
        )
        val polyDv = LatLonShapeDocValues.fromPolygon(outerPoly)
        assertTrue(polyDv.numberOfTerms() >= 4)
        assertEquals(ShapeComponentType.TRIANGLE, polyDv.highestDimension)
        assertEquals(
            ShapeDocValuesRelation.CELL_INSIDE_QUERY,
            polyDv.relate(LatLonShapeGeometry.Box(-1.0, 11.0, -1.0, 11.0)),
        )
        assertEquals(
            ShapeDocValuesRelation.CELL_CROSSES_QUERY,
            polyDv.relate(LatLonShapeGeometry.PolygonShape(outerPoly)),
        )
        assertEquals(
            ShapeDocValuesRelation.CELL_OUTSIDE_QUERY,
            polyDv.relate(LatLonShapeGeometry.Box(20.0, 30.0, 20.0, 30.0)),
        )

        val encodedPolyField = LatLonShapeDocValuesField.fromEncodedTriangles(
            "shape",
            LatLonShapeEncoding.polygon(
                Polygon(
                    lats = doubleArrayOf(1.0, 1.0, 4.0, 4.0, 1.0),
                    lons = doubleArrayOf(1.0, 4.0, 4.0, 1.0, 1.0),
                ),
            ),
        )
        assertEquals(2, encodedPolyField.numberOfTerms())
        assertEquals(ShapeComponentType.TRIANGLE, encodedPolyField.highestDimensionType)
    }

    @Test
    fun xyShapeDocValuesRoundTripAndQueries() {
        val poly = XYPolygon(
            x = floatArrayOf(0f, 10f, 10f, 6f, 6f, 0f, 0f),
            y = floatArrayOf(0f, 0f, 4f, 4f, 10f, 10f, 0f),
        )
        val polyDv = XYShapeDocValues.fromPolygon(poly)
        assertEquals(ShapeComponentType.TRIANGLE, polyDv.highestDimension)
        val roundTripped = XYShapeDocValues.fromBinaryValue(polyDv.binaryValue())
        assertEquals(polyDv.centroid, roundTripped.centroid)
        assertEquals(polyDv.boundingBox, roundTripped.boundingBox)
        assertEquals(polyDv.numberOfTerms(), roundTripped.numberOfTerms())

        val idx = InMemoryIndex()
        idx.addDocument(
            Document.of(
                StringField("id", "pt"),
                XYShapeDocValuesField.point("shape", 2f, 3f),
            ),
        )
        idx.addDocument(
            Document.of(
                StringField("id", "line"),
                XYShapeDocValuesField.line("shape", floatArrayOf(10f, 15f, 20f), floatArrayOf(10f, 12f, 14f)),
            ),
        )
        idx.addDocument(
            Document.of(
                StringField("id", "poly"),
                XYShapeDocValuesField.polygon("shape", poly),
            ),
        )
        idx.addDocument(
            Document.of(
                StringField("id", "missing"),
            ),
        )

        val storedFields = idx.asReader().storedFields()
        val searcher = IndexSearcher(idx.asReader())

        fun idsFor(q: Query): List<String> =
            searcher.search(q, 10).scoreDocs.map { storedFields.document(it.docId).get("id")!! }

        assertEquals(
            listOf("pt", "poly"),
            idsFor(XYShapeDocValuesQuery("shape", ShapeRelation.Intersects, XYShapeGeometry.Rectangle(0f, 5f, 0f, 5f))),
        )
        assertEquals(
            listOf("pt"),
            idsFor(XYShapeDocValuesQuery("shape", ShapeRelation.Within, XYShapeGeometry.Rectangle(0f, 5f, 0f, 5f))),
        )
        // Documents missing the binary doc values field must not match even for Disjoint.
        assertEquals(
            listOf("line"),
            idsFor(XYShapeDocValuesQuery("shape", ShapeRelation.Disjoint, XYShapeGeometry.Rectangle(0f, 5f, 0f, 5f))),
        )
        // Hole/concave notch check: (8, 8) is inside bbox [0..10]x[0..10] but outside the L-shape.
        assertEquals(
            emptyList(),
            idsFor(XYShapeDocValuesQuery("shape", ShapeRelation.Intersects, XYShapeGeometry.Point(8f, 8f))),
        )
        assertEquals(
            listOf("pt", "poly"),
            idsFor(XYShapeDocValuesQuery("shape", ShapeRelation.Intersects, XYShapeGeometry.Point(2f, 3f))),
        )
        assertEquals(
            listOf("poly"),
            idsFor(XYShapeDocValuesQuery("shape", ShapeRelation.Intersects, XYShapeGeometry.Point(5f, 8f))),
        )

        assertFailsWith<IllegalArgumentException> {
            XYShapeDocValuesQuery("shape", ShapeRelation.Contains, XYShapeGeometry.Rectangle(0f, 5f, 0f, 5f))
        }
        assertFailsWith<IllegalArgumentException> {
            LatLonShapeDocValuesQuery("geo", ShapeRelation.Contains, LatLonShapeGeometry.Box(0.0, 1.0, 0.0, 1.0))
        }
    }

    @Test
    fun latLonShapeDocValuesSearchDatelineVisitorAndExplain() {
        val idx = InMemoryIndex()
        idx.addDocument(
            Document.of(
                StringField("id", "dateline-east"),
                LatLonShapeDocValuesField.point("geo", 10.0, -175.0),
            ),
        )
        idx.addDocument(
            Document.of(
                StringField("id", "dateline-west"),
                LatLonShapeDocValuesField.point("geo", 12.0, 176.0),
            ),
        )
        idx.addDocument(
            Document.of(
                StringField("id", "prime"),
                LatLonShapeDocValuesField.line(
                    "geo",
                    doubleArrayOf(51.4, 51.6),
                    doubleArrayOf(-0.2, 0.1),
                ),
            ),
        )
        idx.addDocument(Document.of(StringField("id", "no-geo")))

        val storedFields = idx.asReader().storedFields()
        val searcher = IndexSearcher(idx.asReader())
        val datelineBox = LatLonShapeDocValuesQuery(
            "geo",
            ShapeRelation.Intersects,
            LatLonShapeGeometry.Box(5.0, 15.0, 170.0, -170.0),
        )
        val matched = searcher.search(datelineBox, 10)
        assertEquals(
            listOf("dateline-east", "dateline-west"),
            matched.scoreDocs.map { storedFields.document(it.docId).get("id")!! },
        )

        val visitedFields = HashSet<String>()
        datelineBox.visit(object : QueryVisitor() {
            override fun visitLeaf(query: Query) {}
            override fun acceptField(field: String): Boolean {
                visitedFields.add(field)
                return true
            }
        })
        assertEquals(setOf("geo"), visitedFields)

        val expMatch = searcher.explain(datelineBox, matched.scoreDocs[0].docId)
        assertTrue(expMatch.isMatch)
        val expNoMatch = searcher.explain(datelineBox, 2)
        assertFalse(expNoMatch.isMatch)
    }
}
