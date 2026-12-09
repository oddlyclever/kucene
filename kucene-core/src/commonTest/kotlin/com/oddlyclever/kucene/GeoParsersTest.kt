package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeoParsersTest {
    @Test
    fun parseWktAllShapeTypes() {
        val pt = assertIs<DoubleArray>(SimpleWKTShapeParser.parse("POINT(101.0 10.0)"))
        assertContentEquals(doubleArrayOf(101.0, 10.0), pt)
        assertNull(SimpleWKTShapeParser.parse("POINT EMPTY"))

        val pt3d = assertIs<DoubleArray>(SimpleWKTShapeParser.parse("POINT(12.5 -4.5 999.0)"))
        assertContentEquals(doubleArrayOf(12.5, -4.5), pt3d)

        val mp = assertIs<Array<DoubleArray>>(
            SimpleWKTShapeParser.parse("MULTIPOINT(101.0 10.0, 180.0 90.0, -180.0 -90.0)"),
        )
        assertEquals(3, mp.size)
        assertContentEquals(doubleArrayOf(180.0, 90.0), mp[1])
        assertNull(SimpleWKTShapeParser.parse("MULTIPOINT EMPTY"))

        val line = assertIs<GeoLine>(
            SimpleWKTShapeParser.parse("LINESTRING(101.0 10.0, 180.0 90.0, -180.0 -90.0)"),
        )
        assertEquals(3, line.numPoints())
        assertEquals(-90.0, line.minLat)
        assertEquals(90.0, line.maxLat)
        val lineGeoJson = line.toGeoJSON()
        assertTrue(lineGeoJson.startsWith("[[[101.0, 10.0]") || lineGeoJson.startsWith("[[[101, 10]"))
        assertNull(SimpleWKTShapeParser.parse("LINESTRING EMPTY"))

        val mline = assertIs<Array<GeoLine>>(
            SimpleWKTShapeParser.parse(
                "MULTILINESTRING((100.0 0.0, 101.0 0.0), (10.0 2.0, 11.0 3.0))",
            ),
        )
        assertEquals(2, mline.size)
        assertNull(SimpleWKTShapeParser.parse("MULTILINESTRING EMPTY"))

        val polyWithHole = assertIs<Polygon>(
            SimpleWKTShapeParser.parse(
                "# lead comment\nPOLYGON((100.0 0.0, 101.0 0.0, 101.0 1.0, 100.0 1.0, 100.0 0.0), " +
                    "(100.5 0.5, 100.5 0.75, 100.75 0.75, 100.75 0.5, 100.5 0.5))\n",
            ),
        )
        assertEquals(1, polyWithHole.holes.size)
        assertNull(SimpleWKTShapeParser.parse("POLYGON EMPTY"))

        val mpoly = assertIs<Array<Polygon>>(
            SimpleWKTShapeParser.parse(
                "MULTIPOLYGON(((100.0 0.0, 101.0 0.0, 101.0 1.0, 100.0 1.0, 100.0 0.0))," +
                    "((10.0 2.0, 11.0 2.0, 11.0 3.0, 10.0 3.0, 10.0 2.0)))",
            ),
        )
        assertEquals(2, mpoly.size)
        assertNull(SimpleWKTShapeParser.parse("MULTIPOLYGON EMPTY"))

        val bbox = assertIs<GeoRectangle>(
            SimpleWKTShapeParser.parse("BBOX(-10.0, 20.0, 45.0, -5.0)"),
        )
        assertEquals(GeoRectangle(-5.0, 45.0, -10.0, 20.0), bbox)
        assertNull(SimpleWKTShapeParser.parse("ENVELOPE EMPTY"))

        val gc = assertIs<Array<Any?>>(
            SimpleWKTShapeParser.parse(
                "GEOMETRYCOLLECTION(" +
                    "POINT(1.0 2.0)," +
                    "LINESTRING(0.0 0.0, 1.0 1.0)," +
                    "ENVELOPE(-5.0, 5.0, 10.0, -10.0)" +
                    ")",
            ),
        )
        assertEquals(3, gc.size)
        assertIs<DoubleArray>(gc[0])
        assertIs<GeoLine>(gc[1])
        assertIs<GeoRectangle>(gc[2])
        assertNull(SimpleWKTShapeParser.parse("GEOMETRYCOLLECTION EMPTY"))

        assertFailsWith<GeoParseException> {
            SimpleWKTShapeParser.parseExpectedType("POINT(1.0 2.0)", SimpleWKTShapeParser.ShapeType.POLYGON)
        }
        assertFailsWith<GeoParseException> {
            SimpleWKTShapeParser.parse("POINT(1.0 2.0) EXTRA")
        }
        assertFailsWith<IllegalArgumentException> {
            SimpleWKTShapeParser.parse("NOTASHAPE(1 2)")
        }
    }

    @Test
    fun parseGeoJsonAndRectangles() {
        val polyGeoJson = """
            {
              "type": "Feature",
              "geometry": {
                "type": "Polygon",
                "coordinates": [
                  [[100.0, 0.0], [101.0, 0.0], [101.0, 1.0], [100.0, 1.0], [100.0, 0.0]],
                  [[100.2, 0.2], [100.8, 0.2], [100.8, 0.8], [100.2, 0.8], [100.2, 0.2]]
                ]
              },
              "properties": { "name": "test\u0021", "active": true, "extra": null }
            }
        """.trimIndent()
        val parsed = Polygon.fromGeoJSON(polyGeoJson)
        assertEquals(1, parsed.size)
        assertEquals(1, parsed[0].holes.size)
        assertTrue(parsed[0].contains(0.1, 100.1))
        assertFalse(parsed[0].contains(0.5, 100.5))

        val exported = parsed[0].toGeoJSON()
        val reParsed = Polygon.fromGeoJSON("""{"type":"Polygon","coordinates":$exported}""")
        assertEquals(parsed[0], reParsed[0])

        val multiGeoJson = """
            {
              "type": "FeatureCollection",
              "crs": { "type": "name", "properties": { "name": "urn:ogc:def:crs:OGC:1.3:CRS84" } },
              "features": [
                {
                  "type": "Feature",
                  "geometry": {
                    "type": "MultiPolygon",
                    "coordinates": [
                      [[[10.0, 2.0], [11.0, 2.0], [11.0, 3.0], [10.0, 3.0], [10.0, 2.0]]],
                      [[[20.0, 4.0], [21.0, 4.0], [21.0, 5.0], [20.0, 5.0], [20.0, 4.0]]]
                    ]
                  }
                }
              ]
            }
        """.trimIndent()
        val multi = Polygon.fromGeoJSON(multiGeoJson)
        assertEquals(2, multi.size)
        val env = GeoRectangle.fromPolygon(multi)
        assertEquals(GeoRectangle(2.0, 5.0, 10.0, 21.0), env)

        val datelineRect = GeoRectangle(10.0, 20.0, 170.0, -170.0)
        assertTrue(datelineRect.crossesDateline())
        assertTrue(datelineRect.toString().contains("crosses dateline"))
        assertTrue(GeoRectangle.containsPoint(15.0, 5.0, 10.0, 20.0, 0.0, 10.0))

        val distBox = GeoRectangle.fromPointDistance(51.5, -0.1, 10_000.0)
        assertTrue(distBox.minLat < 51.5 && distBox.maxLat > 51.5)
        assertTrue(distBox.minLon < -0.1 && distBox.maxLon > -0.1)

        assertFailsWith<GeoParseException> {
            Polygon.fromGeoJSON("""{"type":"Point","coordinates":[0.0,0.0]}""")
        }
        assertFailsWith<GeoParseException> {
            Polygon.fromGeoJSON("""{"crs":{"type":"link","properties":{"href":"http://example.com"}}}""")
        }
        assertFailsWith<GeoParseException> {
            Polygon.fromGeoJSON("""{"type":"Polygon","coordinates":[]} extra""")
        }
    }
}
