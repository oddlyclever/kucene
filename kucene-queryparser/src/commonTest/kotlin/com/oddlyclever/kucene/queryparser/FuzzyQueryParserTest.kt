package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.TermQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class FuzzyQueryParserTest {
    private val parser = QueryParser("body")

    @Test
    fun parsesFuzzyVariantsAndPreservesEscapesAndBoosts() {
        assertEquals(FuzzyQuery("body", "roam", maxEdits = 2), parser.parse("roam~"))
        assertEquals(FuzzyQuery("body", "roam", maxEdits = 1), parser.parse("roam~1"))
        assertEquals(FuzzyQuery("body", "roam", maxEdits = 2), parser.parse("roam~2"))
        assertEquals(FuzzyQuery("body", "roam", maxEdits = 0), parser.parse("roam~0"))
        assertEquals(FuzzyQuery("body", "roam", maxEdits = 0), parser.parse("roam~0.8"))
        assertEquals(FuzzyQuery("body", "roaming", maxEdits = 1), parser.parse("ROAMING~0.8"))

        assertEquals(
            BoostQuery(FuzzyQuery("title", "roam", maxEdits = 1), 2.5f),
            parser.parse("title:roam~1^2.5"),
        )

        assertEquals(
            TermQuery("body", "roam~1"),
            QueryParser("body", analyzer = Analyzer { _, s -> listOf(com.oddlyclever.kucene.Token(s, 0, 0, s.length)) })
                .parse("roam\\~1"),
        )

        assertEquals(
            BooleanQuery.of(
                BooleanClause(TermQuery("level", "error"), Occur.Must),
                BooleanClause(FuzzyQuery("body", "timout", maxEdits = 1), Occur.Must),
            ),
            parser.parse("level:ERROR AND timout~1"),
        )
    }

    @Test
    fun rejectsInvalidFuzzySyntax() {
        assertFailsWith<QueryParseException> { parser.parse("roam~1.5") }
        assertFailsWith<QueryParseException> { parser.parse("roam~abc") }
        assertFailsWith<QueryParseException> { parser.parse("foo*~") }
        assertFailsWith<QueryParseException> { parser.parse("~") }
    }
}
