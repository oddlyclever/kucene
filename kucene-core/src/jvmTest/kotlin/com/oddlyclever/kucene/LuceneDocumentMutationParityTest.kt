package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

/** `Document`'s mutators and the fields' value setters behave as Lucene 10.6's. */
class LuceneDocumentMutationParityTest {
    private fun names(d: org.apache.lucene.document.Document) = d.fields.map { it.name() to it.stringValue() }
    private fun names(d: Document) = d.fields.map { it.name to it.value }

    @Test
    fun documentMutatorsMatchLucene() {
        val l = org.apache.lucene.document.Document()
        val k = Document()
        for ((n, v) in listOf("a" to "1", "b" to "2", "a" to "3", "c" to "4", "a" to "5")) {
            l.add(org.apache.lucene.document.StringField(n, v, org.apache.lucene.document.Field.Store.YES))
            k.add(StringField(n, v))
        }
        assertEquals(names(l), names(k))
        l.removeField("a"); k.removeField("a")
        assertEquals(names(l), names(k))
        l.removeField("missing"); k.removeField("missing")
        l.removeFields("a"); k.removeFields("a")
        assertEquals(names(l), names(k))
        l.clear(); k.clear()
        assertEquals(names(l), names(k))
    }

    @Test
    fun fieldSettersChangeTheValueLikeLucene() {
        val lText = org.apache.lucene.document.StringField("id", "x", org.apache.lucene.document.Field.Store.YES)
        val kText = StringField("id", "x")
        lText.setStringValue("y"); kText.setStringValue("y")
        assertEquals(lText.stringValue(), kText.value)

        val lPoint = org.apache.lucene.document.LongPoint("p", 1L)
        val kPoint = LongPointField("p", 1L)
        lPoint.setLongValue(42L); kPoint.setLongValue(42L)
        assertEquals(lPoint.numericValue().toLong(), kPoint.pointValue)

        val lDv = org.apache.lucene.document.NumericDocValuesField("n", 1L)
        val kDv = NumericDocValuesField("n", 1L)
        lDv.setLongValue(7L); kDv.setLongValue(7L)
        assertEquals(lDv.numericValue().toLong(), kDv.numericValue)

        val lDouble = org.apache.lucene.document.DoubleDocValuesField("d", 1.0)
        val kDouble = DoubleDocValuesField("d", 1.0)
        lDouble.setDoubleValue(2.5); kDouble.doubleValue = 2.5
        assertEquals(Double.fromBits(lDouble.numericValue().toLong()), kDouble.doubleValue)
    }
}
