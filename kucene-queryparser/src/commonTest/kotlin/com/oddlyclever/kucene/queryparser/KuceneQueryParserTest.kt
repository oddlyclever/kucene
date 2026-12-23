package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.WildcardQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class KuceneQueryParserTest {
    private val keywordAnalyzer = Analyzer { _, text ->
        if (text.isEmpty()) emptyList() else listOf(Token(text, 0, 0, text.length))
    }

    @Test
    fun parsesTermsFieldsPhrasesPrefixesAndBooleanOperators() {
        val parser = QueryParser(
            defaultField = "body",
            fieldAnalyzers = mapOf("level" to keywordAnalyzer),
        )

        assertEquals(TermQuery("body", "timeout"), parser.parse("Timeout"))
        assertEquals(PrefixQuery("body", "auth"), parser.parse("auth*"))
        assertEquals(
            PhraseQuery("body", listOf("socket", "timeout"), slop = 2),
            parser.parse("\"socket timeout\"~2"),
        )

        val complex = parser.parse("level:ERROR AND \"socket timeout\"~2 -healthcheck")
        assertEquals(
            BooleanQuery.of(
                BooleanClause(TermQuery("level", "ERROR"), Occur.Must),
                BooleanClause(PhraseQuery("body", listOf("socket", "timeout"), slop = 2), Occur.Must),
                BooleanClause(TermQuery("body", "healthcheck"), Occur.MustNot),
            ),
            complex,
        )
    }

    @Test
    fun parsesParenthesesAndDefaultAndOperator() {
        val orParser = QueryParser("body")
        val grouped = orParser.parse("body:(socket OR connect) AND timeout")
        assertEquals(
            BooleanQuery.of(
                BooleanClause(
                    BooleanQuery.of(
                        BooleanClause(TermQuery("body", "socket"), Occur.Should),
                        BooleanClause(TermQuery("body", "connect"), Occur.Should),
                    ),
                    Occur.Must,
                ),
                BooleanClause(TermQuery("body", "timeout"), Occur.Must),
            ),
            grouped,
        )

        val andParser = QueryParser("body", defaultOperator = DefaultOperator.And)
        assertEquals(
            BooleanQuery.of(
                BooleanClause(TermQuery("body", "socket"), Occur.Must),
                BooleanClause(TermQuery("body", "timeout"), Occur.Must),
            ),
            andParser.parse("socket timeout"),
        )
        assertEquals(
            BooleanQuery.of(
                BooleanClause(TermQuery("body", "socket"), Occur.Should),
                BooleanClause(TermQuery("body", "timeout"), Occur.Should),
            ),
            andParser.parse("socket OR timeout"),
        )
    }

    @Test
    fun evaluatesParsedQueryAgainstInMemoryIndex() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                StringField("id", "doc-1"),
                StringField("level", "ERROR"),
                TextField("body", "socket read timeout during handshake"),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "doc-2"),
                StringField("level", "ERROR"),
                TextField("body", "socket timeout healthcheck failed"),
            ),
        )

        val parser = QueryParser("body", fieldAnalyzers = mapOf("level" to keywordAnalyzer))
        val hits = index.search(parser.parse("level:ERROR AND \"socket timeout\"~1 -healthcheck"))
        assertEquals(1, hits.totalHits)
        assertEquals("doc-1", index.document(hits.scoreDocs[0].docId).get("id"))
    }

    @Test
    fun preservesStopFilteredPhrasePositions() {
        val stopAnalyzer = Analyzer { fieldName, text ->
            com.oddlyclever.kucene.StandardAnalyzer.tokenize(fieldName, text).filter { it.term != "the" }
        }
        val parser = QueryParser("body", analyzer = stopAnalyzer)
        val parsed = parser.parse("\"quick the fox\"")
        assertEquals(
            PhraseQuery("body", listOf("quick", "fox"), slop = 0, positions = listOf(0, 2)),
            parsed,
        )

        val index = InMemoryIndex(analyzer = stopAnalyzer)
        index.addDocument(Document.of(StringField("id", "gap"), TextField("body", "quick and fox")))
        index.addDocument(Document.of(StringField("id", "no-gap"), TextField("body", "quick fox")))
        val hits = index.search(parsed)
        assertEquals(1, hits.totalHits)
        assertEquals("gap", index.document(hits.scoreDocs[0].docId).get("id"))
    }

    @Test
    fun rejectsMalformedQueries() {
        val parser = QueryParser("body")
        assertFailsWith<QueryParseException> { parser.parse("") }
        assertFailsWith<QueryParseException> { parser.parse("   ") }
        assertFailsWith<QueryParseException> { parser.parse("\"unclosed phrase") }
        assertFailsWith<QueryParseException> { parser.parse("(socket OR timeout") }
        assertFailsWith<QueryParseException> { parser.parse("socket)") }
        assertFailsWith<QueryParseException> { parser.parse("\"socket timeout\"~abc") }
        assertFailsWith<QueryParseException> { parser.parse("AND timeout") }
        assertFailsWith<QueryParseException> { parser.parse("timeout^-1") }
        assertFailsWith<QueryParseException> { parser.parse("[alpha TO") }
    }

    @Test
    fun parsesMatchAllWildcardsRangesAndBoosts() {
        val parser = QueryParser("body", fieldAnalyzers = mapOf("level" to keywordAnalyzer))

        assertEquals(MatchAllDocsQuery, parser.parse("*:*"))
        assertEquals(WildcardQuery("body", "t?m*t"), parser.parse("t?m*t"))
        // Like Lucene, a leading wildcard is refused unless allowLeadingWildcard is set.
        assertFailsWith<QueryParseException> { parser.parse("*out") }
        parser.allowLeadingWildcard = true
        assertEquals(WildcardQuery("body", "*out"), parser.parse("*out"))
        parser.allowLeadingWildcard = false
        assertEquals(
            TermRangeQuery("body", "alpha", "omega", includeLower = true, includeUpper = true),
            parser.parse("body:[alpha TO omega]"),
        )
        assertEquals(
            TermRangeQuery("level", "A", null, includeLower = false, includeUpper = false),
            parser.parse("level:{A TO *}"),
        )
        assertEquals(BoostQuery(TermQuery("body", "timeout"), 2.5f), parser.parse("timeout^2.5"))
        assertEquals(
            BoostQuery(PhraseQuery("body", listOf("socket", "timeout"), slop = 1), 3.0f),
            parser.parse("\"socket timeout\"~1^3"),
        )
        assertEquals(
            BoostQuery(
                BooleanQuery.of(
                    BooleanClause(TermQuery("body", "socket"), Occur.Should),
                    BooleanClause(TermQuery("body", "timeout"), Occur.Should),
                ),
                2.0f,
            ),
            parser.parse("(socket OR timeout)^2"),
        )
    }
}
