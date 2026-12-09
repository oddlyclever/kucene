package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.openFileSystemDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.SegmentInfos as LuceneSegmentInfos
import org.apache.lucene.index.TieredMergePolicy as LuceneTieredMergePolicy
import org.apache.lucene.sandbox.index.MergeOnFlushMergePolicy as LuceneMergeOnFlushMergePolicy
import org.apache.lucene.store.MMapDirectory
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMergeOnFlushMergePolicyParityTest {

    @Test
    fun mergeOnFlushThresholdAndCommitMergeBehaviorMatchLucene106() {
        val kRoot = createTempDirectory("kucene-moflush")
        val lRoot = createTempDirectory("lucene-moflush")
        try {
            val kDir = openFileSystemDirectory(kRoot.toString())
            val kPolicy = MergeOnFlushMergePolicy(TieredSegmentMergePolicy()).apply {
                setSmallSegmentThresholdMB(100.0)
            }
            Lucene10IndexWriter(
                kDir,
                Lucene10IndexWriterConfig(maxBufferedDocs = 3, mergePolicy = kPolicy),
            ).use { writer ->
                repeat(9) { i ->
                    writer.addDocument(
                        Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "d$i"))),
                    )
                }
                writer.commit()
            }
            kDir.close()

            val lDir = MMapDirectory(lRoot)
            val lPolicy = LuceneMergeOnFlushMergePolicy(LuceneTieredMergePolicy()).apply {
                setSmallSegmentThresholdMB(100.0)
            }
            assertEquals(lPolicy.smallSegmentThresholdMB, kPolicy.getSmallSegmentThresholdMB(), 1e-9)

            IndexWriter(
                lDir,
                IndexWriterConfig(StandardAnalyzer()).apply {
                    maxBufferedDocs = 3
                    mergePolicy = lPolicy
                },
            ).use { lw ->
                repeat(9) { i ->
                    lw.addDocument(LuceneDocument().apply { add(LuceneStringField("id", "d$i", LuceneField.Store.YES)) })
                }
                lw.commit()
            }

            MMapDirectory(kRoot).use { kAsLuceneDir ->
                CheckIndex(kAsLuceneDir).use { checker ->
                    assertTrue(checker.checkIndex().clean)
                }
                val kInfos = LuceneSegmentInfos.readLatestCommit(kAsLuceneDir)
                val lInfos = LuceneSegmentInfos.readLatestCommit(lDir)
                assertEquals(lInfos.size(), kInfos.size())
                assertEquals(1, kInfos.size())

                DirectoryReader.open(kAsLuceneDir).use { kr ->
                    DirectoryReader.open(lDir).use { lr ->
                        assertEquals(lr.numDocs(), kr.numDocs())
                    }
                }
            }
            lDir.close()
        } finally {
            kRoot.toFile().deleteRecursively()
            lRoot.toFile().deleteRecursively()
        }
    }
}
