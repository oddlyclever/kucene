package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** Field-sorted searches report scores as Lucene 10.6's `search(Query, int, Sort, boolean)` and `searchAfter` do. */
class LuceneSortedSearchScoresParityTest {
    @Test
    fun sortedHitsCarryScoresOnlyWhenAskedOrSortedByScore() {
        val l = ByteBuffersDirectory()
        val k = ByteArrayDirectory()
        val texts = listOf("a b a", "a", "b a a a", "a c", "a a")
        org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig(object : org.apache.lucene.analysis.Analyzer() { override fun createComponents(f: String) = TokenStreamComponents(org.apache.lucene.analysis.standard.StandardTokenizer()) })).use { w ->
            texts.forEachIndexed { i, t -> w.addDocument(Document().apply { add(TextField("body", t, Field.Store.NO)); add(NumericDocValuesField("n", (10 - i).toLong())) }) }
        }
        Lucene10IndexWriter(k).use { w ->
            texts.forEachIndexed { i, t ->
                w.addDocument(Lucene10Document(listOf(
                    IndexableField.Indexed("body", t.split(" ").mapIndexed { p, tok -> TokenOccurrence(tok.encodeToByteArray(), p) }),
                    IndexableField.DocValue.numeric("n", (10 - i).toLong()),
                )))
            }
            w.commit()
        }
        val lSearcher = org.apache.lucene.search.IndexSearcher(org.apache.lucene.index.DirectoryReader.open(l))
        val kSearcher = IndexSearcher(Lucene10IndexReader.open(k).asStoreReader())
        val lq = org.apache.lucene.search.TermQuery(LTerm("body", "a"))
        val kq = TermQuery("body", "a")
        val sorts = listOf(
            org.apache.lucene.search.Sort(org.apache.lucene.search.SortField("n", org.apache.lucene.search.SortField.Type.LONG)) to Sort(listOf(SortField.Numeric("n"))),
            org.apache.lucene.search.Sort(org.apache.lucene.search.SortField.FIELD_SCORE) to Sort(listOf(SortField.Score())),
        )
        for ((ls, ks) in sorts) for (doDocScores in listOf(false, true)) {
            val lt = lSearcher.search(lq, 3, ls, doDocScores)
            val kt = kSearcher.search(kq, 3, ks, doDocScores)
            assertEquals(lt.scoreDocs.map { it.doc }, kt.fieldDocs.map { it.docId }, "$ks $doDocScores docs")
            assertEquals(lt.scoreDocs.map { it.score }, kt.fieldDocs.map { it.score }, "$ks $doDocScores scores")
            val lAfter = lSearcher.searchAfter(lt.scoreDocs[1], lq, 3, ls, doDocScores)
            val kAfter = kSearcher.searchAfter(kt.fieldDocs[1], kq, 3, ks, doDocScores)
            assertEquals(lAfter.scoreDocs.map { it.doc }, kAfter.fieldDocs.map { it.docId }, "$ks $doDocScores after docs")
            assertEquals(lAfter.scoreDocs.map { it.score }, kAfter.fieldDocs.map { it.score }, "$ks $doDocScores after scores")
        }
        assertEquals(lSearcher.termStatistics(LTerm("body", "a"), 4, 9L).docFreq(), kSearcher.termStatistics("body", "a", 4, 9L).docFreq)
    }
}
