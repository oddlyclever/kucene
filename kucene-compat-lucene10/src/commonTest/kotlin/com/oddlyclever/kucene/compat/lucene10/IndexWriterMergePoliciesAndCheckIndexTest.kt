package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.KeepLastNCommitsDeletionPolicy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IndexWriterMergePoliciesAndCheckIndexTest {
    private fun makeCommitInfo(
        name: String,
        maxDoc: Int,
        delCount: Int = 0,
        version: LuceneVersion = LuceneVersion.LUCENE_10_6_0,
    ): SegmentCommitInfo = SegmentCommitInfo(
        info = SegmentInfo(
            name = name,
            id = ByteArray(16) { name.hashCode().toByte() },
            version = version,
            minVersion = version,
            maxDoc = maxDoc,
            isCompoundFile = true,
            diagnostics = mapOf("sizeInBytes" to (maxDoc * 1024L).toString()),
        ),
        delCount = delCount,
    )

    @Test
    fun testIndexWriterCheckIndexAndUpgraderRoundTrip() {
        val dir = ByteArrayDirectory()
        val cfg = IndexWriterConfig()
            .setOpenMode(IndexWriterConfig.OpenMode.CREATE)
            .setIndexDeletionPolicy(KeepLastNCommitsDeletionPolicy(2))
            .setMergePolicy(LogDocMergePolicy().apply { setMinMergeDocs(50) })
            .setMergeScheduler(SerialMergeScheduler())
            .setMaxBufferedDocs(2)
            .setRAMBufferSizeMB(4.0)

        IndexWriter(dir, cfg).use { writer ->
            writer.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("title", "lucene"),
                        IndexableField.Stored("id", StoredValue.Text("doc1")),
                    ),
                ),
            )
            writer.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("title", "kmp"),
                        IndexableField.Stored("id", StoredValue.Text("doc2")),
                    ),
                ),
            )
            writer.setLiveCommitData(mapOf("tag" to "v1").entries)
            writer.prepareCommit()
            val gen = writer.commit()
            assertTrue(gen >= 1L)
            assertEquals(2, writer.getDocStats().numDocs)

            writer.openReader().use { reader ->
                assertEquals(2, reader.numDocs)
                val hits = reader.termQuery("title", "lucene".encodeToByteArray(), 5)
                assertEquals(1, hits.size)
            }
        }

        CheckIndex(dir).use { checker ->
            val status = checker.checkIndex()
            assertTrue(status.clean)
            assertEquals(1, status.numSegments)
            assertTrue(status.segmentInfos[0].openReaderPassed)
        }

        IndexUpgrader(dir, cfg, deletePriorCommits = true).upgrade()
    }

    @Test
    fun testMergePoliciesAndRateLimiter() {
        val sis = SegmentInfos(10)
        for (i in 0 until 4) {
            sis.segments.add(makeCommitInfo("_$i", maxDoc = 100, delCount = if (i == 0) 20 else 0))
        }

        val docPolicy = LogDocMergePolicy().apply { setMergeFactor(2) }
        val natural = docPolicy.findMerges(MergeTrigger.EXPLICIT, sis)
        assertNotNull(natural)
        assertTrue(natural.merges.isNotEmpty())

        assertNull(NoMergePolicy.INSTANCE.findMerges(MergeTrigger.EXPLICIT, sis))

        val bytePolicy = LogByteSizeMergePolicy().apply { setMergeFactor(2) }
        assertNotNull(bytePolicy.findForcedDeletesMerges(sis))

        val oldSis = SegmentInfos(10).apply {
            segments.add(makeCommitInfo("_0", 50, version = LuceneVersion.LUCENE_9_12_0))
        }
        val upgraderPolicy = UpgradeIndexMergePolicy(NoMergePolicy.INSTANCE)
        val forced = upgraderPolicy.findForcedMerges(oldSis, 1, mapOf(oldSis.segments[0] to true))
        assertNotNull(forced)
        assertEquals(1, forced.merges.size)

        val temporal = TemporalMergePolicy().setTemporalField("ts").setMinThreshold(2)
        assertNull(temporal.findMerges(MergeTrigger.EXPLICIT, sis))
        val nowMillis = 1_700_000_000_000L
        temporal.clockMillis = { nowMillis }
        temporal.setSegmentDateRangeOverrides(
            sis.segments.associateWith { TemporalMergePolicy.SegmentDateRange(nowMillis - 10_000L, nowMillis - 1_000L) },
        )
        assertNotNull(temporal.findMerges(MergeTrigger.EXPLICIT, sis))

        val limiter = MergeRateLimiter()
        limiter.setMBPerSec(10.0)
        assertEquals(10.0, limiter.getMBPerSec())
        assertTrue(limiter.pause(1024L) >= 0L)
        assertEquals(1024L, limiter.getTotalBytesWritten())

        val cms = ConcurrentMergeScheduler().apply {
            setMaxMergesAndThreads(4, 2)
            setForceMergeMBPerSec(50.0)
        }
        assertEquals(2, cms.getMaxThreadCount())
        assertEquals(4, cms.getMaxMergeCount())
        assertEquals(50.0, cms.getForceMergeMBPerSec())
        cms.sync()
    }
}
