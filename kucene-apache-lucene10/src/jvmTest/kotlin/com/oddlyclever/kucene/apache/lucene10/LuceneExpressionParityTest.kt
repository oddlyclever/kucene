package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.DoubleValuesSource
import com.oddlyclever.kucene.FunctionScoreQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.JavascriptCompiler
import com.oddlyclever.kucene.SimpleBindings
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.TextField
import org.apache.lucene.expressions.SimpleBindings as LuceneBindings
import org.apache.lucene.expressions.js.JavascriptCompiler as LuceneCompiler
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.queries.function.FunctionScoreQuery as LuceneFunctionScore
import org.apache.lucene.search.DoubleValues
import org.apache.lucene.search.DoubleValuesSource as LuceneSource
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneExpressionParityTest {
    private val expressions = listOf(
        "a + b * c - a / b % c", "-a * b", "+a", "(a + b) * c", "-(a - b)",
        "a < b", "a <= b", "a > b", "a >= b", "a == b", "a != b",
        "a && b", "a || b", "!a", "!!c", "0.5 && 1", "a ? b : c", "a < b ? 1 : a > b ? 2 : 3", "a ? 0x10 : 0.25",
        "~a", "a << 3", "a >> 2", "a >>> 2", "a << b", "2 << 64", "a & b", "a | b", "a ^ b", "a & b | c ^ 7", "~c & 0xFF",
        "0x1F + 017 + 1.5e2 + .5 + 2. + 0 + 1E-3", "0XfF * 07", "x.y + z['k'] + z[\"q\"] + arr[0] + arr[12].v",
        "abs(a)", "acos(a / 1000)", "acosh(abs(a) + 1)", "asin(b / 1000)", "asinh(a)", "atan(a)", "atan2(a, b)",
        "atanh(c / 2000)", "ceil(a)", "cos(a)", "cosh(b / 100)", "exp(c / 100)", "floor(b)", "ln(abs(a))", "log10(abs(b))",
        "logn(3, abs(c))", "max(a, b)", "min(a, b)", "pow(a, 2)", "pow(abs(b), 0.5)", "sin(c)", "sinh(a / 100)", "sqrt(abs(c))",
        "tan(a)", "tanh(b)", "haversin(a / 20, b / 20, c / 20, 10)", "haversinMeters(40.7, -74.0, b / 20, c / 10)",
        "a * 1e308 * 10", "a / 0", "0 / 0 == 0 / 0", "(0 / 0) != (0 / 0)", "(0/0) ? 1 : 2", "~(a / 0)",
    )

    private fun luceneValues(vars: Array<String>, values: Map<String, Double>): Array<DoubleValues> = Array(vars.size) { i ->
        object : DoubleValues() {
            override fun doubleValue(): Double = values.getValue(vars[i])
            override fun advanceExact(doc: Int): Boolean = true
        }
    }

    @Test
    fun valuesMatchLuceneBitForBit() {
        val random = Random(57)
        val specials = listOf(0.0, -0.0, 1.0, -1.0, 0.5, 3.0, 7.75, -123.456, 1e20, -1e20, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, 2147483648.5, -9.3e18)
        for (text in expressions) {
            val theirs = LuceneCompiler.compile(text)
            val ours = JavascriptCompiler.compile(text)
            assertEquals(theirs.variables.toList(), ours.variables, "variables of $text")
            repeat(60) { round ->
                val values = ours.variables.associateWith {
                    if (round < 15) specials[(round + it.hashCode()) .mod(specials.size)] else random.nextDouble(-500.0, 500.0)
                }
                val expected = theirs.evaluate(luceneValues(theirs.variables, values))
                val got = ours.evaluate(DoubleArray(ours.variables.size) { values.getValue(ours.variables[it]) })
                assertEquals(expected.toBits(), got.toBits(), "$text with $values: expected $expected, got $got")
            }
        }
    }

    @Test
    fun rejectsWhatLuceneRejects() {
        for (bad in listOf("", "a +", "foo(1)", "sqrt(1, 2)", "a b", "1 = 2", "(a", "a ? b", "08", "a.", "max()")) {
            runCatching { LuceneCompiler.compile(bad) }.onSuccess { error("Lucene accepted $bad") }
            assertFailsWith<IllegalArgumentException>(bad) { JavascriptCompiler.compile(bad) }
        }
    }

    @Test
    fun scoringAndSortingMatchLucene() {
        val random = Random(5)
        val words = listOf("red", "green", "blue")
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(50)).use { w ->
            for (i in 0 until 200) w.addDocument(Document().apply {
                add(TextField("body", List(1 + random.nextInt(6)) { words[random.nextInt(words.size)] }.joinToString(" "), Field.Store.NO))
                if (i % 6 != 0) add(NumericDocValuesField("pop", random.nextLong(0, 5000)))
                add(DoubleDocValuesField("rating", random.nextDouble(0.0, 5.0)))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val formulas = listOf("_score * ln(pop + 1)", "sqrt(_score) + rating / 2", "pop > 2500 ? _score * 2 : _score", "boosted * 3 - rating")
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            val lb = LuceneBindings().apply {
                add("_score", LuceneSource.SCORES)
                add("pop", LuceneSource.fromLongField("pop"))
                add("rating", LuceneSource.fromDoubleField("rating"))
                add("boosted", LuceneCompiler.compile("_score * (1 + rating)"))
            }
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                val kb = SimpleBindings().apply {
                    add("_score", DoubleValuesSource.Scores)
                    add("pop", DoubleValuesSource.fromLongField("pop"))
                    add("rating", DoubleValuesSource.fromDoubleField("rating"))
                    add("boosted", JavascriptCompiler.compile("_score * (1 + rating)"))
                }
                kb.validate()
                for (formula in formulas) {
                    val le = LuceneCompiler.compile(formula)
                    val ke = JavascriptCompiler.compile(formula)
                    val expected = ls.search(LuceneFunctionScore(LuceneTermQuery(Term("body", "red")), le.getDoubleValuesSource(lb)), 300)
                        .scoreDocs.associate { it.doc to it.score }
                    val got = ks.search(FunctionScoreQuery(TermQuery("body", "red"), ke.getDoubleValuesSource(kb)), 300)
                        .scoreDocs.associate { it.docId to it.score.toFloat() }
                    assertEquals(expected, got, "scored by $formula")
                    for (reverse in listOf(false, true)) {
                        val lsorted = ls.search(LuceneTermQuery(Term("body", "blue")), 50, LuceneSort(le.getSortField(lb, reverse)))
                        val ksorted = ks.search(TermQuery("body", "blue"), 50, Sort(listOf(ke.getSortField(kb, reverse), SortField.Doc())))
                        assertEquals(lsorted.scoreDocs.map { it.doc }, ksorted.scoreDocs.map { it.docId }, "sorted by $formula reverse=$reverse")
                    }
                }
            }
        }
    }
}
