package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PayloadAndAttributeFiltersTest {

    @Test
    fun payloadHelperEncodesAndDecodesFloatsAndIntsAtOffsets() {
        val floats = listOf(0f, 1.5f, -42.25f, Float.MAX_VALUE, Float.MIN_VALUE)
        for (f in floats) {
            val encoded = PayloadHelper.encodeFloat(f)
            assertEquals(4, encoded.size)
            assertEquals(f.toRawBits(), PayloadHelper.decodeFloat(encoded).toRawBits())
        }

        val ints = listOf(0, 1, -1, Int.MAX_VALUE, Int.MIN_VALUE, 0x12345678)
        for (v in ints) {
            val encoded = PayloadHelper.encodeInt(v)
            assertEquals(4, encoded.size)
            assertEquals(v, PayloadHelper.decodeInt(encoded))
        }

        val buf = ByteArray(12)
        PayloadHelper.encodeInt(12345, buf, 2)
        PayloadHelper.encodeFloat(3.25f, buf, 6)
        assertEquals(12345, PayloadHelper.decodeInt(buf, 2))
        assertEquals(3.25f, PayloadHelper.decodeFloat(buf, 6))
    }

    @Test
    fun payloadEncodersAndPayloadFiltersMatchExpectedBytes() {
        val base = listOf(
            AttributedToken(Token("alpha|1.5", 0, 0, 9)),
            AttributedToken(Token("beta|2", 1, 10, 16)),
            AttributedToken(Token("plain", 2, 17, 22)),
        )

        val floatDelim = DelimitedPayloadTokenFilter('|', FloatEncoder).filter(
            listOf(base[0], base[2]),
        )
        assertEquals(listOf("alpha", "plain"), floatDelim.map { it.token.term })
        assertEquals(1.5f, PayloadHelper.decodeFloat(floatDelim[0].payload!!))
        assertNull(floatDelim[1].payload)

        val intDelim = DelimitedPayloadTokenFilter('|', IntegerEncoder).filter(
            listOf(base[1], base[2]),
        )
        assertEquals("beta", intDelim[0].token.term)
        assertEquals(2, PayloadHelper.decodeInt(intDelim[0].payload!!))
        assertNull(intDelim[1].payload)

        val idDelim = DelimitedPayloadTokenFilter(':', IdentityEncoder).filter(
            listOf(AttributedToken(Token("tag:noun", 0, 0, 8))),
        )
        assertEquals("tag", idDelim[0].token.term)
        assertEquals("noun", idDelim[0].payload?.decodeToString())

        val typed = listOf(
            Token("acme", 0, 0, 4).toAttributed("<ALPHANUM>"),
            Token("123", 1, 5, 8).toAttributed("<NUM>"),
        )
        val numericPayload = NumericPayloadTokenFilter(2.5f, "<NUM>").filter(typed)
        assertNull(numericPayload[0].payload)
        assertEquals(2.5f, PayloadHelper.decodeFloat(numericPayload[1].payload!!))

        val offsetPayloads = TokenOffsetPayloadTokenFilter.filter(typed)
        assertEquals(0, PayloadHelper.decodeInt(offsetPayloads[0].payload!!, 0))
        assertEquals(4, PayloadHelper.decodeInt(offsetPayloads[0].payload!!, 4))
        assertEquals(5, PayloadHelper.decodeInt(offsetPayloads[1].payload!!, 0))
        assertEquals(8, PayloadHelper.decodeInt(offsetPayloads[1].payload!!, 4))

        val typePayloads = TypeAsPayloadTokenFilter.filter(
            listOf(typed[0], AttributedToken(Token("empty", 2, 9, 14), type = "")),
        )
        assertEquals("<ALPHANUM>", typePayloads[0].payload?.decodeToString())
        assertNull(typePayloads[1].payload)
    }

    @Test
    fun typeTokenFilterAndPatternTypingSynDropPipelineWorkEndToEnd() {
        val classic = ClassicTokenizer().tokenizeWithTypes("f", "U.S.A. shipped 1,234.56 boxes")
            .map { it.toAttributed() }

        val blacklist = TypeTokenFilter(setOf("<NUM>"), useWhiteList = false).filter(classic)
        assertEquals(listOf("U.S.A.", "shipped", "boxes"), blacklist.map { it.token.term })
        assertEquals(listOf(0, 1, 3), blacklist.map { it.token.position })

        val whitelist = TypeTokenFilter(setOf("<ACRONYM>", "<NUM>"), useWhiteList = true).filter(classic)
        assertEquals(listOf("U.S.A.", "1,234.56"), whitelist.map { it.token.term })
        assertEquals(listOf(0, 2), whitelist.map { it.token.position })

        // Classic PatternTyping -> TypeAsSynonym -> DropIfFlagged pipeline.
        val raw = WhitespaceAnalyzer.tokenize("f", "item-42 plain ticket-7").map { it.toAttributed() }
        val typed = PatternTypingFilter(
            PatternTypingRule(Regex("^item-(\\d+)$"), flags = 1, typeTemplate = "ITEM_\$1"),
            PatternTypingRule(Regex("^(\\w+)-(\\d+)$"), flags = 0, typeTemplate = "\$1:\$2"),
        ).filter(raw)
        assertEquals("ITEM_42", typed[0].type)
        assertEquals(1, typed[0].flags)
        assertEquals("word", typed[1].type)
        assertEquals(0, typed[1].flags)
        assertEquals("ticket:7", typed[2].type)
        assertEquals(0, typed[2].flags)

        val synAndDrop = DropIfFlaggedFilter(dropFlags = 1).filter(
            TypeAsSynonymFilter(prefix = "__", ignore = setOf("word"), synFlagsMask = 0).filter(typed),
        )
        assertEquals(listOf("__ITEM_42", "plain", "ticket-7", "__ticket:7"), synAndDrop.map { it.token.term })
        assertEquals(listOf(0, 1, 2, 2), synAndDrop.map { it.token.position })
    }

    @Test
    fun delimitedTermFrequencyAndKeywordFiltersRespectKeywords() {
        val tfTokens = DelimitedTermFrequencyTokenFilter().filter(
            listOf(
                AttributedToken(Token("boosted|5", 0, 0, 9)),
                AttributedToken(Token("normal", 1, 10, 16)),
            ),
        )
        assertEquals(listOf("boosted", "normal"), tfTokens.map { it.token.term })
        assertEquals(listOf(5, 1), tfTokens.map { it.termFrequency })
        assertFailsWith<IllegalArgumentException> {
            DelimitedTermFrequencyTokenFilter().filter(listOf(AttributedToken(Token("bad|0", 0, 0, 5))))
        }

        val words = WhitespaceAnalyzer.tokenize("f", "running Running boxes").map { it.toAttributed() }
        val setMarked = SetKeywordMarkerFilter(setOf("running"), ignoreCase = true).filter(words)
        assertTrue(setMarked[0].keyword)
        assertTrue(setMarked[1].keyword)
        assertFalse(setMarked[2].keyword)

        val patternMarked = PatternKeywordMarkerFilter(Regex(".*ing$")).filter(words)
        assertTrue(patternMarked[0].keyword)
        assertTrue(patternMarked[1].keyword)
        assertFalse(patternMarked[2].keyword)

        val repeatedAndStemmed = PorterStemFilter().asAttributed(respectKeyword = true).filter(
            KeywordRepeatFilter.filter(
                listOf(AttributedToken(Token("jumping", 0, 0, 7))),
            ),
        )
        assertEquals(listOf("jumping", "jump"), repeatedAndStemmed.map { it.token.term })
        assertEquals(listOf(true, false), repeatedAndStemmed.map { it.keyword })
        assertEquals(listOf(0, 0), repeatedAndStemmed.map { it.token.position })
    }
}
