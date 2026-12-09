package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.Analyzer as LuceneAnalyzer
import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.CharFilter as LuceneCharFilter
import org.apache.lucene.analysis.StopFilter as LuceneStopFilter
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.Tokenizer
import org.apache.lucene.analysis.charfilter.HTMLStripCharFilter as LuceneHTMLStripCharFilter
import org.apache.lucene.analysis.charfilter.MappingCharFilter as LuceneMappingCharFilter
import org.apache.lucene.analysis.charfilter.NormalizeCharMap as LuceneNormalizeCharMap
import org.apache.lucene.analysis.core.FlattenGraphFilter as LuceneFlattenGraphFilter
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.en.EnglishAnalyzer as LuceneEnglishAnalyzer
import org.apache.lucene.analysis.miscellaneous.WordDelimiterGraphFilter as LuceneWordDelimiterGraphFilter
import org.apache.lucene.analysis.pattern.PatternReplaceCharFilter as LucenePatternReplaceCharFilter
import org.apache.lucene.analysis.shingle.ShingleFilter as LuceneShingleFilter
import org.apache.lucene.analysis.standard.StandardTokenizer as LuceneStandardTokenizer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.PositionLengthAttribute
import java.io.Reader
import java.util.regex.Pattern
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCharFiltersAndGraphFiltersParityTest {
    private data class RichToken(
        val term: String,
        val position: Int,
        val positionLength: Int,
        val startOffset: Int,
        val endOffset: Int,
    )

    @Test
    fun mappingPatternAndHtmlCharFiltersMatchLucene106() {
        val pairs = listOf(
            "ph" to "f",
            "aaa" to "X",
            "aa" to "Y",
            "ö" to "oe",
            "ß" to "ss",
        )
        val lBuilder = LuceneNormalizeCharMap.Builder().apply { pairs.forEach { (k, v) -> add(k, v) } }
        val kBuilder = NormalizeCharMap.Builder().apply { pairs.forEach { (k, v) -> add(k, v) } }
        val lMap = lBuilder.build()
        val kMap = kBuilder.build()

        val mapSamples = listOf(
            "phone aaab aaaa schön straße",
            "phöö aa ph aaa",
            "",
        )
        val lMapAnalyzer = object : LuceneAnalyzer() {
            override fun initReader(fieldName: String, reader: Reader): Reader =
                LuceneMappingCharFilter(lMap, reader)

            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneStandardTokenizer()
                return TokenStreamComponents(src, src)
            }
        }
        val kMapChain = AnalyzerChain(
            charFilters = listOf(MappingCharFilter(kMap)),
            base = Uax29StandardTokenizer,
        )
        lMapAnalyzer.use { la ->
            for (text in mapSamples) {
                assertEquals(tokenizeRichLucene(la, "body", text), toRich(kMapChain.tokenize("body", text)), "MappingCharFilter mismatch for <$text>")
            }
        }

        val patSamples = listOf(
            "order 123-456 and 7-89 plus aa12bb",
            "1-2 99-100",
            "",
        )
        val lPat = Pattern.compile("""(\d+)-(\d+)""")
        val lPatAnalyzer = object : LuceneAnalyzer() {
            override fun initReader(fieldName: String, reader: Reader): Reader =
                LucenePatternReplaceCharFilter(lPat, "$1_$2", reader)

            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneWhitespaceTokenizer()
                return TokenStreamComponents(src, src)
            }
        }
        val kPatChain = AnalyzerChain(
            charFilters = listOf(PatternReplaceCharFilter("""(\d+)-(\d+)""", "$1_$2")),
            base = WhitespaceAnalyzer,
        )
        lPatAnalyzer.use { la ->
            for (text in patSamples) {
                assertEquals(tokenizeRichLucene(la, "body", text), toRich(kPatChain.tokenize("body", text)), "PatternReplaceCharFilter mismatch for <$text>")
            }
        }

        val htmlSamples = listOf(
            "<p>Hello <b>bold</b> world</p><div>next &amp; &quot;quoted&quot; &#65; &#x42; &#x1F600;</div>",
            "<!-- comment --><script>var x = '<b>1</b>';</script><style>/* --> */ body{}</style>after<br/>line",
            "pre <![CDATA[<tag>&amp;</tag>]]> post <?xml version=\"1.0\"?> done",
            "unclosed <div class=\"a > b\">inside</div> &unknown; &amp foo &amp",
            "phone <b>schön</b> straße &amp; Co.",
            "",
        )
        val lHtmlAnalyzer = object : LuceneAnalyzer() {
            override fun initReader(fieldName: String, reader: Reader): Reader =
                LuceneHTMLStripCharFilter(reader)

            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneStandardTokenizer()
                return TokenStreamComponents(src, src)
            }
        }
        val kHtmlChain = AnalyzerChain(
            charFilters = listOf(HTMLStripCharFilter()),
            base = Uax29StandardTokenizer,
        )
        lHtmlAnalyzer.use { la ->
            for (text in htmlSamples) {
                assertEquals(tokenizeRichLucene(la, "body", text), toRich(kHtmlChain.tokenize("body", text)), "HTMLStripCharFilter mismatch for <$text>")
            }
        }

        val lEscapedAnalyzer = object : LuceneAnalyzer() {
            override fun initReader(fieldName: String, reader: Reader): Reader =
                LuceneHTMLStripCharFilter(reader, setOf("b", "br"))

            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneWhitespaceTokenizer()
                return TokenStreamComponents(src, src)
            }
        }
        val kEscapedChain = AnalyzerChain(
            charFilters = listOf(HTMLStripCharFilter(setOf("b", "br"))),
            base = WhitespaceAnalyzer,
        )
        lEscapedAnalyzer.use { la ->
            val s = "<p>alpha</p> <b>beta</b> <br/> gamma"
            assertEquals(tokenizeRichLucene(la, "body", s), toRich(kEscapedChain.tokenize("body", s)), "HTMLStripCharFilter(escapedTags) mismatch")
        }

        // Chained HTMLStripCharFilter -> MappingCharFilter -> StandardTokenizer
        val lChainedAnalyzer = object : LuceneAnalyzer() {
            override fun initReader(fieldName: String, reader: Reader): Reader =
                LuceneMappingCharFilter(lMap, LuceneHTMLStripCharFilter(reader))

            override fun createComponents(fieldName: String): TokenStreamComponents {
                val src: Tokenizer = LuceneStandardTokenizer()
                return TokenStreamComponents(src, src)
            }
        }
        val kChained = AnalyzerChain(
            charFilters = listOf(HTMLStripCharFilter(), MappingCharFilter(kMap)),
            base = Uax29StandardTokenizer,
        )
        lChainedAnalyzer.use { la ->
            for (text in htmlSamples) {
                assertEquals(tokenizeRichLucene(la, "body", text), toRich(kChained.tokenize("body", text)), "Chained CharFilter mismatch for <$text>")
            }
        }
    }

    @Test
    fun wordDelimiterGraphFilterMatchesLucene106() {
        val inputs = listOf(
            "PowerShot-2000 wi-fi-4000 O'Neil's SD500 camelCaseWord foo---bar",
            "iOS-18 super-duper 500-42-1 a's",
            "---",
            "",
        )
        val flagSets = listOf(
            WordDelimiterGraphFilter.DEFAULT_CONFIGURATION_FLAGS,
            WordDelimiterGraphFilter.DEFAULT_CONFIGURATION_FLAGS or
                WordDelimiterGraphFilter.CATENATE_WORDS or
                WordDelimiterGraphFilter.CATENATE_NUMBERS or
                WordDelimiterGraphFilter.PRESERVE_ORIGINAL,
            WordDelimiterGraphFilter.GENERATE_WORD_PARTS or
                WordDelimiterGraphFilter.GENERATE_NUMBER_PARTS or
                WordDelimiterGraphFilter.CATENATE_ALL,
        )
        val lProt = CharArraySet(listOf("iOS-18"), false)
        val kProt = setOf("iOS-18")

        for (flags in flagSets) {
            val lWdgf = object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src: Tokenizer = LuceneWhitespaceTokenizer()
                    val res: TokenStream = LuceneWordDelimiterGraphFilter(src, flags, lProt)
                    return TokenStreamComponents(src, res)
                }
            }
            val kWdgf = AnalyzerChain(
                WhitespaceAnalyzer,
                WordDelimiterGraphFilter(flags, kProt),
            )
            lWdgf.use { la ->
                for (text in inputs) {
                    assertEquals(tokenizeRichLucene(la, "body", text), toRich(kWdgf.tokenize("body", text)), "WDGF(flags=$flags) mismatch for <$text>")
                }
            }

            // Also verify FlattenGraphFilter after WDGF matches Lucene FlattenGraphFilter
            val lFlat = object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src: Tokenizer = LuceneWhitespaceTokenizer()
                    val res: TokenStream = LuceneFlattenGraphFilter(LuceneWordDelimiterGraphFilter(src, flags, lProt))
                    return TokenStreamComponents(src, res)
                }
            }
            val kFlat = AnalyzerChain(
                WhitespaceAnalyzer,
                WordDelimiterGraphFilter(flags, kProt),
                FlattenGraphFilter(),
            )
            lFlat.use { la ->
                for (text in inputs) {
                    assertEquals(tokenizeRichLucene(la, "body", text), toRich(kFlat.tokenize("body", text)), "Flatten(WDGF flags=$flags) mismatch for <$text>")
                }
            }
        }
    }

    @Test
    fun shingleFilterMatchesLucene106() {
        val inputs = listOf(
            "please divide this sentence into shingles",
            "the quick brown fox and the lazy dog",
            "single",
            "the",
            "",
        )

        fun verifyShingle(
            minSize: Int,
            maxSize: Int,
            outputUnigrams: Boolean,
            outputUnigramsIfNoShingles: Boolean,
            sep: String,
            filler: String,
        ) {
            val lShingle = object : LuceneAnalyzer() {
                override fun createComponents(fieldName: String): TokenStreamComponents {
                    val src: Tokenizer = LuceneWhitespaceTokenizer()
                    val stop = LuceneStopFilter(src, LuceneEnglishAnalyzer.ENGLISH_STOP_WORDS_SET)
                    val sf = LuceneShingleFilter(stop, minSize, maxSize).apply {
                        setOutputUnigrams(outputUnigrams)
                        setOutputUnigramsIfNoShingles(outputUnigramsIfNoShingles)
                        setTokenSeparator(sep)
                        setFillerToken(filler)
                    }
                    return TokenStreamComponents(src, sf)
                }
            }
            val kShingle = AnalyzerChain(
                WhitespaceAnalyzer,
                StopFilter(EnglishStopWords),
                ShingleFilter(
                    minShingleSize = minSize,
                    maxShingleSize = maxSize,
                    outputUnigrams = outputUnigrams,
                    outputUnigramsIfNoShingles = outputUnigramsIfNoShingles,
                    tokenSeparator = sep,
                    fillerToken = filler,
                ),
            )
            lShingle.use { la ->
                for (text in inputs) {
                    assertEquals(
                        tokenizeRichLucene(la, "body", text),
                        toRich(kShingle.tokenize("body", text)),
                        "Shingle($minSize..$maxSize, unigrams=$outputUnigrams, fallback=$outputUnigramsIfNoShingles) mismatch for <$text>",
                    )
                }
            }
        }

        verifyShingle(2, 2, true, false, " ", "_")
        verifyShingle(2, 3, true, false, "-", "#")
        verifyShingle(2, 3, false, false, " ", "_")
        verifyShingle(2, 3, false, true, " ", "_")
    }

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
}
