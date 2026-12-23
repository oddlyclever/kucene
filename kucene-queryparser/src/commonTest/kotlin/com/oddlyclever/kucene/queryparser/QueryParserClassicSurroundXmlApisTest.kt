package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.queryparser.charstream.CharStream
import com.oddlyclever.kucene.queryparser.charstream.FastCharStream
import com.oddlyclever.kucene.queryparser.classic.ParseException
import com.oddlyclever.kucene.queryparser.classic.QueryParserBase
import com.oddlyclever.kucene.queryparser.classic.QueryParserConstants
import com.oddlyclever.kucene.queryparser.classic.QueryParserTokenManager
import com.oddlyclever.kucene.queryparser.classic.TokenMgrError
import com.oddlyclever.kucene.queryparser.surround.parser.ParseException as SurroundParseException
import com.oddlyclever.kucene.queryparser.surround.parser.QueryParserConstants as SurroundConstants
import com.oddlyclever.kucene.queryparser.surround.parser.QueryParserTokenManager as SurroundTokenManager
import com.oddlyclever.kucene.queryparser.surround.parser.TokenMgrError as SurroundTokenMgrError
import com.oddlyclever.kucene.queryparser.surround.query.BasicQueryFactory
import com.oddlyclever.kucene.queryparser.surround.query.ComposedQuery
import com.oddlyclever.kucene.queryparser.surround.query.DistanceSubQuery
import com.oddlyclever.kucene.queryparser.surround.query.SpanNearClauseFactory
import com.oddlyclever.kucene.queryparser.surround.query.SrndTermQuery
import com.oddlyclever.kucene.queryparser.surround.query.TooManyBasicQueries
import com.oddlyclever.kucene.queryparser.xml.DOMUtils
import com.oddlyclever.kucene.queryparser.xml.ParserException
import com.oddlyclever.kucene.queryparser.xml.builders.SpanBuilderBase
import com.oddlyclever.kucene.queryparser.xml.builders.SpanQueryBuilder
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueryParserClassicSurroundXmlApisTest {

    @Test
    fun charStreamAndClassicApisWork() {
        val cs: CharStream = FastCharStream("hello world")
        assertEquals('h', cs.BeginToken())
        assertEquals('e', cs.readChar())
        assertEquals('l', cs.readChar())
        assertEquals("hel", cs.GetImage())
        assertEquals(0, cs.getBeginColumn())
        assertEquals(3, cs.getEndColumn())
        assertContentEquals(charArrayOf('e', 'l'), cs.GetSuffix(2))
        cs.backup(1)
        assertEquals('l', cs.readChar())
        cs.Done()
        assertFailsWith<IllegalStateException> { cs.readChar() }

        val tm = QueryParserTokenManager(FastCharStream("title:\"a b\"~2 +foo* -bar^2.5 [1 TO 10] /reg.*/"))
        val kinds = tm.tokenizeAll().map { it.kind to it.image }
        assertEquals(
            listOf(
                QueryParserConstants.TERM to "title",
                QueryParserConstants.COLON to ":",
                QueryParserConstants.QUOTED to "\"a b\"",
                QueryParserConstants.FUZZY_SLOP to "~2",
                QueryParserConstants.PLUS to "+",
                QueryParserConstants.PREFIXTERM to "foo*",
                QueryParserConstants.MINUS to "-",
                QueryParserConstants.TERM to "bar",
                QueryParserConstants.CARAT to "^",
                QueryParserConstants.NUMBER to "2.5",
                QueryParserConstants.RANGEIN_START to "[",
                QueryParserConstants.RANGE_GOOP to "1",
                QueryParserConstants.RANGE_TO to "TO",
                QueryParserConstants.RANGE_GOOP to "10",
                QueryParserConstants.RANGEIN_END to "]",
                QueryParserConstants.REGEXPTERM to "/reg.*/",
            ),
            kinds,
        )

        val err = ParseException("bad\n\"token\"")
        assertTrue(ParseException.addEscapes("a\nb\"c").contains("\\n"))
        assertEquals(TokenMgrError.LEXICAL_ERROR, TokenMgrError("lex").errorCode)
        assertEquals("escaped\\:colon", QueryParserBase.escape("escaped:colon"))

        var lastStreamImage = ""
        val customBase = object : QueryParserBase("body") {
            override fun ReInit(stream: CharStream) {
                lastStreamImage = buildString {
                    while (true) {
                        val ch = try {
                            stream.readChar()
                        } catch (_: IllegalStateException) {
                            break
                        }
                        append(ch)
                    }
                }
            }

            override fun TopLevelQuery(field: String): Query = TermQuery(field, lastStreamImage)
        }
        assertEquals("body", customBase.getField())
        assertEquals(TermQuery("body", "lucene"), customBase.parse("lucene"))
    }

    @Test
    fun surroundParserAndQueryApisWork() {
        val stm = SurroundTokenManager(FastCharStream("alpha 2W (beta OR gamma*)^1.5"))
        val toks = stm.tokenizeAll().map { it.kind to it.image }
        assertEquals(
            listOf(
                SurroundConstants.TERM to "alpha",
                SurroundConstants.W to "2W",
                SurroundConstants.LPAREN to "(",
                SurroundConstants.TERM to "beta",
                SurroundConstants.OR to "OR",
                SurroundConstants.SUFFIXTERM to "gamma*",
                SurroundConstants.RPAREN to ")",
                SurroundConstants.CARAT to "^",
                SurroundConstants.NUMBER to "1.5",
            ),
            toks,
        )
        assertEquals(SurroundTokenMgrError.LEXICAL_ERROR, SurroundTokenMgrError("x").errorCode)
        assertTrue(SurroundParseException("bad").message!!.isNotEmpty())

        val bqf = BasicQueryFactory(maxBasicQueries = 2)
        assertEquals(2, bqf.getMaxBasicQueries())
        assertEquals(TermQuery("f", "a"), bqf.newTermQuery("f", "a"))
        assertEquals(SpanTermQuery("f", "b"), bqf.newSpanTermQuery("f", "b"))
        assertEquals(2, bqf.getNrQueriesMade())
        assertFailsWith<TooManyBasicQueries> { bqf.newTermQuery("f", "c") }

        val composed = object : ComposedQuery(
            queries = listOf(SrndTermQuery("one", false), SrndTermQuery("two", false)),
            operatorInfix = true,
            opName = "OR",
        ) {
            override fun makeQueryNoBoost(fieldName: String): Query = TermQuery(fieldName, "or")

            override fun makeLuceneQueryFieldNoBoost(fieldName: String?, qf: BasicQueryFactory): Query = TermQuery(fieldName!!, "or")
        }
        assertEquals("OR", composed.getOperatorName())
        assertEquals(2, composed.getNrSubQueries())
        assertEquals(2, composed.makeLuceneSubQueriesField("f", BasicQueryFactory()).size)
        assertTrue(composed.toString().contains(" OR "))

        val sncf = SpanNearClauseFactory("body", BasicQueryFactory())
        val distSub = object : DistanceSubQuery {
            override fun distanceSubQueryNotAllowed(): String? = null
            override fun addSpanQueries(sncf: SpanNearClauseFactory) {
                sncf.addTermWeighted("first", 1.0f)
                sncf.addTermWeighted("second", 2.0f)
            }
        }
        assertNull(distSub.distanceSubQueryNotAllowed())
        distSub.addSpanQueries(sncf)
        assertEquals(2, sncf.size())
        val clause = sncf.makeSpanClause()
        assertTrue(clause is SpanOrQuery)
        sncf.clear()
        assertEquals(0, sncf.size())
    }

    @Test
    fun xmlDomUtilsAndBuildersWork() {
        val child = XmlElement(
            tagName = "Term",
            attributes = mapOf("weight" to "2.5", "count" to "4", "enabled" to "true"),
            children = emptyList(),
            textContent = "  hello  ",
        )
        val root = XmlElement(
            tagName = "BooleanQuery",
            attributes = mapOf("fieldName" to "body"),
            children = listOf(child),
            textContent = "",
        )
        child.parent = root

        assertEquals(child, DOMUtils.getFirstChildElement(root))
        assertEquals(child, DOMUtils.getChildByTagOrFail(root, "Term"))
        assertEquals("hello", DOMUtils.getNonBlankTextOrFail(child))
        assertEquals("hello", DOMUtils.getChildTextByTagName(root, "Term"))
        assertEquals("body", DOMUtils.getAttributeWithInheritanceOrFail(child, "fieldName"))
        assertEquals(2.5f, DOMUtils.getAttribute(child, "weight", 1.0f))
        assertEquals(4, DOMUtils.getAttribute(child, "count", 0))
        assertEquals(true, DOMUtils.getAttribute(child, "enabled", false))
        assertEquals("fallback", DOMUtils.getAttribute(child, "missing", "fallback"))
        assertFailsWith<ParserException> { DOMUtils.getAttributeOrFail(child, "missing") }
        assertFailsWith<ParserException> { DOMUtils.getNonBlankTextOrFail(root) }

        val spanBuilder: SpanQueryBuilder = object : SpanBuilderBase() {
            override fun getSpanQuery(element: XmlElement): SpanQuery =
                SpanNearQuery(listOf(SpanTermQuery("body", DOMUtils.getNonBlankTextOrFail(element))), 1, true)
        }
        val built = spanBuilder.getQuery(child)
        assertTrue(built is SpanNearQuery)
    }
}
