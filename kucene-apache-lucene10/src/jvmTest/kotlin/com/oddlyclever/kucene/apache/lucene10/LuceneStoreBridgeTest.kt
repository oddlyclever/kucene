package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BooleanClause as LuceneClause
import org.apache.lucene.search.BooleanQuery as LuceneBoolean
import org.apache.lucene.search.PhraseQuery as LucenePhrase
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneStoreBridgeTest {
    private val words = listOf("search", "index", "kotlin", "lucene", "segment", "merge", "query", "score", "vector", "token")

    @Test
    fun kuceneSearcherMatchesLuceneOnLuceneWrittenIndex() {
        val random = Random(3)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(200)).use { w ->
            for (i in 0 until 1000) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(TextField("body", List(4 + random.nextInt(12)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                add(LongPoint("n", i.toLong()))
                add(NumericDocValuesField("n", i.toLong()))
            })
            for (i in 0 until 1000 step 13) w.deleteDocuments(LuceneTerm("id", "$i"))
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val cases: List<Pair<Query, org.apache.lucene.search.Query>> = listOf(
            TermQuery("body", "kotlin") to LuceneTermQuery(LuceneTerm("body", "kotlin")),
            BooleanQuery(listOf(BooleanClause(TermQuery("body", "lucene"), Occur.Must), BooleanClause(TermQuery("body", "merge"), Occur.Should), BooleanClause(TermQuery("body", "vector"), Occur.MustNot))) to
                LuceneBoolean.Builder().add(LuceneTermQuery(LuceneTerm("body", "lucene")), LuceneClause.Occur.MUST)
                    .add(LuceneTermQuery(LuceneTerm("body", "merge")), LuceneClause.Occur.SHOULD)
                    .add(LuceneTermQuery(LuceneTerm("body", "vector")), LuceneClause.Occur.MUST_NOT).build(),
            PhraseQuery("body", listOf("search", "index")) to LucenePhrase("body", "search", "index"),
        )
        org.apache.lucene.index.DirectoryReader.open(lucene).use { lreader ->
            val lsearcher = org.apache.lucene.search.IndexSearcher(lreader)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                assertEquals(lreader.numDocs(), reader.numDocs)
                val searcher = IndexSearcher(reader)
                for ((ours, theirs) in cases) {
                    val expected = lsearcher.search(theirs, 20)
                    val got = searcher.search(ours, 20)
                    assertEquals(expected.totalHits.value().toInt(), got.totalHits, "$ours total hits")
                    val expectedIds = expected.scoreDocs.map { lreader.storedFields().document(it.doc).get("id") }
                    val gotIds = got.scoreDocs.map { searcher.storedDocument(it.docId).fields.first { f -> f.name == "id" }.let { f -> (f as com.oddlyclever.kucene.StoredField).value } }
                    assertEquals(expectedIds, gotIds, "$ours ranking")
                    for ((e, g) in expected.scoreDocs.zip(got.scoreDocs)) assertTrue(abs(e.score - g.score) < 1e-4, "$ours score ${e.score} vs ${g.score}")
                }
            }
        }
    }
}
