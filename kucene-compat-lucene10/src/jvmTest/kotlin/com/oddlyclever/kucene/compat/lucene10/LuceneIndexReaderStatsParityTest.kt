package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

/** Index-wide reader statistics added for issue #1 match Lucene 10.6's on a multi-segment index with deletes. */
class LuceneIndexReaderStatsParityTest {
    @Test
    fun statisticsMatchLucene() {
        val random = Random(11)
        val vocab = List(40) { "w$it" }
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(50)).use { w ->
            repeat(300) { i ->
                w.addDocument(Document().apply {
                    add(StringField("id", "$i", Field.Store.YES))
                    add(TextField("body", List(1 + random.nextInt(20)) { vocab[random.nextInt(vocab.size)] }.joinToString(" "), Field.Store.NO))
                })
            }
            for (i in 0 until 300 step 7) w.deleteDocuments(Term("id", "$i"))
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                assertEquals(lr.numDeletedDocs(), kr.numDeletedDocs())
                assertEquals(lr.hasDeletions(), kr.hasDeletions())
                for (field in listOf("body", "id", "missing")) {
                    assertEquals(lr.getDocCount(field), kr.getDocCount(field), "docCount $field")
                    assertEquals(lr.getSumDocFreq(field), kr.getSumDocFreq(field), "sumDocFreq $field")
                    assertEquals(lr.getSumTotalTermFreq(field), kr.getSumTotalTermFreq(field), "sumTotalTermFreq $field")
                }
                for (t in vocab + "nope") {
                    assertEquals(lr.docFreq(Term("body", t)), kr.docFreq("body", t), "docFreq $t")
                    assertEquals(lr.totalTermFreq(Term("body", t)), kr.totalTermFreq("body", t), "totalTermFreq $t")
                }
            }
        }
    }
}
