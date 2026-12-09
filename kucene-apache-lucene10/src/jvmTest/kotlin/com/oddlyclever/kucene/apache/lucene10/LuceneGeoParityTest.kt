package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.GeoEncoding
import com.oddlyclever.kucene.GeoShape
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LatLonQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.SloppyMath
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.LatLonDocValuesField
import org.apache.lucene.document.LatLonPoint
import org.apache.lucene.document.StringField
import org.apache.lucene.geo.GeoEncodingUtils
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery
import org.apache.lucene.search.Sort
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.lucene.geo.Polygon as LucenePolygon

class LuceneGeoParityTest {
    private val random = Random(42)

    private fun lat() = random.nextDouble(-90.0, 90.0)
    private fun lon() = random.nextDouble(-180.0, 180.0)

    @Test
    fun encodingMatchesLucene() {
        repeat(20_000) {
            val la = lat()
            val lo = lon()
            assertEquals(GeoEncodingUtils.encodeLatitude(la), GeoEncoding.encodeLatitude(la))
            assertEquals(GeoEncodingUtils.encodeLongitude(lo), GeoEncoding.encodeLongitude(lo))
            assertEquals(GeoEncodingUtils.encodeLatitudeCeil(la), GeoEncoding.encodeLatitudeCeil(la))
            assertEquals(GeoEncodingUtils.encodeLongitudeCeil(lo), GeoEncoding.encodeLongitudeCeil(lo))
            val e = GeoEncodingUtils.encodeLatitude(la)
            assertEquals(GeoEncodingUtils.decodeLatitude(e), GeoEncoding.decodeLatitude(e))
        }
        for (edge in listOf(90.0, -90.0)) assertEquals(GeoEncodingUtils.encodeLatitude(edge), GeoEncoding.encodeLatitude(edge))
        for (edge in listOf(180.0, -180.0)) assertEquals(GeoEncodingUtils.encodeLongitude(edge), GeoEncoding.encodeLongitude(edge))
        repeat(5000) {
            val a = lat(); val b = lon(); val c = lat(); val d = lon()
            assertEquals(org.apache.lucene.util.SloppyMath.haversinSortKey(a, b, c, d), SloppyMath.haversinSortKey(a, b, c, d), "sort key")
        }
    }

    @Test
    fun boxDistanceAndPolygonQueriesAndDistanceSortMatchLucene() {
        val lucene = ByteBuffersDirectory()
        val points = List(4000) { i ->
            when (i % 10) {
                0 -> Pair(lat(), random.nextDouble(178.0, 180.0))   // near the dateline
                1 -> Pair(random.nextDouble(85.0, 90.0), lon())     // near the pole
                2 -> Pair(random.nextDouble(40.0, 41.0), random.nextDouble(-74.5, -73.5)) // dense city cluster
                else -> Pair(lat(), lon())
            }
        }
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(900)).use { w ->
            for ((i, p) in points.withIndex()) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(LatLonPoint("loc", p.first, p.second))
                add(LatLonDocValuesField("loc", p.first, p.second))
                if (i % 7 == 0) add(LatLonPoint("loc", -p.first, -p.second)) // multi-valued docs
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lreader ->
            val ls = LuceneSearcher(lreader)
            fun luceneIds(q: org.apache.lucene.search.Query) = ls.search(q, 100_000).scoreDocs.map { lreader.storedFields().document(it.doc).get("id") }.toSet()
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                fun kuceneIds(q: LatLonQuery) = ks.search(q, 100_000).scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }.toSet()
                var nonEmpty = 0
                repeat(150) { n ->
                    val (ours, theirs) = when (n % 3) {
                        0 -> {
                            val a = lat(); val b = lat(); val c = lon(); val d = lon()
                            val minLat = minOf(a, b); val maxLat = maxOf(a, b)
                            // keep c > d sometimes, so a third of the boxes cross the dateline
                            LatLonQuery("loc", GeoShape.Box(minLat, maxLat, c, d)) to LatLonPoint.newBoxQuery("loc", minLat, maxLat, c, d)
                        }
                        1 -> {
                            val la = if (n % 2 == 0) random.nextDouble(40.0, 41.0) else lat()
                            val lo = if (n % 2 == 0) random.nextDouble(-74.5, -73.5) else lon()
                            val r = listOf(50.0, 5_000.0, 120_000.0, 2_000_000.0, 15_000_000.0)[n % 5]
                            LatLonQuery("loc", GeoShape.Distance(la, lo, r)) to LatLonPoint.newDistanceQuery("loc", la, lo, r)
                        }
                        else -> {
                            val cLat = random.nextDouble(-60.0, 60.0); val cLon = random.nextDouble(-150.0, 150.0)
                            val k = 5 + random.nextInt(8)
                            val rad = random.nextDouble(2.0, 25.0)
                            val angles = List(k) { it * 2 * Math.PI / k + random.nextDouble(0.0, 0.3) }
                            val lats = (angles.map { cLat + rad * Math.sin(it) } + (cLat + rad * Math.sin(angles[0]))).map { it.coerceIn(-90.0, 90.0) }.toDoubleArray()
                            val lons = (angles.map { cLon + rad * Math.cos(it) } + (cLon + rad * Math.cos(angles[0]))).map { it.coerceIn(-180.0, 180.0) }.toDoubleArray()
                            val holeLats = doubleArrayOf(cLat - 1, cLat - 1, cLat + 1, cLat + 1, cLat - 1)
                            val holeLons = doubleArrayOf(cLon - 1, cLon + 1, cLon + 1, cLon - 1, cLon - 1)
                            val withHole = n % 2 == 0
                            val ourPoly = Polygon(lats, lons, if (withHole) listOf(Polygon(holeLats, holeLons)) else emptyList())
                            val theirPoly = if (withHole) LucenePolygon(lats, lons, LucenePolygon(holeLats, holeLons)) else LucenePolygon(lats, lons)
                            LatLonQuery("loc", GeoShape.Polygons(listOf(ourPoly))) to LatLonPoint.newPolygonQuery("loc", theirPoly)
                        }
                    }
                    val expected = luceneIds(theirs)
                    if (expected.isNotEmpty()) nonEmpty++
                    assertEquals(expected, kuceneIds(ours), "$ours")
                }
                kotlin.test.assertTrue(nonEmpty > 60, "queries exercised real hits ($nonEmpty)")

                repeat(10) {
                    val la = lat(); val lo = lon()
                    val expected = ls.search(MatchAllDocsQuery.INSTANCE, 50, Sort(LatLonDocValuesField.newDistanceSort("loc", la, lo)))
                        .scoreDocs.map { lreader.storedFields().document(it.doc).get("id") }
                    val got = ks.search(com.oddlyclever.kucene.MatchAllDocsQuery, 50, com.oddlyclever.kucene.Sort(listOf(SortField.LatLonDistance("loc", la, lo))))
                        .scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }
                    assertEquals(expected, got, "distance sort from $la,$lo")
                }
            }
        }
    }
}

