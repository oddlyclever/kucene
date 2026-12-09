package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.TermQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RegexpQueryParserTest {
    private val parser = QueryParser("body")

    @Test
    fun parsesRegexpPatternsWithFieldsBoostsAndEscapedSlashes() {
        assertEquals(RegexpQuery("body", "time.*"), parser.parse("/time.*/"))
        assertEquals(RegexpQuery("body", "ret[a-z]+"), parser.parse("/RET[a-z]+/"))
        assertEquals(RegexpQuery("body", "a/b"), parser.parse("/a\\/b/"))
        assertEquals(
            BoostQuery(RegexpQuery("title", "sock(et|s)"), 2.0f),
            parser.parse("title:/sock(et|s)/^2.0"),
        )
        assertEquals(
            BooleanQuery.of(
                BooleanClause(TermQuery("level", "error"), Occur.Must),
                BooleanClause(RegexpQuery("body", "auth.*"), Occur.Must),
            ),
            parser.parse("level:ERROR AND /auth.*/"),
        )
    }

    @Test
    fun rejectsUnterminatedOrInvalidRegexp() {
        assertFailsWith<QueryParseException> { parser.parse("/unterminated") }
        assertFailsWith<QueryParseException> { parser.parse("/[unclosed/") }
    }
}
