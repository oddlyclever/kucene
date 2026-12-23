package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexSortField
import com.oddlyclever.kucene.compat.lucene.SortMissingValue
import com.oddlyclever.kucene.compat.lucene.SortType
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.StoredField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.Sort
import org.apache.lucene.search.SortField
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Lucene10IndexWriterSortTest {
    private fun toLucene(dir: ByteArrayDirectory): ByteBuffersDirectory {
        val target = ByteBuffersDirectory()
        for (name in dir.listAll()) {
            if (name == "write.lock") continue
            val bytes = dir.openInput(name).use { i -> ByteArray(i.length.toInt()).also { i.readBytes(it, 0, it.size) } }
            target.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        return target
    }

    private fun assertSorted(dir: ByteBuffersDirectory, expectedSort: Sort, key: (Long, String?) -> Comparable<*>) {
        assertTrue(CheckIndex(dir).use { it.checkIndex() }.clean)
        DirectoryReader.open(dir).use { reader ->
            for (leaf in reader.leaves()) {
                assertEquals(expectedSort, leaf.reader().metaData.sort)
                val stored = leaf.reader().storedFields()
                val keys = (0 until leaf.reader().maxDoc()).map { d ->
                    val doc = stored.document(d)
                    key(doc.getField("price").numericValue().toLong(), doc.get("cat"))
                }
                @Suppress("UNCHECKED_CAST")
                assertEquals(keys.sortedWith { a, b -> (a as Comparable<Any>).compareTo(b) }, keys, "documents in sort order")
            }
        }
    }

    @Test
    fun keepsSegmentsInIndexSortOrderThroughFlushAndMerge() {
        val dir = ByteArrayDirectory()
        val sort = listOf(
            IndexSortField.Basic("price", SortType.Long, reverse = true),
            IndexSortField.Basic("cat", SortType.String, missing = SortMissingValue.StringLast),
        )
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 40, indexSort = sort, mergePolicy = TieredMergePolicy().setSegmentsPerTier(2.toDouble()))).use { w ->
            for (i in 0 until 400) w.addDocument(Lucene10Document(buildList {
                add(IndexableField.Indexed.keyword("id", "$i"))
                add(IndexableField.Stored("price", StoredValue.LongValue((i * 37L) % 50)))
                add(IndexableField.DocValue.numeric("price", (i * 37L) % 50))
                if (i % 4 != 0) {
                    add(IndexableField.Stored("cat", StoredValue.Text("c${i % 9}")))
                    add(IndexableField.DocValue.sorted("cat", "c${i % 9}".encodeToByteArray()))
                }
                add(IndexableField.Vector("v", floatArrayOf(i.toFloat(), 1f)))
            }))
            w.deleteDocuments(Term("id", "7"))
            w.commit()
        }
        val luceneSort = Sort(SortField("price", SortField.Type.LONG, true), SortField("cat", SortField.Type.STRING).apply { setMissingValue(SortField.STRING_LAST) })
        // reverse price, then cat with missing last ("￿" sorts after every "c" value)
        assertSorted(toLucene(dir), luceneSort) { price, cat -> "${1_000_000 - price}".padStart(8, '0') + (cat ?: "\uFFFF") }
    }

    @Test
    fun appendsToASortedLuceneIndexKeepingItsSort() {
        val lucene = ByteBuffersDirectory()
        val luceneSort = Sort(SortField("price", SortField.Type.LONG))
        IndexWriter(lucene, IndexWriterConfig().setIndexSort(luceneSort)).use { w ->
            for (i in 0 until 60) w.addDocument(Document().apply {
                add(StringField("id", "$i", Field.Store.NO))
                add(NumericDocValuesField("price", (i * 13L) % 31))
                add(StoredField("price", (i * 13L) % 31))
                add(SortedDocValuesField("cat", BytesRef("c${i % 3}")))
            })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        Lucene10IndexWriter(dir).use { w ->
            for (i in 60 until 120) w.addDocument(Lucene10Document(listOf(
                IndexableField.Indexed.keyword("id", "$i"),
                IndexableField.DocValue.numeric("price", (i * 13L) % 31),
                IndexableField.Stored("price", StoredValue.LongValue((i * 13L) % 31)),
                IndexableField.DocValue.sorted("cat", "c${i % 3}".encodeToByteArray()),
            )))
            w.commit()
            w.forceMerge(1)
            w.commit()
        }
        assertSorted(toLucene(dir), luceneSort) { price, _ -> price }
    }
}
