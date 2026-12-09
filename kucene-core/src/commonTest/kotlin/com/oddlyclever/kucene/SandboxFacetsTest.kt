package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.TaxonomyReader
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SandboxFacetsTest {

    @Test
    fun facetLabelValidationSubpathComparisonAndOrdering() {
        val root = FacetLabel()
        assertEquals(0, root.length)
        assertEquals("FacetLabel: []", root.toString())
        assertFailsWith<IllegalArgumentException> { root.lastComponent() }
        assertFailsWith<IllegalArgumentException> { FacetLabel("category", "") }

        val full = FacetLabel("category", "books", "fiction")
        assertEquals(3, full.length)
        assertEquals("fiction", full.lastComponent())
        assertEquals("FacetLabel: [category, books, fiction]", full.toString())
        assertEquals(FacetLabel("category", "books"), full.subpath(2))
        assertEquals(root, full.subpath(0))
        assertFailsWith<IllegalArgumentException> { full.subpath(4) }

        val alpha = FacetLabel("category", "art")
        val prefix = FacetLabel("category", "books")
        assertTrue(alpha < prefix)
        assertTrue(prefix < full)
        assertEquals(0, full.compareTo(FacetLabel(listOf("category", "books", "fiction"))))
    }

    @Test
    fun ordinalIteratorsLengthCandidateSetAndTopN() {
        assertEquals(OrdinalIterator.NO_MORE_ORDS, OrdinalIterator.EMPTY.nextOrd())
        assertContentEquals(intArrayOf(), OrdinalIterator.EMPTY.toArray())

        val raw = OrdinalIterator.fromArray(intArrayOf(OrdinalIterator.NO_MORE_ORDS, 4, 2, OrdinalIterator.NO_MORE_ORDS, 9))
        val counted = LengthOrdinalIterator(raw)
        assertFailsWith<IllegalStateException> { counted.length() }
        assertContentEquals(intArrayOf(4, 2, 9), counted.toArray())
        assertEquals(3, counted.length())

        assertFailsWith<IllegalArgumentException> {
            TopnOrdinalIterator(OrdinalIterator.EMPTY, ComparableUtils.byOrdinal(), 0)
        }

        // CandidateSetOrdinalIterator skips calls to LabelToOrd when recorder is empty
        val emptyRec = CountFacetRecorder()
        val throwingL2O = object : LabelToOrd {
            override fun getOrd(facetLabel: FacetLabel): Int = error("should not be called when empty")
        }
        val emptyCandidates = CandidateSetOrdinalIterator(emptyRec, listOf(FacetLabel("x")), throwingL2O)
        assertContentEquals(intArrayOf(), emptyCandidates.toArray())
    }

    @Test
    fun longValueFacetCutterMultiRecordersTopNAndComparableUtils() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("tag", "go"), SortedNumericDocValuesField("cat", 30L), SortedNumericDocValuesField("cat", 30L), SortedNumericDocValuesField("cat", 10L), NumericDocValuesField("weight", 5L)))
            addDocument(Document.of(TextField("tag", "go"), SortedNumericDocValuesField("cat", 10L), NumericDocValuesField("weight", 20L)))
            addDocument(Document.of(TextField("tag", "go"), SortedNumericDocValuesField("cat", 20L), NumericDocValuesField("weight", 15L)))
            addDocument(Document.of(TextField("tag", "stop"), SortedNumericDocValuesField("cat", 10L), NumericDocValuesField("weight", 100L)))
        }
        val reader = index.asReader()
        val searcher = IndexSearcher(reader)

        val cutter = LongValueFacetCutter("cat")
        val counts = CountFacetRecorder()
        val aggs = LongAggregationsFacetRecorder(
            listOf(LongValuesSource.fromLongField("weight"), LongValuesSource.fromLongField("weight")),
            listOf(Reducer.SUM, Reducer.MAX),
        )
        val multi = MultiFacetsRecorder(counts, aggs)
        assertFailsWith<UnsupportedOperationException> { multi.recordedOrds() }
        assertFailsWith<UnsupportedOperationException> { multi.isEmpty() }
        assertFailsWith<UnsupportedOperationException> { multi.contains(0) }

        searcher.search(TermQuery("tag", "go"), FacetFieldCollectorManager(cutter, multi))

        // Duplicate 30L in doc 0 only counts once!
        val ordByVal = HashMap<Long, Int>()
        val ords = counts.recordedOrds().toArray()
        for (ord in ords) {
            ordByVal[cutter.getValue(ord)] = ord
        }
        assertEquals(setOf(10L, 20L, 30L), ordByVal.keys)
        val ord10 = ordByVal[10L]!!
        val ord20 = ordByVal[20L]!!
        val ord30 = ordByVal[30L]!!

        assertEquals(2, counts.getCount(ord10))
        assertEquals(1, counts.getCount(ord20))
        assertEquals(1, counts.getCount(ord30))
        assertEquals(FacetLabel("10"), cutter.getLabel(ord10))
        assertNull(cutter.getLabel(99))

        assertEquals(25L, aggs.getRecordedValue(ord10, 0))
        assertEquals(20L, aggs.getRecordedValue(ord10, 1))
        assertEquals(15L, aggs.getRecordedValue(ord20, 0))
        assertEquals(5L, aggs.getRecordedValue(ord30, 0))
        assertFailsWith<IllegalArgumentException> { aggs.getRecordedValue(ord10, 2) }

        // byCount(counts, cutter): 10 (count=2), then tie count=1 ordered ascending by long value (20 before 30)
        val topByCountAndVal = TopnOrdinalIterator(
            counts.recordedOrds(),
            ComparableUtils.byCount(counts, cutter),
            2,
        ).toArray().map { cutter.getValue(it) }
        assertEquals(listOf(10L, 20L), topByCountAndVal)

        // byLongValue: ascending numeric value
        val byVal = TopnOrdinalIterator(
            counts.recordedOrds(),
            ComparableUtils.byLongValue(cutter),
            3,
        ).toArray().map { cutter.getValue(it) }
        assertEquals(listOf(10L, 20L, 30L), byVal)

        // byAggregatedValue: max SUM weight is ord10 (25), then ord20 (15), then ord30 (5)
        val sortedBySum = counts.recordedOrds().toArray()
        ComparableUtils.sort(sortedBySum, ComparableUtils.byAggregatedValue(counts, aggs, 0))
        assertEquals(listOf(10L, 20L, 30L), sortedBySum.map { cutter.getValue(it) })
    }

    @Test
    fun longAndDoubleRangeFacetCuttersNonOverlappingOverlappingAndCandidateFilter() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(SortedNumericDocValuesField("latency", 5L), SortedNumericDocValuesField("latency", 8L), DoubleDocValuesField("price", -2.5), NumericDocValuesField("rev", 10L)))
            addDocument(Document.of(SortedNumericDocValuesField("latency", 15L), DoubleDocValuesField("price", 0.0), NumericDocValuesField("rev", 30L)))
            addDocument(Document.of(SortedNumericDocValuesField("latency", 55L), DoubleDocValuesField("price", 9.9), NumericDocValuesField("rev", 20L)))
        }
        val searcher = IndexSearcher(index.asReader())

        // Overlapping unsorted long ranges; doc 0 has 5 and 8 both in "0..10" -> must count doc 0 once
        val longRanges = listOf(
            LongRange("mid", 10L, true, 50L, false),
            LongRange("fast", 0L, true, 10L, true),
            LongRange("all_small", 0L, true, 20L, true),
            LongRange("slow", 50L, true, 100L, true),
        )
        val longCutter = LongRangeFacetCutter.create("latency", longRanges)
        val longCounts = CountFacetRecorder()
        searcher.search(MatchAllDocsQuery, FacetFieldCollectorManager(longCutter, longCounts))

        assertEquals(1, longCounts.getCount(0)) // mid: [10,49] -> doc 1
        assertEquals(1, longCounts.getCount(1)) // fast: [0,10] -> doc 0 (once!)
        assertEquals(2, longCounts.getCount(2)) // all_small: [0,20] -> doc 0, doc 1
        assertEquals(1, longCounts.getCount(3)) // slow: [50,100] -> doc 2

        val labelMapper = RangeOrdToLabel(longRanges)
        val ordLookup = object : LabelToOrd {
            override fun getOrd(facetLabel: FacetLabel): Int {
                val idx = longRanges.indexOfFirst { it.label == facetLabel.lastComponent() }
                return if (idx >= 0) idx else LabelToOrd.INVALID_ORD
            }
        }
        val candidates = CandidateSetOrdinalIterator(
            longCounts,
            listOf(FacetLabel("slow"), FacetLabel("missing"), FacetLabel("fast")),
            ordLookup,
        ).toArray()
        assertContentEquals(intArrayOf(3, 1), candidates)
        assertEquals(listOf("slow", "fast"), labelMapper.getLabels(candidates).map { it?.lastComponent() })

        // DoubleRangeFacetCutter with negative, exclusive, and inclusive bounds
        val doubleRanges = listOf(
            DoubleRange("neg", -10.0, true, 0.0, false),
            DoubleRange("zero_to_ten", 0.0, true, 10.0, false),
        )
        val doubleCutter = DoubleRangeFacetCutter(MultiDoubleValuesSource.fromDoubleField("price"), doubleRanges)
        val doubleCounts = CountFacetRecorder()
        searcher.search(MatchAllDocsQuery, FacetFieldCollectorManager(doubleCutter, doubleCounts))

        assertEquals(1, doubleCounts.getCount(0))
        assertEquals(2, doubleCounts.getCount(1))
        val byOrd = TopnOrdinalIterator(doubleCounts.recordedOrds(), ComparableUtils.byOrdinal(), 5).toArray()
        assertContentEquals(intArrayOf(0, 1), byOrd)
    }

    @Test
    fun hierarchicalRollupAndSumOverflowBehavior() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(NumericDocValuesField("leaf", 10L), NumericDocValuesField("amt", 4L)))
            addDocument(Document.of(NumericDocValuesField("leaf", 11L), NumericDocValuesField("amt", 6L)))
        }
        val searcher = IndexSearcher(index.asReader())

        // Hierarchy: dim=1 -> children [2, 10, 11]; child 2 -> grandchild 20 (empty)
        val rollupCutter = object : FacetCutter {
            override fun createLeafCutter(context: LeafReaderContext): LeafFacetCutter {
                val dv = context.reader.numericDocValues("leaf")
                return object : LeafFacetCutter {
                    private var emitted = false
                    private var ord = OrdinalIterator.NO_MORE_ORDS
                    override fun advanceExact(doc: Int): Boolean {
                        emitted = false
                        if (dv == null || !dv.advanceExact(doc)) return false
                        ord = dv.longValue().toInt()
                        return true
                    }

                    override fun nextOrd(): Int {
                        if (emitted) return OrdinalIterator.NO_MORE_ORDS
                        emitted = true
                        return ord
                    }
                }
            }

            override fun getOrdinalsToRollup(): OrdinalIterator = OrdinalIterator.fromArray(intArrayOf(1))

            override fun getChildrenOrds(ord: Int): OrdinalIterator = when (ord) {
                1 -> OrdinalIterator.fromArray(intArrayOf(2, 10, 11))
                2 -> OrdinalIterator.fromArray(intArrayOf(20))
                else -> OrdinalIterator.EMPTY
            }
        }

        val countRec = CountFacetRecorder()
        val aggRec = LongAggregationsFacetRecorder(
            listOf(LongValuesSource.fromLongField("amt")),
            listOf(Reducer.SUM),
        )
        searcher.search(MatchAllDocsQuery, FacetFieldCollectorManager(rollupCutter, MultiFacetsRecorder(countRec, aggRec)))

        assertEquals(2, countRec.getCount(1))
        assertFalse(countRec.contains(2))
        assertFalse(countRec.contains(20))
        assertEquals(10L, aggRec.getRecordedValue(1, 0))
        val lvCmp = ComparableUtils.byLongValue(LongValueFacetCutter("leaf")).createComparable(0)
        assertTrue(lvCmp == lvCmp && lvCmp.hashCode() == lvCmp.hashCode())

        assertFailsWith<ArithmeticException> { Reducer.SUM.reduce(Int.MAX_VALUE, 1) }
        assertFailsWith<ArithmeticException> { Reducer.SUM.reduce(Long.MAX_VALUE, 1L) }
    }

    @Test
    fun facetOrchestratorDrillSidewaysOrchestratorAndPostCollectionFaceting() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", "kotlin search"), LongPointField("latency", 5L), SortedNumericDocValuesField("latency", 5L), SortedNumericDocValuesField("cat", 10L), SortedNumericDocValuesField("cat", 20L), DoubleDocValuesField("price", 4.5)))
            addDocument(Document.of(TextField("body", "kotlin facets"), LongPointField("latency", 15L), SortedNumericDocValuesField("latency", 15L), SortedNumericDocValuesField("cat", 10L), DoubleDocValuesField("price", 8.0)))
            addDocument(Document.of(TextField("body", "kotlin index"), LongPointField("latency", 60L), SortedNumericDocValuesField("latency", 60L), SortedNumericDocValuesField("cat", 30L), DoubleDocValuesField("price", 12.0)))
        }
        val reader = index.asReader()
        val searcher = IndexSearcher(reader)

        // FacetOrchestrator with two LongValueFacetBuilder on the same field (shared collector) + range builders + main TopScoreDocCollectorManager
        val catByVal = LongValueFacetBuilder("cat")
        val catTop2ByCount = LongValueFacetBuilder("cat").withSortByCount().withTopN(2)
        val latencyRanges = RangeFacetBuilderFactory.forLongRanges(
            "latency",
            LongRange("fast", 0L, true, 10L, true),
            LongRange("mid", 10L, false, 50L, true),
            LongRange("slow", 50L, false, 100L, true),
        )
        val priceRanges = RangeFacetBuilderFactory.forDoubleRanges(
            "price",
            DoubleRange("lt10", 0.0, true, 10.0, false),
            DoubleRange("ge10", 10.0, true, 100.0, true),
        )
        val hits = FacetOrchestrator()
            .addBuilder(catByVal)
            .addBuilder(catTop2ByCount)
            .addBuilder(latencyRanges)
            .addBuilder(priceRanges)
            .collect(TermQuery("body", "kotlin"), searcher, TopScoreDocCollectorManager(10))

        assertEquals(3, hits.scoreDocs.size)
        // Verify collector sharing between catByVal and catTop2ByCount
        assertTrue(catByVal.getResult().labelValues.map { it.label to it.value } == listOf("10" to 2, "20" to 1, "30" to 1))
        assertEquals(listOf("10" to 2, "20" to 1), catTop2ByCount.getResult().labelValues.map { it.label to it.value })
        assertEquals(3, catTop2ByCount.getResult().childCount)
        assertEquals(listOf("fast" to 1, "mid" to 1, "slow" to 1), latencyRanges.getResult().labelValues.map { it.label to it.value })
        assertEquals(listOf("lt10" to 2, "ge10" to 1), priceRanges.getResult().labelValues.map { it.label to it.value })

        // DrillSidewaysFacetOrchestrator + collector-based DrillSideways.search
        val ddq = DrillDownQuery(baseQuery = TermQuery("body", "kotlin")).apply {
            add("latency", LongRangeQuery("latency", 0L, 10L))
        }
        val sidewaysLatency = RangeFacetBuilderFactory.forLongRanges(
            "latency",
            LongRange("fast", 0L, true, 10L, true),
            LongRange("mid", 10L, false, 50L, true),
            LongRange("slow", 50L, false, 100L, true),
        )
        val drillDownCat = LongValueFacetBuilder("cat").withSortByCount()
        val drillDownHits = DrillSidewaysFacetOrchestrator()
            .addDrillSidewaysBuilder("latency", sidewaysLatency)
            .addDrillDownBuilder(drillDownCat)
            .collect(ddq, DrillSideways(searcher), TopScoreDocCollectorManager(10))

        assertEquals(1, drillDownHits.scoreDocs.size)
        assertEquals(listOf("10" to 1, "20" to 1), drillDownCat.getResult().labelValues.map { it.label to it.value })
        assertEquals(listOf("fast" to 1, "mid" to 1, "slow" to 1), sidewaysLatency.getResult().labelValues.map { it.label to it.value })

        // Two distinct builders on one sideways dim must fail
        val badOrchestrator = DrillSidewaysFacetOrchestrator()
            .addDrillSidewaysBuilder("latency", CommonFacetBuilder("a", LongValueFacetCutter("cat"), LongValueFacetCutter("cat")))
            .addDrillSidewaysBuilder("latency", CommonFacetBuilder("b", LongValueFacetCutter("latency"), LongValueFacetCutter("latency")))
        assertFailsWith<IllegalArgumentException> {
            badOrchestrator.collect(ddq, DrillSideways(searcher))
        }

        // PostCollectionFaceting (drill-down + drill-sideways + empty match handling)
        val ddFc = searcher.search(ddq, FacetsCollectorManager(keepScores = true))
        val swFc = searcher.search(TermQuery("body", "kotlin"), FacetsCollectorManager(keepScores = true))
        val ddRec = CountFacetRecorder()
        val swRec = CountFacetRecorder()
        val ddCutter = LongValueFacetCutter("cat")
        val swCutter = LongValueFacetCutter("cat")
        val postResult = PostCollectionFaceting(
            FacetFieldCollectorManager(ddCutter, ddRec),
            mapOf("latency" to FacetFieldCollectorManager(swCutter, swRec)),
            ddFc,
            mapOf("latency" to swFc),
        ).collect()
        val ddMap = postResult.drillDownResult!!.recordedOrds().toArray().associate { ddCutter.getValue(it) to postResult.drillDownResult!!.getCount(it) }
        val swMap = postResult.drillSidewaysResults["latency"]!!.recordedOrds().toArray().associate { swCutter.getValue(it) to postResult.drillSidewaysResults["latency"]!!.getCount(it) }
        assertEquals(mapOf(10L to 1, 20L to 1), ddMap)
        assertEquals(mapOf(10L to 2, 20L to 1, 30L to 1), swMap)

        val emptyFc = searcher.search(TermQuery("body", "nonexistent"), FacetsCollectorManager())
        val emptyPost = PostCollectionFaceting<FacetFieldCollector, CountFacetRecorder, FacetFieldCollector, CountFacetRecorder>(
            FacetFieldCollectorManager(LongValueFacetCutter("cat"), CountFacetRecorder()),
            emptyFc,
        ).collect()
        assertTrue(emptyPost.drillDownResult!!.isEmpty())
    }

    @Test
    fun taxonomySandboxCuttersBiMapChildrenIteratorAndBuilder() {
        // Taxonomy tree:
        // 0: root
        // 1: author -> 2: alpha, 3: beta
        // 4: date -> 5: 2024 (children 6: 05, 7: 06), 8: 2025 (child 9: 01)
        // 10: tag (multi-valued) -> 11: news, 12: core
        val paths = arrayOf(
            emptyList(),
            listOf("author"),
            listOf("author", "alpha"),
            listOf("author", "beta"),
            listOf("date"),
            listOf("date", "2024"),
            listOf("date", "2024", "05"),
            listOf("date", "2024", "06"),
            listOf("date", "2025"),
            listOf("date", "2025", "01"),
            listOf("tag"),
            listOf("tag", "news"),
            listOf("tag", "core"),
        )
        val parentsArr = intArrayOf(-1, 0, 1, 1, 0, 4, 5, 5, 4, 8, 0, 10, 10)
        val childrenArr = intArrayOf(1, 3, -1, -1, 8, 7, -1, -1, 9, -1, 12, -1, -1)
        val siblingsArr = intArrayOf(-1, 4, -1, 2, 10, -1, -1, 6, 5, -1, -1, -1, 11)
        val taxoReader = object : TaxonomyReader {
            override val size: Int get() = paths.size
            override fun getOrdinal(path: List<String>): Int = paths.indexOf(path).let {
                if (it >= 0) it else TaxonomyReader.INVALID_ORDINAL
            }
            override fun getPath(ordinal: Int): List<String>? = if (ordinal in paths.indices) paths[ordinal] else null
            override fun getParent(ordinal: Int): Int = parentsArr[ordinal]
            override fun parents(): IntArray = parentsArr.copyOf()
            override fun children(): IntArray = childrenArr.copyOf()
            override fun siblings(): IntArray = siblingsArr.copyOf()
            override fun close() {}
        }

        val biMap = TaxonomyOrdLabelBiMap(taxoReader)
        assertEquals(FacetLabel("date", "2024", "05"), biMap.getLabel(6))
        assertNull(biMap.getLabel(99))
        assertEquals(6, biMap.getOrd(FacetLabel("date", "2024", "05")))
        assertEquals(LabelToOrd.INVALID_ORD, biMap.getOrd(FacetLabel("date", "2099")))
        assertContentEquals(intArrayOf(2, LabelToOrd.INVALID_ORD), biMap.getOrds(arrayOf(FacetLabel("author", "alpha"), FacetLabel("none"))))

        assertFailsWith<IllegalArgumentException> {
            TaxonomyChildrenOrdinalIterator(OrdinalIterator.EMPTY, taxoReader, LabelToOrd.INVALID_ORD)
        }

        val cfg = FacetsConfig().apply {
            setHierarchical("author", false)
            setHierarchical("date", true)
            setMultiValued("tag", true)
        }
        assertFailsWith<IllegalArgumentException> {
            TaxonomyFacetBuilder(cfg, taxoReader, "unconfigured")
        }

        val index = InMemoryIndex().apply {
            addDocument(Document.of(
                TextField("k", "yes"),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 2L),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 6L),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 11L),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 12L),
            ))
            addDocument(Document.of(
                TextField("k", "yes"),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 2L),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 7L),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 11L),
            ))
            addDocument(Document.of(
                TextField("k", "yes"),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 3L),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 9L),
                SortedNumericDocValuesField(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, 12L),
            ))
        }
        val searcher = IndexSearcher(index.asReader())

        // disableRollup=true skips hierarchical rollup on "date" (ord 4)
        val noRollupRec = CountFacetRecorder()
        val noRollupCutter = TaxonomyFacetsCutter(FacetsConfig.DEFAULT_INDEX_FIELD_NAME, cfg, taxoReader, disableRollup = true)
        searcher.search(MatchAllDocsQuery, FacetFieldCollectorManager(noRollupCutter, noRollupRec))
        assertEquals(0, noRollupRec.getCount(4))
        assertEquals(0, noRollupRec.getCount(5))

        // Shared TaxonomyFacetBuilders across author, date, date/2024, tag, and missing path
        val authorB = TaxonomyFacetBuilder(cfg, taxoReader, "author")
        val dateB = TaxonomyFacetBuilder(cfg, taxoReader, "date")
        val date2024B = TaxonomyFacetBuilder(cfg, taxoReader, "date", "2024")
        val tagB = TaxonomyFacetBuilder(cfg, taxoReader, "tag")
        val missingB = TaxonomyFacetBuilder(cfg, taxoReader, "date", "1999")
        FacetOrchestrator()
            .addBuilder(authorB)
            .addBuilder(dateB)
            .addBuilder(date2024B)
            .addBuilder(tagB)
            .addBuilder(missingB)
            .collect(TermQuery("k", "yes"), searcher)

        val aRes = authorB.getResult()
        assertEquals(3, aRes.value)
        assertEquals(listOf("alpha" to 2, "beta" to 1), aRes.labelValues.map { it.label to it.value })

        val dRes = dateB.getResult()
        assertEquals(3, dRes.value)
        assertEquals(listOf("2024" to 2, "2025" to 1), dRes.labelValues.map { it.label to it.value })

        val d24Res = date2024B.getResult()
        assertEquals(listOf("2024"), d24Res.path)
        assertEquals(2, d24Res.value)
        assertEquals(setOf("05" to 1, "06" to 1), d24Res.labelValues.map { it.label to it.value }.toSet())

        val tRes = tagB.getResult()
        assertEquals(-1, tRes.value) // multiValued without requireDimCount
        assertEquals(setOf("news" to 2, "core" to 2), tRes.labelValues.map { it.label to it.value }.toSet())

        val mRes = missingB.getResult()
        assertEquals(0, mRes.value)
        assertEquals(0, mRes.childCount)
        assertTrue(mRes.labelValues.isEmpty())
    }
}
