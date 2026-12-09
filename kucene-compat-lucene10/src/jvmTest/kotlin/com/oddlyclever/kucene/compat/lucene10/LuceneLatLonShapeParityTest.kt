package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LatLonShapeGeometry
import com.oddlyclever.kucene.LatLonShapeQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.ShapeRelation
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.LatLonShape
import org.apache.lucene.document.ShapeField
import org.apache.lucene.geo.Line
import org.apache.lucene.geo.Polygon as LPolygon
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneLatLonShapeParityTest {
    private fun lucene(r: ShapeRelation) = when (r) {
        ShapeRelation.Intersects -> ShapeField.QueryRelation.INTERSECTS
        ShapeRelation.Within -> ShapeField.QueryRelation.WITHIN
        ShapeRelation.Disjoint -> ShapeField.QueryRelation.DISJOINT
        ShapeRelation.Contains -> ShapeField.QueryRelation.CONTAINS
    }

    @Test
    fun shapeQueriesMatchLucene() {
        val random = Random(74)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(60)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                val lat = random.nextDouble(-20.0, 20.0)
                val lon = random.nextDouble(-20.0, 20.0)
                val fields = when (i % 4) {
                    0 -> LatLonShape.createIndexableFields("s", lat, lon)
                    1 -> LatLonShape.createIndexableFields("s", Line(doubleArrayOf(lat, lat + random.nextDouble(0.5, 6.0), lat - 2), doubleArrayOf(lon, lon + random.nextDouble(0.5, 6.0), lon + 4)))
                    else -> {
                        val d = random.nextDouble(0.5, 5.0)
                        LatLonShape.createIndexableFields("s", LPolygon(doubleArrayOf(lat, lat, lat + d, lat + d * 1.3, lat), doubleArrayOf(lon, lon + d, lon + d, lon - d * 0.4, lon)))
                    }
                }
                for (f in fields) add(f)
                if (i % 25 == 0) for (f in LatLonShape.createIndexableFields("s", lat + 30, lon)) add(f)
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val outerLats = doubleArrayOf(-10.0, -10.0, 12.0, 15.0, -10.0)
        val outerLons = doubleArrayOf(-12.0, 10.0, 14.0, -8.0, -12.0)
        val holeLats = doubleArrayOf(-2.0, -2.0, 3.0, 3.0, -2.0)
        val holeLons = doubleArrayOf(-3.0, 4.0, 4.0, -3.0, -3.0)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for (relation in ShapeRelation.entries) {
                    val cases = mutableListOf<Triple<String, LatLonShapeGeometry, LQuery>>(
                        Triple("box", LatLonShapeGeometry.Box(-5.0, 8.0, -6.0, 9.0), LatLonShape.newBoxQuery("s", lucene(relation), -5.0, 8.0, -6.0, 9.0)),
                        Triple("small box", LatLonShapeGeometry.Box(1.0, 2.0, 1.0, 2.0), LatLonShape.newBoxQuery("s", lucene(relation), 1.0, 2.0, 1.0, 2.0)),
                        Triple(
                            "polygon with hole",
                            LatLonShapeGeometry.PolygonShape(Polygon(outerLats, outerLons, listOf(Polygon(holeLats, holeLons)))),
                            LatLonShape.newPolygonQuery("s", lucene(relation), LPolygon(outerLats, outerLons, LPolygon(holeLats, holeLons))),
                        ),
                        Triple("point", LatLonShapeGeometry.Point(3.3, 4.4), LatLonShape.newPointQuery("s", lucene(relation), doubleArrayOf(3.3, 4.4))),
                    )
                    if (relation != ShapeRelation.Contains) {
                        cases += Triple("dateline box", LatLonShapeGeometry.Box(-5.0, 8.0, 170.0, -170.0), LatLonShape.newBoxQuery("s", lucene(relation), -5.0, 8.0, 170.0, -170.0))
                    }
                    for ((name, ours, theirs) in cases) {
                        val expected = ls.search(theirs, 1000).scoreDocs.map { it.doc }.toSet()
                        val got = ks.search(LatLonShapeQuery("s", relation, ours), 1000).scoreDocs.map { it.docId }.toSet()
                        assertEquals(expected, got, "$name $relation")
                    }
                }
            }
        }
    }
}
