package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.DocValuesStats
import com.oddlyclever.kucene.DocValuesStatsCollector
import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.ExitableIndexReader
import com.oddlyclever.kucene.ExitingReaderException
import com.oddlyclever.kucene.FunctionQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.QueryTimeoutImpl
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.SortedDocValuesRangeQuery
import com.oddlyclever.kucene.SortedDocValuesSetQuery
import com.oddlyclever.kucene.SortedSetSelector
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.index.FilterIndexReader
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.Terms
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FloatDocValuesField as LFloatDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField as LSortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.ExitableDirectoryReader as LExitableDirectoryReader
import org.apache.lucene.index.FilterLeafReader as LFilterLeafReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.QueryTimeoutImpl as LQueryTimeoutImpl
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.misc.search.DocValuesStats as LDocValuesStats
import org.apache.lucene.misc.search.DocValuesStatsCollector as LDocValuesStatsCollector
import org.apache.lucene.queries.function.FunctionQuery as LFunctionQuery
import org.apache.lucene.queries.function.valuesource.FloatFieldSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortedSetSelector as LSortedSetSelector
import org.apache.lucene.search.SortedSetSortField as LSortedSetSortField
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneFilterExitableAndDocValuesParityTest {

    @Test
    fun filterExitableReadersFloatAndSortedSetDocValuesMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(2)).use { w ->
            fun add(id: String, body: String, hidden: String, rating: Float?, tags: List<String>) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                add(TextField("hidden", hidden, Field.Store.NO))
                if (rating != null) add(LFloatDocValuesField("rating", rating))
                for (t in tags) add(LSortedSetDocValuesField("tags", BytesRef(t)))
            }
            w.addDocument(add("d0", "kotlin search", "secret", 1.5f, listOf("beta", "alpha")))
            w.addDocument(add("d1", "kotlin lucene", "secret", 4.25f, listOf("gamma", "alpha")))
            w.addDocument(add("d2", "kotlin engine", "secret", -2.5f, listOf("delta")))
            w.addDocument(add("d3", "other", "secret", null, emptyList()))
            w.commit()
        }

        val kDir = lucene.toKucene()
        DirectoryReader.open(lucene).use { lReader ->
            Lucene10IndexReader.open(kDir).use { l10Reader ->
                val kBase = l10Reader.asStoreReader()
                val ls = LuceneSearcher(lReader)
                val ks = IndexSearcher(kBase)

                // 1. FloatDocValuesField + DoubleValuesSource.fromFloatField parity
                val lFunc = ls.search(LFunctionQuery(FloatFieldSource("rating")), 4)
                val kFunc = ks.search(FunctionQuery(DoubleValuesSource.fromFloatField("rating")), 4)
                assertEquals(
                    lFunc.scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kFunc.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )
                for (i in lFunc.scoreDocs.indices) {
                    assertTrue(abs(lFunc.scoreDocs[i].score.toDouble() - kFunc.scoreDocs[i].score) < 1e-6)
                }

                // 2. SortedSetDocValuesField: set query, range query, SortedSetSortField, DocValuesStats
                val lSet = ls.search(
                    LSortedSetDocValuesField.newSlowSetQuery("tags", listOf(BytesRef("alpha"), BytesRef("delta"))),
                    10,
                    LSort.INDEXORDER,
                )
                val kSet = ks.search(SortedDocValuesSetQuery("tags", "alpha", "delta"), 10, Sort.INDEXORDER)
                assertEquals(
                    lSet.scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kSet.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )

                val lRange = ls.search(
                    LSortedSetDocValuesField.newSlowRangeQuery("tags", BytesRef("alpha"), BytesRef("gamma"), true, false),
                    10,
                    LSort.INDEXORDER,
                )
                val kRange = ks.search(SortedDocValuesRangeQuery("tags", "alpha", "gamma", true, false), 10, Sort.INDEXORDER)
                assertEquals(
                    lRange.scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kRange.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )

                val lSorted = ls.search(
                    LMatchAllDocsQuery.INSTANCE,
                    10,
                    LSort(
                        LSortedSetSortField("tags", false, LSortedSetSelector.Type.MAX).apply {
                            missingValue = LSortField_STRING_LAST
                        },
                    ),
                )
                val kSorted = ks.search(
                    MatchAllDocsQuery,
                    10,
                    Sort.of(SortField.SortedSet("tags", selector = SortedSetSelector.Max, missingLast = true)),
                )
                assertEquals(
                    lSorted.scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kSorted.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )

                val lStats = object : LDocValuesStats.SortedSetDocValuesStats("tags") {}
                ls.search(LMatchAllDocsQuery.INSTANCE, LDocValuesStatsCollector(lStats))
                val kStats = DocValuesStatsCollector.collect(ks, MatchAllDocsQuery, DocValuesStats.SortedSetDocValuesStats("tags"))
                assertEquals(lStats.count(), kStats.count)
                assertEquals(lStats.missing(), kStats.missing)
                assertEquals(lStats.min().utf8ToString(), kStats.min)
                assertEquals(lStats.max().utf8ToString(), kStats.max)

                // 3. FilterLeafReader field masking parity
                val kFiltered = FilterIndexReader(kBase) { leaf ->
                    object : FilterLeafReader(leaf) {
                        override fun terms(field: String): Terms? =
                            if (field == "hidden") null else super.terms(field)
                    }
                }
                val lFilteredSearcher = LuceneSearcher(
                    lReader.leaves().first().reader().let { lr ->
                        object : LFilterLeafReader(lr) {
                            override fun terms(field: String?) = if (field == "hidden") null else super.terms(field)
                            override fun getCoreCacheHelper() = lr.coreCacheHelper
                            override fun getReaderCacheHelper() = lr.readerCacheHelper
                        }
                    },
                )
                assertEquals(0, lFilteredSearcher.count(LTermQuery(LTerm("hidden", "secret"))))
                assertEquals(0, IndexSearcher(kFiltered).count(TermQuery("hidden", "secret")))
                assertEquals(3, IndexSearcher(kFiltered).count(TermQuery("body", "kotlin")))

                // 4. ExitableIndexReader vs Lucene ExitableDirectoryReader parity
                val lExitable = LExitableDirectoryReader.wrap(lReader, LQueryTimeoutImpl(0L))
                val kExitable = ExitableIndexReader.wrap(kBase, QueryTimeoutImpl(0L))
                assertFailsWith<LExitableDirectoryReader.ExitingReaderException> {
                    LuceneSearcher(lExitable).search(LTermQuery(LTerm("body", "kotlin")), 10)
                }
                assertFailsWith<ExitingReaderException> {
                    IndexSearcher(kExitable).search(TermQuery("body", "kotlin"), 10)
                }
            }
        }
    }

    private companion object {
        val LSortField_STRING_LAST: Any = org.apache.lucene.search.SortField.STRING_LAST
    }
}
