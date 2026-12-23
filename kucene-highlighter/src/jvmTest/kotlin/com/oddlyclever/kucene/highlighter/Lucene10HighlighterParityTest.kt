package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.compat.lucene10.IndexableField
import com.oddlyclever.kucene.compat.lucene10.Lucene10Document
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexReader
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexWriter
import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexWriterConfig
import com.oddlyclever.kucene.compat.lucene10.Term
import com.oddlyclever.kucene.compat.lucene10.TokenOccurrence
import com.oddlyclever.kucene.compat.lucene10.asStoreReader
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.DisjunctionMaxQuery as LuceneDisjunctionMaxQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.RegexpQuery as LuceneRegexpQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.search.highlight.Highlighter as LuceneHighlighter
import org.apache.lucene.search.highlight.NullFragmenter
import org.apache.lucene.search.highlight.QueryScorer
import org.apache.lucene.search.highlight.SimpleHTMLFormatter
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Lucene10HighlighterParityTest {
    @Test
    fun highlighterOverLucene10AsStoreReaderMatchesLucene106() {
        val docs = listOf(
            "doc-00" to "Socket timeout occurred during connection pool startup.\nRetry loop engaged after backoff.",
            "doc-01" to "Connection recovery completed cleanly.\nReconnect timer was reset after handshake.",
            "doc-02" to "Cache flush succeeded before checkpoint.\nSocket queue remained healthy.",
            "doc-03" to "Socket timeout persisted across three attempts.\nDeprecated legacy connection handler aborted.",
            "doc-04" to "Reconnect worker throttled due to backpressure.\nTimeout counter exceeded warning threshold.",
            "doc-05" to "Database cache recovery finished quickly.\nNo socket timeout was observed on replica.",
            "doc-06" to "Deleted staging node reported connection timeout.\nShould be absent after deletion.",
            "doc-07" to "Pipeline flush cleared pending buffers.\nSocket connection stayed open without retry.",
            "doc-08" to "Recovery agent replayed WAL frames.\nTimeout and retry counters stayed nominal.",
            "doc-09" to "Socket timeout on idle keepalive connection.\nRetry succeeded within 20 milliseconds.",
            "doc-10" to "Reconnect listener bound on failover port.\nRecovery heartbeat arrived on schedule.",
            "doc-11" to "Manual cache invalidation triggered flush.\nConnection recovery took two cycles.",
            "doc-12" to "Deprecated timeout interceptor flagged in trace.\nSocket pool closed idle sockets.",
            "doc-13" to "Cluster coordinator logged connection retry.\nSocket read finished after reconnect.",
            "doc-14" to "Flush daemon compacted write-ahead segments.\nReplica recovery avoided full snapshot.",
            "doc-15" to "Deleted benchmark run showed cache pressure.\nShould never appear in live search results.",
            "doc-16" to "Deleted whole segment record alpha connection.\nSocket timeout synthetic row.",
            "doc-17" to "Deleted whole segment record beta recovery.\nReconnect synthetic row.",
            "doc-18" to "Deleted whole segment record gamma flush.\nCache synthetic row.",
            "doc-19" to "Deleted whole segment record delta retry.\nTimeout synthetic row.",
            "doc-20" to "Connection timeout during transient packet loss.\nRetry and reconnect restored throughput.",
            "doc-21" to "Primary socket accepted connection upgrade.\nNo flush stall occurred during handover.",
            "doc-22" to "Recovery monitor checked timeout histogram.\nCache hit ratio remained stable.",
            "doc-23" to "Reconnect backoff waited 50 milliseconds.\nConnection stabilized after socket reset.",
            "doc-24" to "Socket timeout recovered automatically.\nConnection pool logged clean retry metric.",
            "doc-25" to "Cache warm-up completed before flush.\nDeprecated flag ignored by parser.",
            "doc-26" to "Replica reconnect synchronized segment files.\nSocket timeout did not recur.",
            "doc-27" to "Heartbeat connection experienced brief timeout.\nRetry scheduled by event loop.",
        )
        val deletedIds = listOf("doc-06", "doc-15", "doc-16", "doc-17", "doc-18", "doc-19")

        // Write multi-segment Lucene 10.6 index with deletions (including deleted segment docs 16..19)
        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig(LuceneStandardAnalyzer()).setMaxBufferedDocs(8)).use { w ->
            for ((id, body) in docs) {
                w.addDocument(Document().apply {
                    add(StringField("id", id, Field.Store.YES))
                    add(TextField("body", body, Field.Store.YES))
                })
            }
            for (id in deletedIds) w.deleteDocuments(LuceneTerm("id", id))
            w.commit()
        }

        // Write identical multi-segment index via Lucene10IndexWriter with deletions
        val kuceneWrittenDir = ByteArrayDirectory()
        Lucene10IndexWriter(kuceneWrittenDir, Lucene10IndexWriterConfig(maxBufferedDocs = 8)).use { w ->
            for ((id, body) in docs) {
                val tokens = StandardAnalyzer.tokenize("body", body).map { t ->
                    TokenOccurrence(t.term.encodeToByteArray(), t.position, t.startOffset, t.endOffset)
                }
                w.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("id", id),
                            IndexableField.Stored("id", StoredValue.Text(id)),
                            IndexableField.Indexed("body", tokens),
                            IndexableField.Stored("body", StoredValue.Text(body)),
                        ),
                    ),
                )
            }
            w.deleteDocuments(*deletedIds.map { Term("id", it.encodeToByteArray()) }.toTypedArray())
            w.commit()
        }

        val luceneAsKuceneDir = ByteArrayDirectory().also { dst ->
            for (name in luceneDir.listAll()) {
                if (name == "write.lock") continue
                luceneDir.openInput(name, IOContext.READONCE).use { input ->
                    val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                    dst.createOutput(name).use { it.writeBytes(bytes) }
                }
            }
        }

        val queries: List<Triple<String, Query, org.apache.lucene.search.Query>> = listOf(
            Triple(
                "term_socket",
                TermQuery("body", "socket"),
                LuceneTermQuery(LuceneTerm("body", "socket")),
            ),
            Triple(
                "boolean_must_should_not_filter",
                BooleanQuery.of(
                    BooleanClause(TermQuery("body", "timeout"), Occur.Must),
                    BooleanClause(TermQuery("body", "retry"), Occur.Should),
                    BooleanClause(TermQuery("body", "deprecated"), Occur.MustNot),
                    BooleanClause(TermQuery("body", "connection"), Occur.Filter),
                ),
                LuceneBooleanQuery.Builder()
                    .add(LuceneTermQuery(LuceneTerm("body", "timeout")), LuceneBooleanClause.Occur.MUST)
                    .add(LuceneTermQuery(LuceneTerm("body", "retry")), LuceneBooleanClause.Occur.SHOULD)
                    .add(LuceneTermQuery(LuceneTerm("body", "deprecated")), LuceneBooleanClause.Occur.MUST_NOT)
                    .add(LuceneTermQuery(LuceneTerm("body", "connection")), LuceneBooleanClause.Occur.FILTER)
                    .build(),
            ),
            Triple(
                "phrase_exact",
                PhraseQuery("body", listOf("socket", "timeout"), slop = 0),
                LucenePhraseQuery.Builder()
                    .add(LuceneTerm("body", "socket"))
                    .add(LuceneTerm("body", "timeout"))
                    .build(),
            ),
            Triple(
                "phrase_slop2",
                PhraseQuery("body", listOf("timeout", "socket"), slop = 2),
                LucenePhraseQuery.Builder()
                    .setSlop(2)
                    .add(LuceneTerm("body", "timeout"))
                    .add(LuceneTerm("body", "socket"))
                    .build(),
            ),
            Triple(
                "boost_recovery",
                BoostQuery(TermQuery("body", "recovery"), 2.0f),
                LuceneBoostQuery(LuceneTermQuery(LuceneTerm("body", "recovery")), 2.0f),
            ),
            Triple(
                "prefix_reconn",
                PrefixQuery("body", "reconn"),
                LucenePrefixQuery(LuceneTerm("body", "reconn")),
            ),
            Triple(
                "wildcard_time",
                WildcardQuery("body", "time*t"),
                LuceneWildcardQuery(LuceneTerm("body", "time*t")),
            ),
            Triple(
                "dismax_cache_flush",
                DisjunctionMaxQuery(
                    listOf(TermQuery("body", "cache"), TermQuery("body", "flush")),
                    tieBreakerMultiplier = 0.1f,
                ),
                LuceneDisjunctionMaxQuery(
                    listOf(
                        LuceneTermQuery(LuceneTerm("body", "cache")),
                        LuceneTermQuery(LuceneTerm("body", "flush")),
                    ),
                    0.1f,
                ),
            ),
            Triple(
                "regexp_reconn_recov",
                RegexpQuery("body", "re(conn|cov).*"),
                LuceneRegexpQuery(LuceneTerm("body", "re(conn|cov).*")),
            ),
            Triple(
                "span_near_ordered_slop0",
                SpanNearQuery(
                    listOf(SpanTermQuery("body", "socket"), SpanTermQuery("body", "timeout")),
                    slop = 0,
                    inOrder = true,
                ),
                LucenePhraseQuery.Builder()
                    .add(LuceneTerm("body", "socket"))
                    .add(LuceneTerm("body", "timeout"))
                    .build(),
            ),
        )

        val kHighlighter = Highlighter(StandardAnalyzer)
        val kFragmenter = Highlighter(StandardAnalyzer, fragmentSize = 60)

        DirectoryReader.open(luceneDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val kuceneReaders = listOf(
                "lucene_written" to luceneAsKuceneDir,
                "kucene_written" to kuceneWrittenDir,
            )

            LuceneStandardAnalyzer().use { lAnalyzer ->
                for ((sourceLabel, dir) in kuceneReaders) {
                    Lucene10IndexReader.open(dir).asStoreReader().use { storeReader ->
                        val kSearcher = IndexSearcher(storeReader)
                        for ((name, kQuery, lQuery) in queries) {
                            val expectedHits = lSearcher.search(lQuery, docs.size)
                            val actualHits = kSearcher.search(kQuery, docs.size)

                            val expectedIds = expectedHits.scoreDocs.map {
                                lReader.storedFields().document(it.doc).get("id")
                            }
                            val actualById = actualHits.scoreDocs.associate { hit ->
                                val stored = kSearcher.storedDocument(hit.docId).fields
                                val id = (stored.first { it.name == "id" } as StoredField).value
                                val body = (stored.first { it.name == "body" } as StoredField).value
                                id to body
                            }

                            assertEquals(
                                expectedIds.toSet(),
                                actualById.keys,
                                "$sourceLabel [$name] matching doc IDs",
                            )
                            assertTrue(actualById.isNotEmpty(), "$sourceLabel [$name] expected at least 1 hit")

                            val scorer = QueryScorer(lQuery, lReader, "body")
                            val lHighlighter = LuceneHighlighter(SimpleHTMLFormatter("<b>", "</b>"), scorer).apply {
                                textFragmenter = NullFragmenter()
                            }

                            for ((id, body) in actualById) {
                                val expectedHtml = lHighlighter.getBestFragment(lAnalyzer, "body", body) ?: body
                                val actualHtml = kHighlighter.highlight("body", body, kQuery)
                                assertEquals(
                                    expectedHtml,
                                    actualHtml,
                                    "$sourceLabel [$name] doc=$id highlight parity",
                                )

                                val fragments = kFragmenter.bestFragments("body", body, kQuery, maxFragments = 2)
                                assertTrue(fragments.isNotEmpty(), "$sourceLabel [$name] doc=$id fragments non-empty")
                                var prevEnd = -1
                                for (frag in fragments) {
                                    assertTrue(frag.startOffset >= 0 && frag.startOffset < frag.endOffset)
                                    assertTrue(frag.endOffset <= body.length)
                                    assertTrue(frag.startOffset >= prevEnd, "fragments must not overlap")
                                    prevEnd = frag.endOffset
                                    assertTrue(frag.text.contains("<b>") && frag.text.contains("</b>"))
                                    assertTrue(frag.spans.isNotEmpty())
                                    for (span in frag.spans) {
                                        assertTrue(span.startOffset >= frag.startOffset && span.endOffset <= frag.endOffset)
                                        val expectedLine = body.substring(0, span.startOffset).count { it == '\n' } + 1
                                        assertEquals(expectedLine, span.lineNumber)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
