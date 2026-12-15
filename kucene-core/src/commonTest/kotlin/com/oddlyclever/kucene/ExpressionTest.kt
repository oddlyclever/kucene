package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ExpressionTest {
    private fun eval(text: String, vararg values: Double): Double = JavascriptCompiler.compile(text).evaluate(values)

    @Test
    fun followsLucenesTypedOperatorSemantics() {
        assertEquals(7.0, eval("1 + 2 * 3"))
        assertEquals(1.0, eval("10 % 3"))
        assertEquals(-6.0, eval("-2 * 3"))
        assertEquals(0.0, eval("0.5 && 1"), "logical operands are converted to int first")
        assertEquals(1.0, eval("!0.5"))
        assertEquals(2.0, eval("2 << 64"), "shift counts use the low six bits")
        assertEquals(-8.0, eval("~7.9"))
        assertEquals(31.0 + 15 + 150 + 0.5, eval("0x1F + 017 + 1.5e2 + .5"))
        assertEquals(2.0, eval("a < b ? 1 : a > b ? 2 : 3", 5.0, 4.0))
        assertEquals(1.0, eval("(0/0) != (0/0)"))
        assertEquals(0.0, eval("(0/0) == (0/0)"))
        assertEquals(16.0, eval("1 ? 0x10 : 0.25"))
        assertEquals(3.0, eval("logn(2, 8)"), 1e-12)
    }

    @Test
    fun namesVariablesLikeLucene() {
        val e = JavascriptCompiler.compile("x.y + z[\"k\"] + z['k'] + arr[0] + x.y")
        assertEquals(listOf("x.y", "z['k']", "arr[0]"), e.variables)
        assertEquals(9.0, e.evaluate(doubleArrayOf(1.0, 2.0, 3.0)))
    }

    @Test
    fun rejectsBadExpressions() {
        for (bad in listOf("", "a +", "foo(1)", "sqrt(1, 2)", "a b", "1 = 2", "(a", "a ? b", "08")) {
            assertFailsWith<IllegalArgumentException>(bad) { JavascriptCompiler.compile(bad) }
        }
    }

    @Test
    fun scoresAndSortsDocuments() {
        val index = InMemoryIndex()
        for ((i, pop) in listOf(5L, 50L, 500L).withIndex()) {
            index.addDocument(Document(listOf(TextField("body", "news"), NumericDocValuesField("pop", pop), StoredField("id", "$i"))))
        }
        val bindings = SimpleBindings().apply {
            add("_score", DoubleValuesSource.Scores)
            add("pop", DoubleValuesSource.fromLongField("pop"))
            add("half", JavascriptCompiler.compile("pop / 2"))
        }
        bindings.validate()
        val expr = JavascriptCompiler.compile("half + _score")
        val base = index.search(TermQuery("body", "news"), 10).scoreDocs.first().score.toFloat().toDouble()
        val hits = index.search(FunctionScoreQuery(TermQuery("body", "news"), expr.getDoubleValuesSource(bindings)), 10)
        assertEquals(listOf(2, 1, 0), hits.scoreDocs.map { it.docId })
        assertEquals((250 + base).toFloat().toDouble(), hits.scoreDocs.first().score.toDouble())
        val sorted = index.search(TermQuery("body", "news"), 10, Sort(listOf(JavascriptCompiler.compile("-pop").getSortField(bindings, false))))
        assertEquals(listOf(2, 1, 0), sorted.scoreDocs.map { it.docId })

        val cyclic = SimpleBindings().apply { add("a", JavascriptCompiler.compile("b + 1")); add("b", JavascriptCompiler.compile("a + 1")) }
        assertFailsWith<IllegalArgumentException> { cyclic.validate() }
    }
}
