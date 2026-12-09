package com.oddlyclever.kucene

import org.apache.lucene.geo.Line as LuceneLine
import org.apache.lucene.geo.Polygon as LucenePolygon
import org.apache.lucene.geo.Rectangle as LuceneRectangle
import org.apache.lucene.geo.SimpleWKTShapeParser as LuceneSimpleWKTShapeParser
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneGeoParsersParityTest {

    private fun assertPolygonParity(l: LucenePolygon, k: Polygon, label: String) {
        assertContentEquals(l.getPolyLats(), k.lats, "$label lats")
        assertContentEquals(l.getPolyLons(), k.lons, "$label lons")
        assertEquals(l.toGeoJSON(), k.toGeoJSON(), "$label toGeoJSON")
        val lHoles = l.getHoles()
        assertEquals(lHoles.size, k.holes.size, "$label holes count")
        for (i in lHoles.indices) {
            assertPolygonParity(lHoles[i], k.holes[i], "$label.hole[$i]")
        }
    }

    @Test
    fun wktParserParityWithLucene() {
        val point = "POINT(101.0 10.0)"
        assertContentEquals(
            LuceneSimpleWKTShapeParser.parse(point) as DoubleArray,
            SimpleWKTShapeParser.parse(point) as DoubleArray,
        )

        val mp = "MULTIPOINT(101.0 10.0, 180.0 90.0, -180.0 -90.0)"
        @Suppress("UNCHECKED_CAST")
        val lMp = LuceneSimpleWKTShapeParser.parse(mp) as Array<DoubleArray>
        @Suppress("UNCHECKED_CAST")
        val kMp = SimpleWKTShapeParser.parse(mp) as Array<DoubleArray>
        assertEquals(lMp.size, kMp.size)
        for (i in lMp.indices) assertContentEquals(lMp[i], kMp[i])

        val lineWkt = "LINESTRING(101.0 10.0, 180.0 90.0, -180.0 -90.0)"
        val lLine = LuceneSimpleWKTShapeParser.parse(lineWkt) as LuceneLine
        val kLine = SimpleWKTShapeParser.parse(lineWkt) as GeoLine
        assertContentEquals(lLine.getLats(), kLine.getLats())
        assertContentEquals(lLine.getLons(), kLine.getLons())
        assertEquals(lLine.toGeoJSON(), kLine.toGeoJSON())
        assertEquals(lLine.toString(), kLine.toString())

        val polyHoleWkt =
            "POLYGON((100.0 0.0, 101.0 0.0, 101.0 1.0, 100.0 1.0, 100.0 0.0), " +
                "(100.5 0.5, 100.5 0.75, 100.75 0.75, 100.75 0.5, 100.5 0.5))"
        assertPolygonParity(
            LuceneSimpleWKTShapeParser.parse(polyHoleWkt) as LucenePolygon,
            SimpleWKTShapeParser.parse(polyHoleWkt) as Polygon,
            "polyHole",
        )

        val multiPolyWkt =
            "MULTIPOLYGON(((100.0 0.0, 101.0 0.0, 101.0 1.0, 100.0 1.0, 100.0 0.0))," +
                "((10.0 2.0, 11.0 2.0, 11.0 3.0, 10.0 3.0, 10.0 2.0)))"
        @Suppress("UNCHECKED_CAST")
        val lMulti = LuceneSimpleWKTShapeParser.parse(multiPolyWkt) as Array<LucenePolygon>
        @Suppress("UNCHECKED_CAST")
        val kMulti = SimpleWKTShapeParser.parse(multiPolyWkt) as Array<Polygon>
        assertEquals(lMulti.size, kMulti.size)
        for (i in lMulti.indices) assertPolygonParity(lMulti[i], kMulti[i], "multiPoly[$i]")

        val envWkt = "ENVELOPE(-180.0, 180.0, 90.0, -90.0)"
        val lRect = LuceneSimpleWKTShapeParser.parse(envWkt) as LuceneRectangle
        val kRect = SimpleWKTShapeParser.parse(envWkt) as GeoRectangle
        assertEquals(lRect.toString(), kRect.toString())

        val gcWkt = "GEOMETRYCOLLECTION($polyHoleWkt, $point, $lineWkt, $envWkt)"
        @Suppress("UNCHECKED_CAST")
        val lGc = LuceneSimpleWKTShapeParser.parse(gcWkt) as Array<Any?>
        @Suppress("UNCHECKED_CAST")
        val kGc = SimpleWKTShapeParser.parse(gcWkt) as Array<Any?>
        assertEquals(lGc.size, kGc.size)
        assertPolygonParity(lGc[0] as LucenePolygon, kGc[0] as Polygon, "gc[0]")
        assertContentEquals(lGc[1] as DoubleArray, kGc[1] as DoubleArray)
        assertContentEquals((lGc[2] as LuceneLine).getLats(), (kGc[2] as GeoLine).getLats())
        assertEquals((lGc[3] as LuceneRectangle).toString(), (kGc[3] as GeoRectangle).toString())
    }

    @Test
    fun geoJsonAndRectangleParityWithLucene() {
        val docs = listOf(
            """{"type":"Polygon","coordinates":[[[100.0,0.0],[101.0,0.0],[101.0,1.0],[100.0,1.0],[100.0,0.0]]]}""",
            """{"type":"Feature","properties":{"id":1},"geometry":{"type":"Polygon","coordinates":[[[100.0,0.0],[101.0,0.0],[101.0,1.0],[100.0,1.0],[100.0,0.0]],[[100.2,0.2],[100.8,0.2],[100.8,0.8],[100.2,0.8],[100.2,0.2]]]}}""",
            """{"type":"MultiPolygon","coordinates":[[[[10.0,2.0],[11.0,2.0],[11.0,3.0],[10.0,3.0],[10.0,2.0]]],[[[20.0,4.0],[21.0,4.0],[21.0,5.0],[20.0,5.0],[20.0,4.0]]]]}""",
        )
        for ((idx, doc) in docs.withIndex()) {
            val lPolys = LucenePolygon.fromGeoJSON(doc)
            val kPolys = Polygon.fromGeoJSON(doc)
            assertEquals(lPolys.size, kPolys.size)
            for (i in lPolys.indices) {
                assertPolygonParity(lPolys[i], kPolys[i], "doc[$idx][$i]")
            }
            assertEquals(
                LuceneRectangle.fromPolygon(lPolys).toString(),
                GeoRectangle.fromPolygon(kPolys).toString(),
            )
        }

        val probes = listOf(
            Triple(0.0, 0.0, 50_000.0),
            Triple(51.5074, -0.1278, 12_500.0),
            Triple(20.0, 179.9, 100_000.0),
            Triple(89.5, 10.0, 200_000.0),
            Triple(-89.5, -175.0, 200_000.0),
        )
        for ((lat, lon, r) in probes) {
            val lr = LuceneRectangle.fromPointDistance(lat, lon, r)
            val kr = GeoRectangle.fromPointDistance(lat, lon, r)
            assertEquals(lr.minLat.toBits(), kr.minLat.toBits())
            assertEquals(lr.maxLat.toBits(), kr.maxLat.toBits())
            assertEquals(lr.minLon.toBits(), kr.minLon.toBits())
            assertEquals(lr.maxLon.toBits(), kr.maxLon.toBits())
        }
    }
}
