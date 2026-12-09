package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class QueryParserUtilTest {

    @Test
    fun parseOverloadsValidateArgumentsAndCombineClauses() {
        assertFailsWith<IllegalArgumentException> {
            QueryParserUtil.parse(listOf("a"), listOf("f1", "f2"))
        }
        assertFailsWith<IllegalArgumentException> {
            QueryParserUtil.parse("a", listOf("f1", "f2"), listOf(Occur.Should))
        }
        assertFailsWith<IllegalArgumentException> {
            QueryParserUtil.parse(listOf("a"), listOf("f1", "f2"), listOf(Occur.Should, Occur.Must))
        }

        val q1 = assertIs<BooleanQuery>(
            QueryParserUtil.parse(listOf("kotlin", "search"), listOf("title", "body")),
        )
        assertEquals(listOf(Occur.Should, Occur.Should), q1.clauses.map { it.occur })

        val q2 = assertIs<BooleanQuery>(
            QueryParserUtil.parse(
                "lucene",
                listOf("title", "body", "archived"),
                listOf(Occur.Should, Occur.Must, Occur.MustNot),
            ),
        )
        assertEquals(listOf(Occur.Should, Occur.Must, Occur.MustNot), q2.clauses.map { it.occur })

        val q3 = assertIs<BooleanQuery>(
            QueryParserUtil.parse(
                listOf("kotlin", "index", "legacy"),
                listOf("title", "body", "tag"),
                listOf(Occur.Should, Occur.Must, Occur.MustNot),
            ),
        )
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "0"), TextField("title", "kotlin"), TextField("body", "index"), TextField("tag", "modern")))
        index.addDocument(Document.of(StringField("id", "1"), TextField("title", "kotlin"), TextField("body", "index"), TextField("tag", "legacy")))
        index.addDocument(Document.of(StringField("id", "2"), TextField("title", "java"), TextField("body", "index"), TextField("tag", "modern")))
        val hits = index.search(q3, 10)
        assertEquals(setOf(0, 2), hits.scoreDocs.map { it.docId }.toSet())

        val bqWithSingleClause: BooleanClause = q1.clauses.first()
        assertEquals(Occur.Should, bqWithSingleClause.occur)
    }

    @Test
    fun escapePrefixesFlexibleSyntaxCharacters() {
        val raw = """a\b+c-d!e(f)g:h^i[j]k"l{m}n~o*p?q|r&s/t=u<v>w@x"""
        val expected = """a\\b\+c\-d\!e\(f\)g\:h\^i\[j\]k\"l\{m\}n\~o\*p\?q\|r\&s\/t=u<v>w@x"""
        assertEquals(expected, QueryParserUtil.escape(raw))
        assertEquals("plain123", QueryParserUtil.escape("plain123"))
    }
}
