package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Lucene search APIs that the parity scan found missing (issue #2). */
class SearchApiGapsTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document.of(TextField("body", "red fox red")))
        addDocument(Document.of(TextField("body", "blue fox")))
        addDocument(Document.of(StringField("id", "x")))
    }
    private val searcher = IndexSearcher(index.asReader())

    @Test
    fun collectionAndTermStatisticsMatchLuceneDefinitions() {
        val stats = searcher.collectionStatistics("body")!!
        assertEquals(3L, stats.maxDoc)
        assertEquals(2L, stats.docCount)
        assertEquals(5L, stats.sumTotalTermFreq)
        // red (1 doc) + fox (2) + blue (1)
        assertEquals(4L, stats.sumDocFreq)
        assertNull(searcher.collectionStatistics("missing"))

        val red = searcher.termStatistics("body", "red")!!
        assertEquals(1L, red.docFreq)
        assertEquals(2L, red.totalTermFreq)
        assertNull(searcher.termStatistics("body", "green"))
        assertEquals(searcher.reader, searcher.getIndexReader())
        assertEquals(1, searcher.getLeafContexts().size)
    }

    @Test
    fun analyzerPositionGapSeparatesValues() {
        val gapped = object : Analyzer {
            override fun tokenize(fieldName: String, text: String): List<Token> = StandardAnalyzer.tokenize(fieldName, text)

            override fun getPositionIncrementGap(fieldName: String): Int = 100
        }
        val idx = InMemoryIndex(analyzer = gapped).apply {
            addDocument(Document.of(TextField("f", "red fox"), TextField("f", "blue dog")))
        }
        // "fox blue" spans two values: Lucene's 100-position gap keeps it from matching as a phrase.
        assertEquals(0, idx.search(PhraseQuery("f", listOf("fox", "blue")), 10).totalHits)
        val plain = InMemoryIndex().apply { addDocument(Document.of(TextField("f", "red fox"), TextField("f", "blue dog"))) }
        assertEquals(1, plain.search(PhraseQuery("f", listOf("fox", "blue")), 10).totalHits)
        assertEquals("ÉCOLE", Analyzer { _, _ -> emptyList() }.normalize("f", "ÉCOLE"))
        assertEquals("école", StandardAnalyzer.normalize("f", "ÉCOLE"))
        assertEquals(1, StandardAnalyzer.getOffsetGap("f"))
    }

    @Test
    fun sandboxBuilders() {
        assertEquals(
            CombinedFieldQuery(setOf("fox"), mapOf("title" to 2f, "body" to 1f)),
            CombinedFieldQuery.Builder().addField("title", 2f).addField("body").addTerm("fox").build(),
        )
        assertEquals(
            PhraseWildcardQuery("body", listOf(PhraseWildcardTerm.Single("red"), PhraseWildcardTerm.Multi(PrefixQuery("body", "fo"))), 1, 10),
            PhraseWildcardQuery.Builder("body", 10).addTerm("red").addMultiTerm(PrefixQuery("body", "fo")).setSlop(1).build(),
        )
    }

    @Test
    fun intervalsMultitermMatchesLikeTheEquivalentRegexp() {
        val automaton = com.oddlyclever.kucene.store.automaton.RegExp("f.x").toAutomaton()
        val viaAutomaton = IntervalQuery("body", Intervals.multiterm(automaton, pattern = "f.x"))
        val viaRegexp = IntervalQuery("body", Intervals.regexp("f.x"))
        assertEquals(searcher.search(viaRegexp, 10).scoreDocs, searcher.search(viaAutomaton, 10).scoreDocs)
    }

    @Test
    fun booleanClausePredicates() {
        val q = TermQuery("body", "fox")
        assertTrue(BooleanClause(q, Occur.Must).let { it.isRequired() && it.isScoring() && !it.isProhibited() })
        assertTrue(BooleanClause(q, Occur.Filter).let { it.isRequired() && !it.isScoring() })
        assertTrue(BooleanClause(q, Occur.Should).let { !it.isRequired() && it.isScoring() })
        assertTrue(BooleanClause(q, Occur.MustNot).isProhibited())
    }

    @Test
    fun multiTermQueriesReportTheirTermsMatcher() {
        val matched = ArrayList<String>()
        val visitor = object : QueryVisitor() {
            override fun consumeTermsMatching(query: Query, field: String, matcher: (String) -> Boolean) {
                for (t in listOf("red", "fox", "rose")) if (matcher(t)) matched += "$field:$t"
            }
        }
        PrefixQuery("body", "r").visit(visitor)
        WildcardQuery("body", "f?x").visit(visitor)
        RegexpQuery("body", "ro.*").visit(visitor)
        TermRangeQuery("body", "q", "s").visit(visitor)
        assertEquals(listOf("body:red", "body:rose", "body:fox", "body:rose", "body:red", "body:rose"), matched)
    }

    @Test
    fun smallAccessors() {
        val range = TermRangeQuery("body", "a", "b", includeLower = true, includeUpper = false)
        assertTrue(range.includesLower())
        assertFalse(range.includesUpper())
        assertEquals(2L, TermInSetQuery("body", setOf("a", "b")).getTermsCount())
        assertEquals("ab+", RegexpQuery("body", "ab+").getRegexp())
        assertTrue(Sort.of(SortField.Score()).needsScores())
        assertFalse(Sort.of(SortField.Doc()).needsScores())
        assertEquals(SortField.Values(DoubleValuesSource.Constant(1.0), true), DoubleValuesSource.Constant(1.0).getSortField(true))

        val sparse = object : DoubleValues() {
            override fun doubleValue(): Double = 7.0

            override fun advanceExact(doc: Int): Boolean = doc == 1
        }
        val filled = DoubleValues.withDefault(sparse, -1.0)
        assertTrue(filled.advanceExact(0))
        assertEquals(-1.0, filled.doubleValue())
        assertTrue(filled.advanceExact(1))
        assertEquals(7.0, filled.doubleValue())
    }
}
