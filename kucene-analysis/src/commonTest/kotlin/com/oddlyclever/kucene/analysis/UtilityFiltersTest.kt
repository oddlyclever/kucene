package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class UtilityFiltersTest {
    @Test
    fun perFieldAndPatternAnalyzersAndReplaceWork() {
        val wrapper = PerFieldAnalyzerWrapper(
            defaultAnalyzer = WhitespaceAnalyzer,
            fieldAnalyzers = mapOf(
                "code" to PatternTokenizer(Regex("[^a-zA-Z0-9]+")),
                "tags" to KeywordAnalyzer,
            ),
        )
        assertEquals(listOf("foo", "bar", "baz"), wrapper.tokenize("code", "foo::bar/baz").map { it.term })
        assertEquals(listOf("foo::bar/baz"), wrapper.tokenize("tags", "foo::bar/baz").map { it.term })
        assertEquals(listOf("A", "B"), wrapper.tokenize("other", "A B").map { it.term })

        val extractor = PatternTokenizer(Regex("'([^']+)'"), group = 1)
        val extracted = extractor.tokenize("f", "aaa 'bbb' 'ccc' ddd")
        assertEquals(listOf("bbb", "ccc"), extracted.map { it.term })
        assertEquals(listOf(5, 11), extracted.map { it.startOffset })
        assertEquals(listOf(8, 14), extracted.map { it.endOffset })

        val replaceAll = AnalyzerChain(
            WhitespaceAnalyzer,
            PatternReplaceFilter(Regex("\\d+"), "X", all = true),
        )
        assertEquals(listOf("aXbXc"), replaceAll.tokenize("f", "a1b23c").map { it.term })

        val replaceFirst = AnalyzerChain(
            WhitespaceAnalyzer,
            PatternReplaceFilter(Regex("\\d+"), "X", all = false),
        )
        assertEquals(listOf("aXb23c"), replaceFirst.tokenize("f", "a1b23c").map { it.term })
    }

    @Test
    fun commonGramsAndHyphenatedWordsAndDeduplicationWork() {
        val common = setOf("the", "in")
        val cg = AnalyzerChain(WhitespaceAnalyzer, CommonGramsFilter(common))
        assertEquals(
            listOf("the", "the_rain", "rain", "rain_in", "in", "in_spain", "spain", "falls"),
            cg.tokenize("f", "the rain in spain falls").map { it.term },
        )

        val cgq = AnalyzerChain(WhitespaceAnalyzer, CommonGramsQueryFilter(CommonGramsFilter(common)))
        assertEquals(
            listOf("the_rain", "rain_in", "in_spain", "spain", "falls"),
            cgq.tokenize("f", "the rain in spain falls").map { it.term },
        )
        // With common = {"the", "in"}, "of_the" is a gram and the trailing unigram "the" is dropped
        assertEquals(
            listOf("man", "of_the"),
            cgq.tokenize("f", "man of the").map { it.term },
        )
        assertEquals(
            listOf("the_end"),
            cgq.tokenize("f", "the end").map { it.term },
        )

        val hyphen = AnalyzerChain(WhitespaceAnalyzer, HyphenatedWordsFilter)
        assertEquals(
            listOf("ecofriendly", "unhyphenated", "dangling-"),
            hyphen.tokenize("f", "eco- friendly unhyphenated dangling-").map { it.term },
        )
        val joinedTok = hyphen.tokenize("f", "eco- friendly").single()
        assertEquals(0, joinedTok.startOffset)
        assertEquals(13, joinedTok.endOffset)

        val dupTokens = listOf(
            Token("alpha", position = 0, startOffset = 0, endOffset = 5),
            Token("alpha", position = 0, startOffset = 0, endOffset = 5),
            Token("alpha", position = 1, startOffset = 6, endOffset = 11),
        )
        val dedup = RemoveDuplicatesTokenFilter.filter(dupTokens)
        assertEquals(listOf("alpha", "alpha"), dedup.map { it.term })
        assertEquals(listOf(0, 1), dedup.map { it.position })
    }

    @Test
    fun limitsLengthsTrimTruncateFingerprintReverseAndScandinavianWork() {
        assertEquals(
            listOf("one", "two"),
            AnalyzerChain(WhitespaceAnalyzer, LimitTokenCountFilter(2)).tokenize("f", "one two three").map { it.term },
        )
        assertEquals(
            listOf("one", "two"),
            AnalyzerChain(WhitespaceAnalyzer, LimitTokenPositionFilter(2)).tokenize("f", "one two three").map { it.term },
        )
        assertEquals(
            listOf("one", "two"),
            AnalyzerChain(WhitespaceAnalyzer, LimitTokenOffsetFilter(4)).tokenize("f", "one two three").map { it.term },
        )
        assertFailsWith<IllegalArgumentException> { LimitTokenCountFilter(0) }
        assertFailsWith<IllegalArgumentException> { LimitTokenPositionFilter(0) }
        assertFailsWith<IllegalArgumentException> { LimitTokenOffsetFilter(-1) }

        val cp = "\uD83D\uDE00" // U+1F600 GRINNING FACE (1 code point, 2 UTF-16 chars)
        val mixed = AnalyzerChain(WhitespaceAnalyzer, LengthFilter(2, 4))
        assertEquals(listOf(cp, "ab"), mixed.tokenize("f", "a $cp ab abcde").map { it.term })

        val cpFilter = AnalyzerChain(WhitespaceAnalyzer, CodepointCountFilter(2, 3))
        assertEquals(listOf("ab", "abc"), cpFilter.tokenize("f", "a $cp ab abc abcd").map { it.term })

        assertEquals(
            listOf("keep"),
            AnalyzerChain(WhitespaceAnalyzer, KeepWordFilter(setOf("keep"))).tokenize("f", "drop keep skip").map { it.term },
        )

        val trimmed = AnalyzerChain(KeywordAnalyzer, TrimFilter).tokenize("f", "  padded  ")
        assertEquals(listOf("padded"), trimmed.map { it.term })

        assertEquals(
            listOf("${cp}a"),
            AnalyzerChain(WhitespaceAnalyzer, TruncateTokenFilter.truncateAfterCodePoints(2))
                .tokenize("f", "${cp}abc")
                .map { it.term },
        )
        assertEquals(
            listOf("ab"),
            AnalyzerChain(WhitespaceAnalyzer, TruncateTokenFilter.truncateAfterChars(2))
                .tokenize("f", "abcd")
                .map { it.term },
        )

        assertEquals(
            listOf("alpha beta zeta"),
            AnalyzerChain(WhitespaceAnalyzer, FingerprintFilter()).tokenize("f", "zeta alpha beta zeta").map { it.term },
        )
        assertTrue(
            AnalyzerChain(WhitespaceAnalyzer, FingerprintFilter(maxOutputTokenSize = 5))
                .tokenize("f", "alpha beta")
                .isEmpty(),
        )

        assertEquals(
            listOf("cba${cp}"),
            AnalyzerChain(WhitespaceAnalyzer, ReverseStringFilter()).tokenize("f", "${cp}abc").map { it.term },
        )
        assertEquals(
            listOf("\u0001yrtnuoc"),
            AnalyzerChain(WhitespaceAnalyzer, ReverseStringFilter(ReverseStringFilter.START_OF_HEADING_MARKER))
                .tokenize("f", "country")
                .map { it.term },
        )

        assertEquals(
            listOf("blabarsyltetoj"),
            AnalyzerChain(WhitespaceAnalyzer, ScandinavianFoldingFilter)
                .tokenize("f", "blåbærsyltetøj")
                .map { it.term },
        )
        assertEquals(
            listOf("blåbærsyltetøj"),
            AnalyzerChain(WhitespaceAnalyzer, ScandinavianNormalizationFilter())
                .tokenize("f", "blaabaersyltetoej")
                .map { it.term },
        )
    }
}
