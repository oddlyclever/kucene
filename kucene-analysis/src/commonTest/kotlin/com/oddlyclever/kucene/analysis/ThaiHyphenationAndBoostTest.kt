package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ThaiHyphenationAndBoostTest {

    @Test
    fun thaiCharFilterNormalizesAndMapsOffsets() {
        // ZWSP removal + double Sara E -> Sara Ae + decomposed Sara Am + tone swap + Lakkhangyao
        val raw = "\u0E40\u0E40\u0E01\u200B\u0E02\u0E4D\u0E48\u0E32\u0E14\u0E48\u0E35\u0E45"
        val filtered = ThaiCharFilter.filter(raw)
        assertEquals("\u0E41\u0E01\u0E02\u0E48\u0E33\u0E14\u0E35\u0E48\u0E32", filtered.text)
        // Beginning offset unchanged, end offset maps back to raw.length.
        assertEquals(0, filtered.correctOffset(0))
        assertEquals(raw.length, filtered.correctOffset(filtered.text.length))

        // Ru / Lu preserve Lakkhangyao.
        assertEquals("\u0E24\u0E45", ThaiCharFilter.filter("\u0E24\u0E45").text)
    }

    @Test
    fun thaiNormalizerRepeatFilterAndCustomAnalyzerWorkTogether() {
        val norm = ThaiNormalizer().normalize("\u0E48\u0E01\u200B\u0E40\u0E40\u0E02\u0E4D\u0E48\u0E32")
        assertEquals("\u0E01\u0E41\u0E02\u0E48\u0E33", norm)

        val analyzer = CustomAnalyzer.builder()
            .addCharFilter("thai")
            .withTokenizer("whitespace")
            .addTokenFilter("thaiNormalization")
            .addTokenFilter("thaiRepeat")
            .build()

        // Leading dangling ๆ discarded; "ดี" followed by "ๆๆ" expands to 3 copies; "มากๆ" expands to 2.
        val tokens = analyzer.tokenize("f", "\u0E46 \u0E14\u0E35 \u0E46\u0E46 \u0E21\u0E32\u0E01\u0E46")
        assertEquals(
            listOf("\u0E14\u0E35", "\u0E14\u0E35", "\u0E14\u0E35", "\u0E21\u0E32\u0E01", "\u0E21\u0E32\u0E01"),
            tokens.map { it.term },
        )
        assertEquals(listOf(0, 1, 2, 3, 4), tokens.map { it.position })
    }

    @Test
    fun hyphenationTreeAndCompoundWordFilterDecomposeCompounds() {
        val tree = HyphenationTree.fromXml(SAMPLE_HYPHEN_XML)
        val hyp = tree.hyphenate("donaudampfschiff", 1, 1)
        assertNotNull(hyp)
        assertNull(tree.hyphenate("ab", 1, 1))

        val dict = setOf("donau", "dampf", "schiff", "fahrt", "gesellschaft")
        val input = WhitespaceAnalyzer.tokenize("f", "donaudampfschiff")

        val allSubs = HyphenationCompoundWordTokenFilter(
            hyphenator = tree,
            dictionary = dict,
            minWordSize = 5,
            minSubwordSize = 2,
            maxSubwordSize = 15,
        ).filter(input)
        assertEquals(
            listOf("donaudampfschiff", "donau", "dampf", "schiff"),
            allSubs.map { it.term },
        )
        assertEquals(listOf(0, 0, 0, 0), allSubs.map { it.position })

        // No-dictionary mode emits all hyphenated subwords matching size bounds.
        val noDict = HyphenationCompoundWordTokenFilter(
            hyphenator = tree,
            dictionary = null,
            minWordSize = 5,
            minSubwordSize = 3,
            maxSubwordSize = 8,
            onlyLongestMatch = true,
        ).filter(listOf(Token("tabelle", 0, 0, 7)))
        assertEquals("tabelle", noDict[0].term)
        assertEquals(listOf("tabel", "belle"), noDict.drop(1).map { it.term })
    }

    @Test
    fun delimitedBoostTokenFilterParsesBoostAndStripsDelimiter() {
        val tokens = WhitespaceAnalyzer.tokenize("f", "foo|0.7 bar baz|2.5").map { it.toAttributed() }
        val boosted = DelimitedBoostTokenFilter('|').filter(tokens)
        assertEquals(listOf("foo", "bar", "baz"), boosted.map { it.token.term })
        assertEquals(listOf(0.7f, 1.0f, 2.5f), boosted.map { it.boost })
    }

    internal companion object {
        val SAMPLE_HYPHEN_XML = """
            <hyphenation-info>
              <classes>
                aA bB cC dD eE fF gG hH iI jJ kK lL mM nN oO pP qQ rR sS tT uU vV wW xX yY zZ
              </classes>
              <exceptions>
                ta-bel-le
              </exceptions>
              <patterns>
                .do1n
                au3da
                pf3sch
                1sch
                fa1h
                rt3ge
                ll3s
              </patterns>
            </hyphenation-info>
        """.trimIndent()
    }
}
