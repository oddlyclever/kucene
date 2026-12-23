package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.XYPointQuery
import com.oddlyclever.kucene.XYPolygon
import com.oddlyclever.kucene.XYShape
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.XYDocValuesField
import org.apache.lucene.document.XYPointField
import org.apache.lucene.geo.XYPolygon as LXYPolygon
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAll
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneXYParityTest {
    @Test
    fun xyQueriesAndDistanceSortMatchLucene() {
        val random = Random(72)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(90)).use { w ->
            for (i in 0 until 400) w.addDocument(Document().apply {
                repeat(if (i % 10 == 0) 0 else 1 + random.nextInt(2)) {
                    val x = random.nextFloat() * 2000f - 1000f
                    val y = random.nextFloat() * 2000f - 1000f
                    add(XYPointField("p", x, y))
                    add(XYDocValuesField("p", x, y))
                }
                if (i == 7) {
                    add(XYPointField("p", 100f, 100f))
                    add(XYDocValuesField("p", 100f, 100f))
                }
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                fun check(name: String, ours: XYShape, theirs: LQuery) {
                    val expected = ls.search(theirs, 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(XYPointQuery("p", ours), 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty(), "$name matched nothing")
                    assertEquals(expected, got, name)
                }
                check("box", XYShape.Rectangle(-200f, 300f, -50f, 400f), XYPointField.newBoxQuery("p", -200f, 300f, -50f, 400f))
                check("box edge", XYShape.Rectangle(100f, 100f, 100f, 100f), XYPointField.newBoxQuery("p", 100f, 100f, 100f, 100f))
                check("circle", XYShape.Circle(10f, -20f, 333.3f), XYPointField.newDistanceQuery("p", 10f, -20f, 333.3f))
                check("circle exact", XYShape.Circle(100f, 0f, 100f), XYPointField.newDistanceQuery("p", 100f, 0f, 100f))
                val xs = floatArrayOf(-500f, 500f, 400f, 0f, -600f, -500f)
                val ys = floatArrayOf(-500f, -400f, 300f, 700f, 100f, -500f)
                val hx = floatArrayOf(-100f, 100f, 100f, -100f, -100f)
                val hy = floatArrayOf(-100f, -100f, 100f, 100f, -100f)
                check(
                    "polygon with hole",
                    XYShape.Polygons(listOf(XYPolygon(xs, ys, listOf(XYPolygon(hx, hy))))),
                    XYPointField.newPolygonQuery("p", LXYPolygon(xs, ys, LXYPolygon(hx, hy))),
                )
                val forward = ls.search(LMatchAll(), 400, LSort(XYDocValuesField.newDistanceSort("p", 50f, -75f))).scoreDocs
                    .map { it.doc to ((it as org.apache.lucene.search.FieldDoc).fields[0] as Double) }
                for (reverse in listOf(false, true)) {
                    val expected = if (reverse) forward.sortedWith(compareByDescending<Pair<Int, Double>> { it.second }.thenBy { it.first }).map { it.first } else forward.map { it.first }
                    val got = ks.search(com.oddlyclever.kucene.MatchAllDocsQuery, 400, com.oddlyclever.kucene.Sort(listOf(SortField.XYDistance("p", 50f, -75f, reverse)))).scoreDocs.map { it.docId }
                    assertEquals(expected, got, "distance sort reverse=$reverse")
                }
            }
        }
    }
}
