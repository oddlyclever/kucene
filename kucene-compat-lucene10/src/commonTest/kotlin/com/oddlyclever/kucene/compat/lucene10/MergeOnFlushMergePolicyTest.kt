package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MergeOnFlushMergePolicyTest {

    @Test
    fun mergesSmallSegmentsOnCommitAndSkipsLargeSegments() {
        val dir = ByteArrayDirectory()
        val policy = MergeOnFlushMergePolicy(TieredSegmentMergePolicy(), dir)
        assertEquals(100.0, policy.getSmallSegmentThresholdMB(), 1e-6)
        assertFailsWith<IllegalArgumentException> { policy.setSmallSegmentThresholdMB(-1.0) }
        assertFailsWith<IllegalArgumentException> { policy.setSmallSegmentThresholdMB(Double.NaN) }

        // Write 3 tiny segments and commit with MergeOnFlushMergePolicy -> merges into 1 segment.
        Lucene10IndexWriter(
            dir,
            Lucene10IndexWriterConfig(maxBufferedDocs = 4, mergePolicy = policy),
        ).use { writer ->
            repeat(12) { i ->
                writer.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("id", "d$i"),
                            IndexableField.Stored("val", StoredValue.IntValue(i)),
                        ),
                    ),
                )
            }
            writer.commit()
        }

        val afterSmallCommit = SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader)
        assertEquals(1, afterSmallCommit.segments.size)
        assertEquals(12, afterSmallCommit.segments.single().info.maxDoc)
        assertEquals("merge", afterSmallCommit.segments.single().info.diagnostics["source"])

        // When threshold is 0 MB, no segment qualifies (< 0 bytes), so findFullFlushMerges returns null.
        policy.setSmallSegmentThresholdMB(0.0)
        assertEquals(0.0, policy.getSmallSegmentThresholdMB(), 1e-9)
        assertNull(policy.findFullFlushMerges(MergeTrigger.COMMIT, afterSmallCommit))

        // Add another segment and commit with 0.0 MB threshold -> remains 2 unmerged segments.
        Lucene10IndexWriter(
            dir,
            Lucene10IndexWriterConfig(maxBufferedDocs = 4, mergePolicy = policy),
        ).use { writer ->
            repeat(4) { i ->
                writer.addDocument(
                    Lucene10Document(
                        listOf(IndexableField.Indexed.keyword("id", "extra$i")),
                    ),
                )
            }
            writer.commit()
        }
        val afterZeroThreshold = SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader)
        assertTrue(afterZeroThreshold.segments.size >= 2)
    }
}
