package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.compat.lucene10.Lucene10IndexReader
import com.oddlyclever.kucene.compat.lucene10.asStoreReader
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.spell.DirectSpellChecker as LuceneDirectSpellChecker
import org.apache.lucene.search.spell.JaroWinklerDistance as LuceneJaroWinklerDistance
import org.apache.lucene.search.spell.LevenshteinDistance as LuceneClassicLevenshteinDistance
import org.apache.lucene.search.spell.LuceneLevenshteinDistance as LuceneDLStringDistance
import org.apache.lucene.search.spell.NGramDistance as LuceneNGramDistance
import org.apache.lucene.search.spell.SuggestMode as LuceneSuggestMode
import org.apache.lucene.search.spell.SuggestWordFrequencyComparator as LuceneSuggestWordFrequencyComparator
import org.apache.lucene.search.spell.WordBreakSpellChecker as LuceneWordBreakSpellChecker
import org.apache.lucene.search.spell.WordBreakSpellChecker.BreakSuggestionSortMethod as LuceneBreakSortMethod
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneSpellCheckerParityTest {

    @Test
    fun stringDistanceMetricsMatchLucene10() {
        val pairs = listOf(
            "" to "",
            "" to "abc",
            "abc" to "",
            "a" to "a",
            "abc" to "abc",
            "search" to "saerch",
            "kitten" to "sitting",
            "martha" to "marhta",
            "dwayne" to "duane",
            "lucene" to "kucene",
            "caf\u00E9" to "cafe",
            "abcdef" to "abdf",
            "algorithm" to "altruistic",
            "foo" to "bar",
        )

        val lLev = LuceneClassicLevenshteinDistance()
        val kLev = LevenshteinDistance()
        val lDl = LuceneDLStringDistance()
        val kDl = LuceneLevenshteinDistance()
        val lJw = LuceneJaroWinklerDistance()
        val kJw = JaroWinklerDistance()
        val lNg2 = LuceneNGramDistance(2)
        val kNg2 = NGramDistance(2)
        val lNg3 = LuceneNGramDistance(3)
        val kNg3 = NGramDistance(3)

        for ((a, b) in pairs) {
            assertEquals(lLev.getDistance(a, b), kLev.getDistance(a, b), 1e-6f, "Levenshtein mismatch for ($a, $b)")
            assertEquals(lDl.getDistance(a, b), kDl.getDistance(a, b), 1e-6f, "LuceneLevenshtein mismatch for ($a, $b)")
            assertEquals(lJw.getDistance(a, b), kJw.getDistance(a, b), 1e-6f, "JaroWinkler mismatch for ($a, $b)")
            assertEquals(lNg2.getDistance(a, b), kNg2.getDistance(a, b), 1e-6f, "NGram(2) mismatch for ($a, $b)")
            assertEquals(lNg3.getDistance(a, b), kNg3.getDistance(a, b), 1e-6f, "NGram(3) mismatch for ($a, $b)")
        }
    }

    @Test
    fun directSpellCheckerAndWordBreakMatchLucene10MultiSegment() {
        val tempDir = Files.createTempDirectory("kucene-spell-parity")
        try {
            FSDirectory.open(tempDir).use { lFsDir ->
                IndexWriter(lFsDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                    fun addBody(text: String) {
                        val doc = Document()
                        doc.add(TextField("body", text, Field.Store.NO))
                        writer.addDocument(doc)
                    }
                    repeat(6) { addBody("search engine") }
                    repeat(3) { addBody("searching index") }
                    addBody("season feature")
                    writer.commit() // Force multiple segments
                    repeat(4) { addBody("search blueberry muffin") }
                    addBody("blue sky berry pie")
                    addBody("open source project")
                    addBody("opensource tooling")
                    addBody("sear")
                    writer.commit()
                }

                DirectoryReader.open(lFsDir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(tempDir)).use { kBase ->
                        val kReader = kBase.asStoreReader()

                        // DirectSpellChecker parity across modes, maxEdits, distance, comparator
                        val modes = listOf(
                            LuceneSuggestMode.SUGGEST_WHEN_NOT_IN_INDEX to SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX,
                            LuceneSuggestMode.SUGGEST_MORE_POPULAR to SuggestMode.SUGGEST_MORE_POPULAR,
                            LuceneSuggestMode.SUGGEST_ALWAYS to SuggestMode.SUGGEST_ALWAYS,
                        )
                        val queries = listOf("saerch", "sear", "serach", "sxxrch", "bluberry", "xyz")

                        for (maxEdits in listOf(1, 2)) {
                            for ((lMode, kMode) in modes) {
                                val lDsc = LuceneDirectSpellChecker().apply {
                                    this.maxEdits = maxEdits
                                    this.maxQueryFrequency = 0.8f
                                }
                                val kDsc = DirectSpellChecker(
                                    maxEdits = maxEdits,
                                    maxQueryFrequency = 0.8f,
                                )

                                for (q in queries) {
                                    val expected = lDsc.suggestSimilar(Term("body", q), 5, lReader, lMode)
                                        .map { SuggestWord(it.string, it.score, it.freq) }
                                    val actual = kDsc.suggestSimilar("body", q, 5, kReader, kMode)
                                    assertEquals(expected, actual, "DirectSpellChecker mismatch q='$q' edits=$maxEdits mode=$kMode")
                                }
                            }
                        }

                        // JaroWinklerDistance + SuggestWordFrequencyComparator parity
                        val lJwDsc = LuceneDirectSpellChecker().apply {
                            distance = LuceneJaroWinklerDistance()
                            comparator = LuceneSuggestWordFrequencyComparator()
                            maxQueryFrequency = 0.8f
                        }
                        val kJwDsc = DirectSpellChecker(
                            distance = JaroWinklerDistance(),
                            comparator = SuggestWordFrequencyComparator,
                            maxQueryFrequency = 0.8f,
                        )
                        for (q in listOf("saerch", "sear")) {
                            val expected = lJwDsc.suggestSimilar(Term("body", q), 5, lReader, LuceneSuggestMode.SUGGEST_ALWAYS)
                                .map { SuggestWord(it.string, it.score, it.freq) }
                            val actual = kJwDsc.suggestSimilar("body", q, 5, kReader, SuggestMode.SUGGEST_ALWAYS)
                            assertEquals(expected, actual, "JW/Freq parity mismatch q='$q'")
                        }

                        // WordBreakSpellChecker break parity
                        val lWb = LuceneWordBreakSpellChecker().apply { maxChanges = 2 }
                        val kWb = WordBreakSpellChecker(maxChanges = 2)
                        val breakTerms = listOf("searchengine", "blueberry", "blueskypie")
                        val sortPairs = listOf(
                            LuceneBreakSortMethod.NUM_CHANGES_THEN_MAX_FREQUENCY to BreakSuggestionSortMethod.NUM_CHANGES_THEN_MAX_FREQUENCY,
                            LuceneBreakSortMethod.NUM_CHANGES_THEN_SUMMED_FREQUENCY to BreakSuggestionSortMethod.NUM_CHANGES_THEN_SUMMED_FREQUENCY,
                        )
                        for ((lMode, kMode) in modes) {
                            for ((lSort, kSort) in sortPairs) {
                                for (bt in breakTerms) {
                                    val expected = lWb.suggestWordBreaks(Term("body", bt), 5, lReader, lMode, lSort)
                                        .map { arr -> arr.map { SuggestWord(it.string, it.score, it.freq) } }
                                    val actual = kWb.suggestWordBreaks("body", bt, 5, kReader, kMode, kSort)
                                    assertEquals(expected, actual, "WordBreak mismatch term='$bt' mode=$kMode sort=$kSort")
                                }
                            }
                        }

                        // WordBreakSpellChecker combinations parity (including SEPARATOR_TERM)
                        val comboInputs = listOf(
                            listOf("blue", "berry"),
                            listOf("open", "source", "", "blue", "berry"),
                        )
                        for ((lMode, kMode) in modes) {
                            for (input in comboInputs) {
                                val lTerms = input.map {
                                    if (it.isEmpty()) LuceneWordBreakSpellChecker.SEPARATOR_TERM else Term("body", it)
                                }.toTypedArray()
                                val kTerms = input.map {
                                    if (it.isEmpty()) WordBreakSpellChecker.SEPARATOR_TERM else it
                                }
                                val expected = lWb.suggestWordCombinations(lTerms, 5, lReader, lMode)
                                    .map { c ->
                                        CombineSuggestion(
                                            SuggestWord(c.suggestion.string, c.suggestion.score, c.suggestion.freq),
                                            c.originalTermIndexes,
                                        )
                                    }
                                val actual = kWb.suggestWordCombinations("body", kTerms, 5, kReader, kMode)
                                assertEquals(expected, actual, "Combine mismatch input=$input mode=$kMode")
                            }
                        }
                    }
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
