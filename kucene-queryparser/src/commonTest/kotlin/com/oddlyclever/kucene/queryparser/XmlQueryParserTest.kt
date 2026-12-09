package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.ConstantScoreQuery
import com.oddlyclever.kucene.DisjunctionMaxQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.DoubleRangeQuery
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IntPointField
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.LongRangeQuery
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.SpanFirstQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanNotQuery
import com.oddlyclever.kucene.SpanOrQuery
import com.oddlyclever.kucene.SpanPositionRangeQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TermRangeQuery
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class XmlQueryParserTest {

    @Test
    fun parsesAllCoreQueryAndSpanBuildersWithDomFeatures() {
        val core = XmlCoreParser("body", StandardAnalyzer)

        // Declaration, comments, CDATA, entities, single-quoted attributes, self-closing tags
        val termXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <!-- sample comment -->
            <TermQuery fieldName='title' boost="2.5"><![CDATA[a&b]]>&#x2D;x</TermQuery>
        """.trimIndent()
        assertEquals(BoostQuery(TermQuery("title", "a&b-x"), 2.5f), core.parse(termXml))
        assertEquals(TermQuery("title", "&<>\"'"), core.parse("<TermQuery fieldName=\"title\">&amp;&lt;&gt;&quot;&apos;</TermQuery>"))
        assertEquals(MatchAllDocsQuery, core.parse("<MatchAllDocsQuery/>"))

        // BooleanQuery + attribute inheritance + all 4 occurs + minimumNumberShouldMatch + boost
        val boolXml = """
            <BooleanQuery fieldName="body" minimumNumberShouldMatch="1" boost="1.5">
              <Clause occurs="must"><TermQuery>kotlin</TermQuery></Clause>
              <Clause occurs="should"><TermsQuery minimumNumberShouldMatch="1">fast engine</TermsQuery></Clause>
              <Clause occurs="filter"><ConstantScoreQuery><MatchAllDocsQuery/></ConstantScoreQuery></Clause>
              <Clause occurs="mustNot"><TermQuery fieldName="tag">deprecated</TermQuery></Clause>
            </BooleanQuery>
        """.trimIndent()
        val parsedBool = core.parse(boolXml)
        assertEquals(
            BoostQuery(
                BooleanQuery(
                    listOf(
                        BooleanClause(TermQuery("body", "kotlin"), Occur.Must),
                        BooleanClause(
                            BooleanQuery(
                                listOf(
                                    BooleanClause(TermQuery("body", "fast"), Occur.Should),
                                    BooleanClause(TermQuery("body", "engine"), Occur.Should),
                                ),
                                minimumNumberShouldMatch = 1,
                            ),
                            Occur.Should,
                        ),
                        BooleanClause(ConstantScoreQuery(MatchAllDocsQuery), Occur.Filter),
                        BooleanClause(TermQuery("tag", "deprecated"), Occur.MustNot),
                    ),
                    minimumNumberShouldMatch = 1,
                ),
                1.5f,
            ),
            parsedBool,
        )

        // PointRangeQuery (int, long, float, double, inverted -> MatchNoDocsQuery) + RangeQuery
        assertEquals(LongRangeQuery("count", 5L, 20L), core.parse("""<PointRangeQuery fieldName="count" lowerTerm="5" upperTerm="20"/>"""))
        assertEquals(LongRangeQuery("price", 100L, Long.MAX_VALUE), core.parse("""<PointRangeQuery fieldName="price" type="long" lowerTerm="100"/>"""))
        assertEquals(DoubleRangeQuery("score", Double.NEGATIVE_INFINITY, 4.5), core.parse("""<PointRangeQuery fieldName="score" type="double" upperTerm="4.5"/>"""))
        assertEquals(DoubleRangeQuery("ratio", 0.25f.toDouble(), 0.75f.toDouble()), core.parse("""<PointRangeQuery fieldName="ratio" type="float" lowerTerm="0.25" upperTerm="0.75"/>"""))
        assertIs<MatchNoDocsQuery>(core.parse("""<PointRangeQuery fieldName="count" lowerTerm="20" upperTerm="5"/>"""))
        assertEquals(TermRangeQuery("code", "a", "", includeLower = true, includeUpper = false), core.parse("""<RangeQuery fieldName="code" lowerTerm="a" includeUpper="false"/>"""))

        // DisjunctionMaxQuery + UserQuery (both defaultField and explicit parser)
        val dm = core.parse("""<DisjunctionMaxQuery tieBreaker="0.2"><TermQuery fieldName="a">x</TermQuery><TermQuery fieldName="b">y</TermQuery></DisjunctionMaxQuery>""")
        assertEquals(DisjunctionMaxQuery(listOf(TermQuery("a", "x"), TermQuery("b", "y")), 0.2f), dm)

        val uqDefault = core.parse("""<UserQuery fieldName="title">+hello -world</UserQuery>""")
        assertEquals(QueryParser("title", StandardAnalyzer).parse("+hello -world"), uqDefault)
        val explicitParser = XmlCoreParser(StandardAnalyzer, QueryParser("alt", StandardAnalyzer, DefaultOperator.And))
        assertEquals(
            QueryParser("alt", StandardAnalyzer, DefaultOperator.And).parse("alpha beta"),
            explicitParser.parse("<UserQuery>alpha beta</UserQuery>"),
        )

        // All Span builders with inheritance + span boost
        val spanXml = """
            <BooleanQuery fieldName="body">
              <Clause occurs="must">
                <SpanNear slop="1" inOrder="true" boost="3.0">
                  <SpanFirst end="4"><SpanTerm>quick</SpanTerm></SpanFirst>
                  <SpanOr>
                    <SpanPositionRange start="1" end="5"><SpanTerm>brown</SpanTerm></SpanPositionRange>
                    <SpanOrTerms>red crimson</SpanOrTerms>
                  </SpanOr>
                  <SpanNot>
                    <Include><SpanTerm>fox</SpanTerm></Include>
                    <Exclude><SpanTerm>lazy</SpanTerm></Exclude>
                  </SpanNot>
                </SpanNear>
              </Clause>
            </BooleanQuery>
        """.trimIndent()
        assertEquals(
            BooleanQuery(
                listOf(
                    BooleanClause(
                        BoostQuery(
                            SpanNearQuery(
                                listOf(
                                    SpanFirstQuery(SpanTermQuery("body", "quick"), 4),
                                    SpanOrQuery(
                                        listOf(
                                            SpanPositionRangeQuery(SpanTermQuery("body", "brown"), 1, 5),
                                            SpanOrQuery(listOf(SpanTermQuery("body", "red"), SpanTermQuery("body", "crimson"))),
                                        ),
                                    ),
                                    SpanNotQuery(SpanTermQuery("body", "fox"), SpanTermQuery("body", "lazy")),
                                ),
                                slop = 1,
                                inOrder = true,
                            ),
                            3.0f,
                        ),
                        Occur.Must,
                    ),
                ),
            ),
            core.parse(spanXml),
        )

        // Custom builders
        core.addQueryBuilder("ExactId") { el -> TermQuery("id", el.getNonBlankTextOrFail()) }
        assertEquals(TermQuery("id", "42"), core.parse("<ExactId>42</ExactId>"))
    }

    @Test
    fun rejectsXxeMalformedXmlAndInvalidAttributesAndExecutesOverIndex() {
        val core = XmlCoreParser("body", StandardAnalyzer)

        assertFailsWith<XmlParserException> {
            core.parse("""<!DOCTYPE foo [<!ENTITY x SYSTEM "file:///etc/passwd">]><TermQuery fieldName="body">a</TermQuery>""")
        }
        assertFailsWith<XmlParserException> { core.parse("<TermQuery fieldName=\"body\">a</Other>") }
        assertFailsWith<XmlParserException> { core.parse("<UnknownTag>a</UnknownTag>") }
        assertFailsWith<XmlParserException> { core.parse("""<PointRangeQuery fieldName="n" type="decimal" lowerTerm="1"/>""") }
        assertFailsWith<XmlParserException> { core.parse("""<PointRangeQuery fieldName="n" type="int" lowerTerm="abc"/>""") }
        assertFailsWith<XmlParserException> { core.parse("""<BooleanQuery><Clause occurs="bogus"><MatchAllDocsQuery/></Clause></BooleanQuery>""") }

        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document.of(
                StringField("id", "0"),
                TextField("body", "quick brown fox"),
                IntPointField("count", 10),
                LongPointField("price", 50L),
                DoublePointField("rating", 4.5),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "1"),
                TextField("body", "slow green turtle"),
                IntPointField("count", 30),
                LongPointField("price", 90L),
                DoublePointField("rating", 3.0),
            ),
        )
        val xml = """
            <BooleanQuery fieldName="body">
              <Clause occurs="must"><SpanNear slop="0" inOrder="true"><SpanTerm>quick</SpanTerm><SpanTerm>brown</SpanTerm></SpanNear></Clause>
              <Clause occurs="filter"><PointRangeQuery fieldName="price" type="long" lowerTerm="10" upperTerm="60"/></Clause>
            </BooleanQuery>
        """.trimIndent()
        assertEquals(setOf(0), index.search(core.parse(xml), 10).scoreDocs.map { it.docId }.toSet())
    }
}
