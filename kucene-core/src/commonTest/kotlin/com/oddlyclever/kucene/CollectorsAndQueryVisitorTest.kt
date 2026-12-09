package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CollectorsAndQueryVisitorTest {
    private fun buildSampleIndex(): InMemoryIndex {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "d0"), TextField("body", "lucene search engine", stored = true), NumericDocValuesField("weight", 5L)))
        index.addDocument(Document.of(StringField("id", "d1"), TextField("body", "search engine", stored = true), NumericDocValuesField("weight", 0L)))
        index.addDocument(Document.of(StringField("id", "d2"), TextField("body", "lucene lucene ranking", stored = true), NumericDocValuesField("weight", -3L)))
        index.addDocument(Document.of(StringField("id", "d3"), TextField("body", "kucene kotlin search", stored = true), NumericDocValuesField("weight", 8L)))
        index.addDocument(Document.of(StringField("id", "d4"), TextField("body", "other text", stored = true), NumericDocValuesField("weight", 2L)))
        return index
    }

    @Test
    fun collectorsAndSearchCountWorkTogether() {
        val index = buildSampleIndex()
        val query = TermQuery("body", "search")

        assertEquals(3, index.count(query))

        val total = TotalHitCountCollector()
        val top = TopScoreDocCollector(numHits = 2, totalHitsThreshold = Int.MAX_VALUE)
        val positive = PositiveScoresOnlyCollector(TopScoreDocCollector(numHits = 10))
        val caching = CachingCollector.create(top, cacheScores = true, maxDocsToCache = 10)
        val wrapped = MultiCollector.wrap(null, total, caching, positive)

        index.search(query, wrapped)
        assertEquals(3, total.totalHits)
        assertEquals(2, top.topDocs().scoreDocs.size)
        assertEquals(3, top.topDocs().totalHits)
        assertTrue(caching.isCached())

        // Replay cached hits and scores to a fresh TopScoreDocCollector
        val replayed = TopScoreDocCollector(numHits = 10)
        caching.replay(replayed)
        assertEquals(3, replayed.topDocs().totalHits)
        assertEquals(top.topDocs().scoreDocs.first().docId, replayed.topDocs().scoreDocs.first().docId)
        assertEquals(top.topDocs().scoreDocs.map { it.docId }, replayed.topDocs(0, 2).scoreDocs.map { it.docId })
        assertEquals(replayed.topDocs().scoreDocs.drop(1).map { it.docId }, replayed.topDocs(1, 2).scoreDocs.map { it.docId })

        // PositiveScoresOnlyCollector drops zero and negative scores
        val weightedAll = FunctionQuery(DoubleValuesSource.fromLongField("weight"))
        val posCollector = TopScoreDocCollector(numHits = 10)
        val posFilter = PositiveScoresOnlyCollector(posCollector)
        val zeroNegQuery = FunctionScoreQuery(MatchAllDocsQuery, DoubleValuesSource.fromLongField("weight"))
        index.search(zeroNegQuery, posFilter)
        assertEquals(3, posCollector.topDocs().totalHits) // weights 5, 8, 2 are > 0; 0 and -3 excluded
        assertTrue(weightedAll is FunctionQuery)

        // MultiCollector null / single-unwrap / error rules
        assertSame(total, MultiCollector.wrap(null, total, null))
        assertFailsWith<IllegalArgumentException> { MultiCollector.wrap(null, null) }

        // CachingCollector invalidates on overflow and replay throws
        val overflowing = CachingCollector.create(TotalHitCountCollector(), cacheScores = false, maxDocsToCache = 2)
        index.search(MatchAllDocsQuery, overflowing)
        assertFalse(overflowing.isCached())
        assertFailsWith<IllegalStateException> { overflowing.replay(TotalHitCountCollector()) }

        // Early leaf termination via CollectionTerminatedException
        val seenDocs = ArrayList<Int>()
        val earlyTerminator = object : SimpleCollector() {
            override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE_NO_SCORES
            override fun collect(doc: Int) {
                seenDocs.add(doc)
                if (seenDocs.size == 2) throw CollectionTerminatedException()
            }
        }
        val fullCount = TotalHitCountCollector()
        index.search(MatchAllDocsQuery, MultiCollector.wrap(earlyTerminator, fullCount))
        assertEquals(2, seenDocs.size)
        assertEquals(5, fullCount.totalHits)
        val modeCheck: ScoreMode = MultiCollector.wrap(TotalHitCountCollector(), TopScoreDocCollector(5)).scoreMode()
        assertEquals(ScoreMode.COMPLETE, modeCheck)
    }

    @Test
    fun filterCollectorAndStandaloneCachingCollectorWork() {
        val index = buildSampleIndex()
        val standalone = CachingCollector.create(cacheScores = true, maxRAMMB = 1.0)
        var leavesSeen = 0
        val countingFilter = object : FilterCollector(standalone) {
            override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
                leavesSeen++
                return super.getLeafCollector(context)
            }
        }
        index.search(TermQuery("body", "lucene"), countingFilter)
        assertEquals(1, leavesSeen)
        assertTrue(standalone.isCached())

        val replayed = TopScoreDocCollector(10)
        standalone.replay(replayed)
        assertEquals(2, replayed.topDocs().totalHits)
    }

    @Test
    fun queryVisitorCollectsTermsAndFiltersFieldsAndMustNot() {
        val q = BooleanQuery(
            listOf(
                BooleanClause(TermQuery("title", "rust"), Occur.Must),
                BooleanClause(PhraseQuery("body", listOf("fast", "search")), Occur.Should),
                BooleanClause(ConstantScoreQuery(TermQuery("tag", "kmp")), Occur.Filter),
                BooleanClause(TermQuery("body", "deprecated"), Occur.MustNot),
                BooleanClause(SpanNearQuery(listOf(SpanTermQuery("body", "vector"), SpanTermQuery("body", "index")), slop = 1), Occur.Should),
                BooleanClause(PrefixQuery("title", "pre"), Occur.Should),
            ),
        )

        val collected = LinkedHashSet<QueryTerm>()
        q.visit(QueryVisitor.termCollector(collected))
        assertEquals(
            setOf(
                QueryTerm("title", "rust"),
                QueryTerm("body", "fast"),
                QueryTerm("body", "search"),
                QueryTerm("tag", "kmp"),
                QueryTerm("body", "vector"),
                QueryTerm("body", "index"),
            ),
            collected,
        )

        val leaves = ArrayList<Query>()
        val seenOccurs = ArrayList<Occur>()
        val bodyOnlyTerms = LinkedHashSet<QueryTerm>()
        q.visit(
            object : QueryVisitor() {
                override fun acceptField(field: String): Boolean = field == "body"

                override fun getSubVisitor(occur: Occur, parent: Query): QueryVisitor {
                    seenOccurs.add(occur)
                    return super.getSubVisitor(occur, parent)
                }

                override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                    bodyOnlyTerms.addAll(terms)
                }

                override fun visitLeaf(query: Query) {
                    leaves.add(query)
                }
            },
        )
        assertEquals(
            setOf(
                QueryTerm("body", "fast"),
                QueryTerm("body", "search"),
                QueryTerm("body", "vector"),
                QueryTerm("body", "index"),
            ),
            bodyOnlyTerms,
        )
        assertTrue(Occur.Filter in seenOccurs)
        assertTrue(Occur.MustNot in seenOccurs)
        assertTrue(leaves.isEmpty()) // PrefixQuery was on "title", filtered out by acceptField

        val withAllLeaves = ArrayList<Query>()
        q.visit(
            object : QueryVisitor() {
                override fun visitLeaf(query: Query) {
                    withAllLeaves.add(query)
                }
            },
        )
        assertEquals(listOf<Query>(PrefixQuery("title", "pre")), withAllLeaves)
    }
}
