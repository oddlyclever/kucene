package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnFloatVectorQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.KnnFloatVectorQuery as LuceneKnn
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnnQueryParityTest {
    private val dim = 24
    private val random = Random(11)
    private val vectors = List(3000) { FloatArray(dim) { random.nextFloat() * 2 - 1 } }
    private fun cat(i: Int) = when { i % 200 == 0 -> "rare"; i % 2 == 0 -> "even"; else -> "odd" }

    private fun luceneIndex(): ByteBuffersDirectory {
        val dir = ByteBuffersDirectory()
        IndexWriter(dir, IndexWriterConfig().setMaxBufferedDocs(800)).use { w ->
            for ((i, v) in vectors.withIndex()) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(StringField("cat", cat(i), Field.Store.NO))
                add(KnnFloatVectorField("e", v, VectorSimilarityFunction.EUCLIDEAN))
                add(KnnFloatVectorField("c", v, VectorSimilarityFunction.COSINE))
            })
            w.commit()
        }
        return dir
    }

    private fun kuceneIndex(): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 800)).use { w ->
            for ((i, v) in vectors.withIndex()) w.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("id", "$i"),
                IndexableField.Stored("id", StoredValue.Text("$i")),
                IndexableField.Indexed.keyword("cat", cat(i)),
                IndexableField.Vector("e", v, com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.Euclidean),
                IndexableField.Vector("c", v, com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.Cosine),
            )))
            w.commit()
        }
        return dir
    }

    private fun copy(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dir
    }

    private fun exactTop(q: FloatArray, k: Int, field: String, accept: (Int) -> Boolean = { true }): List<Int> {
        fun sc(v: FloatArray): Double = if (field == "e") -v.indices.sumOf { ((v[it] - q[it]) * (v[it] - q[it])).toDouble() } else {
            val d = v.indices.sumOf { (v[it] * q[it]).toDouble() }
            d / Math.sqrt(v.sumOf { (it * it).toDouble() } * q.sumOf { (it * it).toDouble() })
        }
        return vectors.indices.filter(accept).sortedByDescending { sc(vectors[it]) }.take(k)
    }

    @Test
    fun exactPathMatchesLuceneAndGraphPathHasHighRecall() {
        val lucene = luceneIndex()
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            for (dir in listOf(copy(lucene), kuceneIndex())) {
                Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                    val ks = IndexSearcher(reader)
                    fun id(doc: Int) = ks.storedDocument(doc).fields.first { it.name == "id" }.value.toInt()
                    var hits = 0
                    var total = 0
                    repeat(40) { n ->
                        val q = FloatArray(dim) { random.nextFloat() * 2 - 1 }
                        for (field in listOf("e", "c")) {
                            // A selective filter (15 docs) takes the exact path in both: same docs, same float scores.
                            val expected = ls.search(LuceneKnn(field, q, 20, LuceneTermQuery(org.apache.lucene.index.Term("cat", "rare"))), 20)
                            val got = ks.search(KnnFloatVectorQuery(field, q, 20, TermQuery("cat", "rare")), 20)
                            assertEquals(expected.scoreDocs.map { lr.storedFields().document(it.doc).get("id").toInt() }, got.scoreDocs.map { id(it.docId) }, "exact $field")
                            assertEquals(expected.scoreDocs.map { it.score }, got.scoreDocs.map { it.score.toFloat() }, "exact scores $field")
                            // Unfiltered and broadly filtered searches go through the graph: compare with brute force.
                            val k = 10
                            val truth = exactTop(q, k, field).toSet()
                            hits += ks.search(KnnFloatVectorQuery(field, q, k), k).scoreDocs.count { id(it.docId) in truth }
                            total += k
                            if (n % 4 == 0) {
                                val evenTruth = exactTop(q, k, field) { cat(it) == "even" }.toSet()
                                val evenGot = ks.search(KnnFloatVectorQuery(field, q, k, TermQuery("cat", "even")), k).scoreDocs.map { id(it.docId) }
                                assertTrue(evenGot.all { cat(it) == "even" }, "filtered results obey the filter")
                                hits += evenGot.count { it in evenTruth }
                                total += k
                            }
                        }
                    }
                    val recall = hits.toDouble() / total
                    assertTrue(recall >= 0.95, "recall@10 = $recall")
                }
            }
        }
    }
}
