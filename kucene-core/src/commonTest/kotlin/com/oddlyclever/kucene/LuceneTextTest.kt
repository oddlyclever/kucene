package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneTextTest {
    @Test
    fun noBreakSpacesAreNotWhitespace() {
        assertTrue(isLuceneWhitespace(' '))
        assertTrue(isLuceneWhitespace('　'))
        assertTrue(isLuceneWhitespace('\u001F'))
        assertFalse(isLuceneWhitespace(' '))
        assertFalse(isLuceneWhitespace(' '))
    }

    @Test
    fun lowercaseIsPerCodePoint() {
        assertEquals("σοφοσ", lowercaseLikeLucene("ΣΟΦΟΣ"))
        assertEquals("istanbul", lowercaseLikeLucene("İSTANBUL"))
        assertEquals("𐐨", lowercaseLikeLucene("𐐀"))
    }

    @Test
    fun supplementaryLettersStayInOneToken() {
        assertTrue(isLetterCodePoint(0x20000))
        assertFalse(isLetterCodePoint(0x1F600))
        assertEquals(
            listOf(Token("𠀀𠀁x", 0, 0, 5), Token("y", 1, 6, 7)),
            StandardAnalyzer.tokenize("body", "𠀀𠀁x y"),
        )
    }
}
