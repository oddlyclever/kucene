package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MonitorSerializerAndMultiRangeFacetsTest {

    @Test
    fun monitorQuerySerializerRoundTripsAndRejectsNullQueryString() {
        val serializer = MonitorQuerySerializer.fromParser { q -> TermQuery("body", q) }
        val meta = linkedMapOf("tenant" to "search", "priority" to "high")
        val original =
            MonitorQuery(
                id = "q-1",
                query = TermQuery("body", "kotlin"),
                queryString = "kotlin",
                metadata = meta,
            )

        val encoded = serializer.serialize(original)
        val decoded = serializer.deserialize(encoded)
        assertEquals(original.id, decoded.id)
        assertEquals("kotlin", decoded.queryString)
        assertEquals(meta, decoded.metadata)
        assertEquals(TermQuery("body", "kotlin"), decoded.query)

        val noMeta = MonitorQuery("q-2", TermQuery("body", "lucene"), "lucene")
        val decodedNoMeta = serializer.deserialize(serializer.serialize(noMeta))
        assertEquals("q-2", decodedNoMeta.id)
        assertEquals("lucene", decodedNoMeta.queryString)
        assertTrue(decodedNoMeta.metadata.isEmpty())

        assertFailsWith<IllegalArgumentException> {
            serializer.serialize(MonitorQuery("q-no-str", TermQuery("body", "x")))
        }
    }

    @Test
    fun monitorQueryTimeListenerReportsEvaluatedQueries() {
        Monitor().use { monitor ->
            monitor.register(
                MonitorQuery("match_q", TermQuery("body", "kotlin")),
                MonitorQuery(
                    "selected_non_match",
                    BooleanQuery.of(
                        BooleanClause(TermQuery("body", "kotlin"), Occur.Must),
                        BooleanClause(TermQuery("body", "absent"), Occur.Must),
                    ),
                ),
                MonitorQuery("filtered_out", TermQuery("body", "rust")),
            )

            val matchTimings = LinkedHashMap<String, Long>()
            val debugTimings = LinkedHashMap<String, Long>()
            var activeMap = matchTimings
            monitor.addQueryTimeListener { queryId, timeInNanos ->
                activeMap[queryId] = (activeMap[queryId] ?: 0L) + timeInNanos
            }

            val doc = Document.of(TextField("body", "kotlin multiplatform search"))
            val matches = monitor.match(doc, QueryMatch.SIMPLE_MATCHER)
            assertEquals(1, matches.matchCount)
            assertNotNull(matches.matches("match_q"))
            assertTrue(matchTimings.containsKey("match_q"))
            assertTrue(matchTimings.containsKey("selected_non_match"))
            assertTrue(!matchTimings.containsKey("filtered_out"))
            assertTrue(matchTimings.values.all { it >= 0L })

            activeMap = debugTimings
            val debugMatches = monitor.debug(doc, QueryMatch.SIMPLE_MATCHER)
            assertEquals(1, debugMatches.matcher.getMatchCount(0))
            assertTrue(debugTimings.containsKey("match_q"))
            assertTrue(debugTimings.containsKey("selected_non_match"))
            assertTrue(!debugTimings.containsKey("filtered_out"))
        }
    }

    @Test
    fun multiValuesSourcesUnwrapAndReadFieldsCorrectly() {
        val singleLong = DoubleValuesSource.fromLongField("single_l")
        val wrappedLong = MultiLongValuesSource.fromSingleValued(singleLong)
        assertSame(singleLong, MultiLongValuesSource.unwrapSingleton(wrappedLong))
        assertNull(MultiLongValuesSource.unwrapSingleton(MultiLongValuesSource.fromLongField("multi_l")))

        val singleDouble = DoubleValuesSource.fromDoubleField("single_d")
        val wrappedDouble = MultiDoubleValuesSource.fromSingleValued(singleDouble)
        assertSame(singleDouble, MultiDoubleValuesSource.unwrapSingleton(wrappedDouble))
        assertNull(MultiDoubleValuesSource.unwrapSingleton(MultiDoubleValuesSource.fromDoubleField("multi_d")))

        val index = InMemoryIndex().apply {
            addDocument(
                Document(
                    buildList {
                        add(TextField("cat", "keep"))
                        add(NumericDocValuesField("single_l", 42L))
                        add(DoubleDocValuesField("single_d", 3.5))
                        add(FloatDocValuesField("single_f", 2.25f))
                        add(SortedNumericDocValuesField("multi_l", 10L))
                        add(SortedNumericDocValuesField("multi_l", 20L))
                        addAll(DoubleField.fields("sortable_d", -1.5))
                        addAll(DoubleField.fields("sortable_d", 4.5))
                        addAll(FloatField.fields("sortable_f", 1.25f))
                    },
                ),
            )
        }
        val reader = index.asReader()
        val ctx = reader.leaves().single()

        val lVals = MultiLongValuesSource.fromIntField("multi_l").getValues(ctx)
        assertTrue(lVals.advanceExact(0))
        assertEquals(2L, lVals.getValueCount())
        assertEquals(10L, lVals.nextValue())
        assertEquals(20L, lVals.nextValue())

        val dSortable = MultiDoubleValuesSource.fromSortableDoubleField("sortable_d").getValues(ctx)
        assertTrue(dSortable.advanceExact(0))
        assertEquals(2L, dSortable.getValueCount())
        assertEquals(-1.5, dSortable.nextValue())
        assertEquals(4.5, dSortable.nextValue())

        val fVals = MultiDoubleValuesSource.fromFloatField("single_f").getValues(ctx)
        assertTrue(fVals.advanceExact(0))
        assertEquals(1L, fVals.getValueCount())
        assertEquals(2.25, fVals.nextValue())

        val fSortable = MultiDoubleValuesSource.fromSortableFloatField("sortable_f").getValues(ctx)
        assertTrue(fSortable.advanceExact(0))
        assertEquals(1L, fSortable.getValueCount())
        assertEquals(1.25, fSortable.nextValue())

        val mlFromD = MultiDoubleValuesSource.fromSortableDoubleField("sortable_d").toMultiLongValuesSource().getValues(ctx)
        assertTrue(mlFromD.advanceExact(0))
        assertContentEquals(
            longArrayOf(doubleToSortableLong(-1.5), doubleToSortableLong(4.5)),
            longArrayOf(mlFromD.nextValue(), mlFromD.nextValue()),
        )
    }

    @Test
    fun longAndDoubleRangeFacetCountsSupportMultiValuedFacetsCollectorAndFastMatch() {
        val index = InMemoryIndex().apply {
            // d0: multi-valued price both inside [0, 20] -> counted once in low; negative + positive double ratings
            addDocument(
                Document.of(
                    StringField("cat", "keep", true),
                    SortedNumericDocValuesField("price", 5L),
                    SortedNumericDocValuesField("price", 15L),
                    SortedNumericDocValuesField("price", 35L),
                    SortedNumericDocValuesField("rating_bits", -2.5.toBits()),
                    SortedNumericDocValuesField("rating_bits", -1.5.toBits()),
                    SortedNumericDocValuesField("rating_bits", 4.5.toBits()),
                    FloatDocValuesField("weight", 1.5f),
                ),
            )
            // d1: cat=keep, fast=yes
            addDocument(
                Document.of(
                    StringField("cat", "keep", true),
                    StringField("fast", "yes", false),
                    SortedNumericDocValuesField("price", 18L),
                    SortedNumericDocValuesField("rating_bits", 4.0.toBits()),
                    FloatDocValuesField("weight", 2.5f),
                ),
            )
            // d2: cat=keep, fast=yes, missing price/rating
            addDocument(
                Document.of(
                    StringField("cat", "keep", true),
                    StringField("fast", "yes", false),
                    FloatDocValuesField("weight", 9.0f),
                ),
            )
            // d3: cat=skip, fast=yes
            addDocument(
                Document.of(
                    StringField("cat", "skip", true),
                    StringField("fast", "yes", false),
                    SortedNumericDocValuesField("price", 12L),
                    SortedNumericDocValuesField("rating_bits", 3.5.toBits()),
                    FloatDocValuesField("weight", 3.5f),
                ),
            )
        }

        val searcher = IndexSearcher(index.asReader())
        val fc = searcher.search(TermQuery("cat", "keep"), FacetsCollectorManager())
        val priceRanges = listOf(
            LongRange("0..20", 0L, true, 20L, true),
            LongRange("30..40", 30L, true, 40L, true),
        )
        val multiPrice = LongRangeFacetCounts("price", fc, priceRanges)
        val priceRes = multiPrice.allChildren("price")
        assertEquals(2, priceRes.value)
        assertEquals(listOf(LabelAndValue("0..20", 2), LabelAndValue("30..40", 1)), priceRes.labelValues)

        val fastPrice = LongRangeFacetCounts(
            field = "price",
            valueSource = MultiLongValuesSource.fromLongField("price"),
            hits = fc,
            fastMatchQuery = TermQuery("fast", "yes"),
            ranges = priceRanges,
        )
        val fastPriceRes = fastPrice.allChildren("price")
        assertEquals(1, fastPriceRes.value)
        assertEquals(listOf(LabelAndValue("0..20", 1), LabelAndValue("30..40", 0)), fastPriceRes.labelValues)

        val ratingRanges = listOf(
            DoubleRange("neg", -10.0, true, 0.0, false),
            DoubleRange("pos", 0.0, true, 10.0, true),
        )
        val multiRating = DoubleRangeFacetCounts("rating_bits", fc, ratingRanges)
        val ratingRes = multiRating.allChildren("rating_bits")
        assertEquals(2, ratingRes.value)
        assertEquals(listOf(LabelAndValue("neg", 1), LabelAndValue("pos", 2)), ratingRes.labelValues)

        val fastRating = DoubleRangeFacetCounts(
            field = "rating_bits",
            valueSource = MultiDoubleValuesSource.fromDoubleField("rating_bits"),
            hits = fc,
            fastMatchQuery = TermQuery("fast", "yes"),
            ranges = ratingRanges,
        )
        val fastRatingRes = fastRating.allChildren("rating_bits")
        assertEquals(1, fastRatingRes.value)
        assertEquals(listOf(LabelAndValue("neg", 0), LabelAndValue("pos", 1)), fastRatingRes.labelValues)

        val floatCounts = DoubleRangeFacetCounts(
            field = "weight",
            valueSource = MultiDoubleValuesSource.fromFloatField("weight"),
            hits = fc,
            fastMatchQuery = null,
            DoubleRange("small", 0.0, true, 3.0, true),
            DoubleRange("big", 3.0, false, 10.0, true),
        )
        assertEquals(
            FacetResult("weight", 3, 2, listOf(LabelAndValue("small", 2), LabelAndValue("big", 1))),
            floatCounts.allChildren("weight"),
        )
    }
}
