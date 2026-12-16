package com.oddlyclever.kucene

import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.spans.SpanNearQuery as LuceneSpanNearQuery
import org.apache.lucene.queries.spans.SpanTermQuery as LuceneSpanTermQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/** `SpanNearQuery.Builder` with gaps matches and scores as Lucene 10.6's does (issue #13). */
class LuceneSpanGapParityTest {
    private val texts = listOf(
        "quick brown fox jumps",
        "quick red fox jumps",
        "quick fox jumps",
        "quick big brown fox",
        "fox quick brown",
        "quick bat fox", "quick bee fox", "quick bee bat", "quick blue brown fox", "quick bee bee bee",
    )

    @Test
    fun gapsMatchLucene() {
        val kucene = InMemoryIndex()
        texts.forEachIndexed { i, t -> kucene.addDocument(Document.of(StringField("id", "d$i"), TextField("body", t))) }
        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer).setMaxBufferedDocs(3)).use { w ->
                    texts.forEachIndexed { i, t ->
                        w.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", "d$i", LuceneField.Store.YES))
                                add(LuceneTextField("body", t, LuceneField.Store.NO))
                            },
                        )
                    }
                }
            }
            DirectoryReader.open(dir).use { reader ->
                val searcher = LuceneIndexSearcher(reader)
                val stored = searcher.storedFields()
                for (size in listOf(1, 2, 5)) {
                    val k = SpanNearQuery(
                        listOf(SpanTermQuery("body", "quick"), SpanMultiTermQueryWrapper(PrefixQuery("body", "b"), SpanRewriteMethod.TopTerms(size))),
                        slop = 2,
                    )
                    val lWrapper = org.apache.lucene.queries.spans.SpanMultiTermQueryWrapper(org.apache.lucene.search.PrefixQuery(Term("body", "b")))
                    lWrapper.setRewriteMethod(org.apache.lucene.queries.spans.SpanMultiTermQueryWrapper.TopTermsSpanBooleanQueryRewrite(size))
                    val l = LuceneSpanNearQuery(arrayOf(LuceneSpanTermQuery(Term("body", "quick")), lWrapper), 2, true)
                    val lHits = searcher.search(l, 20).scoreDocs.map { stored.document(it.doc).get("id") to it.score }
                    val kHits = kucene.search(k, 20).scoreDocs.map { kucene.document(it.docId).get("id") to it.score }
                    assertEquals(lHits, kHits, "top terms $size")
                }
                for ((size, order) in listOf(1 to 0, 2 to 0, 2 to 1, 3 to 1, 10 to 0)) {
                    val k = SpanNearQuery(
                        listOf(SpanTermQuery("body", "quick"), SpanMultiTermQueryWrapper(PrefixQuery("body", "b"), SpanRewriteMethod.FrequentTerms(size, FrequentTermsOrder.entries[order]))),
                        slop = 2,
                    )
                    val lWrapper = org.apache.lucene.queries.spans.SpanMultiTermQueryWrapper(org.apache.lucene.search.PrefixQuery(Term("body", "b")))
                    val lOrder = if (order == 0) org.apache.lucene.queries.spans.SpanMultiTermQueryWrapper.FrequentTermsSpanBooleanQueryRewrite.DF_ORDER
                    else org.apache.lucene.queries.spans.SpanMultiTermQueryWrapper.FrequentTermsSpanBooleanQueryRewrite.DF_THEN_TTF_ORDER
                    lWrapper.setRewriteMethod(org.apache.lucene.queries.spans.SpanMultiTermQueryWrapper.FrequentTermsSpanBooleanQueryRewrite(size, lOrder))
                    val l = LuceneSpanNearQuery(arrayOf(LuceneSpanTermQuery(Term("body", "quick")), lWrapper), 2, true)
                    val lHits = searcher.search(l, 20).scoreDocs.map { stored.document(it.doc).get("id") to it.score }
                    val kHits = kucene.search(k, 20).scoreDocs.map { kucene.document(it.docId).get("id") to it.score }
                    assertEquals(lHits, kHits, "frequent terms $size order $order")
                }
                for ((gap, slop) in listOf(1 to 0, 1 to 1, 2 to 0, 0 to 0)) {
                    val k = SpanNearQuery.newOrderedNearQuery("body")
                        .addClause(SpanTermQuery("body", "quick")).addGap(gap).addClause(SpanTermQuery("body", "fox"))
                        .setSlop(slop).build()
                    val l = LuceneSpanNearQuery.newOrderedNearQuery("body")
                        .addClause(LuceneSpanTermQuery(Term("body", "quick"))).addGap(gap).addClause(LuceneSpanTermQuery(Term("body", "fox")))
                        .setSlop(slop).build()
                    val lHits = searcher.search(l, 20).scoreDocs.map { stored.document(it.doc).get("id") to it.score }
                    val kHits = kucene.search(k, 20).scoreDocs.map { kucene.document(it.docId).get("id") to it.score }
                    assertEquals(lHits, kHits, "gap=$gap slop=$slop")
                }
            }
        }
    }
}
