package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LeafReaderContext as LuceneLeafReaderContext
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.BoostQuery as LuceneBoostQuery
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.Explanation as LuceneExplanation
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.QueryVisitor as LuceneQueryVisitor
import org.apache.lucene.search.ScoreMode as LuceneScoreMode
import org.apache.lucene.search.Scorer as LuceneScorer
import org.apache.lucene.search.ScorerSupplier as LuceneScorerSupplier
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.Weight as LuceneWeight
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * The same application-defined query, written once against Lucene's `Query`/`Weight`/`Scorer` and once against
 * Kucene's, gives the same hits, scores and explanation values, alone and nested in built-in queries.
 */
class LuceneCustomQueryParityTest {
    private val bodies = listOf(
        "socket timeout on retry during handshake",
        "timeout timeout socket timeout after reconnect",
        "socket read timeout during handshake",
        "authentication token expired after reconnect",
        "healthy response from cache healthcheck",
    )

    @Test
    fun customQueryMatchesLuceneAloneAndNested() {
        val kIndex = InMemoryIndex()
        bodies.forEachIndexed { i, b -> kIndex.addDocument(Document.of(StringField("id", "$i"), TextField("body", b))) }
        val kSearcher = IndexSearcher(kIndex.asReader())
        ByteBuffersDirectory().use { dir ->
            LuceneStandardAnalyzer().use { analyzer ->
                IndexWriter(dir, IndexWriterConfig(analyzer)).use { w ->
                    bodies.forEachIndexed { i, b ->
                        w.addDocument(
                            LuceneDocument().apply {
                                add(LuceneStringField("id", "$i", LuceneField.Store.YES))
                                add(LuceneTextField("body", b, LuceneField.Store.NO))
                            },
                        )
                    }
                }
            }
            DirectoryReader.open(dir).use { reader ->
                val lSearcher = LuceneIndexSearcher(reader)
                val cases: List<Pair<Query, LuceneQuery>> = listOf(
                    ScaledQuery(TermQuery("body", "timeout"), 2.5f) to LuceneScaledQuery(LuceneTermQuery(Term("body", "timeout")), 2.5f),
                    BooleanQuery(
                        listOf(
                            BooleanClause(ScaledQuery(TermQuery("body", "timeout"), 2.5f), Occur.Must),
                            BooleanClause(TermQuery("body", "socket"), Occur.Should),
                        ),
                    ) to LuceneBooleanQuery.Builder()
                        .add(LuceneScaledQuery(LuceneTermQuery(Term("body", "timeout")), 2.5f), LuceneBooleanClause.Occur.MUST)
                        .add(LuceneTermQuery(Term("body", "socket")), LuceneBooleanClause.Occur.SHOULD)
                        .build(),
                    BoostQuery(ScaledQuery(TermQuery("body", "reconnect"), 0.5f), 3f) to
                        LuceneBoostQuery(LuceneScaledQuery(LuceneTermQuery(Term("body", "reconnect")), 0.5f), 3f),
                    ScaledQuery(
                        BooleanQuery(
                            listOf(
                                BooleanClause(TermQuery("body", "socket"), Occur.Should),
                                BooleanClause(TermQuery("body", "handshake"), Occur.Should),
                            ),
                        ),
                        1.75f,
                    ) to LuceneScaledQuery(
                        LuceneBooleanQuery.Builder()
                            .add(LuceneTermQuery(Term("body", "socket")), LuceneBooleanClause.Occur.SHOULD)
                            .add(LuceneTermQuery(Term("body", "handshake")), LuceneBooleanClause.Occur.SHOULD)
                            .build(),
                        1.75f,
                    ),
                )
                val lPhrase = { slop: Int -> org.apache.lucene.search.PhraseQuery(slop, "body", "socket", "timeout") }
                val boostCases: List<Pair<Query, LuceneQuery>> = listOf(
                    BoostQuery(PhraseQuery("body", listOf("socket", "timeout")), 2.5f) to LuceneBoostQuery(lPhrase(0), 2.5f),
                    BoostQuery(PhraseQuery("body", listOf("socket", "timeout"), slop = 2), 1.5f) to LuceneBoostQuery(lPhrase(2), 1.5f),
                    BooleanQuery(
                        listOf(
                            BooleanClause(BoostQuery(PhraseQuery("body", listOf("socket", "timeout"), slop = 1), 3f), Occur.Should),
                            BooleanClause(TermQuery("body", "handshake"), Occur.Should),
                        ),
                    ) to LuceneBooleanQuery.Builder()
                        .add(LuceneBoostQuery(lPhrase(1), 3f), LuceneBooleanClause.Occur.SHOULD)
                        .add(LuceneTermQuery(Term("body", "handshake")), LuceneBooleanClause.Occur.SHOULD)
                        .build(),
                    BoostQuery(SpanNearQuery(listOf(SpanTermQuery("body", "socket"), SpanTermQuery("body", "timeout")), slop = 1), 2f) to
                        LuceneBoostQuery(
                            org.apache.lucene.queries.spans.SpanNearQuery(
                                arrayOf(
                                    org.apache.lucene.queries.spans.SpanTermQuery(Term("body", "socket")),
                                    org.apache.lucene.queries.spans.SpanTermQuery(Term("body", "timeout")),
                                ),
                                1,
                                true,
                            ),
                            2f,
                        ),
                )
                for ((kq, lq) in cases + boostCases) {
                    val lHits = lSearcher.search(lq, 10).scoreDocs
                    val kHits = kSearcher.search(kq, 10).scoreDocs
                    val lStored = lSearcher.storedFields()
                    assertEquals(lHits.map { lStored.document(it.doc).get("id") }, kHits.map { kIndex.document(it.docId).get("id") }, "hit order for $kq")
                    for (i in lHits.indices) {
                        assertEquals(lHits[i].score, kHits[i].score, "score at rank $i for $kq")
                    }
                    for (hit in kHits) {
                        assertEquals(hit.score.toDouble(), kSearcher.explain(kq, hit.docId).value, "explain for $kq doc ${hit.docId}")
                    }
                    for (hit in lHits) {
                        assertEquals(hit.score, lSearcher.explain(lq, hit.doc).value.toFloat(), "Lucene explain for $lq")
                    }
                }
            }
        }
    }

    /** Kucene: multiplies [inner]'s scores by [factor] through the inner query's own weight. */
    private data class ScaledQuery(val inner: Query, val factor: Float) : Query {
        override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
            val innerWeight = searcher.createWeight(inner, scoreMode, boost)
            return object : Weight(this) {
                override fun explain(context: LeafReaderContext, doc: Int): Explanation {
                    val e = innerWeight.explain(context, doc)
                    return if (!e.isMatch) e else Explanation.match((e.value.toFloat() * factor).toDouble(), "scaled", e)
                }

                override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
                    val supplier = innerWeight.scorerSupplier(context) ?: return null
                    return object : ScorerSupplier() {
                        override fun get(leadCost: Long): Scorer {
                            val s = supplier.get(leadCost)
                            return object : Scorer() {
                                override fun docID(): Int = s.docID()

                                override fun iterator(): DocIdSetIterator = s.iterator()

                                override fun score(): Float = s.score() * factor

                                override fun getMaxScore(upTo: Int): Float = s.getMaxScore(upTo) * factor
                            }
                        }

                        override fun cost(): Long = supplier.cost()
                    }
                }

                override fun isCacheable(ctx: LeafReaderContext): Boolean = false
            }
        }

        override fun rewrite(searcher: IndexSearcher): Query {
            val r = searcher.rewrite(inner)
            return if (r == inner) this else ScaledQuery(r, factor)
        }

        override fun visit(visitor: QueryVisitor) = inner.visit(visitor.getSubVisitor(Occur.Must, this))
    }

    /** Lucene: the same query as [ScaledQuery]. */
    private class LuceneScaledQuery(val inner: LuceneQuery, val factor: Float) : LuceneQuery() {
        override fun createWeight(searcher: LuceneIndexSearcher, scoreMode: LuceneScoreMode, boost: Float): LuceneWeight {
            val innerWeight = searcher.createWeight(inner, scoreMode, boost)
            return object : LuceneWeight(this) {
                override fun explain(context: LuceneLeafReaderContext, doc: Int): LuceneExplanation {
                    val e = innerWeight.explain(context, doc)
                    return if (!e.isMatch) e else LuceneExplanation.match(e.value.toFloat() * factor, "scaled", e)
                }

                override fun scorerSupplier(context: LuceneLeafReaderContext): LuceneScorerSupplier? {
                    val supplier = innerWeight.scorerSupplier(context) ?: return null
                    return object : LuceneScorerSupplier() {
                        override fun get(leadCost: Long): LuceneScorer {
                            val s = supplier.get(leadCost)
                            return object : LuceneScorer() {
                                override fun docID(): Int = s.docID()

                                override fun iterator(): LuceneDocIdSetIterator = s.iterator()

                                override fun score(): Float = s.score() * factor

                                override fun getMaxScore(upTo: Int): Float = s.getMaxScore(upTo) * factor
                            }
                        }

                        override fun cost(): Long = supplier.cost()
                    }
                }

                override fun isCacheable(ctx: LuceneLeafReaderContext): Boolean = false
            }
        }

        override fun rewrite(indexSearcher: LuceneIndexSearcher): LuceneQuery {
            val r = inner.rewrite(indexSearcher)
            return if (r === inner) this else LuceneScaledQuery(r, factor)
        }

        override fun visit(visitor: LuceneQueryVisitor) = inner.visit(visitor.getSubVisitor(LuceneBooleanClause.Occur.MUST, this))

        override fun toString(field: String?): String = "scaled($inner, $factor)"

        override fun equals(other: Any?): Boolean = other is LuceneScaledQuery && other.inner == inner && other.factor == factor

        override fun hashCode(): Int = 31 * inner.hashCode() + factor.hashCode()
    }
}
