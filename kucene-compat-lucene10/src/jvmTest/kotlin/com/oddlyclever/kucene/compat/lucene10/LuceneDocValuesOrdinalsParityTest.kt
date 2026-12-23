package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.MultiDocValues
import com.oddlyclever.kucene.store.index.OrdinalMap
import org.apache.lucene.document.Document
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.MultiDocValues as LuceneMultiDocValues
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/** Sorted and sorted-set doc-values ordinals match Lucene 10.6's, per segment and across segments (ADR-0005). */
class LuceneDocValuesOrdinalsParityTest {
    @Test
    fun ordinalsMatchLucene() {
        val random = Random(21)
        val vocab = listOf("apple", "Banana", "cherry", "date", "éclair", "fig", "a", "ab", "zz")
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(40)).use { w ->
            repeat(150) {
                w.addDocument(Document().apply {
                    if (random.nextInt(4) != 0) add(SortedDocValuesField("s", BytesRef(vocab.random(random))))
                    repeat(random.nextInt(4)) { add(SortedSetDocValuesField("ss", BytesRef(vocab.random(random)))) }
                })
            }
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                assertEquals(lr.leaves().size, kr.leaves().size)
                for ((li, lctx) in lr.leaves().withIndex()) {
                    val kleaf = kr.leaves()[li].reader
                    val ls = lctx.reader().getSortedDocValues("s")
                    val ks = kleaf.sortedDocValues("s")!!
                    assertEquals(ls.valueCount, ks.getValueCount(), "segment $li valueCount")
                    for (o in 0 until ls.valueCount) assertContentEquals(BytesRef.deepCopyOf(ls.lookupOrd(o)).bytes, ks.lookupOrd(o))
                    for (t in vocab + "nope") assertEquals(ls.lookupTerm(BytesRef(t)), ks.lookupTerm(t.encodeToByteArray()), "lookupTerm $t")
                    var d = ls.nextDoc()
                    while (d != DocIdSetIterator.NO_MORE_DOCS) {
                        assertEquals(d, ks.advance(d))
                        assertEquals(ls.ordValue(), ks.ordValue(), "segment $li doc $d ord")
                        d = ls.nextDoc()
                    }
                    val lss = lctx.reader().getSortedSetDocValues("ss")
                    val kss = kleaf.sortedSetDocValues("ss")!!
                    assertEquals(lss.valueCount, kss.getValueCount())
                    d = lss.nextDoc()
                    while (d != DocIdSetIterator.NO_MORE_DOCS) {
                        assertEquals(d, kss.advance(d))
                        assertEquals(lss.docValueCount(), kss.docValueCount())
                        repeat(lss.docValueCount()) { assertEquals(lss.nextOrd(), kss.nextOrd(), "set ord doc $d") }
                        d = lss.nextDoc()
                    }
                }
                // Across segments: global ordinals, as Lucene's MultiDocValues and OrdinalMap give them.
                val lm = LuceneMultiDocValues.getSortedValues(lr, "s")
                val km = MultiDocValues.getSortedValues(kr, "s")!!
                assertEquals(lm.valueCount, km.getValueCount())
                var d = lm.nextDoc()
                while (d != DocIdSetIterator.NO_MORE_DOCS) {
                    assertEquals(d, km.advance(d))
                    assertEquals(lm.ordValue(), km.ordValue(), "global ord doc $d")
                    d = lm.nextDoc()
                }
                val map = OrdinalMap.build(kr.leaves().map { it.reader.sortedDocValues("s")!! })
                assertEquals(lm.valueCount.toLong(), map.getValueCount())
            }
        }
    }
}
