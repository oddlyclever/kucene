package com.oddlyclever.kucene.analysis.icu.dictionaries

import com.oddlyclever.kucene.analysis.icu.dictionary.DictionaryMatcher
import com.oddlyclever.kucene.analysis.icu.dictionary.ICUDictionaries
import com.oddlyclever.kucene.analysis.icu.dictionary.StringCharacterIterator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The bundled dictionaries decode and match on every target; parity with ICU is proven in `jvmTest`. */
class ICUWordDictionariesCommonTest {
    @Test
    fun dictionariesLoadAndMatchOnEveryTarget() {
        ICUWordDictionaries.install()
        for (key in listOf("Thai", "Laoo", "Khmr", "Mymr", "Hani")) {
            val matcher = ICUDictionaries.loadDictionaryFor(key)
            assertTrue(matcher != null, "dictionary $key")
        }
        val thai = ICUDictionaries.loadDictionaryFor("Thai")!!
        assertEquals(DictionaryMatcher.TRIE_TYPE_BYTES, thai.getType())
        val lengths = IntArray(10)
        val count = IntArray(1)
        thai.matches(StringCharacterIterator("ภาษาไทย"), 7, lengths, count, 10)
        assertTrue(count[0] > 0 && 4 in lengths.take(count[0]), "ภาษา is a Thai word")
        val cj = ICUDictionaries.loadDictionaryFor("Hani")!!
        assertEquals(DictionaryMatcher.TRIE_TYPE_UCHARS, cj.getType())
        val values = IntArray(10)
        cj.matches(StringCharacterIterator("北京大学"), 4, lengths, count, 10, values)
        assertTrue(count[0] > 1 && 2 in lengths.take(count[0]), "北京 is a dictionary word")
    }
}
