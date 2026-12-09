package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.XYDocValuesQuery
import com.oddlyclever.kucene.XYPolygon
import com.oddlyclever.kucene.XYShape
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.XYDocValuesField
import org.apache.lucene.geo.XYPolygon as LXYPolygon
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneXYDocValuesParityTest {
    @Test
    fun slowDocValuesQueriesMatchLucene() {
        val random = Random(101)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(70)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                repeat(random.nextInt(3)) { add(XYDocValuesField("p", random.nextFloat() * 400 - 200, random.nextFloat() * 400 - 200)) }
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val px = floatArrayOf(-100f, 80f, 120f, -60f, -100f)
        val py = floatArrayOf(-90f, -110f, 70f, 100f, -90f)
        val hx = floatArrayOf(-20f, 20f, 20f, -20f, -20f)
        val hy = floatArrayOf(-20f, -20f, 20f, 20f, -20f)
        val cases = listOf(
            "box" to (XYShape.Rectangle(-50f, 70f, -40f, 90f) to XYDocValuesField.newSlowBoxQuery("p", -50f, 70f, -40f, 90f)),
            "distance" to (XYShape.Circle(10f, -20f, 75.5f) to XYDocValuesField.newSlowDistanceQuery("p", 10f, -20f, 75.5f)),
            "polygon" to (XYShape.Polygons(listOf(XYPolygon(px, py, listOf(XYPolygon(hx, hy))))) to XYDocValuesField.newSlowPolygonQuery("p", LXYPolygon(px, py, LXYPolygon(hx, hy)))),
        )
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for ((name, pair) in cases) {
                    val expected = ls.search(pair.second, 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(XYDocValuesQuery("p", pair.first), 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty(), name)
                    assertEquals(expected, got, name)
                }
            }
        }
    }
}
