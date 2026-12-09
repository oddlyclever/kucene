package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.queryparser.charstream.FastCharStream
import com.oddlyclever.kucene.queryparser.classic.QueryParserConstants
import com.oddlyclever.kucene.queryparser.classic.QueryParserTokenManager
import com.oddlyclever.kucene.queryparser.surround.parser.QueryParserConstants as SurroundConstants
import com.oddlyclever.kucene.queryparser.surround.parser.QueryParserTokenManager as SurroundTokenManager
import com.oddlyclever.kucene.queryparser.surround.query.BasicQueryFactory
import com.oddlyclever.kucene.queryparser.surround.query.SpanNearClauseFactory
import com.oddlyclever.kucene.queryparser.surround.query.TooManyBasicQueries
import com.oddlyclever.kucene.queryparser.xml.DOMUtils
import com.oddlyclever.kucene.queryparser.xml.ParserException
import org.apache.lucene.index.Term
import org.apache.lucene.queryparser.charstream.FastCharStream as LuceneFastCharStream
import org.apache.lucene.queryparser.classic.QueryParserConstants as LuceneClassicConstants
import org.apache.lucene.queryparser.classic.QueryParserTokenManager as LuceneClassicTokenManager
import org.apache.lucene.queryparser.surround.parser.QueryParserConstants as LuceneSurroundConstants
import org.apache.lucene.queryparser.surround.parser.QueryParserTokenManager as LuceneSurroundTokenManager
import org.apache.lucene.queryparser.surround.query.BasicQueryFactory as LuceneBasicQueryFactory
import org.apache.lucene.queryparser.surround.query.TooManyBasicQueries as LuceneTooManyBasicQueries
import org.apache.lucene.queryparser.xml.DOMUtils as LuceneDOMUtils
import org.apache.lucene.queryparser.xml.ParserException as LuceneParserException
import org.xml.sax.InputSource
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneQueryParserClassicSurroundXmlParityTest {

    @Test
    fun charStreamAndClassicTokenManagerMatchLucene106() {
        val sample = "title:\"hello world\"~2 +foo* -bar^1.5 [1 TO 10] /reg.*/"
        val lCs = LuceneFastCharStream(StringReader(sample))
        val kCs = FastCharStream(sample)
        assertEquals(lCs.BeginToken(), kCs.BeginToken())
        assertEquals(lCs.readChar(), kCs.readChar())
        assertEquals(lCs.GetImage(), kCs.GetImage())
        assertEquals(lCs.beginColumn, kCs.getBeginColumn())
        assertEquals(lCs.endColumn, kCs.getEndColumn())
        assertContentEquals(lCs.GetSuffix(2), kCs.GetSuffix(2))
        lCs.backup(1)
        kCs.backup(1)
        assertEquals(lCs.readChar(), kCs.readChar())

        val lTm = LuceneClassicTokenManager(LuceneFastCharStream(StringReader(sample)))
        val lTokens = ArrayList<Pair<Int, String>>()
        while (true) {
            val tok = lTm.nextToken
            if (tok.kind == LuceneClassicConstants.EOF) break
            lTokens.add(tok.kind to tok.image)
        }
        val kTokens = QueryParserTokenManager(FastCharStream(sample)).tokenizeAll().map { it.kind to it.image }
        assertEquals(lTokens, kTokens)

        assertEquals(LuceneClassicConstants.AND, QueryParserConstants.AND)
        assertEquals(LuceneClassicConstants.OR, QueryParserConstants.OR)
        assertEquals(LuceneClassicConstants.NOT, QueryParserConstants.NOT)
        assertEquals(LuceneClassicConstants.WILDTERM, QueryParserConstants.WILDTERM)
        assertEquals(LuceneClassicConstants.REGEXPTERM, QueryParserConstants.REGEXPTERM)
    }

    @Test
    fun surroundTokenManagerBasicFactoryAndXmlDomUtilsMatchLucene106() {
        val surroundInput = "alpha 2W (beta OR gamma*)^1.5"
        val lStm = LuceneSurroundTokenManager(LuceneFastCharStream(StringReader(surroundInput)))
        val lSurroundToks = ArrayList<Pair<Int, String>>()
        while (true) {
            val tok = lStm.nextToken
            if (tok.kind == LuceneSurroundConstants.EOF) break
            lSurroundToks.add(tok.kind to tok.image)
        }
        val kSurroundToks = SurroundTokenManager(FastCharStream(surroundInput)).tokenizeAll().map { it.kind to it.image }
        assertEquals(lSurroundToks, kSurroundToks)

        val lBqf = LuceneBasicQueryFactory(2)
        val kBqf = BasicQueryFactory(2)
        assertEquals(lBqf.maxBasicQueries, kBqf.getMaxBasicQueries())
        lBqf.newTermQuery(Term("f", "a"))
        kBqf.newTermQuery("f", "a")
        lBqf.newSpanTermQuery(Term("f", "b"))
        kBqf.newSpanTermQuery("f", "b")
        assertEquals(lBqf.nrQueriesMade, kBqf.getNrQueriesMade())
        assertFailsWith<LuceneTooManyBasicQueries> { lBqf.newTermQuery(Term("f", "c")) }
        assertFailsWith<TooManyBasicQueries> { kBqf.newTermQuery("f", "c") }

        val sncf = SpanNearClauseFactory("f", BasicQueryFactory())
        sncf.addTermWeighted("one", 1.0f)
        assertEquals(1, sncf.size())

        val xmlText = "<BooleanQuery fieldName=\"body\"><TermQuery boost=\"2.0\" count=\"3\" ok=\"true\">hello</TermQuery></BooleanQuery>"
        val domRoot = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(InputSource(StringReader(xmlText))).documentElement
        val kTerm = XmlElement("TermQuery", mapOf("boost" to "2.0", "count" to "3", "ok" to "true"), emptyList(), "hello")
        val kRoot = XmlElement("BooleanQuery", mapOf("fieldName" to "body"), listOf(kTerm), "")
        kTerm.parent = kRoot

        val domTerm = LuceneDOMUtils.getChildByTagOrFail(domRoot, "TermQuery")
        val foundKTerm = DOMUtils.getChildByTagOrFail(kRoot, "TermQuery")
        assertEquals(LuceneDOMUtils.getNonBlankTextOrFail(domTerm), DOMUtils.getNonBlankTextOrFail(foundKTerm))
        assertEquals(
            LuceneDOMUtils.getAttributeWithInheritanceOrFail(domTerm, "fieldName"),
            DOMUtils.getAttributeWithInheritanceOrFail(foundKTerm, "fieldName"),
        )
        assertEquals(LuceneDOMUtils.getAttribute(domTerm, "boost", 1.0f), DOMUtils.getAttribute(foundKTerm, "boost", 1.0f))
        assertEquals(LuceneDOMUtils.getAttribute(domTerm, "count", 0), DOMUtils.getAttribute(foundKTerm, "count", 0))
        assertEquals(LuceneDOMUtils.getAttribute(domTerm, "ok", false), DOMUtils.getAttribute(foundKTerm, "ok", false))
        assertFailsWith<LuceneParserException> { LuceneDOMUtils.getChildByTagOrFail(domRoot, "Missing") }
        assertFailsWith<ParserException> { DOMUtils.getChildByTagOrFail(kRoot, "Missing") }
        val domEmpty = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(InputSource(StringReader("<Empty>  </Empty>"))).documentElement
        val kEmpty = XmlElement("Empty", emptyMap(), emptyList(), "  ")
        assertFailsWith<LuceneParserException> { LuceneDOMUtils.getNonBlankTextOrFail(domEmpty) }
        assertFailsWith<ParserException> { DOMUtils.getNonBlankTextOrFail(kEmpty) }
    }
}
