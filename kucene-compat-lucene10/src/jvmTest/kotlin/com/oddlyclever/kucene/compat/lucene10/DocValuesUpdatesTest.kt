package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.SoftDeletesDirectoryReaderWrapper
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DocValuesUpdatesTest {
    private fun toLucene(dir: ByteArrayDirectory): ByteBuffersDirectory {
        val target = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            target.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return target
    }

    private fun toKucene(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return dir
    }

    /** Doc id string to numeric value, read through Lucene. */
    private fun luceneValues(dir: ByteBuffersDirectory, field: String): Map<String, Long> = DirectoryReader.open(dir).use { r ->
        buildMap {
            for (leaf in r.leaves()) {
                val dv = leaf.reader().getNumericDocValues(field) ?: continue
                val live = leaf.reader().liveDocs
                while (dv.nextDoc() != org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS) {
                    if (live != null && !live.get(dv.docID())) continue
                    put(leaf.reader().storedFields().document(dv.docID()).get("id"), dv.longValue())
                }
            }
        }
    }

    @Test
    fun readsDocValuesUpdatesLuceneWrote() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(40)).use { w ->
            for (i in 0 until 100) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.YES))
                add(NumericDocValuesField("price", i.toLong()))
            })
            w.commit()
            for (i in 0 until 100 step 7) w.updateNumericDocValue(org.apache.lucene.index.Term("id", "$i"), "price", 1000L + i)
            w.commit()
            w.updateNumericDocValue(org.apache.lucene.index.Term("id", "14"), "price", 5L)
            w.commit()
        }
        val expected = luceneValues(lucene, "price")
        Lucene10IndexReader.open(toKucene(lucene)).use { r ->
            val got = HashMap<String, Long>()
            for (seg in r.segments) {
                val dv = seg.docValues("price") as DocValuesField.Numeric
                for ((i, d) in dv.docs.withIndex()) got[(seg.document(d).first().value as StoredValue.Text).value] = dv.values[i]
            }
            assertEquals(expected, got)
            assertEquals(5L, got["14"])
            assertEquals(1007L, got["7"])
        }
    }

    @Test
    fun writesDocValuesUpdatesLuceneReadsThroughMerges() {
        val dir = ByteArrayDirectory()
        val expected = HashMap<String, Long>()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 30)).use { w ->
            for (i in 0 until 100) {
                w.addDocument(Lucene10Document(listOf(
                    IndexableField.Indexed.keyword("id", "$i"),
                    IndexableField.Stored("id", StoredValue.Text("$i")),
                    IndexableField.DocValue.numeric("price", i.toLong()),
                )))
                expected["$i"] = i.toLong()
            }
            w.commit()
            for (i in 0 until 100 step 3) {
                w.updateNumericDocValue(Term("id", "$i"), "price", 500L + i)
                expected["$i"] = 500L + i
            }
            w.updateNumericDocValue(Term("id", "99"), "price", -1) // still buffered? no: flushed at commit, a segment update
            expected["99"] = -1
            w.commit()
            w.updateNumericDocValue(Term("id", "3"), "price", 42)
            expected["3"] = 42
            w.addDocument(Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "200"), IndexableField.Stored("id", StoredValue.Text("200")), IndexableField.DocValue.numeric("price", 1))))
            w.updateNumericDocValue(Term("id", "200"), "price", 2) // buffered document
            expected["200"] = 2
            w.commit()
        }
        val lucene = toLucene(dir)
        assertTrue(CheckIndex(lucene).use { it.checkIndex() }.clean)
        assertEquals(expected, luceneValues(lucene, "price"))
        Lucene10IndexWriter(dir).use { w ->
            w.forceMerge(1)
            w.commit()
        }
        val merged = toLucene(dir)
        assertTrue(CheckIndex(merged).use { it.checkIndex() }.clean)
        assertEquals(expected, luceneValues(merged, "price"))
    }

    @Test
    fun softUpdatesHideReplacedDocumentsFromLucenesSoftDeletesReader() {
        val dir = ByteArrayDirectory()
        val config = Lucene10IndexWriterConfig(maxBufferedDocs = 25, softDeletesField = "__soft")
        Lucene10IndexWriter(dir, config).use { w ->
            for (i in 0 until 60) w.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("id", "$i"),
                IndexableField.Stored("id", StoredValue.Text("$i")),
                IndexableField.DocValue.numeric("version", 0),
            )))
            w.commit()
            for (i in 0 until 60 step 4) w.softUpdateDocument(Term("id", "$i"), Lucene10Document(listOf(
                IndexableField.Indexed.keyword("id", "$i"),
                IndexableField.Stored("id", StoredValue.Text("$i")),
                IndexableField.DocValue.numeric("version", 1),
            )), IndexableField.DocValue.numeric("__soft", 1))
            w.commit()
        }
        val lucene = toLucene(dir)
        assertTrue(CheckIndex(lucene).use { it.checkIndex() }.clean, "CheckIndex verifies softDelCount")
        SoftDeletesDirectoryReaderWrapper(DirectoryReader.open(lucene), "__soft").use { r ->
            assertEquals(60, r.numDocs())
            assertEquals(75, r.maxDoc())
            val versions = luceneVersions(r)
            assertEquals((0 until 60).associate { "$it" to if (it % 4 == 0) 1L else 0L }, versions)
        }
        Lucene10IndexWriter(dir, config).use { w ->
            w.forceMerge(1)
            w.commit()
        }
        DirectoryReader.open(toLucene(dir)).use { r ->
            assertEquals(60, r.maxDoc(), "merge dropped soft-deleted documents")
            assertEquals(60, r.numDocs())
        }
    }

    private fun luceneVersions(r: org.apache.lucene.index.IndexReader): Map<String, Long> = buildMap {
        for (leaf in r.leaves()) {
            val dv = leaf.reader().getNumericDocValues("version") ?: continue
            val live = leaf.reader().liveDocs
            while (dv.nextDoc() != org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS) {
                if (live != null && !live.get(dv.docID())) continue
                put(leaf.reader().storedFields().document(dv.docID()).get("id"), dv.longValue())
            }
        }
    }
}
