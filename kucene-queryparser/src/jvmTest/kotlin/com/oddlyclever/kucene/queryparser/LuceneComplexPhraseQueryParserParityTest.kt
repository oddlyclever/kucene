package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.classic.ParseException
import org.apache.lucene.queryparser.complexPhrase.ComplexPhraseQueryParser as LuceneComplexPhraseQueryParser
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LuceneComplexPhraseQueryParserParityTest {
    @Test
    fun complexPhraseQueriesMatchLucene106() {
        val rows = listOf(
            Triple("d0", "admin", "john smith works on full text search"),
            Triple("d1", "user", "jon peters builds fast engines"),
            Triple("d2", "user", "jonathan petersen writes documentation"),
            Triple("d3", "guest", "john robert smith debugged spans"),
            Triple("d4", "admin", "smith john reversed proximity order"),
            Triple("d5", "user", "alice smithe collaborates closely"),
            Triple("d6", "admin", "bravo smith joined early"),
        )

        val kIndex = InMemoryIndex()
        for ((id, role, body) in rows) {
            kIndex.addDocument(
                Document.of(
                    StringField("id", id),
                    StringField("role", role),
                    TextField("body", body),
                ),
            )
        }

        val queries = listOf(
            "\"jo* smith\"",
            "\"john smi*\"",
            "\"jon~1 pet*\"",
            "\"(john OR jon OR jonathan~) peters*\"",
            "\"john -robert smith\"~1",
            "\"[a TO m] smith\"",
            "\"smit*\"",
            "+body:\"jo* smith\" -role:guest",
        )

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer(CharArraySet.EMPTY_SET).use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { w ->
                    for ((id, role, body) in rows) {
                        w.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", id, Field.Store.YES))
                                add(LuceneStringField("role", role, Field.Store.YES))
                                add(LuceneTextField("body", body, Field.Store.NO))
                            },
                        )
                    }
                    w.commit()
                }

                DirectoryReader.open(dir).use { lReader ->
                    val lSearcher = LuceneIndexSearcher(lReader)
                    val lParser = LuceneComplexPhraseQueryParser("body", analyzer)
                    val kParser = ComplexPhraseQueryParser("body")

                    for (qStr in queries) {
                        val lQuery = lParser.parse(qStr)
                        val kQuery = kParser.parse(qStr)

                        val lHits = lSearcher.search(lQuery, 20).scoreDocs
                            .mapTo(LinkedHashSet()) { lSearcher.storedFields().document(it.doc).get("id")!! }
                        val kHits = kIndex.search(kQuery, 20).scoreDocs
                            .mapTo(LinkedHashSet()) { kIndex.document(it.docId).get("id")!! }

                        assertEquals(lHits, kHits, "Hit mismatch for complex phrase <$qStr>")
                    }

                    // Test inOrder = false proximity parity
                    lParser.setInOrder(false)
                    kParser.inOrder = false
                    for (qStr in listOf("\"smith john\"~2", "\"smith jo*\"~2")) {
                        val lHits = lSearcher.search(lParser.parse(qStr), 20).scoreDocs
                            .mapTo(LinkedHashSet()) { lSearcher.storedFields().document(it.doc).get("id")!! }
                        val kHits = kIndex.search(kParser.parse(qStr), 20).scoreDocs
                            .mapTo(LinkedHashSet()) { kIndex.document(it.docId).get("id")!! }
                        assertEquals(lHits, kHits, "Unordered complex phrase mismatch for <$qStr>")
                    }

                    // Both parsers reject nested different-field clauses inside a phrase
                    val lErr = assertFailsWith<Exception> { lParser.parse("body:\"role:admin smith\"") }
                    assertTrue(lErr is ParseException || lErr.cause is ParseException)
                    assertFailsWith<QueryParseException> { kParser.parse("body:\"role:admin smith\"") }
                }
            }
        }
    }
}
