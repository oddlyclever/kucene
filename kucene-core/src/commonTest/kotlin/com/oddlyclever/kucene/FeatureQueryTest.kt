package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FeatureQueryTest {
    // A feature's value is stored as its term's frequency; repeating the term sets a small frequency here.
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("f", "pr pr pr"))))
        addDocument(Document(listOf(TextField("f", "pr"))))
        addDocument(Document(listOf(TextField("f", "other"))))
    }

    @Test
    fun scoresDecodedFeatureValues() {
        val hits = index.search(FeatureQuery("f", "pr", FeatureFunction.Linear, 2f), 10).scoreDocs
        assertEquals(listOf(0, 1), hits.map { it.docId })
        assertEquals((2f * Float.fromBits(3 shl 15)).toDouble(), hits[0].score.toDouble())
        val sat = index.search(FeatureQuery("f", "pr", FeatureFunction.Saturation()), 10).scoreDocs
        assertEquals(listOf(0, 1), sat.map { it.docId })
        assertFailsWith<IllegalArgumentException> { FeatureQuery("f", "pr", FeatureFunction.Linear, 100f) }
        assertFailsWith<IllegalArgumentException> { FeatureFunction.Log(0.5f) }
    }
}
