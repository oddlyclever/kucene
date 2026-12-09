package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MemoryIndex
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.highlighter.matchhighlight.BreakIteratorShrinkingAdjuster
import com.oddlyclever.kucene.highlighter.matchhighlight.FieldValueHighlighters
import com.oddlyclever.kucene.highlighter.matchhighlight.MatchHighlighter
import com.oddlyclever.kucene.highlighter.matchhighlight.MatchRegionRetriever
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetRange
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetsFromTokens
import com.oddlyclever.kucene.highlighter.matchhighlight.OffsetsFromValues
import com.oddlyclever.kucene.highlighter.matchhighlight.Passage
import com.oddlyclever.kucene.highlighter.matchhighlight.PassageFormatter
import com.oddlyclever.kucene.highlighter.matchhighlight.PassageSelector
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MatchHighlighterTest {
    @Test
    fun breakIteratorIsBoundary() {
        val text = "Alpha beta gamma."
        val wordBi = WordBreakIterator()
        wordBi.setText(text)
        assertTrue(wordBi.isBoundary(0))
        assertFalse(wordBi.isBoundary(2))
        assertTrue(wordBi.isBoundary(5))
        assertTrue(wordBi.isBoundary(text.length))

        val wholeBi = WholeBreakIterator()
        wholeBi.setText(text)
        assertTrue(wholeBi.isBoundary(0))
        assertFalse(wholeBi.isBoundary(5))
        assertTrue(wholeBi.isBoundary(text.length))
    }

    @Test
    fun offsetLimitTokenFilterStopsAtLimit() {
        val text = "alpha beta gamma delta"
        val filter = OffsetLimitTokenFilter(10)
        val filtered = filter.wrap(StandardAnalyzer).tokenize("body", text)
        // "alpha"(5) + "beta"(4) -> 9 (< 10), "gamma"(5) -> 14 (>= 10, accepted), "delta" dropped
        assertEquals(listOf("alpha", "beta", "gamma"), filtered.map { it.term })
        assertTrue(OffsetLimitTokenFilter(0).filter(StandardAnalyzer.tokenize("body", text)).isEmpty())
    }

    @Test
    fun offsetRangeAndPassageContract() {
        val outer = OffsetRange(2, 10)
        val inner = OffsetRange(4, 8)
        assertEquals(8, outer.length)
        assertTrue(inner in outer)
        assertEquals(inner, outer.slice(4, 8))
        assertEquals(outer, outer.slice(2, 10))

        val passage = Passage(0, 12, listOf(inner))
        assertFailsWith<UnsupportedOperationException> {
            passage.slice(0, 5)
        }
    }

    @Test
    fun shrinkingAdjusterAndFormatterHandleOverlappingMarkers() {
        val text = "The quick brown fox jumps over the lazy dog."
        val adjuster = BreakIteratorShrinkingAdjuster(WordBreakIterator())
        adjuster.currentValue(text)
        val raw = Passage(5, 22, listOf(OffsetRange(10, 15)))
        val adjusted = adjuster.adjust(raw)
        assertTrue(adjusted.from in 6..10)
        assertTrue(adjusted.to in 15..22)

        val q0 = TermQuery("body", "brown")
        val q1 = TermQuery("body", "fox")
        val formatter = PassageFormatter(
            ellipsis = "...",
            markerStart = { r -> if (r is MatchHighlighter.QueryOffsetRange && r.query == q0) "<q0>" else "<q1>" },
            markerEnd = { r -> if (r is MatchHighlighter.QueryOffsetRange && r.query == q0) "</q0>" else "</q1>" },
        )

        val crossOverlap = Passage(
            0,
            text.length,
            listOf(
                MatchHighlighter.QueryOffsetRange(q0, 10, 19), // "brown fox"
                MatchHighlighter.QueryOffsetRange(q1, 16, 25), // "fox jumps"
            ),
        )
        val formatted = formatter.format(text, listOf(crossOverlap))
        assertEquals(
            listOf("The quick <q0>brown <q1>fox</q0></q1><q1> jumps</q1> over the lazy dog."),
            formatted,
        )
    }

    @Test
    fun passageSelectorScoresAndPicksDefaults() {
        val text = "First sentence has alpha. Middle sentence is filler words. Final sentence has alpha beta."
        val selector = PassageSelector(PassageSelector.DEFAULT_SCORER, BreakIteratorShrinkingAdjuster())
        val a1 = text.indexOf("alpha")
        val a2 = text.lastIndexOf("alpha")
        val b2 = text.lastIndexOf("beta")
        val best = selector.pickBest(
            value = text,
            markers = listOf(
                OffsetRange(a1, a1 + 5),
                OffsetRange(a2, a2 + 5),
                OffsetRange(b2, b2 + 4),
            ),
            maxPassageWindow = 40,
            maxPassages = 1,
        )
        assertEquals(1, best.size)
        assertEquals(2, best[0].markers.size)

        val noHit = selector.pickBest(text, emptyList(), maxPassageWindow = 14, maxPassages = 1)
        assertEquals(1, noHit.size)
        assertTrue(noHit[0].markers.isEmpty())
        assertTrue(noHit[0].from == 0 && noHit[0].to <= 14)
    }

    @Test
    fun matchHighlighterMultiQueryAndFieldValueHighlighters() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document(
                listOf(
                    StringField("id", "doc-1", stored = true),
                    TextField("title", "Kotlin Search Engine Highlights", stored = true),
                    TextField("body", "Lucene style match highlighting finds exact query spans quickly across fields.", stored = true),
                    TextField("notes", "Verbatim secret metadata", stored = true),
                ),
            ),
        )
        index.addDocument(
            Document(
                listOf(
                    StringField("id", "doc-2", stored = true),
                    TextField("title", "Unrelated Document Title", stored = true),
                    TextField("body", "Another passage discussing search tokenization and highlights.", stored = true),
                ),
            ),
        )

        val searcher = IndexSearcher(index.asReader())
        val highlighter = MatchHighlighter(
            searcher,
            StandardAnalyzer,
            FieldValueHighlighters.verbatimValue("id"),
            FieldValueHighlighters.maxLeadingCharacters(20, "...", setOf("title")),
            FieldValueHighlighters.highlighted(
                maxPassageWindow = 65,
                maxPassages = 2,
                fields = setOf("body"),
                preTag = "<b>",
                postTag = "</b>",
                ellipsis = "...",
            ),
            FieldValueHighlighters.skipRemaining(),
        )

        val q1 = TermQuery("body", "highlighting")
        val q2 = PhraseQuery("body", listOf("query", "spans"))
        val combined = BooleanQuery(
            listOf(
                BooleanClause(q1, Occur.Should),
                BooleanClause(q2, Occur.Should),
            ),
        )
        val topDocs = searcher.search(combined, topN = 10)
        val docs = highlighter.highlight(topDocs, q1, q2)
        assertEquals(1, docs.size)
        assertEquals(0, docs[0].docId)
        assertEquals(listOf("doc-1"), docs[0].fields["id"])
        assertEquals(listOf("Kotlin Search Engine..."), docs[0].fields["title"])
        val bodySnippet = docs[0].fields.getValue("body").single()
        assertTrue(bodySnippet.contains("<b>highlighting</b>"), "Expected highlighted term in: $bodySnippet")
        assertTrue(bodySnippet.contains("<b>query spans</b>"), "Expected highlighted phrase in: $bodySnippet")
        assertFalse("notes" in docs[0].fields)
    }

    @Test
    fun offsetsFromTokensValuesAndMemoryIndexOffsets() {
        val text = "Apache Lucene Kotlin Multiplatform search engine"
        val mem = MemoryIndex(storeOffsets = true)
        mem.addField("body", text, StandardAnalyzer)
        val memSearcher = mem.createSearcher()
        val query = TermQuery("body", "kotlin")

        val memRetriever = MatchRegionRetriever(memSearcher, query, StandardAnalyzer)
        val memHits = ArrayList<Map<String, List<OffsetRange>>>()
        memRetriever.highlightDocuments(memSearcher.search(query, 10)) { _, _, _, _, hits ->
            memHits.add(hits)
        }
        assertEquals(1, memHits.size)
        assertEquals(listOf(OffsetRange(14, 20)), memHits[0]["body"])

        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document(listOf(TextField("body", text, stored = true))))
        val searcher = IndexSearcher(index.asReader())

        val tokenRetriever = MatchRegionRetriever(
            searcher = searcher,
            query = query,
            fieldOffsetStrategySupplier = { field -> OffsetsFromTokens(field, StandardAnalyzer, query) },
        )
        val tokenHits = ArrayList<Map<String, List<OffsetRange>>>()
        tokenRetriever.highlightDocuments(searcher.search(query, 10)) { _, _, _, _, hits ->
            tokenHits.add(hits)
        }
        assertEquals(listOf(OffsetRange(14, 20)), tokenHits[0]["body"])

        val valueRetriever = MatchRegionRetriever(
            searcher = searcher,
            query = query,
            fieldOffsetStrategySupplier = { field -> OffsetsFromValues(field) },
        )
        val valueHits = ArrayList<Map<String, List<OffsetRange>>>()
        valueRetriever.highlightDocuments(searcher.search(query, 10)) { _, _, _, _, hits ->
            valueHits.add(hits)
        }
        assertEquals(
            listOf(OffsetRange(0, text.length)),
            valueHits[0]["body"],
        )
    }
}
