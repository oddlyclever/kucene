package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.MultiReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AdvancedQueriesAndSortTest {
    @Test
    fun fuzzyQueryHandlesEditsPrefixTranspositionsAndCap() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(StringField("id", "d0"), TextField("body", "roam roam")))
        index.addDocument(Document.of(StringField("id", "d1"), TextField("body", "foam")))
        index.addDocument(Document.of(StringField("id", "d2"), TextField("body", "room")))
        index.addDocument(Document.of(StringField("id", "d3"), TextField("body", "roma"))) // transposition from roam
        index.addDocument(Document.of(StringField("id", "d4"), TextField("body", "reap"))) // ed=2 (o->e, m->p)
        index.addDocument(Document.of(StringField("id", "d5"), TextField("body", "at"))) // short term: ed=1 >= minLen? vs "ax"

        // maxEdits = 0 -> exact only
        val exact = index.search(FuzzyQuery("body", "roam", maxEdits = 0))
        assertEquals(listOf(0), exact.scoreDocs.map { it.docId })

        // maxEdits = 1, transpositions = true matches roam, foam, room, roma
        val ed1Trans = index.search(FuzzyQuery("body", "roam", maxEdits = 1, transpositions = true))
        assertEquals(setOf(0, 1, 2, 3), ed1Trans.scoreDocs.map { it.docId }.toSet())
        assertEquals(0, ed1Trans.scoreDocs.first().docId) // exact match ranks highest

        // transpositions = false requires 2 edits for roam -> roma
        val ed1NoTrans = index.search(FuzzyQuery("body", "roam", maxEdits = 1, transpositions = false))
        assertEquals(setOf(0, 1, 2), ed1NoTrans.scoreDocs.map { it.docId }.toSet())

        // prefixLength = 1 keeps 'r...' terms only ('foam' excluded)
        val pref1 = index.search(FuzzyQuery("body", "roam", maxEdits = 2, prefixLength = 1))
        assertEquals(setOf(0, 2, 3, 4), pref1.scoreDocs.map { it.docId }.toSet())

        // maxExpansions = 1 selects only top boosted term ("roam")
        val cap1 = index.search(FuzzyQuery("body", "roam", maxEdits = 2, maxExpansions = 1))
        assertEquals(listOf(0), cap1.scoreDocs.map { it.docId })

        // Short-term similarity threshold: ed == 1 against length-1 or length-2? For "ax" vs "at", minLen=2 -> ed=1 < 2 -> match!
        // For "a" vs "b", minLen=1 -> ed=1 >= minLen -> does NOT match.
        val shortIndex = InMemoryIndex()
        shortIndex.addDocument(Document.of(StringField("id", "one"), TextField("w", "a")))
        shortIndex.addDocument(Document.of(StringField("id", "two"), TextField("w", "ax")))
        assertTrue(shortIndex.search(FuzzyQuery("w", "b", maxEdits = 1)).totalHits == 0)
        assertEquals(listOf(1), shortIndex.search(FuzzyQuery("w", "at", maxEdits = 1)).scoreDocs.map { it.docId })

        // Unicode code points (supplementary surrogate pair counts as 1 code point)
        val q = FuzzyQuery("w", "café", maxEdits = 1)
        assertTrue(q.matches("cafe"))
        assertFalse(q.matches("cafff"))
        assertEquals(2, FuzzyQuery.floatToEdits(0.5f, 4))
        assertEquals(1, FuzzyQuery.floatToEdits(0.75f, 4))
        assertEquals(0, FuzzyQuery.floatToEdits(0.0f, 4))
        assertEquals(2, FuzzyQuery.floatToEdits(5.0f, 4))
    }

    @Test
    fun disjunctionMaxQueryRespectsTieBreakerMultiplier() {
        val index = InMemoryIndex()
        index.addDocument(Document.of(TextField("title", "alpha"), TextField("body", "alpha beta")))
        index.addDocument(Document.of(TextField("title", "alpha"), TextField("body", "unrelated")))

        val dis0 = index.search(
            DisjunctionMaxQuery(
                disjuncts = listOf(TermQuery("title", "alpha"), TermQuery("body", "alpha")),
                tieBreakerMultiplier = 0.0f,
            ),
        )
        // With tieBreaker = 0, both docs take max(title, body). Verify score difference when tieBreaker > 0:
        val disHalf = index.search(
            DisjunctionMaxQuery(
                disjuncts = listOf(TermQuery("title", "alpha"), TermQuery("body", "alpha")),
                tieBreakerMultiplier = 0.5f,
            ),
        )
        val d0Score0 = dis0.scoreDocs.first { it.docId == 0 }.score
        val d0ScoreHalf = disHalf.scoreDocs.first { it.docId == 0 }.score
        val d1ScoreHalf = disHalf.scoreDocs.first { it.docId == 1 }.score
        assertTrue(d0ScoreHalf > d0Score0)
        assertTrue(d0ScoreHalf > d1ScoreHalf)
    }

    @Test
    fun pointRangeQueriesHandleIntLongDoubleAndEdgeValues() {
        val index = InMemoryIndex()
        index.addDocument(
            Document.of(
                IntPointField("port", 80),
                LongPointField("ts", 100L),
                LongPointField("ts", 500L),
                DoublePointField("temp", -0.0),
            ),
        )
        index.addDocument(
            Document.of(
                IntPointField("port", 443),
                LongPointField("ts", 250L),
                DoublePointField("temp", +0.0),
            ),
        )
        index.addDocument(
            Document.of(
                IntPointField("port", 8080),
                LongPointField("ts", 900L),
                DoublePointField("temp", 12.5),
            ),
        )
        index.addDocument(
            Document.of(
                DoublePointField("temp", Double.NaN),
            ),
        )

        assertEquals(listOf(0, 1), index.search(LongRangeQuery.intRange("port", 80, 443)).scoreDocs.map { it.docId })
        assertEquals(listOf(2), index.search(LongRangeQuery.newExactIntQuery("port", 8080)).scoreDocs.map { it.docId })
        assertEquals(listOf(0, 1), index.search(LongRangeQuery("ts", 200L, 600L)).scoreDocs.map { it.docId })
        assertEquals(0, index.search(LongRangeQuery("ts", 500L, 100L)).totalHits)

        // -0.0 < +0.0 total order
        assertEquals(listOf(0), index.search(DoubleRangeQuery("temp", -0.0, -0.0)).scoreDocs.map { it.docId })
        assertEquals(listOf(1), index.search(DoubleRangeQuery("temp", +0.0, +0.0)).scoreDocs.map { it.docId })
        assertEquals(listOf(0, 1), index.search(DoubleRangeQuery("temp", -0.0, +0.0)).scoreDocs.map { it.docId })
        assertEquals(0, index.search(DoubleRangeQuery("temp", Double.NaN, 10.0)).totalHits)

        val readerSearcher = IndexSearcher(index.asReader())
        assertEquals(listOf(0, 1), readerSearcher.search(LongRangeQuery("ts", 200L, 600L)).scoreDocs.map { it.docId })
        assertEquals(listOf(0), readerSearcher.search(DoubleRangeQuery("temp", -0.0, -0.0)).scoreDocs.map { it.docId })
    }

    @Test
    fun sortingCoversNumericDoubleStringMissingAndMultiLeaf() {
        val partA = InMemoryIndex()
        partA.addDocument(
            Document.of(
                StringField("id", "a0"),
                NumericDocValuesField("rank", 20L),
                DoubleDocValuesField("scoreVal", 1.5),
                SortedDocValuesField("tag", "beta"),
            ),
        )
        partA.addDocument(
            Document.of(
                StringField("id", "a1"),
                NumericDocValuesField("rank", 10L),
                DoubleDocValuesField("scoreVal", -0.0),
            ),
        )

        val partB = InMemoryIndex()
        partB.addDocument(
            Document.of(
                StringField("id", "b0"),
                NumericDocValuesField("rank", 20L),
                DoubleDocValuesField("scoreVal", +0.0),
                SortedDocValuesField("tag", "alpha"),
            ),
        )
        partB.addDocument(
            Document.of(
                StringField("id", "b1"),
                DoubleDocValuesField("scoreVal", 3.5),
                SortedDocValuesField("tag", "gamma"),
            ),
        )

        // Direct InMemoryIndex sort: rank asc (missing = 15), tie by docId asc -> a1(10), a0(20)
        assertEquals(
            listOf(1, 0),
            partA.search(MatchAllDocsQuery, 10, Sort.of(SortField.Numeric("rank", missingValue = 15L))).scoreDocs.map { it.docId },
        )

        // MultiReader IndexSearcher sort across partA (docBase 0) and partB (docBase 2):
        // docIds: a0=0, a1=1, b0=2, b1=3
        MultiReader(listOf(partA.asReader(), partB.asReader())).use { multi ->
            val searcher = IndexSearcher(multi)

            val indexOrder = searcher.search(MatchAllDocsQuery, 10, Sort.INDEXORDER)
            assertEquals(listOf(0, 1, 2, 3), indexOrder.scoreDocs.map { it.docId })

            // Double sort asc: a1(-0.0), b0(+0.0), a0(1.5), b1(3.5)
            val byDouble = searcher.search(MatchAllDocsQuery, 10, Sort.of(SortField.DoubleField("scoreVal")))
            assertEquals(listOf(1, 2, 0, 3), byDouble.scoreDocs.map { it.docId })

            // Compound numeric desc (missing = 0), tie-breaker StringField asc (missingLast = true)
            // rank values: a0=20/beta, b0=20/alpha, a1=10/missing, b1=0/gamma
            // Expected: b0(20, alpha), a0(20, beta), a1(10), b1(0)
            val compound = searcher.search(
                MatchAllDocsQuery,
                10,
                Sort.of(
                    SortField.Numeric("rank", reverse = true, missingValue = 0L),
                    SortField.StringField("tag", missingLast = true),
                ),
            )
            assertEquals(listOf(2, 0, 1, 3), compound.scoreDocs.map { it.docId })

            // StringField missing first (default): a1(missing), b0(alpha), a0(beta), b1(gamma)
            val strMissingFirst = searcher.search(MatchAllDocsQuery, 10, Sort.of(SortField.StringField("tag")))
            assertEquals(listOf(1, 2, 0, 3), strMissingFirst.scoreDocs.map { it.docId })
        }
    }
}
