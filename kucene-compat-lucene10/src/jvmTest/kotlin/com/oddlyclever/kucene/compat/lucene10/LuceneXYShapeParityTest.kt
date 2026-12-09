package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.ShapeRelation
import com.oddlyclever.kucene.XYPolygon
import com.oddlyclever.kucene.XYShapeEncoding
import com.oddlyclever.kucene.XYShapeGeometry
import com.oddlyclever.kucene.XYShapeQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.ShapeField
import org.apache.lucene.document.XYShape
import org.apache.lucene.geo.XYLine
import org.apache.lucene.geo.XYPolygon as LXYPolygon
import org.apache.lucene.geo.XYRectangle
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Query as LQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneXYShapeParityTest {
    private fun ring(random: Random, cx: Float, cy: Float, radius: Float, points: Int, clockwise: Boolean): Pair<FloatArray, FloatArray> {
        val xs = FloatArray(points + 1)
        val ys = FloatArray(points + 1)
        for (i in 0 until points) {
            val a = 2 * PI * i / points * (if (clockwise) -1 else 1)
            val r = radius * random.nextDouble(0.55, 1.0)
            xs[i] = (cx + r * cos(a)).toFloat()
            ys[i] = (cy + r * sin(a)).toFloat()
        }
        xs[points] = xs[0]
        ys[points] = ys[0]
        return xs to ys
    }

    private fun bytesOf(fields: Array<out org.apache.lucene.document.Field>): List<List<Byte>> =
        fields.map { f -> f.binaryValue().let { b -> b.bytes.copyOfRange(b.offset, b.offset + b.length).toList() } }

    @Test
    fun encodingAndQueriesMatchLucene() {
        val random = Random(79)
        repeat(200) { n ->
            val points = if (n % 5 == 0) 90 + random.nextInt(40) else 4 + random.nextInt(20)
            val (xs, ys) = ring(random, random.nextFloat() * 2000 - 1000, random.nextFloat() * 2000 - 1000, 5f + random.nextFloat() * 100, points, n % 2 == 0)
            val hole = if (n % 3 == 0) ring(random, xs.average().toFloat(), ys.average().toFloat(), 1.5f, 5, n % 4 == 0) else null
            val expected = runCatching { bytesOf(XYShape.createIndexableFields("s", if (hole != null) LXYPolygon(xs, ys, LXYPolygon(hole.first, hole.second)) else LXYPolygon(xs, ys))) }
            val ours = runCatching { XYShapeEncoding.polygon(XYPolygon(xs, ys, listOfNotNull(hole?.let { XYPolygon(it.first, it.second) }))).map { it.toList() } }
            assertEquals(expected.isSuccess, ours.isSuccess, "polygon $n")
            if (expected.isSuccess) assertEquals(expected.getOrThrow(), ours.getOrThrow(), "polygon $n")
        }
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(60)).use { w ->
            for (i in 0 until 250) w.addDocument(Document().apply {
                val x = random.nextFloat() * 400 - 200
                val y = random.nextFloat() * 400 - 200
                val fields = when (i % 3) {
                    0 -> XYShape.createIndexableFields("s", x, y)
                    1 -> XYShape.createIndexableFields("s", XYLine(floatArrayOf(x, x + 20, x + 5), floatArrayOf(y, y + 15, y + 40)))
                    else -> ring(random, x, y, 5f + random.nextFloat() * 30, 6 + random.nextInt(6), false).let { (a, b) -> XYShape.createIndexableFields("s", LXYPolygon(a, b)) }
                }
                for (f in fields) add(f)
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
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for (relation in ShapeRelation.entries) {
                    val lrel = ShapeField.QueryRelation.valueOf(relation.name.uppercase())
                    val cases = listOf<Triple<String, XYShapeGeometry, LQuery>>(
                        Triple("box", XYShapeGeometry.Rectangle(-50f, 70f, -40f, 90f), XYShape.newBoxQuery("s", lrel, -50f, 70f, -40f, 90f)),
                        Triple(
                            "polygon",
                            XYShapeGeometry.PolygonShape(XYPolygon(px, py, listOf(XYPolygon(hx, hy)))),
                            XYShape.newPolygonQuery("s", lrel, LXYPolygon(px, py, LXYPolygon(hx, hy))),
                        ),
                        Triple("point", XYShapeGeometry.Point(10f, 10f), XYShape.newPointQuery("s", lrel, floatArrayOf(10f, 10f))),
                        Triple("small box", XYShapeGeometry.Rectangle(0f, 5f, 0f, 5f), XYShape.newGeometryQuery("s", lrel, XYRectangle(0f, 5f, 0f, 5f))),
                    )
                    for ((name, ours, theirs) in cases) {
                        val expected = ls.search(theirs, 1000).scoreDocs.map { it.doc }.toSet()
                        val got = ks.search(XYShapeQuery("s", relation, ours), 1000).scoreDocs.map { it.docId }.toSet()
                        if (relation == ShapeRelation.Intersects && name == "box") assertTrue(expected.isNotEmpty())
                        assertEquals(expected, got, "$name $relation")
                    }
                }
            }
        }
    }
}
