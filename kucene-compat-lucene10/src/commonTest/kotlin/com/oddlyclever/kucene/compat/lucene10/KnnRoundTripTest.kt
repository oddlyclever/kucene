package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnByteVectorQuery
import com.oddlyclever.kucene.KnnFloatVectorQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** Vector search through kucene-core over a Kucene-written Lucene 10 index, on every target. */
class KnnRoundTripTest {
    @Test
    fun findsNearestNeighboursWithAndWithoutFilters() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 40)).use { w ->
            for (i in 0 until 100) w.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("parity", if (i % 2 == 0) "even" else "odd"),
                IndexableField.Vector("v", floatArrayOf(i.toFloat(), 0f)),
            )))
            w.commit()
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val s = IndexSearcher(reader)
            val top = s.search(KnnFloatVectorQuery("v", floatArrayOf(41.2f, 0f), 3), 3).scoreDocs
            assertEquals(listOf(41, 42, 40), top.map { it.docId })
            assertEquals(1.0 / (1.0 + 0.2f * 0.2f), top[0].score.toDouble(), 1e-6)
            val odd = s.search(KnnFloatVectorQuery("v", floatArrayOf(41.2f, 0f), 2, TermQuery("parity", "even")), 2).scoreDocs
            assertEquals(listOf(42, 40), odd.map { it.docId })
        }
    }

    @Test
    fun findsNearestByteVectorsWithLuceneScores() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 30)).use { w ->
            for (i in 0 until 100) w.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("parity", if (i % 2 == 0) "even" else "odd"),
                IndexableField.ByteVector("e", byteArrayOf((i - 50).toByte(), 3)),
                IndexableField.ByteVector("d", byteArrayOf((i - 50).toByte(), 3), VectorSimilarityFunction.DotProduct),
            )))
            w.commit()
        }
        Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
            val s = IndexSearcher(reader)
            val top = s.search(KnnByteVectorQuery("e", byteArrayOf(-9, 3), 3), 3).scoreDocs
            assertEquals(listOf(41, 40, 42), top.map { it.docId })
            assertEquals(1.0, top[0].score.toDouble())
            assertEquals((1f / 2f).toDouble(), top[1].score.toDouble())
            val even = s.search(KnnByteVectorQuery("e", byteArrayOf(-9, 3), 2, TermQuery("parity", "even")), 2).scoreDocs
            assertEquals(listOf(40, 42), even.map { it.docId })
            val dot = s.search(KnnByteVectorQuery("d", byteArrayOf(10, 0), 1), 1).scoreDocs.single()
            assertEquals(99, dot.docId)
            assertEquals((0.5f + 490f / (2 * 32768f)).toDouble(), dot.score.toDouble())
        }
    }
}
