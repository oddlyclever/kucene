package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.index.CheckIndex as LuceneCheckIndex
import org.apache.lucene.store.ByteArrayDataOutput
import org.apache.lucene.store.NIOFSDirectory
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneMergePoliciesAndCheckIndexParityTest {
    @Test
    fun testIndexWriterProducesLuceneCheckIndexCleanIndex() {
        val tempDir = Files.createTempDirectory("kucene-checkindex-parity")
        try {
            val kDir = com.oddlyclever.kucene.store.openFileSystemDirectory(tempDir.toString())
            val cfg = IndexWriterConfig()
                .setOpenMode(IndexWriterConfig.OpenMode.CREATE)
                .setMaxBufferedDocs(4)

            IndexWriter(kDir, cfg).use { writer ->
                writer.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("body", "parity"),
                            IndexableField.Stored("key", StoredValue.Text("k1")),
                        ),
                    ),
                )
                writer.addDocument(
                    Lucene10Document(
                        listOf(
                            IndexableField.Indexed.keyword("body", "check"),
                            IndexableField.Stored("key", StoredValue.Text("k2")),
                        ),
                    ),
                )
                writer.commit()
            }

            CheckIndex(kDir).use { kCheck ->
                val ks = kCheck.checkIndex()
                assertTrue(ks.clean)
                assertEquals(1, ks.numSegments)
            }

            NIOFSDirectory(tempDir).use { lDir ->
                LuceneCheckIndex(lDir).use { lCheck ->
                    val ls = lCheck.checkIndex()
                    assertTrue(ls.clean, "Apache Lucene CheckIndex failed on Kucene IndexWriter output")
                    assertEquals(1, ls.numSegments)
                    assertEquals(2, ls.segmentInfos[0].maxDoc)
                }
            }
            kDir.close()
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
