package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.InfoStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class WriterMergeAndCheckIndexGapClosureTest {
    private fun kw(name: String, value: String) = IndexableField.Indexed.keyword(name, value)

    @Test
    fun writerConfigSettingsAffectProducedIndex() {
        val dir = ByteArrayDirectory()
        val tiered = TieredMergePolicy()
            .setMaxMergedSegmentMB(128.0)
            .setDeletesPctAllowed(15.0)
            .setFloorSegmentMB(1.0)
            .setForceMergeDeletesPctAllowed(25.0)
            .setTargetSearchConcurrency(2)
        tiered.setNoCFSRatio(0.0)
        tiered.setMaxCFSSegmentSizeMB(16.0)
        assertEquals(128.0, tiered.getMaxMergedSegmentMB())
        assertEquals(15.0, tiered.getDeletesPctAllowed())
        assertEquals(1.0, tiered.getFloorSegmentMB())
        assertEquals(25.0, tiered.getForceMergeDeletesPctAllowed())
        assertEquals(2, tiered.getTargetSearchConcurrency())

        val cfg = IndexWriterConfig()
            .setOpenMode(IndexWriterConfig.OpenMode.CREATE)
            .setIndexCreatedVersionMajor(9)
            .setParentField("_parent")
            .setMaxDocValuesOverlays(4)
            .setRAMPerThreadHardLimitMB(512)
            .setReaderPooling(false)
            .setMaxFullFlushMergeWaitMillis(250L)
            .setCheckPendingFlushUpdate(false)
            .setMaxBufferedDocs(1)
            .setMergePolicy(tiered)

        assertEquals(9, cfg.getIndexCreatedVersionMajor())
        assertEquals("_parent", cfg.getParentField())
        assertEquals(4, cfg.getMaxDocValuesOverlays())
        assertEquals(512, cfg.getRAMPerThreadHardLimitMB())
        assertFalse(cfg.getReaderPooling())
        assertEquals(250L, cfg.getMaxFullFlushMergeWaitMillis())
        assertFalse(cfg.isCheckPendingFlushOnUpdate())
        assertFailsWith<IllegalArgumentException> { cfg.setRAMPerThreadHardLimitMB(0) }

        IndexWriter(dir, cfg).use { writer ->
            writer.addDocument(
                Lucene10Document(
                    listOf(
                        kw("id", "d1"),
                        IndexableField.DocValue.numeric("_parent", 1L),
                        IndexableField.DocValue.numeric("rank", 10L),
                        IndexableField.Stored("body", StoredValue.Text("one")),
                    ),
                ),
            )
            writer.addDocument(
                Lucene10Document(
                    listOf(
                        kw("id", "d2"),
                        IndexableField.DocValue.numeric("_parent", 1L),
                        IndexableField.DocValue.numeric("rank", 20L),
                        IndexableField.Stored("body", StoredValue.Text("two")),
                    ),
                ),
            )
            assertTrue("id" in writer.getFieldNames())
            writer.deleteDocuments(Term("id", "d1"))
            writer.forceMerge(1)
            writer.commit()
        }

        val sis = SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader)
        assertEquals(9, sis.indexCreatedVersionMajor)
        assertEquals(1, sis.size())
        // The fully deleted segment is dropped, and forceMerge(1) leaves the one remaining segment alone, as Lucene's
        // TieredMergePolicy does for a single original segment without deletes; flushed segments follow
        // useCompoundFile, not noCFSRatio, so it stays a compound file.
        assertTrue(sis.segments.single().info.isCompoundFile)
        Lucene10IndexReader.open(dir).use { r ->
            assertEquals("_parent", r.segments.single().fieldInfos.getParentField())
        }
    }

    @Test
    fun writerMaintenanceOpsAndCheckIndexExorciseWork() {
        val dir = ByteArrayDirectory()
        val cfg = IndexWriterConfig()
            .setOpenMode(IndexWriterConfig.OpenMode.CREATE)
            .setMaxBufferedDocs(10)
            .setSoftDeletesField("_soft")
        IndexWriter(dir, cfg).use { writer ->
            val seq1 = writer.addDocument(
                Lucene10Document(
                    listOf(
                        kw("id", "k1"),
                        IndexableField.DocValue.numeric("v", 1L),
                        IndexableField.Point("p", ByteArray(8).also { NumericPointUtils.longToSortableBytes(42L, it, 0) }, 1, 8),
                    ),
                ),
            )
            assertEquals(1L, seq1)
            assertEquals(1, writer.numRamDocs())
            assertEquals(1L, writer.getPendingNumDocs())
            assertEquals(0L, writer.getFlushingBytes())
            assertTrue(writer.flushNextBuffer())
            assertEquals(0, writer.numRamDocs())

            writer.updateDocuments(Term("id", "k1"), listOf(Lucene10Document(listOf(kw("id", "k2"), IndexableField.DocValue.numeric("v", 2L)))))
            writer.updateDocValues(Term("id", "k2"), IndexableField.DocValue.numeric("v", 99L))
            writer.commit()

            writer.softUpdateDocuments(
                Term("id", "k2"),
                listOf(Lucene10Document(listOf(kw("id", "k3"), IndexableField.DocValue.numeric("v", 3L)))),
                IndexableField.DocValue.numeric("_soft", 1L),
            )
            writer.deleteDocuments(Term("id", "k2"))
            val cntBefore = writer.getSegmentInfosCounter()
            assertEquals(cntBefore + 1L, writer.advanceSegmentInfosCounter())
            writer.advanceSegmentInfosVersion()
            writer.forceMergeDeletes()
            writer.maybeMerge()
            writer.deleteUnusedFiles()
            writer.commit()

            val exc = IllegalStateException("disk error")
            writer.onTragicEvent(exc, "test")
            assertSame(exc, writer.getTragicException())
        }

        // Check CheckIndex options, levels, assertions, and per-subsystem checks
        assertTrue(CheckIndex.assertsOn())
        val parsed = CheckIndex.parseOptions(arrayOf("-level", "2", "-exorcise", "-verbose", "-segment", "_0", "/tmp/idx"))
        assertEquals(2, parsed.level)
        assertTrue(parsed.doExorcise && parsed.verbose)
        assertEquals(listOf("_0"), parsed.onlySegments)
        assertEquals("/tmp/idx", parsed.getIndexPath())
        CheckIndex.Level.checkIfLevelInBounds(3)
        assertFailsWith<IllegalArgumentException> { CheckIndex.Level.checkIfLevelInBounds(4) }

        val validStatus = CheckIndex(dir).use { ci ->
            val st = ci.checkIndex()
            assertTrue(st.clean)
            assertNotNull(st.segmentInfos.single().termIndexStatus)
            assertNotNull(st.segmentInfos.single().docValuesStatus)
            st
        }
        assertEquals(0, CheckIndex(dir).use { it.doCheck(CheckIndex.Options()) })

        // Add a corrupt second segment reference in SegmentInfos and verify exorciseIndex removes it
        val sis = SegmentInfos.readLatestCommit(dir, Lucene104Codec.segmentInfoReader)
        val badInfo = SegmentInfo(
            name = "_bad",
            id = ByteArray(16) { 0x55 },
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = 1,
            isCompoundFile = true,
            codecName = "Lucene104",
        )
        Lucene99SegmentInfoFormat.write(dir, badInfo)
        sis.add(SegmentCommitInfo(badInfo))
        sis.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)

        CheckIndex(dir).use { ci ->
            val broken = ci.checkIndex()
            assertFalse(broken.clean)
            assertEquals(1, broken.numBadSegments)
            ci.exorciseIndex(broken)
            val fixed = ci.checkIndex()
            assertTrue(fixed.clean)
            assertEquals(1, fixed.numSegments)
            assertTrue(fixed.segmentsFileName != null)
        }

        val logPolicy = LogDocMergePolicy().apply { setTargetSearchConcurrency(2) }
        assertEquals(2, logPolicy.getTargetSearchConcurrency())
        val filtered = FilterMergePolicy(NoMergePolicy.INSTANCE)
        assertSame(NoMergePolicy.INSTANCE, filtered.unwrap())
        assertEquals(1.0, NoMergePolicy.INSTANCE.getNoCFSRatio())
        assertEquals(
            sis.segments.first().info.isCompoundFile,
            NoMergePolicy.INSTANCE.useCompoundFile(validStatus.newSegments ?: sis, sis.segments.first()),
        )
    }
}
