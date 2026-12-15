package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RescoreAndCombinedFieldTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("title", "red car"), TextField("body", "a fast red car"))))
        addDocument(Document(listOf(TextField("title", "blue boat"), TextField("body", "a red boat on the lake"))))
        addDocument(Document(listOf(TextField("title", "green"), TextField("body", "red red red"))))
    }

    @Test
    fun rescoringReordersByTheSecondQuery() {
        val searcher = IndexSearcher(index.asReader())
        val first = searcher.search(TermQuery("body", "red"), 10)
        val second = searcher.search(TermQuery("title", "boat"), 10).scoreDocs.single()
        val rescored = QueryRescorer.rescore(searcher, first, TermQuery("title", "boat"), 2.0, 2)
        assertEquals(1, rescored.scoreDocs.first().docId)
        val base = first.scoreDocs.first { it.docId == 1 }.score.toFloat()
        assertEquals((base + 2.0 * second.score.toFloat()).toFloat().toDouble(), rescored.scoreDocs.first().score.toDouble())
        assertEquals(2, rescored.scoreDocs.size)
        assertEquals(first.totalHits, rescored.totalHits)
    }

    @Test
    fun combinedFieldsScoreAsOneField() {
        val hits = index.search(CombinedFieldQuery(setOf("red", "car"), mapOf("title" to 2f, "body" to 1f)), 10).scoreDocs
        assertEquals(setOf(0, 1, 2), hits.map { it.docId }.toSet())
        assertEquals(0, hits.first().docId)
        assertFailsWith<IllegalArgumentException> { CombinedFieldQuery(setOf("red"), mapOf("title" to 0.5f)) }
    }
}
