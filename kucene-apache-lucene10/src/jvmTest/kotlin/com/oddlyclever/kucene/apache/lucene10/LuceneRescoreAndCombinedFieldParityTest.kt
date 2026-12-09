package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.CombinedFieldQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.QueryRescorer
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.sandbox.search.CombinedFieldQuery as LuceneCombined
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.QueryRescorer as LuceneRescorer
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneRescoreAndCombinedFieldParityTest {
    private val words = listOf("red", "green", "blue", "fast", "slow", "big", "small", "car", "boat")

    @Test
    fun rescoringAndBm25fMatchLucene() {
        val random = Random(61)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(90)).use { w ->
            for (i in 0 until 400) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.NO))
                add(TextField("title", List(1 + random.nextInt(4)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                if (i % 5 != 0) add(TextField("body", List(2 + random.nextInt(20)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
            })
            w.deleteDocuments(Term("id", "17"))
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
                for ((first, second) in listOf("red" to "car", "fast" to "boat", "big" to "big")) {
                    for ((weight, topN) in listOf(1.0 to 10, 2.5 to 50, 0.3 to 5)) {
                        val lFirst = ls.search(LuceneTermQuery(Term("body", first)), 60)
                        val kFirst = ks.search(TermQuery("body", first), 60)
                        val expected = LuceneRescorer.rescore(ls, lFirst, LuceneTermQuery(Term("title", second)), weight, topN)
                        val got = QueryRescorer.rescore(ks, kFirst, TermQuery("title", second), weight, topN)
                        assertEquals(expected.scoreDocs.map { it.doc to it.score }, got.scoreDocs.map { it.docId to it.score.toFloat() }, "rescore $first/$second w=$weight")
                    }
                }
                val fieldSets = listOf(mapOf("title" to 1f, "body" to 1f), mapOf("title" to 3f, "body" to 1f), mapOf("title" to 2.5f), mapOf("body" to 1.5f, "title" to 4f))
                for (fields in fieldSets) for (terms in listOf(setOf("red"), setOf("fast", "car"), setOf("boat", "small", "green"))) {
                    val builder = LuceneCombined.Builder()
                    for ((f, w) in fields) builder.addField(f, w)
                    for (t in terms) builder.addTerm(BytesRef(t))
                    val expected = ls.search(builder.build(), 1000).scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(CombinedFieldQuery(terms, fields), 1000).scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertTrue(expected.isNotEmpty())
                    assertEquals(expected, got, "combined $fields $terms")
                }
            }
        }
    }
}
