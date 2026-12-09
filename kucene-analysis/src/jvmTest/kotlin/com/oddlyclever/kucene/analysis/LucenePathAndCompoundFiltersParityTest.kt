package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Analyzer
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.Tokenizer
import org.apache.lucene.analysis.compound.DictionaryCompoundWordTokenFilter as LuceneDictionaryCompoundWordTokenFilter
import org.apache.lucene.analysis.core.KeywordTokenizer as LuceneKeywordTokenizer
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.en.EnglishMinimalStemFilter as LuceneEnglishMinimalStemFilter
import org.apache.lucene.analysis.en.PorterStemFilter as LucenePorterStemFilter
import org.apache.lucene.analysis.miscellaneous.CapitalizationFilter as LuceneCapitalizationFilter
import org.apache.lucene.analysis.miscellaneous.StemmerOverrideFilter as LuceneStemmerOverrideFilter
import org.apache.lucene.analysis.path.PathHierarchyTokenizer as LucenePathHierarchyTokenizer
import org.apache.lucene.analysis.path.ReversePathHierarchyTokenizer as LuceneReversePathHierarchyTokenizer
import org.apache.lucene.analysis.pattern.PatternCaptureGroupTokenFilter as LucenePatternCaptureGroupTokenFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import java.util.regex.Pattern
import kotlin.test.Test
import kotlin.test.assertEquals

class LucenePathAndCompoundFiltersParityTest {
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

    private fun assertParity(
        name: String,
        samples: List<String>,
        kAnalyzer: Analyzer,
        lAnalyzer: LuceneAnalyzer,
    ) {
        lAnalyzer.use { la ->
            for (text in samples) {
                assertEquals(
                    tokenizeRichLucene(la, "f", text),
                    toRich(kAnalyzer.tokenize("f", text)),
                    "$name mismatch for <$text>",
                )
            }
        }
    }

    @Test
    fun pathAndReversePathTokenizersMatchLucene106() {
        val paths = listOf("/a/b/c", "/a/b/c/", "/", "alpha/beta/gamma", "")
        assertParity(
            "PathHierarchyTokenizer(default)",
            paths,
            PathHierarchyTokenizer(),
            object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src = LucenePathHierarchyTokenizer()
                    return TokenStreamComponents(src, src)
                }
            },
        )
        assertParity(
            "PathHierarchyTokenizer(custom)",
            listOf("com.example.search.core", "a.b", ""),
            PathHierarchyTokenizer(delimiter = '.', replacement = '/', skip = 1),
            object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src = LucenePathHierarchyTokenizer('.', '/', 1)
                    return TokenStreamComponents(src, src)
                }
            },
        )
        assertParity(
            "ReversePathHierarchyTokenizer(dot)",
            listOf("www.site.co.uk", "single", ""),
            ReversePathHierarchyTokenizer(delimiter = '.'),
            object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src = LuceneReversePathHierarchyTokenizer('.', '.', 0)
                    return TokenStreamComponents(src, src)
                }
            },
        )
        assertParity(
            "ReversePathHierarchyTokenizer(skip=1)",
            listOf("/usr/local/bin/tool", "/root", ""),
            ReversePathHierarchyTokenizer(delimiter = '/', replacement = ':', skip = 1),
            object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src = LuceneReversePathHierarchyTokenizer('/', ':', 1)
                    return TokenStreamComponents(src, src)
                }
            },
        )
    }

    @Test
    fun compoundCapitalizationCaptureGroupAndStemFiltersMatchLucene106() {
        val dict = setOf("donau", "dampf", "dampfschiff", "schiff", "fahrt", "bahn")
        val compoundSamples = listOf("donaudampfschiffahrt autobahnfest short", "")
        assertParity(
            "DictionaryCompound(all)",
            compoundSamples,
            AnalyzerChain(WhitespaceAnalyzer, DictionaryCompoundWordTokenFilter(dict, 5, 4, 15, onlyLongestMatchIgnoreSubwords = false, ignoreCase = false)),
            luceneChain { LuceneDictionaryCompoundWordTokenFilter(it, CharArraySet(dict, false), 5, 4, 15, false) },
        )
        assertParity(
            "DictionaryCompound(longest)",
            compoundSamples,
            AnalyzerChain(WhitespaceAnalyzer, DictionaryCompoundWordTokenFilter(dict, 5, 4, 15, onlyLongestMatchIgnoreSubwords = true, ignoreCase = false)),
            luceneChain { LuceneDictionaryCompoundWordTokenFilter(it, CharArraySet(dict, false), 5, 4, 15, true) },
        )

        val capSamples = listOf("the lord of the rings", "hello McDonald.junior", "a b c d e f", "")
        val lCapDefault = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = LuceneKeywordTokenizer()
                return TokenStreamComponents(src, LuceneCapitalizationFilter(src))
            }
        }
        assertParity("Capitalization(default)", capSamples, AnalyzerChain(KeywordAnalyzer, CapitalizationFilter()), lCapDefault)

        val okPrefixes = listOf("Mc", "Mac")
        val keep = setOf("of", "the")
        val lCapCustom = object : LuceneAnalyzer() {
            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src = LuceneKeywordTokenizer()
                return TokenStreamComponents(
                    src,
                    LuceneCapitalizationFilter(
                        src,
                        false,
                        CharArraySet(keep, false),
                        true,
                        okPrefixes.map { it.toCharArray() },
                        3,
                        4,
                        100,
                    ),
                )
            }
        }
        assertParity(
            "Capitalization(custom)",
            capSamples,
            AnalyzerChain(
                KeywordAnalyzer,
                CapitalizationFilter(
                    onlyFirstWord = false,
                    keep = keep,
                    forceFirstLetter = true,
                    okPrefix = okPrefixes,
                    minWordLength = 3,
                    maxWordCount = 4,
                    maxTokenLength = 100,
                ),
            ),
            lCapCustom,
        )

        val captureSamples = listOf("http://www.foo.com/index plain camelCaseFilter", "abcdefghi", "")
        val kPats = listOf(
            Regex("(https?://([a-zA-Z\\-_0-9.]+))"),
            Regex("([A-Z][a-z]+)"),
            Regex("(...)"),
        )
        val lPats = arrayOf(
            Pattern.compile("(https?://([a-zA-Z\\-_0-9.]+))"),
            Pattern.compile("([A-Z][a-z]+)"),
            Pattern.compile("(...)"),
        )
        assertParity(
            "PatternCaptureGroup(preserveOriginal=true)",
            captureSamples,
            AnalyzerChain(WhitespaceAnalyzer, PatternCaptureGroupTokenFilter(true, kPats)),
            luceneChain { LucenePatternCaptureGroupTokenFilter(it, true, *lPats) },
        )
        assertParity(
            "PatternCaptureGroup(preserveOriginal=false)",
            captureSamples,
            AnalyzerChain(WhitespaceAnalyzer, PatternCaptureGroupTokenFilter(false, kPats)),
            luceneChain { LucenePatternCaptureGroupTokenFilter(it, false, *lPats) },
        )

        val stemSamples = listOf("dogs cats parties pies skies ladies glasses buses status as is")
        assertParity(
            "EnglishMinimalStemFilter",
            stemSamples,
            AnalyzerChain(WhitespaceAnalyzer, EnglishMinimalStemFilter),
            luceneChain { LuceneEnglishMinimalStemFilter(it) },
        )

        val overrides = mapOf("running" to "runn", "classes" to "klass")
        val overrideSamples = listOf("running Classes jumping boxes", "")
        val lOverrideMap = LuceneStemmerOverrideFilter.Builder(true).apply {
            for ((k, v) in overrides) add(k, v)
        }.build()
        assertParity(
            "StemmerOverrideFilter(ignoreCase=true)",
            overrideSamples,
            AnalyzerChain(WhitespaceAnalyzer, StemmerOverrideFilter(overrides, PorterStemFilter(), ignoreCase = true)),
            luceneChain { LucenePorterStemFilter(LuceneStemmerOverrideFilter(it, lOverrideMap)) },
        )

        val lOverrideCaseSensitive = LuceneStemmerOverrideFilter.Builder(false).apply {
            for ((k, v) in overrides) add(k, v)
        }.build()
        assertParity(
            "StemmerOverrideFilter(ignoreCase=false)",
            overrideSamples,
            AnalyzerChain(WhitespaceAnalyzer, StemmerOverrideFilter(overrides, PorterStemFilter(), ignoreCase = false)),
            luceneChain { LucenePorterStemFilter(LuceneStemmerOverrideFilter(it, lOverrideCaseSensitive)) },
        )
    }
}
