package com.oddlyclever.kucene.analysis.icu

import com.ibm.icu.lang.UCharacter
import com.ibm.icu.lang.UProperty
import com.ibm.icu.lang.UScript
import com.ibm.icu.text.UnicodeSet as IcuUnicodeSet
import com.ibm.icu.util.UResourceBundle
import com.oddlyclever.kucene.Token
import org.apache.lucene.analysis.icu.ICUFoldingFilterFactory as LuceneICUFoldingFilterFactory
import org.apache.lucene.analysis.icu.ICUNormalizer2FilterFactory as LuceneICUNormalizer2FilterFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Verifies [UnicodeSet] property expressions range-for-range against ICU4J 77.1 across every
 * binary property, every enumerated/int property, `General_Category_Mask`, `Script`,
 * `Script_Extensions`, `Age`, `Numeric_Value`, POSIX/special shorthands, transliteration rule
 * patterns, compound set algebra, and Lucene filter factory integration.
 */
class UnicodeSetPropertyParityTest {
    private fun assertSetMatches(pattern: String) {
        val icu = IcuUnicodeSet(pattern)
        val expected = IntArray(icu.rangeCount * 2)
        for (i in 0 until icu.rangeCount) {
            expected[2 * i] = icu.getRangeStart(i)
            expected[2 * i + 1] = icu.getRangeEnd(i)
        }
        val actual = UnicodeSet(pattern).toRanges()
        assertEquals(
            expected.toList(),
            actual.toList(),
            "UnicodeSet mismatch for pattern: $pattern",
        )
    }

    @Test
    fun everyBinaryPropertyMatchesIcu4j() {
        for (p in UProperty.BINARY_START until UProperty.BINARY_LIMIT) {
            val longName = UCharacter.getPropertyName(p, UProperty.NameChoice.LONG)
            val shortName = UCharacter.getPropertyName(p, UProperty.NameChoice.SHORT)
            assertSetMatches("[:$longName:]")
            assertSetMatches("[:^$longName:]")
            assertSetMatches("[:$longName=True:]")
            assertSetMatches("[:$longName=No:]")
            assertSetMatches("\\p{$longName}")
            assertSetMatches("\\P{$longName}")
            if (!shortName.isNullOrEmpty() && shortName != longName) {
                assertSetMatches("[:$shortName:]")
                assertSetMatches("[:$shortName=F:]")
            }
        }
    }

    @Test
    fun everyIntPropertyAndValueMatchesIcu4j() {
        for (p in UProperty.INT_START until UProperty.INT_LIMIT) {
            val propLong = UCharacter.getPropertyName(p, UProperty.NameChoice.LONG)
            val propShort = UCharacter.getPropertyName(p, UProperty.NameChoice.SHORT)
            val min = UCharacter.getIntPropertyMinValue(p)
            val max = UCharacter.getIntPropertyMaxValue(p)
            val observed = LinkedHashSet<Int>()
            for (v in min..max) observed.add(v)
            if (p == 4122) { // Indic_Conjunct_Break
                observed.addAll(listOf(0, 1, 2, 3))
            }
            for (v in observed) {
                val valLong = UCharacter.getPropertyValueName(p, v, UProperty.NameChoice.LONG)
                val valShort = UCharacter.getPropertyValueName(p, v, UProperty.NameChoice.SHORT)
                if (!valLong.isNullOrEmpty()) {
                    assertSetMatches("[:$propLong=$valLong:]")
                    assertSetMatches("\\p{$propShort=$valLong}")
                }
                if (!valShort.isNullOrEmpty() && valShort != valLong) {
                    assertSetMatches("[:$propShort=$valShort:]")
                }
            }
        }
    }

    @Test
    fun specialPropertiesScriptsMasksAgeAndNumericValueMatchIcu4j() {
        val patterns = listOf(
            "[:Any:]", "[:^Any:]", "[:ASCII:]", "[:^ASCII:]", "[:Assigned:]", "[:^Assigned:]",
            "[:L:]", "[:LC:]", "[:Cased_Letter:]", "[:M:]", "[:N:]", "[:P:]", "[:S:]", "[:Z:]", "[:C:]",
            "[:Other:]", "[:Cn:]", "[:Unassigned:]", "[:Nonspacing Mark:]", "[:Mn:]",
            "[:alpha:]", "[:digit:]", "[:alnum:]", "[:blank:]", "[:cntrl:]", "[:graph:]",
            "[:lower:]", "[:print:]", "[:punct:]", "[:space:]", "[:upper:]", "[:xdigit:]",
            "[:General_Category=Letter:]", "[:General_Category_Mask=L:]", "[:gcm=LC:]",
            "[:Script=Latin:]", "[:sc=Latn:]", "[:Latin:]", "[:Latn:]",
            "[:Script=Inherited:]", "[:Script=Qaai:]", "[:sc=Zinh:]",
            "[:scx=Han:]", "[:Script_Extensions=Hani:]", "[:scx=Deva:]",
            "[:Block=Arabic:]", "[:blk=Basic_Latin:]", "[:Block=Thaana:]",
            "[:ccc=0:]", "[:ccc=NR:]", "[:ccc=Not_Reordered:]", "[:ccc=230:]", "[:ccc=Above:]", "[:ccc=A:]",
            "[:ccc=9:]", "[:ccc=Kana_Voicing:]", "[:lccc=230:]", "[:tccc=Above:]",
            "[:age=0.0:]", "[:age=1.1:]", "[:age=5.0:]", "[:age=16:]", "[:age=16.0:]", "[:age=17.0:]",
            "[:nv=0:]", "[:nv=0.0:]", "[:nv=0.5:]", "[:nv=-0.5:]", "[:nv=100:]", "[:nv=1e2:]", "[:nv=NaN:]",
            "[:^Cased=No:]", "\\P{Script=Greek}",
            // Complex compounds from SegmentationDataGeneratorTest and ICU transliteration rules
            "[[:Extended_Pictographic:]&[:Unassigned:]]",
            "[\\p{Word_Break = Extend}-[:Han:]]",
            "[[\\p{Word_Break = ALetter}]-[[:Han:][:Hiragana:][:Katakana:][\\uac00-\\ud7a3]][[:LineBreak = Complex_Context:]-[\\p{Word_Break = Extend}-[:Han:]]-[\\p{Grapheme_Cluster_Break = Control}]]]",
            "[[:Latin:][:Common:][:Inherited:][〇]]",
            "[[:Latin:]-[:Lu:]]",
            "[\\p{L}&\\p{Greek}]",
            "[^\\p{Mn}]",
            "[[:Han:]-[\\p{Ideographic}]]",
        )
        for (p in patterns) {
            assertSetMatches(p)
        }
        // Check Script_Extensions across sample of scripts
        for (sc in listOf(UScript.HAN, UScript.HIRAGANA, UScript.LATIN, UScript.ARABIC, UScript.DEVANAGARI, UScript.CYRILLIC)) {
            assertSetMatches("[:scx=${UScript.getShortName(sc)}:]")
        }
    }

    @Test
    fun allIcuTransliteratorRulePropertyExpressionsMatchIcu4j() {
        val root = UResourceBundle.getBundleInstance("com/ibm/icu/impl/data/icudata/translit", "root")
        val rbtIds = root.get("RuleBasedTransliteratorIDs")
        val pat = Regex("\\[:[^\\]]+:\\]|\\\\[pP]\\{[^}]+\\}")
        val exprs = LinkedHashSet<String>()
        for (i in 0 until rbtIds.size) {
            val kind = rbtIds.get(i).get(0)
            if (kind.key != "alias") {
                val rules = kind.getString("resource")
                for (m in pat.findAll(rules)) {
                    exprs.add(m.value)
                }
            }
        }
        assertTrue(exprs.size >= 70, "Expected >= 70 transliteration property expressions, got ${exprs.size}")
        for (expr in exprs) {
            assertSetMatches(expr)
        }
    }

    @Test
    fun errorHandlingAndNamePropertyGuard() {
        assertFailsWith<IllegalArgumentException> { UnicodeSet("\\p{^Greek}") }
        assertFailsWith<IllegalArgumentException> { UnicodeSet("[:Cased≠No:]") }
        assertFailsWith<IllegalArgumentException> { UnicodeSet("[:UnknownProp:]") }
        assertFailsWith<IllegalArgumentException> { UnicodeSet("[:Script=NotAScript:]") }
        assertFailsWith<IllegalArgumentException> { UnicodeSet("[:Script=:]") }
        assertFailsWith<UnsupportedOperationException> { UnicodeSet("[:Name=SPACE:]") }
    }

    @Test
    fun normalizerFactoriesAcceptPropertyFiltersMatchingLucene() {
        val sample = "ÁÉÍÓÚ αβγ ΣΤ"
        for (filter in listOf("[:Latin:]", "[^\\p{Mn}]", "[:Lu:]")) {
            val kuceneOut = ICUNormalizer2FilterFactory(mapOf("filter" to filter))
                .create().filter(listOf(Token(sample, 0, 0, sample.length))).single().term
            val lNorm = LuceneICUNormalizer2FilterFactory(mutableMapOf("filter" to filter))
            assertEquals(
                normalizeViaLucene(lNorm::create, sample),
                kuceneOut,
                "ICUNormalizer2FilterFactory mismatch with filter $filter",
            )

            val foldOut = ICUFoldingFilterFactory(mapOf("filter" to filter))
                .create().filter(listOf(Token(sample, 0, 0, sample.length))).single().term
            val lFold = LuceneICUFoldingFilterFactory(mutableMapOf("filter" to filter))
            assertEquals(
                normalizeViaLucene(lFold::create, sample),
                foldOut,
                "ICUFoldingFilterFactory mismatch with filter $filter",
            )
        }
    }

    private fun normalizeViaLucene(
        factory: (org.apache.lucene.analysis.TokenStream) -> org.apache.lucene.analysis.TokenStream,
        input: String,
    ): String {
        val kw = org.apache.lucene.analysis.core.KeywordTokenizer()
        kw.setReader(java.io.StringReader(input))
        val ts = factory(kw)
        val term = ts.addAttribute(org.apache.lucene.analysis.tokenattributes.CharTermAttribute::class.java)
        ts.reset()
        check(ts.incrementToken())
        val out = term.toString()
        ts.end()
        ts.close()
        return out
    }
}
