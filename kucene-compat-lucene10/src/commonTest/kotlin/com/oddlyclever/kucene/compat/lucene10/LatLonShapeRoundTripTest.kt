package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LatLonShapeEncoding
import com.oddlyclever.kucene.LatLonShapeGeometry
import com.oddlyclever.kucene.LatLonShapeQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.ShapeRelation
import com.oddlyclever.kucene.Tessellator
import com.oddlyclever.kucene.XYPolygon
import com.oddlyclever.kucene.XYShapeEncoding
import com.oddlyclever.kucene.XYShapeGeometry
import com.oddlyclever.kucene.XYShapeQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** Shapes tessellated, indexed and queried by kucene alone, on every target. */
class LatLonShapeRoundTripTest {
    private val square = Polygon(doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0), doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0))

    @Test
    fun tessellatesIndexesAndQueriesShapes() {
        assertEquals(2, Tessellator.tessellate(square).size)
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir).use { w ->
            val shapes = listOf(
                LatLonShapeEncoding.polygon(square),
                LatLonShapeEncoding.point(20.0, 20.0),
                LatLonShapeEncoding.line(doubleArrayOf(-5.0, -1.0), doubleArrayOf(-5.0, -1.0)),
            )
            for (s in shapes) w.addDocument(Lucene10Document(s.map { IndexableField.Point.latLonShapeTriangle("s", it) }))
            w.commit()
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val s = IndexSearcher(reader)
            fun docs(relation: ShapeRelation, g: LatLonShapeGeometry) = s.search(LatLonShapeQuery("s", relation, g), 10).scoreDocs.map { it.docId }.toSet()
            assertEquals(setOf(0), docs(ShapeRelation.Intersects, LatLonShapeGeometry.Point(5.0, 5.0)))
            assertEquals(setOf(0, 2), docs(ShapeRelation.Intersects, LatLonShapeGeometry.Box(-2.0, 2.0, -2.0, 2.0)))
            assertEquals(setOf(1), docs(ShapeRelation.Within, LatLonShapeGeometry.Box(15.0, 25.0, 15.0, 25.0)))
            assertEquals(setOf(0), docs(ShapeRelation.Contains, LatLonShapeGeometry.Box(2.0, 3.0, 2.0, 3.0)))
            assertEquals(setOf(1, 2), docs(ShapeRelation.Disjoint, LatLonShapeGeometry.Box(4.0, 6.0, 4.0, 6.0)))
        }
    }

    @Test
    fun tessellatesIndexesAndQueriesCartesianShapes() {
        val square = XYPolygon(floatArrayOf(0f, 10f, 10f, 0f, 0f), floatArrayOf(0f, 0f, 10f, 10f, 0f))
        assertEquals(2, Tessellator.tessellate(square).size)
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir).use { w ->
            for (s in listOf(XYShapeEncoding.polygon(square), XYShapeEncoding.point(20f, 20f), XYShapeEncoding.line(floatArrayOf(-5f, -1f), floatArrayOf(-5f, -1f)))) {
                w.addDocument(Lucene10Document(s.map { IndexableField.Point.latLonShapeTriangle("s", it) }))
            }
            w.commit()
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val s = IndexSearcher(reader)
            fun docs(relation: ShapeRelation, g: XYShapeGeometry) = s.search(XYShapeQuery("s", relation, g), 10).scoreDocs.map { it.docId }.toSet()
            assertEquals(setOf(0), docs(ShapeRelation.Intersects, XYShapeGeometry.Point(5f, 5f)))
            assertEquals(setOf(0, 2), docs(ShapeRelation.Intersects, XYShapeGeometry.Rectangle(-2f, 2f, -2f, 2f)))
            assertEquals(setOf(1), docs(ShapeRelation.Within, XYShapeGeometry.Rectangle(15f, 25f, 15f, 25f)))
            assertEquals(setOf(0), docs(ShapeRelation.Contains, XYShapeGeometry.Rectangle(2f, 3f, 2f, 3f)))
        }
    }
}
