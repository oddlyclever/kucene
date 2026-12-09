package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LatLonShapeEncoding
import com.oddlyclever.kucene.LatLonShapeGeometry
import com.oddlyclever.kucene.LatLonShapeQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.ShapeRelation
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.LatLonShape
import org.apache.lucene.document.ShapeField
import org.apache.lucene.geo.Line
import org.apache.lucene.geo.Polygon as LPolygon
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneTessellatorParityTest {
    /** A star-shaped ring around a centre (counter- or clockwise), closed. */
    private fun ring(random: Random, lat: Double, lon: Double, radius: Double, points: Int, clockwise: Boolean): Pair<DoubleArray, DoubleArray> {
        val lats = DoubleArray(points + 1)
        val lons = DoubleArray(points + 1)
        for (i in 0 until points) {
            val a = 2 * PI * i / points * (if (clockwise) -1 else 1)
            val r = radius * random.nextDouble(0.55, 1.0)
            lats[i] = lat + r * sin(a)
            lons[i] = lon + r * cos(a)
        }
        lats[points] = lats[0]
        lons[points] = lons[0]
        return lats to lons
    }

    private fun bytesOf(fields: Array<out org.apache.lucene.document.Field>): List<List<Byte>> =
        fields.map { f -> f.binaryValue().let { b -> b.bytes.copyOfRange(b.offset, b.offset + b.length).toList() } }

    @Test
    fun triangulationMatchesLuceneByteForByte() {
        val random = Random(77)
        repeat(300) { n ->
            val points = if (n % 5 == 0) 90 + random.nextInt(60) else 4 + random.nextInt(25)
            val (lats, lons) = ring(random, random.nextDouble(-50.0, 50.0), random.nextDouble(-150.0, 150.0), random.nextDouble(1.0, 10.0), points, n % 2 == 0)
            val holes = if (n % 3 == 0) {
                val c = ring(random, lats.average(), lons.average(), 0.3, 5 + random.nextInt(6), n % 4 == 0)
                listOf(c)
            } else {
                emptyList()
            }
            val lucenePoly = LPolygon(lats, lons, *holes.map { LPolygon(it.first, it.second) }.toTypedArray())
            val expected = runCatching { bytesOf(LatLonShape.createIndexableFields("s", lucenePoly)) }
            val ours = runCatching { LatLonShapeEncoding.polygon(Polygon(lats, lons, holes.map { Polygon(it.first, it.second) })).map { it.toList() } }
            assertEquals(expected.isSuccess, ours.isSuccess, "polygon $n success: ${expected.exceptionOrNull()} / ${ours.exceptionOrNull()}")
            if (expected.isSuccess) assertEquals(expected.getOrThrow(), ours.getOrThrow(), "polygon $n ($points points, ${holes.size} holes)")
        }
        repeat(50) {
            val lat = random.nextDouble(-80.0, 80.0)
            val lon = random.nextDouble(-170.0, 170.0)
            assertEquals(bytesOf(LatLonShape.createIndexableFields("s", lat, lon)), LatLonShapeEncoding.point(lat, lon).map { it.toList() })
            val lineLats = DoubleArray(4) { lat + random.nextDouble(-5.0, 5.0) }
            val lineLons = DoubleArray(4) { lon + random.nextDouble(-5.0, 5.0) }
            assertEquals(bytesOf(LatLonShape.createIndexableFields("s", Line(lineLats, lineLons))), LatLonShapeEncoding.line(lineLats, lineLons).map { it.toList() })
        }
    }

    @Test
    fun shapesIndexedByKuceneAreQueriedIdenticallyByLucene() {
        val random = Random(7)
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 50)).use { w ->
            for (i in 0 until 200) {
                val lat = random.nextDouble(-20.0, 20.0)
                val lon = random.nextDouble(-20.0, 20.0)
                val packed = when (i % 3) {
                    0 -> LatLonShapeEncoding.point(lat, lon)
                    1 -> LatLonShapeEncoding.line(doubleArrayOf(lat, lat + 2, lat + 1), doubleArrayOf(lon, lon + 3, lon + 5))
                    else -> ring(random, lat, lon, random.nextDouble(0.5, 4.0), 6 + random.nextInt(8), false).let { (la, lo) -> LatLonShapeEncoding.polygon(Polygon(la, lo)) }
                }
                w.addDocument(Lucene10Document(packed.map { IndexableField.Point.latLonShapeTriangle("s", it) }))
            }
            w.commit()
        }
        val lucene = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            lucene.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        CheckIndex(lucene).use { assertTrue(it.checkIndex().clean, "Lucene accepts kucene's shape segments") }
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for (relation in ShapeRelation.entries) {
                    val lr2 = ShapeField.QueryRelation.valueOf(relation.name.uppercase())
                    val expected = ls.search(LatLonShape.newBoxQuery("s", lr2, -5.0, 8.0, -6.0, 9.0), 1000).scoreDocs.map { it.doc }.toSet()
                    val got = ks.search(LatLonShapeQuery("s", relation, LatLonShapeGeometry.Box(-5.0, 8.0, -6.0, 9.0)), 1000).scoreDocs.map { it.docId }.toSet()
                    assertEquals(expected, got, "box $relation")
                    if (relation == ShapeRelation.Intersects) assertTrue(expected.isNotEmpty())
                }
            }
        }
    }
}
