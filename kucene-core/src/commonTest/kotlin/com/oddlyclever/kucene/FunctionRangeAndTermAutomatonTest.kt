package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FunctionRangeAndTermAutomatonTest {

    // ---- FunctionRangeQuery ----

    @Test
    fun functionRangeInclusiveExclusiveAndOpenBounds() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(StringField("id", "d0"), DoubleDocValuesField("score", 1.5), TextField("body", "item zero")))
        index.addDocument(Document.of(StringField("id", "d1"), DoubleDocValuesField("score", 2.0), TextField("body", "item one")))
        index.addDocument(Document.of(StringField("id", "d2"), DoubleDocValuesField("score", 3.5), TextField("body", "item two")))
        index.addDocument(Document.of(StringField("id", "d3"), DoubleDocValuesField("score", 5.0), TextField("body", "item three")))
        index.addDocument(Document.of(StringField("id", "missing"), TextField("body", "item missing")))
        index.addDocument(Document.of(StringField("id", "nan"), DoubleDocValuesField("score", Double.NaN), TextField("body", "item nan")))

        val searcher = IndexSearcher(index.asReader())

        // Inclusive [2.0 TO 5.0]
        val inclusive = searcher.search(FunctionRangeQuery(DoubleValuesSource.fromDoubleField("score"), 2.0, 5.0, includeLower = true, includeUpper = true), 10)
        assertEquals(listOf(3, 2, 1), inclusive.scoreDocs.map { it.docId })
        assertEquals(5.0, inclusive.scoreDocs[0].score.toDouble(), 1e-6)
        assertEquals(2.0, inclusive.scoreDocs[2].score.toDouble(), 1e-6)

        // Exclusive lower, inclusive upper {2.0 TO 5.0]
        val exclLower = searcher.search(FunctionRangeQuery(DoubleValuesSource.fromDoubleField("score"), 2.0, 5.0, includeLower = false, includeUpper = true), 10)
        assertEquals(setOf(2, 3), exclLower.scoreDocs.map { it.docId }.toSet())

        // Inclusive lower, exclusive upper [2.0 TO 5.0}
        val exclUpper = searcher.search(FunctionRangeQuery(DoubleValuesSource.fromDoubleField("score"), 2.0, 5.0, includeLower = true, includeUpper = false), 10)
        assertEquals(setOf(1, 2), exclUpper.scoreDocs.map { it.docId }.toSet())

        // Open upper [3.5 TO *]
        val openUpper = index.search(FunctionRangeQuery(DoubleValuesSource.fromDoubleField("score"), lowerVal = 3.5), 10)
        assertEquals(setOf(2, 3), openUpper.scoreDocs.map { it.docId }.toSet())

        // Open lower [* TO 2.0}
        val openLower = searcher.search(FunctionRangeQuery(DoubleValuesSource.fromDoubleField("score"), upperVal = 2.0, includeUpper = false), 10)
        assertEquals(setOf(0), openLower.scoreDocs.map { it.docId }.toSet())

        // Unbounded [* TO *] excludes missing & NaN
        val allValid = searcher.search(FunctionRangeQuery(DoubleValuesSource.fromDoubleField("score")), 10)
        assertEquals(setOf(0, 1, 2, 3), allValid.scoreDocs.map { it.docId }.toSet())

        // FromQuery source and Constant source
        val fromQuery = FunctionRangeQuery(DoubleValuesSource.fromQuery(TermQuery("body", "one")), lowerVal = 0.0)
        assertEquals(setOf(1), searcher.search(fromQuery, 10).scoreDocs.map { it.docId }.toSet())

        val constHit = FunctionRangeQuery(DoubleValuesSource.constant(4.0), lowerVal = 3.0, upperVal = 5.0)
        assertEquals(6, searcher.search(constHit, 10).totalHits)

        // Explain + toString
        val q = FunctionRangeQuery(DoubleValuesSource.fromDoubleField("score"), 2.5, 4.5, includeLower = false, includeUpper = true)
        assertTrue(q.toString().startsWith("frange("))
        assertTrue(q.toString().endsWith(":{2.5 TO 4.5]"))
        assertTrue(searcher.explain(q, 2).isMatch)
        assertFalse(searcher.explain(q, 1).isMatch)
        assertFalse(searcher.explain(q, 4).isMatch)

        // Scores source rejected
        assertFailsWith<IllegalArgumentException> {
            searcher.search(FunctionRangeQuery(DoubleValuesSource.Scores, 0.0, 10.0), 10)
        }
    }

    // ---- LargeNumHitsTopDocsCollector ----

    @Test
    fun largeNumHitsCollectorListModePqTransitionTiesAndNonDestructiveTopDocs() {
        assertFailsWith<IllegalArgumentException> { LargeNumHitsTopDocsCollector(0) }
        assertFailsWith<IllegalArgumentException> { LargeNumHitsTopDocsCollector(-3) }

        // List mode when totalHits <= requestedHitCount
        val listCollector = LargeNumHitsTopDocsCollector(5)
        listCollector.collect(2, 1.5)
        listCollector.collect(0, 3.0)
        listCollector.collect(1, 3.0)
        assertFalse(listCollector.usingPriorityQueue)
        assertEquals(3, listCollector.totalHits)

        val listTop = listCollector.topDocs()
        assertEquals(3, listTop.totalHits)
        assertEquals(listOf(ScoreDoc(0, 3.0f), ScoreDoc(1, 3.0f), ScoreDoc(2, 1.5f)), listTop.scoreDocs)
        // Non-destructive: repeated calls return equal results
        assertEquals(listTop, listCollector.topDocs())

        // Exact boundary stays in list mode until overflow
        listCollector.collect(3, 0.5)
        listCollector.collect(4, 2.0)
        assertFalse(listCollector.usingPriorityQueue)
        assertEquals(5, listCollector.topDocs().scoreDocs.size)

        // Transition to min-heap on overflow and break score ties by lower docId
        val pqCollector = LargeNumHitsTopDocsCollector(3)
        pqCollector.collect(0, 2.0)
        pqCollector.collect(1, 1.0)
        pqCollector.collect(2, 2.0)
        assertFalse(pqCollector.usingPriorityQueue)
        pqCollector.collect(3, 2.0) // lower docIds (0, 2) beat docId 3 on tie
        assertTrue(pqCollector.usingPriorityQueue)
        pqCollector.collect(4, 5.0)
        assertEquals(5, pqCollector.totalHits)

        val pqTop = pqCollector.topDocs()
        assertEquals(5, pqTop.totalHits)
        assertEquals(listOf(ScoreDoc(4, 5.0f), ScoreDoc(0, 2.0f), ScoreDoc(2, 2.0f)), pqTop.scoreDocs)
        // Partial howMany is non-destructive
        assertEquals(listOf(ScoreDoc(4, 5.0f), ScoreDoc(0, 2.0f)), pqCollector.topDocs(2).scoreDocs)
        assertEquals(3, pqCollector.topDocs().scoreDocs.size)
        assertEquals(TopDocs(0, emptyList(), TotalHitsRelation.EqualTo), pqCollector.topDocs(0))
        assertFailsWith<IllegalArgumentException> { pqCollector.topDocs(-1) }

        // collectAll over real IndexSearcher
        val index = InMemoryIndex(StandardAnalyzer)
        for (i in 0 until 20) {
            index.addDocument(Document.of(StringField("id", "$i"), TextField("body", if (i % 2 == 0) "alpha beta" else "alpha")))
        }
        val searcher = IndexSearcher(index.asReader())
        val allCollector = LargeNumHitsTopDocsCollector(6)
        val collected = allCollector.collectAll(searcher, TermQuery("body", "alpha"))
        val baseline = searcher.search(TermQuery("body", "alpha"), 6)
        assertEquals(baseline.totalHits, collected.totalHits)
        assertEquals(baseline.scoreDocs, collected.scoreDocs)
    }

    // ---- TermAutomatonQuery & TokenStreamToTermAutomatonQuery ----

    @Test
    fun termAutomatonRewriteAndValidationInvariants() {
        // Empty automaton -> MatchNoDocsQuery
        val empty = TermAutomatonQuery("body").apply {
            createState()
            finish()
        }
        assertIs<MatchNoDocsQuery>(empty.rewrite())

        // Singleton 1-term -> TermQuery
        val single = TermAutomatonQuery("body").apply {
            val s0 = createState()
            val s1 = createState()
            setAccept(s1, true)
            addTransition(s0, s1, "hello")
            finish()
        }
        assertEquals(TermQuery("body", "hello"), single.rewrite())

        // Linear phrase -> PhraseQuery
        val phrase = TermAutomatonQuery("body").apply {
            val s0 = createState()
            val s1 = createState()
            val s2 = createState()
            setAccept(s2, true)
            addTransition(s0, s1, "quick")
            addTransition(s1, s2, "fox")
            finish()
        }
        assertEquals(PhraseQuery("body", listOf("quick", "fox"), slop = 0, positions = listOf(0, 1)), phrase.rewrite())

        // Linear phrase with ANY -> PhraseQuery with position gap
        val anyGap = TermAutomatonQuery("body").apply {
            val s0 = createState()
            val s1 = createState()
            val s2 = createState()
            val s3 = createState()
            setAccept(s3, true)
            addTransition(s0, s1, "comes")
            addAnyTransition(s1, s2)
            addTransition(s2, s3, "sun")
            finish()
        }
        assertEquals(PhraseQuery("body", listOf("comes", "sun"), slop = 0, positions = listOf(0, 2)), anyGap.rewrite())

        // Synonym linear -> MultiPhraseQuery
        val multi = TermAutomatonQuery("body").apply {
            val s0 = createState()
            val s1 = createState()
            val s2 = createState()
            setAccept(s2, true)
            addTransition(s0, s1, "comes")
            addTransition(s1, s2, "sun")
            addTransition(s1, s2, "moon")
            finish()
        }
        val mpq = assertIs<MultiPhraseQuery>(multi.rewrite())
        assertEquals(listOf(listOf("comes"), listOf("sun", "moon")), mpq.termArrays)

        // Branching (slop / alternation) keeps TermAutomatonQuery
        val branch = TermAutomatonQuery("body").apply {
            val s0 = createState()
            val s1 = createState()
            val s2 = createState()
            val s3 = createState()
            setAccept(s3, true)
            addTransition(s0, s1, "comes")
            addAnyTransition(s1, s2)
            addTransition(s1, s3, "sun")
            addTransition(s2, s3, "sun")
            finish()
        }
        assertSame(branch, branch.rewrite())
        assertTrue(branch.isFinished())
        assertTrue(branch.toDot().contains("digraph Automaton"))

        // Guardrails: unfinished use, double finish, empty string, leading ANY, trailing ANY
        val unfinished = TermAutomatonQuery("body").apply { createState() }
        assertFailsWith<IllegalStateException> { unfinished.rewrite() }
        assertFailsWith<IllegalStateException> { unfinished.toDot() }

        assertFailsWith<IllegalStateException> { single.finish() }
        assertFailsWith<IllegalStateException> { single.createState() }

        assertFailsWith<IllegalStateException> {
            TermAutomatonQuery("body").apply {
                val s0 = createState()
                setAccept(s0, true)
                finish()
            }
        }
        assertFailsWith<IllegalStateException> {
            TermAutomatonQuery("body").apply {
                val s0 = createState()
                val s1 = createState()
                setAccept(s1, true)
                addAnyTransition(s0, s1)
                finish()
            }
        }
        assertFailsWith<IllegalStateException> {
            TermAutomatonQuery("body").apply {
                val s0 = createState()
                val s1 = createState()
                val s2 = createState()
                setAccept(s2, true)
                addTransition(s0, s1, "a")
                addAnyTransition(s1, s2)
                finish()
            }
        }
    }

    @Test
    fun termAutomatonExecutionLoopsMultipleMatchesAndTokenStreamConversion() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(StringField("id", "0"), TextField("body", "here comes sun a b c d e")))
        index.addDocument(Document.of(StringField("id", "1"), TextField("body", "here comes the sun and comes bright sun")))
        index.addDocument(Document.of(StringField("id", "2"), TextField("body", "here comes the other sun")))
        index.addDocument(Document.of(StringField("id", "3"), TextField("body", "new york city")))
        index.addDocument(Document.of(StringField("id", "4"), TextField("body", "nyc city")))

        // Branching: "comes sun" | "comes * sun"
        val slopQ = TermAutomatonQuery("body").apply {
            val s0 = createState()
            val s1 = createState()
            val s2 = createState()
            val s3 = createState()
            setAccept(s3, true)
            addTransition(s0, s1, "comes")
            addAnyTransition(s1, s2)
            addTransition(s1, s3, "sun")
            addTransition(s2, s3, "sun")
            finish()
        }
        val searcher = IndexSearcher(index.asReader())
        val hits = searcher.search(slopQ, 10)
        assertEquals(setOf(0, 1), hits.scoreDocs.map { it.docId }.toSet())
        // Doc 1 matches twice ("comes the sun" and "comes bright sun"), so it outscores or ties doc 0 despite longer length
        assertEquals(1, hits.scoreDocs[0].docId)
        assertTrue(searcher.explain(slopQ, 1).isMatch)
        assertFalse(searcher.explain(slopQ, 2).isMatch)

        // Graph TokenStream with synonym span ("nyc" with positionLength=2 alongside "new" + "york") + "city"
        val graphTokens = listOf(
            Token("new", position = 0, startOffset = 0, endOffset = 3, positionLength = 1),
            Token("nyc", position = 0, startOffset = 0, endOffset = 8, positionLength = 2),
            Token("york", position = 1, startOffset = 4, endOffset = 8, positionLength = 1),
            Token("city", position = 2, startOffset = 9, endOffset = 13, positionLength = 1),
        )
        val conv = TokenStreamToTermAutomatonQuery()
        val graphQuery = conv.toQuery("body", graphTokens)
        assertEquals(setOf(3, 4), index.search(graphQuery, 10).scoreDocs.map { it.docId }.toSet())

        // Wildcard '*' token
        val wildQuery = conv.toQuery(
            "body",
            listOf(
                Token("comes", position = 0, startOffset = 0, endOffset = 5),
                Token("*", position = 1, startOffset = 6, endOffset = 7),
                Token("sun", position = 2, startOffset = 8, endOffset = 11),
            ),
        )
        assertEquals(setOf(1), index.search(wildQuery, 10).scoreDocs.map { it.docId }.toSet())

        // Hole rejection vs collapse
        val holeTokens = listOf(
            Token("comes", position = 0, startOffset = 0, endOffset = 5),
            Token("sun", position = 2, startOffset = 10, endOffset = 13),
        )
        assertFailsWith<IllegalArgumentException> { conv.toQuery("body", holeTokens) }
        val collapsingConv = TokenStreamToTermAutomatonQuery(preservePositionIncrements = false)
        assertEquals(setOf(0), index.search(collapsingConv.toQuery("body", holeTokens), 10).scoreDocs.map { it.docId }.toSet())

        // Cyclic automaton: "comes (the|bright)* sun"
        val loopQ = TermAutomatonQuery("body").apply {
            val s0 = createState()
            val s1 = createState()
            val s2 = createState()
            setAccept(s2, true)
            addTransition(s0, s1, "comes")
            addTransition(s1, s1, "the")
            addTransition(s1, s1, "bright")
            addTransition(s1, s1, "other")
            addTransition(s1, s2, "sun")
            finish()
        }
        assertEquals(setOf(0, 1, 2), searcher.search(loopQ, 10).scoreDocs.map { it.docId }.toSet())
    }
}
