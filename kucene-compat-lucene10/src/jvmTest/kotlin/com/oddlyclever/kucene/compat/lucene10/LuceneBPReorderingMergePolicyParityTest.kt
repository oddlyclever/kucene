package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.openFileSystemDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.SegmentInfos as LuceneSegmentInfos
import org.apache.lucene.index.TieredMergePolicy as LuceneTieredMergePolicy
import org.apache.lucene.misc.index.BPIndexReorderer as LuceneBPIndexReorderer
import org.apache.lucene.misc.index.BPReorderingMergePolicy as LuceneBPReorderingMergePolicy
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.store.MMapDirectory
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneBPReorderingMergePolicyParityTest {

    @Test
    fun mergedSegmentDiagnosticsAndCheckIndexMatchLucene106() {
        val kRoot = createTempDirectory("kucene-bp-merge")
        val lRoot = createTempDirectory("lucene-bp-merge")
        try {
            val groups = listOf(
                listOf("alpha", "apricot", "amber"),
                listOf("beta", "berry", "bronze"),
                listOf("gamma", "grape", "gold"),
                listOf("delta", "date", "diamond"),
            )

            // Build 2-segment index and forceMerge(1) in Kucene with BPReorderingMergePolicy.
            val kDir = openFileSystemDirectory(kRoot.toString())
            val kPolicy = BPReorderingMergePolicy(
                delegate = TieredSegmentMergePolicy(),
                reorderer = BPIndexReorderer().apply {
                    setMinDocFreq(2)
                    setMinPartitionSize(4)
                    setMaxIters(20)
                },
            ).apply {
                setMinNaturalMergeNumDocs(Int.MAX_VALUE)
            }
            Lucene10IndexWriter(
                kDir,
                Lucene10IndexWriterConfig(maxBufferedDocs = 24, mergePolicy = kPolicy),
            ).use { writer ->
                repeat(48) { idx ->
                    val grp = groups[idx % groups.size]
                    writer.addDocument(
                        Lucene10Document(
                            listOf(
                                IndexableField.Indexed("body", grp.mapIndexed { p, t -> TokenOccurrence(t.encodeToByteArray(), p) }),
                                IndexableField.Indexed.keyword("tag", "doc_$idx"),
                            ),
                        ),
                    )
                }
                writer.forceMerge(1)
                writer.commit()
            }
            kDir.close()

            // Mirror in Apache Lucene 10.6.0 with Lucene BPReorderingMergePolicy.
            val lDir = MMapDirectory(lRoot)
            val lPolicy = LuceneBPReorderingMergePolicy(
                LuceneTieredMergePolicy(),
                LuceneBPIndexReorderer().apply {
                    setMinDocFreq(2)
                    setMinPartitionSize(4)
                    setMaxIters(20)
                },
            ).apply {
                setMinNaturalMergeNumDocs(Int.MAX_VALUE)
            }
            IndexWriter(
                lDir,
                IndexWriterConfig(StandardAnalyzer()).apply {
                    maxBufferedDocs = 24
                    mergePolicy = lPolicy
                },
            ).use { lw ->
                repeat(48) { idx ->
                    val grp = groups[idx % groups.size]
                    lw.addDocument(
                        LuceneDocument().apply {
                            add(LuceneTextField("body", grp.joinToString(" "), LuceneField.Store.NO))
                            add(LuceneStringField("tag", "doc_$idx", LuceneField.Store.YES))
                        },
                    )
                }
                lw.forceMerge(1)
                lw.commit()
            }

            // Open Kucene-written index directly with Lucene 10.6.0 CheckIndex & DirectoryReader.
            MMapDirectory(kRoot).use { kAsLuceneDir ->
                CheckIndex(kAsLuceneDir).use { checker ->
                    val status = checker.checkIndex()
                    assertTrue(status.clean, "CheckIndex reported non-clean status on Kucene BP-merged index")
                }

                val kSegInfos = LuceneSegmentInfos.readLatestCommit(kAsLuceneDir)
                val lSegInfos = LuceneSegmentInfos.readLatestCommit(lDir)
                assertEquals(1, kSegInfos.size())
                assertEquals(1, lSegInfos.size())
                assertEquals(
                    lSegInfos.info(0).info.diagnostics["bp.reordered"],
                    kSegInfos.info(0).info.diagnostics["bp.reordered"],
                )
                assertEquals("true", kSegInfos.info(0).info.diagnostics["bp.reordered"])

                DirectoryReader.open(kAsLuceneDir).use { kReader ->
                    DirectoryReader.open(lDir).use { lReader ->
                        val ks = LuceneIndexSearcher(kReader)
                        val ls = LuceneIndexSearcher(lReader)
                        for (term in listOf("alpha", "beta", "gamma", "delta")) {
                            assertEquals(
                                ls.count(LuceneTermQuery(LuceneTerm("body", term))),
                                ks.count(LuceneTermQuery(LuceneTerm("body", term))),
                            )
                        }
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
