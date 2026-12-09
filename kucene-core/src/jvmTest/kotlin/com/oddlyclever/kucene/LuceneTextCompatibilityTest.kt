package com.oddlyclever.kucene

import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneTextCompatibilityTest {
    @Test
    fun whitespaceMatchesJavaForEveryBmpChar() {
        for (code in 0..0xFFFF) {
            val ch = code.toChar()
            assertEquals(Character.isWhitespace(ch), isLuceneWhitespace(ch), "U+%04X".format(code))
        }
    }

    @Test
    fun letterClassesMatchJavaForEveryCodePoint() {
        for (cp in 0..0x10FFFF) {
            if (cp in 0xD800..0xDFFF) continue
            assertEquals(Character.isLetter(cp), isLetterCodePoint(cp), "isLetter U+%04X".format(cp))
            assertEquals(Character.isLetterOrDigit(cp), isLetterOrDigitCodePoint(cp), "isLetterOrDigit U+%04X".format(cp))
        }
    }

    @Test
    fun lowercaseMatchesJavaPerCodePoint() {
        for (cp in 0..0x10FFFF) {
            if (cp in 0xD800..0xDFFF) continue
            val text = String(Character.toChars(cp))
            val expected = String(Character.toChars(Character.toLowerCase(cp)))
            assertEquals(expected, lowercaseLikeLucene(text), "U+%04X".format(cp))
        }
        assertEquals("σοφοσ", lowercaseLikeLucene("ΣΟΦΟΣ"))
        assertEquals("istanbul", lowercaseLikeLucene("İSTANBUL"))
    }

    @Test
    fun standardAnalyzerFoldsGreekAndTurkishLikeLucene() {
        val text = "ΟΔΥΣΣΕΥΣ İSTANBUL Straße"
        val lucene = LuceneStandardAnalyzer().use { analyzer ->
            val terms = mutableListOf<String>()
            analyzer.tokenStream("body", text).use { ts ->
                val term = ts.addAttribute(CharTermAttribute::class.java)
                ts.reset()
                while (ts.incrementToken()) terms.add(term.toString())
                ts.end()
            }
            terms
        }
        assertEquals(lucene, StandardAnalyzer.tokenize("body", text).map { it.term })
    }
}
