package com.oddlyclever.kucene.analysis.icu

import com.ibm.icu.util.ULocale
import com.oddlyclever.kucene.analysis.icu.collation.Collator
import com.oddlyclever.kucene.analysis.icu.collation.ICUCollationAttributeFactory
import com.oddlyclever.kucene.analysis.icu.collation.ICUCollationDocValuesField
import com.oddlyclever.kucene.analysis.icu.collation.ICUCollationKeyAnalyzer
import com.oddlyclever.kucene.analysis.icu.collationdata.ICUCollationRootData
import org.apache.lucene.analysis.icu.ICUCollationDocValuesField as LuceneDocValuesField
import org.apache.lucene.analysis.icu.ICUCollationKeyAnalyzer as LuceneAnalyzer
import org.apache.lucene.analysis.tokenattributes.TermToBytesRefAttribute
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Lucene 10.6's ICU collation analyzer, doc values field and attribute factory against Kucene's. */
class LuceneICUCollationParityTest {
    private val texts = listOf("", "abc", "ABC", "Ärger", "Muller", "Müller", "Mueller", "côte", "coté", "x 1-2", "10", "9", "Ωμέγα", "日本語", "한국어", "ﬁ́")

    private fun luceneTerm(analyzer: LuceneAnalyzer, text: String): ByteArray {
        analyzer.tokenStream("f", text).use { ts ->
            val bytes = ts.addAttribute(TermToBytesRefAttribute::class.java)
            ts.reset()
            check(ts.incrementToken())
            val ref = bytes.bytesRef
            val out = ref.bytes.copyOfRange(ref.offset, ref.offset + ref.length)
            check(!ts.incrementToken())
            ts.end()
            return out
        }
    }

    @Test
    fun collationKeysMatchLucene() {
        ICUCollationRootData.install()
        for (locale in listOf("", "de", "de@collation=phonebook", "sv", "fr_CA", "ja", "zh")) {
            for (strength in intArrayOf(Collator.PRIMARY, Collator.TERTIARY, Collator.IDENTICAL)) {
                val icu = com.ibm.icu.text.Collator.getInstance(ULocale(locale)).also { it.strength = strength }
                val kucene = Collator.getInstance(locale).also { it.setStrength(strength) }
                val analyzer = LuceneAnalyzer(icu)
                val kAnalyzer = ICUCollationKeyAnalyzer(kucene)
                val field = LuceneDocValuesField("f", icu)
                val kField = ICUCollationDocValuesField("f", kucene)
                val attribute = ICUCollationAttributeFactory(kucene).createInstance()
                for (text in texts) {
                    val expected = luceneTerm(analyzer, text)
                    assertContentEquals(expected, kAnalyzer.collationKey(text), "$locale/$strength analyzer key of $text")
                    val hex = expected.joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
                    assertEquals(hex, kAnalyzer.tokenize("f", text).single().term)
                    field.setStringValue(text)
                    kField.setStringValue(text)
                    val ref = field.binaryValue()
                    assertContentEquals(ref.bytes.copyOfRange(ref.offset, ref.offset + ref.length), kField.binaryValue(), "$locale/$strength doc values of $text")
                    attribute.setTerm(text)
                    assertContentEquals(expected, attribute.getBytesRef())
                }
            }
        }
    }
}
