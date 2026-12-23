package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** `tryDeleteDocument`, `tryUpdateDocValue` and `updateSortedNumericDocValue` leave the index Lucene 10.6's writer leaves. */
class LuceneWriterTryOpsParityTest {
    private fun toLucene(dir: ByteArrayDirectory): ByteBuffersDirectory {
        val target = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            target.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return target
    }

    /** id -> (numeric value or null, sorted-numeric values), live documents only. */
    private fun snapshot(dir: ByteBuffersDirectory): Map<String, Pair<Long?, List<Long>>> = DirectoryReader.open(dir).use { r ->
        buildMap {
            for (leaf in r.leaves()) {
                val reader = leaf.reader()
                for (d in 0 until reader.maxDoc()) {
                    if (reader.liveDocs != null && !reader.liveDocs.get(d)) continue
                    val n = reader.getNumericDocValues("n")?.takeIf { it.advanceExact(d) }?.longValue()
                    val sn = reader.getSortedNumericDocValues("sn")?.takeIf { it.advanceExact(d) }?.let { v -> List(v.docValueCount()) { v.nextValue() } } ?: emptyList()
                    put(reader.storedFields().document(d).get("id"), n to sn)
                }
            }
        }
    }

    @Test
    fun tryOpsMatchLucene() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(10)).use { w ->
            for (i in 0 until 30) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(NumericDocValuesField("n", i.toLong()))
                add(SortedNumericDocValuesField("sn", i.toLong())); add(SortedNumericDocValuesField("sn", -i.toLong()))
            })
            w.commit()
            DirectoryReader.open(w).use { r ->
                assertTrue(w.tryDeleteDocument(r, 3) > 0)
                assertTrue(w.tryDeleteDocument(r, 17) > 0)
                assertTrue(w.tryUpdateDocValue(r, 21, NumericDocValuesField("n", 999)) > 0)
            }
            w.updateSortedNumericDocValue(org.apache.lucene.index.Term("id", "5"), "sn", 77)
            w.updateSortedNumericDocValue(org.apache.lucene.index.Term("id", "25"), "sn", -1)
            w.commit()
        }
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 10)).use { w ->
            for (i in 0 until 30) w.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("id", "$i"), IndexableField.Stored("id", StoredValue.Text("$i")),
                IndexableField.DocValue.numeric("n", i.toLong()),
                IndexableField.DocValue.sortedNumeric("sn", i.toLong()), IndexableField.DocValue.sortedNumeric("sn", -i.toLong()),
            )))
            w.commit()
            val r = w.openReader()
            assertTrue(w.tryDeleteDocument(r, 3) > 0)
            assertTrue(w.tryDeleteDocument(r, 17) > 0)
            assertTrue(w.tryUpdateDocValue(r, 21, IndexableField.DocValue.numeric("n", 999)) > 0)
            w.updateSortedNumericDocValue(Term("id", "5"), "sn", 77)
            w.updateSortedNumericDocValue(Term("id", "25"), "sn", -1)
            w.commit()
        }
        val k = toLucene(dir)
        val out = java.io.ByteArrayOutputStream()
        CheckIndex(k).use { ci ->
            ci.setInfoStream(java.io.PrintStream(out, true))
            assertTrue(ci.checkIndex().clean, out.toString().lines().filter { "ERROR" in it || "FAILED" in it || "Exception" in it || "Caused" in it || "segments_" in it || "  _" in it }.take(30).joinToString("\n"))
        }
        assertEquals(snapshot(lucene), snapshot(k))

        // Live docs read from a segment iterate their deleted documents, as Lucene's do.
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                for ((i, lctx) in lr.leaves().withIndex()) {
                    val l = lctx.reader().liveDocsWithDeletedIterator
                    val kl = kr.leaves()[i].reader.getLiveDocsWithDeletedIterator()
                    assertEquals(l == null, kl == null, "leaf $i live docs")
                    if (l != null && kl != null) {
                        val ld = l.deletedDocsIterator(); val kd = kl.deletedDocsIterator()
                        while (ld.nextDoc() != org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS) assertEquals(ld.docID(), kd.nextDoc())
                        assertEquals(com.oddlyclever.kucene.store.index.DocIdSetIterator.NO_MORE_DOCS, kd.nextDoc())
                    }
                }
            }
        }

        // Two commits: listCommits sees both, oldest first, as Lucene does.
        val lc = DirectoryReader.listCommits(lucene)
        val kc = Lucene10IndexReader.listCommits(dir)
        assertEquals(lc.map { it.generation }, kc.map { it.getGeneration() })
        assertEquals(lc.map { it.segmentsFileName }, kc.map { it.getSegmentsFileName() })
        assertEquals(lc.map { it.segmentCount }, kc.map { it.getSegmentCount() })
        DirectoryReader.open(lucene).use { lr ->
            assertEquals(lr.indexCommit.segmentsFileName, Lucene10IndexReader.open(dir).getIndexCommit(dir)!!.getSegmentsFileName())
        }
    }
}
