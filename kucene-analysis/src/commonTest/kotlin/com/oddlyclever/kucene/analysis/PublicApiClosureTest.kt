package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.hunspell.DictEntry
import com.oddlyclever.kucene.analysis.hunspell.Suggestion
import com.oddlyclever.kucene.analysis.hunspell.WordCase
import com.oddlyclever.kucene.analysis.snowball.Among
import com.oddlyclever.kucene.analysis.snowball.SnowballProgram
import com.oddlyclever.kucene.analysis.snowball.ext.PorterStemmer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private class CustomUppercaseReverseStemmer : SnowballProgram() {
    override fun stem(): Boolean {
        val text = getCurrent()
        if (text.endsWith("ing") && text.length > 4) {
            setCurrent(text.dropLast(3))
        }
        return true
    }
}

class PublicApiClosureTest {
    @Test
    fun wordDelimiterIteratorSplitsCaseNumbersAndDelimiters() {
        val it = WordDelimiterIterator(
            splitOnCaseChange = true,
            splitOnNumerics = true,
            stemEnglishPossessive = true,
        )
        it.reset("camelCase123-Lucene's")
        val subwords = ArrayList<Pair<String, Int>>()
        while (it.next() != WordDelimiterIterator.DONE) {
            subwords.add(it.text.substring(it.current, it.end) to it.type())
        }
        assertEquals(
            listOf(
                "camel" to WordDelimiterIterator.ALPHA,
                "Case" to WordDelimiterIterator.ALPHA,
                "123" to WordDelimiterIterator.DIGIT,
                "Lucene" to WordDelimiterIterator.ALPHA,
            ),
            subwords,
        )
        assertFalse(it.isSingleWord())

        it.setText("single".toCharArray(), 6)
        assertEquals(6, it.next())
        assertTrue(it.isSingleWord())
        assertEquals(WordDelimiterIterator.DONE, it.next())
        assertEquals(0, it.type())
        assertEquals("DONE", it.toString())
        assertTrue(WordDelimiterIterator.isAlpha(WordDelimiterIterator.ALPHA))
        assertTrue(WordDelimiterIterator.isDigit(WordDelimiterIterator.DIGIT))
        assertFalse(WordDelimiterIterator.isSubwordDelim(WordDelimiterIterator.ALPHANUM))
    }

    @Test
    fun snowballProgramAmongPorterStemmerAndHunspellApisWorkTogether() {
        val a1 = Among("ing", -1, 1)
        assertEquals(3, a1.s.size)
        assertEquals(1, a1.result)

        val custom = CustomUppercaseReverseStemmer()
        assertEquals("runn", custom.stemWord("running"))
        custom.setCurrent("walk".toCharArray(), 4)
        assertEquals("walk", custom.getCurrent())
        assertEquals(4, custom.getCurrentBufferLength())
        assertEquals(4, custom.getCurrentBuffer().size)

        val porter = PorterStemmer()
        assertEquals("connect", porter.stemWord("connections"))
        assertEquals("relat", porter.stemWord("relational"))

        val entry: DictEntry = HunspellDictEntry(root = "color", morphologicalData = "po:noun", flags = "A")
        assertEquals("color", entry.root)
        assertEquals(WordCase.TITLE, WordCase.caseOf("Color"))
        val sug1 = Suggestion("colr", listOf("color", "colt"))
        val sug2 = Suggestion("colr", listOf("color", "colt"))
        assertEquals("colr", sug1.getRaw())
        assertEquals(listOf("color", "colt"), sug1.getResult())
        assertEquals(sug1, sug2)
        assertEquals(sug1.hashCode(), sug2.hashCode())
    }
}
