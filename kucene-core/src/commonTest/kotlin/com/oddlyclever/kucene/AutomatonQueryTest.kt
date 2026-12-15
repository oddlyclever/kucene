package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.RegExp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AutomatonQueryTest {

    private fun sampleIndex(): InMemoryIndex = InMemoryIndex().apply {
        addDocument(Document.of(StringField("id", "d0"), TextField("body", "color colour col timeout", stored = true)))
        addDocument(Document.of(StringField("id", "d1"), TextField("body", "socket timeout retry auth123", stored = true)))
        addDocument(Document.of(StringField("id", "d2"), TextField("body", "authentication httpxv2 cache", stored = true)))
        addDocument(Document.of(StringField("id", "d3"), TextField("body", "fast retry httpxv1 lookup", stored = true)))
    }

    @Test
    fun testCompiledTypesMatchingEqualityAndFactories() {
        val noneQ = AutomatonQuery("body", Automata.makeEmpty())
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.NONE, noneQ.compiled.type)
        assertFalse(noneQ.matches("anything"))

        val allQ = AutomatonQuery("body", Automata.makeAnyString())
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.ALL, allQ.compiled.type)
        assertTrue(allQ.matches("anything"))

        val singleQ = AutomatonQuery("body", Automata.makeString("timeout"))
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.SINGLE, singleQ.compiled.type)
        assertTrue(singleQ.matches("timeout"))
        assertFalse(singleQ.matches("time"))

        val normalQ = AutomatonQuery.fromRegExp("body", "colou?r")
        assertEquals(CompiledAutomaton.AUTOMATON_TYPE.NORMAL, normalQ.compiled.type)
        assertTrue(normalQ.matches("color"))
        assertTrue(normalQ.matches("colour"))
        assertFalse(normalQ.matches("col"))

        val fuzzyAutoQ = AutomatonQuery.fromLevenshtein("body", "timout", maxEdits = 1, prefixLength = 2)
        assertTrue(fuzzyAutoQ.matches("timeout"))
        assertFalse(fuzzyAutoQ.matches("lookup"))

        val binaryUnion = Automata.makeBinaryStringUnion(
            listOf("auth123".encodeToByteArray(), "cache".encodeToByteArray()).sortedBy {
                it.decodeToString()
            },
        )
        val binaryQ = AutomatonQuery("body", binaryUnion, isAutomatonBinary = true)
        assertTrue(binaryQ.matches("auth123"))
        assertTrue(binaryQ.matches("cache"))
        assertFalse(binaryQ.matches("timeout"))

        val sameSingleQ = AutomatonQuery("body", Automata.makeString("timeout"))
        assertEquals(singleQ, sameSingleQ)
        assertEquals(singleQ.hashCode(), sameSingleQ.hashCode())
        assertNotEquals(singleQ, normalQ)
        assertTrue("body:AutomatonQuery" in singleQ.toString())
    }

    @Test
    fun testSearchExplainMatchesVisitorCacheSpansAndRewrites() {
        val index = sampleIndex()
        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            searcher.queryCache = LRUQueryCache(maxSize = 16, maxRamBytesUsed = 1024L * 1024L)
            searcher.queryCachingPolicy = UsageTrackingQueryCachingPolicy()

            val emptyQ = AutomatonQuery("body", Automata.makeEmpty())
            assertTrue(index.search(emptyQ, 10).scoreDocs.isEmpty())
            assertTrue(searcher.search(emptyQ, 10).scoreDocs.isEmpty())

            val allQ = AutomatonQuery("body", Automata.makeAnyString())
            assertEquals(4, index.search(allQ, 10).totalHits)
            assertEquals(4, searcher.search(allQ, 10).totalHits)

            val singleQ = AutomatonQuery("body", Automata.makeString("httpxv2"))
            val singleMem = index.search(singleQ, 10)
            val singleReader = searcher.search(singleQ, 10)
            assertEquals(1, singleMem.totalHits)
            assertEquals(1, singleReader.totalHits)
            assertEquals(1.0, singleReader.scoreDocs[0].score.toDouble())
            val exp = searcher.explain(singleQ, singleReader.scoreDocs[0].docId)
            assertTrue(exp.isMatch)

            // RegExp-backed AutomatonQuery + scoring rewrite + SpanMultiTermQueryWrapper + PhraseWildcardQuery
            val regAuto = AutomatonQuery("body", RegExp("httpxv[0-9]").toAutomaton())
            val regHits = searcher.search(regAuto, 10)
            assertEquals(setOf("d2", "d3"), regHits.scoreDocs.map { searcher.storedDocument(it.docId).get("id") }.toSet())

            // Cache warm-up through UsageTrackingQueryCachingPolicy
            searcher.search(regAuto, 10)

            val scored = MultiTermScoringQuery(regAuto, MultiTermRewrite.ScoringBoolean)
            val scoredHits = searcher.search(scored, 10)
            assertEquals(2, scoredHits.totalHits)
            assertTrue(scoredHits.scoreDocs.all { it.score > 0.0 })

            val spanNear = SpanNearQuery(
                clauses = listOf(
                    SpanTermQuery("body", "fast"),
                    SpanMultiTermQueryWrapper(AutomatonQuery("body", RegExp("retr.").toAutomaton())),
                ),
                slop = 0,
                inOrder = true,
            )
            val spanHits = searcher.search(spanNear, 10)
            assertEquals(setOf("d3"), spanHits.scoreDocs.map { searcher.storedDocument(it.docId).get("id") }.toSet())

            val pwq = PhraseWildcardQuery(
                field = "body",
                terms = listOf(
                    PhraseWildcardTerm.Single("socket"),
                    PhraseWildcardTerm.Multi(AutomatonQuery.fromRegExp("body", "time.*")),
                ),
                slop = 0,
                maxMultiTermExpansions = 10,
            )
            val pwqHits = searcher.search(pwq, 10)
            assertEquals(setOf("d1"), pwqHits.scoreDocs.map { searcher.storedDocument(it.docId).get("id") }.toSet())

            // Matches API
            val matches = searcher.matches(regAuto, docId = 2)
            assertNotNull(matches)
            assertTrue(matches.getMatches("body")?.isNotEmpty() == true)

            // QueryVisitor collects SINGLE as term and NORMAL/ALL as visitLeaf
            val collectedTerms = HashSet<QueryTerm>()
            val visitedLeaves = ArrayList<Query>()
            val visitor = object : QueryVisitor() {
                override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                    collectedTerms.addAll(terms)
                }

                override fun visitLeaf(query: Query) {
                    visitedLeaves.add(query)
                }
            }
            singleQ.visit(visitor)
            regAuto.visit(visitor)
            allQ.visit(visitor)
            emptyQ.visit(visitor)
            assertEquals(setOf(QueryTerm("body", "httpxv2")), collectedTerms)
            assertEquals(listOf<Query>(regAuto, allQ), visitedLeaves)
        }
    }
}
