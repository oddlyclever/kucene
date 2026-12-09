package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FacetSetsAndRangeOnRangeTest {
    @Test
    fun facetSetsExactAndRangeMatchersWork() {
        val index = InMemoryIndex().apply {
            addDocument(
                Document(
                    listOf(
                        StringField("keep", "yes"),
                        FacetSetsField.create(
                            "ints",
                            IntFacetSet(10, 20),
                            IntFacetSet(30, 40),
                        ),
                        FacetSetsField.create("floats", FloatFacetSet(-1.5f, 2.5f)),
                        FacetSetsField.create("doubles", DoubleFacetSet(1.25, 9.5)),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("keep", "yes"),
                        FacetSetsField.create("ints", IntFacetSet(15, 25)),
                        FacetSetsField.create("floats", FloatFacetSet(0.0f, 3.0f)),
                        FacetSetsField.create("doubles", DoubleFacetSet(2.0, 4.0)),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("keep", "no"),
                        FacetSetsField.create("ints", IntFacetSet(10, 20)),
                        FacetSetsField.create("doubles", DoubleFacetSet(1.25, 9.5)),
                    ),
                ),
            )
        }
        val reader = index.asReader()
        val searcher = IndexSearcher(reader)

        val intCounts = MatchingFacetSetsCounts(
            field = "ints",
            reader = reader,
            facetSetDecoder = FacetSetDecoder.decodeInts,
            matchingDocs = null,
            fastMatchQuery = TermQuery("keep", "yes"),
            matchers = listOf(
                ExactFacetSetMatcher("exact10_20", IntFacetSet(10, 20)),
                RangeFacetSetMatcher(
                    "range",
                    DimRange.fromLongs(10L, true, 30L, false),
                    DimRange.fromLongs(15L, true, 25L, true),
                ),
            ),
        )
        assertEquals(2, intCounts.allChildren("ints").value)
        assertEquals(
            listOf(LabelAndValue("exact10_20", 1), LabelAndValue("range", 2)),
            intCounts.allChildren("ints").labelValues,
        )
        assertEquals(
            listOf(LabelAndValue("range", 2), LabelAndValue("exact10_20", 1)),
            intCounts.topChildren(5, "ints").labelValues,
        )
        assertEquals(listOf(intCounts.topChildren(5, "ints")), intCounts.allDims(5))
        assertFailsWith<UnsupportedOperationException> { intCounts.specificValue("ints", "range") }

        val floatCounts = MatchingFacetSetsCounts(
            "floats",
            reader,
            FacetSetDecoder.decodeInts,
            RangeFacetSetMatcher(
                "neg",
                DimRange.fromFloats(-2.0f, true, 0.0f, false),
                DimRange.fromFloats(2.0f, true, 3.0f, true),
            ),
            ExactFacetSetMatcher("zero", FloatFacetSet(0.0f, 3.0f)),
        )
        assertEquals(
            listOf(LabelAndValue("neg", 1), LabelAndValue("zero", 1)),
            floatCounts.topChildren(5, "floats").labelValues,
        )

        val doubleCounts = MatchingFacetSetsCounts(
            "doubles",
            reader,
            FacetSetDecoder.decodeLongs,
            RangeFacetSetMatcher(
                "d_box",
                DimRange.fromDoubles(1.0, false, 3.0, true),
                DimRange.fromDoubles(3.0, true, 10.0, false),
            ),
        )
        assertEquals(3, doubleCounts.topChildren(5, "doubles").value)
        assertEquals(1, searcher.search(TermQuery("keep", "no"), 10).totalHits)

        assertFailsWith<IllegalArgumentException> { FacetSetsField.create("bad") }
        assertFailsWith<IllegalArgumentException> {
            FacetSetsField.create("mixed", IntFacetSet(1), LongFacetSet(1L))
        }
        assertFailsWith<IllegalArgumentException> {
            FacetSetsField.create("dims", IntFacetSet(1), IntFacetSet(1, 2))
        }
    }

    @Test
    fun rangeOnRangeAndRandomSamplingWork() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(RangeDocValuesField.longs("lr", 10L, 20L), RangeDocValuesField.doubles("dr", 1.0, 5.0))))
            addDocument(Document(listOf(RangeDocValuesField.longs("lr", 12L, 18L), RangeDocValuesField.doubles("dr", 2.0, 4.0))))
            addDocument(Document(listOf(RangeDocValuesField.longs("lr", 5L, 25L), RangeDocValuesField.doubles("dr", 0.5, 6.0))))
            addDocument(Document(listOf(RangeDocValuesField.longs("lr2d", longArrayOf(0L, 0L), longArrayOf(10L, 10L)))))
            addDocument(Document(listOf(StringField("tag", "no_ranges"))))
        }
        val reader = index.asReader()

        val lIntersects = LongRangeOnRangeFacetCounts(
            "lr",
            reader,
            RangeRelation.Intersects,
            LongRangeOnRange("mid", 15L, true, 22L, false),
            LongRangeOnRange("far", 100L, true, 200L, true),
        )
        assertEquals(3, lIntersects.allChildren("lr").value)
        assertEquals(listOf(LabelAndValue("mid", 3), LabelAndValue("far", 0)), lIntersects.allChildren("lr").labelValues)
        assertEquals(listOf(LabelAndValue("mid", 3)), lIntersects.topChildren(5, "lr").labelValues)

        val lContains = LongRangeOnRangeFacetCounts(
            "lr",
            reader,
            RangeRelation.Contains,
            LongRangeOnRange("sub", 11L, true, 19L, true),
        )
        // Doc 0 ([10,20]) and doc 2 ([5,25]) contain [11,19]; doc 1 ([12,18]) does not.
        assertEquals(listOf(LabelAndValue("sub", 2)), lContains.topChildren(5, "lr").labelValues)

        val l2dWithin = LongRangeOnRangeFacetCounts(
            "lr2d",
            reader,
            RangeRelation.Within,
            LongRangeOnRange("outer", longArrayOf(-5L, -5L), longArrayOf(15L, 15L)),
        )
        assertEquals(1, l2dWithin.topChildren(5, "lr2d").value)

        val dCrosses = DoubleRangeOnRangeFacetCounts(
            "dr",
            reader,
            RangeRelation.Crosses,
            DoubleRangeOnRange("right", 3.5, true, 5.5, true),
        )
        // Docs 0 ([1,5]), 1 ([2,4]), 2 ([0.5,6]) intersect [3.5, 5.5]; docs 0 and 1 are not within [3.5, 5.5], while doc 2 contains it (still crosses!)
        assertEquals(3, dCrosses.topChildren(5, "dr").value)

        // RandomSamplingFacetsCollector
        val many = InMemoryIndex().apply {
            for (i in 0 until 100) {
                addDocument(
                    Document(
                        listOf(
                            StringField("all", "yes"),
                            NumericDocValuesField("price", (i % 10).toLong()),
                        ),
                    ),
                )
            }
        }
        val manyReader = many.asReader()
        val manySearcher = IndexSearcher(manyReader)
        val collector = RandomSamplingFacetsCollector(sampleSize = 25, seed = 12345L)
        val sampled = collector.sample(manySearcher, TermQuery("all", "yes"))
        assertEquals(100, collector.totalHits)
        assertEquals(0.25, collector.samplingRate)
        assertTrue(sampled.size in 20..30)

        val sampledCounts = LongValueFacetCounts("price", manyReader, sampled)
        val top = sampledCounts.topChildren(10, "price")
        val amortized = collector.amortizeFacetCounts(top, manyReader)
        assertEquals(100, amortized.value)
        assertTrue(amortized.labelValues.all { it.value in 0..100 })
    }
}
