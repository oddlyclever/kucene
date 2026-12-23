package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MultiTermRewriteTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "car car cart"))))
        addDocument(Document(listOf(TextField("body", "cat"))))
        addDocument(Document(listOf(TextField("body", "dog"))))
    }

    private fun scores(q: Query) = index.search(q, 10).scoreDocs.associate { it.docId to it.score.toDouble() }

    @Test
    fun scoringRewritesScoreByTerms() {
        val constant = scores(PrefixQuery("body", "ca"))
        assertEquals(setOf(1.0), constant.values.toSet())
        val scored = scores(MultiTermScoringQuery(PrefixQuery("body", "ca"), MultiTermRewrite.ScoringBoolean))
        assertEquals(setOf(0, 1), scored.keys)
        assertTrue(scored.getValue(0) > scored.getValue(1))
        assertEquals(setOf(0), scores(MultiTermScoringQuery(PrefixQuery("body", "ca"), MultiTermRewrite.TopTermsScoringBoolean(2))).keys)
        assertEquals(setOf(0, 1), scores(MultiTermScoringQuery(PrefixQuery("body", "ca"), MultiTermRewrite.TopTermsBlendedFreqScoring(5))).keys)
    }
}
