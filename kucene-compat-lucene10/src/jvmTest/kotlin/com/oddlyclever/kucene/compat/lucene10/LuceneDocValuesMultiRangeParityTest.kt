package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LongPointRange
import com.oddlyclever.kucene.NumericDocValuesMultiRangeQuery
import com.oddlyclever.kucene.SortedDocValuesMultiRangeQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.sandbox.search.DocValuesMultiRangeQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneDocValuesMultiRangeParityTest {
    private val words = listOf("apple", "banana", "cherry", "date", "fig", "grape", "kiwi")

    @Test
    fun multiRangesMatchLucene() {
        val random = Random(84)
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setMaxBufferedDocs(70)).use { w ->
            for (i in 0 until 300) w.addDocument(Document().apply {
                repeat(random.nextInt(3)) { add(SortedNumericDocValuesField("n", random.nextLong(0, 1000))) }
                repeat(random.nextInt(3)) { add(SortedSetDocValuesField("s", BytesRef(words[random.nextInt(words.size)]))) }
            })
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
                val numeric = listOf(10L to 50L, 40L to 90L, 600L to 610L)
                val lb = DocValuesMultiRangeQuery.SortedNumericStabbingBuilder("n").apply { for ((a, b) in numeric) add(a, b) }
                val expectedN = ls.search(lb.build(), 1000).scoreDocs.associate { it.doc to it.score }
                assertTrue(expectedN.isNotEmpty())
                assertEquals(expectedN, ks.search(NumericDocValuesMultiRangeQuery("n", numeric.map { LongPointRange(it.first, it.second) }), 1000).scoreDocs.associate { it.docId to it.score.toFloat() })
                val strings = listOf("apple" to "banana", "fig" to "fig", "grape" to "kiwi")
                val sb = DocValuesMultiRangeQuery.SortedSetStabbingBuilder("s").apply { for ((a, b) in strings) add(BytesRef(a), BytesRef(b)) }
                val expectedS = ls.search(sb.build(), 1000).scoreDocs.associate { it.doc to it.score }
                assertTrue(expectedS.isNotEmpty())
                assertEquals(expectedS, ks.search(SortedDocValuesMultiRangeQuery("s", strings), 1000).scoreDocs.associate { it.docId to it.score.toFloat() })
            }
        }
    }
}
