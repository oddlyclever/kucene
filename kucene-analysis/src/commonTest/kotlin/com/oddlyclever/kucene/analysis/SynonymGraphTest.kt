package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SynonymGraphTest {

    @Test
    fun solrParserBuildsRulesAndRejectsMalformedInput() {
        val rules = """
            # Comment line
            
            wifi, wi fi, wireless network
            new york city, nyc => new york
            a\,b => ab
        """.trimIndent()

        val map = SynonymMap.SolrSynonymParser(dedup = true, expand = true, analyzer = WhitespaceAnalyzer).parse(rules)
        assertEquals(3, map.maxHorizontalContext)

        assertFailsWith<IllegalArgumentException> {
            SynonymMap.SolrSynonymParser().parse("a => b => c")
        }
    }

    @Test
    fun synonymGraphFilterExpandsMultiWordGraphsAndOffsets() {
        val map = SynonymMap.SolrSynonymParser(dedup = true, expand = true, analyzer = WhitespaceAnalyzer)
            .parse("wifi, wireless network")

        val chain = AnalyzerChain(WhitespaceAnalyzer, SynonymGraphFilter(map))
        val tokens = chain.tokenize("", "fast wifi router")

        // "fast" (pos 0, len 1), "wireless" (pos 1, len 1), "wifi" (pos 1, len 2),
        // "network" (pos 2, len 1), "router" (pos 3, len 1)
        assertEquals(listOf("fast", "wireless", "wifi", "network", "router"), tokens.map { it.term })
        assertEquals(listOf(0, 1, 1, 2, 3), tokens.map { it.position })
        assertEquals(listOf(1, 1, 2, 1, 1), tokens.map { it.positionLength })
        assertEquals(listOf(0, 5, 5, 5, 10), tokens.map { it.startOffset })
        assertEquals(listOf(4, 9, 9, 9, 16), tokens.map { it.endOffset })
    }

    @Test
    fun flattenGraphFilterLinearizesSidePathsAndPreservesMonotonicOffsets() {
        val map = SynonymMap.SolrSynonymParser(dedup = true, expand = true, analyzer = WhitespaceAnalyzer)
            .parse(
                """
                wifi, wireless network
                domain name system, dns
                """.trimIndent(),
            )

        val graphChain = AnalyzerChain(WhitespaceAnalyzer, SynonymGraphFilter(map), FlattenGraphFilter())
        val flattened = graphChain.tokenize("", "wifi domain name system")
        assertTrue(flattened.isNotEmpty())

        var prevStart = -1
        for (tok in flattened) {
            assertTrue(tok.startOffset >= prevStart, "Offsets went backwards at $tok")
            assertTrue(tok.endOffset >= tok.startOffset)
            prevStart = tok.startOffset
        }
        assertTrue(flattened.any { it.term == "dns" })
        assertTrue(flattened.any { it.term == "wireless" })
        assertTrue(flattened.any { it.term == "network" })
    }

    @Test
    fun synonymGraphFilterGreedyLongestMatchAndIgnoreCase() {
        val map = SynonymMap.SolrSynonymParser(dedup = true, expand = false, analyzer = WhitespaceAnalyzer)
            .parse(
                """
                a b => x
                a b c => y
                b c => z
                """.trimIndent(),
            )

        val csChain = AnalyzerChain(WhitespaceAnalyzer, SynonymGraphFilter(map, ignoreCase = false))
        assertEquals(listOf("y", "d"), csChain.tokenize("", "a b c d").map { it.term })
        assertEquals(listOf("x", "d"), csChain.tokenize("", "a b d").map { it.term })
        assertEquals(listOf("A", "B", "d"), csChain.tokenize("", "A B d").map { it.term })

        val ciChain = AnalyzerChain(WhitespaceAnalyzer, SynonymGraphFilter(map, ignoreCase = true))
        assertEquals(listOf("y", "d"), ciChain.tokenize("", "A B C d").map { it.term })
    }

    @Test
    fun flattenGraphFilterHandlesHolesAfterGraph() {
        val map = SynonymMap.SolrSynonymParser(dedup = true, expand = true, analyzer = WhitespaceAnalyzer)
            .parse("guinea pig, cavy")

        val tokens = AnalyzerChain(
            WhitespaceAnalyzer,
            SynonymGraphFilter(map),
            StopFilter(setOf("and")),
            FlattenGraphFilter(),
        ).tokenize("", "guinea pig and cat")

        assertEquals(listOf("cavy", "guinea", "pig", "cat"), tokens.map { it.term })
        assertEquals(listOf(0, 0, 1, 3), tokens.map { it.position })
    }

    @Test
    fun flattenGraphFilterOnEmptyInputReturnsEmpty() {
        assertEquals(emptyList<Token>(), FlattenGraphFilter().filter(emptyList()))
    }
}
