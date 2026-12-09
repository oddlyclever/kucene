package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.LowerCaseFilter as LuceneLowerCaseFilter
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.Tokenizer
import org.apache.lucene.analysis.commongrams.CommonGramsFilter as LuceneCommonGramsFilter
import org.apache.lucene.analysis.commongrams.CommonGramsQueryFilter as LuceneCommonGramsQueryFilter
import org.apache.lucene.analysis.core.KeywordTokenizer as LuceneKeywordTokenizer
import org.apache.lucene.analysis.core.WhitespaceAnalyzer as LuceneWhitespaceAnalyzer
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.miscellaneous.CodepointCountFilter as LuceneCodepointCountFilter
import org.apache.lucene.analysis.miscellaneous.FingerprintFilter as LuceneFingerprintFilter
import org.apache.lucene.analysis.miscellaneous.HyphenatedWordsFilter as LuceneHyphenatedWordsFilter
import org.apache.lucene.analysis.miscellaneous.KeepWordFilter as LuceneKeepWordFilter
import org.apache.lucene.analysis.miscellaneous.LengthFilter as LuceneLengthFilter
import org.apache.lucene.analysis.miscellaneous.LimitTokenCountFilter as LuceneLimitTokenCountFilter
import org.apache.lucene.analysis.miscellaneous.LimitTokenOffsetFilter as LuceneLimitTokenOffsetFilter
import org.apache.lucene.analysis.miscellaneous.LimitTokenPositionFilter as LuceneLimitTokenPositionFilter
import org.apache.lucene.analysis.miscellaneous.PerFieldAnalyzerWrapper as LucenePerFieldAnalyzerWrapper
import org.apache.lucene.analysis.miscellaneous.RemoveDuplicatesTokenFilter as LuceneRemoveDuplicatesTokenFilter
import org.apache.lucene.analysis.miscellaneous.ScandinavianFoldingFilter as LuceneScandinavianFoldingFilter
import org.apache.lucene.analysis.miscellaneous.ScandinavianNormalizationFilter as LuceneScandinavianNormalizationFilter
import org.apache.lucene.analysis.miscellaneous.TrimFilter as LuceneTrimFilter
import org.apache.lucene.analysis.miscellaneous.TruncateTokenFilter as LuceneTruncateTokenFilter
import org.apache.lucene.analysis.pattern.PatternReplaceFilter as LucenePatternReplaceFilter
import org.apache.lucene.analysis.pattern.PatternTokenizer as LucenePatternTokenizer
import org.apache.lucene.analysis.reverse.ReverseStringFilter as LuceneReverseStringFilter
import org.apache.lucene.analysis.synonym.SynonymGraphFilter as LuceneSynonymGraphFilter
import org.apache.lucene.analysis.synonym.SynonymMap as LuceneSynonymMap
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import org.apache.lucene.util.CharsRef
import java.util.regex.Pattern
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneUtilityFiltersParityTest {
    private data class RichToken(
        val term: String,
        val position: Int,
        val positionLength: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    private fun toRich(tokens: List<Token>): List<RichToken> =
        tokens.map { RichToken(it.term, it.position, it.positionLength, it.startOffset, it.endOffset) }

    private fun tokenizeRichLucene(analyzer: LuceneAnalyzer, field: String, text: String): List<RichToken> {
        val out = ArrayList<RichToken>()
        analyzer.tokenStream(field, text).use { ts ->
            val termAttr = ts.addAttribute(CharTermAttribute::class.java)
            val posIncAttr = ts.addAttribute(PositionIncrementAttribute::class.java)
            val posLenAttr = ts.addAttribute(PositionLengthAttribute::class.java)
            val offsetAttr = ts.addAttribute(OffsetAttribute::class.java)
            ts.reset()
            var position = -1
            while (ts.incrementToken()) {
                position += posIncAttr.positionIncrement
                out.add(
                    RichToken(
                        term = termAttr.toString(),
                        position = position,
                        positionLength = posLenAttr.positionLength,
                        startOffset = offsetAttr.startOffset(),
                        endOffset = offsetAttr.endOffset(),
                    ),
                )
            }
            ts.end()
        }
        return out
    }

    private fun luceneChain(build: (Tokenizer) -> TokenStream): LuceneAnalyzer = object : LuceneAnalyzer() {
        override fun createComponents(fieldName: String): TokenStreamComponents {
            val src: Tokenizer = LuceneWhitespaceTokenizer()
            return TokenStreamComponents(src, build(src))
        }
    }

    private fun assertChainParity(
        name: String,
        samples: List<String>,
        kAnalyzer: Analyzer,
        lAnalyzer: LuceneAnalyzer,
        field: String = "body",
    ) {
        lAnalyzer.use { la ->
            for (text in samples) {
                assertEquals(
                    tokenizeRichLucene(la, field, text),
                    toRich(kAnalyzer.tokenize(field, text)),
                    "$name mismatch for <$text>",
                )
            }
        }
    }

    @Test
    fun perFieldPatternAndReplaceMatchLucene106() {
        val kPerField = PerFieldAnalyzerWrapper(
            defaultAnalyzer = WhitespaceAnalyzer,
            fieldAnalyzers = mapOf(
                "code" to PatternTokenizer(Regex("[^a-zA-Z0-9]+")),
                "quoted" to PatternTokenizer(Regex("'([^']+)'"), group = 1),
            ),
        )
        val lPerField = LucenePerFieldAnalyzerWrapper(
            LuceneWhitespaceAnalyzer(),
            mapOf(
                "code" to object : LuceneAnalyzer() {
                    override fun createComponents(fieldName: String): TokenStreamComponents {
                        val src = LucenePatternTokenizer(Pattern.compile("[^a-zA-Z0-9]+"), -1)
                        return TokenStreamComponents(src, src)
                    }
                },
                "quoted" to object : LuceneAnalyzer() {
                    override fun createComponents(fieldName: String): TokenStreamComponents {
                        val src = LucenePatternTokenizer(Pattern.compile("'([^']+)'"), 1)
                        return TokenStreamComponents(src, src)
                    }
                },
            ),
        )
        lPerField.use { la ->
            assertEquals(tokenizeRichLucene(la, "code", "a::b/c 123"), toRich(kPerField.tokenize("code", "a::b/c 123")))
            assertEquals(tokenizeRichLucene(la, "quoted", "x 'hello' '' 'world'"), toRich(kPerField.tokenize("quoted", "x 'hello' '' 'world'")))
            assertEquals(tokenizeRichLucene(la, "other", "a b c"), toRich(kPerField.tokenize("other", "a b c")))
        }

        assertChainParity(
            "PatternReplaceFilter(all=true)",
            listOf("a1b23c 44 x", ""),
            AnalyzerChain(WhitespaceAnalyzer, PatternReplaceFilter(Regex("\\d+"), "X", all = true)),
            luceneChain { LucenePatternReplaceFilter(it, Pattern.compile("\\d+"), "X", true) },
        )
        assertChainParity(
            "PatternReplaceFilter(all=false)",
            listOf("a1b23c 44 x"),
            AnalyzerChain(WhitespaceAnalyzer, PatternReplaceFilter(Regex("\\d+"), "X", all = false)),
            luceneChain { LucenePatternReplaceFilter(it, Pattern.compile("\\d+"), "X", false) },
        )
    }

    @Test
    fun commonGramsHyphenatedWordsAndRemoveDuplicatesMatchLucene106() {
        val common = setOf("the", "in", "of")
        val lCommon = CharArraySet(common, false)
        val cgInputs = listOf(
            "the rain in spain falls mainly",
            "man of the year",
            "the end",
            "solo",
            "",
        )

        assertChainParity(
            "CommonGramsFilter",
            cgInputs,
            AnalyzerChain(WhitespaceAnalyzer, CommonGramsFilter(common)),
            luceneChain { LuceneCommonGramsFilter(it, lCommon) },
        )
        assertChainParity(
            "CommonGramsQueryFilter",
            cgInputs,
            AnalyzerChain(WhitespaceAnalyzer, CommonGramsQueryFilter(common)),
            luceneChain { LuceneCommonGramsQueryFilter(LuceneCommonGramsFilter(it, lCommon)) },
        )

        assertChainParity(
            "HyphenatedWordsFilter",
            listOf("eco- friendly multi- part- word trailing-", "plain text", ""),
            AnalyzerChain(WhitespaceAnalyzer, HyphenatedWordsFilter),
            luceneChain { LuceneHyphenatedWordsFilter(it) },
        )

        val lSynMap = LuceneSynonymMap.Builder(true).apply {
            add(CharsRef("color"), CharsRef("COLOR"), true)
        }.build()
        val kSynMap = SynonymMap.Builder(true).apply {
            add("color", "COLOR", true)
        }.build()
        assertChainParity(
            "RemoveDuplicatesTokenFilter",
            listOf("the color wheel", "color color"),
            AnalyzerChain(WhitespaceAnalyzer, SynonymGraphFilter(kSynMap), LowerCaseFilter, RemoveDuplicatesTokenFilter),
            luceneChain { LuceneRemoveDuplicatesTokenFilter(LuceneLowerCaseFilter(LuceneSynonymGraphFilter(it, lSynMap, true))) },
        )
    }

    @Test
    fun limitLengthCodepointKeepTrimTruncateFingerprintReverseAndScandinavianMatchLucene106() {
        val samples = listOf("one two three four", "alpha \uD83D\uDE00 beta gamma", "")

        assertChainParity(
            "LimitTokenCountFilter",
            samples,
            AnalyzerChain(WhitespaceAnalyzer, LimitTokenCountFilter(2)),
            luceneChain { LuceneLimitTokenCountFilter(it, 2) },
        )
        assertChainParity(
            "LimitTokenPositionFilter",
            samples,
            AnalyzerChain(WhitespaceAnalyzer, LimitTokenPositionFilter(2)),
            luceneChain { LuceneLimitTokenPositionFilter(it, 2) },
        )
        assertChainParity(
            "LimitTokenOffsetFilter",
            samples,
            AnalyzerChain(WhitespaceAnalyzer, LimitTokenOffsetFilter(5)),
            luceneChain { LuceneLimitTokenOffsetFilter(it, 5) },
        )
        assertChainParity(
            "LengthFilter",
            listOf("a \uD83D\uDE00 ab abc abcd", ""),
            AnalyzerChain(WhitespaceAnalyzer, LengthFilter(2, 3)),
            luceneChain { LuceneLengthFilter(it, 2, 3) },
        )
        assertChainParity(
            "CodepointCountFilter",
            listOf("a \uD83D\uDE00 ab abc abcd", ""),
            AnalyzerChain(WhitespaceAnalyzer, CodepointCountFilter(2, 3)),
            luceneChain { LuceneCodepointCountFilter(it, 2, 3) },
        )

        val keepSet = setOf("two", "beta")
        assertChainParity(
            "KeepWordFilter",
            samples,
            AnalyzerChain(WhitespaceAnalyzer, KeepWordFilter(keepSet)),
            luceneChain { LuceneKeepWordFilter(it, CharArraySet(keepSet, false)) },
        )

        val lTrim = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneKeywordTokenizer()
                return TokenStreamComponents(src, LuceneTrimFilter(src))
            }
        }
        assertChainParity(
            "TrimFilter",
            listOf("  hello world  ", "   ", "clean"),
            AnalyzerChain(KeywordAnalyzer, TrimFilter),
            lTrim,
        )

        assertChainParity(
            "TruncateTokenFilter(codePoints)",
            listOf("\uD83D\uDE00abcd hello a", ""),
            AnalyzerChain(WhitespaceAnalyzer, TruncateTokenFilter.truncateAfterCodePoints(2)),
            luceneChain { LuceneTruncateTokenFilter.truncateAfterCodePoints(it, 2) },
        )
        assertChainParity(
            "TruncateTokenFilter(chars)",
            listOf("abcdef hi", ""),
            AnalyzerChain(WhitespaceAnalyzer, TruncateTokenFilter.truncateAfterChars(3)),
            luceneChain { LuceneTruncateTokenFilter.truncateAfterChars(it, 3) },
        )

        assertChainParity(
            "FingerprintFilter",
            listOf("zeta alpha beta zeta", "single", ""),
            AnalyzerChain(WhitespaceAnalyzer, FingerprintFilter()),
            luceneChain { LuceneFingerprintFilter(it) },
        )

        assertChainParity(
            "ReverseStringFilter(noMarker)",
            listOf("country \uD83D\uDE00abc a", ""),
            AnalyzerChain(WhitespaceAnalyzer, ReverseStringFilter()),
            luceneChain { LuceneReverseStringFilter(it) },
        )
        assertChainParity(
            "ReverseStringFilter(marker)",
            listOf("country kotlin", ""),
            AnalyzerChain(WhitespaceAnalyzer, ReverseStringFilter(ReverseStringFilter.START_OF_HEADING_MARKER)),
            luceneChain { LuceneReverseStringFilter(it, LuceneReverseStringFilter.START_OF_HEADING_MARKER) },
        )

        val scandSamples = listOf("blåbærsyltetøj blåbärsyltetöj blaabaersyltetoej ræksmørgås raksmorgas", "")
        assertChainParity(
            "ScandinavianFoldingFilter",
            scandSamples,
            AnalyzerChain(WhitespaceAnalyzer, ScandinavianFoldingFilter),
            luceneChain { LuceneScandinavianFoldingFilter(it) },
        )
        assertChainParity(
            "ScandinavianNormalizationFilter",
            scandSamples,
            AnalyzerChain(WhitespaceAnalyzer, ScandinavianNormalizationFilter()),
            luceneChain { LuceneScandinavianNormalizationFilter(it) },
        )
    }
}
