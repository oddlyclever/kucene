package com.oddlyclever.kucene.analysis.icu

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals

/** The generated normalization data decodes and behaves the same on every target; parity is proven in `jvmTest`. */
class Normalizer2CommonTest {
    @Test
    fun normalizersWorkOnEveryTarget() {
        assertEquals("Ångström", Normalizer2.NFC.normalize("Ångström"))
        assertEquals("Ångström", Normalizer2.NFD.normalize("Ångström"))
        assertEquals("fi", Normalizer2.NFKC.normalize("ﬁ"))
        assertEquals("abc", Normalizer2.NFKC_CASEFOLD.normalize("ＡB­c"))
        assertEquals("angstrom", Normalizer2.UTR30.normalize("Ångström"))
        assertEquals("각", Normalizer2.NFC.normalize("각"))
        assertEquals(0, Normalizer2.NFC.spanQuickCheckYes("a\u0301"))
        assertEquals(1, Normalizer2.NFC.spanQuickCheckYes("ab\u0300"))
    }

    @Test
    fun filtersWorkOnEveryTarget() {
        val folded = ICUFoldingFilterFactory(mapOf("filter" to "[^åäöÅÄÖ]")).create()
            .filter(listOf(Token("Räksmörgås", 0, 0, 10)))
        assertEquals("räksmörgås", folded.single().term)
        val filtered = ICUNormalizer2CharFilter().filter("xﬁy")
        assertEquals("xfiy", filtered.text)
        assertEquals(0, filtered.correctOffset(0))
        assertEquals(3, filtered.correctOffset(4))
    }
}
