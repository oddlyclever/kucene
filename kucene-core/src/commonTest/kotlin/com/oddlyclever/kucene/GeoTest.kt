package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

/** Geo queries and distances on every target; the constants are Lucene 10.6's values on the JVM. */
class GeoTest {
    @Test
    fun haversineIsBitIdenticalToLuceneOnEveryPlatform() {
        val key = SloppyMath.haversinSortKey(40.7128, -74.0060, 34.0522, -118.2437)
        assertEquals(0x3fc7a83dcf9bd020L, key.toRawBits())
        assertEquals(3935751.673226063, SloppyMath.haversinMeters(key))
        assertEquals(0x3fc7c0d60540bc61L, SloppyMath.distanceQuerySortKey(3_944_000.0).toRawBits())
    }

    @Test
    fun boxDistanceAndPolygonQueriesOnTheInMemoryIndex() {
        val index = InMemoryIndex()
        val places = listOf("nyc" to (40.7128 to -74.0060), "la" to (34.0522 to -118.2437), "fiji" to (-17.7 to 179.9), "samoa" to (-13.8 to -179.9))
        for ((name, p) in places) index.addDocument(Document(listOf(StoredField("name", name), LatLonPointField("loc", p.first, p.second), LatLonDocValuesField("loc", p.first, p.second))))
        fun names(q: Query) = index.search(q, 10).scoreDocs.map { index.document(it.docId).fields.first().value }.toSet()
        assertEquals(setOf("fiji", "samoa"), names(LatLonQuery("loc", GeoShape.Box(-20.0, -10.0, 179.0, -179.0))), "dateline box")
        assertEquals(setOf("nyc"), names(LatLonQuery("loc", GeoShape.Distance(40.0, -74.0, 100_000.0))))
        assertEquals(setOf("nyc", "la"), names(LatLonQuery("loc", GeoShape.Distance(40.7128, -74.0060, 3_944_000.0))))
        val usa = Polygon(doubleArrayOf(25.0, 25.0, 49.0, 49.0, 25.0), doubleArrayOf(-125.0, -66.0, -66.0, -125.0, -125.0))
        val hole = Polygon(doubleArrayOf(39.0, 39.0, 42.0, 42.0, 39.0), doubleArrayOf(-76.0, -72.0, -72.0, -76.0, -76.0))
        assertEquals(setOf("nyc", "la"), names(LatLonQuery("loc", GeoShape.Polygons(listOf(usa)))))
        assertEquals(setOf("la"), names(LatLonQuery("loc", GeoShape.Polygons(listOf(Polygon(usa.lats, usa.lons, listOf(hole)))))))
        val sorted = index.search(MatchAllDocsQuery, 4, Sort(listOf(SortField.LatLonDistance("loc", 35.0, -115.0)))).scoreDocs.map { index.document(it.docId).fields.first().value }
        assertEquals(listOf("la", "nyc", "samoa", "fiji"), sorted)
    }
}
