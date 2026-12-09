package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class CoreQueryGapsTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "red car"), NumericDocValuesField("n", 5), SortedDocValuesField("s", "b"))))
        addDocument(Document(listOf(TextField("body", "red blue car"), NumericDocValuesField("n", 50))))
        addDocument(Document(listOf(TextField("body", "green"), SortedDocValuesField("s", "x"))))
    }

    private fun docs(q: Query) = index.search(q, 10).scoreDocs.map { it.docId }.toSet()

    @Test
    fun minimumShouldMatchAndNewQueries() {
        val shoulds = listOf("red", "blue", "car").map { BooleanClause(TermQuery("body", it), Occur.Should) }
        assertEquals(setOf(0, 1), docs(BooleanQuery(shoulds, 2)))
        assertEquals(setOf(1), docs(BooleanQuery(shoulds, 3)))
        assertEquals(emptySet(), docs(BooleanQuery(shoulds, 4)))
        assertEquals(emptySet(), docs(MatchNoDocsQuery))
        assertEquals(setOf(1, 2), docs(TermInSetQuery("body", setOf("blue", "green"))))
        assertEquals(setOf(0, 1), docs(FieldExistsQuery("n")))
        assertEquals(setOf(0, 1, 2), docs(FieldExistsQuery("body")))
        assertEquals(setOf(1), docs(DocValuesRangeQuery("n", 10, 100)))
        assertEquals(setOf(0), docs(SortedDocValuesRangeQuery("s", "a", "c")))
        assertEquals(setOf(0, 1), docs(NumericDocValuesMultiRangeQuery("n", listOf(LongPointRange(0, 6), LongPointRange(40, 60)))))
        assertEquals(setOf(0, 2), docs(SortedDocValuesMultiRangeQuery("s", listOf("a" to "c", "x" to "x"))))
    }

    @Test
    fun searchAfterPagesThroughHits() {
        val searcher = IndexSearcher(index.asReader())
        val q = TermQuery("body", "red")
        val first = searcher.search(q, 1)
        val second = searcher.searchAfter(first.scoreDocs.single(), q, 1)
        assertEquals(2, second.totalHits)
        assertEquals(setOf(0, 1), (first.scoreDocs + second.scoreDocs).map { it.docId }.toSet())
        assertEquals(0, searcher.searchAfter(second.scoreDocs.single(), q, 1).scoreDocs.size)
        val sort = Sort(listOf(SortField.Numeric("n", reverse = true)))
        val page1 = searcher.search(q, 1, sort)
        assertEquals(listOf(1), page1.scoreDocs.map { it.docId })
        assertEquals(listOf(0), searcher.searchAfter(page1.scoreDocs.single(), q, 1, sort).scoreDocs.map { it.docId })
    }
}
