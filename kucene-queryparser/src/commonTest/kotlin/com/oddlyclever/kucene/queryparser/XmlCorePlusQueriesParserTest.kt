package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.BoostQuery
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.PayloadDecoder
import com.oddlyclever.kucene.PayloadFunction
import com.oddlyclever.kucene.PayloadScoreQuery
import com.oddlyclever.kucene.SpanNearQuery
import com.oddlyclever.kucene.SpanTermQuery
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class XmlCorePlusQueriesParserTest {

    @Test
    fun xmlCoreParserSupportsBoostingTermQueryStandaloneAndNested() {
        val parser = XmlCoreParser("body", StandardAnalyzer)

        val standalone = parser.parse("""<BoostingTermQuery fieldName="body" boost="2.5">quick</BoostingTermQuery>""")
        val expected = BoostQuery(
            PayloadScoreQuery(
                wrappedQuery = SpanTermQuery("body", "quick"),
                function = PayloadFunction.Average,
                decoder = PayloadDecoder.FLOAT_DECODER,
            ),
            2.5f,
        )
        assertEquals(expected, standalone)

        val nested = parser.parse(
            """
            <SpanNear slop="1" inOrder="true" fieldName="body">
              <BoostingTermQuery>quick</BoostingTermQuery>
              <SpanTerm>fox</SpanTerm>
            </SpanNear>
            """.trimIndent(),
        )
        assertTrue(nested is SpanNearQuery)
        assertTrue(nested.clauses[0] is PayloadScoreQuery)
    }

    @Test
    fun xmlCorePlusQueriesParserSupportsLikeThisQuery() {
        val idx = InMemoryIndex(StandardAnalyzer)
        idx.addDocument(Document.of(TextField("body", "quick brown fox jumps over lazy dog")))
        idx.addDocument(Document.of(TextField("body", "quick fox sprints past brown bear")))
        idx.addDocument(Document.of(TextField("body", "async coroutine scheduler stream")))
        val searcher = IndexSearcher(idx.asReader())

        val parser = XmlCorePlusQueriesParser(searcher, "body", StandardAnalyzer, listOf("body"))
        val q = parser.parse(
            """
            <LikeThisQuery fieldNames="body" stopWords="over lazy" minTermFrequency="1" minDocFreq="1" percentTermsToMatch="50" maxQueryTerms="5" boost="1.5">
              quick brown fox jumps over lazy
            </LikeThisQuery>
            """.trimIndent(),
        )
        val hits = searcher.search(q, 10)
        assertEquals(listOf(0, 1), hits.scoreDocs.map { it.docId }.sorted())
    }
}
