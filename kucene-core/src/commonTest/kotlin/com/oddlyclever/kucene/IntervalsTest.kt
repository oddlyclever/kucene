package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class IntervalsTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "the quick brown fox jumps over the lazy dog"))))
        addDocument(Document(listOf(TextField("body", "the brown dog chased the quick fox"))))
        addDocument(Document(listOf(TextField("body", "quick quick fox"))))
    }

    private fun hits(source: IntervalsSource) = index.search(IntervalQuery("body", source), 10).scoreDocs.map { it.docId }.toSet()

    @Test
    fun matchesLikeLucenesIntervals() {
        val i = Intervals
        assertEquals(setOf(0, 1, 2), hits(i.term("fox")))
        assertEquals(setOf(1, 2), hits(i.phrase("quick", "fox")))
        assertEquals(setOf(0, 1, 2), hits(i.ordered(i.term("quick"), i.term("fox"))))
        assertEquals(setOf(0, 1, 2), hits(i.maxgaps(1, i.ordered(i.term("quick"), i.term("fox")))))
        assertEquals(setOf(1, 2), hits(i.maxgaps(0, i.ordered(i.term("quick"), i.term("fox")))))
        assertEquals(setOf(0, 1), hits(i.unordered(i.term("dog"), i.term("brown"))))
        assertEquals(setOf(2), hits(i.ordered(i.term("quick"), i.term("quick"))))
        assertEquals(setOf(0), hits(i.containing(i.ordered(i.term("quick"), i.term("dog")), i.term("lazy"))))
        assertEquals(setOf(1, 2), hits(i.notContaining(i.ordered(i.term("quick"), i.term("fox")), i.term("brown"))))
        assertEquals(setOf(0, 1), hits(i.atLeast(2, i.term("brown"), i.term("dog"), i.term("cat"))))
        assertEquals(setOf(0), hits(i.before(i.term("fox"), i.term("lazy"))))
        assertEquals(setOf(0, 1, 2), hits(i.prefix("qu")))
        assertEquals(setOf(0, 1), hits(i.regexp("d[aeiou]g")))
        assertEquals(setOf(0, 1), hits(i.range("brown", "brz", true, false)))
        assertEquals(setOf(1, 2), hits(i.analyzedText("Quick FOX", StandardAnalyzer, "body", 0, true)))
        assertEquals(setOf(0), hits(i.analyzedText("lazy quick", StandardAnalyzer, "body", 6, false)))
        assertEquals(emptySet(), hits(i.analyzedText("lazy quick", StandardAnalyzer, "body", 4, false)))
    }

    @Test
    fun scoresBySloppyFrequency() {
        // "quick quick fox": the phrase occurs once, width 2 = minExtent, so freq = 1 and score = 1 - 1/(1+1).
        val score = index.search(IntervalQuery("body", Intervals.phrase("quick", "fox")), 10).scoreDocs.first { it.docId == 2 }.score.toDouble()
        assertEquals(0.5, score)
        val sigmoid = index.search(IntervalQuery("body", Intervals.term("quick"), IntervalScoreFunction.Sigmoid(1f, 2f)), 10)
            .scoreDocs.first { it.docId == 2 }.score.toDouble()
        assertEquals((4.0 / 5.0).toFloat().toDouble(), sigmoid)
    }
}
