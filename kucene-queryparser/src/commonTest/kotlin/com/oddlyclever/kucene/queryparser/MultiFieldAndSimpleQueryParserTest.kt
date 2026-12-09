package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.FuzzyQuery
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.WildcardQuery
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class MultiFieldAndSimpleQueryParserTest {
    @Test
    fun multiFieldExpandsAcrossFieldsWithOptionalBoostsAndOperators() {
        val parser = MultiFieldQueryParser(
            fields = listOf("title", "body"),
            boosts = mapOf("title" to 3.0f, "body" to 1.0f),
        )
        val single = assertIs<BooleanQuery>(parser.parse("search"))
        assertEquals(
            listOf(
                BooleanClause(BoostQuery(TermQuery("title", "search"), 3.0f), Occur.Should),
                BooleanClause(TermQuery("body", "search").let { BoostQuery(it, 1.0f) }, Occur.Should),
            ),
            single.clauses,
        )

        val andParser = MultiFieldQueryParser(
            fields = arrayOf("title", "body"),
            analyzer = StandardAnalyzer,
            defaultOperator = DefaultOperator.And,
        )
        val twoTerms = assertIs<BooleanQuery>(andParser.parse("kotlin search"))
        assertEquals(2, twoTerms.clauses.size)
        assertEquals(Occur.Must, twoTerms.clauses[0].occur)
        assertEquals(Occur.Must, twoTerms.clauses[1].occur)

        val explicit = parser.parse("title:kucene")
        assertEquals(TermQuery("title", "kucene"), explicit)

        val phrase = assertIs<BooleanQuery>(parser.parse("\"full text\"~2"))
        assertEquals(2, phrase.clauses.size)
        val boostedPhrase = assertIs<BoostQuery>(phrase.clauses[0].query)
        assertEquals(3.0f, boostedPhrase.boost)
        assertEquals(PhraseQuery("title", listOf("full", "text"), slop = 2), boostedPhrase.query)

        assertIs<BooleanQuery>(parser.parse("kuc*"))
        assertIs<BooleanQuery>(parser.parse("k?cene"))
        assertIs<BooleanQuery>(parser.parse("kucne~1"))
        assertIs<BooleanQuery>(parser.parse("/kuc.*/"))
        assertIs<BooleanQuery>(parser.parse("[alpha TO zeta]"))
        assertIs<WildcardQuery>(assertIs<BoostQuery>(parser.parse("title:k?c*")).query)
        assertIs<PrefixQuery>(assertIs<BoostQuery>(parser.parse("title:kuc*")).query)
        assertIs<FuzzyQuery>(assertIs<BoostQuery>(parser.parse("title:kuc~1")).query)
        assertIs<RegexpQuery>(assertIs<BoostQuery>(parser.parse("title:/kuc/")).query)
        assertIs<TermRangeQuery>(assertIs<BoostQuery>(parser.parse("title:[a TO z]")).query)
    }

    @Test
    fun multiFieldStaticParseOverloadsAndValidation() {
        val q1 = assertIs<BooleanQuery>(
            MultiFieldQueryParser.parse(listOf("kotlin", "search"), listOf("title", "body")),
        )
        assertEquals(
            listOf(
                BooleanClause(TermQuery("title", "kotlin"), Occur.Should),
                BooleanClause(TermQuery("body", "search"), Occur.Should),
            ),
            q1.clauses,
        )

        val q2 = assertIs<BooleanQuery>(
            MultiFieldQueryParser.parse("search", listOf("title", "body", "spam"), listOf(Occur.Should, Occur.Must, Occur.MustNot)),
        )
        assertEquals(listOf(Occur.Should, Occur.Must, Occur.MustNot), q2.clauses.map { it.occur })

        val q3 = assertIs<BooleanQuery>(
            MultiFieldQueryParser.parse(
                queries = listOf("kotlin", "engine", "noise"),
                fields = listOf("title", "body", "spam"),
                flags = listOf(Occur.Should, Occur.Must, Occur.MustNot),
            ),
        )
        assertEquals(
            listOf(
                BooleanClause(TermQuery("title", "kotlin"), Occur.Should),
                BooleanClause(TermQuery("body", "engine"), Occur.Must),
                BooleanClause(TermQuery("spam", "noise"), Occur.MustNot),
            ),
            q3.clauses,
        )

        assertFailsWith<IllegalArgumentException> {
            MultiFieldQueryParser.parse(listOf("a"), listOf("title", "body"))
        }
        assertFailsWith<IllegalArgumentException> {
            MultiFieldQueryParser.parse("a", listOf("title", "body"), listOf(Occur.Must))
        }
        assertFailsWith<IllegalArgumentException> {
            MultiFieldQueryParser.parse(listOf("a"), listOf("title"), listOf(Occur.Must, Occur.Should))
        }
    }

    @Test
    fun simpleQueryParserOperatorsWeightsAndForgivingSyntax() {
        val single = SimpleQueryParser(field = "body")
        assertEquals(MatchAllDocsQuery, single.parse("*"))
        assertEquals(MatchAllDocsQuery, single.parse("  *  "))
        assertEquals(BooleanQuery(emptyList()), single.parse(""))
        assertEquals(BooleanQuery(emptyList()), single.parse("   "))
        assertEquals(TermQuery("body", "hello"), single.parse("(((hello"))
        assertEquals(TermQuery("body", "hello"), single.parse("hello)))"))
        assertEquals(TermQuery("body", "unterminated"), single.parse("\"unterminated"))
        assertEquals(TermQuery("body", "double"), single.parse("--double"))

        val negated = assertIs<BooleanQuery>(single.parse("-spam"))
        assertEquals(
            listOf(
                BooleanClause(TermQuery("body", "spam"), Occur.MustNot),
                BooleanClause(MatchAllDocsQuery, Occur.Should),
            ),
            negated.clauses,
        )

        val weighted = SimpleQueryParser(
            weights = mapOf("title" to 3.0f, "body" to 1.0f),
        )
        val term = assertIs<BooleanQuery>(weighted.parse("kucene"))
        assertEquals(
            listOf(
                BooleanClause(BoostQuery(TermQuery("title", "kucene"), 3.0f), Occur.Should),
                BooleanClause(TermQuery("body", "kucene"), Occur.Should),
            ),
            term.clauses,
        )

        weighted.defaultOperator = Occur.Must
        val multi = assertIs<BooleanQuery>(weighted.parse("fast search"))
        assertEquals(listOf(Occur.Must, Occur.Must), multi.clauses.map { it.occur })

        val phrase = assertIs<PhraseQuery>(single.parse("\"quick fox\"~2"))
        assertEquals(PhraseQuery("body", listOf("quick", "fox"), slop = 2), phrase)
        assertFailsWith<IllegalArgumentException> {
            single.defaultOperator = Occur.MustNot
        }

        val disabled = SimpleQueryParser(
            field = "body",
            flags = SimpleQueryParser.AND_OPERATOR or SimpleQueryParser.WHITESPACE_OPERATOR,
        )
        assertEquals(TermQuery("body", "foo"), disabled.parse("-foo"))
        assertEquals(
            BooleanQuery(
                listOf(
                    BooleanClause(TermQuery("body", "a"), Occur.Should),
                    BooleanClause(TermQuery("body", "b"), Occur.Should),
                ),
            ),
            disabled.parse("\"a b\""),
        )

        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "1"), TextField("title", "Kucene"), TextField("body", "full text search")))
        index.addDocument(Document.of(StringField("id", "2"), TextField("title", "Notes"), TextField("body", "lucene compatible search")))
        val hits = index.search(weighted.parse("kucene | \"compatible search\"~1"), topN = 10)
        assertEquals(2, hits.scoreDocs.size)
    }
}
