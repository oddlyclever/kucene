package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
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
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.RegexpQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.WildcardQuery
import kotlin.math.nextDown
import kotlin.math.nextUp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class StandardAndPrecedenceQueryParserTest {

    @Test
    fun booleanPrecedenceDiffersFromStandardFlattening() {
        val std = StandardQueryParser(StandardAnalyzer)
        val prec = PrecedenceQueryParser(StandardAnalyzer)

        // Standard flattens `a AND b OR c AND d` to `(+a +b +c +d)`
        assertEquals(
            std.parse("+a +b +c +d", "f"),
            std.parse("a AND b OR c AND d", "f"),
        )
        // Precedence groups conjunctions inside disjunction: `(+a +b) (+c +d)`
        assertEquals(
            prec.parse("(a AND b) OR (c AND d)", "f"),
            prec.parse("a AND b OR c AND d", "f"),
        )
        assertEquals(
            prec.parse("(a b) c", "f"),
            prec.parse("a OR b c", "f"),
        )
        assertEquals(
            prec.parse("(+a +b) c", "f"),
            prec.parse("a AND b c", "f"),
        )
        assertEquals(
            prec.parse("+a -b", "f"),
            prec.parse("a AND NOT b", "f"),
        )
        assertEquals(
            prec.parse("a -b", "f"),
            prec.parse("a OR NOT b", "f"),
        )
        assertEquals(
            prec.parse("a (-b +c)", "f"),
            prec.parse("a OR NOT b AND c", "f"),
        )

        // With DefaultOperator.And
        prec.defaultOperator = DefaultOperator.And
        std.defaultOperator = DefaultOperator.And

        assertEquals(
            prec.parse("(a AND b) OR (c AND d)", "f"),
            prec.parse("a AND b OR c AND d", "f"),
        )
        assertEquals(
            prec.parse("(+a +b) +c", "f"),
            prec.parse("a AND b c", "f"),
        )
        assertEquals(
            std.parse("+a +b +c", "f"),
            std.parse("a AND b c", "f"),
        )
        assertEquals(
            prec.parse("(+a -b) OR c", "f"),
            prec.parse("a AND NOT b OR c", "f"),
        )

        // Pure negation is preserved at top level
        assertEquals(
            BooleanQuery(listOf(BooleanClause(TermQuery("f", "spam"), Occur.MustNot))),
            prec.parse("NOT spam", "f"),
        )
    }

    @Test
    fun pointsConfigRelationalRangesMultiFieldsBoostsAndOptions() {
        val qp = StandardQueryParser(StandardAnalyzer).apply {
            pointsConfigMap = mapOf(
                "count" to PointsConfig(PointsType.Int),
                "price" to PointsConfig(PointsType.Long),
                "ratio" to PointsConfig(PointsType.Float),
                "score" to PointsConfig(PointsType.Double),
            )
            multiFields = listOf("title", "body")
            fieldsBoost = mapOf("title" to 3.0f)
            allowLeadingWildcard = false
            phraseSlop = 2
            fuzzyMinSim = 1.0f
            fuzzyPrefixLength = 1
        }

        // Exact & range points
        assertEquals(LongRangeQuery("count", 42L, 42L), qp.parse("count:42", "body"))
        assertEquals(LongRangeQuery("price", 11L, 49L), qp.parse("price:{10 TO 50}", "body"))
        assertEquals(LongRangeQuery("price", Long.MIN_VALUE, 100L), qp.parse("price<=100", "body"))
        assertEquals(LongRangeQuery("price", Long.MIN_VALUE, 99L), qp.parse("price < 100", "body"))
        assertEquals(LongRangeQuery("price", 11L, Long.MAX_VALUE), qp.parse("price > 10", "body"))
        assertEquals(LongRangeQuery("price", 10L, Long.MAX_VALUE), qp.parse("price >= 10", "body"))
        assertIs<MatchNoDocsQuery>(qp.parse("price:[50 TO 10]", "body"))
        assertIs<MatchNoDocsQuery>(qp.parse("count:{5 TO 5]", "body"))
        assertEquals(
            DoubleRangeQuery("ratio", Float.fromBits(1.5f.toBits() + 1).toDouble(), 2.5f.toDouble()),
            qp.parse("ratio:{1.5 TO 2.5]", "body"),
        )
        assertEquals(
            DoubleRangeQuery("score", 0.5, 4.5.nextDown()),
            qp.parse("score:[0.5 TO 4.5}", "body"),
        )
        assertFailsWith<QueryParseException> { qp.parse("price:notanumber", "body") }

        // Term range without PointsConfig + field=value + *:* + regexp + email with '@'
        assertEquals(TermRangeQuery("tag", null, "k", includeLower = true, includeUpper = false), qp.parse("tag < k", "body"))
        assertEquals(TermQuery("body", "lucene"), qp.parse("body=lucene", "body"))
        assertEquals(MatchAllDocsQuery, qp.parse("*:*", "body"))
        assertEquals(RegexpQuery("body", "ab+c"), qp.parse("/ab+c/", "body"))
        val kwQp = StandardQueryParser(Analyzer { _, s -> listOf(Token(s, 0, 0, s.length)) })
        assertEquals(TermQuery("body", "alice@example.com"), kwQp.parse("body:alice@example.com", "body"))

        // Leading wildcard guard
        assertFailsWith<QueryParseException> { qp.parse("body:*foo", "body") }
        assertFailsWith<QueryParseException> { qp.parse("body:?foo", "body") }
        qp.allowLeadingWildcard = true
        assertEquals(WildcardQuery("body", "*foo"), qp.parse("body:*foo", "body"))
        assertEquals(PrefixQuery("body", "qu"), qp.parse("body:qu*", "body"))

        // phraseSlop, fuzzyMinSim + fuzzyPrefixLength, enablePositionIncrements
        assertEquals(PhraseQuery("body", listOf("quick", "fox"), slop = 2), qp.parse("body:\"quick fox\"", "body"))
        assertEquals(PhraseQuery("body", listOf("quick", "fox"), slop = 4), qp.parse("body:\"quick fox\"~4", "body"))
        assertEquals(FuzzyQuery("body", "quikc", maxEdits = 1, prefixLength = 1), qp.parse("body:quikc~", "body"))

        val gapAnalyzer = Analyzer { _, text ->
            if (text == "quick the fox") {
                listOf(Token("quick", 0, 0, 5), Token("fox", 2, 10, 13))
            } else {
                StandardAnalyzer.tokenize("body", text)
            }
        }
        val gapQp = StandardQueryParser(gapAnalyzer)
        assertEquals(PhraseQuery("body", listOf("quick", "fox"), positions = listOf(0, 1)), gapQp.parse("body:\"quick the fox\"", "body"))
        gapQp.enablePositionIncrements = true
        assertEquals(PhraseQuery("body", listOf("quick", "fox"), positions = listOf(0, 2)), gapQp.parse("body:\"quick the fox\"", "body"))

        // @minShouldMatch + multiFields + fieldsBoost
        val minShould = qp.parse("(body:a body:b body:c)@2", "body")
        assertEquals(
            BooleanQuery(
                listOf(
                    BooleanClause(TermQuery("body", "a"), Occur.Should),
                    BooleanClause(TermQuery("body", "b"), Occur.Should),
                    BooleanClause(TermQuery("body", "c"), Occur.Should),
                ),
                minimumNumberShouldMatch = 2,
            ),
            minShould,
        )

        val multi = qp.parse("search", null)
        assertEquals(
            BooleanQuery(
                listOf(
                    BooleanClause(BoostQuery(TermQuery("title", "search"), 3.0f), Occur.Should),
                    BooleanClause(TermQuery("body", "search"), Occur.Should),
                ),
            ),
            multi,
        )

        // End-to-end execution on InMemoryIndex including points
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document.of(
                StringField("id", "0"),
                TextField("title", "kotlin search"),
                TextField("body", "fast library"),
                IntPointField("count", 10),
                LongPointField("price", 25L),
                DoublePointField("score", 3.5),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "1"),
                TextField("title", "other item"),
                TextField("body", "kotlin guide"),
                IntPointField("count", 50),
                LongPointField("price", 100L),
                DoublePointField("score", 4.9),
            ),
        )
        assertEquals(setOf(0), index.search(qp.parse("price < 50 AND score:[3.0 TO 4.0]", "body"), 10).scoreDocs.map { it.docId }.toSet())
        assertEquals(0, index.search(qp.parse("kotlin", null), 10).scoreDocs[0].docId)
    }

    @Test
    fun intervalFunctionsParseAndExecute() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(StringField("id", "0"), TextField("body", "quick brown fox jumps over the lazy dog")))
        index.addDocument(Document.of(StringField("id", "1"), TextField("body", "lazy dog slept while fox ran")))
        index.addDocument(Document.of(StringField("id", "2"), TextField("body", "quick red kangaroo leaps over fox")))

        val qp = PrecedenceQueryParser(StandardAnalyzer)

        val ordered = assertIs<IntervalQuery>(qp.parse("fn:ordered(quick fox dog)", "body"))
        assertEquals(setOf(0), index.search(ordered, 10).scoreDocs.map { it.docId }.toSet())

        val fieldQualified = assertIs<IntervalQuery>(qp.parse("body:fn:maxgaps(1 fn:ordered(quick fox))", null))
        assertEquals(setOf(0), index.search(fieldQualified, 10).scoreDocs.map { it.docId }.toSet())

        val unordered = qp.parse("fn:unordered(dog fox)", "body")
        assertEquals(setOf(0, 1), index.search(unordered, 10).scoreDocs.map { it.docId }.toSet())

        val noOverlap = qp.parse("fn:unorderedNoOverlaps(fn:ordered(quick fox) dog)", "body")
        assertEquals(setOf(0), index.search(noOverlap, 10).scoreDocs.map { it.docId }.toSet())

        val phraseFn = qp.parse("fn:phrase(\"quick brown\" fn:wildcard(f* 20))", "body")
        assertEquals(setOf(0), index.search(phraseFn, 10).scoreDocs.map { it.docId }.toSet())

        val atLeastMaxWidth = qp.parse("fn:maxWidth(3 fn:atLeast(2 fox over dog))", "body")
        assertEquals(setOf(0, 2), index.search(atLeastMaxWidth, 10).scoreDocs.map { it.docId }.toSet())

        val fuzzyFn = qp.parse("fn:before(fn:fuzzyTerm(qwick 1 16) fn:after(dog over))", "body")
        assertEquals(setOf(0), index.search(fuzzyFn, 10).scoreDocs.map { it.docId }.toSet())

        val containWithinExtend = qp.parse(
            "fn:within(fn:or(fox kangaroo) 3 fn:extend(fn:containing(fn:ordered(quick leaps) red) 1 1))",
            "body",
        )
        assertEquals(setOf(2), index.search(containWithinExtend, 10).scoreDocs.map { it.docId }.toSet())

        val negations = qp.parse(
            "fn:notContaining(fn:ordered(quick fox) brown) OR fn:notWithin(dog 2 quick) OR fn:containedBy(fox fn:nonOverlapping(fn:overlapping(fn:ordered(lazy dog) lazy) jumps))",
            "body",
        )
        assertEquals(setOf(0, 1, 2), index.search(negations, 10).scoreDocs.map { it.docId }.toSet())

        val notContainedBy = qp.parse("fn:notContainedBy(fox fn:ordered(quick brown fox))", "body")
        assertEquals(setOf(1, 2), index.search(notContainedBy, 10).scoreDocs.map { it.docId }.toSet())

        assertFailsWith<QueryParseException> { qp.parse("fn:ordered()", "body") }
        assertFailsWith<QueryParseException> { qp.parse("fn:maxgaps(abc fox)", "body") }
    }
}
