package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CharFiltersAndGraphFiltersTest {
    @Test
    fun mappingAndPatternReplaceCharFiltersTrackOffsets() {
        val normMap = NormalizeCharMap.Builder()
            .add("ph", "f")
            .add("aaa", "X")
            .add("aa", "Y")
            .add("ö", "oe")
            .build()
        val mapping = MappingCharFilter(normMap)
        val mapped = mapping.filter("phone aaab ö")
        assertEquals("fone Xb oe", mapped.text)
        assertEquals(0, mapped.correctOffset(0))
        assertEquals(5, mapped.correctOffset(4))

        assertFailsWith<IllegalArgumentException> { NormalizeCharMap.Builder().add("", "x") }
        assertFailsWith<IllegalArgumentException> { NormalizeCharMap.Builder().add("a", "1").add("a", "2") }

        val patternFilter = PatternReplaceCharFilter("""(\d+)-(\d+)""", "$1_$2")
        val replaced = patternFilter.filter("id 123-456 ok")
        assertEquals("id 123_456 ok", replaced.text)

        val chain = AnalyzerChain(
            charFilters = listOf(mapping),
            base = Uax29StandardTokenizer,
            LowerCaseFilter,
        )
        val raw = "phone aaab schön"
        val tokens = chain.tokenize("body", raw)
        assertEquals(listOf("fone", "xb", "schoen"), tokens.map { it.term })
        assertEquals(0, tokens[0].startOffset)
        assertEquals(5, tokens[0].endOffset)
        assertEquals("phone", raw.substring(tokens[0].startOffset, tokens[0].endOffset))
    }

    @Test
    fun htmlStripCharFilterStripsConstructsAndPreservesOffsets() {
        val html = "<p>Hello <b>&amp;world</b> &quot;ok&quot;<!-- c --> &copy;&#x1F600;</p><script>alert(1)</script>tail"
        val chain = AnalyzerChain(
            charFilters = listOf(HTMLStripCharFilter()),
            base = WhitespaceAnalyzer,
        )
        val tokens = chain.tokenize("body", html)
        assertEquals(listOf("Hello", "&world", "\"ok\"", "©😀", "tail"), tokens.map { it.term })
        assertEquals("Hello", html.substring(tokens[0].startOffset, tokens[0].endOffset))
        assertEquals("tail", html.substring(tokens[4].startOffset, tokens[4].endOffset))

        val escaped = HTMLStripCharFilter(escapedTags = setOf("b", "br")).filter("<a>x</a><b>y</b><br/>")
        assertEquals("x<b>y</b><br/>", escaped.text)

        val cdata = HTMLStripCharFilter().filter("pre <![CDATA[<b>raw</b>]]> post")
        assertEquals("pre <b>raw</b> post", cdata.text)
    }

    @Test
    fun wordDelimiterGraphFilterSplitsCatenatesAndFlattensCleanly() {
        val wdgf = WordDelimiterGraphFilter(
            configurationFlags = WordDelimiterGraphFilter.DEFAULT_CONFIGURATION_FLAGS or
                WordDelimiterGraphFilter.CATENATE_WORDS or
                WordDelimiterGraphFilter.PRESERVE_ORIGINAL,
            protectedWords = setOf("iOS-18"),
        )
        val tokens = wdgf.filter(
            listOf(
                Token("PowerShot-2000", 0, 0, 14),
                Token("O'Neil's", 1, 15, 23),
                Token("iOS-18", 2, 24, 30),
            ),
        )
        assertEquals(
            listOf("PowerShot-2000", "PowerShot", "Power", "Shot", "2000", "O'Neil's", "ONeil", "O", "Neil", "iOS-18"),
            tokens.map { it.term },
        )
        val flattened = FlattenGraphFilter().filter(tokens)
        assertEquals(tokens.map { it.term }, flattened.map { it.term })
    }

    @Test
    fun shingleFilterConstructsUnigramsShinglesAndGapFillers() {
        val baseTokens = listOf(
            Token("please", 0, 0, 6),
            Token("divide", 1, 7, 13),
            Token("sentence", 3, 19, 27),
        )
        val bigramOnly = ShingleFilter(
            minShingleSize = 2,
            maxShingleSize = 2,
            outputUnigrams = false,
            tokenSeparator = "_",
        )
        val out = bigramOnly.filter(baseTokens)
        assertEquals(
            listOf(
                Token("please_divide", 0, 0, 13, positionLength = 1),
                Token("divide__", 1, 7, 19, positionLength = 1),
                Token("__sentence", 2, 19, 27, positionLength = 1),
            ),
            out,
        )

        val singleIfNone = ShingleFilter(
            minShingleSize = 2,
            maxShingleSize = 3,
            outputUnigrams = false,
            outputUnigramsIfNoShingles = true,
        )
        assertEquals(
            listOf(Token("solo", 0, 0, 4, positionLength = 1)),
            singleIfNone.filter(listOf(Token("solo", 0, 0, 4))),
        )
        assertEquals(emptyList(), singleIfNone.filter(emptyList()))
    }
}
