package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.Occur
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
import org.apache.lucene.queryparser.flexible.standard.QueryParserUtil as LuceneQueryParserUtil
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneQueryParserUtilParityTest {

    @Test
    fun escapeAndMultiFieldParseMatchLucene106() {
        val escapeSamples = listOf(
            "",
            "hello world",
            """a\b+c-d!e(f)g:h^i[j]k"l{m}n~o*p?q|r&s/t=u<v>w@x""",
            "user@example.org AND x=1 <y> +z*",
        )
        for (s in escapeSamples) {
            assertEquals(LuceneQueryParserUtil.escape(s), QueryParserUtil.escape(s))
        }

        val docs = listOf(
            listOf("0", "kotlin search", "inverted index guide", "active"),
            listOf("1", "java lucene", "search engine guide", "active"),
            listOf("2", "kotlin engine", "bm25 search ranking", "archived"),
            listOf("3", "rust guide", "systems memory book", "active"),
        )

        val kIndex = InMemoryIndex(StandardAnalyzer)
        val lDir = ByteBuffersDirectory()
        IndexWriter(lDir, IndexWriterConfig(LuceneStandardAnalyzer())).use { w ->
            for (d in docs) {
                kIndex.addDocument(
                    Document.of(
                        StringField("id", d[0]),
                        TextField("title", d[1]),
                        TextField("body", d[2]),
                        TextField("status", d[3]),
                    ),
                )
                w.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", d[0], LuceneField.Store.YES))
                        add(LuceneTextField("title", d[1], LuceneField.Store.NO))
                        add(LuceneTextField("body", d[2], LuceneField.Store.NO))
                        add(LuceneTextField("status", d[3], LuceneField.Store.NO))
                    },
                )
            }
        }

        DirectoryReader.open(lDir).use { reader ->
            val lSearcher = LuceneIndexSearcher(reader)
            val lStored = reader.storedFields()

            val lQueries = listOf(
                LuceneQueryParserUtil.parse(arrayOf("kotlin", "search"), arrayOf("title", "body"), LuceneStandardAnalyzer()),
                LuceneQueryParserUtil.parse(
                    "search",
                    arrayOf("title", "body", "status"),
                    arrayOf(LuceneBooleanClause.Occur.SHOULD, LuceneBooleanClause.Occur.SHOULD, LuceneBooleanClause.Occur.MUST_NOT),
                    LuceneStandardAnalyzer(),
                ),
                LuceneQueryParserUtil.parse(
                    arrayOf("kotlin", "guide", "archived"),
                    arrayOf("title", "body", "status"),
                    arrayOf(LuceneBooleanClause.Occur.SHOULD, LuceneBooleanClause.Occur.MUST, LuceneBooleanClause.Occur.MUST_NOT),
                    LuceneStandardAnalyzer(),
                ),
            )

            val kQueries = listOf(
                QueryParserUtil.parse(listOf("kotlin", "search"), listOf("title", "body"), StandardAnalyzer),
                QueryParserUtil.parse(
                    "search",
                    listOf("title", "body", "status"),
                    listOf(Occur.Should, Occur.Should, Occur.MustNot),
                    StandardAnalyzer,
                ),
                QueryParserUtil.parse(
                    listOf("kotlin", "guide", "archived"),
                    listOf("title", "body", "status"),
                    listOf(Occur.Should, Occur.Must, Occur.MustNot),
                    StandardAnalyzer,
                ),
            )

            for (i in lQueries.indices) {
                val lTop = lSearcher.search(lQueries[i], 10)
                val kTop = IndexSearcher(kIndex.asReader()).search(kQueries[i], 10)
                assertEquals(lTop.scoreDocs.size, kTop.scoreDocs.size, "Count mismatch on overload $i")
                for (h in lTop.scoreDocs.indices) {
                    assertEquals(lTop.scoreDocs[h].doc, kTop.scoreDocs[h].docId, "Doc mismatch overload $i hit $h")
                    assertEquals(lTop.scoreDocs[h].score.toDouble(), kTop.scoreDocs[h].score.toDouble(), 1e-5, "Score mismatch overload $i hit $h")
                }
            }
        }
        lDir.close()
    }
}
