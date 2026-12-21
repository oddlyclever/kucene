package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FlushByRamTest {
    private fun doc(i: Int, textBytes: Int = 1000) = Lucene10Document(
        listOf(
            IndexableField.Indexed.keyword("id", "$i"),
            IndexableField.Stored("body", StoredValue.Text("x".repeat(textBytes))),
        ),
    )

    private fun segmentSizes(dir: ByteArrayDirectory): List<Int> =
        SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader).segments.map { it.info.maxDoc }

    @Test
    fun defaultsAndValidationMatchLucene() {
        val config = Lucene10IndexWriterConfig()
        assertEquals(Lucene10IndexWriterConfig.DISABLE_AUTO_FLUSH, config.maxBufferedDocs)
        assertEquals(16.0, config.ramBufferSizeMB)
        val iwc = IndexWriterConfig()
        assertEquals(LiveIndexWriterConfig.DISABLE_AUTO_FLUSH, iwc.getMaxBufferedDocs())
        assertEquals(16.0, iwc.getRAMBufferSizeMB())

        assertFailsWith<IllegalArgumentException> { IndexWriterConfig().setMaxBufferedDocs(1) }
        assertFailsWith<IllegalArgumentException> { IndexWriterConfig().setMaxBufferedDocs(0) }
        assertFailsWith<IllegalArgumentException> { IndexWriterConfig().setRAMBufferSizeMB(0.0) }
        assertFailsWith<IllegalArgumentException> { IndexWriterConfig().setRAMBufferSizeMB(-1.0) }
        assertFailsWith<IllegalArgumentException> { IndexWriterConfig().setMaxBufferedDocs(10).setRAMBufferSizeMB(-1.0).setMaxBufferedDocs(-1) }
        assertFailsWith<IllegalArgumentException> { Lucene10IndexWriterConfig(maxBufferedDocs = 1) }
        assertFailsWith<IllegalArgumentException> { Lucene10IndexWriterConfig(ramBufferSizeMB = -1.0) }
        assertFailsWith<IllegalArgumentException> { Lucene10IndexWriterConfig(ramBufferSizeMB = 0.0) }
        val countOnly = IndexWriterConfig().setMaxBufferedDocs(5).setRAMBufferSizeMB(-1.0).toLucene10Config()
        assertEquals(5, countOnly.maxBufferedDocs)
        assertEquals(-1.0, countOnly.ramBufferSizeMB)
    }

    @Test
    fun disablingTheDocCountFlushesByRamNotPerDocument() {
        val dir = ByteArrayDirectory()
        IndexWriter(dir, IndexWriterConfig().setMaxBufferedDocs(LiveIndexWriterConfig.DISABLE_AUTO_FLUSH)).use { w ->
            for (i in 0 until 10) w.addDocument(doc(i))
            w.commit()
        }
        assertEquals(listOf(10), segmentSizes(dir))
    }

    @Test
    fun ramEstimateIsFixedAcrossPlatforms() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir).use { w ->
            w.addDocument(doc(0))
            assertEquals(ONE_DOC_BYTES, w.ramBytesUsed)
            w.addDocument(doc(1))
            assertEquals(2 * ONE_DOC_BYTES, w.ramBytesUsed)
            w.flush()
            assertEquals(0L, w.ramBytesUsed)
        }
    }

    @Test
    fun flushesWhenBufferedBytesReachTheLimit() {
        val dir = ByteArrayDirectory()
        val limitMB = 0.02
        val limit = (limitMB * 1024 * 1024).toLong()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(ramBufferSizeMB = limitMB, mergePolicy = NoMergePolicy.INSTANCE)).use { w ->
            for (i in 0 until 100) {
                w.addDocument(doc(i))
                assertTrue(w.ramBytesUsed < limit, "flushed once the limit was reached")
            }
            w.commit()
        }
        val perSegment = ((limit + ONE_DOC_BYTES - 1) / ONE_DOC_BYTES).toInt()
        val expected = List(100 / perSegment) { perSegment } + listOfNotNull((100 % perSegment).takeIf { it > 0 })
        assertEquals(expected, segmentSizes(dir))
    }

    @Test
    fun eitherLimitFlushesFirst() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(maxBufferedDocs = 3, mergePolicy = NoMergePolicy.INSTANCE)).use { w ->
            for (i in 0 until 7) w.addDocument(doc(i))
            w.commit()
        }
        assertEquals(listOf(3, 3, 1), segmentSizes(dir))
    }

    @Test
    fun blocksAreNeverSplitByARamFlush() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir, Lucene10IndexWriterConfig(ramBufferSizeMB = 0.01, mergePolicy = NoMergePolicy.INSTANCE)).use { w ->
            for (b in 0 until 20) w.addDocuments(List(5) { doc(b * 5 + it) })
            w.commit()
        }
        val sizes = segmentSizes(dir)
        assertTrue(sizes.size > 1)
        assertTrue(sizes.all { it % 5 == 0 }, "segments $sizes")
        assertEquals(100, sizes.sum())
    }

    private companion object {
        const val ONE_DOC_BYTES = 2288L
    }
}
