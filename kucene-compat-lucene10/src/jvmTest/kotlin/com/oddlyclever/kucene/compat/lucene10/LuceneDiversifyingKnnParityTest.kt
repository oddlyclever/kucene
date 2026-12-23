package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DiversifyingChildrenByteKnnVectorQuery
import com.oddlyclever.kucene.DiversifyingChildrenFloatKnnVectorQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermInSetQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnByteVectorField
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.TermInSetQuery as LTermInSet
import org.apache.lucene.search.TermQuery as LTerm
import org.apache.lucene.search.join.DiversifyingChildrenByteKnnVectorQuery as LDivByte
import org.apache.lucene.search.join.DiversifyingChildrenFloatKnnVectorQuery as LDivFloat
import org.apache.lucene.search.join.QueryBitSetProducer
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneDiversifyingKnnParityTest {
    private val dims = 6

    @Test
    fun diversifiedChildrenMatchLucene() {
        val random = Random(94)
        val lucene = ByteBuffersDirectory()
        var childId = 0
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(60)).use { w ->
            for (p in 0 until 120) {
                val block = ArrayList<Document>()
                repeat(1 + random.nextInt(5)) {
                    block += Document().apply {
                        add(KnnFloatVectorField("vf", FloatArray(dims) { random.nextFloat() * 2 - 1 }, VectorSimilarityFunction.EUCLIDEAN))
                        add(KnnByteVectorField("vb", ByteArray(dims) { (random.nextInt(256) - 128).toByte() }, VectorSimilarityFunction.DOT_PRODUCT))
                        add(StringField("cid", "c${childId++}", Field.Store.NO))
                    }
                }
                block += Document().apply { add(StringField("type", "parent", Field.Store.NO)) }
                w.addDocuments(block)
            }
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val parents = QueryBitSetProducer(LTerm(Term("type", "parent")))
        val kParents = TermQuery("type", "parent")
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                repeat(10) { round ->
                    val qf = FloatArray(dims) { random.nextFloat() * 2 - 1 }
                    val qb = ByteArray(dims) { (random.nextInt(256) - 128).toByte() }
                    // A child filter small enough per segment that both sides take the exact path.
                    val ids = List(30) { "c${random.nextInt(childId)}" }.toSet()
                    val lFilter = LTermInSet("cid", ids.map { BytesRef(it) })
                    val kFilter = TermInSetQuery("cid", ids)
                    val k = 40
                    val expectedF = ls.search(LDivFloat("vf", qf, lFilter, k, parents), 1000).scoreDocs.map { it.doc to it.score }
                    val gotF = ks.search(DiversifyingChildrenFloatKnnVectorQuery("vf", qf, k, kParents, kFilter), 1000).scoreDocs.map { it.docId to it.score.toFloat() }
                    assertTrue(expectedF.isNotEmpty())
                    assertEquals(expectedF, gotF, "float exact round $round")
                    val expectedB = ls.search(LDivByte("vb", qb, lFilter, k, parents), 1000).scoreDocs.map { it.doc to it.score }
                    val gotB = ks.search(DiversifyingChildrenByteKnnVectorQuery("vb", qb, k, kParents, kFilter), 1000).scoreDocs.map { it.docId to it.score.toFloat() }
                    assertEquals(expectedB, gotB, "byte exact round $round")
                    // Unfiltered graph search: one child per parent, and close to Lucene's hits.
                    val lAll = ls.search(LDivFloat("vf", qf, null, 10, parents), 10).scoreDocs.map { it.doc }
                    val kAll = ks.search(DiversifyingChildrenFloatKnnVectorQuery("vf", qf, 10, kParents), 10).scoreDocs.map { it.docId }
                    val parentDocs = ks.search(kParents, 1000).scoreDocs.map { it.docId }.sorted()
                    assertEquals(kAll.size, kAll.map { c -> parentDocs.first { it > c } }.toSet().size, "one child per parent")
                    assertTrue(kAll.intersect(lAll.toSet()).size >= 8, "graph search overlap round $round: $kAll vs $lAll")
                }
            }
        }
    }
}
