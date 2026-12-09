package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.CheckJoinIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.ParentsChildrenBlockJoinQuery
import com.oddlyclever.kucene.StringDocValuesReaderState
import com.oddlyclever.kucene.StringValueFacetCounts
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.facet.FacetsCollector
import org.apache.lucene.facet.StringDocValuesReaderState as LStringDocValuesReaderState
import org.apache.lucene.facet.StringValueFacetCounts as LStringValueFacetCounts
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LBooleanClause
import org.apache.lucene.search.BooleanQuery as LBooleanQuery
import org.apache.lucene.search.BoostQuery as LBoostQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.join.CheckJoinIndex as LCheckJoinIndex
import org.apache.lucene.search.join.ParentsChildrenBlockJoinQuery as LParentsChildrenBlockJoinQuery
import org.apache.lucene.search.join.QueryBitSetProducer
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneJoinCheckParentsChildrenAndStateParityTest {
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
    fun checkJoinIndexAndParentsChildrenMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun child(id: String, text: String) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("title", text, Field.Store.NO))
            }
            fun parent(id: String, brand: String) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(StringField("type", "parent", Field.Store.YES))
                add(TextField("brand", brand, Field.Store.NO))
            }
            w.addDocuments(listOf(child("c0", "red blue"), child("c1", "red red green"), parent("p0", "acme")))
            w.addDocuments(listOf(child("c2", "red yellow"), parent("p1", "beta")))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)
                val lParentProducer = QueryBitSetProducer(LTermQuery(Term("type", "parent")))
                val kParentsFilter = TermQuery("type", "parent")

                // Valid block-join index passes in both Lucene and Kucene
                LCheckJoinIndex.check(lr, lParentProducer)
                CheckJoinIndex.check(ks, kParentsFilter)

                val lParentQuery = LBooleanQuery.Builder()
                    .add(LTermQuery(Term("type", "parent")), LBooleanClause.Occur.MUST)
                    .add(LTermQuery(Term("brand", "acme")), LBooleanClause.Occur.MUST)
                    .build()
                val kParentQuery = BooleanQuery(listOf(BooleanClause(kParentsFilter, Occur.Must), BooleanClause(TermQuery("brand", "acme"), Occur.Must)))
                val lChildQuery = LTermQuery(Term("title", "red"))
                val kChildQuery = TermQuery("title", "red")

                // Default combiner, childLimitPerParent=1, and BoostQuery-wrapped parity
                val lFull = LParentsChildrenBlockJoinQuery(lParentProducer, lParentQuery, lChildQuery)
                val kFull = ParentsChildrenBlockJoinQuery(kParentsFilter, kParentQuery, kChildQuery)
                val lLimited = LParentsChildrenBlockJoinQuery(lParentProducer, lParentQuery, lChildQuery, 1)
                val kLimited = ParentsChildrenBlockJoinQuery(kParentsFilter, kParentQuery, kChildQuery, childLimitPerParent = 1)

                for ((lq, kq, label) in listOf(
                    Triple(lFull, kFull, "unlimited"),
                    Triple(lLimited, kLimited, "limit1"),
                    Triple(LBoostQuery(lFull, 2.0f), BoostQuery(kFull, 2.0f), "boosted"),
                )) {
                    val lt = ls.search(lq, 10)
                    val kt = ks.search(kq, 10)
                    assertEquals(lt.scoreDocs.map { it.doc }, kt.scoreDocs.map { it.docId }, "$label docs")
                    for (i in lt.scoreDocs.indices) {
                        assertTrue(abs(lt.scoreDocs[i].score - kt.scoreDocs[i].score) < 1e-5, "$label score[$i]")
                    }
                }
            }
        }

        // Delete a child doc so parent is live while child is deleted -> both CheckJoinIndex throw
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            w.deleteDocuments(Term("id", "c0"))
            w.commit()
        }
        val deletedDir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(deletedDir).asStoreReader().use { kr ->
                assertFailsWith<IllegalStateException> {
                    LCheckJoinIndex.check(lr, QueryBitSetProducer(LTermQuery(Term("type", "parent"))))
                }
                assertFailsWith<IllegalStateException> {
                    CheckJoinIndex.check(IndexSearcher(kr), TermQuery("type", "parent"))
                }
            }
        }
    }

    @Test
    fun stringDocValuesReaderStateMatchesLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig()).use { w ->
            fun add(id: String, body: String, vararg tags: String) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                for (t in tags) add(SortedSetDocValuesField("tags", BytesRef(t)))
            }
            w.addDocument(add("0", "red green red", "a", "b"))
            w.addDocument(add("1", "blue green", "b"))
            w.commit()
            w.addDocument(add("2", "red yellow yellow", "a", "c"))
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)
                val lState = LStringDocValuesReaderState(lr, "tags")
                val kState = StringDocValuesReaderState(kr, "tags")

                val lAll = LStringValueFacetCounts(lState)
                val kAll = StringValueFacetCounts(kState)
                assertEquals(
                    lAll.getTopChildren(10, "tags").labelValues.map { it.label to it.value.toInt() },
                    kAll.topChildren(10, "tags").labelValues.map { it.label to it.value },
                )
                assertEquals(
                    lAll.getAllChildren("tags").labelValues.map { it.label to it.value.toInt() },
                    kAll.allChildren("tags").labelValues.map { it.label to it.value },
                )

                val fc = FacetsCollector()
                ls.search(LTermQuery(Term("body", "red")), fc)
                val lSub = LStringValueFacetCounts(lState, fc)
                val kSub = StringValueFacetCounts(kState, ks, TermQuery("body", "red"))
                assertEquals(
                    lSub.getTopChildren(10, "tags").labelValues.map { it.label to it.value.toInt() },
                    kSub.topChildren(10, "tags").labelValues.map { it.label to it.value },
                )
                assertEquals(lSub.getSpecificValue("tags", "b").toInt(), kSub.specificValue("tags", "b"))
                assertEquals(lSub.getSpecificValue("tags", "missing").toInt(), kSub.specificValue("tags", "missing"))
            }
        }
    }
}
