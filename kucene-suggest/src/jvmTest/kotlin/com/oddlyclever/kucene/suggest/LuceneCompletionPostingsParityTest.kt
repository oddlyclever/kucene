package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.Terms
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.lucene.search.suggest.document.Completion101PostingsFormat as LuceneCompletion101PostingsFormat
import org.apache.lucene.search.suggest.document.Completion104PostingsFormat as LuceneCompletion104PostingsFormat
import org.apache.lucene.search.suggest.document.Completion50PostingsFormat as LuceneCompletion50PostingsFormat
import org.apache.lucene.search.suggest.document.Completion84PostingsFormat as LuceneCompletion84PostingsFormat
import org.apache.lucene.search.suggest.document.Completion90PostingsFormat as LuceneCompletion90PostingsFormat
import org.apache.lucene.search.suggest.document.Completion912PostingsFormat as LuceneCompletion912PostingsFormat
import org.apache.lucene.search.suggest.document.Completion99PostingsFormat as LuceneCompletion99PostingsFormat

class LuceneCompletionPostingsParityTest {
    @Test
    fun allCompletionPostingsFormatNamesMatchLucene106() {
        val pairs = listOf(
            LuceneCompletion50PostingsFormat().name to Completion50PostingsFormat().getName(),
            LuceneCompletion84PostingsFormat().name to Completion84PostingsFormat().getName(),
            LuceneCompletion90PostingsFormat().name to Completion90PostingsFormat().getName(),
            LuceneCompletion99PostingsFormat().name to Completion99PostingsFormat().getName(),
            LuceneCompletion912PostingsFormat().name to Completion912PostingsFormat().getName(),
            LuceneCompletion101PostingsFormat().name to Completion101PostingsFormat().getName(),
            LuceneCompletion104PostingsFormat().name to Completion104PostingsFormat().getName(),
        )
        for ((expected, actual) in pairs) {
            assertEquals(expected, actual)
        }
    }

    @Test
    fun completionScorerScoreCombinesWeightAndBoostIdenticallyToLucene() {
        val dummyLeaf = object : LeafReader() {
            override val fieldInfos: FieldInfos = FieldInfos.EMPTY
            override val maxDoc: Int = 1
            override val numDocs: Int = 1
            override val liveDocs: Bits? = null
            override fun terms(field: String): Terms? = null
            override fun numericDocValues(field: String) = null
            override fun binaryDocValues(field: String) = null
            override fun sortedDocValues(field: String) = null
            override fun sortedNumericDocValues(field: String) = null
            override fun sortedSetDocValues(field: String) = null
            override fun norms(field: String) = null
            override fun storedFields() = throw UnsupportedOperationException()
            override fun close() {}
        }
        val kuceneWeight = CompletionWeight(PrefixCompletionQuery(StandardAnalyzer, "s", "a"), Automata.makeString("a"))
        val kuceneScorer = object : CompletionScorer(
            weight = kuceneWeight,
            suggester = NRTSuggester.fromEntries(emptyList()),
            reader = dummyLeaf,
            filterDocs = null,
            filtered = false,
            automaton = Automata.makeString("a"),
        ) {}
        // Lucene CompletionScorer.score(float weight, float boost):
        // if (boost == 0f) return weight; if (weight == 0f) return boost; return weight * boost;
        assertEquals(5f, kuceneScorer.score(0f, 5f))
        assertEquals(7f, kuceneScorer.score(7f, 0f))
        assertEquals(12f, kuceneScorer.score(3f, 4f))
        assertEquals(0f, kuceneScorer.score(0f, 0f))
    }
}
