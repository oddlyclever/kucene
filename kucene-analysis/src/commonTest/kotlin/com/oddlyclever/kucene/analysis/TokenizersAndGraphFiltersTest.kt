package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class TokenizersAndGraphFiltersTest {
    @Test
    fun ngramAndEdgeNgramTokenizersWork() {
        val ngram = NGramTokenizer(2, 3)
        assertEquals(
            listOf(
                Token("ab", 0, 0, 2, 1),
                Token("abc", 1, 0, 3, 1),
                Token("bc", 2, 1, 3, 1),
                Token("bcd", 3, 1, 4, 1),
                Token("cd", 4, 2, 4, 1),
                Token("cde", 5, 2, 5, 1),
                Token("de", 6, 3, 5, 1),
            ),
            ngram.tokenize("f", "abcde"),
        )

        val wordNgram = NGramTokenizer(2, 3) { cp -> cp != ' '.code }
        assertEquals(
            listOf("ab", "abc", "bc", "de"),
            wordNgram.tokenize("f", "abc de").map { it.term },
        )

        val edge = EdgeNGramTokenizer(1, 3)
        assertEquals(
            listOf("a", "ab", "abc"),
            edge.tokenize("f", "abcde").map { it.term },
        )

        val wordEdge = EdgeNGramTokenizer(1, 3) { cp -> cp != ' '.code }
        assertEquals(
            listOf("a", "ab", "abc", "d", "de"),
            wordEdge.tokenize("f", "abc de").map { it.term },
        )

        assertFailsWith<IllegalArgumentException> { NGramTokenizer(0, 2) }
        assertFailsWith<IllegalArgumentException> { NGramTokenizer(3, 2) }
    }

    @Test
    fun letterUnicodeWhitespaceStopUpperCaseAndFixOffsetsWork() {
        assertEquals(
            listOf(
                Token("foo", 0, 0, 3),
                Token("bar", 1, 4, 7),
                Token("baz", 2, 11, 14),
            ),
            LetterTokenizer.tokenize("f", "foo-bar123 baz!"),
        )

        val text = "a\u00A0b\u202Fc\u3000d\te"
        assertEquals(
            listOf("a", "b", "c", "d", "e"),
            UnicodeWhitespaceTokenizer.tokenize("f", text).map { it.term },
        )
        assertEquals(
            UnicodeWhitespaceTokenizer.tokenize("f", text),
            UnicodeWhitespaceAnalyzer.tokenize("f", text),
        )

        assertEquals(
            listOf("quick", "brown", "fox", "jumps"),
            StopAnalyzer().tokenize("f", "The quick brown fox jumps!").map { it.term },
        )

        val upper = AnalyzerChain(WhitespaceAnalyzer, UpperCaseFilter)
        assertEquals(
            listOf("FOO", "BAR", "Σ"),
            upper.tokenize("f", "Foo bar σ").map { it.term },
        )

        val broken = listOf(
            Token("a", 0, 2, 5),
            Token("b", 1, 1, 4),
            Token("c", 2, 6, 3),
        )
        assertEquals(
            listOf(
                Token("a", 0, 2, 5),
                Token("b", 1, 2, 4),
                Token("c", 2, 6, 6),
            ),
            FixBrokenOffsetsFilter.filter(broken),
        )
    }

    @Test
    fun conditionalTokenFilterSelectivelyAppliesDelegate() {
        val condUpper = AnalyzerChain(
            WhitespaceAnalyzer,
            ConditionalTokenFilter(UpperCaseFilter) { it.term.length > 3 },
        )
        assertEquals(
            listOf("the", "QUICK", "fox", "JUMPS"),
            condUpper.tokenize("f", "the quick fox jumps").map { it.term },
        )

        val condShingle = AnalyzerChain(
            WhitespaceAnalyzer,
            ConditionalTokenFilter(ShingleFilter(minShingleSize = 2, maxShingleSize = 2)) {
                it.term != "SKIP"
            },
        )
        assertEquals(
            listOf("a", "a b", "b", "SKIP", "c", "c d", "d"),
            condShingle.tokenize("f", "a b SKIP c d").map { it.term },
        )
    }

    @Test
    fun concatenateGraphFilterHandlesLinearSynonymsAndHoles() {
        val linear = AnalyzerChain(WhitespaceAnalyzer, ConcatenateGraphFilter())
        assertEquals(
            listOf(Token("hello\u001Fworld", position = 0, startOffset = 0, endOffset = 11)),
            linear.tokenize("f", "hello world"),
        )

        val synMap = SynonymMap.Builder().apply {
            add("fast", "quick", includeOrig = true)
        }.build()
        val withSynonyms = AnalyzerChain(
            WhitespaceAnalyzer,
            SynonymGraphFilter(synMap),
            ConcatenateGraphFilter(preserveSep = true),
        )
        assertEquals(
            listOf("fast\u001Ffox", "quick\u001Ffox"),
            withSynonyms.tokenize("f", "fast fox").map { it.term },
        )

        val withHoles = AnalyzerChain(
            WhitespaceAnalyzer,
            StopFilter(setOf("the")),
            ConcatenateGraphFilter(preserveSep = true, preservePositionIncrements = true),
        )
        assertEquals(
            listOf("quick\u001F\u001Ffox"),
            withHoles.tokenize("f", "quick the fox").map { it.term },
        )

        val escaped = AnalyzerChain(KeywordAnalyzer, ConcatenateGraphFilter())
        assertEquals(
            listOf("a\u001F\u001Fb"),
            escaped.tokenize("f", "a\u001Fb").map { it.term },
        )

        assertFailsWith<IllegalStateException> {
            AnalyzerChain(
                WhitespaceAnalyzer,
                SynonymGraphFilter(
                    SynonymMap.Builder().apply {
                        add("a", "x", includeOrig = true)
                        add("b", "y", includeOrig = true)
                    }.build(),
                ),
                ConcatenateGraphFilter(preserveSep = true, maxGraphExpansions = 2),
            ).tokenize("f", "a b")
        }
    }

    @Test
    fun simplePatternAndSplitTokenizersWork() {
        val greedy = SimplePatternTokenizer("a|ab")
        assertEquals(
            listOf(Token("ab", 0, 0, 2, 1)),
            greedy.tokenize("f", "ab"),
        )

        val wordChars = SimplePatternTokenizer("[a-z0-9]+")
        assertEquals(
            listOf("abc", "123", "xyz"),
            wordChars.tokenize("f", "--abc 123!!xyz--").map { it.term },
        )

        val split = SimplePatternSplitTokenizer(", *|;")
        assertEquals(
            listOf("one", "two", "three"),
            split.tokenize("f", ",one,  two;three;").map { it.term },
        )

        assertFailsWith<IllegalArgumentException> { SimplePatternTokenizer("[unclosed") }
    }
}
