package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DoubleRange as KuceneDoubleRange
import com.oddlyclever.kucene.DoubleRangeFacetCounts as KuceneDoubleRangeFacetCounts
import com.oddlyclever.kucene.DoubleValuesSource as KuceneDoubleValuesSource
import com.oddlyclever.kucene.FacetResult as KuceneFacetResult
import com.oddlyclever.kucene.FacetsCollectorManager as KuceneFacetsCollectorManager
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.LabelAndValue as KuceneLabelAndValue
import com.oddlyclever.kucene.LongRange as KuceneLongRange
import com.oddlyclever.kucene.LongRangeFacetCounts as KuceneLongRangeFacetCounts
import com.oddlyclever.kucene.MonitorQuery as KuceneMonitorQuery
import com.oddlyclever.kucene.MonitorQuerySerializer as KuceneMonitorQuerySerializer
import com.oddlyclever.kucene.MultiDoubleValuesSource as KuceneMultiDoubleValuesSource
import com.oddlyclever.kucene.MultiLongValuesSource as KuceneMultiLongValuesSource
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetsCollectorManager as LuceneFacetsCollectorManager
import org.apache.lucene.facet.MultiDoubleValuesSource as LuceneMultiDoubleValuesSource
import org.apache.lucene.facet.MultiLongValuesSource as LuceneMultiLongValuesSource
import org.apache.lucene.facet.range.DoubleRange as LuceneDoubleRange
import org.apache.lucene.facet.range.DoubleRangeFacetCounts as LuceneDoubleRangeFacetCounts
import org.apache.lucene.facet.range.LongRange as LuceneLongRange
import org.apache.lucene.facet.range.LongRangeFacetCounts as LuceneLongRangeFacetCounts
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.monitor.MonitorQuery as LuceneMonitorQuery
import org.apache.lucene.monitor.MonitorQuerySerializer as LuceneMonitorQuerySerializer
import org.apache.lucene.search.DoubleValuesSource as LuceneDoubleValuesSource
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.LongValuesSource as LuceneLongValuesSource
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LuceneMonitorSerializerAndMultiFacetsParityTest {

    @Test
    fun monitorQuerySerializerWireFormatMatchesLucene10() {
        val luceneSerializer =
            LuceneMonitorQuerySerializer.fromParser { q -> LuceneTermQuery(Term("body", q)) }
        val kuceneSerializer =
            KuceneMonitorQuerySerializer.fromParser { q -> KuceneTermQuery("body", q) }

        val cases = listOf(
            "q-meta" to linkedMapOf("tenant" to "core", "tier" to "gold", "lang" to "café"),
            "q-empty" to emptyMap<String, String>(),
        )

        for ((id, meta) in cases) {
            val luceneQuery = LuceneMonitorQuery(id, LuceneTermQuery(Term("body", "kotlin")), "kotlin", meta)
            val kuceneQuery = KuceneMonitorQuery(id, KuceneTermQuery("body", "kotlin"), "kotlin", meta)

            val luceneRef = luceneSerializer.serialize(luceneQuery)
            val luceneBytes = luceneRef.bytes.copyOfRange(luceneRef.offset, luceneRef.offset + luceneRef.length)
            val kuceneBytes = kuceneSerializer.serialize(kuceneQuery)

            assertContentEquals(luceneBytes, kuceneBytes)

            val kuceneFromLucene = kuceneSerializer.deserialize(luceneBytes)
            assertEquals(id, kuceneFromLucene.id)
            assertEquals("kotlin", kuceneFromLucene.queryString)
            assertEquals(meta, kuceneFromLucene.metadata)

            val luceneFromKucene = luceneSerializer.deserialize(BytesRef(kuceneBytes))
            assertEquals(id, luceneFromKucene.id)
            assertEquals("kotlin", luceneFromKucene.queryString)
            assertEquals(meta, luceneFromKucene.metadata)
        }
    }

    private fun buildMultiRangeFixture(dir: Path) {
        data class Row(
            val id: String,
            val cat: String,
            val fast: Boolean,
            val prices: List<Long>,
            val ratings: List<Double>,
            val singleLong: Long?,
            val singleDouble: Double?,
        )

        val rows = listOf(
            // Segment 1
            Row("d0", "keep", true, listOf(5L, 12L, 35L), listOf(-2.5, -1.5, 4.5), 15L, 2.5),
            Row("d1", "keep", false, listOf(18L), listOf(3.0, 4.0), 42L, -0.5),
            Row("d2", "keep", true, emptyList(), emptyList(), null, null),
            Row("d3", "del", true, listOf(10L), listOf(1.0), 10L, 1.0),
            // Segment 2
            Row("d4", "keep", true, listOf(20L, 20L), listOf(-3.0), 8L, 6.0),
            Row("d5", "skip", true, listOf(15L), listOf(2.0), 12L, 2.0),
        )

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                for ((i, row) in rows.withIndex()) {
                    val doc = Document()
                    doc.add(StringField("id", row.id, Field.Store.YES))
                    doc.add(StringField("cat", row.cat, Field.Store.NO))
                    if (row.fast) {
                        doc.add(StringField("fast", "yes", Field.Store.NO))
                    }
                    for (p in row.prices) {
                        doc.add(SortedNumericDocValuesField("price", p))
                    }
                    for (r in row.ratings) {
                        doc.add(SortedNumericDocValuesField("rating", java.lang.Double.doubleToRawLongBits(r)))
                    }
                    if (row.singleLong != null) {
                        doc.add(NumericDocValuesField("single_l", row.singleLong))
                    }
                    if (row.singleDouble != null) {
                        doc.add(DoubleDocValuesField("single_d", row.singleDouble))
                    }
                    writer.addDocument(doc)
                    if (i == 3) {
                        writer.commit()
                    }
                }
                writer.deleteDocuments(Term("id", "d3"))
                writer.commit()
            }
        }
    }

    @Test
    fun longAndDoubleRangeFacetCountsMultiValuedAndFastMatchMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_multi_range_parity")
        try {
            buildMultiRangeFixture(dir)

            val lPriceRanges = arrayOf(
                LuceneLongRange("0..20", 0L, true, 20L, true),
                LuceneLongRange("30..40", 30L, true, 40L, true),
            )
            val kPriceRanges = listOf(
                KuceneLongRange("0..20", 0L, true, 20L, true),
                KuceneLongRange("30..40", 30L, true, 40L, true),
            )
            val lRatingRanges = arrayOf(
                LuceneDoubleRange("neg", -10.0, true, 0.0, false),
                LuceneDoubleRange("pos", 0.0, true, 10.0, true),
            )
            val kRatingRanges = listOf(
                KuceneDoubleRange("neg", -10.0, true, 0.0, false),
                KuceneDoubleRange("pos", 0.0, true, 10.0, true),
            )

            val lAllPrice: LuceneFacetResult
            val lFastPrice: LuceneFacetResult
            val lSingleLongAll: LuceneFacetResult
            val lSingleLongFast: LuceneFacetResult
            val lAllRating: LuceneFacetResult
            val lFastRating: LuceneFacetResult
            val lSingleDoubleAll: LuceneFacetResult
            val lSingleDoubleFast: LuceneFacetResult

            FSDirectory.open(dir).use { luceneDir ->
                DirectoryReader.open(luceneDir).use { reader ->
                    val searcher = LuceneIndexSearcher(reader)
                    val fc = searcher.search(LuceneTermQuery(Term("cat", "keep")), LuceneFacetsCollectorManager())
                    val fastQuery = LuceneTermQuery(Term("fast", "yes"))

                    lAllPrice = LuceneLongRangeFacetCounts("price", fc, *lPriceRanges).getAllChildren("price")
                    lFastPrice = LuceneLongRangeFacetCounts(
                        "price",
                        LuceneMultiLongValuesSource.fromLongField("price"),
                        fc,
                        fastQuery,
                        *lPriceRanges,
                    ).getAllChildren("price")
                    lSingleLongAll = LuceneLongRangeFacetCounts(
                        "single_l",
                        LuceneMultiLongValuesSource.fromSingleValued(LuceneLongValuesSource.fromLongField("single_l")),
                        fc,
                        *lPriceRanges,
                    ).getAllChildren("single_l")
                    lSingleLongFast = LuceneLongRangeFacetCounts(
                        "single_l",
                        LuceneMultiLongValuesSource.fromSingleValued(LuceneLongValuesSource.fromLongField("single_l")),
                        fc,
                        fastQuery,
                        *lPriceRanges,
                    ).getAllChildren("single_l")

                    lAllRating = LuceneDoubleRangeFacetCounts("rating", fc, *lRatingRanges).getAllChildren("rating")
                    lFastRating = LuceneDoubleRangeFacetCounts(
                        "rating",
                        LuceneMultiDoubleValuesSource.fromDoubleField("rating"),
                        fc,
                        fastQuery,
                        *lRatingRanges,
                    ).getAllChildren("rating")
                    lSingleDoubleAll = LuceneDoubleRangeFacetCounts(
                        "single_d",
                        LuceneMultiDoubleValuesSource.fromSingleValued(
                            LuceneDoubleValuesSource.fromDoubleField("single_d"),
                        ),
                        fc,
                        *lRatingRanges,
                    ).getAllChildren("single_d")
                    lSingleDoubleFast = LuceneDoubleRangeFacetCounts(
                        "single_d",
                        LuceneMultiDoubleValuesSource.fromSingleValued(
                            LuceneDoubleValuesSource.fromDoubleField("single_d"),
                        ),
                        fc,
                        fastQuery,
                        *lRatingRanges,
                    ).getAllChildren("single_d")
                }
            }

            Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                val kReader = kBase.asStoreReader()
                val kSearcher = KuceneIndexSearcher(kReader)
                val fc = kSearcher.search(KuceneTermQuery("cat", "keep"), KuceneFacetsCollectorManager())
                val fastQuery = KuceneTermQuery("fast", "yes")

                assertFacetResultEquals(
                    lAllPrice,
                    KuceneLongRangeFacetCounts("price", fc, kPriceRanges).allChildren("price"),
                )
                assertFacetResultEquals(
                    lFastPrice,
                    KuceneLongRangeFacetCounts(
                        "price",
                        KuceneMultiLongValuesSource.fromLongField("price"),
                        fc,
                        fastQuery,
                        kPriceRanges,
                    ).allChildren("price"),
                )
                assertFacetResultEquals(
                    lSingleLongAll,
                    KuceneLongRangeFacetCounts(
                        "single_l",
                        KuceneMultiLongValuesSource.fromSingleValued(
                            KuceneDoubleValuesSource.fromLongField("single_l"),
                        ),
                        fc,
                        null,
                        kPriceRanges,
                    ).allChildren("single_l"),
                )
                // Lucene's single-valued count(LongValuesSource) adds unfiltered hits.totalHits() to
                // totCount; per-bucket labelValues match Kucene's fastMatchQuery-filtered counts.
                val kSingleLongFast = KuceneLongRangeFacetCounts(
                    "single_l",
                    KuceneMultiLongValuesSource.fromSingleValued(
                        KuceneDoubleValuesSource.fromLongField("single_l"),
                    ),
                    fc,
                    fastQuery,
                    kPriceRanges,
                ).allChildren("single_l")
                assertEquals(
                    lSingleLongFast.labelValues.map { KuceneLabelAndValue(it.label, it.value.toInt()) },
                    kSingleLongFast.labelValues,
                )

                assertFacetResultEquals(
                    lAllRating,
                    KuceneDoubleRangeFacetCounts("rating", fc, kRatingRanges).allChildren("rating"),
                )
                assertFacetResultEquals(
                    lFastRating,
                    KuceneDoubleRangeFacetCounts(
                        "rating",
                        KuceneMultiDoubleValuesSource.fromDoubleField("rating"),
                        fc,
                        fastQuery,
                        kRatingRanges,
                    ).allChildren("rating"),
                )
                assertFacetResultEquals(
                    lSingleDoubleAll,
                    KuceneDoubleRangeFacetCounts(
                        "single_d",
                        KuceneMultiDoubleValuesSource.fromSingleValued(
                            KuceneDoubleValuesSource.fromDoubleField("single_d"),
                        ),
                        fc,
                        null,
                        kRatingRanges,
                    ).allChildren("single_d"),
                )
                val kSingleDoubleFast = KuceneDoubleRangeFacetCounts(
                    "single_d",
                    KuceneMultiDoubleValuesSource.fromSingleValued(
                        KuceneDoubleValuesSource.fromDoubleField("single_d"),
                    ),
                    fc,
                    fastQuery,
                    kRatingRanges,
                ).allChildren("single_d")
                assertEquals(
                    lSingleDoubleFast.labelValues.map { KuceneLabelAndValue(it.label, it.value.toInt()) },
                    kSingleDoubleFast.labelValues,
                )
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private fun assertFacetResultEquals(expected: LuceneFacetResult, actual: KuceneFacetResult) {
        assertEquals(expected.dim, actual.dim)
        assertEquals(expected.value.toInt(), actual.value)
        assertEquals(expected.childCount, actual.childCount)
        assertEquals(
            expected.labelValues.map { KuceneLabelAndValue(it.label, it.value.toInt()) },
            actual.labelValues,
        )
    }
}
