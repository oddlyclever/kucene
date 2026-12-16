package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.index.CheckIndex as LuceneCheckIndex
import org.apache.lucene.index.DirectoryReader as LuceneDirectoryReader
import org.apache.lucene.index.IndexWriterConfig as LuceneIndexWriterConfig
import org.apache.lucene.index.LogDocMergePolicy as LuceneLogDocMergePolicy
import org.apache.lucene.index.NoMergePolicy as LuceneNoMergePolicy
import org.apache.lucene.index.TieredMergePolicy as LuceneTieredMergePolicy
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneWriterMergeAndCheckIndexParityTest {
    @Test
    fun writerConfigMergePoliciesCheckIndexAndDiskFormatMatchLucene106() {
        val kCfg = IndexWriterConfig()
        val lCfg = LuceneIndexWriterConfig()
        assertEquals(lCfg.ramBufferSizeMB, kCfg.getRAMBufferSizeMB())
        assertEquals(lCfg.ramPerThreadHardLimitMB, kCfg.getRAMPerThreadHardLimitMB())
        assertEquals(lCfg.readerPooling, kCfg.getReaderPooling())
        assertEquals(lCfg.maxFullFlushMergeWaitMillis, kCfg.getMaxFullFlushMergeWaitMillis())
        assertEquals(lCfg.maxDocValuesOverlays, kCfg.getMaxDocValuesOverlays())
        assertEquals(lCfg.commitOnClose, kCfg.getCommitOnClose())
        assertEquals(lCfg.useCompoundFile, kCfg.getUseCompoundFile())
        assertEquals(lCfg.isCheckPendingFlushOnUpdate(), kCfg.isCheckPendingFlushOnUpdate())

        val kTiered = TieredMergePolicy()
        val lTiered = LuceneTieredMergePolicy()
        assertEquals(lTiered.maxMergedSegmentMB, kTiered.getMaxMergedSegmentMB())
        assertEquals(lTiered.deletesPctAllowed, kTiered.getDeletesPctAllowed())
        assertEquals(lTiered.floorSegmentMB, kTiered.getFloorSegmentMB())
        assertEquals(lTiered.forceMergeDeletesPctAllowed, kTiered.getForceMergeDeletesPctAllowed())
        assertEquals(lTiered.targetSearchConcurrency, kTiered.getTargetSearchConcurrency())
        assertEquals(lTiered.noCFSRatio, kTiered.getNoCFSRatio())

        val kLog = LogDocMergePolicy()
        val lLog = LuceneLogDocMergePolicy()
        assertEquals(lLog.targetSearchConcurrency, kLog.getTargetSearchConcurrency())
        assertEquals(LuceneNoMergePolicy.INSTANCE.noCFSRatio, NoMergePolicy.INSTANCE.getNoCFSRatio())

        assertEquals(LuceneCheckIndex.Level.MIN_VALUE, CheckIndex.Level.MIN_VALUE)
        assertEquals(LuceneCheckIndex.Level.MAX_VALUE, CheckIndex.Level.MAX_VALUE)
        assertEquals(LuceneCheckIndex.Level.DEFAULT_VALUE, CheckIndex.Level.DEFAULT_VALUE)
        assertEquals(LuceneCheckIndex.Level.MIN_LEVEL_FOR_CHECKSUM_CHECKS, CheckIndex.Level.MIN_LEVEL_FOR_CHECKSUM_CHECKS)
        assertEquals(LuceneCheckIndex.Level.MIN_LEVEL_FOR_INTEGRITY_CHECKS, CheckIndex.Level.MIN_LEVEL_FOR_INTEGRITY_CHECKS)
        assertEquals(LuceneCheckIndex.Level.MIN_LEVEL_FOR_SLOW_CHECKS, CheckIndex.Level.MIN_LEVEL_FOR_SLOW_CHECKS)
        val kOpts = CheckIndex.parseOptions(arrayOf("-level", "2", "-segment", "_0", "path"))
        val lOpts = LuceneCheckIndex.parseOptions(arrayOf("-level", "2", "-segment", "_0", "path"))
        assertEquals(lOpts.indexPath, kOpts.getIndexPath())
        assertEquals(lOpts.dirImpl, kOpts.getDirImpl())

        // Write with configured Kucene IndexWriter and verify via both Kucene and Lucene CheckIndex
        val kDir = ByteArrayDirectory()
        IndexWriter(
            kDir,
            IndexWriterConfig()
                .setOpenMode(IndexWriterConfig.OpenMode.CREATE)
                .setMaxBufferedDocs(2)
                .setIndexCreatedVersionMajor(10),
        ).use { w ->
            w.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("tag", "alpha"),
                        IndexableField.Stored("id", StoredValue.Text("1")),
                    ),
                ),
            )
            w.addDocument(
                Lucene10Document(
                    listOf(
                        IndexableField.Indexed.keyword("tag", "beta"),
                        IndexableField.Stored("id", StoredValue.Text("2")),
                    ),
                ),
            )
            w.commit()
        }

        val kStatus = CheckIndex(kDir).use { it.checkIndex() }
        assertTrue(kStatus.clean)
        assertEquals(1, kStatus.numSegments)
        assertFalse(kStatus.missingSegments)

        val lDir = ByteBuffersDirectory()
        for (name in kDir.listAll()) {
            val bytes = kDir.toByteArray(name)
            lDir.createOutput(name, IOContext.DEFAULT).use { it.writeBytes(bytes, 0, bytes.size) }
        }
        val lStatus = LuceneCheckIndex(lDir).use { it.checkIndex() }
        assertTrue(lStatus.clean)
        assertEquals(lStatus.numSegments, kStatus.numSegments)
        LuceneDirectoryReader.open(lDir).use { dr ->
            assertEquals(2, dr.numDocs())
        }
    }
}
