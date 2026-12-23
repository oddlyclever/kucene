package com.oddlyclever.kucene.lucene

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.compat.lucene10.open
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DirectoryReader
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** Lucene-shaped code written against the aliases finds and orders the same hits as the same code against Lucene 10.6. */
class LuceneAliasesParityTest {
    @Test
    fun aliasedTermsQueriesAndSortsMatchLucene() {
        val l = ByteBuffersDirectory()
        val colors = listOf("red", "blue", "red", "green", "red", "blue")
        org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig()).use { w ->
            colors.forEachIndexed { i, c ->
                w.addDocument(Document().apply {
                    add(StringField("color", c, Field.Store.NO))
                    add(NumericDocValuesField("price", ((i * 7) % 5).toLong()))
                    add(SortedDocValuesField("name", org.apache.lucene.util.BytesRef("n${(i * 3) % 6}")))
                })
            }
        }
        // Kucene reads the same index files.
        val k = ByteArrayDirectory()
        for (name in l.listAll()) {
            val bytes = l.openInput(name, org.apache.lucene.store.IOContext.DEFAULT).use { ByteArray(it.length().toInt()).also { b -> it.readBytes(b, 0, b.size) } }
            k.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val lSearcher = org.apache.lucene.search.IndexSearcher(org.apache.lucene.index.DirectoryReader.open(l))
        val kSearcher = IndexSearcher(DirectoryReader.open(k))
        val cases = listOf(
            org.apache.lucene.search.Sort(org.apache.lucene.search.SortField("price", org.apache.lucene.search.SortField.Type.LONG, true)) to
                Sort(SortField("price", SortField.Type.LONG, true)),
            org.apache.lucene.search.Sort(org.apache.lucene.search.SortField("name", org.apache.lucene.search.SortField.Type.STRING)) to
                Sort(SortField("name", SortField.Type.STRING)),
            org.apache.lucene.search.Sort.INDEXORDER to Sort.INDEXORDER,
        )
        for ((ls, ks) in cases) {
            val lHits = lSearcher.search(org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("color", "red")), 10, ls)
            val kHits = kSearcher.searchFieldDocs(TermQuery(Term("color", "red")), 10, ks)
            assertEquals(lHits.scoreDocs.map { it.doc }, kHits.fieldDocs.map { it.docId }, "$ks")
        }
        assertEquals(
            lSearcher.count(org.apache.lucene.search.PrefixQuery(org.apache.lucene.index.Term("color", "r"))),
            kSearcher.count(PrefixQuery(Term("color", "r"))),
        )
        assertEquals(
            lSearcher.count(org.apache.lucene.search.WildcardQuery(org.apache.lucene.index.Term("color", "?re*"))),
            kSearcher.count(WildcardQuery(Term("color", "?re*"))),
        )
        assertEquals(org.apache.lucene.index.Term("f", "abc").compareTo(org.apache.lucene.index.Term("f", "abd")).coerceIn(-1, 1), Term("f", "abc").compareTo(Term("f", "abd")).coerceIn(-1, 1))
    }
}
