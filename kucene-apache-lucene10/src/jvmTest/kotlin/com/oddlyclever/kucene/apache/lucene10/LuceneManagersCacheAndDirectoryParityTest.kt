package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MultiCollectorManager
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.PhraseQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.SearcherLifetimeManager
import com.oddlyclever.kucene.SearcherManager
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TopDocs
import com.oddlyclever.kucene.TopScoreDocCollectorManager
import com.oddlyclever.kucene.TotalHitCountCollectorManager
import com.oddlyclever.kucene.UsageTrackingQueryCachingPolicy
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.ByteWritesTrackingDirectoryWrapper
import com.oddlyclever.kucene.store.FilterDirectory
import com.oddlyclever.kucene.store.WriteCategory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.misc.store.ByteWritesTrackingDirectoryWrapper as LByteWritesTrackingDirectoryWrapper
import org.apache.lucene.search.BooleanClause as LBooleanClause
import org.apache.lucene.search.BooleanQuery as LBooleanQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.MultiCollectorManager as LMultiCollectorManager
import org.apache.lucene.search.PhraseQuery as LPhraseQuery
import org.apache.lucene.search.PrefixQuery as LPrefixQuery
import org.apache.lucene.search.ScoreDoc as LScoreDoc
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.TopDocs as LTopDocs
import org.apache.lucene.search.TopScoreDocCollectorManager as LTopScoreDocCollectorManager
import org.apache.lucene.search.TotalHitCountCollectorManager as LTotalHitCountCollectorManager
import org.apache.lucene.search.UsageTrackingQueryCachingPolicy as LUsageTrackingQueryCachingPolicy
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.FilterDirectory as LFilterDirectory
import org.apache.lucene.store.IOContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LuceneManagersCacheAndDirectoryParityTest {
    private fun copyToByteArrayDir(lucene: org.apache.lucene.store.Directory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun collectorManagersAndCachingPolicyMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(3)).use { w ->
            val texts = listOf(
                "lucene search engine",
                "search ranking benchmark",
                "kmp full text search",
                "lucene search lucene",
                "collector manager reduce",
                "query cache policy",
                "searcher manager refresh",
                "filter directory wrapper",
            )
            for (i in texts.indices) {
                w.addDocument(
                    Document().apply {
                        add(StringField("id", "d$i", Field.Store.YES))
                        add(TextField("body", texts[i], Field.Store.NO))
                    },
                )
            }
            w.commit()
        }

        val dir = copyToByteArrayDir(lucene)
        DirectoryReader.open(lucene).use { lr ->
            Lucene10IndexReader.open(dir).asStoreReader().use { kr ->
                val ls = LuceneSearcher(lr)
                val ks = IndexSearcher(kr)
                val lq = LTermQuery(LTerm("body", "search"))
                val kq = TermQuery("body", "search")

                val lTop1 = ls.search(lq, LTopScoreDocCollectorManager(3, Int.MAX_VALUE))
                val kTop1 = ks.search(kq, TopScoreDocCollectorManager(3, Int.MAX_VALUE))
                assertEquals(lTop1.totalHits.value().toInt(), kTop1.totalHits)
                assertEquals(
                    lTop1.scoreDocs.map { it.doc to it.score },
                    kTop1.scoreDocs.map { it.docId to it.score.toFloat() },
                )

                val lAfter = lTop1.scoreDocs.last()
                val kAfter = kTop1.scoreDocs.last()
                val lTop2 = ls.search(lq, LTopScoreDocCollectorManager(3, lAfter, Int.MAX_VALUE))
                val kTop2 = ks.search(kq, TopScoreDocCollectorManager(3, kAfter, Int.MAX_VALUE))
                assertEquals(
                    lTop2.scoreDocs.map { it.doc to it.score },
                    kTop2.scoreDocs.map { it.docId to it.score.toFloat() },
                )

                val lMulti = ls.search(
                    lq,
                    LMultiCollectorManager(
                        LTopScoreDocCollectorManager(2, Int.MAX_VALUE),
                        LTotalHitCountCollectorManager(ls.slices),
                    ),
                )
                val kMulti = ks.search(
                    kq,
                    MultiCollectorManager(
                        TopScoreDocCollectorManager(2, Int.MAX_VALUE),
                        TotalHitCountCollectorManager(),
                    ),
                )
                assertEquals((lMulti[0] as LTopDocs).scoreDocs.map { it.doc }, (kMulti[0] as TopDocs).scoreDocs.map { it.docId })
                assertEquals(lMulti[1] as Int, kMulti[1] as Int)

                // UsageTrackingQueryCachingPolicy threshold parity
                val lPolicy = LUsageTrackingQueryCachingPolicy(32)
                val kPolicy = UsageTrackingQueryCachingPolicy(32)
                val queryPairs = listOf(
                    LTermQuery(LTerm("body", "search")) to TermQuery("body", "search"),
                    LMatchAllDocsQuery() to MatchAllDocsQuery,
                    LPrefixQuery(LTerm("body", "luc")) to PrefixQuery("body", "luc"),
                    LBooleanQuery.Builder().add(LTermQuery(LTerm("body", "a")), LBooleanClause.Occur.MUST).build() to
                        BooleanQuery(listOf(BooleanClause(TermQuery("body", "a"), Occur.Must))),
                    LPhraseQuery("body", "search", "engine") to PhraseQuery("body", listOf("search", "engine")),
                )
                for ((lt, kt) in queryPairs) {
                    repeat(6) { round ->
                        lPolicy.onUse(lt)
                        kPolicy.onUse(kt)
                        assertEquals(lPolicy.shouldCache(lt), kPolicy.shouldCache(kt), "$kt round=$round")
                    }
                }
            }
        }
    }

    @Test
    fun byteWritesTrackingAndSearcherManagersWorkWithLucene10() {
        val lBase = ByteBuffersDirectory()
        val lTracked = LByteWritesTrackingDirectoryWrapper(lBase)
        assertSame(lBase, LFilterDirectory.unwrap(lTracked))

        val kBase = ByteArrayDirectory()
        val kTracked = ByteWritesTrackingDirectoryWrapper(kBase)
        assertSame(kBase, FilterDirectory.unwrap(kTracked))

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer())).use { w ->
            w.addDocument(Document().apply { add(TextField("body", "first commit doc", Field.Store.NO)) })
            w.commit()
        }
        // Mirror Lucene files into kTracked under FLUSH and verify byte total parity
        var expectedBytes = 0L
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                expectedBytes += bytes.size
                kTracked.createOutput(name, WriteCategory.FLUSH).use { out ->
                    out.writeBytes(bytes, 0, bytes.size)
                }
            }
        }
        assertEquals(expectedBytes, kTracked.flushedBytes)
        assertEquals(expectedBytes, kTracked.totalBytesWritten)

        // Check SearcherManager + SearcherLifetimeManager over Lucene10IndexReader reopen
        val r1 = Lucene10IndexReader.open(kTracked).asStoreReader()
        var currentVersion = 1L
        val mgr = SearcherManager(r1, reopen = { _ ->
            if (currentVersion == 1L) null else Lucene10IndexReader.open(kTracked).asStoreReader()
        })
        val lifetime = SearcherLifetimeManager()
        val firstSearcher = mgr.acquire()
        lifetime.record(firstSearcher, currentVersion)
        assertEquals(1, firstSearcher.count(TermQuery("body", "first")))

        // Commit a second doc and refresh
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer())).use { w ->
            w.addDocument(Document().apply { add(TextField("body", "second commit doc", Field.Store.NO)) })
            w.commit()
        }
        val refreshedDir = copyToByteArrayDir(lucene)
        for (name in refreshedDir.listAll()) {
            if (name !in kTracked.listAll()) {
                refreshedDir.openInput(name).use { input ->
                    val bytes = ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) }
                    kTracked.createOutput(name, WriteCategory.FLUSH).use { it.writeBytes(bytes, 0, bytes.size) }
                }
            } else {
                // Overwrite updated segments_N
                if (name.startsWith("segments")) {
                    kTracked.deleteFile(name)
                    refreshedDir.openInput(name).use { input ->
                        val bytes = ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) }
                        kTracked.createOutput(name, WriteCategory.FLUSH).use { it.writeBytes(bytes, 0, bytes.size) }
                    }
                }
            }
        }

        currentVersion = 2L
        assertTrue(mgr.maybeRefresh())
        val secondSearcher = mgr.acquire()
        assertEquals(2, secondSearcher.count(MatchAllDocsQuery))
        assertNotNull(lifetime.acquire(1L))?.let { pinned ->
            assertEquals(1, pinned.count(MatchAllDocsQuery))
            lifetime.release(pinned)
        }
        mgr.release(firstSearcher)
        mgr.release(secondSearcher)
        mgr.close()
        lifetime.close()
    }
}
