package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredFieldValue
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Writes a Lucene 10 segment and reads it back on every target, so native and web exercise the codec. */
class Lucene10RoundTripTest {
    @Test
    fun writeThenSearch() {
        val body = FieldInfo("body", 0, indexOptions = IndexOptions.DocsAndFreqsAndPositions)
        val inverter = FieldInverter(body)
        val texts = List(700) { i -> List(1 + i % 9) { j -> "w${(i * 7 + j * 3) % 50}" } + if (i % 5 == 0) listOf("rare") else emptyList() }
        texts.forEachIndexed { doc, words -> inverter.add(doc, words.mapIndexed { p, w -> TokenOccurrence(w.encodeToByteArray(), p) }) }
        val data = SegmentData(700, listOf(body), listOf(inverter.build()), List(700) { listOf(StoredFieldValue(0, StoredValue.Text("d$it"))) })
        for (compound in listOf(false, true)) {
            val dir = ByteArrayDirectory()
            val infos = SegmentInfos(10).apply { segments += Lucene104Codec.writeSegment(dir, "_0", data, compound); counter = 1 }
            infos.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
            Lucene104Codec.checkIntegrity(dir, infos.segments[0].info)
            Lucene10IndexReader.open(dir).use { reader ->
                assertEquals(700, reader.numDocs)
                val hits = reader.termQuery("body", "rare".encodeToByteArray(), 1000)
                assertEquals(140, hits.size)
                assertTrue(hits.all { it.doc % 5 == 0 })
                assertEquals(listOf(StoredFieldValue(0, StoredValue.Text("d35"))), reader.segments[0].document(35))
            }
        }
    }
}
