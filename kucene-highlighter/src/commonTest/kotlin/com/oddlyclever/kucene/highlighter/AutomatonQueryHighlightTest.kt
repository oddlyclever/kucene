package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.AutomatonQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.SpanMultiTermQueryWrapper
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.highlighter.matchhighlight.FieldValueHighlighters
import com.oddlyclever.kucene.highlighter.matchhighlight.MatchHighlighter
import com.oddlyclever.kucene.store.automaton.Automata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AutomatonQueryHighlightTest {

    @Test
    fun allHighlightersHighlightAutomatonQueryAndSpanWrappedAutomatonQuery() {
        val text = "Socket timeout occurred before colour adjustment completed cleanly."
        val index = InMemoryIndex()
        index.addDocument(Document.of(TextField("body", text, stored = true)))

        val autoQ = AutomatonQuery.fromRegExp("body", "colou?r")
        val singleAutoQ = AutomatonQuery("body", Automata.makeString("timeout"))
        val spanAutoQ = SpanNearQuery(
            clauses = listOf(
                SpanTermQuery("body", "socket"),
                SpanMultiTermQueryWrapper(singleAutoQ),
            ),
            slop = 0,
            inOrder = true,
        )

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)

            // Highlighter
            val hl = Highlighter().highlight("body", text, autoQ)
            assertTrue("<b>colour</b>" in hl)

            // UnifiedHighlighter
            val uh = UnifiedHighlighter.Builder(searcher).build()
            val topDocs = searcher.search(autoQ, 5)
            val uhSnippets = uh.highlight("body", autoQ, topDocs)
            assertTrue(uhSnippets[0]?.contains("<b>colour</b>") == true)

            val spanDocs = searcher.search(spanAutoQ, 5)
            val uhSpanSnippets = uh.highlight("body", spanAutoQ, spanDocs)
            assertTrue(uhSpanSnippets[0]?.contains("<b>Socket timeout</b>") == true)

            // ClassicHighlighter
            val classic = ClassicHighlighter(QueryScorer(autoQ, "body"))
            val classicFrag = classic.getBestFragment(StandardAnalyzer, "body", text)
            assertNotNull(classicFrag)
            assertTrue("<B>colour</B>" in classicFrag)

            val classicSingle = ClassicHighlighter(QueryScorer(singleAutoQ, "body"))
            assertTrue("<B>timeout</B>" in classicSingle.getBestFragment(StandardAnalyzer, "body", text).orEmpty())

            // FastVectorHighlighter
            val fvh = FastVectorHighlighter()
            val fvhFrag = fvh.getBestFragment(fvh.getFieldQuery(autoQ, reader), reader, 0, "body", 100)
            assertNotNull(fvhFrag)
            assertTrue("<b>colour</b>" in fvhFrag)

            // MatchHighlighter
            val mh = MatchHighlighter(
                searcher,
                StandardAnalyzer,
                FieldValueHighlighters.highlighted(
                    maxPassageWindow = 120,
                    maxPassages = 1,
                    fields = setOf("body"),
                    preTag = "<b>",
                    postTag = "</b>",
                    ellipsis = "...",
                ),
            )
            val highlightedDocs = mh.highlight(topDocs, autoQ)
            assertEquals(1, highlightedDocs.size)
            assertTrue(highlightedDocs[0].fields.getValue("body").any { "<b>colour</b>" in it })
        }
    }
}
