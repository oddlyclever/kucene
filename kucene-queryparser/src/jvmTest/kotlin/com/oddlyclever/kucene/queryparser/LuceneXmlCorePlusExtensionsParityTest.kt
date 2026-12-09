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
import org.apache.lucene.queryparser.xml.CorePlusExtensionsParser as LuceneCorePlusExtensionsParser
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneXmlCorePlusExtensionsParityTest {
    @Test
    fun fuzzyLikeThisXmlParserMatchesLucene106() {
        val corpus = listOf(
            "0" to "michael jackson thriller album",
            "1" to "mickel jaxon live concert",
            "2" to "quick brown fox jumps over lazy dog",
            "3" to "quik brwn foks leaps beside river",
        )

        val kIdx = InMemoryIndex(StandardAnalyzer)
        val lDir = ByteBuffersDirectory()
        IndexWriter(lDir, IndexWriterConfig(LuceneStandardAnalyzer())).use { lw ->
            for ((id, body) in corpus) {
                kIdx.addDocument(Document.of(StringField("id", id), TextField("body", body)))
                lw.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(LuceneTextField("body", body, LuceneField.Store.YES))
                    },
                )
            }
            lw.commit()
        }

        val kSearcher = IndexSearcher(kIdx.asReader())
        val kParser = XmlCorePlusExtensionsParser(kSearcher, "body", StandardAnalyzer, listOf("body"))

        DirectoryReader.open(lDir).use { lReader ->
            val lSearcher = LuceneIndexSearcher(lReader)
            val lParser = LuceneCorePlusExtensionsParser("body", LuceneStandardAnalyzer())

            val queries = listOf(
                """
                <FuzzyLikeThisQuery maxNumTerms="20" ignoreTF="false">
                  <Field fieldName="body" minSimilarity="2" prefixLength="1">mikhael jaxson</Field>
                </FuzzyLikeThisQuery>
                """.trimIndent(),
                """
                <FuzzyLikeThisQuery maxNumTerms="20" ignoreTF="true" boost="2.0">
                  <Field fieldName="body" minSimilarity="1" prefixLength="2">quik brwn</Field>
                </FuzzyLikeThisQuery>
                """.trimIndent(),
                """
                <BooleanQuery>
                  <Clause occurs="must">
                    <FuzzyLikeThisQuery>
                      <Field fieldName="body" minSimilarity="2" prefixLength="1">thrilr</Field>
                    </FuzzyLikeThisQuery>
                  </Clause>
                  <Clause occurs="should">
                    <TermQuery fieldName="body">album</TermQuery>
                  </Clause>
                </BooleanQuery>
                """.trimIndent(),
            )

            for (xml in queries) {
                val lq = lParser.parse(ByteArrayInputStream(xml.toByteArray()))
                val kq = kParser.parse(xml)
                val lIds = lSearcher.search(lq, 10).scoreDocs.map { it.doc }.sorted()
                val kIds = kSearcher.search(kq, 10).scoreDocs.map { it.docId }.sorted()
                assertEquals(lIds, kIds, "CorePlusExtensionsParser doc match mismatch for xml=$xml")
            }
        }
    }
}
