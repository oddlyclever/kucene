package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Document
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.TextField
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SpellCheckerTest {

    @Test
    fun stringDistanceMetricsBehaveAsExpected() {
        val lev = LevenshteinDistance()
        assertEquals(1f, lev.getDistance("", ""))
        assertEquals(0f, lev.getDistance("", "abc"))
        assertEquals(1f, lev.getDistance("lucene", "lucene"))
        assertTrue(lev.getDistance("kitten", "sitting") in 0.5f..0.6f)

        val lLev = LuceneLevenshteinDistance()
        assertEquals(0f, lLev.getDistance("", ""))
        assertEquals(3f, lLev.getDistance("", "abc"))
        // Transposition counts as 1 edit -> 1 - 1/6
        assertEquals(1f - 1f / 6f, lLev.getDistance("search", "saerch"), 1e-6f)

        val jw = JaroWinklerDistance()
        assertTrue(jw.getDistance("martha", "marhta") > 0.9f)
        assertEquals(0f, jw.getDistance("abc", "xyz"))

        val ngram = NGramDistance(2)
        assertEquals(1f, ngram.getDistance("", ""))
        assertEquals(0f, ngram.getDistance("", "test"))
        assertTrue(ngram.getDistance("search", "seach") > 0.7f)
    }

    @Test
    fun directSpellCheckerAndWordBreakSpellCheckerOverInMemoryReader() {
        val index = InMemoryIndex().apply {
            repeat(5) { addDocument(Document(listOf(TextField("body", "search engine")))) }
            repeat(2) { addDocument(Document(listOf(TextField("body", "season searching")))) }
            addDocument(Document(listOf(TextField("body", "sear"))))
            addDocument(Document(listOf(TextField("body", "blue sky"))))
            addDocument(Document(listOf(TextField("body", "blueberry pie"))))
            addDocument(Document(listOf(TextField("body", "open source software"))))
            addDocument(Document(listOf(TextField("body", "opensource"))))
        }

        val reader = index.asReader()
        val dsc = DirectSpellChecker(maxQueryFrequency = 0.9f)

        // Not in index: "saerch" -> suggests "search" (freq=5) first
        val res = dsc.suggestSimilar("body", "saerch", 3, reader)
        assertTrue(res.isNotEmpty())
        assertEquals("search", res[0].string)
        assertEquals(5, res[0].freq)

        // SUGGEST_WHEN_NOT_IN_INDEX skips term already in index ("sear")
        assertTrue(dsc.suggestSimilar("body", "sear", 3, reader, SuggestMode.SUGGEST_WHEN_NOT_IN_INDEX).isEmpty())

        // SUGGEST_MORE_POPULAR finds strictly higher-freq suggestion ("search" freq 5 > "sear" freq 1)
        val morePop = dsc.suggestSimilar("body", "sear", 3, reader, SuggestMode.SUGGEST_MORE_POPULAR)
        assertTrue(morePop.any { it.string == "search" })

        // Custom metric & comparator
        val jwDsc = DirectSpellChecker(
            maxQueryFrequency = 0.9f,
            distance = JaroWinklerDistance(),
            comparator = SuggestWordFrequencyComparator,
        )
        assertTrue(jwDsc.suggestSimilar("body", "saerch", 3, reader).isNotEmpty())

        // WordBreakSpellChecker: splits
        val wb = WordBreakSpellChecker(maxChanges = 2)
        val breaks = wb.suggestWordBreaks("body", "searchengine", 3, reader)
        assertEquals(1, breaks.size)
        assertEquals(listOf("search", "engine"), breaks[0].map { it.string })

        // WordBreakSpellChecker: combinations & SEPARATOR_TERM
        val combos = wb.suggestWordCombinations(
            "body",
            listOf("blue", "berry", WordBreakSpellChecker.SEPARATOR_TERM, "open", "source"),
            5,
            reader,
            SuggestMode.SUGGEST_ALWAYS,
        )
        assertEquals(setOf("blueberry", "opensource"), combos.map { it.suggestion.string }.toSet())
    }
}
