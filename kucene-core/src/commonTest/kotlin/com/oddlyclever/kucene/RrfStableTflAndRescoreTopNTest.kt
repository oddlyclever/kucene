package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RrfStableTflAndRescoreTopNTest {

    @Test
    fun topDocsRrfFusesRanksBreaksTiesAndValidatesInputs() {
        val list1 = TopDocs(
            totalHits = 3,
            scoreDocs = listOf(
                ScoreDoc(docId = 1, score = 10.0f),
                ScoreDoc(docId = 2, score = 8.0f),
                ScoreDoc(docId = 3, score = 5.0f),
            ),
        )
        val list2 = TopDocs(
            totalHits = 4,
            scoreDocs = listOf(
                ScoreDoc(docId = 2, score = 9.0f),
                ScoreDoc(docId = 4, score = 7.0f),
                ScoreDoc(docId = 1, score = 6.0f),
            ),
        )
        val fused = TopDocs.rrf(topN = 3, k = 60, hits = listOf(list1, list2))
        assertEquals(4, fused.totalHits)
        assertEquals(TotalHitsRelation.GreaterThanOrEqualTo, fused.totalHitsRelation)
        assertEquals(3, fused.scoreDocs.size)
        // doc 2: 1/62 + 1/61, doc 1: 1/61 + 1/63, doc 4: 1/62 > doc 3: 1/63
        assertEquals(listOf(2, 1, 4), fused.scoreDocs.map { it.docId })
        val expectedDoc2 = (1.0 / 62.0 + 1.0 / 61.0).toFloat().toDouble()
        assertTrue(abs(expectedDoc2 - fused.scoreDocs[0].score) < 1e-7)

        // Tie-break: equal fused score breaks by docId ascending, then shardIndex ascending
        val shardA = TopDocs(1, listOf(ScoreDoc(5, 1.0f, shardIndex = 1), ScoreDoc(3, 0.5f, shardIndex = 0)))
        val shardB = TopDocs(1, listOf(ScoreDoc(5, 1.0f, shardIndex = 0)))
        val shardedFused = TopDocs.rrf(10, 10, listOf(shardA, shardB))
        assertEquals(listOf(5 to 0, 5 to 1, 3 to 0), shardedFused.scoreDocs.map { it.docId to it.shardIndex })

        assertFailsWith<IllegalArgumentException> { TopDocs.rrf(0, 60, listOf(list1)) }
        assertFailsWith<IllegalArgumentException> { TopDocs.rrf(1, 0, listOf(list1)) }
        assertFailsWith<IllegalArgumentException> {
            TopDocs.rrf(
                topN = 5,
                k = 60,
                hits = listOf(
                    TopDocs(1, listOf(ScoreDoc(0, 1.0f, shardIndex = 0))),
                    TopDocs(1, listOf(ScoreDoc(1, 1.0f, shardIndex = -1))),
                ),
            )
        }
    }

    @Test
    fun stableTflSimilarityScoresByTermAndDocLength() {
        val defaultSim = StableTflSimilarity()
        assertEquals(StableTflSimilarity.DEFAULT_K1, defaultSim.k1)
        assertEquals(StableTflSimilarity.DEFAULT_C, defaultSim.c)
        assertEquals(defaultSim, StableTflSimilarity(1.2f, 0.917f))
        assertEquals("StableTflSimilarity(k1=1.2, c=0.917)", defaultSim.toString())

        assertFailsWith<IllegalArgumentException> { StableTflSimilarity(k1 = -0.1f, c = 0.9f) }
        assertFailsWith<IllegalArgumentException> { StableTflSimilarity(k1 = 1.2f, c = -1f) }
        assertFailsWith<IllegalArgumentException> { StableTflSimilarity(k1 = Float.NaN, c = 0.9f) }

        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("body", "short longwordterm"))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("body", "short a b c d e f"))))
        }
        val searcher = IndexSearcher(index.asReader(), similarity = defaultSim)
        val shortTerm = searcher.search(TermQuery("body", "short"), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        val longTerm = searcher.search(TermQuery("body", "longwordterm"), 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        // Shorter doc scores higher for the same term; longer term has higher rarity than shorter term
        assertTrue(shortTerm.getValue(0) > shortTerm.getValue(1))
        assertTrue(longTerm.getValue(0) > shortTerm.getValue(0))

        // Surrogate-pair emoji counts as 1 code point just like a 1-char BMP token
        val col = CollectionStatistics("body", 10L, 10L, 50L, 50L)
        val bmpScore = defaultSim.scorer(1f, col, listOf(TermStatistics("a", 1L, 1L))).score(2f, 4L)
        val astralScore = defaultSim.scorer(1f, col, listOf(TermStatistics("\uD83D\uDE00", 1L, 1L))).score(2f, 4L)
        assertEquals(bmpScore, astralScore)
    }

    @Test
    fun doubleValuesSourceRescorerAndRescoreTopNQueryWork() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("body", "alpha alpha"), NumericDocValuesField("weight", 5L))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("body", "alpha"), NumericDocValuesField("weight", 50L))))
            addDocument(Document(listOf(StringField("id", "2", stored = true), TextField("body", "alpha beta"), NumericDocValuesField("weight", 25L))))
            addDocument(Document(listOf(StringField("id", "3", stored = true), TextField("body", "alpha"))))
        }
        val reader = index.asReader()
        val searcher = IndexSearcher(reader)
        val innerQuery = TermQuery("body", "alpha")
        val firstPass = searcher.search(innerQuery, 10)
        val withShards = TopDocs(
            totalHits = firstPass.totalHits,
            scoreDocs = firstPass.scoreDocs.map { ScoreDoc(it.docId, it.score, shardIndex = 2) },
            totalHitsRelation = firstPass.totalHitsRelation,
        )

        val weightSource = DoubleValuesSource.fromLongField("weight")
        val rescorer = object : DoubleValuesSourceRescorer(weightSource) {
            override fun combine(firstPassScore: Float, valuePresent: Boolean, sourceValue: Double): Float =
                if (valuePresent) (firstPassScore + sourceValue).toFloat() else firstPassScore * 0.5f
        }
        val rescored = rescorer.rescore(searcher, withShards, 3)
        assertEquals(listOf(1, 2, 0), rescored.scoreDocs.map { it.docId })
        assertTrue(rescored.scoreDocs.all { it.shardIndex == 2 })
        // firstPass should not be mutated
        assertTrue(withShards.scoreDocs.none { it.score > 20.0 })

        val presentExpl = rescorer.explain(searcher, searcher.explain(innerQuery, 1), 1)
        assertTrue(presentExpl.isMatch)
        assertTrue(presentExpl.value > 50.0)
        val missingExpl = rescorer.explain(searcher, searcher.explain(innerQuery, 3), 3)
        assertTrue(missingExpl.isMatch)
        assertTrue(missingExpl.details.any { !it.isMatch })

        // RescoreTopNQuery via IndexSearcher and InMemoryIndex
        val topNQuery = RescoreTopNQuery(innerQuery, weightSource, n = 2)
        val topNHits = searcher.search(topNQuery, 10)
        assertEquals(2, topNHits.totalHits)
        assertEquals(listOf(1, 2), topNHits.scoreDocs.map { it.docId })
        assertEquals(listOf(50.0, 25.0), topNHits.scoreDocs.map { it.score.toDouble() })
        assertEquals(topNHits.scoreDocs, index.search(topNQuery, 10).scoreDocs)

        assertTrue(searcher.explain(topNQuery, 1).isMatch)
        assertFalse(searcher.explain(topNQuery, 3).isMatch)

        // Score composition inside RescoreTopNQuery
        val scorePlusWeight = RescoreTopNQuery(
            innerQuery,
            DoubleValuesSource.sum(DoubleValuesSource.Scores, weightSource),
            n = 4,
        )
        val composedHits = searcher.search(scorePlusWeight, 10).scoreDocs.associate { it.docId to it.score.toDouble() }
        // doc 3 has no 'weight' -> sum requires both inputs so present only when weight is wrapped with def
        assertFalse(3 in composedHits && composedHits.getValue(3) != 0.0)
        assertTrue(composedHits.getValue(1) > 50.0)

        assertFailsWith<IllegalArgumentException> { RescoreTopNQuery(innerQuery, weightSource, n = 0) }
    }

    @Test
    fun nGramPhraseQueryRewritesAndMatchesAcrossIndexAndHighlighter() {
        val raw = PhraseQuery("body", listOf("ab", "bc", "cd", "de", "ef"))
        val bigrams = NGramPhraseQuery(2, raw)
        val rewritten = bigrams.rewrite()
        assertEquals(listOf("ab", "cd", "ef"), rewritten.terms)
        assertEquals(listOf(0, 2, 4), rewritten.positions)

        // Non-optimizable cases preserve the original PhraseQuery
        assertEquals(raw, NGramPhraseQuery(1, raw).rewrite())
        val shortPhrase = PhraseQuery("body", listOf("ab", "bc"))
        assertEquals(shortPhrase, NGramPhraseQuery(2, shortPhrase).rewrite())
        val sloppy = PhraseQuery("body", listOf("ab", "bc", "cd"), slop = 1)
        assertEquals(sloppy, NGramPhraseQuery(2, sloppy).rewrite())
        val gapped = PhraseQuery("body", listOf("ab", "bc", "cd"), positions = listOf(0, 2, 3))
        assertEquals(gapped, NGramPhraseQuery(2, gapped).rewrite())

        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("body", "ab bc cd de ef"))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("body", "ab xx cd yy zz"))))
        }
        val searcher = IndexSearcher(index.asReader())
        val hits = searcher.search(bigrams, 10)
        assertEquals(listOf(0), hits.scoreDocs.map { it.docId })
        assertEquals(listOf(0), index.search(bigrams, 10).scoreDocs.map { it.docId })
        assertTrue(searcher.explain(bigrams, 0).isMatch)
        assertFalse(searcher.explain(bigrams, 1).isMatch)
    }
}
