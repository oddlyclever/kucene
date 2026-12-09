package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.LRUQueryCache
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.PrefixQuery
import com.oddlyclever.kucene.QueryTimeout
import com.oddlyclever.kucene.QueryTimeoutImpl
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TimeLimitingCollector
import com.oddlyclever.kucene.TopFieldCollectorManager
import com.oddlyclever.kucene.TotalHitCountCollector
import com.oddlyclever.kucene.TotalHitCountCollectorManager
import com.oddlyclever.kucene.UsageTrackingQueryCachingPolicy
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.QueryTimeout as LQueryTimeout
import org.apache.lucene.index.QueryTimeoutImpl as LQueryTimeoutImpl
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.search.FieldDoc as LFieldDoc
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.LRUQueryCache as LLRUQueryCache
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.PrefixQuery as LPrefixQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortField as LSortField
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.TopFieldCollectorManager as LTopFieldCollectorManager
import org.apache.lucene.search.TopScoreDocCollectorManager as LTopScoreDocCollectorManager
import org.apache.lucene.search.TotalHitCountCollectorManager as LTotalHitCountCollectorManager
import org.apache.lucene.search.UsageTrackingQueryCachingPolicy as LUsageTrackingQueryCachingPolicy
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneTopFieldTimeoutAndCacheParityTest {

    @Test
    fun topFieldCollectorManagerTimeoutAndQueryCacheMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(2)).use { w ->
            fun add(id: String, body: String, rank: Long, weight: Double, tag: String?) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                add(NumericDocValuesField("rank", rank))
                add(DoubleDocValuesField("weight", weight))
                if (tag != null) add(SortedDocValuesField("tag", BytesRef(tag)))
            }
            w.addDocument(add("d0", "kotlin search", 20L, 2.5, "beta"))
            w.addDocument(add("d1", "kotlin lucene", 10L, 5.0, "alpha"))
            w.addDocument(add("d2", "kotlin fast search", 10L, 1.5, "gamma"))
            w.addDocument(add("d3", "kotlin", 30L, 9.0, null))
            w.commit()
        }

        val kDir = lucene.toKucene()
        DirectoryReader.open(lucene).use { lReader ->
            Lucene10IndexReader.open(kDir).use { l10Reader ->
                val ls = LuceneSearcher(lReader)
                val ks = IndexSearcher(l10Reader.asStoreReader())

                // 1. TopFieldCollectorManager + FieldDoc pagination parity
                val lSort = LSort(
                    LSortField("rank", LSortField.Type.LONG),
                    LSortField("weight", LSortField.Type.DOUBLE, true),
                    LSortField("tag", LSortField.Type.STRING).apply { missingValue = LSortField.STRING_LAST },
                    LSortField.FIELD_DOC,
                )
                val kSort = Sort.of(
                    SortField.Numeric("rank"),
                    SortField.DoubleField("weight", reverse = true),
                    SortField.StringField("tag", missingLast = true),
                    SortField.Doc(),
                )

                val lPage1 = ls.search(LTermQuery(LTerm("body", "kotlin")), LTopFieldCollectorManager(lSort, 2, null, Int.MAX_VALUE))
                val kPage1 = ks.search(TermQuery("body", "kotlin"), TopFieldCollectorManager(kSort, 2, null, Int.MAX_VALUE))
                assertEquals(lPage1.totalHits.value().toInt(), kPage1.totalHits)
                assertEquals(
                    lPage1.scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kPage1.fieldDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )

                val lPage2 = ls.search(
                    LTermQuery(LTerm("body", "kotlin")),
                    LTopFieldCollectorManager(lSort, 2, lPage1.scoreDocs.last() as LFieldDoc, Int.MAX_VALUE),
                )
                val kPage2 = ks.search(
                    TermQuery("body", "kotlin"),
                    TopFieldCollectorManager(kSort, 2, kPage1.fieldDocs.last(), Int.MAX_VALUE),
                )
                assertEquals(
                    lPage2.scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kPage2.fieldDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )

                // 2. QueryTimeout / IndexSearcher.timedOut() parity
                ls.timeout = LQueryTimeoutImpl(0L)
                ks.timeout = QueryTimeoutImpl(0L)
                val lTimed = ls.search(LMatchAllDocsQuery.INSTANCE, 10)
                val kTimed = ks.search(MatchAllDocsQuery, 10)
                assertEquals(ls.timedOut(), ks.timedOut())
                assertTrue(kTimed.scoreDocs.size <= lTimed.scoreDocs.size || kTimed.totalHits == 0)

                val lsFresh = LuceneSearcher(lReader)
                val ksFresh = IndexSearcher(l10Reader.asStoreReader())
                lsFresh.timeout = LQueryTimeout { true }
                ksFresh.timeout = QueryTimeout { true }
                val lExitTop = lsFresh.search(LPrefixQuery(LTerm("body", "kot")), LTopScoreDocCollectorManager(10, Int.MAX_VALUE))
                val kExitTop = ksFresh.search(PrefixQuery("body", "kot"), com.oddlyclever.kucene.TopScoreDocCollectorManager(10, Int.MAX_VALUE))
                assertTrue(lsFresh.timedOut() && ksFresh.timedOut())
                assertEquals(0, lExitTop.scoreDocs.size)
                assertEquals(0, kExitTop.scoreDocs.size)

                val kCounter = TotalHitCountCollector()
                val kTlc = TimeLimitingCollector(kCounter, QueryTimeoutImpl(0L))
                ls.timeout = null
                ks.timeout = null
                ks.search(MatchAllDocsQuery, kTlc)
                assertTrue(kTlc.timedOut)
                assertFalse(ks.timedOut())

                // 3. IndexSearcher + LRUQueryCache + UsageTrackingQueryCachingPolicy parity
                val lCache = LLRUQueryCache(16, 1024L * 1024L, { true }, Float.POSITIVE_INFINITY)
                val kCache = LRUQueryCache(16, 1024L * 1024L)
                ls.queryCache = lCache
                ls.queryCachingPolicy = LUsageTrackingQueryCachingPolicy()
                ks.queryCache = kCache
                ks.queryCachingPolicy = UsageTrackingQueryCachingPolicy()

                val lPrefix = LPrefixQuery(LTerm("body", "kot"))
                val kPrefix = PrefixQuery("body", "kot")
                repeat(3) {
                    val lc = ls.search(lPrefix, LTotalHitCountCollectorManager(ls.slices))
                    val kc = ks.search(kPrefix, TotalHitCountCollectorManager())
                    assertEquals(lc, kc)
                }
                assertTrue(lCache.hitCount > 0L)
                assertTrue(kCache.hitCount > 0L)
                assertTrue(lCache.cacheSize > 0L)
                assertTrue(kCache.cacheSize > 0L)
            }
        }
    }
}
