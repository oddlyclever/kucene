package com.oddlyclever.kucene.highlighter

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MultiPhraseQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.SpanFirstQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.WildcardQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class KuceneHighlighterTest {
    @Test
    fun highlightsTermsPrefixesAndExcludesMustNot() {
        val highlighter = Highlighter()
        val text = "ERROR authentication timeout during healthcheck"
        val query = BooleanQuery.of(
            BooleanClause(PrefixQuery("body", "auth"), Occur.Must),
            BooleanClause(TermQuery("body", "timeout"), Occur.Should),
            BooleanClause(TermQuery("body", "healthcheck"), Occur.MustNot),
        )

        assertEquals(
            "ERROR <b>authentication</b> <b>timeout</b> during healthcheck",
            highlighter.highlight("body", text, query),
        )
    }

    @Test
    fun findsSpansWithAccurateLineNumbersAndPhraseSlop() {
        val highlighter = Highlighter()
        val multiline = "line one clean\nline two socket timeout\nline three socket read timeout\nline four end"

        val exactSpans = highlighter.findSpans(
            "body",
            multiline,
            PhraseQuery("body", listOf("socket", "timeout"), slop = 0),
        )
        assertEquals(listOf("socket", "timeout"), exactSpans.map { it.term })
        assertEquals(listOf(2, 2), exactSpans.map { it.lineNumber })

        val slopSpans = highlighter.findSpans(
            "body",
            multiline,
            PhraseQuery("body", listOf("socket", "timeout"), slop = 1),
        )
        assertEquals(4, slopSpans.size)
        assertEquals(listOf(2, 2, 3, 3), slopSpans.map { it.lineNumber })
    }

    @Test
    fun extractsBestFragmentsWithinSizeLimit() {
        val highlighter = Highlighter(preTag = "[", postTag = "]", fragmentSize = 40)
        val text =
            "header noise padding padding padding " +
                "first timeout error here " +
                "middle filler padding padding padding padding " +
                "socket timeout authentication failure"

        val fragments = highlighter.bestFragments(
            "body",
            text,
            BooleanQuery.of(
                BooleanClause(TermQuery("body", "socket"), Occur.Should),
                BooleanClause(TermQuery("body", "timeout"), Occur.Should),
                BooleanClause(TermQuery("body", "authentication"), Occur.Should),
            ),
            maxFragments = 1,
        )

        assertEquals(1, fragments.size)
        val best = fragments[0]
        assertTrue(best.text.contains("[socket]") || best.text.contains("[timeout]"))
        assertTrue(best.spans.isNotEmpty())
        assertEquals(1, best.startLine)
    }

    @Test
    fun highlightsExplicitPhrasePositionsAndOutOfOrderSlop() {
        val highlighter = Highlighter()
        val gapQuery = PhraseQuery("body", listOf("quick", "fox"), slop = 0, positions = listOf(0, 2))
        assertEquals("quick fox", highlighter.highlight("body", "quick fox", gapQuery))
        assertEquals("<b>quick</b> and <b>fox</b>", highlighter.highlight("body", "quick and fox", gapQuery))

        val rev1 = PhraseQuery("body", listOf("timeout", "socket"), slop = 1)
        val rev2 = PhraseQuery("body", listOf("timeout", "socket"), slop = 2)
        assertEquals("socket timeout", highlighter.highlight("body", "socket timeout", rev1))
        assertEquals("<b>socket</b> <b>timeout</b>", highlighter.highlight("body", "socket timeout", rev2))
    }

    @Test
    fun bestFragmentsNeverOverlap() {
        val padding = " ".repeat(103) // "timeout" at 0..7, then padding 7..110, then "timeout" at 110..117
        val text = "timeout$padding" + "timeout trailing text"
        val highlighter = Highlighter(fragmentSize = 100)
        val fragments = highlighter.bestFragments("body", text, TermQuery("body", "timeout"), maxFragments = 2)

        assertEquals(2, fragments.size)
        assertTrue(
            fragments[1].startOffset >= fragments[0].endOffset,
            "Expected non-overlapping fragments, got [${fragments[0].startOffset}, ${fragments[0].endOffset}) and [${fragments[1].startOffset}, ${fragments[1].endOffset})",
        )
    }

    @Test
    fun highlightsWildcardRangeBoostFilterAndIgnoresMatchAll() {
        val highlighter = Highlighter()
        val text = "socket timeout alpha beta"

        assertEquals(text, highlighter.highlight("body", text, MatchAllDocsQuery))
        assertEquals(
            "<b>socket</b> <b>timeout</b> alpha beta",
            highlighter.highlight("body", text, WildcardQuery("body", "*e*t")),
        )
        assertEquals(
            "socket timeout <b>alpha</b> <b>beta</b>",
            highlighter.highlight("body", text, TermRangeQuery("body", "alpha", "beta")),
        )
        assertEquals(
            "socket <b>timeout</b> alpha beta",
            highlighter.highlight("body", text, BoostQuery(TermQuery("body", "timeout"), 2.0f)),
        )
        assertEquals(
            "<b>socket</b> timeout alpha beta",
            highlighter.highlight("body", text, BooleanQuery.of(BooleanClause(TermQuery("body", "socket"), Occur.Filter))),
        )
    }

    @Test
    fun highlightsFuzzyAndDisjunctionMaxAndIgnoresPointRanges() {
        val highlighter = Highlighter()
        val text = "socket timout authorisation timeout alpha"

        assertEquals(
            "socket <b>timout</b> authorisation <b>timeout</b> alpha",
            highlighter.highlight("body", text, FuzzyQuery("body", "timeout", maxEdits = 1)),
        )
        assertEquals(
            "socket timout authorisation timeout alpha",
            highlighter.highlight("body", text, FuzzyQuery("body", "zimeout", maxEdits = 1, prefixLength = 1)),
        )
        assertEquals(
            "<b>socket</b> timout authorisation timeout <b>alpha</b>",
            highlighter.highlight(
                "body",
                text,
                DisjunctionMaxQuery(listOf(TermQuery("body", "socket"), TermQuery("body", "alpha")), tieBreakerMultiplier = 0.1f),
            ),
        )
        assertEquals(text, highlighter.highlight("body", text, LongRangeQuery("port", 80L, 443L)))
        assertEquals(text, highlighter.highlight("body", text, DoubleRangeQuery("temp", -1.0, 1.0)))
    }

    @Test
    fun highlightsRegexpAndSpanQueriesWithExactPositions() {
        val highlighter = Highlighter()
        assertEquals(
            "socket <b>timeout</b> retry <b>timeout</b>",
            highlighter.highlight("body", "socket timeout retry timeout", RegexpQuery("body", "time.*")),
        )

        // Only the adjacent pair at positions [3, 5) matches SpanNear(slop=0), not earlier 'alpha' at 0
        val near = SpanNearQuery(listOf(SpanTermQuery("body", "alpha"), SpanTermQuery("body", "beta")), slop = 0, inOrder = true)
        assertEquals(
            "alpha one two <b>alpha</b> <b>beta</b>",
            highlighter.highlight("body", "alpha one two alpha beta", near),
        )

        // SpanNot excludes the span overlapping 'noise'
        val nearSlop1 = SpanNearQuery(listOf(SpanTermQuery("body", "alpha"), SpanTermQuery("body", "beta")), slop = 1, inOrder = true)
        val filtered = SpanNotQuery(include = nearSlop1, exclude = SpanTermQuery("body", "noise"))
        assertEquals(
            "alpha noise beta <b>alpha</b> <b>beta</b>",
            highlighter.highlight("body", "alpha noise beta alpha beta", filtered),
        )

        // SpanFirst limits to end <= 2
        assertEquals(
            "<b>alpha</b> tail alpha",
            highlighter.highlight("body", "alpha tail alpha", SpanFirstQuery(SpanTermQuery("body", "alpha"), end = 2)),
        )
    }

    @Test
    fun highlightsMultiPhraseAndConstantScoreQueries() {
        val highlighter = Highlighter()
        val text = "fast red fox and quick brown hound and quick fox"

        val multiExact = MultiPhraseQuery(
            "body",
            listOf(listOf("quick", "fast"), listOf("brown", "red"), listOf("fox", "hound")),
        )
        assertEquals(
            "<b>fast</b> <b>red</b> <b>fox</b> and <b>quick</b> <b>brown</b> <b>hound</b> and quick fox",
            highlighter.highlight("body", text, multiExact),
        )

        val multiSingleSlot = MultiPhraseQuery("body", listOf(listOf("red", "brown")))
        assertEquals(
            "fast <b>red</b> fox and quick <b>brown</b> hound and quick fox",
            highlighter.highlight("body", text, multiSingleSlot),
        )

        assertEquals(
            "fast red <b>fox</b> and quick brown hound and quick <b>fox</b>",
            highlighter.highlight("body", text, ConstantScoreQuery(TermQuery("body", "fox"))),
        )
    }
}
