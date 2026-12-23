package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.DoublePointField
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongPointField
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoublePoint as LuceneDoublePoint
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.LongPoint as LuceneLongPoint
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.xml.CoreParser as LuceneCoreParser
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneXmlQueryParserParityTest {

    private data class DocRec(
        val id: String,
        val title: String,
        val body: String,
        val price: Long,
        val rating: Double,
        val tag: String,
    )

    private val docs = listOf(
        DocRec("0", "kotlin search", "quick brown fox jumps over lazy dog", 25L, 4.5, "alpha"),
        DocRec("1", "lucene guide", "quick fox sprints past brown bear", 50L, 4.8, "beta"),
        DocRec("2", "async stream", "slow turtle walks beside green river", 10L, 3.2, "gamma"),
        DocRec("3", "design notes", "quick brown bear and quick fox", 75L, 4.0, "delta"),
    )

    @Test
    fun xmlCoreParserMatchesLuceneSearchResultsAndScores() {
        val kIndex = InMemoryIndex(StandardAnalyzer)
        for (d in docs) {
            kIndex.addDocument(
                Document.of(
                    StringField("id", d.id),
                    TextField("title", d.title),
                    TextField("body", d.body),
                    StringField("tag", d.tag),
                    LongPointField("price", d.price),
                    DoublePointField("rating", d.rating),
                ),
            )
        }
        val kSearcher = IndexSearcher(kIndex.asReader())

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { lAnalyzer ->
                IndexWriter(dir, IndexWriterConfig(lAnalyzer)).use { w ->
                    for (d in docs) {
                        w.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", d.id, LuceneField.Store.YES))
                                add(LuceneTextField("title", d.title, LuceneField.Store.NO))
                                add(LuceneTextField("body", d.body, LuceneField.Store.NO))
                                add(LuceneStringField("tag", d.tag, LuceneField.Store.NO))
                                add(LuceneLongPoint("price", d.price))
                                add(LuceneDoublePoint("rating", d.rating))
                            },
                        )
                    }
                    w.commit()
                }
                DirectoryReader.open(dir).use { lr ->
                    val ls = LuceneIndexSearcher(lr)
                    val kXml = XmlCoreParser("body", StandardAnalyzer)
                    val lXml = LuceneCoreParser("body", lAnalyzer)

                    val xmlQueries = listOf(
                        "term" to """<TermQuery fieldName="body" boost="2.0">quick</TermQuery>""",
                        "terms" to """<TermsQuery fieldName="body" minimumNumberShouldMatch="2">quick fox bear</TermsQuery>""",
                        "matchAll" to """<MatchAllDocsQuery/>""",
                        "boolean" to """
                            <BooleanQuery fieldName="body" boost="1.5">
                              <Clause occurs="must"><TermQuery>quick</TermQuery></Clause>
                              <Clause occurs="should"><TermQuery fieldName="title">design</TermQuery></Clause>
                              <Clause occurs="filter"><MatchAllDocsQuery/></Clause>
                              <Clause occurs="mustNot"><TermQuery>lazy</TermQuery></Clause>
                            </BooleanQuery>
                        """.trimIndent(),
                        "pointLong" to """<PointRangeQuery fieldName="price" type="long" lowerTerm="20" upperTerm="60"/>""",
                        "pointDouble" to """<PointRangeQuery fieldName="rating" type="double" lowerTerm="4.2"/>""",
                        "termRange" to """<RangeQuery fieldName="tag" lowerTerm="beta" upperTerm="delta" includeLower="true" includeUpper="false"/>""",
                        "disMax" to """
                            <DisjunctionMaxQuery tieBreaker="0.1" boost="1.2">
                              <TermQuery fieldName="title">kotlin</TermQuery>
                              <TermQuery fieldName="body">bear</TermQuery>
                            </DisjunctionMaxQuery>
                        """.trimIndent(),
                        "userQuery" to """<UserQuery boost="1.3">+quick -lazy</UserQuery>""",
                        "constScore" to """<ConstantScoreQuery boost="2.5"><TermQuery fieldName="body">fox</TermQuery></ConstantScoreQuery>""",
                        "spanNear" to """
                            <SpanNear fieldName="body" slop="1" inOrder="true" boost="1.8">
                              <SpanTerm>quick</SpanTerm>
                              <SpanOr>
                                <SpanTerm>brown</SpanTerm>
                                <SpanOrTerms>sprints walks</SpanOrTerms>
                              </SpanOr>
                            </SpanNear>
                        """.trimIndent(),
                        "spanFirstAndRange" to """
                            <BooleanQuery fieldName="body">
                              <Clause occurs="must"><SpanFirst end="3"><SpanTerm>brown</SpanTerm></SpanFirst></Clause>
                              <Clause occurs="should"><SpanPositionRange start="0" end="2"><SpanTerm>quick</SpanTerm></SpanPositionRange></Clause>
                            </BooleanQuery>
                        """.trimIndent(),
                        "spanNot" to """
                            <SpanNot fieldName="body">
                              <Include><SpanTerm>fox</SpanTerm></Include>
                              <Exclude><SpanFirst end="3"><SpanTerm>fox</SpanTerm></SpanFirst></Exclude>
                            </SpanNot>
                        """.trimIndent(),
                    )

                    for ((label, xml) in xmlQueries) {
                        val kq = kXml.parse(xml)
                        val lq = lXml.parse(ByteArrayInputStream(xml.encodeToByteArray()))
                        val kTop = kSearcher.search(kq, 10)
                        val lTop = ls.search(lq, 10)
                        assertEquals(lTop.totalHits.value().toInt(), kTop.totalHits, "$label totalHits")
                        assertEquals(lTop.scoreDocs.size, kTop.scoreDocs.size, "$label count")
                        for (i in kTop.scoreDocs.indices) {
                            assertEquals(lTop.scoreDocs[i].doc, kTop.scoreDocs[i].docId, "$label doc[$i]")
                            assertEquals(lTop.scoreDocs[i].score.toDouble(), kTop.scoreDocs[i].score.toDouble(), 1e-5, "$label score[$i]")
                        }
                    }
                }
            }
        }
    }
}
