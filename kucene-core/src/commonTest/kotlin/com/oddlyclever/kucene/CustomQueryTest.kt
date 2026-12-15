package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Application-defined queries run through the same execution contract as built-in ones (ADR-0004). */
class CustomQueryTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document.of(StringField("id", "0"), TextField("body", "socket timeout during handshake")))
        addDocument(Document.of(StringField("id", "1"), TextField("body", "timeout timeout after reconnect")))
        addDocument(Document.of(StringField("id", "2"), TextField("body", "socket read error")))
        addDocument(Document.of(StringField("id", "3"), TextField("body", "healthy response")))
    }
    private val searcher = IndexSearcher(index.asReader())

    private fun scores(query: Query): Map<Int, Float> =
        searcher.search(query, 10).scoreDocs.associate { it.docId to it.score }

    @Test
    fun leafQueryWithItsOwnScorerIsSearched() {
        val hits = searcher.search(DocListQuery(setOf(1, 3), 2.5f), 10)
        assertEquals(2, hits.totalHits)
        assertEquals(mapOf(1 to 2.5f, 3 to 2.5f), hits.scoreDocs.associate { it.docId to it.score })
        assertEquals(2, searcher.count(DocListQuery(setOf(1, 3), 1f)))
    }

    @Test
    fun customQueryNestsInsideBuiltInQueries() {
        val term = TermQuery("body", "socket")
        val combined = BooleanQuery(
            listOf(
                BooleanClause(term, Occur.Should),
                BooleanClause(DocListQuery(setOf(0, 3), 1f), Occur.Should),
            ),
        )
        val termScores = scores(term)
        val combinedScores = scores(combined)
        assertEquals(setOf(0, 2, 3), combinedScores.keys)
        assertEquals(termScores.getValue(0) + 1f, combinedScores.getValue(0))
        assertEquals(termScores.getValue(2), combinedScores.getValue(2))
        assertEquals(1f, combinedScores.getValue(3))
        assertEquals(scores(DocListQuery(setOf(0, 3), 1f)).mapValues { it.value * 2f }, scores(BoostQuery(DocListQuery(setOf(0, 3), 1f), 2f)))
    }

    @Test
    fun builtInQueryNestsInsideCustomQuery() {
        val term = TermQuery("body", "timeout")
        val scaled = scores(ScaledQuery(term, 3f))
        val plain = scores(term)
        assertEquals(plain.keys, scaled.keys)
        // Kotlin/JS keeps Float arithmetic in double precision, so compare within float precision.
        for ((doc, score) in plain) assertEquals(score * 3f, scaled.getValue(doc), 1e-6f)
    }

    @Test
    fun explanationComesFromTheWeight() {
        val query = ScaledQuery(TermQuery("body", "timeout"), 3f)
        val hits = searcher.search(query, 10).scoreDocs
        for (hit in hits) {
            val explanation = searcher.explain(query, hit.docId)
            assertTrue(explanation.isMatch)
            assertEquals(hit.score.toDouble(), explanation.value, 1e-6)
        }
        assertFalse(searcher.explain(query, 3).isMatch)
        assertEquals(1.5, searcher.explain(DocListQuery(setOf(2), 1.5f), 2).value)
    }

    @Test
    fun rewriteRunsBeforeScoring() {
        assertEquals(scores(TermQuery("body", "socket")), scores(AliasQuery("socket")))
        val nested = BooleanQuery(listOf(BooleanClause(AliasQuery("socket"), Occur.Must)))
        assertEquals(scores(BooleanQuery(listOf(BooleanClause(TermQuery("body", "socket"), Occur.Must)))), scores(nested))
    }

    @Test
    fun clauseLimitCountsTheLeavesACustomQueryVisits() {
        // As in Lucene, the check runs before each leaf is counted, so a limit of 2 refuses the fourth leaf.
        val wide = ScaledQuery(BooleanQuery(List(4) { BooleanClause(TermQuery("body", "t$it"), Occur.Must) }), 1f)
        val previous = IndexSearcher.maxClauseCount
        IndexSearcher.maxClauseCount = 2
        try {
            assertFailsWith<IndexSearcher.TooManyNestedClauses> { searcher.search(wide, 10) }
        } finally {
            IndexSearcher.maxClauseCount = previous
        }
    }

    @Test
    fun queryWithoutAWeightIsRefused() {
        val error = assertFailsWith<UnsupportedOperationException> { searcher.search(NoWeightQuery, 10) }
        assertTrue(error.message!!.contains("createWeight"))
    }

    /** Matches the global doc ids in [docs] with constant [score]. */
    private data class DocListQuery(val docs: Set<Int>, val score: Float) : Query {
        override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
            val query = this
            return object : Weight(query) {
                private fun local(context: LeafReaderContext): IntArray =
                    docs.map { it - context.docBase }.filter { it in 0 until context.reader.maxDoc }.sorted().toIntArray()

                override fun explain(context: LeafReaderContext, doc: Int): Explanation =
                    if (doc in local(context)) Explanation.match((score * boost).toDouble(), "in doc list")
                    else Explanation.noMatch("not in doc list")

                override fun scorerSupplier(context: LeafReaderContext): ScorerSupplier? {
                    val ids = local(context)
                    if (ids.isEmpty()) return null
                    return object : ScorerSupplier() {
                        override fun get(leadCost: Long): Scorer = ListScorer(ids, score * boost)

                        override fun cost(): Long = ids.size.toLong()
                    }
                }

                override fun isCacheable(ctx: LeafReaderContext): Boolean = true
            }
        }
    }

    private class ListScorer(private val ids: IntArray, private val value: Float) : Scorer() {
        private var i = -1
        private val it = object : DocIdSetIterator() {
            override fun docID(): Int = if (i < 0) -1 else if (i >= ids.size) NO_MORE_DOCS else ids[i]

            override fun nextDoc(): Int {
                if (i < ids.size) i++
                return docID()
            }

            override fun advance(target: Int): Int {
                while (docID() < target) nextDoc()
                return docID()
            }

            override fun cost(): Long = ids.size.toLong()
        }

        override fun docID(): Int = it.docID()

        override fun iterator(): DocIdSetIterator = it

        override fun score(): Float = value

        override fun getMaxScore(upTo: Int): Float = value
    }

    /** Multiplies the scores of [inner] by [factor], wrapping the inner query's own weight. */
    private data class ScaledQuery(val inner: Query, val factor: Float) : Query {
        override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight {
            val innerWeight = searcher.createWeight(inner, scoreMode, boost)
            return object : Weight(this) {
                override fun explain(context: LeafReaderContext, doc: Int): Explanation {
                    val e = innerWeight.explain(context, doc)
                    return if (!e.isMatch) e else Explanation.match((e.value.toFloat() * factor).toDouble(), "scaled by $factor", e)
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

        override fun visit(visitor: QueryVisitor) {
            inner.visit(visitor.getSubVisitor(Occur.Must, this))
        }
    }

    /** Rewrites to a term query on `body`, and has no weight of its own. */
    private data class AliasQuery(val word: String) : Query {
        override fun createWeight(searcher: IndexSearcher, scoreMode: ScoreMode, boost: Float): Weight =
            error("AliasQuery must be rewritten before a weight is created")

        override fun rewrite(searcher: IndexSearcher): Query = TermQuery("body", word)
    }

    private data object NoWeightQuery : Query
}
