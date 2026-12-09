package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.analysis.hunspell.WordCase
import com.oddlyclever.kucene.analysis.snowball.ext.PorterStemmer as KucenePorterStemmer
import kotlin.test.Test
import kotlin.test.assertEquals
import org.apache.lucene.analysis.hunspell.WordCase as LuceneWordCase
import org.apache.lucene.analysis.miscellaneous.WordDelimiterIterator as LuceneWordDelimiterIterator
import org.tartarus.snowball.ext.PorterStemmer as LucenePorterStemmer

class LucenePublicApiClosureParityTest {
    @Test
    fun porterStemmerMatchesLuceneSnowballPorterStemmer() {
        val lucene = LucenePorterStemmer()
        val kucene = KucenePorterStemmer()
        val words = listOf(
            "caresses", "ponies", "ties", "caress", "cats",
            "feed", "agreed", "plastered", "bled", "motoring",
            "sing", "conflated", "troubled", "sized", "hopping",
            "tanned", "falling", "hissing", "fizzed", "failing",
            "filing", "happy", "sky", "relational", "conditional",
            "rational", "valenci", "hesitanci", "digitizer", "conformabli",
            "connections", "generalizations", "oscillators", "revival",
        )
        for (w in words) {
            lucene.current = w
            lucene.stem()
            val expected = lucene.current
            val actual = kucene.stemWord(w)
            assertEquals(expected, actual, "Mismatch for word '$w'")
        }
    }

    @Test
    fun wordDelimiterConstantsAndHunspellWordCaseMatchLucene() {
        assertEquals(LuceneWordDelimiterIterator.ALPHA, WordDelimiterIterator.ALPHA)
        assertEquals(LuceneWordDelimiterIterator.ALPHANUM, WordDelimiterIterator.ALPHANUM)
        assertEquals(LuceneWordDelimiterIterator.DONE, WordDelimiterIterator.DONE)
        assertEquals(
            LuceneWordCase.entries.map { it.name },
            WordCase.entries.map { it.name },
        )
    }
}
