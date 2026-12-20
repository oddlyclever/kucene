package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnByteVectorQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.KnnByteVectorQuery as LuceneKnn
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KnnByteVectorParityTest {
    private val dim = 16
    private val random = Random(55)
    private val vectors = List(1200) { ByteArray(dim) { random.nextInt(-128, 128).toByte() } }
    private fun cat(i: Int) = when { i % 100 == 0 -> "rare"; i % 2 == 0 -> "even"; else -> "odd" }
    private val vectorFields = listOf(
        "e" to VectorSimilarityFunction.EUCLIDEAN,
        "d" to VectorSimilarityFunction.DOT_PRODUCT,
        "c" to VectorSimilarityFunction.COSINE,
        "m" to VectorSimilarityFunction.MAXIMUM_INNER_PRODUCT,
    )
    private val ours = mapOf(
        VectorSimilarityFunction.EUCLIDEAN to com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.Euclidean,
        VectorSimilarityFunction.DOT_PRODUCT to com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.DotProduct,
        VectorSimilarityFunction.COSINE to com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.Cosine,
        VectorSimilarityFunction.MAXIMUM_INNER_PRODUCT to com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction.MaximumInnerProduct,
    )

    private fun luceneIndex(): ByteBuffersDirectory {
        val dir = ByteBuffersDirectory()
        IndexWriter(dir, IndexWriterConfig().setMaxBufferedDocs(400)).use { w ->
            for ((i, v) in vectors.withIndex()) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(StringField("cat", cat(i), Field.Store.NO))
                for ((name, sim) in vectorFields) add(KnnByteVectorField(name, v, sim))
            })
            w.commit()
        }
        return dir
    }

    private fun kuceneIndex(): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 300, mergePolicy = TieredMergePolicy().setSegmentsPerTier(2.toDouble()))).use { w ->
            for ((i, v) in vectors.withIndex()) w.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("id", "$i"),
                IndexableField.Stored("id", StoredValue.Text("$i")),
                IndexableField.Indexed.keyword("cat", cat(i)),
            ) + vectorFields.map { (name, sim) -> IndexableField.ByteVector(name, v, ours.getValue(sim)) }))
            w.commit()
        }
        return dir
    }

    private fun toLucene(dir: ByteArrayDirectory): ByteBuffersDirectory {
        val target = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            target.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return target
    }

    private fun copy(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dir
    }

    @Test
    fun exactSearchMatchesLuceneOnBothWriters() {
        val luceneDir = luceneIndex()
        val kuceneDir = kuceneIndex()
        val kuceneAsLucene = toLucene(kuceneDir)
        CheckIndex(kuceneAsLucene).use { assertTrue(it.checkIndex().clean, "Lucene accepts kucene's byte-vector segments") }
        for ((ourDir, theirDir) in listOf(copy(luceneDir) to luceneDir, kuceneDir to kuceneAsLucene)) {
            DirectoryReader.open(theirDir).use { lr ->
                val ls = LuceneSearcher(lr)
                Lucene10IndexReader.open(ourDir).asStoreReader().use { reader ->
                    val ks = IndexSearcher(reader)
                    fun lid(doc: Int) = lr.storedFields().document(doc).get("id").toInt()
                    fun kid(doc: Int) = ks.storedDocument(doc).fields.first { it.name == "id" }.value.toInt()
                    var hits = 0
                    var total = 0
                    repeat(25) {
                        val q = ByteArray(dim) { random.nextInt(-128, 128).toByte() }
                        for ((field, _) in vectorFields) {
                            val expected = ls.search(LuceneKnn(field, q, 15, LuceneTermQuery(Term("cat", "rare"))), 15)
                            val got = ks.search(KnnByteVectorQuery(field, q, 15, TermQuery("cat", "rare")), 15)
                            assertEquals(expected.scoreDocs.map { lid(it.doc) }, got.scoreDocs.map { kid(it.docId) }, "exact $field")
                            assertEquals(expected.scoreDocs.map { it.score }, got.scoreDocs.map { it.score.toFloat() }, "exact scores $field")
                            // Graph search over Lucene's or kucene's graph: compare with Lucene's own results.
                            val lg = ls.search(LuceneKnn(field, q, 10), 10).scoreDocs.map { lid(it.doc) }.toSet()
                            hits += ks.search(KnnByteVectorQuery(field, q, 10), 10).scoreDocs.count { kid(it.docId) in lg }
                            total += 10
                        }
                    }
                    assertTrue(hits.toDouble() / total >= 0.9, "overlap with Lucene's graph results = ${hits.toDouble() / total}")
                }
            }
        }
    }
}
