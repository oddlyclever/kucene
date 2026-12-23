package com.oddlyclever.kucene.compat.lucene

import org.apache.lucene.document.BinaryDocValuesField
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.FloatDocValuesField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.BinarySortField
import org.apache.lucene.search.Sort
import org.apache.lucene.search.SortField
import org.apache.lucene.search.SortedNumericSelector as LuceneNumericSelector
import org.apache.lucene.search.SortedNumericSortField
import org.apache.lucene.search.SortedSetSelector as LuceneSetSelector
import org.apache.lucene.search.SortedSetSortField
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneIndexSortCompatibilityTest {
    private val luceneSort = Sort(
        SortField("s", SortField.Type.STRING, true).apply { setMissingValue(SortField.STRING_FIRST) },
        SortField("i", SortField.Type.INT).apply { setMissingValue(-7) },
        SortField("l", SortField.Type.LONG, true).apply { setMissingValue(Long.MAX_VALUE) },
        SortField("f", SortField.Type.FLOAT).apply { setMissingValue(-1.5f) },
        SortField("d", SortField.Type.DOUBLE).apply { setMissingValue(2.25) },
        SortedNumericSortField("sn", SortField.Type.LONG, true, LuceneNumericSelector.Type.MAX).apply { setMissingValue(3L) },
        SortedSetSortField("ss", false, LuceneSetSelector.Type.MIDDLE_MAX).apply { setMissingValue(SortField.STRING_LAST) },
        BinarySortField("b", true, SortField.STRING_FIRST),
    )

    private val expected = listOf(
        IndexSortField.Basic("s", SortType.String, true, SortMissingValue.StringFirst),
        IndexSortField.Basic("i", SortType.Int, false, SortMissingValue.IntValue(-7)),
        IndexSortField.Basic("l", SortType.Long, true, SortMissingValue.LongValue(Long.MAX_VALUE)),
        IndexSortField.Basic("f", SortType.Float, false, SortMissingValue.FloatValue(-1.5f)),
        IndexSortField.Basic("d", SortType.Double, false, SortMissingValue.DoubleValue(2.25)),
        IndexSortField.SortedNumeric("sn", SortType.Long, true, SortedNumericSelector.Max, SortMissingValue.LongValue(3L)),
        IndexSortField.SortedSet("ss", false, SortedSetSelector.MiddleMax, SortMissingValue.StringLast),
        IndexSortField.Binary("b", true, SortMissingValue.StringFirst),
    )

    @Test
    fun sortedIndexSegmentInfoRoundTrips() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig().setIndexSort(luceneSort).setUseCompoundFile(false)).use { w ->
            for (n in 0 until 50) w.addDocument(Document().apply {
                add(SortedDocValuesField("s", BytesRef("v${n % 7}")))
                add(NumericDocValuesField("i", (n % 5).toLong()))
                add(NumericDocValuesField("l", n.toLong()))
                add(FloatDocValuesField("f", n / 3f))
                add(DoubleDocValuesField("d", n / 7.0))
                add(SortedNumericDocValuesField("sn", n.toLong()))
                add(SortedSetDocValuesField("ss", BytesRef("x$n")))
                add(BinaryDocValuesField("b", BytesRef("b$n")))
            })
            w.commit()
        }
        val kucene = lucene.toKucene()
        val segment = SegmentInfos.readLatestCommit(kucene, lucene10SegmentInfoReader).segments.single().info
        assertEquals(expected, segment.indexSort)

        val siName = "${segment.name}.si"
        val original = kucene.openInput(siName).use { input -> ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) } }
        kucene.deleteFile(siName)
        Lucene99SegmentInfoFormat.write(kucene, segment)
        val rewritten = kucene.openInput(siName).use { input -> ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) } }
        assertContentEquals(original, rewritten)

        val target = ByteBuffersDirectory()
        kucene.copyInto(target)
        DirectoryReader.open(target).use { reader ->
            assertEquals(luceneSort, reader.leaves().single().reader().metaData.sort)
        }
    }
}
