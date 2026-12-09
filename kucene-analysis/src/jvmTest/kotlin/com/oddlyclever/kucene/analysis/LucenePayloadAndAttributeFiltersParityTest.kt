package com.oddlyclever.kucene.analysis

import org.apache.lucene.analysis.CharArraySet
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.classic.ClassicTokenizer as LuceneClassicTokenizer
import org.apache.lucene.analysis.core.TypeTokenFilter as LuceneTypeTokenFilter
import org.apache.lucene.analysis.core.WhitespaceTokenizer as LuceneWhitespaceTokenizer
import org.apache.lucene.analysis.en.PorterStemFilter as LucenePorterStemFilter
import org.apache.lucene.analysis.miscellaneous.DelimitedTermFrequencyTokenFilter as LuceneDelimitedTermFrequencyTokenFilter
import org.apache.lucene.analysis.miscellaneous.DropIfFlaggedFilter as LuceneDropIfFlaggedFilter
import org.apache.lucene.analysis.miscellaneous.KeywordRepeatFilter as LuceneKeywordRepeatFilter
import org.apache.lucene.analysis.miscellaneous.PatternKeywordMarkerFilter as LucenePatternKeywordMarkerFilter
import org.apache.lucene.analysis.miscellaneous.SetKeywordMarkerFilter as LuceneSetKeywordMarkerFilter
import org.apache.lucene.analysis.miscellaneous.TypeAsSynonymFilter as LuceneTypeAsSynonymFilter
import org.apache.lucene.analysis.pattern.PatternTypingFilter as LucenePatternTypingFilter
import org.apache.lucene.analysis.payloads.DelimitedPayloadTokenFilter as LuceneDelimitedPayloadTokenFilter
import org.apache.lucene.analysis.payloads.FloatEncoder as LuceneFloatEncoder
import org.apache.lucene.analysis.payloads.IdentityEncoder as LuceneIdentityEncoder
import org.apache.lucene.analysis.payloads.IntegerEncoder as LuceneIntegerEncoder
import org.apache.lucene.analysis.payloads.NumericPayloadTokenFilter as LuceneNumericPayloadTokenFilter
import org.apache.lucene.analysis.payloads.PayloadEncoder as LucenePayloadEncoder
import org.apache.lucene.analysis.payloads.PayloadHelper as LucenePayloadHelper
import org.apache.lucene.analysis.payloads.TokenOffsetPayloadTokenFilter as LuceneTokenOffsetPayloadTokenFilter
import org.apache.lucene.analysis.payloads.TypeAsPayloadTokenFilter as LuceneTypeAsPayloadTokenFilter
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.FlagsAttribute
import org.apache.lucene.analysis.tokenattributes.KeywordAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.analysis.tokenattributes.TermFrequencyAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute
import java.util.regex.Pattern
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LucenePayloadAndAttributeFiltersParityTest {

    private data class RichAttributed(
        val term: String,
        val position: Int,
        val startOffset: Int,
        val endOffset: Int,
        val type: String,
        val flags: Int,
        val keyword: Boolean,
        val payloadHex: String?,
        val termFrequency: Int,
    )

    private fun drainLucene(ts: TokenStream): List<RichAttributed> {
        val termAtt = ts.addAttribute(CharTermAttribute::class.java)
        val posIncAtt = ts.addAttribute(PositionIncrementAttribute::class.java)
        val offsetAtt = ts.addAttribute(OffsetAttribute::class.java)
        val typeAtt = ts.addAttribute(TypeAttribute::class.java)
        val flagsAtt = ts.addAttribute(FlagsAttribute::class.java)
        val keywordAtt = ts.addAttribute(KeywordAttribute::class.java)
        val payloadAtt = ts.addAttribute(PayloadAttribute::class.java)
        val tfAtt = ts.addAttribute(TermFrequencyAttribute::class.java)

        val out = ArrayList<RichAttributed>()
        ts.reset()
        var pos = -1
        while (ts.incrementToken()) {
            pos += posIncAtt.positionIncrement
            val p = payloadAtt.payload?.let { b ->
                b.bytes.copyOfRange(b.offset, b.offset + b.length).joinToString("") {
                    ((it.toInt() and 0xFF) + 0x100).toString(16).substring(1)
                }
            }
            out.add(
                RichAttributed(
                    term = termAtt.toString(),
                    position = pos,
                    startOffset = offsetAtt.startOffset(),
                    endOffset = offsetAtt.endOffset(),
                    type = typeAtt.type(),
                    flags = flagsAtt.flags,
                    keyword = keywordAtt.isKeyword,
                    payloadHex = p,
                    termFrequency = tfAtt.termFrequency,
                ),
            )
        }
        ts.end()
        ts.close()
        return out
    }

    private fun fromKucene(tokens: List<AttributedToken>): List<RichAttributed> =
        tokens.map { attr ->
            val p = attr.payload?.joinToString("") {
                ((it.toInt() and 0xFF) + 0x100).toString(16).substring(1)
            }
            RichAttributed(
                term = attr.token.term,
                position = attr.token.position,
                startOffset = attr.token.startOffset,
                endOffset = attr.token.endOffset,
                type = attr.type,
                flags = attr.flags,
                keyword = attr.keyword,
                payloadHex = p,
                termFrequency = attr.termFrequency,
            )
        }

    @Test
    fun payloadHelperAndEncodersMatchLucene106() {
        for (f in listOf(0f, -0f, 1.5f, -99.125f, Float.POSITIVE_INFINITY, Float.NaN)) {
            assertContentEquals(LucenePayloadHelper.encodeFloat(f), PayloadHelper.encodeFloat(f))
            assertEquals(
                LucenePayloadHelper.decodeFloat(LucenePayloadHelper.encodeFloat(f), 0).toRawBits(),
                PayloadHelper.decodeFloat(PayloadHelper.encodeFloat(f), 0).toRawBits(),
            )
        }
        for (i in listOf(0, 1, -1, 42, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertContentEquals(LucenePayloadHelper.encodeInt(i), PayloadHelper.encodeInt(i))
            assertEquals(
                LucenePayloadHelper.decodeInt(LucenePayloadHelper.encodeInt(i), 0),
                PayloadHelper.decodeInt(PayloadHelper.encodeInt(i), 0),
            )
        }

        val floatPairs = listOf("3.5", "-2.25")
        for (s in floatPairs) {
            val br = LuceneFloatEncoder().encode(s.toCharArray(), 0, s.length)
            assertContentEquals(br.bytes.copyOfRange(br.offset, br.offset + br.length), FloatEncoder.encode(s))
        }
        for (s in listOf("0", "42", "-17")) {
            val br = LuceneIntegerEncoder().encode(s.toCharArray(), 0, s.length)
            assertContentEquals(br.bytes.copyOfRange(br.offset, br.offset + br.length), IntegerEncoder.encode(s))
        }
        for (s in listOf("noun", "verb")) {
            val br = LuceneIdentityEncoder().encode(s.toCharArray(), 0, s.length)
            assertContentEquals(br.bytes.copyOfRange(br.offset, br.offset + br.length), IdentityEncoder.encode(s))
        }
    }

    @Test
    fun payloadTokenFiltersMatchLucene106() {
        val delimText = "alpha|2.5 beta gamma|0.75"
        val cases: List<Pair<LucenePayloadEncoder, PayloadEncoder>> = listOf(
            LuceneFloatEncoder() to FloatEncoder,
            LuceneIdentityEncoder() to IdentityEncoder,
        )
        for ((lEnc, kEnc) in cases) {
            val lSrc = LuceneWhitespaceTokenizer().apply { setReader(delimText.reader()) }
            val lStream = LuceneDelimitedPayloadTokenFilter(lSrc, '|', lEnc)
            val kOut = DelimitedPayloadTokenFilter('|', kEnc).filter(
                WhitespaceAnalyzer.tokenize("f", delimText).map { it.toAttributed() },
            )
            assertEquals(drainLucene(lStream), fromKucene(kOut))
        }

        val intText = "a|10 b|20 c"
        val lInt = LuceneDelimitedPayloadTokenFilter(
            LuceneWhitespaceTokenizer().apply { setReader(intText.reader()) },
            '|',
            LuceneIntegerEncoder(),
        )
        val kInt = DelimitedPayloadTokenFilter('|', IntegerEncoder).filter(
            WhitespaceAnalyzer.tokenize("f", intText).map { it.toAttributed() },
        )
        assertEquals(drainLucene(lInt), fromKucene(kInt))

        val classicText = "Lucene 10 indexed U.S.A."
        val lNum = LuceneNumericPayloadTokenFilter(
            LuceneClassicTokenizer().apply { setReader(classicText.reader()) },
            4.5f,
            "<NUM>",
        )
        val kClassic = ClassicTokenizer().tokenizeWithTypes("f", classicText).map { it.toAttributed() }
        assertEquals(drainLucene(lNum), fromKucene(NumericPayloadTokenFilter(4.5f, "<NUM>").filter(kClassic)))

        val lOff = LuceneTokenOffsetPayloadTokenFilter(
            LuceneClassicTokenizer().apply { setReader(classicText.reader()) },
        )
        assertEquals(drainLucene(lOff), fromKucene(TokenOffsetPayloadTokenFilter.filter(kClassic)))

        val lType = LuceneTypeAsPayloadTokenFilter(
            LuceneClassicTokenizer().apply { setReader(classicText.reader()) },
        )
        assertEquals(drainLucene(lType), fromKucene(TypeAsPayloadTokenFilter.filter(kClassic)))
    }

    @Test
    fun typePatternFlagTfAndKeywordFiltersMatchLucene106() {
        // 1. TypeTokenFilter (blacklist and whitelist)
        val classicText = "U.S.A. sent 42 packets"
        val kClassic = ClassicTokenizer().tokenizeWithTypes("f", classicText).map { it.toAttributed() }
        for (white in listOf(false, true)) {
            val lType = LuceneTypeTokenFilter(
                LuceneClassicTokenizer().apply { setReader(classicText.reader()) },
                setOf("<NUM>", "<ACRONYM>"),
                white,
            )
            val kType = TypeTokenFilter(setOf("<NUM>", "<ACRONYM>"), white).filter(kClassic)
            assertEquals(drainLucene(lType), fromKucene(kType), "useWhiteList=$white")
        }

        // 2. PatternTypingFilter -> TypeAsSynonymFilter -> DropIfFlaggedFilter
        val patternInput = "item-42 plain ticket-7 bar"
        val lSrc = LuceneWhitespaceTokenizer().apply { setReader(patternInput.reader()) }
        val lTyped = LucenePatternTypingFilter(
            lSrc,
            LucenePatternTypingFilter.PatternTypingRule(Pattern.compile("^item-(\\d+)$"), 1, "ITEM_\$1"),
            LucenePatternTypingFilter.PatternTypingRule(Pattern.compile("^(\\w+)-(\\d+)$"), 2, "\$1:\$2"),
        )
        val lSyn = LuceneTypeAsSynonymFilter(lTyped, "__", setOf("word"), 0)
        val lDrop = LuceneDropIfFlaggedFilter(lSyn, 1)

        val kPipe = DropIfFlaggedFilter(1).filter(
            TypeAsSynonymFilter(prefix = "__", ignore = setOf("word"), synFlagsMask = 0).filter(
                PatternTypingFilter(
                    PatternTypingRule(Regex("^item-(\\d+)$"), 1, "ITEM_\$1"),
                    PatternTypingRule(Regex("^(\\w+)-(\\d+)$"), 2, "\$1:\$2"),
                ).filter(WhitespaceAnalyzer.tokenize("f", patternInput).map { it.toAttributed() }),
            ),
        )
        assertEquals(drainLucene(lDrop), fromKucene(kPipe))

        // 3. DelimitedTermFrequencyTokenFilter
        val tfInput = "alpha|5 beta gamma|12"
        val lTf = LuceneDelimitedTermFrequencyTokenFilter(
            LuceneWhitespaceTokenizer().apply { setReader(tfInput.reader()) },
        )
        val kTf = DelimitedTermFrequencyTokenFilter().filter(
            WhitespaceAnalyzer.tokenize("f", tfInput).map { it.toAttributed() },
        )
        assertEquals(drainLucene(lTf), fromKucene(kTf))

        // 4. KeywordRepeatFilter + SetKeywordMarkerFilter + PatternKeywordMarkerFilter + PorterStemFilter
        val kwInput = "jumping boxes protected runner"
        val lKwSrc = LuceneWhitespaceTokenizer().apply { setReader(kwInput.reader()) }
        val lSetMarked = LuceneSetKeywordMarkerFilter(lKwSrc, CharArraySet(setOf("PROTECTED"), true))
        val lPatMarked = LucenePatternKeywordMarkerFilter(lSetMarked, Pattern.compile(".*er$"))
        val lRepeat = LuceneKeywordRepeatFilter(lPatMarked)
        val lStem = LucenePorterStemFilter(lRepeat)

        val kStart = WhitespaceAnalyzer.tokenize("f", kwInput).map { it.toAttributed() }
        val kSetMarked = SetKeywordMarkerFilter(setOf("PROTECTED"), ignoreCase = true).filter(kStart)
        val kPatMarked = PatternKeywordMarkerFilter(Regex(".*er$")).filter(kSetMarked)
        val kRepeat = KeywordRepeatFilter.filter(kPatMarked)
        val kStem = PorterStemFilter().asAttributed(respectKeyword = true).filter(kRepeat)
        assertEquals(drainLucene(lStem), fromKucene(kStem))
    }
}
