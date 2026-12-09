package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.IntervalQuery
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MultiTermRewrite
import com.oddlyclever.kucene.MultiTermScoringQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.WildcardQuery
import com.oddlyclever.kucene.queryparser.flexible.core.QueryNodeException
import com.oddlyclever.kucene.queryparser.flexible.core.QueryParserHelper
import com.oddlyclever.kucene.queryparser.flexible.core.parser.EscapeQuerySyntax
import com.oddlyclever.kucene.queryparser.flexible.precedence.processors.PrecedenceQueryNodeProcessorPipeline
import com.oddlyclever.kucene.queryparser.flexible.standard.builders.StandardQueryTreeBuilder
import com.oddlyclever.kucene.queryparser.flexible.standard.config.FuzzyConfig
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.ConfigurationKeys
import com.oddlyclever.kucene.queryparser.flexible.standard.config.StandardQueryConfigHandler.Operator
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.After
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.AnalyzedText
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.AtLeast
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Before
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.ContainedBy
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Containing
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Extend
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.FuzzyTerm
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.MaxGaps
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.MaxWidth
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NonOverlapping
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotContainedBy
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotContaining
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.NotWithin
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Or
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Ordered
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Overlapping
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Phrase
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Unordered
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.UnorderedNoOverlaps
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Wildcard
import com.oddlyclever.kucene.queryparser.flexible.standard.nodes.intervalfn.Within
import com.oddlyclever.kucene.queryparser.flexible.standard.parser.EscapeQuerySyntaxImpl
import com.oddlyclever.kucene.queryparser.flexible.standard.parser.ParseException
import com.oddlyclever.kucene.queryparser.flexible.standard.parser.StandardSyntaxParser
import com.oddlyclever.kucene.queryparser.flexible.standard.processors.StandardQueryNodeProcessorPipeline
import com.oddlyclever.kucene.queryparser.xml.builders.SpanTermBuilder
import com.oddlyclever.kucene.queryparser.xml.builders.TermQueryBuilder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

class FlexibleStandardAndPrecedenceTest {

    private fun newHelper(
        precedence: Boolean = false,
        configure: (StandardQueryConfigHandler) -> Unit = {},
    ): QueryParserHelper {
        val config = StandardQueryConfigHandler().apply(configure)
        val pipeline = if (precedence) {
            PrecedenceQueryNodeProcessorPipeline(config)
        } else {
            StandardQueryNodeProcessorPipeline(config)
        }
        return QueryParserHelper(
            config = config,
            syntaxParser = StandardSyntaxParser(),
            processor = pipeline,
            builder = StandardQueryTreeBuilder(),
        )
    }

    @Test
    fun escapeAndDiscardEscapeCharHandleUnicodeAndSpecials() {
        val escaper = EscapeQuerySyntaxImpl()
        assertEquals("a\\:b+c", escaper.escape("a:b+c", EscapeQuerySyntax.Type.NORMAL).toString())
        assertEquals("\\+term", escaper.escape("+term", EscapeQuerySyntax.Type.NORMAL).toString())
        assertEquals("say \\\"hi\\\"", escaper.escape("say \"hi\"", EscapeQuerySyntax.Type.STRING).toString())
        assertEquals("\\AND", escaper.escape("AND", EscapeQuerySyntax.Type.NORMAL).toString())

        val unesc = EscapeQuerySyntaxImpl.discardEscapeChar("foo\\:bar\\u0041baz")
        assertEquals("foo:barAbaz", unesc.toString())
        assertTrue(unesc.wasEscaped(3))

        assertFailsWith<ParseException> { EscapeQuerySyntaxImpl.discardEscapeChar("bad\\u12") }
        assertFailsWith<ParseException> { EscapeQuerySyntaxImpl.discardEscapeChar("bad\\") }
        assertFailsWith<ParseException> { EscapeQuerySyntaxImpl.discardEscapeChar("bad\\u12GZ") }
    }

    @Test
    fun allIntervalFunctionsFormatAndBuildSources() {
        val a = AnalyzedText("alpha")
        val b = AnalyzedText("beta gamma")
        val c = AnalyzedText("delta")
        assertEquals("alpha", a.toString())
        assertEquals("\"beta gamma\"", b.toString())

        val fns = listOf(
            After(a, c),
            AtLeast(2, listOf(a, c)),
            Before(a, c),
            ContainedBy(a, c),
            Containing(a, c),
            Extend(a, 1, 2),
            FuzzyTerm("alpha", 1, 20),
            MaxGaps(2, Ordered(listOf(a, c))),
            MaxWidth(5, Unordered(listOf(a, c))),
            NonOverlapping(a, c),
            NotContainedBy(a, c),
            NotContaining(a, c),
            NotWithin(a, 2, c),
            Or(listOf(a, c)),
            Overlapping(a, c),
            Phrase(listOf(a, c)),
            UnorderedNoOverlaps(a, c),
            Wildcard("al*"),
            Wildcard("al*", 16),
            Within(a, 3, c),
        )
        for (fn in fns) {
            assertTrue(fn.toString().startsWith("fn:"))
            fn.toIntervalSource("body", StandardAnalyzer)
        }
    }

    @Test
    fun flexibleStandardPipelineParsesAndSearchesFullSyntax() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document.of(
                StringField("id", "doc1"),
                TextField("body", "quick brown fox jumps over lazy dog"),
                IntPointField("year", 2024),
                DoublePointField("score", 9.5),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "doc2"),
                TextField("body", "quick red fox sleeps beside cat"),
                IntPointField("year", 2020),
                DoublePointField("score", 4.2),
            ),
        )

        val helper = newHelper { cfg ->
            cfg.set(ConfigurationKeys.POINTS_CONFIG_MAP, mapOf(
                "year" to PointsConfig(PointsType.Int),
                "score" to PointsConfig(PointsType.Double),
            ))
            cfg.set(ConfigurationKeys.FUZZY_CONFIG, FuzzyConfig().apply { setPrefixLength(1) })
        }

        val phraseQ = assertIs<PhraseQuery>(helper.parse("\"quick brown fox\"~2", "body"))
        assertEquals(2, phraseQ.slop)
        assertEquals("doc1", index.document(index.search(phraseQ).scoreDocs[0].docId).get("id"))

        val prefixQ = assertIs<PrefixQuery>(helper.parse("qu*", "body"))
        assertEquals(PrefixQuery("body", "qu"), prefixQ)

        assertFailsWith<QueryNodeException> { helper.parse("*fox", "body") }

        val wildHelper = newHelper { it.set(ConfigurationKeys.ALLOW_LEADING_WILDCARD, true) }
        assertIs<WildcardQuery>(wildHelper.parse("*fox", "body"))

        val fuzzyQ = assertIs<FuzzyQuery>(helper.parse("quikc~2", "body"))
        assertEquals(1, fuzzyQ.prefixLength)

        val regexpQ = assertIs<RegexpQuery>(helper.parse("/f.x/", "body"))
        assertEquals(RegexpQuery("body", "f.x"), regexpQ)

        val openRangeQ = assertIs<TermRangeQuery>(helper.parse("body:[alpha TO *]", "body"))
        assertEquals(TermRangeQuery("body", "alpha", null, includeLower = true, includeUpper = true), openRangeQ)

        val ltRangeQ = assertIs<LongRangeQuery>(helper.parse("year<2022", "body"))
        assertEquals(1, index.search(ltRangeQ).totalHits)

        val dblRangeQ = assertIs<DoubleRangeQuery>(helper.parse("score:[9.0 TO 10.0]", "body"))
        assertEquals(1, index.search(dblRangeQ).totalHits)

        assertEquals(MatchAllDocsQuery, helper.parse("*:*", "body"))

        val msmQ = assertIs<BooleanQuery>(helper.parse("(quick brown dog)@3", "body"))
        assertEquals(3, msmQ.minimumNumberShouldMatch)
        assertEquals(1, index.search(msmQ).totalHits)

        val intervalQ = assertIs<IntervalQuery>(helper.parse("body:fn:ordered(quick fox)", "body"))
        assertEquals(2, index.search(intervalQ).totalHits)

        val scoringHelper = newHelper {
            it.set(ConfigurationKeys.MULTI_TERM_REWRITE_METHOD, MultiTermRewrite.ScoringBoolean)
        }
        assertIs<MultiTermScoringQuery>(scoringHelper.parse("qu*", "body"))

        val boostedHelper = newHelper {
            it.set(ConfigurationKeys.FIELD_BOOST_MAP, mapOf("body" to 3.0f))
        }
        val boostedQ = assertIs<BoostQuery>(boostedHelper.parse("fox", "body"))
        assertEquals(3.0f, boostedQ.boost)
    }

    @Test
    fun precedencePipelineDiffersFromStandardOnAndOrPrecedence() {
        val stdHelper = newHelper(precedence = false)
        val precHelper = newHelper(precedence = true)

        val stdQ = assertIs<BooleanQuery>(stdHelper.parse("a OR b AND c", "f"))
        assertEquals(
            BooleanQuery(
                listOf(
                    BooleanClause(TermQuery("f", "a"), Occur.Should),
                    BooleanClause(TermQuery("f", "b"), Occur.Must),
                    BooleanClause(TermQuery("f", "c"), Occur.Must),
                ),
            ),
            stdQ,
        )

        val precQ = assertIs<BooleanQuery>(precHelper.parse("a OR b AND c", "f"))
        assertEquals(
            BooleanQuery(
                listOf(
                    BooleanClause(TermQuery("f", "a"), Occur.Should),
                    BooleanClause(
                        BooleanQuery(
                            listOf(
                                BooleanClause(TermQuery("f", "b"), Occur.Must),
                                BooleanClause(TermQuery("f", "c"), Occur.Must),
                            ),
                        ),
                        Occur.Should,
                    ),
                ),
            ),
            precQ,
        )

        // With PrecedenceQueryNodeProcessorPipeline, a document having only "a" matches,
        // whereas in StandardQueryParser without precedence (+b +c must match!).
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(TextField("f", "a")))
        assertEquals(0, index.search(stdQ).totalHits)
        assertEquals(1, index.search(precQ).totalHits)
    }

    @Test
    fun promotedXmlBuildersConstructQueriesDirectly() {
        val termElem = XmlElement("TermQuery", mapOf("fieldName" to "body"), emptyList(), "hello")
        assertEquals(TermQuery("body", "hello"), TermQueryBuilder().getQuery(termElem))

        val spanElem = XmlElement("SpanTerm", mapOf("fieldName" to "body"), emptyList(), "world")
        assertEquals(com.oddlyclever.kucene.SpanTermQuery("body", "world"), SpanTermBuilder().getSpanQuery(spanElem))
    }
}
