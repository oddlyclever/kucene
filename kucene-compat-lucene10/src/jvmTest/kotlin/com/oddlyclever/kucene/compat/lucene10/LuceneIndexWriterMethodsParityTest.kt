package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValues
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * IndexWriter's `updateDocuments(Query, ...)`, `tryDeleteDocument`, `tryUpdateDocValue`, `updateSortedNumericDocValue`
 * and `hasDeletions` behave as Lucene 10.6's.
 */
class LuceneIndexWriterMethodsParityTest {
    private fun lDoc(i: Int, color: String) = Document().apply {
        add(StringField("id", "$i", Field.Store.NO)); add(StoredField("id", "$i")); add(StringField("color", color, Field.Store.NO))
        add(NumericDocValuesField("n", i.toLong())); add(SortedNumericDocValuesField("sn", i.toLong())); add(SortedNumericDocValuesField("sn", i + 100L))
    }

    private fun kDoc(i: Int, color: String) = Lucene10Document(listOf(
        IndexableField.Indexed.keyword("id", "$i"), IndexableField.Stored("id", StoredValue.Text("$i")), IndexableField.Indexed.keyword("color", color),
        IndexableField.DocValue.numeric("n", i.toLong()), IndexableField.DocValue.sortedNumeric("sn", i.toLong()), IndexableField.DocValue.sortedNumeric("sn", i + 100L),
    ))

    /** id -> (n, sn values) for every live document. */
    private fun state(dir: org.apache.lucene.store.Directory): Map<String, Pair<Long, List<Long>>> = DirectoryReader.open(dir).use { r ->
        val out = sortedMapOf<String, Pair<Long, List<Long>>>()
        for (leaf in r.leaves()) {
            val reader = leaf.reader()
            val n = DocValues.getNumeric(reader, "n")
            val sn = DocValues.getSortedNumeric(reader, "sn")
            for (d in 0 until reader.maxDoc()) {
                if (reader.liveDocs?.get(d) == false) continue
                val nv = if (n.advanceExact(d)) n.longValue() else -1L
                val snv = if (sn.advanceExact(d)) List(sn.docValueCount()) { sn.nextValue() } else emptyList()
                out[reader.storedFields().document(d).get("id")] = nv to snv
            }
        }
        out
    }

    private fun copy(k: ByteArrayDirectory): ByteBuffersDirectory = ByteBuffersDirectory().also { l ->
        for (name in k.listAll()) {
            if (name == "write.lock") continue
            val bytes = k.openInput(name).use { ByteArray(it.length.toInt()).also { b -> it.readBytes(b, 0, b.size) } }
            l.createOutput(name, org.apache.lucene.store.IOContext.DEFAULT).use { it.writeBytes(bytes, bytes.size) }
        }
    }

    @Test
    fun writerMethodsMatchLucene() {
        val l = ByteBuffersDirectory()
        val k = ByteArrayDirectory()
        val lw = org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig().setMergePolicy(org.apache.lucene.index.NoMergePolicy.INSTANCE))
        val kw = IndexWriter(k, IndexWriterConfig().setMergePolicy(NoMergePolicy.INSTANCE))
        val colors = listOf("red", "blue", "green")
        for (i in 0 until 30) { lw.addDocument(lDoc(i, colors[i % 3])); kw.addDocument(kDoc(i, colors[i % 3])) }
        lw.commit(); kw.commit()
        assertEquals(lw.hasDeletions(), kw.hasDeletions())

        // Replace every blue document with a two-document block.
        lw.updateDocuments(org.apache.lucene.search.TermQuery(LTerm("color", "blue")), listOf(lDoc(100, "pink"), lDoc(101, "pink")))
        kw.updateDocuments(TermQuery("color", "blue"), listOf(kDoc(100, "pink"), kDoc(101, "pink")))
        assertEquals(lw.hasDeletions(), kw.hasDeletions())

        lw.updateSortedNumericDocValue(LTerm("color", "red"), "sn", 7L)
        kw.updateSortedNumericDocValue(Term("color", "red"), "sn", 7L)

        // Delete and update through near-real-time readers, by reader doc id.
        val lr = DirectoryReader.open(lw)
        val kr = kw.openReader()
        val lIds = (0 until lr.maxDoc()).map { lr.storedFields().document(it).get("id") }
        val kIds = (0 until kr.segments.sumOf { it.maxDoc }).map { d ->
            var base = 0
            var id = ""
            for (seg in kr.segments) {
                if (d < base + seg.maxDoc) { id = (seg.document(d - base).single().value as StoredValue.Text).value; break }
                base += seg.maxDoc
            }
            id
        }
        for (target in listOf("3", "6", "9")) {
            assertEquals(lw.tryDeleteDocument(lr, lIds.indexOf(target)) >= 0, kw.tryDeleteDocument(kr, kIds.indexOf(target)) >= 0)
        }
        for (target in listOf("12", "15")) {
            assertEquals(
                lw.tryUpdateDocValue(lr, lIds.indexOf(target), NumericDocValuesField("n", 999L)) >= 0,
                kw.tryUpdateDocValue(kr, kIds.indexOf(target), IndexableField.DocValue.numeric("n", 999L)) >= 0,
            )
        }
        lw.commit(); kw.commit()
        assertEquals(state(l), state(copy(k)))

        // With NoMergePolicy a forced merge leaves the reader's segments in place, so both still delete through it.
        lw.forceMerge(1); kw.forceMerge(1)
        assertEquals(lw.tryDeleteDocument(lr, lIds.indexOf("0")) >= 0, kw.tryDeleteDocument(kr, kIds.indexOf("0")) >= 0)
        lr.close(); kr.close()
        lw.commit(); kw.commit()
        assertEquals(lw.hasDeletions(), kw.hasDeletions())
        assertEquals(state(l), state(copy(k)))
        lw.close(); kw.close()
    }

    @Test
    fun tryDeleteRefusesOnceTheSegmentIsMergedAway() {
        val l = ByteBuffersDirectory()
        val k = ByteArrayDirectory()
        val lw = org.apache.lucene.index.IndexWriter(l, org.apache.lucene.index.IndexWriterConfig().setMaxBufferedDocs(5))
        val kw = IndexWriter(k, IndexWriterConfig().setMaxBufferedDocs(5))
        for (i in 0 until 20) { lw.addDocument(lDoc(i, "red")); kw.addDocument(kDoc(i, "red")) }
        val lr = DirectoryReader.open(lw)
        val kr = kw.openReader()
        lw.forceMerge(1); kw.forceMerge(1)
        assertEquals(-1L, lw.tryDeleteDocument(lr, 3))
        assertEquals(-1L, kw.tryDeleteDocument(kr, 3))
        assertEquals(-1L, lw.tryUpdateDocValue(lr, 3, NumericDocValuesField("n", 1L)))
        assertEquals(-1L, kw.tryUpdateDocValue(kr, 3, IndexableField.DocValue.numeric("n", 1L)))
        lr.close(); kr.close(); lw.close(); kw.close()
    }
}
