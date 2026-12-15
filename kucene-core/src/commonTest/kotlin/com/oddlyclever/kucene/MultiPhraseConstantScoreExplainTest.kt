package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.MultiReader
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MultiPhraseConstantScoreExplainTest {
    private fun buildCorpus(): Triple<InMemoryIndex, List<Document>, IndexSearcher> {
        val docs = listOf(
            Document.of(
                StringField("id", "d0"),
                TextField("body", "quick brown fox jumps over lazy dog", stored = true),
                IntPointField("port", 80),
                DoublePointField("temp", 12.5),
            ),
            Document.of(
                StringField("id", "d1"),
                TextField("body", "fast red fox leaps past brown hound", stored = true),
                IntPointField("port", 443),
                DoublePointField("temp", 25.0),
            ),
            Document.of(
                StringField("id", "d2"),
                TextField("body", "quick gray hound sleeps and quick black fox waits", stored = true),
                IntPointField("port", 8080),
                DoublePointField("temp", 37.5),
            ),
            Document.of(
                StringField("id", "d3"),
                TextField("body", "alpha beta alpha gamma delta", stored = true),
                IntPointField("port", 9000),
                DoublePointField("temp", 50.0),
            ),
        )
        val full = InMemoryIndex().apply { docs.forEach { addDocument(it) } }
        val seg0 = InMemoryIndex().apply { docs.subList(0, 2).forEach { addDocument(it) } }
        val seg1 = InMemoryIndex().apply { docs.subList(2, docs.size).forEach { addDocument(it) } }
        val searcher = IndexSearcher(MultiReader(listOf(seg0.asReader(), seg1.asReader())))
        return Triple(full, docs, searcher)
    }

    @Test
    fun multiPhraseQueryMatchesExactSloppyGapAndSingleSlotOnEveryTarget() {
        val (full, docs, searcher) = buildCorpus()

        // Validation guards
        assertFailsWith<IllegalArgumentException> {
            MultiPhraseQuery("body", listOf(listOf("quick"), listOf("fox")), slop = -1)
        }
        assertFailsWith<IllegalArgumentException> {
            MultiPhraseQuery("body", listOf(listOf("quick"), listOf("fox")), positions = listOf(0))
        }
        assertFailsWith<IllegalArgumentException> {
            MultiPhraseQuery("body", listOf(listOf("quick"), listOf("fox")), positions = listOf(2, 1))
        }

        // Empty / empty-slot -> 0 hits
        assertEquals(0, searcher.search(MultiPhraseQuery("body", emptyList()), 10).totalHits)
        assertEquals(0, searcher.search(MultiPhraseQuery("body", listOf(listOf("quick"), emptyList())), 10).totalHits)

        // Exact 3-slot multi-phrase: "(quick|fast) (brown|red) fox" -> d0, d1
        val exact = MultiPhraseQuery(
            field = "body",
            termArrays = listOf(listOf("quick", "fast"), listOf("brown", "red"), listOf("fox")),
        )
        val exactHits = searcher.search(exact, 10)
        assertEquals(setOf(0, 1), exactHits.scoreDocs.map { it.docId }.toSet())
        assertEquals(
            exactHits.scoreDocs.map { it.docId to it.score },
            full.search(exact, 10).scoreDocs.map { it.docId to it.score },
        )

        // Explicit position gap [0, 2]: "(quick|fast) ? fox" -> matches d0 ("quick brown fox"), d1 ("fast red fox"), d2 ("quick black fox")
        val gap = MultiPhraseQuery(
            field = "body",
            termArrays = listOf(listOf("quick", "fast"), listOf("fox")),
            positions = listOf(0, 2),
        )
        assertEquals(setOf(0, 1, 2), searcher.search(gap, 10).scoreDocs.map { it.docId }.toSet())

        // Sloppy multi-phrase with 1 intervening word: "(quick|fast) (fox|hound)" slop=1 -> d0, d1, d2
        val sloppyGap = MultiPhraseQuery(
            field = "body",
            termArrays = listOf(listOf("quick", "fast"), listOf("fox", "hound")),
            slop = 1,
        )
        assertEquals(setOf(0, 1, 2), searcher.search(sloppyGap, 10).scoreDocs.map { it.docId }.toSet())

        // Reversed adjacent "(fox|hound) (brown|gray)" requires slop=2 (slop=1 does not match)
        val sloppyReversedBase = listOf(listOf("fox", "hound"), listOf("brown", "gray"))
        assertEquals(0, searcher.search(MultiPhraseQuery("body", sloppyReversedBase, slop = 1), 10).totalHits)
        val sloppy = MultiPhraseQuery("body", sloppyReversedBase, slop = 2)
        val sloppyHits = searcher.search(sloppy, 10)
        assertEquals(setOf(0, 1, 2), sloppyHits.scoreDocs.map { it.docId }.toSet())
        assertEquals(
            sloppyHits.scoreDocs.map { it.docId },
            full.search(sloppy, 10).scoreDocs.map { it.docId },
        )

        // Single-slot multi-phrase -> disjunction of Should terms "(jumps|leaps)"
        val singleSlot = MultiPhraseQuery("body", listOf(listOf("jumps", "leaps")))
        val expectedDisj = BooleanQuery.of(
            BooleanClause(TermQuery("body", "jumps"), Occur.Should),
            BooleanClause(TermQuery("body", "leaps"), Occur.Should),
        )
        assertEquals(
            searcher.search(expectedDisj, 10).scoreDocs,
            searcher.search(singleSlot, 10).scoreDocs,
        )

        // Repeated identical slot "(alpha|beta) * (alpha|beta)" with slop=1 on d3 ("alpha beta alpha")
        val repeated = MultiPhraseQuery(
            field = "body",
            termArrays = listOf(listOf("alpha", "beta"), listOf("alpha", "beta")),
            slop = 1,
        )
        assertEquals(listOf(3), searcher.search(repeated, 10).scoreDocs.map { it.docId })
        assertTrue(docs.isNotEmpty())
    }

    @Test
    fun constantScoreQueryStripsInnerScoresAndPreservesMatchSet() {
        val (full, _, searcher) = buildCorpus()

        val inner = BooleanQuery.of(
            BooleanClause(TermQuery("body", "fox"), Occur.Must),
            BooleanClause(TermQuery("body", "quick"), Occur.Should),
        )
        val constQ = ConstantScoreQuery(inner)
        val hits = searcher.search(constQ, 10)
        assertEquals(3, hits.totalHits)
        for (sd in hits.scoreDocs) {
            assertEquals(1.0, sd.score.toDouble())
        }
        assertEquals(hits.scoreDocs, full.search(constQ, 10).scoreDocs)

        val boosted = BoostQuery(constQ, 2.75f)
        val boostedHits = searcher.search(boosted, 10)
        assertEquals(3, boostedHits.totalHits)
        for (sd in boostedHits.scoreDocs) {
            assertEquals(2.75, sd.score.toDouble())
        }
    }

    @Test
    fun explainMatchesSearchScoresAndMatchStatusAcrossAllQueryTypes() {
        val (full, docs, searcher) = buildCorpus()

        val queries: List<Query> = listOf(
            MatchAllDocsQuery,
            TermQuery("body", "fox"),
            PrefixQuery("body", "qui"),
            WildcardQuery("body", "*ea*s"),
            TermRangeQuery("body", "alpha", "delta"),
            RegexpQuery("body", "qu.*"),
            LongRangeQuery.intRange("port", 80, 5000),
            DoubleRangeQuery("temp", 10.0, 30.0),
            PhraseQuery("body", listOf("quick", "brown", "fox")),
            MultiPhraseQuery("body", listOf(listOf("quick", "fast"), listOf("fox")), positions = listOf(0, 2)),
            MultiPhraseQuery("body", listOf(listOf("fox", "hound"), listOf("brown", "gray")), slop = 1),
            MultiPhraseQuery("body", listOf(listOf("jumps", "leaps"))),
            BoostQuery(TermQuery("body", "quick"), 2.5f),
            ConstantScoreQuery(TermQuery("body", "fox")),
            FuzzyQuery("body", "quikc", maxEdits = 2),
            SpanNearQuery(listOf(SpanTermQuery("body", "quick"), SpanTermQuery("body", "fox")), slop = 1, inOrder = true),
            BooleanQuery.of(
                BooleanClause(TermQuery("body", "fox"), Occur.Must),
                BooleanClause(LongRangeQuery.intRange("port", 80, 8080), Occur.Filter),
                BooleanClause(TermQuery("body", "quick"), Occur.Should),
                BooleanClause(TermQuery("body", "missingterm"), Occur.MustNot),
            ),
            BooleanQuery.of(
                BooleanClause(LongRangeQuery.intRange("port", 80, 443), Occur.Filter),
            ),
            DisjunctionMaxQuery(listOf(TermQuery("body", "fox"), TermQuery("body", "hound")), tieBreakerMultiplier = 0.2f),
        )

        for (q in queries) {
            val scoreByDoc = searcher.search(q, docs.size).scoreDocs.associate { it.docId to it.score }
            for (docId in docs.indices) {
                val exSearcher = searcher.explain(q, docId)
                val exInMem = full.explain(q, docId)
                val expectedScore = scoreByDoc[docId]
                if (expectedScore == null) {
                    assertFalse(exSearcher.isMatch, "expected noMatch for $q doc=$docId")
                    assertFalse(exInMem.isMatch, "expected inMem noMatch for $q doc=$docId")
                    assertEquals(0.0, exSearcher.value)
                } else {
                    assertTrue(exSearcher.isMatch, "expected match for $q doc=$docId")
                    assertTrue(exInMem.isMatch, "expected inMem match for $q doc=$docId")
                    assertTrue(
                        abs(expectedScore - exSearcher.value) < 1e-12,
                        "search score=$expectedScore vs explain=${exSearcher.value} for $q doc=$docId",
                    )
                    assertEquals(exSearcher.value, exInMem.value)
                }
                assertTrue(exSearcher.toString().isNotBlank())
            }
        }

        // Out-of-range docId
        assertFalse(searcher.explain(TermQuery("body", "fox"), -1).isMatch)
        assertFalse(searcher.explain(TermQuery("body", "fox"), docs.size).isMatch)

        // Explain sub-tree renders expected BM25 constant & tf details on matching TermQuery
        val termExpl = searcher.explain(TermQuery("body", "fox"), 0)
        assertTrue(termExpl.isMatch)
        assertTrue(termExpl.toString().contains("idf, computed as"))
        assertTrue(termExpl.toString().contains("tf, computed as"))
        assertTrue(termExpl.details.size == 2)
    }
}
