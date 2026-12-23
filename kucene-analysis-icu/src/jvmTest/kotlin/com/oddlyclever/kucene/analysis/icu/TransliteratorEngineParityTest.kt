package com.oddlyclever.kucene.analysis.icu

import com.ibm.icu.text.Transliterator as IcuTransliterator
import com.ibm.icu.text.UnicodeSet as IcuUnicodeSet
import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.icu.dictionaries.ICUWordDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionarySource
import com.oddlyclever.kucene.analysis.icu.translit.ICUTransliterators
import com.oddlyclever.kucene.analysis.icu.translit.Transliterator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Verifies Stage A of `#282`: algorithmic built-in transliterators, compound IDs & filters, custom
 * rule compilation/execution (`Transliterator.createFromRules`), `ICUTransformFilter` optimizer, and
 * `ICUTransformFilterFactory` parity against ICU4J 77.1 and Lucene 10.6.0.
 */
class TransliteratorEngineParityTest {
    private fun assertTranslitParity(id: String, input: String, dir: Int = Transliterator.FORWARD) {
        ICUTransliterators.clear()
        val icuDir = if (dir == Transliterator.FORWARD) IcuTransliterator.FORWARD else IcuTransliterator.REVERSE
        val expected = IcuTransliterator.getInstance(id, icuDir).transliterate(input)
        val actual = Transliterator.getInstance(id, dir).transliterate(input)
        assertEquals(expected, actual, "Mismatch for id=\"$id\" dir=$dir on \"$input\"")
    }

    private fun assertCustomRuleParity(rules: String, input: String, dir: Int = Transliterator.FORWARD) {
        val icuDir = if (dir == Transliterator.FORWARD) IcuTransliterator.FORWARD else IcuTransliterator.REVERSE
        val expected = IcuTransliterator.createFromRules("test", rules, icuDir).transliterate(input)
        val actual = Transliterator.createFromRules("test", rules, dir).transliterate(input)
        assertEquals(expected, actual, "Mismatch for rules=\"$rules\" dir=$dir on \"$input\"")
    }

    @Test
    fun algorithmicBuiltInsMatchIcu4j() {
        val sample = "Hello, WORLD! 123 \uD83D\uDCA9 ΑΣ Σ\u0301 ΑΣΑ ﬁ Ångström a\u0301 \u01F3 'hello' (abc)"
        val ids = listOf(
            "Null", "Any-Null",
            "Remove", "Any-Remove",
            "NFC", "NFD", "NFKC", "NFKD", "FCC", "FCD",
            "Lower", "Upper", "Title", "CaseFold",
            "Any-Hex", "Any-Hex/Java", "Any-Hex/Unicode", "Any-Hex/C",
            "Any-Hex/XML", "Any-Hex/XML10", "Any-Hex/Perl", "Any-Hex/Plain",
        )
        for (id in ids) {
            assertTranslitParity(id, sample)
        }
        // Unescape variants round-trip back cleanly matching ICU4J
        val hexIds = listOf("Any-Hex", "Any-Hex/Java", "Any-Hex/Unicode", "Any-Hex/C", "Any-Hex/XML", "Any-Hex/XML10", "Any-Hex/Perl")
        val unescIds = listOf("Hex-Any", "Hex-Any/Java", "Hex-Any/Unicode", "Hex-Any/C", "Hex-Any/XML", "Hex-Any/XML10", "Hex-Any/Perl")
        for (i in hexIds.indices) {
            val encoded = Transliterator.getInstance(hexIds[i]).transliterate(sample)
            assertTranslitParity(unescIds[i], encoded)
        }
        // Reverse algorithmic normalization / remove / hex
        assertTranslitParity("NFD", "A\u030Angstro\u0308m", Transliterator.REVERSE)
        assertTranslitParity("NFC", "\u00C5ngstr\u00F6m", Transliterator.REVERSE)
        assertTranslitParity("Any-Hex/C", "A\\u0042\\U0001F4A9", Transliterator.REVERSE)
        // BreakInternal on English (no dictionary needed) and Thai/Japanese (with dictionaries installed)
        assertTranslitParity("Any-BreakInternal", "hello world 123")
        try {
            ICUWordDictionaries.install()
            assertTranslitParity("Any-BreakInternal", "helloWorld ประเทศไทย 日本語テスト")
        } finally {
            ICUDictionaries.register(object : ICUDictionarySource {
                override fun dictionaryFile(key: String): ByteArray? = null
            })
        }
    }

    @Test
    fun compoundIdsAndFiltersMatchIcu4j() {
        val sample = "Alphabētikós Katálogos Ångström 123"
        val ids = listOf(
            "NFD; [:Nonspacing Mark:] Remove",
            "NFD; [:Nonspacing Mark:] Remove; NFC",
            "[:Latin:] Upper",
            "[:Latin:] Upper; [:Lu:] Lower",
            "[a-z]; NFD; [:Nonspacing Mark:] Remove; Upper",
            "Any-NFD; [:Mn:] Any-Remove; Any-NFC; Lower",
        )
        for (id in ids) {
            assertTranslitParity(id, sample)
        }
        // Reverse direction of compound IDs
        assertTranslitParity("NFD; Any-Hex/Unicode", "\u00C5", Transliterator.FORWARD)
        assertTranslitParity("NFD; Any-Hex/Unicode", "U+0041U+030A", Transliterator.REVERSE)
    }

    @Test
    fun customRulesMatchLuceneAndIcu4j() {
        // Matches Lucene TestICUTransformFilter cases
        assertCustomRuleParity("a > b; b > c;", "abacadaba")
        assertCustomRuleParity("c { a > b; a > d;", "caa")
        assertCustomRuleParity("\\U00020087 > x;", "foo\uD840\uDC87bar")

        // Bidirectional, context, anchors, quantifiers, segments, cursor |/@, variables, functions, pragmas
        assertCustomRuleParity("ab <> xy; ^ c > START; [aeiou] > '*'; z \$ > END;", "cabz cz")
        assertCustomRuleParity("\$v = [aeiou]; (\$v) > \$1\$1;", "abed")
        assertCustomRuleParity("\$vowel = [aeiou]; (\$vowel+) > &Any-Upper(\$1);", "aboeiu xyz")
        assertCustomRuleParity("a > | b; b > c;", "a")
        assertCustomRuleParity("a > b |; b > c;", "a")
        assertCustomRuleParity("a > |@ xy; y > Y;", "a")
        assertCustomRuleParity("a > @| xy; a { x > X;", "a")
        assertCustomRuleParity(":: [a-f]; a > z; g > z;", "abcdefg")
        assertCustomRuleParity(":: NFD; [:Mn:] > ; :: NFC;", "Café Ångström")
        assertCustomRuleParity("([[:Letter:]-[:Lu:]]+) > 'word:' \$1;", "abc XYZ def")
    }

    @Test
    fun optimizerAndFactoryMatchLucene() {
        ICUTransliterators.clear()

        // Mirrors TestICUTransformFilter.testOptimizer & testOptimizerSurrogate
        val custom = Transliterator.createFromRules("test", "a > b; b > c;", Transliterator.FORWARD)
        assertNull(custom.getFilter())
        ICUTransformFilter(custom)
        assertEquals(UnicodeSet("[ab]"), custom.getFilter())

        val supp = Transliterator.createFromRules("test", "\\U00020087 > x;", Transliterator.FORWARD)
        assertNull(supp.getFilter())
        ICUTransformFilter(supp)
        assertEquals(UnicodeSet("[\\U00020087]"), supp.getFilter())

        val strip = ICUTransformFilterFactory(mapOf("id" to "NFD; [:Nonspacing Mark:] Remove"))
            .create()
            .filter(listOf(Token("Alphabētikós", 0, 0, 12)))
        assertEquals("Alphabetikos", strip.single().term)

        val empty = ICUTransformFilterFactory(mapOf("id" to "NFD; Lower"))
            .create()
            .filter(listOf(Token("", 0, 0, 0)))
        assertEquals("", empty.single().term)

        val badArg = assertFailsWith<IllegalArgumentException> {
            ICUTransformFilterFactory(mapOf("id" to "Null", "bogusArg" to "x"))
        }
        assertTrue(badArg.message!!.contains("Unknown parameters"))

        // Without optional kucene-analysis-icu-translit registered, built-in rule IDs and Any-Name refuse cleanly
        val ruleErr = assertFailsWith<UnsupportedOperationException> {
            Transliterator.getInstance("Traditional-Simplified")
        }
        assertTrue(ruleErr.message!!.contains("kucene-analysis-icu-translit"))

        val nameErr = assertFailsWith<UnsupportedOperationException> {
            Transliterator.getInstance("Any-Name").transliterate("A")
        }
        assertTrue(nameErr.message!!.contains("kucene-analysis-icu-translit"))
    }
}
