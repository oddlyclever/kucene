package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.CandidateSetOrdinalIterator as KCandidateSetOrdinalIterator
import com.oddlyclever.kucene.ComparableUtils as KComparableUtils
import com.oddlyclever.kucene.CountFacetRecorder as KCountFacetRecorder
import com.oddlyclever.kucene.DoubleRange as KDoubleRange
import com.oddlyclever.kucene.DoubleRangeFacetCutter as KDoubleRangeFacetCutter
import com.oddlyclever.kucene.DrillDownQuery as KDrillDownQuery
import com.oddlyclever.kucene.DrillSideways as KDrillSideways
import com.oddlyclever.kucene.DrillSidewaysFacetOrchestrator as KDrillSidewaysFacetOrchestrator
import com.oddlyclever.kucene.FacetFieldCollectorManager as KFacetFieldCollectorManager
import com.oddlyclever.kucene.FacetLabel as KFacetLabel
import com.oddlyclever.kucene.FacetOrchestrator as KFacetOrchestrator
import com.oddlyclever.kucene.FacetResult as KFacetResult
import com.oddlyclever.kucene.FacetsCollectorManager as KFacetsCollectorManager
import com.oddlyclever.kucene.FacetsConfig as KFacetsConfig
import com.oddlyclever.kucene.IndexSearcher as KIndexSearcher
import com.oddlyclever.kucene.LabelToOrd as KLabelToOrd
import com.oddlyclever.kucene.LengthOrdinalIterator as KLengthOrdinalIterator
import com.oddlyclever.kucene.LongAggregationsFacetRecorder as KLongAggregationsFacetRecorder
import com.oddlyclever.kucene.LongRange as KLongRange
import com.oddlyclever.kucene.LongRangeFacetCutter as KLongRangeFacetCutter
import com.oddlyclever.kucene.LongRangeQuery as KLongRangeQuery
import com.oddlyclever.kucene.LongValueFacetBuilder as KLongValueFacetBuilder
import com.oddlyclever.kucene.LongValueFacetCutter as KLongValueFacetCutter
import com.oddlyclever.kucene.LongValuesSource as KLongValuesSource
import com.oddlyclever.kucene.MatchAllDocsQuery as KMatchAllDocsQuery
import com.oddlyclever.kucene.MultiDoubleValuesSource as KMultiDoubleValuesSource
import com.oddlyclever.kucene.MultiFacetsRecorder as KMultiFacetsRecorder
import com.oddlyclever.kucene.PostCollectionFaceting as KPostCollectionFaceting
import com.oddlyclever.kucene.RangeFacetBuilderFactory as KRangeFacetBuilderFactory
import com.oddlyclever.kucene.RangeOrdToLabel as KRangeOrdToLabel
import com.oddlyclever.kucene.Reducer as KReducer
import com.oddlyclever.kucene.TaxonomyChildrenOrdinalIterator as KTaxonomyChildrenOrdinalIterator
import com.oddlyclever.kucene.TaxonomyFacetBuilder as KTaxonomyFacetBuilder
import com.oddlyclever.kucene.TaxonomyFacetsCutter as KTaxonomyFacetsCutter
import com.oddlyclever.kucene.TaxonomyOrdLabelBiMap as KTaxonomyOrdLabelBiMap
import com.oddlyclever.kucene.TermQuery as KTermQuery
import com.oddlyclever.kucene.TopScoreDocCollectorManager as KTopScoreDocCollectorManager
import com.oddlyclever.kucene.TopnOrdinalIterator as KTopnOrdinalIterator
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.facet.DrillDownQuery as LDrillDownQuery
import org.apache.lucene.facet.DrillSideways as LDrillSideways
import org.apache.lucene.facet.FacetField
import org.apache.lucene.facet.FacetResult as LFacetResult
import org.apache.lucene.facet.FacetsCollectorManager as LFacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LFacetsConfig
import org.apache.lucene.facet.MultiDoubleValuesSource as LMultiDoubleValuesSource
import org.apache.lucene.facet.range.DoubleRange as LDoubleRange
import org.apache.lucene.facet.range.LongRange as LLongRange
import org.apache.lucene.facet.sortedset.SortedSetDocValuesReaderState as LSortedSetState
import org.apache.lucene.facet.taxonomy.FacetLabel as LFacetLabel
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyReader as LDirectoryTaxonomyReader
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter as LDirectoryTaxonomyWriter
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LogDocMergePolicy
import org.apache.lucene.index.Term
import org.apache.lucene.sandbox.facet.FacetFieldCollectorManager as LFacetFieldCollectorManager
import org.apache.lucene.sandbox.facet.cutters.LongValueFacetCutter as LLongValueFacetCutter
import org.apache.lucene.sandbox.facet.cutters.TaxonomyFacetsCutter as LTaxonomyFacetsCutter
import org.apache.lucene.sandbox.facet.cutters.ranges.DoubleRangeFacetCutter as LDoubleRangeFacetCutter
import org.apache.lucene.sandbox.facet.cutters.ranges.LongRangeFacetCutter as LLongRangeFacetCutter
import org.apache.lucene.sandbox.facet.iterators.CandidateSetOrdinalIterator as LCandidateSetOrdinalIterator
import org.apache.lucene.sandbox.facet.iterators.LengthOrdinalIterator as LLengthOrdinalIterator
import org.apache.lucene.sandbox.facet.iterators.TaxonomyChildrenOrdinalIterator as LTaxonomyChildrenOrdinalIterator
import org.apache.lucene.sandbox.facet.iterators.TopnOrdinalIterator as LTopnOrdinalIterator
import org.apache.lucene.sandbox.facet.labels.LabelToOrd as LLabelToOrd
import org.apache.lucene.sandbox.facet.labels.RangeOrdToLabel as LRangeOrdToLabel
import org.apache.lucene.sandbox.facet.labels.TaxonomyOrdLabelBiMap as LTaxonomyOrdLabelBiMap
import org.apache.lucene.sandbox.facet.recorders.CountFacetRecorder as LCountFacetRecorder
import org.apache.lucene.sandbox.facet.recorders.LongAggregationsFacetRecorder as LLongAggregationsFacetRecorder
import org.apache.lucene.sandbox.facet.recorders.MultiFacetsRecorder as LMultiFacetsRecorder
import org.apache.lucene.sandbox.facet.recorders.Reducer as LReducer
import org.apache.lucene.sandbox.facet.utils.ComparableUtils as LComparableUtils
import org.apache.lucene.sandbox.facet.utils.DrillSidewaysFacetOrchestrator as LDrillSidewaysFacetOrchestrator
import org.apache.lucene.sandbox.facet.utils.FacetOrchestrator as LFacetOrchestrator
import org.apache.lucene.sandbox.facet.utils.LongValueFacetBuilder as LLongValueFacetBuilder
import org.apache.lucene.sandbox.facet.utils.PostCollectionFaceting as LPostCollectionFaceting
import org.apache.lucene.sandbox.facet.utils.RangeFacetBuilderFactory as LRangeFacetBuilderFactory
import org.apache.lucene.sandbox.facet.utils.TaxonomyFacetBuilder as LTaxonomyFacetBuilder
import org.apache.lucene.search.IndexSearcher as LIndexSearcher
import org.apache.lucene.search.LongValuesSource as LLongValuesSource
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.TermQuery as LTermQuery
import org.apache.lucene.search.TopScoreDocCollectorManager as LTopScoreDocCollectorManager
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneSandboxFacetsParityTest {

    private fun buildMultiSegmentIndex(dir: Path) {
        val cfg = IndexWriterConfig(StandardAnalyzer()).apply {
            mergePolicy = LogDocMergePolicy()
        }
        FSDirectory.open(dir).use { fsDir ->
            IndexWriter(fsDir, cfg).use { w ->
                // Segment 1
                w.addDocument(Document().apply {
                    add(StringField("id", "0", Field.Store.YES))
                    add(TextField("body", "kotlin lucene search", Field.Store.YES))
                    add(SortedNumericDocValuesField("cat", 30L))
                    add(SortedNumericDocValuesField("cat", 30L))
                    add(SortedNumericDocValuesField("cat", 10L))
                    add(LongPoint("latency", 5L))
                    add(SortedNumericDocValuesField("latency", 5L))
                    add(LongPoint("latency", 9L))
                    add(SortedNumericDocValuesField("latency", 9L))
                    add(DoubleDocValuesField("price", -3.5))
                    add(NumericDocValuesField("rev", 10L))
                })
                w.addDocument(Document().apply {
                    add(StringField("id", "1", Field.Store.YES))
                    add(TextField("body", "kotlin facet core", Field.Store.YES))
                    add(SortedNumericDocValuesField("cat", 10L))
                    add(LongPoint("latency", 15L))
                    add(SortedNumericDocValuesField("latency", 15L))
                    add(DoubleDocValuesField("price", 0.0))
                    add(NumericDocValuesField("rev", 40L))
                })
                w.commit()
                // Segment 2
                w.addDocument(Document().apply {
                    add(StringField("id", "2", Field.Store.YES))
                    add(TextField("body", "kotlin range collector", Field.Store.YES))
                    add(SortedNumericDocValuesField("cat", 20L))
                    add(LongPoint("latency", 25L))
                    add(SortedNumericDocValuesField("latency", 25L))
                    add(LongPoint("latency", 60L))
                    add(SortedNumericDocValuesField("latency", 60L))
                    add(DoubleDocValuesField("price", 4.5))
                    add(NumericDocValuesField("rev", 25L))
                })
                w.addDocument(Document().apply {
                    add(StringField("id", "3", Field.Store.YES))
                    add(TextField("body", "archive legacy doc", Field.Store.YES))
                    add(SortedNumericDocValuesField("cat", 10L))
                    add(SortedNumericDocValuesField("cat", 40L))
                    add(LongPoint("latency", 80L))
                    add(SortedNumericDocValuesField("latency", 80L))
                    add(DoubleDocValuesField("price", 10.0))
                    add(NumericDocValuesField("rev", 100L))
                })
                w.commit()
            }
        }
    }

    @Test
    fun longValueCutterMultiRecordersTopNAndComparableUtilsMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_sandbox_lv")
        try {
            buildMultiSegmentIndex(dir)
            FSDirectory.open(dir).use { fsDir ->
                DirectoryReader.open(fsDir).use { lReader ->
                    val lSearcher = LIndexSearcher(lReader)
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kReader ->
                        val kSearcher = KIndexSearcher(kReader.asStoreReader())

                        for (term in listOf(null, "kotlin")) {
                            val lQuery = if (term == null) LMatchAllDocsQuery() else LTermQuery(Term("body", term))
                            val kQuery = if (term == null) KMatchAllDocsQuery else KTermQuery("body", term)

                            val lCutter = LLongValueFacetCutter("cat")
                            val lCounts = LCountFacetRecorder()
                            val lAggs = LLongAggregationsFacetRecorder(
                                arrayOf(LLongValuesSource.fromLongField("rev"), LLongValuesSource.fromLongField("rev")),
                                arrayOf(LReducer.SUM, LReducer.MAX),
                            )
                            lSearcher.search(lQuery, LFacetFieldCollectorManager(lCutter, LMultiFacetsRecorder(lCounts, lAggs)))

                            val kCutter = KLongValueFacetCutter("cat")
                            val kCounts = KCountFacetRecorder()
                            val kAggs = KLongAggregationsFacetRecorder(
                                listOf(KLongValuesSource.fromLongField("rev"), KLongValuesSource.fromLongField("rev")),
                                listOf(KReducer.SUM, KReducer.MAX),
                            )
                            kSearcher.search(kQuery, KFacetFieldCollectorManager(kCutter, KMultiFacetsRecorder(kCounts, kAggs)))

                            // Top-N by count descending, tie-break by long value ascending
                            val lTopCount = LTopnOrdinalIterator(lCounts.recordedOrds(), LComparableUtils.byCount(lCounts, lCutter), 4).toArray()
                            val kTopCount = KTopnOrdinalIterator(kCounts.recordedOrds(), KComparableUtils.byCount(kCounts, kCutter), 4).toArray()
                            assertEquals(
                                lTopCount.map { Triple(lCutter.getLabel(it).toString(), lCounts.getCount(it), lAggs.getRecordedValue(it, 0) to lAggs.getRecordedValue(it, 1)) },
                                kTopCount.map { Triple(kCutter.getLabel(it).toString(), kCounts.getCount(it), kAggs.getRecordedValue(it, 0) to kAggs.getRecordedValue(it, 1)) },
                                "LongValueFacetCutter count/agg mismatch for filter=$term",
                            )

                            // Top-N by long value ascending
                            val lByLong = LTopnOrdinalIterator(lCounts.recordedOrds(), LComparableUtils.byLongValue(lCutter), 4).toArray()
                            val kByLong = KTopnOrdinalIterator(kCounts.recordedOrds(), KComparableUtils.byLongValue(kCutter), 4).toArray()
                            assertEquals(
                                lByLong.map { lCutter.getValue(it) },
                                kByLong.map { kCutter.getValue(it) },
                                "byLongValue mismatch for filter=$term",
                            )

                            // In-place sort by aggregated SUM descending
                            val lSorted = lCounts.recordedOrds().toArray()
                            val kSorted = kCounts.recordedOrds().toArray()
                            LComparableUtils.sort(lSorted, LComparableUtils.byAggregatedValue(lCounts, lAggs, 0))
                            KComparableUtils.sort(kSorted, KComparableUtils.byAggregatedValue(kCounts, kAggs, 0))
                            assertEquals(
                                lSorted.map { lCutter.getValue(it) to lAggs.getRecordedValue(it, 0) },
                                kSorted.map { kCutter.getValue(it) to kAggs.getRecordedValue(it, 0) },
                                "byAggregatedValue sort mismatch for filter=$term",
                            )
                        }
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun longAndDoubleRangeCuttersAndCandidateIteratorMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_sandbox_ranges")
        try {
            buildMultiSegmentIndex(dir)
            FSDirectory.open(dir).use { fsDir ->
                DirectoryReader.open(fsDir).use { lReader ->
                    val lSearcher = LIndexSearcher(lReader)
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kReader ->
                        val kSearcher = KIndexSearcher(kReader.asStoreReader())

                        // Non-overlapping AND overlapping unsorted LongRange slices
                        val rangeSpecs = listOf(
                            Triple("mid", 10L to true, 50L to false),
                            Triple("fast", 0L to true, 10L to true),
                            Triple("under30", 0L to true, 30L to false),
                            Triple("slow", 50L to true, 100L to true),
                            Triple("empty", 500L to true, 600L to true),
                        )
                        val lLongRanges = rangeSpecs.map { (lbl, lo, hi) ->
                            LLongRange(lbl, lo.first, lo.second, hi.first, hi.second)
                        }.toTypedArray()
                        val kLongRanges = rangeSpecs.map { (lbl, lo, hi) ->
                            KLongRange(lbl, lo.first, lo.second, hi.first, hi.second)
                        }

                        val lRangeCutter = LLongRangeFacetCutter.create("latency", lLongRanges)
                        val lRangeCounts = LCountFacetRecorder()
                        val lRangeAggs = LLongAggregationsFacetRecorder(
                            arrayOf(LLongValuesSource.fromLongField("rev")),
                            arrayOf(LReducer.SUM),
                        )
                        lSearcher.search(LMatchAllDocsQuery(), LFacetFieldCollectorManager(lRangeCutter, LMultiFacetsRecorder(lRangeCounts, lRangeAggs)))

                        val kRangeCutter = KLongRangeFacetCutter.create("latency", kLongRanges)
                        val kRangeCounts = KCountFacetRecorder()
                        val kRangeAggs = KLongAggregationsFacetRecorder(
                            listOf(KLongValuesSource.fromLongField("rev")),
                            listOf(KReducer.SUM),
                        )
                        kSearcher.search(KMatchAllDocsQuery, KFacetFieldCollectorManager(kRangeCutter, KMultiFacetsRecorder(kRangeCounts, kRangeAggs)))

                        val lLabeler = LRangeOrdToLabel(lLongRanges)
                        val kLabeler = KRangeOrdToLabel(kLongRanges)

                        val lLenIt = LLengthOrdinalIterator(
                            LTopnOrdinalIterator(lRangeCounts.recordedOrds(), LComparableUtils.byOrdinal(), 10),
                        )
                        val kLenIt = KLengthOrdinalIterator(
                            KTopnOrdinalIterator(kRangeCounts.recordedOrds(), KComparableUtils.byOrdinal(), 10),
                        )
                        val lOrds = lLenIt.toArray()
                        val kOrds = kLenIt.toArray()
                        assertEquals(lLenIt.length(), kLenIt.length())
                        assertEquals(
                            lOrds.map { Triple(lLabeler.getLabel(it).toString(), lRangeCounts.getCount(it), lRangeAggs.getRecordedValue(it, 0)) },
                            kOrds.map { Triple(kLabeler.getLabel(it).toString(), kRangeCounts.getCount(it), kRangeAggs.getRecordedValue(it, 0)) },
                        )

                        // CandidateSetOrdinalIterator with present, unrecorded ("empty"), and INVALID_ORD labels
                        val candidateNames = listOf("slow", "empty", "unknown", "fast")
                        val lL2O = object : LLabelToOrd {
                            override fun getOrd(label: LFacetLabel): Int {
                                val idx = rangeSpecs.indexOfFirst { it.first == label.lastComponent() }
                                return if (idx >= 0) idx else LLabelToOrd.INVALID_ORD
                            }

                            override fun getOrds(labels: Array<out LFacetLabel>): IntArray =
                                IntArray(labels.size) { i -> getOrd(labels[i]) }
                        }
                        val kL2O = object : KLabelToOrd {
                            override fun getOrd(facetLabel: KFacetLabel): Int {
                                val idx = rangeSpecs.indexOfFirst { it.first == facetLabel.lastComponent() }
                                return if (idx >= 0) idx else KLabelToOrd.INVALID_ORD
                            }
                        }
                        val lCandOrds = LCandidateSetOrdinalIterator(
                            lRangeCounts,
                            candidateNames.map { LFacetLabel(it) }.toTypedArray(),
                            lL2O,
                        ).toArray()
                        val kCandOrds = KCandidateSetOrdinalIterator(
                            kRangeCounts,
                            candidateNames.map { KFacetLabel(it) },
                            kL2O,
                        ).toArray()
                        assertEquals(lCandOrds.toList(), kCandOrds.toList())

                        // DoubleRangeFacetCutter parity (negative, zero, exclusive/inclusive upper bound)
                        val lDoubleRanges = arrayOf(
                            LDoubleRange("neg", -10.0, true, 0.0, false),
                            LDoubleRange("nonneg_lt10", 0.0, true, 10.0, false),
                            LDoubleRange("ge10", 10.0, true, 100.0, true),
                        )
                        val kDoubleRanges = listOf(
                            KDoubleRange("neg", -10.0, true, 0.0, false),
                            KDoubleRange("nonneg_lt10", 0.0, true, 10.0, false),
                            KDoubleRange("ge10", 10.0, true, 100.0, true),
                        )
                        val lDoubleCounts = LCountFacetRecorder()
                        val kDoubleCounts = KCountFacetRecorder()
                        lSearcher.search(
                            LMatchAllDocsQuery(),
                            LFacetFieldCollectorManager(
                                LDoubleRangeFacetCutter(LMultiDoubleValuesSource.fromDoubleField("price"), lDoubleRanges),
                                lDoubleCounts,
                            ),
                        )
                        kSearcher.search(
                            KMatchAllDocsQuery,
                            KFacetFieldCollectorManager(
                                KDoubleRangeFacetCutter(KMultiDoubleValuesSource.fromDoubleField("price"), kDoubleRanges),
                                kDoubleCounts,
                            ),
                        )
                        val lDoubleOrds = LTopnOrdinalIterator(lDoubleCounts.recordedOrds(), LComparableUtils.byOrdinal(), 10).toArray()
                        val kDoubleOrds = KTopnOrdinalIterator(kDoubleCounts.recordedOrds(), KComparableUtils.byOrdinal(), 10).toArray()
                        assertEquals(
                            lDoubleOrds.map { it to lDoubleCounts.getCount(it) },
                            kDoubleOrds.map { it to kDoubleCounts.getCount(it) },
                        )
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    private data class NormalizedFacetResult(
        val dim: String,
        val path: List<String>,
        val value: Int,
        val childCount: Int,
        val labelValues: List<Pair<String, Int>>,
    )

    private fun normalize(r: LFacetResult): NormalizedFacetResult = NormalizedFacetResult(
        dim = r.dim,
        path = r.path.toList(),
        value = r.value.toInt(),
        childCount = r.childCount,
        labelValues = r.labelValues.map { it.label to it.value.toInt() },
    )

    private fun normalize(r: KFacetResult): NormalizedFacetResult = NormalizedFacetResult(
        dim = r.dim,
        path = r.path,
        value = r.value,
        childCount = r.childCount,
        labelValues = r.labelValues.map { it.label to it.value },
    )

    @Test
    fun facetOrchestratorDrillSidewaysAndPostCollectionFacetingMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_sandbox_orch")
        try {
            buildMultiSegmentIndex(dir)
            FSDirectory.open(dir).use { fsDir ->
                DirectoryReader.open(fsDir).use { lReader ->
                    val lSearcher = LIndexSearcher(lReader)
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kReader ->
                        val kSearcher = KIndexSearcher(kReader.asStoreReader())

                        // 1. FacetOrchestrator with two shared LongValueFacetBuilders + range builders + main hit collector
                        val lCatByVal = LLongValueFacetBuilder("cat")
                        val lCatTop3Count = LLongValueFacetBuilder("cat").withSortByCount().withTopN(3)
                        val lLatency = LRangeFacetBuilderFactory.forLongRanges(
                            "latency",
                            LLongRange("fast", 0L, true, 10L, true),
                            LLongRange("mid", 10L, false, 50L, true),
                            LLongRange("slow", 50L, false, 100L, true),
                        )
                        val lPrice = LRangeFacetBuilderFactory.forDoubleRanges(
                            "price",
                            LDoubleRange("neg", -10.0, true, 0.0, false),
                            LDoubleRange("nonneg", 0.0, true, 100.0, true),
                        )
                        val lTopDocs = LFacetOrchestrator()
                            .addBuilder(lCatByVal)
                            .addBuilder(lCatTop3Count)
                            .addBuilder(lLatency)
                            .addBuilder(lPrice)
                            .collect(LTermQuery(Term("body", "kotlin")), lSearcher, LTopScoreDocCollectorManager(10, 1000))

                        val kCatByVal = KLongValueFacetBuilder("cat")
                        val kCatTop3Count = KLongValueFacetBuilder("cat").withSortByCount().withTopN(3)
                        val kLatency = KRangeFacetBuilderFactory.forLongRanges(
                            "latency",
                            KLongRange("fast", 0L, true, 10L, true),
                            KLongRange("mid", 10L, false, 50L, true),
                            KLongRange("slow", 50L, false, 100L, true),
                        )
                        val kPrice = KRangeFacetBuilderFactory.forDoubleRanges(
                            "price",
                            KDoubleRange("neg", -10.0, true, 0.0, false),
                            KDoubleRange("nonneg", 0.0, true, 100.0, true),
                        )
                        val kTopDocs = KFacetOrchestrator()
                            .addBuilder(kCatByVal)
                            .addBuilder(kCatTop3Count)
                            .addBuilder(kLatency)
                            .addBuilder(kPrice)
                            .collect(KTermQuery("body", "kotlin"), kSearcher, KTopScoreDocCollectorManager(10))

                        assertEquals(
                            lTopDocs.scoreDocs.map { it.doc },
                            kTopDocs.scoreDocs.map { it.docId },
                        )
                        assertEquals(normalize(lCatByVal.result), normalize(kCatByVal.getResult()))
                        assertEquals(normalize(lCatTop3Count.result), normalize(kCatTop3Count.getResult()))
                        assertEquals(normalize(lLatency.result), normalize(kLatency.getResult()))
                        assertEquals(normalize(lPrice.result), normalize(kPrice.getResult()))

                        // 2. DrillSidewaysFacetOrchestrator
                        val lCfg = LFacetsConfig()
                        val lDdq = LDrillDownQuery(lCfg, LMatchAllDocsQuery()).apply {
                            add("latency", LongPoint.newRangeQuery("latency", 0L, 10L))
                        }
                        val lSwLatency = LRangeFacetBuilderFactory.forLongRanges(
                            "latency",
                            LLongRange("fast", 0L, true, 10L, true),
                            LLongRange("mid", 10L, false, 50L, true),
                            LLongRange("slow", 50L, false, 100L, true),
                        )
                        val lDdCat = LLongValueFacetBuilder("cat").withSortByCount()
                        LDrillSidewaysFacetOrchestrator()
                            .addDrillSidewaysBuilder("latency", lSwLatency)
                            .addDrillDownBuilder(lDdCat)
                            .collect(lDdq, LDrillSideways(lSearcher, lCfg, null as LSortedSetState?))
                        val lDdHits = lSearcher.search(lDdq, 10)

                        val kDdq = KDrillDownQuery(baseQuery = KMatchAllDocsQuery).apply {
                            add("latency", KLongRangeQuery("latency", 0L, 10L))
                        }
                        val kSwLatency = KRangeFacetBuilderFactory.forLongRanges(
                            "latency",
                            KLongRange("fast", 0L, true, 10L, true),
                            KLongRange("mid", 10L, false, 50L, true),
                            KLongRange("slow", 50L, false, 100L, true),
                        )
                        val kDdCat = KLongValueFacetBuilder("cat").withSortByCount()
                        val kDdHits = KDrillSidewaysFacetOrchestrator()
                            .addDrillSidewaysBuilder("latency", kSwLatency)
                            .addDrillDownBuilder(kDdCat)
                            .collect(kDdq, KDrillSideways(kSearcher), KTopScoreDocCollectorManager(10))

                        assertEquals(
                            lDdHits.scoreDocs.map { it.doc }.sorted(),
                            kDdHits.scoreDocs.map { it.docId }.sorted(),
                        )
                        assertEquals(normalize(lDdCat.result), normalize(kDdCat.getResult()))
                        assertEquals(normalize(lSwLatency.result), normalize(kSwLatency.getResult()))

                        // 3. PostCollectionFaceting
                        val lDdFc = LFacetsCollectorManager.search(lSearcher, lDdq, 10, LFacetsCollectorManager(true)).facetsCollector()
                        val lSwFc = LFacetsCollectorManager.search(lSearcher, LMatchAllDocsQuery(), 10, LFacetsCollectorManager(true)).facetsCollector()
                        val lPostCutterDd = LLongValueFacetCutter("cat")
                        val lPostCutterSw = LLongValueFacetCutter("cat")
                        val lPostRes = LPostCollectionFaceting(
                            LFacetFieldCollectorManager(lPostCutterDd, LCountFacetRecorder()),
                            mapOf("latency" to LFacetFieldCollectorManager(lPostCutterSw, LCountFacetRecorder())),
                            lDdFc,
                            mapOf("latency" to lSwFc),
                            null,
                        ).collect()

                        val kDdFc = kSearcher.search(kDdq, KFacetsCollectorManager(keepScores = true))
                        val kSwFc = kSearcher.search(KMatchAllDocsQuery, KFacetsCollectorManager(keepScores = true))
                        val kPostCutterDd = KLongValueFacetCutter("cat")
                        val kPostCutterSw = KLongValueFacetCutter("cat")
                        val kPostRes = KPostCollectionFaceting(
                            KFacetFieldCollectorManager(kPostCutterDd, KCountFacetRecorder()),
                            mapOf("latency" to KFacetFieldCollectorManager(kPostCutterSw, KCountFacetRecorder())),
                            kDdFc,
                            mapOf("latency" to kSwFc),
                        ).collect()

                        assertEquals(
                            lPostRes.drillDownResult().recordedOrds().toArray().associate { lPostCutterDd.getValue(it) to lPostRes.drillDownResult().getCount(it) },
                            kPostRes.drillDownResult!!.recordedOrds().toArray().associate { kPostCutterDd.getValue(it) to kPostRes.drillDownResult!!.getCount(it) },
                        )
                        assertEquals(
                            lPostRes.drillSidewaysResults()["latency"]!!.recordedOrds().toArray().associate { lPostCutterSw.getValue(it) to lPostRes.drillSidewaysResults()["latency"]!!.getCount(it) },
                            kPostRes.drillSidewaysResults["latency"]!!.recordedOrds().toArray().associate { kPostCutterSw.getValue(it) to kPostRes.drillSidewaysResults["latency"]!!.getCount(it) },
                        )
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun taxonomySandboxFacetsAndBuilderMatchLucene10() {
        val indexDir = Files.createTempDirectory("kucene_sandbox_taxo_idx")
        val taxoDir = Files.createTempDirectory("kucene_sandbox_taxo_dir")
        try {
            val lCfg = LFacetsConfig().apply {
                setHierarchical("author", false)
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setMultiValued("flag", true)
                setRequireDimCount("flag", true)
            }
            val kCfg = KFacetsConfig().apply {
                setHierarchical("author", false)
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setMultiValued("flag", true)
                setRequireDimCount("flag", true)
            }

            FSDirectory.open(indexDir).use { iFs ->
                FSDirectory.open(taxoDir).use { tFs ->
                    IndexWriter(iFs, IndexWriterConfig(StandardAnalyzer()).apply { mergePolicy = LogDocMergePolicy() }).use { iw ->
                        LDirectoryTaxonomyWriter(tFs).use { tw ->
                            // Segment 1
                            iw.addDocument(lCfg.build(tw, Document().apply {
                                add(TextField("body", "kotlin search", Field.Store.YES))
                                add(NumericDocValuesField("rev", 10L))
                                add(FacetField("author", "alice"))
                                add(FacetField("date", "2024", "05"))
                                add(FacetField("tag", "fast"))
                                add(FacetField("tag", "core"))
                                add(FacetField("flag", "featured"))
                            }))
                            iw.addDocument(lCfg.build(tw, Document().apply {
                                add(TextField("body", "kotlin facets", Field.Store.YES))
                                add(NumericDocValuesField("rev", 40L))
                                add(FacetField("author", "alice"))
                                add(FacetField("date", "2024", "06"))
                                add(FacetField("tag", "fast"))
                                add(FacetField("flag", "new"))
                            }))
                            iw.commit()
                            // Segment 2
                            iw.addDocument(lCfg.build(tw, Document().apply {
                                add(TextField("body", "kotlin sandbox", Field.Store.YES))
                                add(NumericDocValuesField("rev", 25L))
                                add(FacetField("author", "bob"))
                                add(FacetField("date", "2025", "01"))
                                add(FacetField("tag", "core"))
                                add(FacetField("flag", "featured"))
                            }))
                            iw.addDocument(lCfg.build(tw, Document().apply {
                                add(TextField("body", "archive doc", Field.Store.YES))
                                add(NumericDocValuesField("rev", 100L))
                                add(FacetField("author", "carol"))
                                add(FacetField("date", "2024", "05"))
                                add(FacetField("tag", "legacy"))
                            }))
                            iw.commit()
                        }
                    }

                    DirectoryReader.open(iFs).use { lReader ->
                        LDirectoryTaxonomyReader(tFs).use { lTaxo ->
                            val lSearcher = LIndexSearcher(lReader)
                            Lucene10IndexReader.open(MMapDirectory(indexDir)).use { kReader ->
                                DirectoryTaxonomyReader.open(MMapDirectory(taxoDir)).use { kTaxo ->
                                    val kSearcher = KIndexSearcher(kReader.asStoreReader())

                                    for (term in listOf(null, "kotlin")) {
                                        val lQuery = if (term == null) LMatchAllDocsQuery() else LTermQuery(Term("body", term))
                                        val kQuery = if (term == null) KMatchAllDocsQuery else KTermQuery("body", term)

                                        // 1. Direct TaxonomyFacetsCutter + MultiFacetsRecorder + TaxonomyChildrenOrdinalIterator + TaxonomyOrdLabelBiMap
                                        val lBiMap = LTaxonomyOrdLabelBiMap(lTaxo)
                                        val kBiMap = KTaxonomyOrdLabelBiMap(kTaxo)
                                        val lCounts = LCountFacetRecorder()
                                        val lAggs = LLongAggregationsFacetRecorder(
                                            arrayOf(LLongValuesSource.fromLongField("rev"), LLongValuesSource.fromLongField("rev")),
                                            arrayOf(LReducer.SUM, LReducer.MAX),
                                        )
                                        val lCutter = LTaxonomyFacetsCutter(LFacetsConfig.DEFAULT_INDEX_FIELD_NAME, lCfg, lTaxo)
                                        lSearcher.search(lQuery, LFacetFieldCollectorManager(lCutter, LMultiFacetsRecorder(lCounts, lAggs)))

                                        val kCounts = KCountFacetRecorder()
                                        val kAggs = KLongAggregationsFacetRecorder(
                                            listOf(KLongValuesSource.fromLongField("rev"), KLongValuesSource.fromLongField("rev")),
                                            listOf(KReducer.SUM, KReducer.MAX),
                                        )
                                        val kCutter = KTaxonomyFacetsCutter(KFacetsConfig.DEFAULT_INDEX_FIELD_NAME, kCfg, kTaxo)
                                        kSearcher.search(kQuery, KFacetFieldCollectorManager(kCutter, KMultiFacetsRecorder(kCounts, kAggs)))

                                        for (pathList in listOf(listOf("author"), listOf("date"), listOf("date", "2024"), listOf("tag"), listOf("flag"))) {
                                            val lParentOrd = lBiMap.getOrd(LFacetLabel(*pathList.toTypedArray()))
                                            val kParentOrd = kBiMap.getOrd(KFacetLabel(pathList))
                                            val lOrds = LTopnOrdinalIterator(
                                                LTaxonomyChildrenOrdinalIterator(lCounts.recordedOrds(), lTaxo.parallelTaxonomyArrays.parents(), lParentOrd),
                                                LComparableUtils.byAggregatedValue(lCounts, lAggs, 0),
                                                10,
                                            ).toArray()
                                            val kOrds = KTopnOrdinalIterator(
                                                KTaxonomyChildrenOrdinalIterator(kCounts.recordedOrds(), kTaxo.parents(), kParentOrd),
                                                KComparableUtils.byAggregatedValue(kCounts, kAggs, 0),
                                                10,
                                            ).toArray()

                                            assertEquals(lCounts.getCount(lParentOrd), kCounts.getCount(kParentOrd), "parent count mismatch for $pathList filter=$term")
                                            assertEquals(lAggs.getRecordedValue(lParentOrd, 0), kAggs.getRecordedValue(kParentOrd, 0), "parent SUM mismatch for $pathList filter=$term")
                                            assertEquals(
                                                lOrds.map { Triple(lBiMap.getLabel(it).lastComponent(), lCounts.getCount(it), lAggs.getRecordedValue(it, 0) to lAggs.getRecordedValue(it, 1)) }.toSet(),
                                                kOrds.map { Triple(kBiMap.getLabel(it)!!.lastComponent(), kCounts.getCount(it), kAggs.getRecordedValue(it, 0) to kAggs.getRecordedValue(it, 1)) }.toSet(),
                                                "children agg mismatch for $pathList filter=$term",
                                            )
                                        }

                                        // 2. FacetOrchestrator with shared TaxonomyFacetBuilders + TopScoreDocCollectorManager
                                        val lAuthorB = LTaxonomyFacetBuilder(lCfg, lTaxo, "author").withTopN(2)
                                        val lDateB = LTaxonomyFacetBuilder(lCfg, lTaxo, "date")
                                        val lDate24B = LTaxonomyFacetBuilder(lCfg, lTaxo, "date", "2024")
                                        val lTagB = LTaxonomyFacetBuilder(lCfg, lTaxo, "tag")
                                        val lFlagB = LTaxonomyFacetBuilder(lCfg, lTaxo, "flag")
                                        val lHits = LFacetOrchestrator()
                                            .addBuilder(lAuthorB)
                                            .addBuilder(lDateB)
                                            .addBuilder(lDate24B)
                                            .addBuilder(lTagB)
                                            .addBuilder(lFlagB)
                                            .collect(lQuery, lSearcher, LTopScoreDocCollectorManager(10, 1000))

                                        val kAuthorB = KTaxonomyFacetBuilder(kCfg, kTaxo, "author").withTopN(2)
                                        val kDateB = KTaxonomyFacetBuilder(kCfg, kTaxo, "date")
                                        val kDate24B = KTaxonomyFacetBuilder(kCfg, kTaxo, "date", "2024")
                                        val kTagB = KTaxonomyFacetBuilder(kCfg, kTaxo, "tag")
                                        val kFlagB = KTaxonomyFacetBuilder(kCfg, kTaxo, "flag")
                                        val kHits = KFacetOrchestrator()
                                            .addBuilder(kAuthorB)
                                            .addBuilder(kDateB)
                                            .addBuilder(kDate24B)
                                            .addBuilder(kTagB)
                                            .addBuilder(kFlagB)
                                            .collect(kQuery, kSearcher, KTopScoreDocCollectorManager(10))

                                        assertEquals(lHits.scoreDocs.size, kHits.scoreDocs.size)
                                        for ((lb, kb) in listOf(
                                            lAuthorB to kAuthorB,
                                            lDateB to kDateB,
                                            lDate24B to kDate24B,
                                            lTagB to kTagB,
                                            lFlagB to kFlagB,
                                        )) {
                                            val ln = normalize(lb.result)
                                            val kn = normalize(kb.getResult())
                                            assertEquals(ln.dim, kn.dim)
                                            assertEquals(ln.path, kn.path)
                                            assertEquals(ln.value, kn.value, "value mismatch for ${ln.dim}/${ln.path}")
                                            assertEquals(ln.childCount, kn.childCount, "childCount mismatch for ${ln.dim}/${ln.path}")
                                            assertEquals(ln.labelValues.toSet(), kn.labelValues.toSet(), "labels mismatch for ${ln.dim}/${ln.path}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            indexDir.toFile().deleteRecursively()
            taxoDir.toFile().deleteRecursively()
        }
    }
}
