package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueriesPayloadsIntervalsSpansTest {

    @Test
    fun payloadFunctionAliasesAndExplainMatchContracts() {
        val avg: PayloadFunction = AveragePayloadFunction
        val max: PayloadFunction = MaxPayloadFunction
        val min: PayloadFunction = MinPayloadFunction
        val sum: PayloadFunction = SumPayloadFunction

        val factors = listOf(2f, 6f, 4f)
        fun eval(fn: PayloadFunction): Pair<Float, Explanation> {
            var acc = 0f
            for ((i, f) in factors.withIndex()) {
                acc = fn.currentScore(i, acc, f)
            }
            return fn.docScore(factors.size, acc) to fn.explain(0, "f", factors.size, acc)
        }

        val (avgScore, avgExp) = eval(avg)
        assertEquals(4f, avgScore, 1e-6f)
        assertEquals(4f, avgExp.value.toFloat(), 1e-6f)
        assertEquals(6f, eval(max).first, 1e-6f)
        assertEquals(2f, eval(min).first, 1e-6f)
        assertEquals(12f, eval(sum).first, 1e-6f)
        assertEquals(1f, sum.docScore(0, 0f), 1e-6f)
    }

    @Test
    fun intervalIteratorIntervalFilterAndFilteredIntervalsSourceWorkInSearch() {
        val idx = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "d0"), TextField("body", "alpha beta gamma", stored = true)))
            addDocument(Document.of(StringField("id", "d1"), TextField("body", "alpha x y beta", stored = true)))
            addDocument(Document.of(StringField("id", "d2"), TextField("body", "alpha beta", stored = true)))
        }
        val reader = idx.asReader()
        val leafCtx = reader.leaves().single()

        // Custom FilteredIntervalsSource restricting intervals to max 0 internal gaps.
        val orderedSource = Intervals.ordered(Intervals.term("alpha"), Intervals.term("beta"))
        val zeroGapsCustom = object : FilteredIntervalsSource("zero_gaps", orderedSource) {
            override fun accept(it: IntervalIterator): Boolean = it.gaps() == 0
        }
        assertEquals(listOf(orderedSource), zeroGapsCustom.getSubSources().toList())
        assertEquals("zero_gaps($orderedSource)", zeroGapsCustom.toString())
        assertTrue(zeroGapsCustom.minExtent() == orderedSource.minExtent())

        val searcher = IndexSearcher(reader)
        val hits = searcher.search(IntervalQuery("body", zeroGapsCustom), 10)
        assertEquals(listOf("d0", "d2"), hits.scoreDocs.map { searcher.storedDocument(it.docId).get("id")!! }.sorted())

        // Factory helpers on FilteredIntervalsSource companion
        val byMaxGaps = FilteredIntervalsSource.maxGaps(orderedSource, 0)
        val byMaxWidth = FilteredIntervalsSource.maxWidth(orderedSource, 2)
        assertEquals(hits.scoreDocs.map { it.docId }.toSet(), searcher.search(IntervalQuery("body", byMaxGaps), 10).scoreDocs.map { it.docId }.toSet())
        assertEquals(hits.scoreDocs.map { it.docId }.toSet(), searcher.search(IntervalQuery("body", byMaxWidth), 10).scoreDocs.map { it.docId }.toSet())

        // Segment-level IntervalIterator + IntervalFilter
        val rawIt = orderedSource.intervals("body", leafCtx)
        assertNotNull(rawIt)
        val gapFilter = object : IntervalFilter(rawIt) {
            override fun accept(): Boolean = input.gaps() > 0
        }
        val gappedDocs = ArrayList<Int>()
        while (true) {
            val d = gapFilter.nextDoc()
            if (d == DocIdSetIterator.NO_MORE_DOCS) break
            while (gapFilter.nextInterval() != IntervalIterator.NO_MORE_INTERVALS) {
                gappedDocs.add(d)
                assertEquals(2, gapFilter.gaps())
                assertEquals(4, gapFilter.width())
            }
        }
        assertEquals(listOf(1), gappedDocs)
        assertNull(Intervals.term("nonexistent").intervals("body", leafCtx))
    }

    @Test
    fun termSpansFilterSpansNearSpansAndSpanScorerOperateEndToEnd() {
        val idx = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "d0"), TextField("body", "socket timeout retry", stored = true)))
            addDocument(Document.of(StringField("id", "d1"), TextField("body", "timeout x socket", stored = true)))
            addDocument(Document.of(StringField("id", "d2"), TextField("body", "socket x y timeout", stored = true)))
        }
        val reader = idx.asReader()
        val leaf = reader.leaves().single().reader
        val terms = leaf.terms("body")!!

        fun spansFor(term: String): TermSpans {
            val te = terms.iterator()
            assertTrue(te.seekExact(term))
            return TermSpans(te.postings(PostingsEnum.ALL), "body", term, positionsCost = 1f)
        }

        // Ordered near: socket .. timeout with slop = 2 matches d0 (gap=0) and d2 (gap=2), excludes d1.
        val ordered = NearSpansOrdered(2, listOf(spansFor("socket"), spansFor("timeout")))
        val wrapper = SpanDisiWrapper(ordered)
        assertEquals(-1, wrapper.doc)
        val orderedMatches = ArrayList<Triple<Int, Int, Int>>()
        while (true) {
            val doc = ordered.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            while (ordered.nextStartPosition() != Spans.NO_MORE_POSITIONS) {
                orderedMatches.add(Triple(doc, ordered.startPosition(), ordered.endPosition()))
            }
        }
        assertEquals(listOf(Triple(0, 0, 2), Triple(2, 0, 4)), orderedMatches)

        // Unordered near: socket / timeout within slop = 1 matches d0 (gap=0) and d1 (gap=1).
        val unordered = NearSpansUnordered(1, listOf(spansFor("socket"), spansFor("timeout")))
        val unorderedDocs = ArrayList<Int>()
        while (true) {
            val doc = unordered.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            while (unordered.nextStartPosition() != Spans.NO_MORE_POSITIONS) {
                unorderedDocs.add(doc)
            }
        }
        assertEquals(listOf(0, 1), unorderedDocs)

        // FilterSpans + SpanWeight + SpanScorer
        val filtered = object : FilterSpans(spansFor("socket")) {
            override fun accept(candidate: Spans): AcceptStatus =
                if (candidate.startPosition() == 0) AcceptStatus.YES else AcceptStatus.NO
        }
        val scorer = SpanScorer(filtered)
        val scoredDocs = ArrayList<Pair<Int, Float>>()
        val it = scorer.iterator()
        while (true) {
            val doc = it.nextDoc()
            if (doc == DocIdSetIterator.NO_MORE_DOCS) break
            scoredDocs.add(doc to scorer.sloppyFreq())
        }
        assertEquals(listOf(0 to 1f, 2 to 1f), scoredDocs)

        // Custom SpanPositionCheckQuery executed via IndexSearcher.
        val posCheckQuery = object : SpanPositionCheckQuery(SpanTermQuery("body", "timeout")) {
            override fun acceptPosition(spans: Spans): FilterSpans.AcceptStatus =
                if (spans.startPosition() == 1) FilterSpans.AcceptStatus.YES else FilterSpans.AcceptStatus.NO
        }
        val searcher = IndexSearcher(reader)
        val posHits = searcher.search(posCheckQuery, 10)
        assertEquals(listOf("d0"), posHits.scoreDocs.map { searcher.storedDocument(it.docId).get("id") })
    }
}
