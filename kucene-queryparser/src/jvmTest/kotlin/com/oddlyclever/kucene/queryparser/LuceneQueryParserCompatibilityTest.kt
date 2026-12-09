package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.LowerCaseFilter
import org.apache.lucene.analysis.StopFilter
import org.apache.lucene.analysis.core.KeywordAnalyzer as LuceneKeywordAnalyzer
import org.apache.lucene.analysis.miscellaneous.PerFieldAnalyzerWrapper
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.standard.StandardTokenizer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StoredField as LuceneStoredField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.classic.QueryParser as LuceneQueryParser
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneQueryParserCompatibilityTest {
    private val corpus: List<Document> = listOf(
        Document.of(
            StringField("id", "doc-1"),
            StringField("level", "ERROR"),
            TextField("body", "socket timeout on retry during handshake", stored = true),
        ),
        Document.of(
            StringField("id", "doc-2"),
            StringField("level", "ERROR"),
            TextField("body", "socket read timeout healthcheck failed", stored = true),
        ),
        Document.of(
            StringField("id", "doc-3"),
            StringField("level", "WARN"),
            TextField("body", "authentication token expired after reconnect", stored = true),
        ),
        Document.of(
            StringField("id", "doc-4"),
            StringField("level", "ERROR"),
            TextField("body", "authorisation header missing on retry", stored = true),
        ),
        Document.of(
            StringField("id", "doc-5"),
            StringField("level", "INFO"),
            TextField("body", "healthy cache hit", stored = true),
        ),
    )

    @Test
    fun parsedQueriesMatchLuceneClassicQueryParserResults() {
        val keywordAnalyzer = Analyzer { _, text ->
            if (text.isEmpty()) emptyList() else listOf(Token(text, 0, 0, text.length))
        }
        val kParser = QueryParser("body", fieldAnalyzers = mapOf("level" to keywordAnalyzer))

        val queries = listOf(
            "timeout",
            "level:ERROR",
            "\"socket timeout\"",
            "\"socket timeout\"~1",
            "auth*",
            "level:ERROR AND \"socket timeout\"~1 -healthcheck",
            "+level:ERROR +retry -healthcheck",
            "(socket OR auth*) AND level:ERROR",
            "level:WARN OR level:INFO",
            "level:ERROR NOT healthcheck",
            "*:*",
            "t?meout",
            "t*eout",
            "[auth TO healthcheck}",
            "body:[retry TO timeout] AND level:ERROR",
            "timeout^2.5 OR auth*^1.5",
            "AUTH*",
            "socket\u3000retry",
            "+socket\u00A0retry",
            "T?MEOUT",
            "timout~",
            "timout~1",
            "authentikation~2",
            "level:ERROR AND timout~1",
            "authroisation~0.8",
            "/time.*/",
            "/sock(et|s)/",
            "level:ERROR AND /auth.*/",
            "/ret[a-z]+/^2.0",
        )

        val kucene = InMemoryIndex()
        corpus.forEach { kucene.addDocument(it) }

        ByteBuffersDirectory().use { dir ->
            val perField = PerFieldAnalyzerWrapper(
                LuceneStandardAnalyzer(),
                mapOf("level" to LuceneKeywordAnalyzer()),
            )
            perField.use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for (doc in corpus) {
                        val lDoc = LuceneDocument()
                        for (field in doc.fields) {
                            when (field) {
                                is TextField -> lDoc.add(
                                    LuceneTextField(
                                        field.name,
                                        field.value,
                                        if (field.stored) LuceneField.Store.YES else LuceneField.Store.NO,
                                    ),
                                )
                                is StringField -> lDoc.add(
                                    LuceneStringField(
                                        field.name,
                                        field.value,
                                        if (field.stored) LuceneField.Store.YES else LuceneField.Store.NO,
                                    ),
                                )
                                is StoredField -> lDoc.add(LuceneStoredField(field.name, field.value))
                                else -> Unit
                            }
                        }
                        writer.addDocument(lDoc)
                    }
                    writer.commit()
                }

                DirectoryReader.open(dir).use { reader ->
                    val searcher = IndexSearcher(reader)
                    val lParser = LuceneQueryParser("body", analyzer)
                    val stored = searcher.storedFields()

                    for (qText in queries) {
                        val kHits = kucene.search(kParser.parse(qText), topN = 10)
                        val lHits = searcher.search(lParser.parse(qText), 10)

                        val kIds = kHits.scoreDocs.map { kucene.document(it.docId).get("id")!! }.toSet()
                        val lIds = lHits.scoreDocs.map { stored.document(it.doc).get("id")!! }.toSet()
                        assertEquals(lIds, kIds, "Query mismatch for: <$qText>")
                    }
                }
            }
        }
    }

    @Test
    fun stopFilteredAndReversedSloppyPhrasesMatchLucene() {
        val stopCorpus = listOf(
            Document.of(StringField("id", "gap"), TextField("body", "quick and fox")),
            Document.of(StringField("id", "adj"), TextField("body", "quick fox")),
            Document.of(StringField("id", "rev"), TextField("body", "fox quick")),
        )
        val kStopAnalyzer = Analyzer { fieldName, text ->
            com.oddlyclever.kucene.StandardAnalyzer.tokenize(fieldName, text).filter { it.term != "the" }
        }
        val kParser = QueryParser("body", analyzer = kStopAnalyzer)
        val kucene = InMemoryIndex(analyzer = kStopAnalyzer)
        stopCorpus.forEach { kucene.addDocument(it) }

        val stopWords = CharArraySet(listOf("the"), true)
        val lAnalyzer = object : org.apache.lucene.analysis.Analyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val tok = StandardTokenizer()
                val lower = LowerCaseFilter(tok)
                val stop = StopFilter(lower, stopWords)
                return TokenStreamComponents(tok, stop)
            }
        }

        ByteBuffersDirectory().use { dir ->
            lAnalyzer.use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { writer ->
                    for (doc in stopCorpus) {
                        val lDoc = LuceneDocument()
                        lDoc.add(LuceneStringField("id", doc.get("id")!!, LuceneField.Store.YES))
                        lDoc.add(LuceneTextField("body", doc.get("body")!!, LuceneField.Store.NO))
                        writer.addDocument(lDoc)
                    }
                    writer.commit()
                }
                DirectoryReader.open(dir).use { reader ->
                    val searcher = IndexSearcher(reader)
                    val lParser = LuceneQueryParser("body", analyzer)
                    val stored = searcher.storedFields()

                    for (qText in listOf("\"quick the fox\"", "\"fox quick\"~1", "\"fox quick\"~2")) {
                        val kHits = kucene.search(kParser.parse(qText), topN = 10)
                        val lHits = searcher.search(lParser.parse(qText), 10)
                        val kIds = kHits.scoreDocs.map { kucene.document(it.docId).get("id")!! }.toSet()
                        val lIds = lHits.scoreDocs.map { stored.document(it.doc).get("id")!! }.toSet()
                        assertEquals(lIds, kIds, "Phrase parity mismatch for <$qText>")
                    }
                }
            }
        }
    }
}
