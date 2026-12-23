package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.StoredField
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TextField
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StoredField as LuceneStoredField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.queryparser.ext.ExtendableQueryParser as LuceneExtendableQueryParser
import org.apache.lucene.queryparser.ext.Extensions as LuceneExtensions
import org.apache.lucene.queryparser.ext.ParserExtension as LuceneParserExtension
import org.apache.lucene.queryparser.surround.parser.QueryParser as LuceneSurroundParser
import org.apache.lucene.queryparser.surround.query.BasicQueryFactory as LuceneBasicQueryFactory
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

class LuceneSurroundAndExtendableParityTest {
    private val corpus = listOf(
        Document.of(
            StringField("id", "doc0"),
            TextField("title", "distributed search systems"),
            TextField("body", "quick brown fox jumps over lazy dog"),
        ),
        Document.of(
            StringField("id", "doc1"),
            TextField("title", "compiler architecture"),
            TextField("body", "fox brown quick runs through forest"),
        ),
        Document.of(
            StringField("id", "doc2"),
            TextField("title", "kotlin multiplatform search"),
            TextField("body", "quick alpha beta gamma fox today"),
        ),
        Document.of(
            StringField("id", "doc3"),
            TextField("title", "testing tools"),
            TextField("body", "computer system computes fast test tests"),
        ),
        Document.of(
            StringField("id", "doc4"),
            TextField("title", "mixed tag systems"),
            TextField("body", "MixedCase exact token without lowercase"),
            StoredField("tag", "kept"),
        ),
    )

    private inline fun withBothIndexes(block: (InMemoryIndex, IndexSearcher) -> Unit) {
        val kucene = InMemoryIndex(StandardAnalyzer)
        for (doc in corpus) kucene.addDocument(doc)

        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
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
                    block(kucene, IndexSearcher(reader))
                }
            }
        }
    }

    @Test
    fun surroundQueryParserMatchesLuceneHitsAndValidation() {
        val validQueries = listOf(
            "quick AND fox",
            "quick OR compiler",
            "quick NOT lazy",
            "quick w brown",
            "quick 2w fox",
            "quick 4w fox",
            "2n(quick, fox)",
            "3w(quick, brown, fox)",
            "2n(fox, lazy, quick)",
            "(quick OR computer) 2w (brown OR system)",
            "title:search",
            "title:body:systems",
            "comp*",
            "comp* 2w sys*",
            "t?st*",
            "\"quick\" 2w \"fox\"",
            "and(quick, brown, fox)",
            "or(compiler, kotlin)",
            "quick^2 OR compiler^0.5",
            "(quick w brown)^2",
        )

        withBothIndexes { kucene, searcher ->
            val qf = LuceneBasicQueryFactory()
            for (qStr in validQueries) {
                val lSrnd = LuceneSurroundParser.parse(qStr)
                val lQuery = lSrnd.makeLuceneQueryField("body", qf)
                val kQuery = SurroundQueryParser.parse(qStr, "body")

                val lHits = searcher.search(lQuery, 20).scoreDocs
                    .map { searcher.storedFields().document(it.doc).get("id") }
                    .toSet()
                val kHits = kucene.search(kQuery, topN = 20).scoreDocs
                    .map { kucene.document(it.docId).get("id")!! }
                    .toSet()
                assertEquals(lHits, kHits, "Hit mismatch for surround query '$qStr'")
            }
        }

        // makeLuceneQueryField expands terms against the index as Lucene does, so hits and scores match exactly.
        withBothIndexes { kucene, searcher ->
            for (qStr in validQueries) {
                val lQuery = LuceneSurroundParser.parse(qStr).makeLuceneQueryField("body", LuceneBasicQueryFactory())
                val kQuery = SurroundQueryParser.parse(qStr).makeLuceneQueryField("body", com.oddlyclever.kucene.queryparser.surround.query.BasicQueryFactory())
                val lHits = searcher.search(lQuery, 20).scoreDocs.map { searcher.storedFields().document(it.doc).get("id") to it.score }
                val kHits = kucene.search(kQuery, topN = 20).scoreDocs.map { kucene.document(it.docId).get("id")!! to it.score }
                assertEquals(lHits, kHits, "Scored hits for makeLuceneQueryField '$qStr'")
            }
            // The basic-query budget is enforced while terms expand, as in Lucene.
            val lTight = LuceneSurroundParser.parse("com* OR sys* OR qui*").makeLuceneQueryField("body", LuceneBasicQueryFactory(2))
            val kTight = SurroundQueryParser.parse("com* OR sys* OR qui*").makeLuceneQueryField("body", com.oddlyclever.kucene.queryparser.surround.query.BasicQueryFactory(2))
            val lFailed = runCatching { searcher.search(lTight, 20) }.isFailure
            val kFailed = runCatching { kucene.search(kTight, topN = 20) }.isFailure
            assertEquals(lFailed, kFailed, "basic query budget")
        }

        val invalidQueries = listOf(
            "",
            "ab*",
            "a?b*",
            "*abc",
            "(a AND b) w c",
            "(a NOT b) n c",
            "(title:a) w b",
            "quick^0",
            "2w(quick)",
        )
        for (bad in invalidQueries) {
            assertFails("Lucene should fail on '$bad'") { LuceneSurroundParser.parse(bad) }
            assertFails("Kucene should fail on '$bad'") { SurroundQueryParser.parse(bad) }
        }
    }

    @Test
    fun extendableQueryParserMatchesLucene() {
        assertEquals(
            org.apache.lucene.queryparser.classic.QueryParserBase.escape("a+b:c*d?e[1]"),
            QueryParser.escape("a+b:c*d?e[1]"),
        )

        val kExt = Extensions('_').apply {
            add("str") { eq -> TermQuery(eq.field, eq.rawQueryString) }
        }
        val lExt = LuceneExtensions('_').apply {
            add("str", object : LuceneParserExtension() {
                override fun parse(query: org.apache.lucene.queryparser.ext.ExtensionQuery): LuceneQuery =
                    LuceneTermQuery(LuceneTerm(query.field, query.rawQueryString))
            })
        }

        assertEquals(lExt.buildExtensionField("str", "id"), kExt.buildExtensionField("str", "id"))
        assertEquals(lExt.buildExtensionField("str"), kExt.buildExtensionField("str"))

        withBothIndexes { kucene, searcher ->
            LuceneStandardAnalyzer().use { la ->
                val kp = ExtendableQueryParser("body", StandardAnalyzer, kExt)
                val lp = LuceneExtendableQueryParser("body", la, lExt)

                val queries = listOf(
                    "id_str:doc1 OR title:kotlin",
                    "_str:\"mixedcase\" OR title:distributed",
                    "body:MixedCase",
                    "id_str:doc4 AND title:systems",
                    "unknown_ext:compiler",
                )
                for (qStr in queries) {
                    val lHits = searcher.search(lp.parse(qStr), 20).scoreDocs
                        .map { searcher.storedFields().document(it.doc).get("id") }
                        .toSet()
                    val kHits = kucene.search(kp.parse(qStr), topN = 20).scoreDocs
                        .map { kucene.document(it.docId).get("id")!! }
                        .toSet()
                    assertEquals(lHits, kHits, "Hit mismatch for extendable query '$qStr'")
                }
            }
        }
    }
}
