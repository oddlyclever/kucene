package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.WildcardQuery
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.PhraseQuery as LucenePhraseQuery
import org.apache.lucene.search.PrefixQuery as LucenePrefixQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.WildcardQuery as LuceneWildcardQuery
import org.apache.lucene.search.uhighlight.CustomSeparatorBreakIterator as LuceneCustomSeparatorBreakIterator
import org.apache.lucene.search.uhighlight.DefaultPassageFormatter as LuceneDefaultPassageFormatter
import org.apache.lucene.search.uhighlight.LengthGoalBreakIterator as LuceneLengthGoalBreakIterator
import org.apache.lucene.search.uhighlight.Passage as LucenePassage
import org.apache.lucene.search.uhighlight.PassageScorer as LucenePassageScorer
import org.apache.lucene.search.uhighlight.UnifiedHighlighter as LuceneUnifiedHighlighter
import org.apache.lucene.search.uhighlight.WholeBreakIterator as LuceneWholeBreakIterator
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import java.text.BreakIterator as JavaBreakIterator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneUnifiedHighlighterParityTest {
    @Test
    fun passageScorerAndFormatterMatchLucene106() {
        val kScorer = PassageScorer()
        val lScorer = LucenePassageScorer()

        for (len in listOf(40, 87, 220)) {
            for (freq in listOf(1, 3, 7)) {
                assertTrue(abs(lScorer.weight(len, freq) - kScorer.weight(len, freq)) <= 1e-6f)
                assertTrue(abs(lScorer.tf(freq, len) - kScorer.tf(freq, len)) <= 1e-6f)
            }
        }
        for (start in listOf(0, 12, 150)) {
            assertTrue(abs(lScorer.norm(start) - kScorer.norm(start)) <= 1e-6f)
        }

        val content = "First <tag> match alpha match. Middle filler words here. Tail beta & end."
        val kP1 = Passage().apply {
            startOffset = 0
            endOffset = 30
            addMatch(6, 11, "tag", 1)
            addMatch(12, 17, "match", 2)
            addMatch(15, 22, "match", 2)
        }
        val kP2 = Passage().apply {
            startOffset = 57
            endOffset = content.length
            addMatch(62, 66, "beta", 1)
        }

        val lP1 = LucenePassage().apply {
            setStartOffset(0)
            setEndOffset(30)
            addMatch(6, 11, BytesRef("tag"), 1)
            addMatch(12, 17, BytesRef("match"), 2)
            addMatch(15, 22, BytesRef("match"), 2)
        }
        val lP2 = LucenePassage().apply {
            setStartOffset(57)
            setEndOffset(content.length)
            addMatch(62, 66, BytesRef("beta"), 1)
        }

        assertTrue(abs(lScorer.score(lP1, content.length) - kScorer.score(kP1, content.length)) <= 1e-5f)
        assertTrue(abs(lScorer.score(lP2, content.length) - kScorer.score(kP2, content.length)) <= 1e-5f)

        for (escape in listOf(false, true)) {
            val kFmt = DefaultPassageFormatter("<em>", "</em>", " ... ", escape)
            val lFmt = LuceneDefaultPassageFormatter("<em>", "</em>", " ... ", escape)
            assertEquals(lFmt.format(arrayOf(lP1, lP2), content), kFmt.format(listOf(kP1, kP2), content))
        }
    }

    @Test
    fun unifiedHighlighterAnalysisAndPostingsMatchLucene106ByteForByte() {
        val corpus = listOf(
            "d0" to ("Socket timeout during startup.\n" +
                "Retry loop engaged after backoff and timeout recovery.\n" +
                "Socket queue stayed healthy afterward.\n" +
                "No timeout remained at checkpoint."),
            "d1" to ("Connection recovery completed cleanly.\n" +
                "Reconnect timer reset after handshake.\n" +
                "All socket buffers flushed."),
            "d2" to ("Totally unrelated narrative text.\n" +
                "Nothing matches the target terms here.\n" +
                "Plain closing line."),
        )

        val queries: List<Pair<Query, LuceneQuery>> = listOf(
            TermQuery("body", "timeout") to LuceneTermQuery(LuceneTerm("body", "timeout")),
            BooleanQuery(
                listOf(
                    BooleanClause(TermQuery("body", "socket"), Occur.Should),
                    BooleanClause(TermQuery("body", "timeout"), Occur.Should),
                ),
            ) to LuceneBooleanQuery.Builder()
                .add(LuceneTermQuery(LuceneTerm("body", "socket")), LuceneBooleanClause.Occur.SHOULD)
                .add(LuceneTermQuery(LuceneTerm("body", "timeout")), LuceneBooleanClause.Occur.SHOULD)
                .build(),
            PhraseQuery("body", listOf("socket", "timeout")) to
                LucenePhraseQuery("body", "socket", "timeout"),
            PrefixQuery("body", "recov") to LucenePrefixQuery(LuceneTerm("body", "recov")),
            WildcardQuery("body", "hand*ake") to LuceneWildcardQuery(LuceneTerm("body", "hand*ake")),
        )

        val offsetsType = FieldType(LuceneTextField.TYPE_STORED).apply {
            setIndexOptions(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
            freeze()
        }

        val kIndex = InMemoryIndex()
        corpus.forEach { (id, body) ->
            kIndex.addDocument(Document.of(com.oddlyclever.kucene.StringField("id", id), TextField("body", body, stored = true)))
        }

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { lAnalyzer ->
                IndexWriter(dir, IndexWriterConfig(lAnalyzer)).use { w ->
                    for ((id, body) in corpus) {
                        w.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", id, Field.Store.YES))
                                add(Field("body", body, offsetsType))
                            },
                        )
                    }
                    w.commit()
                }

                DirectoryReader.open(dir).use { lReader ->
                    kIndex.asReader().use { kReader ->
                        val lSearcher = LuceneIndexSearcher(lReader)
                        val kSearcher = IndexSearcher(kReader)

                        val breakConfigs: List<Triple<String, () -> BreakIterator, () -> JavaBreakIterator>> = listOf(
                            Triple("whole", { WholeBreakIterator() }, { LuceneWholeBreakIterator() }),
                            Triple("newline", { CustomSeparatorBreakIterator('\n') }, { LuceneCustomSeparatorBreakIterator('\n') }),
                            Triple("period", { CustomSeparatorBreakIterator('.') }, { LuceneCustomSeparatorBreakIterator('.') }),
                            Triple(
                                "goal-closest-space",
                                { LengthGoalBreakIterator.createClosestToLength(CustomSeparatorBreakIterator(' '), 35, 0.5f) },
                                { LuceneLengthGoalBreakIterator.createClosestToLength(LuceneCustomSeparatorBreakIterator(' '), 35, 0.5f) },
                            ),
                        )

                        for ((name, kBi, lBi) in breakConfigs) {
                            for (maxPassages in listOf(1, 2, 3)) {
                                for (maxNoHighlight in listOf(-1, 0, 1)) {
                                    val kUh = UnifiedHighlighter.Builder(kSearcher, StandardAnalyzer)
                                        .withBreakIterator(kBi)
                                        .withMaxNoHighlightPassages(maxNoHighlight)
                                        .build()
                                    val lUh = LuceneUnifiedHighlighter.Builder(lSearcher, lAnalyzer)
                                        .withBreakIterator(lBi::invoke)
                                        .withMaxNoHighlightPassages(maxNoHighlight)
                                        .build()

                                    for ((kq, lq) in queries) {
                                        val kAll = kSearcher.search(com.oddlyclever.kucene.MatchAllDocsQuery, 10)
                                        val lAll = lSearcher.search(LuceneMatchAllDocsQuery(), 10)
                                        // Evaluate across all docs sorted by id to compare highlights & no-highlight summaries
                                        val kSnips = kUh.highlight("body", kq, kAll, maxPassages)
                                        val lSnips = lUh.highlight("body", lq, lAll, maxPassages).toList()
                                        assertEquals(
                                            lSnips,
                                            kSnips,
                                            "UnifiedHighlighter mismatch [$name, maxPassages=$maxPassages, noHl=$maxNoHighlight] for $kq",
                                        )
                                    }
                                }
                            }
                        }

                        // Also verify POSTINGS OffsetSource via MemoryIndex(storeOffsets = true) matches Lucene POSTINGS
                        for ((_, body) in corpus) {
                            val kMem = MemoryIndex(storeOffsets = true).apply {
                                addField("body", body)
                                addField(StoredField("body", body))
                            }
                            val kMemSearcher = kMem.createSearcher()
                            val kPostingsUh = UnifiedHighlighter.Builder(kMemSearcher)
                                .withBreakIterator { CustomSeparatorBreakIterator('\n') }
                                .build()
                            assertEquals(OffsetSource.POSTINGS, kPostingsUh.getOffsetSource("body"))

                            val lPostingsUh = LuceneUnifiedHighlighter.Builder(lSearcher, lAnalyzer)
                                .withBreakIterator { LuceneCustomSeparatorBreakIterator('\n') }
                                .build()
                            val docIdx = corpus.indexOfFirst { it.second == body }
                            val lTopDocs = lSearcher.search(LuceneTermQuery(LuceneTerm("id", "d$docIdx")), 1)
                            val kTopDocs = kMemSearcher.search(com.oddlyclever.kucene.MatchAllDocsQuery, 1)

                            for ((kq, lq) in queries) {
                                assertEquals(
                                    lPostingsUh.highlight("body", lq, lTopDocs, 2).toList(),
                                    kPostingsUh.highlight("body", kq, kTopDocs, 2),
                                    "POSTINGS UnifiedHighlighter mismatch on d$docIdx for $kq",
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
