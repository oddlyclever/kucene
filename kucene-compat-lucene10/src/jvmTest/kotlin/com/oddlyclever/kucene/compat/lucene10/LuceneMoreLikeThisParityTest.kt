package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MoreLikeThis
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queries.mlt.MoreLikeThis as LuceneMlt
import org.apache.lucene.search.BooleanQuery as LuceneBoolean
import org.apache.lucene.search.BoostQuery as LuceneBoost
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneMoreLikeThisParityTest {
    private fun ours(q: com.oddlyclever.kucene.Query): List<String> = (q as BooleanQuery).clauses.map { c ->
        when (val inner = c.query) {
            is TermQuery -> inner.term
            is BoostQuery -> "${(inner.query as TermQuery).term}^${inner.boost}"
            else -> error("unexpected $inner")
        }
    }

    private fun theirs(q: org.apache.lucene.search.Query): List<String> = (q as LuceneBoolean).clauses().map { c ->
        when (val inner = c.query()) {
            is LuceneTermQuery -> inner.term.text()
            is LuceneBoost -> "${(inner.query as LuceneTermQuery).term.text()}^${inner.boost}"
            else -> error("unexpected $inner")
        }
    }

    @Test
    fun selectsTheSameTermsInTheSameOrderAsLucene() {
        val random = Random(4)
        val vocab = List(120) { "w$it" }
        fun word() = vocab[minOf(vocab.size - 1, (vocab.size * random.nextDouble().let { it * it }).toInt())]
        val texts = List(700) { List(5 + random.nextInt(60)) { word() }.joinToString(" ") }
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(200)).use { w ->
            for ((i, t) in texts.withIndex()) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(TextField("body", t, Field.Store.YES))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                for (boost in listOf(false, true)) for (maxTerms in listOf(25, 8)) {
                    val lmlt = LuceneMlt(lr).apply {
                        analyzer = StandardAnalyzer()
                        fieldNames = arrayOf("body")
                        isBoost = boost
                        maxQueryTerms = maxTerms
                    }
                    val kmlt = MoreLikeThis(ks).apply {
                        fieldNames = listOf("body")
                        this.boost = boost
                        maxQueryTerms = maxTerms
                    }
                    for (doc in listOf(0, 17, 333, 699)) {
                        // Doc ids line up on both sides: documents were added in order, with no deletes.
                        assertEquals(theirs(lmlt.like(doc)), ours(kmlt.like(doc)), "doc $doc boost=$boost max=$maxTerms")
                    }
                    for (doc in listOf(0, 333)) {
                        assertEquals(lmlt.retrieveInterestingTerms(doc).toList(), kmlt.retrieveInterestingTerms(doc), "interesting terms doc $doc")
                    }
                    assertEquals(
                        lmlt.retrieveInterestingTerms(java.io.StringReader(texts[7]), "body").toList(),
                        kmlt.retrieveInterestingTerms(texts[7], "body"),
                        "interesting terms of text",
                    )
                    assertEquals(lmlt.describeParams(), kmlt.describeParams(), "describeParams")
                    val text = texts[42] + " " + texts[43]
                    assertEquals(theirs(lmlt.like("body", java.io.StringReader(text))), ours(kmlt.like("body", text)), "text boost=$boost")
                    val lHits = LuceneSearcher(lr).search(lmlt.like(5), 10).scoreDocs.map { lr.storedFields().document(it.doc).get("id") }
                    val kHits = ks.search(kmlt.like(5), 10).scoreDocs.map { ks.storedDocument(it.docId).fields.first { f -> f.name == "id" }.value }
                    assertEquals(lHits, kHits, "hits boost=$boost max=$maxTerms")
                    lmlt.setMaxDocFreqPct(10)
                    kmlt.setMaxDocFreqPct(10)
                    assertEquals(lmlt.maxDocFreq, kmlt.maxDocFreq, "maxDocFreqPct")
                    assertEquals(theirs(lmlt.like(17)), ours(kmlt.like(17)), "like with maxDocFreqPct")
                }
            }
        }
    }
}
