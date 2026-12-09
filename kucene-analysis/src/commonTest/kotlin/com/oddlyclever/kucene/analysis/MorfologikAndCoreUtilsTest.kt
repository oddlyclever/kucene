package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MorfologikAndCoreUtilsTest {
    @Test
    fun morfologikFilterAnalyzerAndUkrainianAnalyzer() {
        val dict = InMemoryMorfologikDictionary.Builder()
            .add("kotów", "kot", "subst:pl:gen:m2")
            .add("biegałem", "biegać", "verb+past|sg:m1")
            .add("zamek", "zamek", "subst:sg:nom:m3")
            .add("zamek", "zamknąć", "verb:fin")
            .add("києва", "київ", "noun:prop")
            .add("українська", "український", "adj:f")
            .add("ґрунт", "ґрунт", "noun")
            .add("грунт", "грунт", "noun")
            .add("пам'ять", "пам'ять", "noun:f")
            .build()

        val analyzer = MorfologikAnalyzer(dict)
        val analyzed = analyzer.analyzeWithTags("Kotów zamek unknownWord")
        assertEquals(
            listOf(
                MorphosyntacticToken(Token("kot", 0, 0, 5), listOf("subst:pl:gen:m2")),
                MorphosyntacticToken(Token("zamek", 1, 6, 11), listOf("subst:sg:nom:m3")),
                MorphosyntacticToken(Token("zamknąć", 1, 6, 11), listOf("verb:fin")),
                MorphosyntacticToken(Token("unknownWord", 2, 12, 23), emptyList()),
            ),
            analyzed,
        )

        val splitVerb = MorfologikFilter(dict).filterWithTags(
            listOf(MorphosyntacticToken(Token("biegałem", 0, 0, 8))),
        )
        assertEquals(listOf("verb", "past", "sg:m1"), splitVerb.single().tags)

        val kwProtected = MorfologikFilter(dict).filterAttributed(
            listOf(
                AttributedToken(Token("kotów", 0, 0, 5), keyword = true),
                AttributedToken(Token("kotów", 1, 6, 11), keyword = false),
            ),
        )
        assertEquals(listOf("kotów", "kot"), kwProtected.map { it.token.term })

        // Ukrainian stopwords + apostrophe/accent/ґ normalizations + offset correction
        assertEquals(1269, UkrainianStopWords.size)
        assertTrue("і" in UkrainianStopWords)
        assertTrue("що" in UkrainianStopWords)

        val ukAnalyzer = UkrainianMorfologikAnalyzer(
            stemmer = dict,
            stemExclusionSet = setOf("києва"),
        )
        val rawText = "Пам\u2019я\u0301ть і Ґру\u00ADнт Києва та що"
        val ukTokens = ukAnalyzer.analyzeWithTags(rawText)
        assertEquals(listOf("пам'ять", "грунт", "києва"), ukTokens.map { it.token.term })
        assertEquals(rawText.substring(ukTokens[0].token.startOffset, ukTokens[0].token.endOffset), "Пам\u2019я\u0301ть")
        assertEquals(rawText.substring(ukTokens[1].token.startOffset, ukTokens[1].token.endOffset), "Ґру\u00ADнт")
        assertFalse(ukTokens[2].tags.isNotEmpty())
        assertTrue(ukTokens[2].keyword)
    }

    @Test
    fun stemmerUtilUnicodePropsCharTokenizerAndKeywordMarkerFilter() {
        val buf = "running".toCharArray()
        assertTrue(StemmerUtil.startsWith(buf, buf.size, "run"))
        assertFalse(StemmerUtil.startsWith(buf, 2, "run"))
        assertTrue(StemmerUtil.endsWith(buf, buf.size, "ning"))
        assertTrue(StemmerUtil.endsWith(buf, buf.size, "ing".toCharArray()))

        var len = StemmerUtil.delete(buf, 3, buf.size)
        assertEquals("runing", buf.concatToString(0, len))
        len = StemmerUtil.deleteN(buf, 3, len, 3)
        assertEquals("run", buf.concatToString(0, len))

        assertEquals("16.0.0.0", UnicodeProps.UNICODE_VERSION)
        assertEquals(25, UnicodeProps.WHITESPACE_CODE_POINTS.size)
        for (cp in UnicodeProps.WHITESPACE_CODE_POINTS) {
            assertTrue(UnicodeProps.isWhitespace(cp))
        }
        assertFalse(UnicodeProps.isWhitespace('A'.code))
        assertFalse(UnicodeProps.isWhitespace(0x10FFFF))

        val letterTok = CharTokenizer.fromTokenCharPredicate(maxTokenLen = 4) { cp ->
            cp >= 'a'.code && cp <= 'z'.code || cp > 0xFFFF
        }
        assertEquals(
            listOf(
                Token("abcd", 0, 0, 4),
                Token("ef", 1, 4, 6),
                Token("g\uD83D\uDE00h", 2, 7, 11),
            ),
            letterTok.tokenize("f", "abcdef g\uD83D\uDE00h"),
        )

        val wsTok = CharTokenizer.fromSeparatorCharPredicate { cp -> UnicodeProps.isWhitespace(cp) }
        assertEquals(
            listOf(
                Token("alpha", 0, 0, 5),
                Token("beta", 1, 6, 10),
            ),
            wsTok.tokenize("f", "alpha\u3000beta"),
        )

        assertFailsWith<IllegalArgumentException> {
            CharTokenizer.fromTokenCharPredicate(maxTokenLen = 0) { true }
        }

        val customMarker = object : KeywordMarkerFilter() {
            override fun isKeyword(term: String): Boolean = term.startsWith("keep_")
        }
        val marked = customMarker.filter(
            listOf(
                AttributedToken(Token("keep_x", 0, 0, 6)),
                AttributedToken(Token("drop_y", 1, 7, 13)),
            ),
        )
        assertTrue(marked[0].keyword)
        assertFalse(marked[1].keyword)
        val setMarker: KeywordMarkerFilter = SetKeywordMarkerFilter(setOf("a"))
        val patternMarker: KeywordMarkerFilter = PatternKeywordMarkerFilter(Regex("a.*"))
        assertTrue(setMarker.filter(listOf(AttributedToken(Token("a", 0, 0, 1)))).single().keyword)
        assertTrue(patternMarker.filter(listOf(AttributedToken(Token("ab", 0, 0, 2)))).single().keyword)
    }
}
