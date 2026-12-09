package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SynonymAndSpanContainTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "quick brown fox"), TextField("title", "dog"))))
        addDocument(Document(listOf(TextField("body", "fast red fox jumps"), TextField("title", "cat"))))
        addDocument(Document(listOf(TextField("body", "lazy dog"), TextField("title", "fox"))))
    }

    private fun scores(q: Query) = index.search(q, 10).scoreDocs.associate { it.docId to it.score }

    @Test
    fun synonymScoresAsOneTerm() {
        val syn = scores(SynonymQuery("body", listOf("quick", "fast")))
        assertEquals(setOf(0, 1), syn.keys)
        assertTrue(syn.getValue(0) > 0.0)
        val boosted = scores(SynonymQuery("body", mapOf("quick" to 1f, "fast" to 0.5f)))
        assertTrue(boosted.getValue(1) < boosted.getValue(0))
        assertFailsWith<IllegalArgumentException> { SynonymQuery("body", mapOf("x" to 2f)) }
        assertEquals(SynonymQuery("body", listOf("a", "b")), SynonymQuery("body", listOf("b", "a")))
    }

    @Test
    fun blendedTermsShareStatistics() {
        val q = BlendedTermQuery(listOf(TermQuery("body", "fox") to 1f, TermQuery("title", "fox") to 1f))
        assertEquals(setOf(0, 1, 2), scores(q).keys)
        assertEquals(setOf(0, 1, 2), scores(BlendedTermQuery(q.terms, BlendedRewrite.Boolean)).keys)
    }

    @Test
    fun spanContainmentAndMasking() {
        val near = SpanNearQuery(listOf(SpanTermQuery("body", "quick"), SpanTermQuery("body", "fox")), 1, true)
        assertEquals(setOf(0), scores(SpanContainingQuery(near, SpanTermQuery("body", "brown"))).keys)
        assertEquals(setOf(0), scores(SpanWithinQuery(near, SpanTermQuery("body", "brown"))).keys)
        assertEquals(emptySet(), scores(SpanContainingQuery(near, SpanTermQuery("body", "red"))).keys)
        val masked = SpanNearQuery(listOf(SpanTermQuery("body", "lazy"), FieldMaskingSpanQuery(SpanTermQuery("title", "fox"), "body")), 0, false)
        assertEquals(setOf(2), scores(masked).keys)
        assertFailsWith<IllegalArgumentException> { SpanContainingQuery(near, SpanTermQuery("title", "dog")) }
    }
}
