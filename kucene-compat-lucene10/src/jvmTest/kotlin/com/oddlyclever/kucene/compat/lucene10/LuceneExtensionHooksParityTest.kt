package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.PointPredicateQuery
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.LongField
import org.apache.lucene.document.LongPoint
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAll
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortField as LSortField
import org.apache.lucene.search.SortedNumericSelector
import org.apache.lucene.search.SortedNumericSortField
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneExtensionHooksParityTest {
    @Test
    fun hooksReproduceLuceneQueriesAndSorts() {
        val random = Random(138)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(50)).use { w ->
            for (i in 0 until 200) w.addDocument(Document().apply { repeat(random.nextInt(3)) { add(LongField("l", random.nextLong(-100, 100), Field.Store.NO)) } })
            w.commit()
        }
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) lucene.openInput(name, IOContext.DEFAULT).use { input ->
            val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        DirectoryReader.open(lucene).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(dir).asStoreReader().use { reader ->
                val ks = IndexSearcher(reader)
                fun decode(p: ByteArray): Long = p.fold(0L) { acc, b -> (acc shl 8) or (b.toLong() and 0xFF) } xor Long.MIN_VALUE
                val expected = ls.search(LongPoint.newRangeQuery("l", -20, 35), 1000).scoreDocs.map { it.doc }.toSet()
                val got = ks.search(PointPredicateQuery("l", "-20..35") { decode(it) in -20L..35L }, 1000).scoreDocs.map { it.docId }.toSet()
                assertEquals(expected, got)
                val lSort = LSort(SortedNumericSortField("l", LSortField.Type.LONG, true, SortedNumericSelector.Type.MAX).apply { missingValue = Long.MIN_VALUE })
                val kSort = Sort.of(SortField.DocValuesKey("l", "max", reverse = true, missingValue = Double.NEGATIVE_INFINITY) { v -> v.last().toDouble() })
                assertEquals(ls.search(LMatchAll(), 1000, lSort).scoreDocs.map { it.doc }, ks.search(MatchAllDocsQuery, 1000, kSort).scoreDocs.map { it.docId })
            }
        }
    }
}
