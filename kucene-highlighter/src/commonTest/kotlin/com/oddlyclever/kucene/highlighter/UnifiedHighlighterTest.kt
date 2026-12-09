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
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.WildcardQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UnifiedHighlighterTest {
    @Test
    fun breakIteratorsSegmentTextCorrectly() {
        val sample = "First sentence. Second sentence! Third sentence? Trailing"

        val whole = WholeBreakIterator()
        whole.setText(sample)
        assertEquals(0, whole.first())
        assertEquals(sample.length, whole.next())
        assertEquals(BreakIterator.DONE, whole.next())
        assertEquals(0, whole.preceding(10))
        assertEquals(sample.length, whole.following(10))

        val sep = CustomSeparatorBreakIterator('\n')
        sep.setText("line one\nline two\nline three")
        assertEquals(0, sep.first())
        assertEquals(9, sep.next())
        assertEquals(18, sep.next())
        assertEquals(28, sep.next())
        assertEquals(BreakIterator.DONE, sep.next())

        val sentence = SentenceBreakIterator()
        sentence.setText(sample)
        val sentences = mutableListOf<String>()
        var start = sentence.first()
        while (true) {
            val end = sentence.next()
            if (end == BreakIterator.DONE) break
            sentences.add(sample.substring(start, end))
            start = end
        }
        assertEquals(
            listOf("First sentence. ", "Second sentence! ", "Third sentence? ", "Trailing"),
            sentences,
        )

        val goal = LengthGoalBreakIterator.createMinLength(WordBreakIterator(), minLength = 15)
        goal.setText(sample)
        val chunkEnd = goal.next()
        assertTrue(chunkEnd >= 15 && chunkEnd <= sample.length)
    }

    @Test
    fun passageFormatterMergesOverlapsInsertsEllipsisAndEscapesHtml() {
        val content = "First <script>alert(1)</script> sentence. Unrelated middle. Last search & match."
        val p1 = Passage().apply {
            startOffset = 0
            endOffset = 41
            addMatch(6, 14, "script", 1)
            addMatch(10, 19, "alert", 1)
        }
        val p2 = Passage().apply {
            startOffset = 60
            endOffset = content.length
            addMatch(65, 71, "search", 1)
        }
        val formatted = DefaultPassageFormatter(preTag = "[", postTag = "]", ellipsis = " ... ", escape = true)
            .format(listOf(p1, p2), content)
        assertEquals(
            "First [&lt;script&gt;alert](1)&lt;&#x2F;script&gt; sentence. ... Last [search] &amp; match.",
            formatted,
        )
    }

    @Test
    fun unifiedHighlighterSupportsAnalysisAndPostingsSources() {
        val body1 = "Alpha beta gamma. Socket timeout occurred cleanly. Delta epsilon zeta."
        val body2 = "No matching keywords appear anywhere here. Just plain filler words."

        // Analysis source via InMemoryIndex
        val memIndex = InMemoryIndex()
        memIndex.addDocument(Document.of(TextField("body", body1, stored = true)))
        memIndex.addDocument(Document.of(TextField("body", body2, stored = true)))
        memIndex.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            val uh = UnifiedHighlighter.Builder(searcher)
                .withBreakIterator { SentenceBreakIterator() }
                .build()
            assertEquals(OffsetSource.ANALYSIS, uh.getOffsetSource("body"))

            val q = BooleanQuery(
                listOf(
                    BooleanClause(PhraseQuery("body", listOf("socket", "timeout")), Occur.Should),
                    BooleanClause(WildcardQuery("body", "epsil*"), Occur.Should),
                ),
            )
            val topDocs = searcher.search(q, 5)
            val snippets1 = uh.highlight("body", q, topDocs, maxPassages = 1)
            assertEquals(1, snippets1.size)
            assertEquals("Delta <b>epsilon</b> zeta.", snippets1[0])
            val snippets2 = uh.highlight("body", q, topDocs, maxPassages = 2)
            assertEquals("<b>Socket timeout</b> occurred cleanly. Delta <b>epsilon</b> zeta.", snippets2[0])

            // No-highlight summary behavior
            val uhNoSummary = UnifiedHighlighter.Builder(searcher)
                .withMaxNoHighlightPassages(0)
                .build()
            val allDocs = searcher.search(com.oddlyclever.kucene.MatchAllDocsQuery, 5)
            val withZeroSummary = uhNoSummary.highlight("body", TermQuery("body", "timeout"), allDocs)
            assertNotNull(withZeroSummary[0])
            assertNull(withZeroSummary[1])
        }

        // Postings source via MemoryIndex(storeOffsets = true)
        val mem = MemoryIndex(storeOffsets = true)
        mem.addField("body", body1)
        mem.addField(StoredField("body", body1))
        val mSearcher = mem.createSearcher()
        val mUh = UnifiedHighlighter.Builder(mSearcher)
            .withBreakIterator { SentenceBreakIterator() }
            .build()
        assertEquals(OffsetSource.POSTINGS, mUh.getOffsetSource("body"))

        val spanQ = SpanNearQuery(listOf(SpanTermQuery("body", "socket"), SpanTermQuery("body", "timeout")), 0, true)
        val mHits = mSearcher.search(spanQ, 1)
        val mSnips = mUh.highlight("body", spanQ, mHits, maxPassages = 1)
        assertEquals(listOf("<b>Socket timeout</b> occurred cleanly. "), mSnips)

        // Direct highlighting without searcher
        val direct = UnifiedHighlighter(null)
        assertEquals(
            "Only <b>prefix</b> matches.",
            direct.highlightWithoutSearcher("body", PrefixQuery("body", "pre"), "Only prefix matches."),
        )
    }
}
