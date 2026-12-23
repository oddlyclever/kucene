package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.MultiTermRewrite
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
import org.apache.lucene.queryparser.flexible.standard.StandardQueryParser as LuceneStandardQueryParser
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MultiTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** `StandardQueryParser.multiTermRewriteMethod` scores multi-term queries as Lucene's does. */
class LuceneStandardRewriteMethodParityTest {
    private val texts = listOf(
        "socket timeout on retry during handshake",
        "socket read timeout healthcheck failed",
        "fast socket retry with quick backoff",
        "timeouts and retries were slow",
        "the quick brown fox",
    )

    @Test
    fun rewriteMethodsMatchLucene() {
        val kucene = InMemoryIndex()
        texts.forEachIndexed { i, t -> kucene.addDocument(Document.of(StringField("id", "d$i"), TextField("body", t))) }
        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { w ->
                    texts.forEachIndexed { i, t ->
                        w.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", "d$i", LuceneField.Store.YES))
                                add(LuceneTextField("body", t, LuceneField.Store.NO))
                            },
                        )
                    }
                }
                DirectoryReader.open(dir).use { reader ->
                    val searcher = LuceneIndexSearcher(reader)
                    val stored = searcher.storedFields()
                    val methods: List<Pair<MultiTermRewrite?, MultiTermQuery.RewriteMethod?>> = listOf(
                        null to null,
                        MultiTermRewrite.ScoringBoolean to MultiTermQuery.SCORING_BOOLEAN_REWRITE,
                        MultiTermRewrite.TopTermsScoringBoolean(2) to MultiTermQuery.TopTermsScoringBooleanQueryRewrite(2),
                        MultiTermRewrite.TopTermsBlendedFreqScoring(3) to MultiTermQuery.TopTermsBlendedFreqScoringRewrite(3),
                    )
                    for ((kMethod, lMethod) in methods) {
                        for (q in listOf("sock* ret*", "t?meout*", "/ti.*/", "body:[a TO h]")) {
                            val kParser = StandardQueryParser(StandardAnalyzer).apply { multiTermRewriteMethod = kMethod }
                            val lParser = LuceneStandardQueryParser(analyzer).apply { if (lMethod != null) multiTermRewriteMethod = lMethod }
                            val lHits = searcher.search(lParser.parse(q, "body"), 10).scoreDocs.map { stored.document(it.doc).get("id") to it.score }
                            val kHits = kucene.search(kParser.parse(q, "body"), 10).scoreDocs.map { kucene.document(it.docId).get("id") to it.score }
                            assertEquals(lHits, kHits, "<$q> with $kMethod")
                        }
                    }
                }
            }
        }
    }
}
