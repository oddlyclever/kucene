package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class FunctionScoreTest {
    private fun index(): InMemoryIndex = InMemoryIndex().apply {
        val pops = listOf(10L, null, -5L, 300L)
        for ((i, pop) in pops.withIndex()) {
            val fields = mutableListOf<Field>(TextField("body", "news " + "news ".repeat(i)), DoubleDocValuesField("rating", i * 1.5))
            if (pop != null) fields += NumericDocValuesField("pop", pop)
            addDocument(Document(fields))
        }
    }

    @Test
    fun scoresByFieldValueWithMissingAndNegativeValuesAtZero() {
        val hits = index().search(FunctionScoreQuery(TermQuery("body", "news"), DoubleValuesSource.fromLongField("pop")), 10)
        assertEquals(mapOf(3 to 300.0, 0 to 10.0, 1 to 0.0, 2 to 0.0), hits.scoreDocs.associate { it.docId to it.score.toDouble() })
        assertEquals(listOf(3, 0, 1, 2), hits.scoreDocs.map { it.docId })
    }

    @Test
    fun boostsMultiplyTheScore() {
        val idx = index()
        val base = idx.search(TermQuery("body", "news"), 10).scoreDocs.associate { it.docId to it.score.toFloat().toDouble() }
        val byValue = idx.search(FunctionScoreQuery.boostByValue(TermQuery("body", "news"), DoubleValuesSource.fromDoubleField("rating")), 10)
            .scoreDocs.associate { it.docId to it.score.toDouble() }
        for (d in 0..3) assertEquals((base.getValue(d) * d * 1.5).toFloat().toDouble(), byValue.getValue(d))
        val byQuery = idx.search(FunctionScoreQuery.boostByQuery(TermQuery("body", "news"), NumericRangeOf.pop, 2f), 10)
            .scoreDocs.associate { it.docId to it.score.toDouble() }
        assertEquals((base.getValue(3) * 2).toFloat().toDouble(), byQuery.getValue(3))
        assertEquals(base.getValue(1).toFloat().toDouble(), byQuery.getValue(1))
    }

    @Test
    fun matchesByValuePredicate() {
        val hits = index().search(FunctionMatchQuery(DoubleValuesSource.fromLongField("pop")) { it >= 10 }, 10)
        assertEquals(setOf(0, 3), hits.scoreDocs.map { it.docId }.toSet())
        assertEquals(listOf(1.0, 1.0), hits.scoreDocs.map { it.score.toDouble() })
    }

    private object NumericRangeOf {
        val pop: Query = FunctionMatchQuery(DoubleValuesSource.fromLongField("pop")) { it > 100 }
    }
}
