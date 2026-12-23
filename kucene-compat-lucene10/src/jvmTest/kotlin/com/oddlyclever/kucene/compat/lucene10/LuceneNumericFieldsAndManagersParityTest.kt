package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DiversifiedTopDocsCollector
import com.oddlyclever.kucene.DiversifiedTopDocsCollectorManager
import com.oddlyclever.kucene.DocValuesStats
import com.oddlyclever.kucene.DocValuesStatsCollector
import com.oddlyclever.kucene.DocValuesStatsCollectorManager
import com.oddlyclever.kucene.DoubleField
import com.oddlyclever.kucene.DoublePoint
import com.oddlyclever.kucene.DoublePointMultiRangeBuilder
import com.oddlyclever.kucene.FloatField
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.IntField
import com.oddlyclever.kucene.LongField
import com.oddlyclever.kucene.LongPoint
import com.oddlyclever.kucene.LongPointMultiRangeBuilder
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.ProfilerCollector
import com.oddlyclever.kucene.ProfilerCollectorManager
import com.oddlyclever.kucene.Query
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortedNumericSelector
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TopScoreDocCollector
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField as LDoubleDocValuesField
import org.apache.lucene.document.DoubleField as LDoubleField
import org.apache.lucene.document.DoublePoint as LDoublePoint
import org.apache.lucene.document.Field
import org.apache.lucene.document.FloatField as LFloatField
import org.apache.lucene.document.IntField as LIntField
import org.apache.lucene.document.LongField as LLongField
import org.apache.lucene.document.LongPoint as LLongPoint
import org.apache.lucene.document.NumericDocValuesField as LNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.NumericDocValues as LNumericDocValues
import org.apache.lucene.index.Term as LTerm
import org.apache.lucene.misc.search.DocValuesStats as LDocValuesStats
import org.apache.lucene.misc.search.DiversifiedTopDocsCollector as LDiversifiedTopDocsCollector
import org.apache.lucene.misc.search.DiversifiedTopDocsCollectorManager as LDiversifiedTopDocsCollectorManager
import org.apache.lucene.misc.search.DocValuesStatsCollector as LDocValuesStatsCollector
import org.apache.lucene.misc.search.DocValuesStatsCollectorManager as LDocValuesStatsCollectorManager
import org.apache.lucene.sandbox.document.DoublePointMultiRangeBuilder as LDoublePointMultiRangeBuilder
import org.apache.lucene.sandbox.document.LongPointMultiRangeBuilder as LLongPointMultiRangeBuilder
import org.apache.lucene.sandbox.search.ProfilerCollectorManager as LProfilerCollectorManager
import org.apache.lucene.search.Collector
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.Query as LuceneQuery
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortedNumericSelector as LSortedNumericSelector
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.TopScoreDocCollectorManager
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneNumericFieldsAndManagersParityTest {

    @Test
    fun longAndDoublePointsMultiRangeAndUnifiedFieldsMatchLucene10() {
        val sampleLongs = listOf(Long.MIN_VALUE, -999_999_999_999L, -1L, 0L, 1L, 42L, Long.MAX_VALUE)
        for (v in sampleLongs) {
            val lEnc = ByteArray(8).also { LLongPoint.encodeDimension(v, it, 0) }
            val kEnc = LongPoint.encode(v)
            assertContentEquals(lEnc, kEnc)
            assertEquals(v, LongPoint.decodeDimension(lEnc))
        }

        val sampleDoubles = listOf(
            Double.NEGATIVE_INFINITY,
            -123.456,
            -Double.MIN_VALUE,
            -0.0,
            +0.0,
            Double.MIN_VALUE,
            0.001,
            42.5,
            Double.POSITIVE_INFINITY,
            Double.NaN,
        )
        for (d in sampleDoubles) {
            val lEnc = ByteArray(8).also { LDoublePoint.encodeDimension(d, it, 0) }
            val kEnc = DoublePoint.encode(d)
            assertContentEquals(lEnc, kEnc)
            assertEquals(LDoublePoint.nextUp(d).toRawBits(), DoublePoint.nextUp(d).toRawBits())
            assertEquals(LDoublePoint.nextDown(d).toRawBits(), DoublePoint.nextDown(d).toRawBits())
        }

        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(2)).use { w ->
            fun add(
                id: String,
                body: String,
                lPt: Long,
                l2: LongArray,
                dPt: Double,
                d2: DoubleArray,
                lf: Long?,
                inf: Int?,
                df: Double?,
                ff: Float?,
            ) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                add(LLongPoint("lpt", lPt))
                add(LLongPoint("l2", *l2))
                add(LDoublePoint("dpt", dPt))
                add(LDoublePoint("d2", *d2))
                if (lf != null) add(LLongField("lf", lf, Field.Store.YES))
                if (inf != null) add(LIntField("inf", inf, Field.Store.NO))
                if (df != null) add(LDoubleField("df", df, Field.Store.NO))
                if (ff != null) add(LFloatField("ff", ff, Field.Store.NO))
            }
            w.addDocument(add("d0", "kotlin search", -100L, longArrayOf(0L, 5L), -0.0, doubleArrayOf(1.0, 2.0), 300L, 30, 30.5, 3.5f))
            w.addDocument(add("d1", "kotlin lucene search", 500L, longArrayOf(10L, 15L), +0.0, doubleArrayOf(5.0, 6.0), 100L, 10, -2.5, -0.5f))
            w.addDocument(add("d2", "kotlin engine", 10_000L, longArrayOf(30L, 40L), 9.5, doubleArrayOf(9.0, 10.0), 200L, 20, 10.25, 1.25f))
            w.addDocument(add("d3", "other", 99_999L, longArrayOf(80L, 90L), 99.0, doubleArrayOf(20.0, 30.0), null, null, null, null))
            w.commit()
        }

        val kDir = lucene.toKucene()
        DirectoryReader.open(lucene).use { lReader ->
            Lucene10IndexReader.open(kDir).use { l10Reader ->
                val ls = LuceneSearcher(lReader)
                val ks = IndexSearcher(l10Reader.asStoreReader())

                fun assertSameIds(lq: LuceneQuery, kq: Query, label: String) {
                    val lIds = ls.search(lq, 20, LSort.INDEXORDER).scoreDocs.map {
                        lReader.storedFields().document(it.doc).get("id")
                    }
                    val kIds = ks.search(kq, 20, Sort.INDEXORDER).scoreDocs.map {
                        ks.storedDocument(it.docId).get("id")!!
                    }
                    assertEquals(lIds, kIds, label)
                }

                // LongPoint & DoublePoint 1D / 2D queries
                assertSameIds(LLongPoint.newExactQuery("lpt", 500L), LongPoint.newExactQuery("lpt", 500L), "LongPoint.exact")
                assertSameIds(LLongPoint.newRangeQuery("lpt", -100L, 500L), LongPoint.newRangeQuery("lpt", -100L, 500L), "LongPoint.range")
                assertSameIds(LLongPoint.newSetQuery("lpt", -100L, 10_000L), LongPoint.newSetQuery("lpt", -100L, 10_000L), "LongPoint.set")
                assertSameIds(
                    LLongPoint.newRangeQuery("l2", longArrayOf(9L, 14L), longArrayOf(11L, 16L)),
                    LongPoint.newRangeQuery("l2", longArrayOf(9L, 14L), longArrayOf(11L, 16L)),
                    "LongPoint.2d",
                )

                assertSameIds(LDoublePoint.newExactQuery("dpt", -0.0), DoublePoint.newExactQuery("dpt", -0.0), "DoublePoint.-0")
                assertSameIds(LDoublePoint.newExactQuery("dpt", +0.0), DoublePoint.newExactQuery("dpt", +0.0), "DoublePoint.+0")
                assertSameIds(LDoublePoint.newRangeQuery("dpt", -0.0, +0.0), DoublePoint.newRangeQuery("dpt", -0.0, +0.0), "DoublePoint.±0")
                assertSameIds(LDoublePoint.newSetQuery("dpt", +0.0, 9.5), DoublePoint.newSetQuery("dpt", +0.0, 9.5), "DoublePoint.set")
                assertSameIds(
                    LDoublePoint.newRangeQuery("d2", doubleArrayOf(4.0, 5.0), doubleArrayOf(6.0, 7.0)),
                    DoublePoint.newRangeQuery("d2", doubleArrayOf(4.0, 5.0), doubleArrayOf(6.0, 7.0)),
                    "DoublePoint.2d",
                )

                // LongPointMultiRangeBuilder & DoublePointMultiRangeBuilder
                val lMultiLong = LLongPointMultiRangeBuilder("l2", 2).apply {
                    add(longArrayOf(0L, 5L), longArrayOf(1L, 6L))
                    add(longArrayOf(25L, 35L), longArrayOf(35L, 45L))
                }.build()
                val kMultiLong = LongPointMultiRangeBuilder("l2", 2).apply {
                    add(longArrayOf(0L, 5L), longArrayOf(1L, 6L))
                    add(longArrayOf(25L, 35L), longArrayOf(35L, 45L))
                }.build()
                assertSameIds(lMultiLong, kMultiLong, "LongPointMultiRangeBuilder")

                val lMultiDouble = LDoublePointMultiRangeBuilder("d2", 2).apply {
                    add(doubleArrayOf(0.5, 1.5), doubleArrayOf(1.5, 2.5))
                    add(doubleArrayOf(8.5, 9.5), doubleArrayOf(9.5, 10.5))
                }.build()
                val kMultiDouble = DoublePointMultiRangeBuilder("d2", 2).apply {
                    add(doubleArrayOf(0.5, 1.5), doubleArrayOf(1.5, 2.5))
                    add(doubleArrayOf(8.5, 9.5), doubleArrayOf(9.5, 10.5))
                }.build()
                assertSameIds(lMultiDouble, kMultiDouble, "DoublePointMultiRangeBuilder")

                // Unified numeric fields: exact, range, set, sort
                assertSameIds(LLongField.newExactQuery("lf", 300L), LongField.newExactQuery("lf", 300L), "LongField.exact")
                assertSameIds(LLongField.newRangeQuery("lf", 50L, 250L), LongField.newRangeQuery("lf", 50L, 250L), "LongField.range")
                assertSameIds(LLongField.newSetQuery("lf", 100L, 300L), LongField.newSetQuery("lf", 100L, 300L), "LongField.set")

                assertSameIds(LIntField.newExactQuery("inf", 20), IntField.newExactQuery("inf", 20), "IntField.exact")
                assertSameIds(LIntField.newRangeQuery("inf", 15, 35), IntField.newRangeQuery("inf", 15, 35), "IntField.range")
                assertSameIds(LIntField.newSetQuery("inf", 10, 30), IntField.newSetQuery("inf", 10, 30), "IntField.set")

                assertSameIds(LDoubleField.newExactQuery("df", 10.25), DoubleField.newExactQuery("df", 10.25), "DoubleField.exact")
                assertSameIds(LDoubleField.newRangeQuery("df", -5.0, 20.0), DoubleField.newRangeQuery("df", -5.0, 20.0), "DoubleField.range")
                assertSameIds(LDoubleField.newSetQuery("df", -2.5, 30.5), DoubleField.newSetQuery("df", -2.5, 30.5), "DoubleField.set")

                assertSameIds(LFloatField.newExactQuery("ff", -0.5f), FloatField.newExactQuery("ff", -0.5f), "FloatField.exact")
                assertSameIds(LFloatField.newRangeQuery("ff", 1.0f, 4.0f), FloatField.newRangeQuery("ff", 1.0f, 4.0f), "FloatField.range")
                assertSameIds(LFloatField.newSetQuery("ff", -0.5f, 1.25f), FloatField.newSetQuery("ff", -0.5f, 1.25f), "FloatField.set")

                fun assertSameSort(lSort: LSort, kSort: Sort, label: String) {
                    val lIds = ls.search(LMatchAllDocsQuery.INSTANCE, 20, lSort).scoreDocs.map {
                        lReader.storedFields().document(it.doc).get("id")
                    }
                    val kIds = ks.search(MatchAllDocsQuery, 20, kSort).scoreDocs.map {
                        ks.storedDocument(it.docId).get("id")!!
                    }
                    assertEquals(lIds, kIds, label)
                }

                assertSameSort(
                    LSort(LLongField.newSortField("lf", false, LSortedNumericSelector.Type.MIN, 999L)),
                    Sort.of(LongField.newSortField("lf", false, SortedNumericSelector.Min, 999L)),
                    "LongField.sort",
                )
                assertSameSort(
                    LSort(LIntField.newSortField("inf", true, LSortedNumericSelector.Type.MAX, -1)),
                    Sort.of(IntField.newSortField("inf", true, SortedNumericSelector.Max, -1)),
                    "IntField.sort",
                )
                assertSameSort(
                    LSort(LDoubleField.newSortField("df", false, LSortedNumericSelector.Type.MIN, 999.0)),
                    Sort.of(DoubleField.newSortField("df", false, SortedNumericSelector.Min, 999.0)),
                    "DoubleField.sort",
                )
                assertSameSort(
                    LSort(LFloatField.newSortField("ff", true, LSortedNumericSelector.Type.MIN, -9.0f)),
                    Sort.of(FloatField.newSortField("ff", true, SortedNumericSelector.Min, -9.0f)),
                    "FloatField.sort",
                )

                val lDist = ls.search(LLongField.newDistanceFeatureQuery("lf", 2.0f, 200L, 50L), 3)
                val kDist = ks.search(LongField.newDistanceFeatureQuery("lf", 2.0f, 200L, 50L), 3)
                assertEquals(
                    lDist.scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kDist.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )
                for (i in lDist.scoreDocs.indices) {
                    assertEquals(lDist.scoreDocs[i].score.toDouble(), kDist.scoreDocs[i].score.toDouble(), 1e-6)
                }
            }
        }
    }

    @Test
    fun docValuesStatsDiversifiedAndProfilerCollectorManagersMatchLucene10() {
        val lucene = ByteBuffersDirectory()
        IndexWriter(lucene, IndexWriterConfig(StandardAnalyzer()).setMaxBufferedDocs(2)).use { w ->
            fun add(id: String, body: String, group: Long, price: Long, rating: Double) = Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                add(LNumericDocValuesField("group", group))
                add(LNumericDocValuesField("price", price))
                add(LDoubleDocValuesField("rating", rating))
            }
            w.addDocument(add("d0", "kotlin search", 1L, 10L, 1.5))
            w.addDocument(add("d1", "kotlin search engine", 1L, 20L, 2.5))
            w.addDocument(add("d2", "kotlin engine", 1L, 30L, 3.5))
            w.addDocument(add("d3", "kotlin lucene search", 2L, 40L, 4.5))
            w.addDocument(add("d4", "kotlin", 2L, 50L, 5.0))
            w.commit()
        }

        val kDir = lucene.toKucene()
        DirectoryReader.open(lucene).use { lReader ->
            Lucene10IndexReader.open(kDir).use { l10Reader ->
                val ls = LuceneSearcher(lReader)
                val ks = IndexSearcher(l10Reader.asStoreReader())

                // 1. DocValuesStatsCollector + DocValuesStatsCollectorManager
                val lStatsMgr = LDocValuesStatsCollectorManager<Long, LDocValuesStats.LongDocValuesStats> {
                    LDocValuesStats.LongDocValuesStats("price")
                }
                val kStatsMgr = DocValuesStatsCollectorManager {
                    DocValuesStats.LongDocValuesStats("price")
                }
                val lSingleStats = ls.search(LTermQuery(LTerm("body", "kotlin")), lStatsMgr)
                val kSingleStats = ks.search(TermQuery("body", "kotlin"), kStatsMgr)
                assertEquals(lSingleStats.count(), kSingleStats.count)
                assertEquals(lSingleStats.min(), kSingleStats.min)
                assertEquals(lSingleStats.max(), kSingleStats.max)
                assertEquals(lSingleStats.sum(), kSingleStats.sum())
                assertTrue(abs(lSingleStats.mean() - kSingleStats.mean) < 1e-9)

                val lDirectStats = LDocValuesStats.LongDocValuesStats("price")
                ls.search(LTermQuery(LTerm("body", "search")), LDocValuesStatsCollector(lDirectStats))
                val kDirectStats = DocValuesStats.LongDocValuesStats("price")
                ks.search(TermQuery("body", "search"), DocValuesStatsCollector(kDirectStats))
                assertEquals(lDirectStats.sum(), kDirectStats.sum())

                // 2. DiversifiedTopDocsCollector + DiversifiedTopDocsCollectorManager
                fun newLuceneDivManager(numHits: Int, maxHitsPerKey: Int): LDiversifiedTopDocsCollectorManager<LDiversifiedTopDocsCollector> =
                    object : LDiversifiedTopDocsCollectorManager<LDiversifiedTopDocsCollector>(numHits, maxHitsPerKey) {
                        override fun newCollector(): LDiversifiedTopDocsCollector =
                            object : LDiversifiedTopDocsCollector(numHits, maxHitsPerKey) {
                                override fun getKeys(context: org.apache.lucene.index.LeafReaderContext): LNumericDocValues =
                                    org.apache.lucene.index.DocValues.getNumeric(context.reader(), "group")
                            }
                    }

                val lDivMgr = newLuceneDivManager(3, 1)
                val kDivMgr = DiversifiedTopDocsCollectorManager.byNumericField(3, 1, "group")
                val lDivTop = ls.search(LTermQuery(LTerm("body", "kotlin")), lDivMgr)
                val kDivTop = ks.search(TermQuery("body", "kotlin"), kDivMgr)
                assertEquals(lDivTop.totalHits.value().toInt(), kDivTop.totalHits)
                assertEquals(
                    lDivTop.scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kDivTop.scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )

                // Direct Collector usage on IndexSearcher.search(query, collector)
                val lDivDirect = object : LDiversifiedTopDocsCollector(4, 2) {
                    override fun getKeys(context: org.apache.lucene.index.LeafReaderContext): LNumericDocValues =
                        org.apache.lucene.index.DocValues.getNumeric(context.reader(), "group")
                }
                ls.search(LTermQuery(LTerm("body", "kotlin")), lDivDirect)
                val kDivDirect = DiversifiedTopDocsCollector.byNumericField(4, 2, "group")
                ks.search(TermQuery("body", "kotlin"), kDivDirect)
                assertEquals(
                    lDivDirect.topDocs().scoreDocs.map { lReader.storedFields().document(it.doc).get("id") },
                    kDivDirect.topDocs().scoreDocs.map { ks.storedDocument(it.docId).get("id")!! },
                )

                // 3. ProfilerCollector + ProfilerCollectorManager
                val lProfMgr = object : LProfilerCollectorManager("top_hits") {
                    override fun createCollector(): Collector = TopScoreDocCollectorManager(3, 100).newCollector()
                }
                val kProfMgr = ProfilerCollectorManager.of("top_hits") { TopScoreDocCollector(3, 100) }
                val lProfRes = ls.search(LTermQuery(LTerm("body", "kotlin")), lProfMgr)
                val kProfRes = ks.search(TermQuery("body", "kotlin"), kProfMgr)
                assertEquals(lProfRes.reason, kProfRes.reason)
                assertTrue(lProfRes.time >= 0L && kProfRes.time >= 0L)

                val kDirectProf = ProfilerCollector(TopScoreDocCollector(3), "direct")
                ks.search(TermQuery("body", "search"), kDirectProf)
                assertTrue(kDirectProf.getProfileResult().time >= 0L)
            }
        }
    }
}
