package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.DocValuesRangeQuery
import com.oddlyclever.kucene.GeoShape
import com.oddlyclever.kucene.IndexOrDocValuesQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LatLonDocValuesQuery
import com.oddlyclever.kucene.LatLonPointDistanceFeatureQuery
import com.oddlyclever.kucene.LongDistanceFeatureQuery
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PointInSetQuery
import com.oddlyclever.kucene.Polygon
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoublePoint
import org.apache.lucene.document.Field
import org.apache.lucene.document.FloatPoint
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LatLonDocValuesField
import org.apache.lucene.document.LatLonPoint
import org.apache.lucene.document.LongField
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.TextField
import org.apache.lucene.geo.Polygon as LPolygon
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LClause
import org.apache.lucene.search.BooleanQuery as LBoolean
import org.apache.lucene.search.IndexOrDocValuesQuery as LIndexOrDv
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.TermQuery as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneDistanceFeatureParityTest {
    @Test
    fun distanceFeaturesSetsAndDocValuesGeoMatchLucene() {
        val random = Random(92)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(70)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                add(TextField("body", if (random.nextBoolean()) "news" else "blog", Field.Store.NO))
                repeat(random.nextInt(3)) { add(LongField("t", random.nextLong(-5000, 5000), Field.Store.NO)) }
                repeat(random.nextInt(3)) {
                    val lat = random.nextDouble(40.0, 50.0)
                    val lon = random.nextDouble(-80.0, -70.0)
                    add(LatLonPoint("p", lat, lon))
                    add(LatLonDocValuesField("p", lat, lon))
                }
                add(IntPoint("i", random.nextInt(20)))
                add(DoublePoint("d", random.nextInt(20) / 4.0))
                add(FloatPoint("f", random.nextInt(20) / 2f))
                if (random.nextBoolean()) add(LongPoint("lp", random.nextLong(0, 30)))
                val v = random.nextLong(0, 100)
                add(LongPoint("r", v))
                add(SortedNumericDocValuesField("r", v))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val polyLats = doubleArrayOf(42.0, 42.0, 47.0, 46.0, 42.0)
        val polyLons = doubleArrayOf(-78.0, -72.0, -73.0, -77.0, -78.0)
        val cases = listOf<Triple<String, Query, LQuery>>(
            Triple("long feature", LongDistanceFeatureQuery("t", 100, 500), LongField.newDistanceFeatureQuery("t", 1f, 100, 500)),
            Triple("long feature weighted", LongDistanceFeatureQuery("t", -2000, 37, 2.5f), LongField.newDistanceFeatureQuery("t", 2.5f, -2000, 37)),
            Triple("long feature boosted", BoostQuery(LongDistanceFeatureQuery("t", Long.MAX_VALUE, 1000), 0.3f), org.apache.lucene.search.BoostQuery(LongField.newDistanceFeatureQuery("t", 1f, Long.MAX_VALUE, 1000), 0.3f)),
            Triple("latlon feature", LatLonPointDistanceFeatureQuery("p", 45.0, -75.0, 50_000.0), LatLonPoint.newDistanceFeatureQuery("p", 1f, 45.0, -75.0, 50_000.0)),
            Triple("latlon feature weighted", LatLonPointDistanceFeatureQuery("p", 41.5, -79.0, 1234.5, 3f), LatLonPoint.newDistanceFeatureQuery("p", 3f, 41.5, -79.0, 1234.5)),
            Triple(
                "boolean with feature",
                BooleanQuery(listOf(BooleanClause(TermQuery("body", "news"), Occur.Must), BooleanClause(LongDistanceFeatureQuery("t", 0, 800), Occur.Should))),
                LBoolean.Builder().add(LTerm(Term("body", "news")), LClause.Occur.MUST).add(LongField.newDistanceFeatureQuery("t", 1f, 0, 800), LClause.Occur.SHOULD).build(),
            ),
            Triple("int set", PointInSetQuery.ints("i", 3, 7, 7, 19, 40), IntPoint.newSetQuery("i", 3, 7, 7, 19, 40)),
            Triple("long set", PointInSetQuery.longs("lp", 1, 2, 29), LongPoint.newSetQuery("lp", 1, 2, 29)),
            Triple("double set", PointInSetQuery.doubles("d", 0.25, 1.5, 4.75), DoublePoint.newSetQuery("d", 0.25, 1.5, 4.75)),
            Triple("float set", PointInSetQuery.floats("f", 0.5f, 9.5f), FloatPoint.newSetQuery("f", 0.5f, 9.5f)),
            Triple("dv box", LatLonDocValuesQuery("p", GeoShape.Box(43.0, 47.5, -77.0, -71.0)), LatLonDocValuesField.newSlowBoxQuery("p", 43.0, 47.5, -77.0, -71.0)),
            Triple("dv distance", LatLonDocValuesQuery("p", GeoShape.Distance(45.0, -75.0, 150_000.0)), LatLonDocValuesField.newSlowDistanceQuery("p", 45.0, -75.0, 150_000.0)),
            Triple("dv polygon", LatLonDocValuesQuery("p", GeoShape.Polygons(listOf(Polygon(polyLats, polyLons)))), LatLonDocValuesField.newSlowPolygonQuery("p", LPolygon(polyLats, polyLons))),
            Triple(
                "index or dv",
                IndexOrDocValuesQuery(LongRangeQuery("r", 10, 40), DocValuesRangeQuery("r", 10, 40)),
                LIndexOrDv(LongPoint.newRangeQuery("r", 10, 40), SortedNumericDocValuesField.newSlowRangeQuery("r", 10, 40)),
            ),
        )
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for ((name, kq, lq) in cases) {
                    val expected = ls.search(lq, 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(kq, 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty(), name)
                    assertEquals(expected, got, name)
                }
            }
        }
    }
}
