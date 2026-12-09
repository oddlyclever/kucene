package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.Analyzer as KuceneAnalyzer
import com.oddlyclever.kucene.Token as KuceneToken
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.search.suggest.InputIterator
import org.apache.lucene.search.suggest.analyzing.AnalyzingInfixSuggester as LuceneAnalyzingInfixSuggester
import org.apache.lucene.search.suggest.analyzing.AnalyzingSuggester as LuceneAnalyzingSuggester
import org.apache.lucene.search.suggest.analyzing.FuzzySuggester as LuceneFuzzySuggester
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef as LuceneBytesRef
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneSuggestersParityTest {

    private val whitespaceKuceneAnalyzer = KuceneAnalyzer { _, text ->
        val out = ArrayList<KuceneToken>()
        var i = 0
        var pos = 0
        while (i < text.length) {
            while (i < text.length && text[i].isWhitespace()) i++
            if (i >= text.length) break
            val start = i
            while (i < text.length && !text[i].isWhitespace()) i++
            out.add(KuceneToken(text.substring(start, i), pos++, start, i))
        }
        out
    }

    private fun toInputIterator(entries: List<SuggestEntry>, withPayloads: Boolean, withContexts: Boolean): InputIterator {
        val iter = entries.iterator()
        return object : InputIterator {
            private var current: SuggestEntry? = null

            override fun next(): LuceneBytesRef? {
                if (!iter.hasNext()) {
                    current = null
                    return null
                }
                val e = iter.next()
                current = e
                return LuceneBytesRef(e.term)
            }

            override fun weight(): Long = current!!.weight

            override fun payload(): LuceneBytesRef {
                val p = current!!.payload ?: ByteArray(0)
                return LuceneBytesRef(p)
            }

            override fun hasPayloads(): Boolean = withPayloads

            override fun contexts(): Set<LuceneBytesRef> =
                current!!.contexts.mapTo(HashSet()) { LuceneBytesRef(it) }

            override fun hasContexts(): Boolean = withContexts
        }
    }

    @Test
    fun analyzingSuggesterMatchesLucene10() {
        val entries = listOf(
            SuggestEntry("act", 5, payload = "p0".encodeToByteArray()),
            SuggestEntry("action", 100, payload = "p1".encodeToByteArray()),
            SuggestEntry("active", 80, payload = "p2".encodeToByteArray()),
            SuggestEntry("act", 20, payload = "p3".encodeToByteArray()),
            SuggestEntry("actor", 80, payload = "p4".encodeToByteArray()),
            SuggestEntry("alpha beta", 55, payload = "p5".encodeToByteArray()),
            SuggestEntry("alphabet", 45, payload = "p6".encodeToByteArray()),
            SuggestEntry("Zoo Keeper", 12, payload = "p7".encodeToByteArray()),
            SuggestEntry("zoo keeping", 22, payload = "p8".encodeToByteArray()),
        )

        val queries = listOf("a", "act", "al", "alpha", "alpha ", "zoo", "missing", "")

        for (exactFirst in listOf(true, false)) {
            for (preserveSep in listOf(true, false)) {
                val options =
                    (if (exactFirst) LuceneAnalyzingSuggester.EXACT_FIRST else 0) or
                        (if (preserveSep) LuceneAnalyzingSuggester.PRESERVE_SEP else 0)
                val tempDir = Files.createTempDirectory("kucene-suggest-test")
                try {
                    val luceneDir = org.apache.lucene.store.FSDirectory.open(tempDir)
                    val luceneSuggester = LuceneAnalyzingSuggester(
                        luceneDir,
                        "test",
                        LuceneStandardAnalyzer(),
                        LuceneStandardAnalyzer(),
                        options,
                        256,
                        -1,
                        true,
                    )
                    luceneSuggester.build(toInputIterator(entries, withPayloads = true, withContexts = false))

                    val kuceneSuggester = AnalyzingSuggester(
                        exactFirst = exactFirst,
                        preserveSep = preserveSep,
                    )
                    kuceneSuggester.build(entries)

                    for (q in queries) {
                        val expected = luceneSuggester.lookup(q, false, 5)
                        val actual = kuceneSuggester.lookup(q, 5)
                        assertEquals(expected.size, actual.size, "Size mismatch for q='$q' exactFirst=$exactFirst preserveSep=$preserveSep")
                        for (i in expected.indices) {
                            assertEquals(expected[i].key.toString(), actual[i].key, "Key mismatch at $i for q='$q'")
                            assertEquals(expected[i].value, actual[i].weight, "Weight mismatch at $i for q='$q'")
                            assertContentEquals(
                                expected[i].payload?.bytes?.copyOfRange(expected[i].payload.offset, expected[i].payload.offset + expected[i].payload.length),
                                actual[i].payload,
                                "Payload mismatch at $i for q='$q'",
                            )
                        }
                    }
                    luceneDir.close()
                } finally {
                    tempDir.toFile().deleteRecursively()
                }
            }
        }
    }

    @Test
    fun fuzzySuggesterMatchesLucene10() {
        val entries = listOf(
            SuggestEntry("apple", 60),
            SuggestEntry("apply", 50),
            SuggestEntry("apricot", 40),
            SuggestEntry("banana", 70),
            SuggestEntry("search", 90),
            SuggestEntry("season", 35),
            SuggestEntry("caf\u00E9", 55),
            SuggestEntry("cafe", 45),
            SuggestEntry("caffeine", 30),
        )

        val configs = listOf(
            // (maxEdits, transpositions, nonFuzzyPrefix, minFuzzyLength, unicodeAware, queries)
            FuzzyConfig(1, true, 1, 3, false, listOf("ap", "apl", "aple", "saerch", "seasn", "banxna", "missing")),
            FuzzyConfig(1, false, 1, 3, false, listOf("aple", "saerch", "seasn", "search")),
            FuzzyConfig(2, true, 1, 3, false, listOf("axxle", "sxarch", "banxxa")),
            FuzzyConfig(1, true, 1, 3, true, listOf("caf", "cafx", "caffxine")),
        )

        for (cfg in configs) {
            val tempDir = Files.createTempDirectory("kucene-fuzzy-test")
            try {
                val luceneDir = org.apache.lucene.store.FSDirectory.open(tempDir)
                val luceneFuzzy = LuceneFuzzySuggester(
                    luceneDir,
                    "fuzzy",
                    LuceneStandardAnalyzer(),
                    LuceneStandardAnalyzer(),
                    LuceneAnalyzingSuggester.EXACT_FIRST or LuceneAnalyzingSuggester.PRESERVE_SEP,
                    256,
                    -1,
                    true,
                    cfg.maxEdits,
                    cfg.transpositions,
                    cfg.nonFuzzyPrefix,
                    cfg.minFuzzyLength,
                    cfg.unicodeAware,
                )
                luceneFuzzy.build(toInputIterator(entries, withPayloads = false, withContexts = false))

                val kuceneFuzzy = FuzzySuggester(
                    maxEdits = cfg.maxEdits,
                    transpositions = cfg.transpositions,
                    nonFuzzyPrefix = cfg.nonFuzzyPrefix,
                    minFuzzyLength = cfg.minFuzzyLength,
                    unicodeAware = cfg.unicodeAware,
                )
                kuceneFuzzy.build(entries)

                for (q in cfg.queries) {
                    val expected = luceneFuzzy.lookup(q, false, 5)
                    val actual = kuceneFuzzy.lookup(q, 5)
                    assertEquals(expected.map { it.key.toString() }, actual.map { it.key }, "Keys mismatch for q='$q' cfg=$cfg")
                    assertEquals(expected.map { it.value }, actual.map { it.weight }, "Weights mismatch for q='$q' cfg=$cfg")
                }
                luceneDir.close()
            } finally {
                tempDir.toFile().deleteRecursively()
            }
        }
    }

    @Test
    fun analyzingInfixSuggesterMatchesLucene10() {
        val entries = listOf(
            SuggestEntry("Lucene Core Search", 50, payload = "p1".encodeToByteArray(), contexts = setOf("docs", "api")),
            SuggestEntry("Search Engine Cookbook", 80, payload = "p2".encodeToByteArray(), contexts = setOf("books")),
            SuggestEntry("Fast Prefix Matching", 40, payload = "p3".encodeToByteArray(), contexts = setOf("docs")),
            SuggestEntry("Search Highlight Guide", 90, payload = "p4".encodeToByteArray(), contexts = setOf("docs")),
            SuggestEntry("Quick Start Overview", 30, payload = "p5".encodeToByteArray(), contexts = setOf("guides")),
        )

        val dir = ByteBuffersDirectory()
        val luceneInfix = LuceneAnalyzingInfixSuggester(
            dir,
            LuceneStandardAnalyzer(),
            LuceneStandardAnalyzer(),
            4,
            true,
            true,
            true,
            true,
        )
        luceneInfix.build(toInputIterator(entries, withPayloads = true, withContexts = true))

        val kuceneInfix = AnalyzingInfixSuggester()
        kuceneInfix.build(entries)

        val cases = listOf(
            Triple("sea", null as Set<String>?, true),
            Triple("sea ", null, true),
            Triple("search", setOf("docs"), true),
            Triple("lucene sea", setOf("docs", "books"), true),
            Triple("fast guide", null, false),
            Triple("", setOf("docs"), true),
        )

        for ((q, ctx, allReq) in cases) {
            val luceneCtx = ctx?.mapTo(HashSet()) { LuceneBytesRef(it) }
            val expected = luceneInfix.lookup(q, luceneCtx, 5, allReq, true)
            val actual = kuceneInfix.lookup(q, 5, contexts = ctx, allTermsRequired = allReq, doHighlight = true)
            assertEquals(expected.size, actual.size, "Size mismatch for q='$q' ctx=$ctx allReq=$allReq")
            for (i in expected.indices) {
                assertEquals(expected[i].key.toString(), actual[i].key)
                assertEquals(expected[i].value, actual[i].weight)
                assertEquals(expected[i].highlightKey?.toString(), actual[i].highlightKey)
                assertEquals(
                    expected[i].contexts?.mapTo(HashSet()) { it.utf8ToString() },
                    actual[i].contexts,
                )
            }
        }
        luceneInfix.close()
        dir.close()

        // Also check whitespace-analyzer case sensitivity parity
        val wsDir = ByteBuffersDirectory()
        val wsLucene = LuceneAnalyzingInfixSuggester(wsDir, LuceneWhitespaceAnalyzer())
        val wsEntries = listOf(SuggestEntry("CamelCase Term", 25))
        wsLucene.build(toInputIterator(wsEntries, withPayloads = false, withContexts = false))
        val wsKucene = AnalyzingInfixSuggester(whitespaceKuceneAnalyzer)
        wsKucene.build(wsEntries)
        val e = wsLucene.lookup("Cam", false, 5)
        val a = wsKucene.lookup("Cam", 5)
        assertEquals(e.map { it.highlightKey?.toString() }, a.map { it.highlightKey })
        wsLucene.close()
        wsDir.close()
    }

    private data class FuzzyConfig(
        val maxEdits: Int,
        val transpositions: Boolean,
        val nonFuzzyPrefix: Int,
        val minFuzzyLength: Int,
        val unicodeAware: Boolean,
        val queries: List<String>,
    )
}
