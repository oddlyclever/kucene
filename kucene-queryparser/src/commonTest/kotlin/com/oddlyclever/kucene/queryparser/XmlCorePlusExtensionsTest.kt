package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class XmlCorePlusExtensionsTest {
    @Test
    fun parsesAndEvaluatesFuzzyLikeThisQueryVariantsAndInheritance() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(StringField("id", "0"), TextField("title", "michael jackson thriller"), TextField("body", "pop music album")))
        index.addDocument(Document.of(StringField("id", "1"), TextField("title", "mickel jaxon live"), TextField("body", "rock concert")))
        index.addDocument(Document.of(StringField("id", "2"), TextField("title", "unrelated classical symphonies"), TextField("body", "orchestra strings")))

        val reader = index.asReader()
        val searcher = IndexSearcher(reader)
        val parser = XmlCorePlusExtensionsParser(searcher, "title", StandardAnalyzer, listOf("body"))

        val q1 = parser.parse(
            """
            <FuzzyLikeThisQuery maxNumTerms="10" ignoreTF="true" boost="1.5">
              <Field fieldName="title" minSimilarity="2" prefixLength="1">mikhael jaxson</Field>
            </FuzzyLikeThisQuery>
            """.trimIndent(),
        )
        assertTrue(q1 is BoostQuery)
        val hits = searcher.search(q1, 5).scoreDocs
        val ids = hits.map { it.docId }.toSet()
        assertEquals(setOf(0, 1), ids)

        // Strict prefixLength=4 excludes "mickel" / "michael" for query "mikhael" ("mikh" != "mich" / "mick")
        val qStrict = parser.parse(
            """
            <FuzzyLikeThisQuery>
              <Field fieldName="title" minSimilarity="2" prefixLength="4">mikhael</Field>
            </FuzzyLikeThisQuery>
            """.trimIndent(),
        )
        assertEquals(0, searcher.search(qStrict, 5).totalHits)

        // Attribute inheritance from enclosing FuzzyLikeThisQuery onto Field
        val qInherited = parser.parse(
            """
            <FuzzyLikeThisQuery fieldName="body">
              <Field minSimilarity="1" prefixLength="1">orchesttra</Field>
            </FuzzyLikeThisQuery>
            """.trimIndent(),
        )
        assertEquals(listOf(2), searcher.search(qInherited, 5).scoreDocs.map { it.docId })

        // Inherited LikeThisQuery + Core TermQuery still work on XmlCorePlusExtensionsParser
        val qCore = parser.parse("""<TermQuery fieldName="title">thriller</TermQuery>""")
        assertEquals(listOf(0), searcher.search(qCore, 5).scoreDocs.map { it.docId })

        assertFailsWith<XmlParserException> {
            parser.parse("""<FuzzyLikeThisQuery><Field minSimilarity="3">bad</Field></FuzzyLikeThisQuery>""")
        }
    }
}
