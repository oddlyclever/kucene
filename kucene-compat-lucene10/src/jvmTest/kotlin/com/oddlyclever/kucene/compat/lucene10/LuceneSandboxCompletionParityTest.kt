package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.LongPoint
import com.oddlyclever.kucene.LongPointRange
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.MultiRangeQuery
import com.oddlyclever.kucene.PayloadSpanCollector
import com.oddlyclever.kucene.PayloadSpanUtil
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.QueryLeafProfilerBreakdown
import com.oddlyclever.kucene.SortedNumericDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedSetDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.LongPoint as LuceneLongPoint
import org.apache.lucene.document.SortedNumericDocValuesField as LuceneSortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField as LuceneSortedSetDocValuesField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.payloads.PayloadSpanUtil as LucenePayloadSpanUtil
import org.apache.lucene.queries.spans.SpanNearQuery as LuceneSpanNearQuery
import org.apache.lucene.queries.spans.SpanTermQuery as LuceneSpanTermQuery
import org.apache.lucene.sandbox.document.LongPointMultiRangeBuilder as LuceneLongPointMultiRangeBuilder
import org.apache.lucene.sandbox.search.DocValuesMultiRangeQuery as LuceneDocValuesMultiRangeQuery
import org.apache.lucene.sandbox.search.QueryLeafProfilerBreakdown as LuceneQueryLeafProfilerBreakdown
import org.apache.lucene.sandbox.search.QueryProfilerTimingType as LuceneQueryProfilerTimingType
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneSandboxCompletionParityTest {

    private class TestPointMultiRangeQuery(
        field: String,
        clauses: List<RangeClause>,
    ) : MultiRangeQuery(field, numDims = 1, bytesPerDim = Long.SIZE_BYTES, clauses = clauses) {
        class LongBuilder(field: String) : Builder(field, bytesPerDim = Long.SIZE_BYTES, numDims = 1) {
            fun add(min: Long, max: Long): LongBuilder {
                add(LongPoint.pack(min), LongPoint.pack(max))
                return this
            }

            override fun build(): Query =
                if (clauses.isEmpty()) MatchNoDocsQuery else TestPointMultiRangeQuery(field, clauses)
        }
    }

    private fun payloadTokenStream(tokens: List<Pair<String, ByteArray?>>): TokenStream =
        object : TokenStream() {
            private val termAttr = addAttribute(CharTermAttribute::class.java)
            private val payloadAttr = addAttribute(PayloadAttribute::class.java)
            private var idx = -1

            override fun incrementToken(): Boolean {
                clearAttributes()
                if (++idx >= tokens.size) return false
                val (term, pl) = tokens[idx]
                termAttr.append(term)
                if (pl != null) payloadAttr.payload = BytesRef(pl)
                return true
            }

            override fun reset() {
                idx = -1
            }
        }

    @Test
    fun multiRangeQueriesAndDocValuesMultiRangeQueriesMatchLucene106() {
        val tempDir = Files.createTempDirectory("kucene-sandbox-multirange")
        try {
            FSDirectory.open(tempDir).use { dir ->
                IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                    fun addDoc(id: String, pt: Long, nums: List<Long>, tags: List<String>) {
                        w.addDocument(LuceneDocument().apply {
                            add(LuceneStringField("id", id, LuceneField.Store.YES))
                            add(LuceneLongPoint("pt", pt))
                            for (n in nums) add(LuceneSortedNumericDocValuesField("num", n))
                            for (t in tags) add(LuceneSortedSetDocValuesField("tag", BytesRef(t)))
                        })
                    }
                    addDoc("0", 12L, listOf(5L, 12L), listOf("alpha", "car"))
                    addDoc("1", 55L, listOf(55L), listOf("zebra"))
                    addDoc("2", 30L, listOf(29L, 31L), listOf("mid"))
                    addDoc("3", 100L, listOf(99L), listOf("cat"))
                    addDoc("4", 19L, listOf(18L), listOf("bus"))
                }
            }

            FSDirectory.open(tempDir).use { lDir ->
                MMapDirectory(tempDir).use { kDir ->
                    DirectoryReader.open(lDir).use { lr ->
                        Lucene10IndexReader.open(kDir).use { kr ->
                            val ls = LuceneIndexSearcher(lr)
                            val ks = KuceneIndexSearcher(kr.asStoreReader())

                            // 1. MultiRangeQuery (packed points)
                            val lPtQ = LuceneLongPointMultiRangeBuilder("pt", 1).apply {
                                add(longArrayOf(10L), longArrayOf(20L))
                                add(longArrayOf(50L), longArrayOf(60L))
                            }.build()
                            val kPtQ = TestPointMultiRangeQuery.LongBuilder("pt")
                                .add(10L, 20L)
                                .add(50L, 60L)
                                .build()
                            assertEquals(
                                ls.search(lPtQ, 10).scoreDocs.map { it.doc to it.score.toDouble() },
                                ks.search(kPtQ, 10).scoreDocs.map { it.docId to it.score.toDouble() },
                            )

                            // 2. SortedNumericDocValuesMultiRangeQuery
                            val lNumQ = LuceneDocValuesMultiRangeQuery.SortedNumericStabbingBuilder("num").apply {
                                add(10L, 15L)
                                add(14L, 20L)
                                add(55L, 55L)
                                add(99L, 50L) // inverted
                            }.build()
                            val kNumQ = SortedNumericDocValuesMultiRangeQuery(
                                "num",
                                listOf(
                                    LongPointRange(10L, 15L),
                                    LongPointRange(14L, 20L),
                                    LongPointRange(55L, 55L),
                                ),
                            )
                            assertEquals(
                                ls.search(lNumQ, 10).scoreDocs.map { it.doc to it.score.toDouble() },
                                ks.search(kNumQ, 10).scoreDocs.map { it.docId to it.score.toDouble() },
                            )

                            // 3. SortedSetDocValuesMultiRangeQuery
                            val lSetQ = LuceneDocValuesMultiRangeQuery.SortedSetStabbingBuilder("tag").apply {
                                add(BytesRef("bus"), BytesRef("cat"))
                                add(BytesRef("z"), BytesRef("a")) // inverted
                                add(BytesRef("zebra"), BytesRef("zzzz"))
                            }.build()
                            val kSetQ = SortedSetDocValuesMultiRangeQuery(
                                "tag",
                                listOf("bus" to "cat", "z" to "a", "zebra" to "zzzz"),
                            )
                            assertEquals(
                                ls.search(lSetQ, 10).scoreDocs.map { it.doc to it.score.toDouble() },
                                ks.search(kSetQ, 10).scoreDocs.map { it.docId to it.score.toDouble() },
                            )
                        }
                    }
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun queryLeafProfilerBreakdownAndPayloadSpanCollectorMatchLucene106() {
        // 1. Breakdown map keys parity
        val lBreakdown = LuceneQueryLeafProfilerBreakdown()
        val kBreakdown = QueryLeafProfilerBreakdown()
        kBreakdown.getTimer(com.oddlyclever.kucene.QueryProfilerTimingType.BUILD_SCORER).start()
        kBreakdown.getTimer(com.oddlyclever.kucene.QueryProfilerTimingType.BUILD_SCORER).stop()
        assertEquals(0L, lBreakdown.toTotalTime())
        assertEquals(lBreakdown.toBreakdownMap().keys, kBreakdown.toBreakdownMap().keys)
        assertEquals(1L, kBreakdown.toBreakdownMap()["build_scorer_count"])
        assertTrue(kBreakdown.toTotalTime() >= 0L)

        // 2. PayloadSpanUtil + PayloadSpanCollector over Lucene-written index with payloads
        val tempDir = Files.createTempDirectory("kucene-payload-collector")
        try {
            FSDirectory.open(tempDir).use { dir ->
                IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                    w.addDocument(LuceneDocument().apply {
                        add(LuceneTextField("f", payloadTokenStream(listOf("quick" to byteArrayOf(1, 2), "brown" to byteArrayOf(3)))))
                    })
                    w.addDocument(LuceneDocument().apply {
                        add(LuceneTextField("f", payloadTokenStream(listOf("quick" to byteArrayOf(4), "slow" to byteArrayOf(5), "brown" to byteArrayOf(6)))))
                    })
                }
            }
            FSDirectory.open(tempDir).use { lDir ->
                MMapDirectory(tempDir).use { kDir ->
                    DirectoryReader.open(lDir).use { lr ->
                        Lucene10IndexReader.open(kDir).use { kr ->
                            val lPayloads = LucenePayloadSpanUtil(lr.context).getPayloadsForQuery(
                                LuceneSpanNearQuery(
                                    arrayOf(
                                        LuceneSpanTermQuery(Term("f", "quick")),
                                        LuceneSpanTermQuery(Term("f", "brown")),
                                    ),
                                    0,
                                    true,
                                ),
                            )
                            val collector = PayloadSpanCollector()
                            PayloadSpanUtil(kr.asStoreReader()).collectPayloads(
                                SpanNearQuery(
                                    listOf(SpanTermQuery("f", "quick"), SpanTermQuery("f", "brown")),
                                    slop = 0,
                                    inOrder = true,
                                ),
                                collector,
                            )
                            val kPayloads = collector.getPayloads()
                            assertEquals(lPayloads.size, kPayloads.size)
                            val sortBytes: (ByteArray) -> String = { it.joinToString(",") }
                            val lSorted = lPayloads.sortedBy(sortBytes)
                            val kSorted = kPayloads.sortedBy(sortBytes)
                            for (i in lSorted.indices) {
                                assertContentEquals(lSorted[i], kSorted[i])
                            }
                        }
                    }
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
