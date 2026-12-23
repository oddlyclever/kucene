package com.oddlyclever.kucene.analysis.icu

import com.oddlyclever.kucene.Token
import com.oddlyclever.kucene.analysis.icu.internal.RawInflate
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Cross-platform smoke tests for [RawInflate] and [UnicodeSet] property expressions. */
class UnicodeSetCommonTest {
    @OptIn(ExperimentalEncodingApi::class)
    @Test
    fun rawInflateWorksAcrossAllTargets() {
        // Raw DEFLATE of "kucene-icu-unicode-property-test"
        val deflated = Base64.decode("yy5NTs1L1c1MLtUtzctMzk9J1S0oyi9ILSqp1C1JLS4BAA==")
        assertEquals(
            "kucene-icu-unicode-property-test",
            RawInflate.inflate(deflated).decodeToString(),
        )
        // Stored block empty payload (BFINAL=1, BTYPE=00, LEN=0, NLEN=0xFFFF)
        assertContentEquals(ByteArray(0), RawInflate.inflate(byteArrayOf(0x01, 0x00, 0x00, -1, -1)))
    }

    @Test
    fun unicodeSetPropertyExpressionsWorkOnAllTargets() {
        val marks = UnicodeSet("[:Nonspacing Mark:]")
        assertTrue(marks.contains('\u0301'.code))
        assertFalse(marks.contains('A'.code))

        val lowerLatin = UnicodeSet("[[:Latin:]-[:Lu:]]")
        assertTrue(lowerLatin.contains('a'.code))
        assertFalse(lowerLatin.contains('A'.code))
        assertFalse(lowerLatin.contains('α'.code))

        val greekOrDigit = UnicodeSet("[\\p{Greek}\\p{Nd}]")
        assertTrue(greekOrDigit.contains('α'.code))
        assertTrue(greekOrDigit.contains('7'.code))
        assertFalse(greekOrDigit.contains('a'.code))

        val folded = ICUFoldingFilterFactory(mapOf("filter" to "[:Latin:]")).create()
            .filter(listOf(Token("ÅΩ", 0, 0, 2)))
        assertEquals("aΩ", folded.single().term)
    }
}
