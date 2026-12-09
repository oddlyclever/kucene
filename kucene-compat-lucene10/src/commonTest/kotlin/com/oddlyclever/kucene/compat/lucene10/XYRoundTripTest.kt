package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.XYEncoding
import com.oddlyclever.kucene.XYPointQuery
import com.oddlyclever.kucene.XYPolygon
import com.oddlyclever.kucene.XYShape
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** Cartesian point search over a Kucene-written Lucene 10 index, on every target. */
class XYRoundTripTest {
    private fun packed(x: Float, y: Float): ByteArray {
        val out = ByteArray(8)
        for ((i, v) in listOf(XYEncoding.encode(x), XYEncoding.encode(y)).withIndex()) {
            val u = v xor Int.MIN_VALUE // sortable bytes: flip the sign bit, big-endian
            for (b in 0 until 4) out[i * 4 + b] = (u ushr (24 - 8 * b)).toByte()
        }
        return out
    }

    @Test
    fun findsAndSortsCartesianPoints() {
        val points = listOf(0f to 0f, 3f to 4f, 10f to 10f, -5f to 2f)
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir).use { w ->
            for ((x, y) in points) w.addDocument(Lucene10Document(listOf(
                IndexableField.Point("p", packed(x, y), 2, 4),
                IndexableField.DocValue.sortedNumeric("p", (XYEncoding.encode(x).toLong() shl 32) or (XYEncoding.encode(y).toLong() and 0xFFFFFFFFL)),
            )))
            w.commit()
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val s = IndexSearcher(reader)
            fun docs(shape: XYShape) = s.search(XYPointQuery("p", shape), 10).scoreDocs.map { it.docId }.toSet()
            assertEquals(setOf(0, 1), docs(XYShape.Rectangle(-1f, 4f, -1f, 5f)))
            assertEquals(setOf(0, 1), docs(XYShape.Circle(0f, 0f, 5f)))
            assertEquals(setOf(1), docs(XYShape.Polygons(listOf(XYPolygon(floatArrayOf(1f, 6f, 6f, 1f, 1f), floatArrayOf(1f, 1f, 6f, 6f, 1f))))))
            val sorted = s.search(MatchAllDocsQuery, 10, Sort(listOf(SortField.XYDistance("p", 9f, 9f)))).scoreDocs.map { it.docId }
            assertEquals(listOf(2, 1, 0, 3), sorted)
        }
    }
}
