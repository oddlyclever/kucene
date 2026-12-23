package com.oddlyclever.kucene

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Polygon accessors, winding order and `Rectangle.axisLat` match Lucene 10.6 (issue #8). */
class LuceneGeoAccessorsParityTest {
    @Test
    fun polygonAccessorsAndWindingOrderMatchLucene() {
        val ccwLats = doubleArrayOf(0.0, 0.0, 10.0, 10.0, 0.0)
        val ccwLons = doubleArrayOf(0.0, 10.0, 10.0, 0.0, 0.0)
        for ((lats, lons) in listOf(ccwLats to ccwLons, ccwLats.reversedArray() to ccwLons.reversedArray())) {
            val hole = Polygon(doubleArrayOf(2.0, 2.0, 3.0, 2.0), doubleArrayOf(2.0, 3.0, 3.0, 2.0))
            val k = Polygon(lats, lons, listOf(hole))
            val l = org.apache.lucene.geo.Polygon(lats, lons, org.apache.lucene.geo.Polygon(hole.lats, hole.lons))
            assertEquals(l.numPoints(), k.numPoints())
            assertEquals(l.numHoles(), k.numHoles())
            assertContentEquals(l.polyLats, k.getPolyLats())
            assertContentEquals(l.polyLons, k.getPolyLons())
            assertEquals(l.getPolyLat(2), k.getPolyLat(2))
            assertEquals(l.getPolyLon(1), k.getPolyLon(1))
            assertEquals(l.windingOrder.name, k.getWindingOrder().name)

            val fx = FloatArray(lons.size) { lons[it].toFloat() }
            val fy = FloatArray(lats.size) { lats[it].toFloat() }
            val kxy = XYPolygon(fx, fy)
            val lxy = org.apache.lucene.geo.XYPolygon(fx, fy)
            assertEquals(lxy.numPoints(), kxy.numPoints())
            assertContentEquals(lxy.polyX, kxy.getPolyX())
            assertContentEquals(lxy.polyY, kxy.getPolyY())
            assertEquals(lxy.windingOrder.name, kxy.getWindingOrder().name)
        }
    }

    @Test
    fun lineVerticesMatchLucene() {
        val lats = doubleArrayOf(1.0, 2.0, 3.5)
        val lons = doubleArrayOf(-4.0, 5.0, 6.25)
        val l = org.apache.lucene.geo.Line(lats, lons)
        val k = GeoLine(lats, lons)
        assertContentEquals(l.lats, k.getLats())
        assertContentEquals(l.lons, k.getLons())
    }

    @Test
    fun axisLatMatchesLucene() {
        val random = Random(8)
        repeat(500) {
            val lat = random.nextDouble(-90.0, 90.0)
            val radius = random.nextDouble(0.0, 5_000_000.0)
            assertEquals(org.apache.lucene.geo.Rectangle.axisLat(lat, radius), GeoRectangle.axisLat(lat, radius), "lat=$lat r=$radius")
        }
    }

    @Test
    fun circleXYPolygonGeoJsonAndTriangleAccessorsMatchLucene() {
        val kCircle = Circle(48.8584, 2.2945, 1000.0)
        val lCircle = org.apache.lucene.geo.Circle(48.8584, 2.2945, 1000.0)
        assertEquals(lCircle.lat, kCircle.getLat())
        assertEquals(lCircle.lon, kCircle.getLon())
        assertEquals(lCircle.radius, kCircle.getRadius())
        assertEquals(lCircle.toString(), kCircle.toString())

        val fx = floatArrayOf(0f, 1.5f, 3.25f)
        val fy = floatArrayOf(0f, 2.5f, 0f)
        assertEquals(org.apache.lucene.geo.XYPolygon.verticesToGeoJSON(fx, fy), XYPolygon.verticesToGeoJSON(fx, fy))

        val poly = Polygon(doubleArrayOf(0.0, 0.0, 2.0, 2.0, 0.0), doubleArrayOf(0.0, 2.0, 2.0, 0.0, 0.0))
        val kTris = Tessellator.tessellate(poly)
        val lTris = org.apache.lucene.geo.Tessellator.tessellate(
            org.apache.lucene.geo.Polygon(poly.lats, poly.lons),
            false,
        )
        assertEquals(lTris.size, kTris.size)
        for (i in kTris.indices) {
            for (v in 0..2) {
                assertEquals(lTris[i].getEncodedX(v), kTris[i].getEncodedX(v))
                assertEquals(lTris[i].getEncodedY(v), kTris[i].getEncodedY(v))
                assertEquals(lTris[i].isEdgefromPolygon(v), kTris[i].isEdgefromPolygon(v))
            }
        }
    }
}
