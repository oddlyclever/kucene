package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MatchesTest {
    private val searcher = IndexSearcher(
        InMemoryIndex().apply {
            addDocument(Document(listOf(TextField("body", "quick brown fox"), TextField("title", "fox"))))
            addDocument(Document(listOf(TextField("body", "lazy dog"))))
        }.asReader(),
    )

    @Test
    fun matchesReportPositionsPerField() {
        val m = searcher.matches(PhraseQuery("body", listOf("brown", "fox")), 0)!!
        assertEquals(listOf(1 to 2), m.getMatches("body")!!.map { it.startPosition to it.endPosition })
        assertNull(searcher.matches(TermQuery("body", "fox"), 1))
        val named = BooleanQuery(listOf(BooleanClause(NamedQuery("t", TermQuery("title", "fox")), Occur.Should), BooleanClause(TermQuery("body", "fox"), Occur.Should)))
        val nm = searcher.matches(named, 0)!!
        assertEquals(listOf("t"), nm.findNamedMatches().map { it.name })
        assertEquals(setOf("body", "title"), nm.fields)
    }
}
