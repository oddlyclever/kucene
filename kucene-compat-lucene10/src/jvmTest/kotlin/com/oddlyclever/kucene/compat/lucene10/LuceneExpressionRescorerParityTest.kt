package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.JavascriptCompiler
import com.oddlyclever.kucene.SimpleBindings
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.expressions.SimpleBindings as LuceneBindings
import org.apache.lucene.expressions.js.JavascriptCompiler as LuceneCompiler
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.DoubleValuesSource as LuceneDoubleValuesSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneExpressionRescorerParityTest {
    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun expressionGetRescorerMatchesLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, body: String, boost: Long) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                add(NumericDocValuesField("boost", boost))
            }
            w.addDocument(add("0", "red green red", 2L))
            w.addDocument(add("1", "red", 20L))
            w.addDocument(add("2", "red blue green", 5L))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)

                val lq = LuceneTermQuery(Term("body", "red"))
                val kq = TermQuery("body", "red")

                val lFirst = ls.search(lq, 10)
                val kFirst = ks.search(kq, 10)

                val lExpr = LuceneCompiler.compile("_score * 2.0 + boost")
                val lBind = LuceneBindings().apply {
                    add("_score", LuceneDoubleValuesSource.SCORES)
                    add("boost", LuceneDoubleValuesSource.fromLongField("boost"))
                }
                val lRescored = lExpr.getRescorer(lBind).rescore(ls, lFirst, 3)

                val kExpr = JavascriptCompiler.compile("_score * 2.0 + boost")
                val kBind = SimpleBindings().apply {
                    add("_score", DoubleValuesSource.Scores)
                    add("boost", DoubleValuesSource.fromLongField("boost"))
                }
                val kRescored = kExpr.getRescorer(kBind).rescore(ks, kFirst, 3)

                assertEquals(lRescored.scoreDocs.size, kRescored.scoreDocs.size)
                for (i in lRescored.scoreDocs.indices) {
                    val lId = lr.storedFields().document(lRescored.scoreDocs[i].doc).get("id")
                    val kId = ks.storedDocument(kRescored.scoreDocs[i].docId).fields.first { it.name == "id" }.value
                    assertEquals(lId, kId)
                    assertTrue(abs(lRescored.scoreDocs[i].score.toDouble() - kRescored.scoreDocs[i].score) < 1e-5)
                }

                val topLDoc = lRescored.scoreDocs[0].doc
                val leafIdx = org.apache.lucene.index.ReaderUtil.subIndex(topLDoc, lr.leaves())
                val leafCtx = lr.leaves()[leafIdx]
                val lExpl = lExpr.getDoubleValuesSource(lBind).explain(leafCtx, topLDoc - leafCtx.docBase, ls.explain(lq, topLDoc))
                val kExpl = kExpr.getRescorer(kBind).explain(ks, ks.explain(kq, kRescored.scoreDocs[0].docId), kRescored.scoreDocs[0].docId)
                assertTrue(abs(lExpl.value.toDouble() - kExpl.value) < 1e-5)
            }
        }
    }
}
