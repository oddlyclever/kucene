package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.WildcardQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class SurroundAndExtendableQueryParserTest {
    @Test
    fun surroundParsesOperatorsPrecedenceAndProximity() {
        val qp = SurroundQueryParser()

        val ordered = qp.parse("alpha 3w beta", "body")
        val near = assertIs<SpanNearQuery>(ordered)
        assertEquals(2, near.slop)
        assertEquals(true, near.inOrder)
        assertEquals(2, near.clauses.size)

        val prefixUnordered = qp.parse("2n(alpha, beta, gamma)", "body")
        val near3 = assertIs<SpanNearQuery>(prefixUnordered)
        assertEquals(1, near3.slop)
        assertEquals(false, near3.inOrder)
        assertEquals(3, near3.clauses.size)

        val multiField = qp.parse("title:body: search*", "default")
        val bq = assertIs<BooleanQuery>(multiField)
        assertEquals(2, bq.clauses.size)
        assertEquals(Occur.Should, bq.clauses[0].occur)
        assertEquals(PrefixQuery("title", "search"), bq.clauses[0].query)
        assertEquals(PrefixQuery("body", "search"), bq.clauses[1].query)

        val weighted = qp.parse("(alpha w beta)^2.5", "body")
        val boost = assertIs<BoostQuery>(weighted)
        assertEquals(2.5f, boost.boost)
        assertIs<SpanNearQuery>(boost.query)

        val trunc = qp.parse("te?t*", "body")
        assertEquals(WildcardQuery("body", "te?t*"), trunc)

        val notQ = qp.parse("alpha NOT beta", "body")
        val notBq = assertIs<BooleanQuery>(notQ)
        assertEquals(Occur.Must, notBq.clauses[0].occur)
        assertEquals(Occur.MustNot, notBq.clauses[1].occur)

        assertFailsWith<QueryParseException> { qp.parse("") }
        assertFailsWith<QueryParseException> { qp.parse("ab*") }
        assertFailsWith<QueryParseException> { qp.parse("a?b*") }
        assertFailsWith<QueryParseException> { qp.parse("(a AND b) w c") }
        assertFailsWith<QueryParseException> { qp.parse("(a NOT b) n c") }
        assertFailsWith<QueryParseException> { qp.parse("(title:a) w b") }
        assertFailsWith<QueryParseException> { qp.parse("alpha^0") }
    }

    @Test
    fun surroundSearchFindsProximityMatches() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(StringField("id", "1"), TextField("body", "quick brown fox jumps high")))
        index.addDocument(Document.of(StringField("id", "2"), TextField("body", "fox brown quick jumps")))
        index.addDocument(Document.of(StringField("id", "3"), TextField("body", "quick alpha beta gamma fox")))

        fun hits(query: String): Set<String> =
            index.search(SurroundQueryParser.parse(query, "body"), topN = 10).scoreDocs
                .map { index.document(it.docId).get("id")!! }
                .toSet()

        assertEquals(setOf("1"), hits("quick 2w fox"))
        assertEquals(setOf("1", "2"), hits("quick 2n fox"))
        assertEquals(setOf("1"), hits("(quick OR slow) 2w (fox OR hound)"))
        assertEquals(setOf("2", "3"), hits("fox NOT (quick 2w fox)"))
        assertEquals(setOf("1", "2", "3"), hits("qui* AND bro* OR gam*"))
    }

    @Test
    fun extendableQueryParserAndQueryParserEscapeWork() {
        assertEquals("a\\+b\\:c\\*d\\?e", QueryParser.escape("a+b:c*d?e"))

        val ext = Extensions('_').apply {
            add("exact") { q -> TermQuery(q.field, q.rawQueryString) }
        }
        assertEquals('_', ext.extensionFieldDelimiter)
        assertEquals("title_exact", ext.buildExtensionField("exact", "title"))
        assertEquals("_exact", ext.buildExtensionField("exact"))
        assertEquals("title" to "exact", ext.splitExtensionField("body", "title_exact"))
        assertEquals("body" to "exact", ext.splitExtensionField("body", "_exact"))
        assertEquals("title" to null, ext.splitExtensionField("body", "title"))

        val parser = ExtendableQueryParser("body", StandardAnalyzer, ext)
        assertEquals(TermQuery("body", "MixedCase"), parser.parse("_exact:MixedCase"))
        assertEquals(TermQuery("title", "hello+world"), parser.parse("title_exact:\"hello+world\""))
        assertEquals(TermQuery("title", "mixedcase"), parser.parse("title:MixedCase"))

        val colonExt = Extensions().apply {
            add("tag") { q -> TermQuery(q.field, "tag:${q.rawQueryString}") }
        }
        val colonParser = ExtendableQueryParser("body", StandardAnalyzer, colonExt)
        assertEquals(
            TermQuery("title", "tag:v1"),
            colonParser.parse("${colonExt.buildExtensionField("tag", "title")}:v1"),
        )
    }
}
