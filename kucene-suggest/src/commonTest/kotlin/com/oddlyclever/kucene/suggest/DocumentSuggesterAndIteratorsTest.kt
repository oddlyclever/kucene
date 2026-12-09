package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.WhitespaceAnalyzer
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DocumentSuggesterAndIteratorsTest {

    @Test
    fun bufferedSortedAndUnsortedIteratorsPreserveAndOrderEntries() {
        val entries = listOf(
            SuggestEntry("banana", weight = 5L, payload = "p-b5".encodeToByteArray(), contexts = setOf("fruit")),
            SuggestEntry("apple", weight = 10L),
            SuggestEntry("banana", weight = 2L, payload = "p-b2".encodeToByteArray()),
            SuggestEntry("apricot", weight = 7L),
        )

        val buffered = BufferedInputIterator(entries)
        assertEquals(4, buffered.size)
        assertTrue(buffered.hasPayloads)
        assertTrue(buffered.hasContexts)
        assertEquals(entries, buffered.toList())
        assertEquals("banana", buffered.next()?.term)
        buffered.reset()
        assertEquals("banana", buffered.next()?.term)

        val sorted = SortedInputIterator(entries)
        assertEquals(
            listOf("apple" to 10L, "apricot" to 7L, "banana" to 2L, "banana" to 5L),
            sorted.map { it.term to it.weight },
        )
        val sortedByWeightDesc = SortedInputIterator(entries, compareByDescending<SuggestEntry> { it.weight }.thenBy { it.term })
        assertEquals(listOf(10L, 7L, 5L, 2L), sortedByWeightDesc.map { it.weight })

        val noMeta = BufferedInputIterator(listOf(SuggestEntry("plain", 1L)))
        assertFalse(noMeta.hasPayloads)
        assertFalse(noMeta.hasContexts)
        noMeta.next()
        assertNull(noMeta.next())

        val shuffledA = UnsortedInputIterator(entries, Random(42))
        val shuffledB = UnsortedInputIterator(entries, Random(42))
        assertEquals(shuffledA.toList(), shuffledB.toList())
        assertEquals(entries.toSet(), shuffledA.toSet())
    }

    @Test
    fun suggestStopFilterKeepsTrailingStopWordWithoutSeparator() {
        val filter = SuggestStopFilter(setOf("the", "of", "a"), ignoreCase = true)
        val analyzer = SuggestStopAnalyzer(WhitespaceAnalyzer, setOf("the", "of", "a"), ignoreCase = true)

        // Trailing "the" without trailing whitespace is preserved so autocomplete can complete "the...".
        val noTrailingSep = analyzer.tokenize("s", "find the")
        assertEquals(listOf("find", "the"), noTrailingSep.map { it.term })
        assertEquals(listOf(0, 1), noTrailingSep.map { it.position })

        // Trailing space after "the" means the user moved past it -> filter removes "the".
        val withTrailingSep = analyzer.tokenize("s", "find the ")
        assertEquals(listOf("find"), withTrailingSep.map { it.term })

        // Internal stopwords are removed while keeping downstream positions intact.
        val internalStop = analyzer.tokenize("s", "find the popsicle")
        assertEquals(listOf("find", "popsicle"), internalStop.map { it.term })
        assertEquals(listOf(0, 2), internalStop.map { it.position })

        // Direct Token list filtering.
        val directTokens = WhitespaceAnalyzer.tokenize("s", "The River Of The")
        val filtered = filter.filter(directTokens, "The River Of The".length)
        assertEquals(listOf("River", "The"), filtered.map { it.term })
        assertEquals(listOf(1, 3), filtered.map { it.position })
    }

    @Test
    fun completionAnalyzerAndFieldsValidateAndExpandGraphs() {
        assertFailsWith<IllegalArgumentException> { CompletionAnalyzer(StandardAnalyzer, maxGraphExpansions = 0) }
        assertFailsWith<IllegalArgumentException> { SuggestField("", "hello", 1) }
        assertFailsWith<IllegalArgumentException> { SuggestField("s", "", 1) }
        assertFailsWith<IllegalArgumentException> { SuggestField("s", "hello", -1) }
        assertFailsWith<IllegalArgumentException> { SuggestField("s", "bad\u001Fterm", 1) }
        assertFailsWith<IllegalArgumentException> { SuggestField("s", "bad\u001Eterm", 1) }
        assertFailsWith<IllegalArgumentException> { ContextSuggestField("s", "ok", 1, "") }
        assertFailsWith<IllegalArgumentException> { ContextSuggestField("s", "ok", 1, "bad\u001Dctx") }

        val synonymAnalyzer = Analyzer { _, text ->
            if (text == "fast car") {
                listOf(
                    Token("fast", position = 0, startOffset = 0, endOffset = 4),
                    Token("quick", position = 0, startOffset = 0, endOffset = 4),
                    Token("car", position = 1, startOffset = 5, endOffset = 8),
                )
            } else {
                StandardAnalyzer.tokenize("", text)
            }
        }
        val completionSep = CompletionAnalyzer(synonymAnalyzer, preserveSep = true, preservePositionIncrements = true)
        assertEquals(
            listOf("fast\u001Fcar", "quick\u001Fcar"),
            completionSep.toCompletionStrings("s", "fast car"),
        )
        val completionNoSep = CompletionAnalyzer(synonymAnalyzer, preserveSep = false, preservePositionIncrements = false)
        assertEquals(
            listOf("fastcar", "quickcar"),
            completionNoSep.toCompletionStrings("s", "fast car"),
        )
    }

    @Test
    fun suggestIndexSearcherSupportsPrefixFuzzyRegexContextDedupAndDelete() {
        val ca = CompletionAnalyzer(StandardAnalyzer)
        val searcher = SuggestIndexSearcher(ca)

        val d0 = searcher.addDocument(
            ContextSuggestField("suggest", "suggest field guide", 10, "docs", "lucene/suggest"),
        )
        val d1 = searcher.addDocument(
            ContextSuggestField("suggest", "suggester benchmark", 15, "lucene/core"),
        )
        val d2 = searcher.addDocument(
            ContextSuggestField("suggest", "suggest field guide", 4, "docs"),
        )
        val d3 = searcher.addDocument(
            SuggestField("suggest", "suggestive syntax", 8),
        )
        assertEquals(4, searcher.maxDoc)
        assertEquals(4, searcher.numDocs)

        // Prefix query with skipDuplicates = true merges duplicate surface keys taking top score.
        val prefixAll = searcher.suggest(PrefixCompletionQuery(ca, "suggest", "suggest"), num = 10, skipDuplicates = false)
        assertEquals(
            listOf(
                "suggester benchmark",
                "suggest field guide",
                "suggest field guide",
                "suggestive syntax",
                "suggest field guide",
            ),
            prefixAll.scoreLookupDocs.map { it.key },
        )

        val prefixDedup = searcher.suggest(PrefixCompletionQuery(ca, "suggest", "suggest"), num = 10, skipDuplicates = true)
        assertEquals(listOf("suggester benchmark", "suggest field guide", "suggestive syntax"), prefixDedup.scoreLookupDocs.map { it.key })

        // Doc filter predicate excludes doc d1.
        val filtered = searcher.suggest(
            PrefixCompletionQuery(ca, "suggest", "suggest", filter = { it != d1 }),
            num = 5,
            skipDuplicates = true,
        )
        assertEquals(listOf("suggest field guide", "suggestive syntax"), filtered.scoreLookupDocs.map { it.key })

        // Fuzzy query tolerating typo ("suggset" -> "suggest..." via transposition).
        val fuzzy = searcher.suggest(
            FuzzyCompletionQuery(ca, "suggest", "suggset", maxEdits = 1, transpositions = true),
            num = 10,
            skipDuplicates = true,
        )
        assertTrue("suggester benchmark" in fuzzy.scoreLookupDocs.map { it.key })
        assertTrue("suggest field guide" in fuzzy.scoreLookupDocs.map { it.key })

        // Regex query matching prefix ending with "ter".
        val regex = searcher.suggest(
            RegexCompletionQuery("suggest", "sug.*ter"),
            num = 5,
        )
        assertEquals(listOf("suggester benchmark"), regex.scoreLookupDocs.map { it.key })

        // Context query boosting + prefix context match + non-context SuggestField fallback.
        val ctxQuery = ContextQuery(PrefixCompletionQuery(ca, "suggest", "suggest"))
            .addContext("docs", boost = 3f, exact = true)
            .addContext("lucene", boost = 1f, exact = false)
        val ctxHits = searcher.suggest(ctxQuery, num = 10, skipDuplicates = true)
        assertEquals("suggest field guide", ctxHits.scoreLookupDocs[0].key)
        assertEquals(30f, ctxHits.scoreLookupDocs[0].score)
        assertEquals("docs", ctxHits.scoreLookupDocs[0].context)

        // Delete document and verify excluded from results.
        assertTrue(searcher.deleteDocument(d0))
        assertFalse(searcher.deleteDocument(d0))
        assertEquals(3, searcher.numDocs)
        val afterDelete = searcher.suggest(
            ContextQuery(PrefixCompletionQuery(ca, "suggest", "suggest")).addContext("docs", 3f, true),
            num = 10,
            skipDuplicates = true,
        )
        assertEquals(listOf(d2, d3), afterDelete.scoreLookupDocs.map { it.doc })
        assertNull(afterDelete.scoreLookupDocs.first { it.doc == d3 }.context)

        // TopSuggestDocs.merge combines shard results cleanly.
        val shardA = TopSuggestDocs(1L, listOf(TopSuggestDocs.SuggestScoreDoc(d1, "suggester benchmark", null, 15f)))
        val shardB = TopSuggestDocs(1L, listOf(TopSuggestDocs.SuggestScoreDoc(d2, "suggest field guide", "docs", 20f)))
        val merged = TopSuggestDocs.merge(2, listOf(shardA, shardB))
        assertEquals(listOf("suggest field guide", "suggester benchmark"), merged.scoreLookupDocs.map { it.key })
    }
}
