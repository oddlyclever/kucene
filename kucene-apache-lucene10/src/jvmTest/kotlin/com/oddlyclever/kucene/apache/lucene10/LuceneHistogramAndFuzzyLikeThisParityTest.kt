package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.FuzzyLikeThisQuery as KuceneFuzzyLikeThisQuery
import com.oddlyclever.kucene.HistogramCollectorManager as KuceneHistogramCollectorManager
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery as KuceneMatchAllDocsQuery
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.sandbox.facet.plain.histograms.HistogramCollectorManager as LuceneHistogramCollectorManager
import org.apache.lucene.sandbox.queries.FuzzyLikeThisQuery as LuceneFuzzyLikeThisQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneHistogramAndFuzzyLikeThisParityTest {

    private fun buildFixture(dir: Path) {
        fun addDoc(writer: IndexWriter, id: String, body: String, tag: String, price: Long, prices: List<Long>) {
            val doc = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                add(StringField("tag", tag, Field.Store.NO))
                add(NumericDocValuesField("price", price))
                for (p in prices) add(SortedNumericDocValuesField("prices", p))
            }
            writer.addDocument(doc)
        }

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                addDoc(writer, "d0", "search engine lucene analyzer", "a", -15L, listOf(-15L, -11L))
                addDoc(writer, "d1", "saerch engne kucene tokenize", "a", 5L, listOf(5L, 8L))
                addDoc(writer, "d_del", "deleted search document", "a", 99L, listOf(99L))
                writer.commit()

                addDoc(writer, "d2", "serch engeen lucne filter", "b", 12L, listOf(12L, 25L))
                addDoc(writer, "d3", "unrelated banana orange", "a", 22L, listOf(22L, 29L))
                writer.commit()

                writer.deleteDocuments(Term("id", "d_del"))
                writer.commit()
            }
        }
    }

    @Test
    fun histogramCollectorManagerAndFuzzyLikeThisQueryMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_hist_flt_parity")
        try {
            buildFixture(dir)
            FSDirectory.open(dir).use { lDir ->
                DirectoryReader.open(lDir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                        val lSearcher = LuceneIndexSearcher(lReader)
                        val kSearcher = KuceneIndexSearcher(kBase.asStoreReader())

                        fun toMap(m: org.apache.lucene.internal.hppc.LongIntHashMap): Map<Long, Int> {
                            val out = LinkedHashMap<Long, Int>()
                            for (c in m) out[c.key] = c.value
                            return out
                        }

                        // Single-valued MatchAll
                        val lSingle = toMap(lSearcher.search(LuceneMatchAllDocsQuery(), LuceneHistogramCollectorManager("price", 10L)))
                        val kSingle = kSearcher.search(KuceneMatchAllDocsQuery, KuceneHistogramCollectorManager("price", 10L))
                        assertEquals(lSingle, kSingle)

                        // Multi-valued filtered by TermQuery
                        val lMulti = toMap(lSearcher.search(LuceneTermQuery(Term("tag", "a")), LuceneHistogramCollectorManager("prices", 10L)))
                        val kMulti = kSearcher.search(KuceneTermQuery("tag", "a"), KuceneHistogramCollectorManager("prices", 10L))
                        assertEquals(lMulti, kMulti)

                        // Missing field returns empty map
                        assertEquals(
                            toMap(lSearcher.search(LuceneMatchAllDocsQuery(), LuceneHistogramCollectorManager("missing", 10L))),
                            kSearcher.search(KuceneMatchAllDocsQuery, KuceneHistogramCollectorManager("missing", 10L)),
                        )

                        // Non-numeric field throws IllegalStateException in both
                        assertFailsWith<IllegalStateException> {
                            lSearcher.search(LuceneMatchAllDocsQuery(), LuceneHistogramCollectorManager("tag", 10L))
                        }
                        assertFailsWith<IllegalStateException> {
                            kSearcher.search(KuceneMatchAllDocsQuery, KuceneHistogramCollectorManager("tag", 10L))
                        }

                        // maxBuckets exceeded throws IllegalStateException in both
                        assertFailsWith<IllegalStateException> {
                            lSearcher.search(LuceneMatchAllDocsQuery(), LuceneHistogramCollectorManager("price", 10L, 2))
                        }
                        assertFailsWith<IllegalStateException> {
                            kSearcher.search(KuceneMatchAllDocsQuery, KuceneHistogramCollectorManager("price", 10L, 2))
                        }

                        // FuzzyLikeThisQuery (ignoreTF=true -> exact IDF + edit similarity score parity!)
                        val lFlt = LuceneFuzzyLikeThisQuery(10, StandardAnalyzer()).apply {
                            isIgnoreTF = true
                            addTerms("search engine lucene", "body", 2f, 1)
                        }
                        val kFlt = KuceneFuzzyLikeThisQuery(10).apply {
                            ignoreTF = true
                            addTerms("search engine lucene", "body", 2f, 1)
                        }
                        val lHits = lSearcher.search(lFlt, 10)
                        val kHits = kSearcher.search(kFlt, 10)
                        assertEquals(
                            lHits.scoreDocs.map { it.doc to it.score },
                            kHits.scoreDocs.map { it.docId to it.score.toFloat() },
                        )
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
