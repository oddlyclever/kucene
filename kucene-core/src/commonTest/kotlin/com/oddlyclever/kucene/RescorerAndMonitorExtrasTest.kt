package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RescorerAndMonitorExtrasTest {

    @Test
    fun sortRescorerAndExpressionRescorerRerankHits() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("id", "0", stored = true), TextField("body", "lucene lucene search"), NumericDocValuesField("rank", 10L))))
            addDocument(Document(listOf(StringField("id", "1", stored = true), TextField("body", "lucene"), NumericDocValuesField("rank", 50L))))
            addDocument(Document(listOf(StringField("id", "2", stored = true), TextField("body", "lucene search"), NumericDocValuesField("rank", 30L))))
        }
        val searcher = IndexSearcher(index.asReader())
        val query = TermQuery("body", "lucene")
        val firstPass = searcher.search(query, 10)
        assertEquals(3, firstPass.totalHits)

        // SortRescorer re-ranks by numeric field descending while preserving first-pass scores
        val sortRescorer = SortRescorer(Sort.of(SortField.Numeric("rank", reverse = true)))
        val sortedTop = sortRescorer.rescore(searcher, firstPass, 3)
        assertEquals(listOf(1, 2, 0), sortedTop.scoreDocs.map { it.docId })
        val origByDoc = firstPass.scoreDocs.associate { it.docId to it.score }
        for (sd in sortedTop.scoreDocs) {
            assertEquals(origByDoc[sd.docId], sd.score)
        }
        val sortExpl = sortRescorer.explain(searcher, searcher.explain(query, 1), 1)
        assertTrue(sortExpl.isMatch)

        // ExpressionRescorer via Expression.getRescorer
        val expr = JavascriptCompiler.compile("_score * 0.5 + rank")
        val bindings = SimpleBindings().apply {
            add("_score", DoubleValuesSource.Scores)
            add("rank", DoubleValuesSource.fromLongField("rank"))
        }
        val exprRescorer = expr.getRescorer(bindings)
        val exprTop = exprRescorer.rescore(searcher, firstPass, 2)
        assertEquals(listOf(1, 2), exprTop.scoreDocs.map { it.docId })
        val exprExpl = exprRescorer.explain(searcher, searcher.explain(query, 1), 1)
        assertTrue(exprExpl.isMatch)
        assertTrue(exprExpl.details.any { it.description.startsWith("rank = ") })

        // QueryRescorer.explain parity
        val qr = object : QueryRescorer(TermQuery("body", "search")) {
            override fun combine(firstPassScore: Float, secondPassMatches: Boolean, secondPassScore: Float): Float =
                if (secondPassMatches) firstPassScore + secondPassScore else firstPassScore
        }
        val qrExpl = qr.explain(searcher, searcher.explain(query, 0), 0)
        assertTrue(qrExpl.isMatch)
        assertTrue(qrExpl.value > searcher.explain(query, 0).value)
    }

    @Test
    fun highlightsMatchSlowLogAndTermWeightorNegationWork() {
        val cfg = MonitorConfiguration(slowLogLimitNs = 0L)
        Monitor(configuration = cfg).use { monitor ->
            monitor.register(
                MonitorQuery("q1", TermQuery("body", "quick")),
                MonitorQuery("q2", PhraseQuery("body", listOf("brown", "fox"))),
                MonitorQuery(
                    "q3",
                    BooleanQuery(
                        listOf(
                            BooleanClause(TermQuery("body", "quick"), Occur.Should),
                            BooleanClause(TermQuery("body", "lazy"), Occur.Should),
                        ),
                    ),
                ),
            )

            val doc = Document(listOf(TextField("body", "The quick brown fox jumps over the lazy dog")))
            val result = monitor.match(doc, HighlightsMatch.MATCHER)

            val q1 = result.matches("q1")!!
            assertEquals(setOf("body"), q1.fields)
            assertEquals(1, q1.hitCount)
            val h1 = q1.getHits("body").single()
            assertEquals(1, h1.startPosition)
            assertEquals(1, h1.endPosition)
            assertEquals(4, h1.startOffset)
            assertEquals(9, h1.endOffset)
            assertEquals("1(4)->1(9)", h1.toString())

            val q2 = result.matches("q2")!!
            val h2 = q2.getHits("body").single()
            assertEquals(HighlightsMatch.Hit(startPosition = 2, startOffset = 10, endPosition = 3, endOffset = 19), h2)

            val q3 = result.matches("q3")!!
            assertEquals(2, q3.hitCount)
            val merged = HighlightsMatch.merge("combined", q1, q2)
            assertEquals(2, merged.hitCount)

            // SlowLog recorded all candidate evaluations with limit = 0ns
            assertTrue(result.slowLog.entries.isNotEmpty())
            assertTrue(result.slowLog.toString().contains("ns]"))
        }

        // Default MonitorConfiguration keeps SlowLog empty (Long.MAX_VALUE)
        Monitor().use { monitor ->
            monitor.register(MonitorQuery("q1", TermQuery("body", "fast")))
            val r = monitor.match(Document(listOf(TextField("body", "fast"))), HighlightsMatch.MATCHER)
            assertTrue(r.slowLog.entries.isEmpty())
        }

        // TermWeightor negation & validation
        val w = TermWeightor.DEFAULT.weight("body", "elephant")
        val negDefault = TermWeightor.DEFAULT.negate(w)
        assertTrue(negDefault > TermWeightor.MIN_NEGATED_WEIGHT)
        assertTrue(abs(negDefault - (-kotlin.math.ln1p(-kotlin.math.exp(-w)))) < 1e-12)

        val custom = TermWeightor.DEFAULT.withNegation { it * 0.5 }
        assertEquals(w * 0.5, custom.negate(w))
        assertFailsWith<IllegalArgumentException> {
            TermWeightor.combine(TermWeightor.DEFAULT, custom)
        }
    }
}
