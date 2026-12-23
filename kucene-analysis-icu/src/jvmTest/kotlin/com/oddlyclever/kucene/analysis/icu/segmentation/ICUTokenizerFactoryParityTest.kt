package com.oddlyclever.kucene.analysis.icu.segmentation

import com.ibm.icu.text.RuleBasedBreakIterator as IcuRuleBasedBreakIterator
import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.OffsetAttribute
import com.oddlyclever.kucene.TypeAttribute
import com.oddlyclever.kucene.analysis.icu.dictionaries.ICUWordDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionarySource
import com.oddlyclever.kucene.analysis.icu.translit.ICUTransliterationRules
import com.oddlyclever.kucene.analysis.icu.translit.ICUTransliterators
import com.oddlyclever.kucene.store.ClasspathResourceLoader
import org.apache.lucene.analysis.Tokenizer as LuceneTokenizer
import org.apache.lucene.analysis.icu.segmentation.ICUTokenizerFactory as LuceneICUTokenizerFactory
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute as LuceneCharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute as LuceneOffsetAttribute
import org.apache.lucene.analysis.tokenattributes.TypeAttribute as LuceneTypeAttribute
import org.apache.lucene.util.ResourceLoader as LuceneResourceLoader
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.StringReader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Differential parity tests for [ICUTokenizerFactory] `rulefiles` and [RuleBasedBreakIterator.fromRules]
 * against Apache Lucene 10.6.0 and ICU4J 77.1.
 */
class ICUTokenizerFactoryParityTest {
    private inline fun withFullIcuData(block: () -> Unit) {
        try {
            ICUWordDictionaries.install()
            ICUTransliterationRules.install()
            block()
        } finally {
            ICUDictionaries.register(EMPTY_DICT)
            ICUTransliterators.clear()
        }
    }

    private fun runParity(
        input: String,
        args: Map<String, String>,
        resources: Map<String, String> = emptyMap(),
    ) {
        val luceneFactory = LuceneICUTokenizerFactory(HashMap(args))
        val luceneLoader = object : LuceneResourceLoader {
            override fun openResource(resource: String): InputStream {
                val content = resources[resource] ?: error("Missing test resource: $resource")
                return ByteArrayInputStream(content.toByteArray(Charsets.UTF_8))
            }

            override fun <T : Any> findClass(cname: String, expectedType: Class<T>): Class<out T> =
                throw UnsupportedOperationException()
        }
        luceneFactory.inform(luceneLoader)
        val lTok: LuceneTokenizer = luceneFactory.create()
        lTok.setReader(StringReader(input))
        val lTerm = lTok.addAttribute(LuceneCharTermAttribute::class.java)
        val lOff = lTok.addAttribute(LuceneOffsetAttribute::class.java)
        val lType = lTok.addAttribute(LuceneTypeAttribute::class.java)
        val expected = ArrayList<List<Any>>()
        lTok.reset()
        while (lTok.incrementToken()) {
            expected.add(listOf(lTerm.toString(), lOff.startOffset(), lOff.endOffset(), lType.type()))
        }
        lTok.end()
        lTok.close()

        val kuceneFactory = ICUTokenizerFactory(args)
        val kuceneLoader = ClasspathResourceLoader(
            resources = resources.mapValues { (_, v) -> v.encodeToByteArray() },
        )
        kuceneFactory.inform(kuceneLoader)
        val kTok = kuceneFactory.create()
        kTok.setReader(input)
        val kTerm = kTok.addAttribute(CharTermAttribute::class)
        val kOff = kTok.addAttribute(OffsetAttribute::class)
        val kType = kTok.addAttribute(TypeAttribute::class)
        val actual = ArrayList<List<Any>>()
        kTok.reset()
        while (kTok.incrementToken()) {
            actual.add(listOf(kTerm.toString(), kOff.startOffset(), kOff.endOffset(), kType.type()))
        }
        kTok.end()
        kTok.close()

        assertEquals(expected, actual, "ICUTokenizerFactory mismatch for args=$args")
    }

    @Test
    fun luceneTestICUTokenizerFactorySuiteMatchesExactly() = withFullIcuData {
        // TestICUTokenizerFactory.testMixedText
        runParity(
            input = "การที่ได้ต้องแสดงว่างานดี  This is a test ກວ່າດອກ",
            args = emptyMap(),
        )

        // TestICUTokenizerFactory.testTokenizeLatinOnWhitespaceOnly
        runParity(
            input = "  Don't,break.at?/(punct)!  \u201Cnice\u201D\r\n\r\n85_At:all; `really\" +2=3$5,&813 !@#%$^)(*@#$   ",
            args = mapOf(ICUTokenizerFactory.RULEFILES to "Latn:Latin-break-only-on-whitespace.rbbi"),
            resources = mapOf("Latin-break-only-on-whitespace.rbbi" to WHITESPACE_ONLY_RBBI),
        )

        // TestICUTokenizerFactory.testTokenizeLatinDontBreakOnHyphens
        runParity(
            input = "One-two punch.  Brang-, not brung-it.  This one--not that one--is the right one, -ish.",
            args = mapOf(ICUTokenizerFactory.RULEFILES to "Latn:Latin-dont-break-on-hyphens.rbbi"),
            resources = mapOf("Latin-dont-break-on-hyphens.rbbi" to DONT_BREAK_HYPHENS_RBBI),
        )

        // TestICUTokenizerFactory.testKeywordTokenizeCyrillicAndThai
        runParity(
            input = "Some English.  Немного русский.  ข้อความภาษาไทยเล็ก ๆ น้อย ๆ  More English.",
            args = mapOf(ICUTokenizerFactory.RULEFILES to "Cyrl:KeywordTokenizer.rbbi,Thai:KeywordTokenizer.rbbi"),
            resources = mapOf("KeywordTokenizer.rbbi" to KEYWORD_RBBI),
        )

        // TestICUTokenizerFactory.testBogusArguments
        val err = assertFailsWith<IllegalArgumentException> {
            ICUTokenizerFactory(mapOf("bogusArg" to "bogusValue"))
        }
        assertTrue(err.message!!.contains("Unknown parameters"))
    }

    @Test
    fun compiledRbbiMatchesIcu4jAcrossBuiltinAndCustomRuleFiles() = withFullIcuData {
        val sampleText = buildString {
            append("Hello world! Don't stop 123.45 1,000 a_b One-two punch.  ")
            append("Brang-, brung-it.  one--two -ish.\r\n\n")
            append("שלום ג'ון \"א\"ב\" ")
            append("カタカナ アイウ 漢字 ひらがな 한국어 ")
            append("👨‍❤️‍👩 🇺🇸🇩🇪 ")
            append("သက်ဝင်လှုပ်ရှားစေပြီး ၁၂၃ ")
            append("ก\u0301 ข\u0E31\u0E49 การที่ได้ต้องแสดงว่างานดี ")
            append("85_At:all; +2=3$5,&813 !@#%$^")
        }

        val defaultRules = DONT_BREAK_HYPHENS_RBBI.replace(
            "\$MidLetter          = [\\p{Word_Break = MidLetter}\$Dash];",
            "\$MidLetter          = [\\p{Word_Break = MidLetter}];",
        )
        val ruleSets = listOf(
            "DefaultRules" to defaultRules,
            "WhitespaceOnly" to WHITESPACE_ONLY_RBBI,
            "DontBreakHyphens" to DONT_BREAK_HYPHENS_RBBI,
            "Keyword" to KEYWORD_RBBI,
            "MyanmarSyllableRules" to MYANMAR_SYLLABLE_RBBI,
            "Lookahead" to "!!forward;\n[a-z]+ / [0-9] {200};\n.;",
        )

        for ((name, rules) in ruleSets) {
            val stripped = rules.lineSequence()
                .joinToString("\n") { if (it.startsWith("#")) "" else it }
            val expectedIter = IcuRuleBasedBreakIterator(stripped)
            expectedIter.setText(sampleText)
            val expected = ArrayList<Pair<Int, Int>>()
            var eb = expectedIter.next()
            while (eb != IcuRuleBasedBreakIterator.DONE) {
                expected.add(eb to expectedIter.ruleStatus)
                eb = expectedIter.next()
            }

            val actualIter = RuleBasedBreakIterator.fromRules(stripped)
            actualIter.setText(sampleText)
            val actual = ArrayList<Pair<Int, Int>>()
            var ab = actualIter.next()
            while (ab != RuleBasedBreakIterator.DONE) {
                actual.add(ab to actualIter.getRuleStatus())
                ab = actualIter.next()
            }

            assertEquals(expected, actual, "RBBI compiled mismatch for $name")
        }
    }

    private companion object {
        val EMPTY_DICT = object : ICUDictionarySource {
            override fun dictionaryFile(key: String): ByteArray? = null
        }

        const val KEYWORD_RBBI = """
            # Keep everything as a single token with WORD_LETTER status.
            .+ {200};
        """

        val WHITESPACE_ONLY_RBBI = """
            !!forward;
            ${'$'}Whitespace = [\p{Whitespace}];
            ${'$'}NonWhitespace = [\P{Whitespace}];
            ${'$'}Letter = [\p{Letter}];
            ${'$'}Number = [\p{Number}];
            ${'$'}Whitespace;
            ${'$'}NonWhitespace* ${'$'}Letter ${'$'}NonWhitespace* {200};
            ${'$'}NonWhitespace* ${'$'}Number ${'$'}NonWhitespace* {100};
            ${'$'}NonWhitespace+ {1};
        """.trimIndent()

        val DONT_BREAK_HYPHENS_RBBI = """
            !!chain;
            !!quoted_literals_only;
            ${'$'}CR                 = [\p{Word_Break = CR}];
            ${'$'}LF                 = [\p{Word_Break = LF}];
            ${'$'}Newline            = [\p{Word_Break = Newline}];
            ${'$'}Extend             = [\p{Word_Break = Extend}];
            ${'$'}ZWJ                = [\p{Word_Break = ZWJ}];
            ${'$'}Regional_Indicator = [\p{Word_Break = Regional_Indicator}];
            ${'$'}Format             = [\p{Word_Break = Format}];
            ${'$'}Katakana           = [\p{Word_Break = Katakana}];
            ${'$'}Hebrew_Letter      = [\p{Word_Break = Hebrew_Letter}];
            ${'$'}ALetter            = [\p{Word_Break = ALetter}];
            ${'$'}Single_Quote       = [\p{Word_Break = Single_Quote}];
            ${'$'}Double_Quote       = [\p{Word_Break = Double_Quote}];
            ${'$'}MidNumLet          = [\p{Word_Break = MidNumLet}];
            ${'$'}Dash               = [\N{HYPHEN-MINUS}
                                   \N{HYPHEN}
                                   \N{EN DASH}
                                   \N{MINUS SIGN}
                                   \N{SMALL HYPHEN-MINUS}
                                   \N{FULLWIDTH HYPHEN-MINUS}];
            ${'$'}MidLetter          = [\p{Word_Break = MidLetter}${'$'}Dash];
            ${'$'}MidNum             = [\p{Word_Break = MidNum}];
            ${'$'}Numeric            = [\p{Word_Break = Numeric}[[:Decomposition_Type=Wide:]&[:General_Category=Decimal_Number:]]];
            ${'$'}ExtendNumLet       = [\p{Word_Break = ExtendNumLet}];
            ${'$'}WSegSpace          = [\p{Word_Break = WSegSpace}];
            ${'$'}Extended_Pict      = [:ExtPict:];
            ${'$'}Han                = [:Han:];
            ${'$'}Hiragana           = [:Hiragana:];
            ${'$'}Control        = [\p{Grapheme_Cluster_Break = Control}];
            ${'$'}HangulSyllable = [\uac00-\ud7a3];
            ${'$'}ComplexContext = [:LineBreak = Complex_Context:];
            ${'$'}KanaKanji      = [${'$'}Han ${'$'}Hiragana ${'$'}Katakana];
            ${'$'}dictionaryCJK  = [${'$'}Han ${'$'}Hiragana ${'$'}HangulSyllable];
            ${'$'}dictionary     = [${'$'}ComplexContext];
            ${'$'}ALetterPlus  = [${'$'}ALetter-${'$'}dictionaryCJK [${'$'}ComplexContext-${'$'}Extend-${'$'}Control]];
            ${'$'}KatakanaEx           = ${'$'}Katakana           (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}Hebrew_LetterEx      = ${'$'}Hebrew_Letter      (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}ALetterEx            = ${'$'}ALetterPlus        (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}Single_QuoteEx       = ${'$'}Single_Quote       (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}Double_QuoteEx       = ${'$'}Double_Quote       (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}MidNumLetEx          = ${'$'}MidNumLet          (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}MidLetterEx          = ${'$'}MidLetter          (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}MidNumEx             = ${'$'}MidNum             (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}NumericEx            = ${'$'}Numeric            (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}ExtendNumLetEx       = ${'$'}ExtendNumLet       (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}Regional_IndicatorEx = ${'$'}Regional_Indicator (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}Ideographic    = [\p{Ideographic}];
            ${'$'}HiraganaEx     = ${'$'}Hiragana     (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}IdeographicEx  = ${'$'}Ideographic  (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            ${'$'}CR ${'$'}LF;
            ${'$'}ZWJ ${'$'}Extended_Pict;
            ${'$'}WSegSpace ${'$'}WSegSpace;
            [^${'$'}CR ${'$'}LF ${'$'}Newline]? (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)+;
            ${'$'}NumericEx {100};
            ${'$'}ALetterEx {200};
            ${'$'}HangulSyllable {200};
            ${'$'}Hebrew_LetterEx {200};
            ${'$'}KatakanaEx {300};
            ${'$'}HiraganaEx {300};
            ${'$'}IdeographicEx {400};
            ${'$'}Extended_Pict (${'$'}Extend | ${'$'}Format | ${'$'}ZWJ)*;
            (${'$'}ALetterEx | ${'$'}Hebrew_LetterEx) (${'$'}ALetterEx | ${'$'}Hebrew_LetterEx) {200};
            (${'$'}ALetterEx | ${'$'}Hebrew_LetterEx) (${'$'}MidLetterEx | ${'$'}MidNumLetEx | ${'$'}Single_QuoteEx) (${'$'}ALetterEx | ${'$'}Hebrew_LetterEx) {200};
            ${'$'}Hebrew_LetterEx ${'$'}Single_QuoteEx {200};
            ${'$'}Hebrew_LetterEx ${'$'}Double_QuoteEx ${'$'}Hebrew_LetterEx {200};
            ${'$'}NumericEx ${'$'}NumericEx {100};
            (${'$'}ALetterEx | ${'$'}Hebrew_LetterEx) ${'$'}NumericEx {200};
            ${'$'}NumericEx (${'$'}ALetterEx | ${'$'}Hebrew_LetterEx) {200};
            ${'$'}NumericEx (${'$'}MidNumEx | ${'$'}MidNumLetEx | ${'$'}Single_QuoteEx) ${'$'}NumericEx {100};
            ${'$'}KatakanaEx ${'$'}KatakanaEx {300};
            ${'$'}ALetterEx       ${'$'}ExtendNumLetEx {200};
            ${'$'}Hebrew_LetterEx ${'$'}ExtendNumLetEx {200};
            ${'$'}NumericEx       ${'$'}ExtendNumLetEx {100};
            ${'$'}KatakanaEx      ${'$'}ExtendNumLetEx {300};
            ${'$'}ExtendNumLetEx  ${'$'}ExtendNumLetEx {200};
            ${'$'}ExtendNumLetEx  ${'$'}ALetterEx      {200};
            ${'$'}ExtendNumLetEx  ${'$'}Hebrew_Letter  {200};
            ${'$'}ExtendNumLetEx  ${'$'}NumericEx      {100};
            ${'$'}ExtendNumLetEx  ${'$'}KatakanaEx     {300};
            ^${'$'}Regional_IndicatorEx ${'$'}Regional_IndicatorEx;
            ${'$'}HangulSyllable ${'$'}HangulSyllable {200};
            .;
        """.trimIndent()

        val MYANMAR_SYLLABLE_RBBI = """
            ${'$'}Consonant            = [:Indic_Syllabic_Category = Consonant:];
            ${'$'}ConsonantPlaceholder = [:Indic_Syllabic_Category = Consonant_Placeholder:];
            ${'$'}VowelIndependent     = [:Indic_Syllabic_Category = Vowel_Independent:];
            ${'$'}Virama               = [:Indic_Syllabic_Category = Invisible_Stacker:];
            ${'$'}Asat                 = [:Indic_Syllabic_Category = Pure_Killer:];
            ${'$'}Cons = ${'$'}Consonant | ${'$'}ConsonantPlaceholder | ${'$'}VowelIndependent;
            ${'$'}WordJoin = [:Line_Break=Word_Joiner:];
            ${'$'}Extend       = [\p{Word_Break = Extend}];
            ${'$'}Format       = [\p{Word_Break = Format}];
            ${'$'}MidNumLet    = [\p{Word_Break = MidNumLet}];
            ${'$'}MidNum       = [\p{Word_Break = MidNum}];
            ${'$'}Numeric      = [\p{Word_Break = Numeric}];
            ${'$'}ExtendNumLet = [\p{Word_Break = ExtendNumLet}];
            ${'$'}MidNumLetEx    = ${'$'}MidNumLet    (${'$'}Extend | ${'$'}Format)*;
            ${'$'}MidNumEx       = ${'$'}MidNum       (${'$'}Extend | ${'$'}Format)*;
            ${'$'}NumericEx      = ${'$'}Numeric      (${'$'}Extend | ${'$'}Format)*;
            ${'$'}ExtendNumLetEx = ${'$'}ExtendNumLet (${'$'}Extend | ${'$'}Format)*;
            ${'$'}ConsEx = ${'$'}Cons (${'$'}Extend | ${'$'}Format)*;
            ${'$'}AsatEx = ${'$'}Cons ${'$'}Asat (${'$'}Virama ${'$'}ConsEx)? (${'$'}Extend | ${'$'}Format)*;
            ${'$'}MyanmarSyllableEx = ${'$'}ConsEx (${'$'}Virama ${'$'}ConsEx)? (${'$'}AsatEx)*;
            ${'$'}MyanmarJoinedSyllableEx = ${'$'}MyanmarSyllableEx (${'$'}WordJoin ${'$'}MyanmarSyllableEx)*;
            !!forward;
            ${'$'}MyanmarJoinedSyllableEx {200};
            ${'$'}NumericEx ${'$'}ExtendNumLetEx? ((${'$'}MidNumEx | ${'$'}MidNumLetEx)? ${'$'}NumericEx ${'$'}ExtendNumLetEx?)* {100};
        """.trimIndent()
    }
}
