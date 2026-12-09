package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.EnglishAnalyzer
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SuggestersTest {

    @Test
    fun analyzingSuggesterPrefixWeightAndTieBreak() {
        val suggester = AnalyzingSuggester()
        suggester.build(
            listOf(
                SuggestEntry("apple", 10),
                SuggestEntry("application", 50),
                SuggestEntry("apply", 30),
                SuggestEntry("apricot", 30),
                SuggestEntry("banana", 100),
            ),
        )
        assertEquals(5L, suggester.count)

        val results = suggester.lookup("app", 3)
        assertEquals(listOf("application", "apply", "apple"), results.map { it.key })
        assertEquals(listOf(50L, 30L, 10L), results.map { it.weight })

        // Tie break by analyzed form ("apply" < "apricot")
        val tied = suggester.lookup("ap", 5)
        assertEquals(listOf("application", "apply", "apricot", "apple"), tied.map { it.key })

        assertTrue(suggester.lookup("", 5).isEmpty())
    }

    @Test
    fun analyzingSuggesterExactFirstAndDuplicates() {
        val exactFirstOn = AnalyzingSuggester(exactFirst = true)
        val entries = listOf(
            SuggestEntry("act", 5),
            SuggestEntry("action", 100),
            SuggestEntry("active", 80),
            SuggestEntry("act", 20), // duplicate surface form; highest weight should win
        )
        exactFirstOn.build(entries)

        val rOn = exactFirstOn.lookup("act", 3)
        assertEquals(listOf("act", "action", "active"), rOn.map { it.key })
        assertEquals(listOf(20L, 100L, 80L), rOn.map { it.weight })

        val exactFirstOff = AnalyzingSuggester(exactFirst = false)
        exactFirstOff.build(entries)
        val rOff = exactFirstOff.lookup("act", 3)
        assertEquals(listOf("action", "active", "act"), rOff.map { it.key })
    }

    @Test
    fun analyzingSuggesterPreserveSepAndPositionIncrements() {
        val entries = listOf(
            SuggestEntry("The Ghost of Christmas Past", 50),
            SuggestEntry("The Ghost of Christmas Present", 40),
        )
        val stopAnalyzer = EnglishAnalyzer()

        val collapsed = AnalyzingSuggester(
            indexAnalyzer = stopAnalyzer,
            queryAnalyzer = stopAnalyzer,
            exactFirst = false,
            preserveSep = true,
            preservePositionIncrements = false,
        )
        collapsed.build(entries)
        assertEquals(2, collapsed.lookup("ghost chr", 5).size)

        val preserved = AnalyzingSuggester(
            indexAnalyzer = stopAnalyzer,
            queryAnalyzer = stopAnalyzer,
            exactFirst = false,
            preserveSep = true,
            preservePositionIncrements = true,
        )
        preserved.build(entries)
        assertEquals(0, preserved.lookup("ghost chr", 5).size)

        val noSep = AnalyzingSuggester(preserveSep = false)
        noSep.build(listOf(SuggestEntry("new york", 20), SuggestEntry("newest", 10)))
        assertEquals(listOf("new york", "newest"), noSep.lookup("new", 5).map { it.key })
        assertEquals(listOf("new york"), noSep.lookup("newy", 5).map { it.key })
    }

    @Test
    fun analyzingSuggesterPayloadsAndStoreLoadRoundTrip() {
        val suggester = AnalyzingSuggester()
        suggester.build(
            listOf(
                SuggestEntry("alpha", 10, payload = byteArrayOf(1, 2, 3)),
                SuggestEntry("alpine", 20, payload = byteArrayOf(4, 5)),
            ),
        )

        val out = ByteArrayDataOutput()
        assertTrue(suggester.store(out))

        val restored = AnalyzingSuggester()
        assertTrue(restored.load(ByteArrayDataInput(out.toByteArray())))

        val results = restored.lookup("alp", 5)
        assertEquals(listOf("alpine", "alpha"), results.map { it.key })
        assertContentEquals(byteArrayOf(4, 5), results[0].payload)
        assertContentEquals(byteArrayOf(1, 2, 3), results[1].payload)
    }

    @Test
    fun analyzingSuggesterMaxSurfaceFormsAndReservedChars() {
        val suggester = AnalyzingSuggester(maxSurfaceFormsPerAnalyzedForm = 2, exactFirst = false)
        suggester.build(
            listOf(
                SuggestEntry("Foo", 10),
                SuggestEntry("foo", 30),
                SuggestEntry("FOO", 20),
            ),
        )
        val res = suggester.lookup("foo", 5)
        assertEquals(listOf("foo", "FOO"), res.map { it.key })
        assertEquals(listOf(30L, 20L), res.map { it.weight })

        assertFailsWith<IllegalArgumentException> {
            suggester.lookup("foo\u001Fbar", 5)
        }
    }

    @Test
    fun fuzzySuggesterEditsTranspositionsAndUnicode() {
        val fuzzy = FuzzySuggester(
            maxEdits = 1,
            transpositions = true,
            nonFuzzyPrefix = 1,
            minFuzzyLength = 3,
        )
        fuzzy.build(
            listOf(
                SuggestEntry("search", 40, payload = byteArrayOf(7)),
                SuggestEntry("season", 30, payload = byteArrayOf(8)),
                SuggestEntry("serach", 10, payload = byteArrayOf(9)),
            ),
        )

        // Transposition "saerch" -> "search"
        val res = fuzzy.lookup("saerch", 5)
        assertTrue(res.any { it.key == "search" && it.payload?.contentEquals(byteArrayOf(7)) == true })

        val noTransp = FuzzySuggester(
            maxEdits = 1,
            transpositions = false,
            nonFuzzyPrefix = 1,
            minFuzzyLength = 3,
        )
        noTransp.build(listOf(SuggestEntry("search", 40)))
        assertTrue(noTransp.lookup("saerch", 5).isEmpty())

        // Min fuzzy length blocks edits on short input ("sx" len 2 < 3)
        assertTrue(fuzzy.lookup("sx", 5).isEmpty())

        // Unicode-aware edit count (1 code point substitution vs multi-byte UTF-8)
        val unicodeFuzzy = FuzzySuggester(
            maxEdits = 1,
            transpositions = true,
            nonFuzzyPrefix = 1,
            minFuzzyLength = 3,
            unicodeAware = true,
        )
        unicodeFuzzy.build(
            listOf(
                SuggestEntry("caf\u00E9s", 50),
                SuggestEntry("cafes", 40),
            ),
        )
        // "cafxs" -> 1 code point edit from both "caf\u00E9s" and "cafes"
        val unicodeResults = unicodeFuzzy.lookup("cafxs", 5)
        assertEquals(listOf("caf\u00E9s", "cafes"), unicodeResults.map { it.key })
    }

    @Test
    fun analyzingInfixSuggesterInfixHighlightContextAndAdd() {
        val suggester = AnalyzingInfixSuggester()
        suggester.build(
            listOf(
                SuggestEntry("Lucene Core Search", 50, payload = byteArrayOf(1), contexts = setOf("docs", "api")),
                SuggestEntry("Search Engine Cookbook", 80, payload = byteArrayOf(2), contexts = setOf("books")),
                SuggestEntry("Fast Prefix Matching", 40, payload = byteArrayOf(3), contexts = setOf("docs")),
            ),
        )
        suggester.add(
            SuggestEntry("Search Highlight Guide", 90, payload = byteArrayOf(4), contexts = setOf("docs")),
        )
        assertEquals(4L, suggester.count)

        // Prefix match highlights prefix only
        val seaResults = suggester.lookup("sea", 5)
        assertEquals(
            listOf("Search Highlight Guide", "Search Engine Cookbook", "Lucene Core Search"),
            seaResults.map { it.key },
        )
        assertEquals("<b>Sea</b>rch Highlight Guide", seaResults[0].highlightKey)
        assertEquals("Lucene Core <b>Sea</b>rch", seaResults[2].highlightKey)

        // Trailing space makes last token exact ("sea " does NOT match "search")
        assertTrue(suggester.lookup("sea ", 5).isEmpty())

        // Exact multi-token whole match + context filter
        val docsOnly = suggester.lookup("lucene sea", 5, contexts = setOf("docs"))
        assertEquals(listOf("Lucene Core Search"), docsOnly.map { it.key })
        assertEquals("<b>Lucene</b> Core <b>Sea</b>rch", docsOnly[0].highlightKey)
        assertContentEquals(byteArrayOf(1), docsOnly[0].payload)
        assertEquals(setOf("docs", "api"), docsOnly[0].contexts)

        // OR matching when allTermsRequired = false
        val anyMatch = suggester.lookup("fast guide", 5, allTermsRequired = false, doHighlight = false)
        assertEquals(listOf("Search Highlight Guide", "Fast Prefix Matching"), anyMatch.map { it.key })
        assertEquals(null, anyMatch[0].highlightKey)
    }

    @Test
    fun analyzingSuggesterGraphAnalyzerPaths() {
        val synAnalyzer = Analyzer { _, text ->
            val words = text.lowercase().split(' ').filter { it.isNotEmpty() }
            val out = ArrayList<Token>()
            var pos = 0
            var offset = 0
            for (w in words) {
                val idx = text.indexOf(w, startIndex = offset, ignoreCase = true)
                out.add(Token(w, pos, idx, idx + w.length))
                if (w == "wifi") {
                    out.add(Token("wireless", pos, idx, idx + w.length))
                }
                offset = idx + w.length
                pos++
            }
            out
        }

        val suggester = AnalyzingSuggester(
            indexAnalyzer = synAnalyzer,
            queryAnalyzer = Analyzer { _, text ->
                text.lowercase().split(' ').filter { it.isNotEmpty() }.mapIndexed { i, w ->
                    Token(w, i, 0, w.length)
                }
            },
        )
        suggester.build(listOf(SuggestEntry("wifi router", 25)))
        assertEquals(listOf("wifi router"), suggester.lookup("wirele", 5).map { it.key })
    }
}
