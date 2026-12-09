package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class MoreQueriesTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "the quick fox"), LongPointField("n", 5), NumericDocValuesField("need", 2))))
        addDocument(Document(listOf(TextField("body", "the lazy dog"), LongPointField("n", 50), NumericDocValuesField("need", 1))))
        addDocument(Document(listOf(TextField("body", "the the end"), LongPointField("n", 500))))
    }

    private fun docs(q: Query) = index.search(q, 10).scoreDocs.map { it.docId }.toSet()

    @Test
    fun commonTermsRequireTheRareTerms() {
        // "the" is in every document, so it is high-frequency and only adds to the score.
        assertEquals(setOf(0, 1), docs(CommonTermsQuery("body", listOf("the", "fox", "dog"), 0.5f)))
        assertEquals(setOf(2), docs(CommonTermsQuery("body", listOf("the", "end"), 0.5f)))
    }

    @Test
    fun coveringUsesPerDocumentMinimums() {
        val subs = listOf("quick", "fox", "dog").map { TermQuery("body", it) }
        assertEquals(setOf(0, 1), docs(CoveringQuery(subs, LongValuesSource.fromLongField("need"))))
        assertEquals(setOf(0), docs(CoveringQuery(subs, LongValuesSource.constant(2))))
    }

    @Test
    fun multiRangeMatchesAnyRange() {
        assertEquals(setOf(0, 2), docs(LongMultiRangeQuery("n", listOf(LongPointRange(0, 10), LongPointRange(400, 600)))))
    }
}
