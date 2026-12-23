package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import org.apache.lucene.index.Term
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.QueryVisitor as LuceneQueryVisitor
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.automaton.Automata as LuceneAutomata
import org.apache.lucene.util.automaton.CompiledAutomaton as LuceneCompiledAutomaton
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCompiledAutomatonVisitParityTest {

    @Test
    fun compiledAutomatonVisitMatchesLucene106() {
        val sampleTerms = listOf("alpha", "apricot", "beta", "alphabet")
        val parent = TermQuery("body", "dummy")
        val lParent = LuceneTermQuery(Term("body", "dummy"))

        val cases = listOf(
            "NONE" to (CompiledAutomaton(Automata.makeEmpty()) to LuceneCompiledAutomaton(LuceneAutomata.makeEmpty())),
            "SINGLE" to (CompiledAutomaton(Automata.makeString("beta")) to LuceneCompiledAutomaton(LuceneAutomata.makeString("beta"))),
            "ALL" to (CompiledAutomaton(Automata.makeAnyString()) to LuceneCompiledAutomaton(LuceneAutomata.makeAnyString())),
            "NORMAL" to (
                CompiledAutomaton(Automata.makeStringUnion(listOf("alpha".encodeToByteArray(), "alphabet".encodeToByteArray()))) to
                    LuceneCompiledAutomaton(LuceneAutomata.makeStringUnion(listOf(BytesRef("alpha"), BytesRef("alphabet"))))
                ),
        )

        for ((label, pair) in cases) {
            val (kAuto, lAuto) = pair
            val kMatched = mutableListOf<String>()
            val kConsumed = mutableListOf<String>()
            kAuto.visit(
                object : QueryVisitor() {
                    override fun consumeTerms(query: Query, vararg terms: QueryTerm) {
                        terms.forEach { kConsumed.add("${it.field}:${it.text}") }
                    }
                    override fun consumeTermsMatching(query: Query, field: String, matcher: (String) -> Boolean) {
                        sampleTerms.filter(matcher).forEach { kMatched.add("$field:$it") }
                    }
                },
                parent,
                "body",
            )

            val lMatched = mutableListOf<String>()
            val lConsumed = mutableListOf<String>()
            lAuto.visit(
                object : LuceneQueryVisitor() {
                    override fun consumeTerms(query: LuceneQuery, vararg terms: Term) {
                        terms.forEach { lConsumed.add("${it.field()}:${it.text()}") }
                    }
                    override fun consumeTermsMatching(
                        query: LuceneQuery,
                        field: String,
                        automaton: java.util.function.Supplier<org.apache.lucene.util.automaton.ByteRunAutomaton>,
                    ) {
                        val runner = automaton.get()
                        sampleTerms.filter { t ->
                            val b = t.encodeToByteArray()
                            runner.run(b, 0, b.size)
                        }.forEach { lMatched.add("$field:$it") }
                    }
                },
                lParent,
                "body",
            )

            assertEquals(lConsumed, kConsumed, "consumeTerms mismatch for $label")
            assertEquals(lMatched, kMatched, "consumeTermsMatching mismatch for $label")
        }
    }
}
