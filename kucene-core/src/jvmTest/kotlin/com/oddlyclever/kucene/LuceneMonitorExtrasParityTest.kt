package com.oddlyclever.kucene

import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDoc
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.monitor.HighlightsMatch as LuceneHighlightsMatch
import org.apache.lucene.monitor.Monitor as LuceneMonitor
import org.apache.lucene.monitor.MonitorQuery as LuceneMonitorQuery
import org.apache.lucene.monitor.TermWeightor as LuceneTermWeightor
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.SortRescorer as LuceneSortRescorer
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMonitorExtrasParityTest {
    @Test
    fun highlightsMatchNegateAndSortRescorerMatchLucene10() {
        // 1. HighlightsMatch & TermWeightor.negate parity
        LuceneMonitor(StandardAnalyzer()).use { lm ->
            Monitor(StandardAnalyzer).use { km ->
                lm.register(
                    LuceneMonitorQuery("q1", LuceneTermQuery(Term("body", "quick"))),
                    LuceneMonitorQuery("q2", LucenePhraseQuery("body", "brown", "fox")),
                )
                km.register(
                    MonitorQuery("q1", TermQuery("body", "quick")),
                    MonitorQuery("q2", PhraseQuery("body", listOf("brown", "fox"))),
                )
                val text = "The quick brown fox jumps over the quick brown dog"
                val lDoc = LuceneDoc().apply { add(LuceneTextField("body", text, LuceneField.Store.YES)) }
                val kDoc = Document(listOf(TextField("body", text, stored = true)))

                val lr = lm.match(lDoc, LuceneHighlightsMatch.MATCHER)
                val kr = km.match(kDoc, HighlightsMatch.MATCHER)
                assertEquals(lr.matchCount, kr.matchCount)
                for (qId in listOf("q1", "q2")) {
                    val lMatch = lr.matches(qId)!!
                    val kMatch = kr.matches(qId)!!
                    assertEquals(lMatch.hitCount, kMatch.hitCount, "hitCount $qId")
                    assertEquals(lMatch.fields, kMatch.fields, "fields $qId")
                    val lHits = lMatch.getHits("body").map { it.toString() }
                    val kHits = kMatch.getHits("body").map { it.toString() }
                    assertEquals(lHits, kHits, "hits $qId")
                }
            }
        }

        val lTw = LuceneTermWeightor.DEFAULT
        val kTw = TermWeightor.DEFAULT
        for (term in listOf("a", "fox", "elephant", "extraordinary")) {
            val lw = lTw.applyAsDouble(Term("body", term))
            val kw = kTw.weight("body", term)
            assertTrue(abs(lw - kw) < 1e-12, "weight($term): $lw vs $kw")
            assertTrue(kTw.negate(kw) >= TermWeightor.MIN_NEGATED_WEIGHT)
        }

        // 2. SortRescorer parity
        val luceneDir = ByteBuffersDirectory()
        val kIndex = InMemoryIndex(StandardAnalyzer)
        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { w ->
            val items = listOf(
                Triple("0", "lucene search", 20L),
                Triple("1", "lucene", 90L),
                Triple("2", "lucene lucene search", 45L),
            )
            for ((id, body, rank) in items) {
                w.addDocument(
                    LuceneDoc().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(LuceneTextField("body", body, LuceneField.Store.NO))
                        add(LuceneNumericDocValuesField("rank", rank))
                    },
                )
                kIndex.addDocument(
                    Document(
                        listOf(
                            StringField("id", id, stored = true),
                            TextField("body", body),
                            NumericDocValuesField("rank", rank),
                        ),
                    ),
                )
            }
            w.commit()
        }

        DirectoryReader.open(luceneDir).use { lr ->
            val ls = LuceneSearcher(lr)
            val ks = IndexSearcher(kIndex.asReader())
            val lFirst = ls.search(LuceneTermQuery(Term("body", "lucene")), 10)
            val kFirst = ks.search(TermQuery("body", "lucene"), 10)

            val lRescored = LuceneSortRescorer(LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG, true)))
                .rescore(ls, lFirst, 3)
            val kRescored = SortRescorer(Sort.of(SortField.Numeric("rank", reverse = true)))
                .rescore(ks, kFirst, 3)

            assertEquals(lRescored.scoreDocs.size, kRescored.scoreDocs.size)
            for (i in lRescored.scoreDocs.indices) {
                assertEquals(
                    lr.storedFields().document(lRescored.scoreDocs[i].doc).get("id"),
                    ks.storedDocument(kRescored.scoreDocs[i].docId).fields.first { it.name == "id" }.value,
                )
                assertTrue(abs(lRescored.scoreDocs[i].score.toDouble() - kRescored.scoreDocs[i].score) < 1e-5)
            }
        }
    }
}
