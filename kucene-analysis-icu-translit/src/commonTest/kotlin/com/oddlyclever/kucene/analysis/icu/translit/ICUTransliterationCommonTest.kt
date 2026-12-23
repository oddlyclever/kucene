package com.oddlyclever.kucene.analysis.icu.translit

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.icu.ICUTransformFilter
import com.oddlyclever.kucene.analysis.icu.ICUTransformFilterFactory
import com.oddlyclever.kucene.analysis.icu.UnicodeSet
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Cross-platform smoke tests verifying [ICUTransliterationRules] on JVM, Native, JS, and WasmJS. */
class ICUTransliterationCommonTest {
    @Test
    fun builtInRuleTransliteratorsAndNamesWorkAcrossAllTargets() {
        ICUTransliterationRules.install()

        assertEquals("简化字", Transliterator.getInstance("Traditional-Simplified").transliterate("簡化字"))
        assertEquals("ひらがな", Transliterator.getInstance("Katakana-Hiragana").transliterate("ヒラガナ"))
        assertEquals("ｱﾙｱﾉﾘｳ", Transliterator.getInstance("Fullwidth-Halfwidth").transliterate("アルアノリウ"))
        assertEquals("Alphabetikos", Transliterator.getInstance("Any-Latin; NFD; [:Mn:] Remove").transliterate("Αλφαβητικός"))
        assertEquals("zhōng guó", Transliterator.getInstance("Han-Latin").transliterate("中国"))
        assertEquals("Rossijskaâ", Transliterator.getInstance("Cyrillic-Latin").transliterate("Российская"))
        assertEquals(
            "Российская",
            Transliterator.getInstance("Cyrillic-Latin", Transliterator.REVERSE).transliterate("Rossijskaâ"),
        )
        assertEquals("Cafe AE", Transliterator.getInstance("Latin-ASCII").transliterate("Café Æ"))
        assertEquals("\\N{LATIN CAPITAL LETTER A}", Transliterator.getInstance("Any-Name").transliterate("A"))
        assertEquals("가", Transliterator.getInstance("Name-Any").transliterate("\\N{HANGUL SYLLABLE GA}"))
        assertTrue(UnicodeSet("[:Name=SPACE:]").contains(' '.code))

        val filtered = ICUTransformFilterFactory(mapOf("id" to "Traditional-Simplified"))
            .create()
            .filter(listOf(Token("簡化字", 0, 0, 3)))
        assertEquals("简化字", filtered.single().term)
        assertEquals("abc", ICUTransformFilter(Transliterator.getInstance("Null")).filter(listOf(Token("abc", 0, 0, 3))).single().term)
    }
}
