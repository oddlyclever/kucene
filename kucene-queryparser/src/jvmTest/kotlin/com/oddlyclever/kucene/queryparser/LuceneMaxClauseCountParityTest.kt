package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.StringField
import com.oddlyclever.kucene.TextField
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.queryparser.classic.QueryParser as LuceneQueryParser
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.IndexSearcher as KIndexSearcher
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** Clause limits trip on the same queries, with the same messages, as Apache Lucene's. */
class LuceneMaxClauseCountParityTest {
    private val savedLucene = LuceneIndexSearcher.getMaxClauseCount()
    private val savedKucene = KIndexSearcher.maxClauseCount

    @AfterTest
    fun restore() {
        LuceneIndexSearcher.setMaxClauseCount(savedLucene)
        KIndexSearcher.maxClauseCount = savedKucene
    }

    private fun outcome(block: () -> Unit): String = try {
        block()
        "ok"
    } catch (e: Exception) {
        val kind = when (e::class.simpleName) {
            "TooManyNestedClauses" -> "nested"
            "TooManyClauses" -> "clauses"
            "ParseException", "QueryParseException" -> "parse"
            else -> e::class.simpleName ?: "?"
        }
        "$kind: ${e.message?.substringAfterLast(": ") ?: ""}"
    }

    @Test
    fun clauseLimitsMatchLucene() {
        val limit = 8
        LuceneIndexSearcher.setMaxClauseCount(limit)
        KIndexSearcher.maxClauseCount = limit
        val words = (0 until 20).map { "w$it" }
        val kucene = InMemoryIndex()
        kucene.addDocument(Document.of(StringField("id", "0"), TextField("body", words.joinToString(" "))))
        ByteBuffersDirectory().use { dir ->
            IndexWriter(dir, IndexWriterConfig(LuceneStandardAnalyzer())).use { w ->
                w.addDocument(LuceneDocument().apply { add(LuceneTextField("body", words.joinToString(" "), LuceneField.Store.NO)) })
            }
            DirectoryReader.open(dir).use { reader ->
                val searcher = LuceneIndexSearcher(reader)
                val kSearcher = KIndexSearcher(kucene.asReader())
                val queries = buildList {
                    for (n in listOf(7, 8, 9, 10)) add(words.take(n).joinToString(" "))
                    for (n in listOf(4, 5)) add("(${words.take(n).joinToString(" ")}) (${words.drop(10).take(n).joinToString(" ")})")
                    add("\"w1 w2 w3 w4 w5 w6 w7 w8 w9 w10\" w1")
                    add("(w1 w2 w3) (w4 w5 w6) (w7 w8 w9)")
                    add("(w1 w2 w3) (w4 w5 w6) (w7 w8 w9) w10")
                }
                for (q in queries) {
                    val lParse = runCatching { LuceneQueryParser("body", LuceneStandardAnalyzer()).parse(q) }
                    val kParse = runCatching { QueryParser("body").parse(q) }
                    assertEquals(
                        outcome { lParse.getOrThrow() },
                        outcome { kParse.getOrThrow() },
                        "parse <$q>",
                    )
                    if (lParse.isSuccess && kParse.isSuccess) {
                        assertEquals(
                            outcome { searcher.search(lParse.getOrThrow(), 10) },
                            outcome { kSearcher.search(kParse.getOrThrow(), 10) },
                            "search <$q>",
                        )
                    }
                }
            }
        }
    }
}
