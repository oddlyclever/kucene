package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class QueryBuilderTest {

    @Test
    fun testGraphTokenStreamFiniteStrings() {
        // Malformed start positionIncrement < 1
        assertFailsWith<IllegalStateException> {
            GraphTokenStreamFiniteStrings(
                listOf(GraphToken(Token("bad", 0, 0, 3), positionIncrement = 0)),
            )
        }

        // Graph: "welcome to ny city" with "ny" (posLen=2) OR "new"(1) "york"(1)
        val stream = listOf(
            GraphToken(Token("welcome", 0, 0, 7), positionIncrement = 1, positionLength = 1),
            GraphToken(Token("ny", 1, 8, 10), positionIncrement = 1, positionLength = 2),
            GraphToken(Token("new", 1, 8, 10), positionIncrement = 0, positionLength = 1),
            GraphToken(Token("york", 2, 8, 10), positionIncrement = 1, positionLength = 1),
            GraphToken(Token("city", 3, 11, 15), positionIncrement = 1, positionLength = 1),
        )
        val graph = GraphTokenStreamFiniteStrings(stream)
        val ap = graph.articulationPoints()
        assertTrue(ap.isNotEmpty())
        assertTrue(graph.hasSidePath(1))
        assertFalse(graph.hasSidePath(0))

        val allPaths = graph.getFiniteStrings().asSequence().map { list -> list.map { it.term } }.toSet()
        assertEquals(
            setOf(
                listOf("welcome", "ny", "city"),
                listOf("welcome", "new", "york", "city"),
            ),
            allPaths,
        )
        assertEquals(listOf("welcome"), graph.getTerms("body", 0).map { it.text })
    }

    @Test
    fun testQueryBuilderBooleanPhraseMinShouldMatchAndGraphQueries() {
        val qb = QueryBuilder(StandardAnalyzer)

        assertNull(qb.createBooleanQuery("body", "   "))
        assertIs<TermQuery>(qb.createBooleanQuery("body", "single"))

        val shouldQ = assertIs<BooleanQuery>(qb.createBooleanQuery("body", "alpha beta gamma"))
        assertEquals(3, shouldQ.clauses.size)
        assertTrue(shouldQ.clauses.all { it.occur == Occur.Should })

        val mustQ = assertIs<BooleanQuery>(qb.createBooleanQuery("body", "alpha beta", Occur.Must))
        assertTrue(mustQ.clauses.all { it.occur == Occur.Must })

        val msmQ = assertIs<BooleanQuery>(qb.createMinShouldMatchQuery("body", "a b c d", 0.5f))
        assertEquals(2, msmQ.minimumNumberShouldMatch)
        val msmAll = assertIs<BooleanQuery>(qb.createMinShouldMatchQuery("body", "a b", 1.0f))
        assertTrue(msmAll.clauses.all { it.occur == Occur.Must })
        assertFailsWith<IllegalArgumentException> { qb.createMinShouldMatchQuery("body", "a b", -0.1f) }
        assertFailsWith<IllegalArgumentException> { qb.createMinShouldMatchQuery("body", "a b", 1.1f) }

        // Stop-word gap phrase (posInc = 2 on second token)
        val stopHole = listOf(
            GraphToken(Token("quick", 0, 0, 5), positionIncrement = 1),
            GraphToken(Token("fox", 2, 10, 13), positionIncrement = 2),
        )
        val pqWithInc = assertIs<PhraseQuery>(qb.createFieldQuery(stopHole, Occur.Must, "body", quoted = true, phraseSlop = 0))
        assertContentEquals(listOf(0, 2).toIntArray(), pqWithInc.positions.toIntArray())

        qb.enablePositionIncrements = false
        val pqNoInc = assertIs<PhraseQuery>(qb.createFieldQuery(stopHole, Occur.Must, "body", quoted = true, phraseSlop = 0))
        assertContentEquals(listOf(0, 1).toIntArray(), pqNoInc.positions.toIntArray())
        qb.enablePositionIncrements = true

        // Stacked single-position synonyms -> SynonymQuery (boolean) & MultiPhraseQuery (phrase)
        val singleSyn = listOf(
            Token("fast", 0, 0, 4),
            Token("quick", 0, 0, 4),
        )
        assertIs<SynonymQuery>(qb.createFieldQuery(singleSyn, Occur.Should, "body", quoted = false, phraseSlop = 0))

        val multiSyn = listOf(
            Token("fast", 0, 0, 4),
            Token("quick", 0, 0, 4),
            Token("fox", 1, 5, 8),
        )
        val mpq = assertIs<MultiPhraseQuery>(qb.createFieldQuery(multiSyn, Occur.Must, "body", quoted = true, phraseSlop = 1))
        assertEquals(listOf(listOf("fast", "quick"), listOf("fox")), mpq.termArrays)
        assertEquals(1, mpq.slop)

        // Graph boolean & phrase queries over IndexSearcher
        val graphTokens = listOf(
            GraphToken(Token("ny", 0, 0, 2), positionIncrement = 1, positionLength = 2),
            GraphToken(Token("new", 0, 0, 2), positionIncrement = 0, positionLength = 1),
            GraphToken(Token("york", 1, 0, 2), positionIncrement = 1, positionLength = 1),
            GraphToken(Token("pizza", 2, 3, 8), positionIncrement = 1, positionLength = 1),
        )
        val graphBool = assertIs<BooleanQuery>(
            qb.createFieldQuery(graphTokens, Occur.Should, "body", quoted = false, phraseSlop = 0),
        )
        qb.autoGenerateMultiTermSynonymsPhraseQuery = true
        val graphBoolPhraseSide = assertIs<BooleanQuery>(
            qb.createFieldQuery(graphTokens, Occur.Should, "body", quoted = false, phraseSlop = 0),
        )
        val graphPhrase = assertIs<BooleanQuery>(
            qb.createFieldQuery(graphTokens, Occur.Must, "body", quoted = true, phraseSlop = 0),
        )

        val index = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "d0"), TextField("body", "best new york pizza")))
            addDocument(Document.of(StringField("id", "d1"), TextField("body", "classic ny pizza")))
            addDocument(Document.of(StringField("id", "d2"), TextField("body", "york new pizza")))
        }
        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            assertEquals(3, searcher.search(graphBool, 10).totalHits)
            assertEquals(3, searcher.search(graphBoolPhraseSide, 10).totalHits)
            // Quoted graph phrase requires ordered adjacent "new york pizza" or "ny pizza"
            assertEquals(setOf(0, 1), searcher.search(graphPhrase, 10).scoreDocs.map { it.docId }.toSet())
        }
    }
}
