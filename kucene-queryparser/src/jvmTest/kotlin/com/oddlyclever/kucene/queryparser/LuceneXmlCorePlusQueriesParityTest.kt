package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.xml.CoreParser as LuceneCoreParser
import org.apache.lucene.queryparser.xml.CorePlusQueriesParser as LuceneCorePlusQueriesParser
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneXmlCorePlusQueriesParityTest {

    @Test
    fun boostingTermAndLikeThisXmlQueriesMatchLucene106() {
        val corpus = listOf(
            "0" to "quick brown fox jumps over lazy dog",
            "1" to "quick fox sprints past brown bear",
            "2" to "slow turtle walks beside green river",
            "3" to "quick brown bear and quick fox",
        )

        val kIdx = InMemoryIndex(StandardAnalyzer)
        val lDir = ByteBuffersDirectory()
        IndexWriter(lDir, IndexWriterConfig(LuceneStandardAnalyzer())).use { lw ->
            for ((id, body) in corpus) {
                kIdx.addDocument(
                    Document.of(
                        StringField("id", id),
                        TextField("body", body),
                    ),
                )
                lw.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(LuceneTextField("body", body, LuceneField.Store.YES))
                    },
                )
            }
            lw.commit()
        }

        val kReader = kIdx.asReader()
        val kSearcher = IndexSearcher(kReader)

        DirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val lCore = LuceneCoreParser("body", LuceneStandardAnalyzer())
            val kCore = XmlCoreParser("body", StandardAnalyzer)

            val xmlQueries = listOf(
                """<BoostingTermQuery fieldName="body" boost="2.0">fox</BoostingTermQuery>""",
                """
                <SpanNear slop="1" inOrder="true" fieldName="body">
                  <BoostingTermQuery>quick</BoostingTermQuery>
                  <SpanTerm>fox</SpanTerm>
                </SpanNear>
                """.trimIndent(),
            )
            for (xml in xmlQueries) {
                val lq = lCore.parse(ByteArrayInputStream(xml.toByteArray()))
                val kq = kCore.parse(xml)
                val lIds = lSearcher.search(lq, 10).scoreDocs.map { it.doc }.sorted()
                val kIds = kSearcher.search(kq, 10).scoreDocs.map { it.docId }.sorted()
                assertEquals(lIds, kIds, "CoreParser mismatch for xml=$xml")
            }

            // CorePlusQueriesParser with <LikeThisQuery>
            val lPlus = LuceneCorePlusQueriesParser("body", LuceneStandardAnalyzer())
            val kPlus = XmlCorePlusQueriesParser(kSearcher, "body", StandardAnalyzer, listOf("contents"))

            val likeThisXmls = listOf(
                """
                <LikeThisQuery fieldNames="body" minTermFrequency="1" minDocFreq="1" percentTermsToMatch="50" maxQueryTerms="5">
                  quick brown fox jumps over lazy
                </LikeThisQuery>
                """.trimIndent(),
                """
                <LikeThisQuery fieldNames="body" stopWords="quick fox" minTermFrequency="1" minDocFreq="1" percentTermsToMatch="100" boost="2.0">
                  brown bear sprints
                </LikeThisQuery>
                """.trimIndent(),
            )
            for (xml in likeThisXmls) {
                val lq = lPlus.parse(ByteArrayInputStream(xml.toByteArray()))
                val kq = kPlus.parse(xml)
                val lIds = lSearcher.search(lq, 10).scoreDocs.map { it.doc }.sorted()
                val kIds = kSearcher.search(kq, 10).scoreDocs.map { it.docId }.sorted()
                assertEquals(lIds, kIds, "LikeThisQuery mismatch for xml=$xml")
            }
        }
    }
}
