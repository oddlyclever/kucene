package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NumericPointsFieldsAndManagersTest {

    @Test
    fun longAndDoublePointEncodingNextUpDownAndMultiRangeQueries() {
        val sampleLongs = longArrayOf(Long.MIN_VALUE, -1_000_000_000_000L, -1L, 0L, 1L, 42L, Long.MAX_VALUE)
        for (i in 1 until sampleLongs.size) {
            val prev = LongPoint.encode(sampleLongs[i - 1])
            val curr = LongPoint.encode(sampleLongs[i])
            assertTrue(BinaryPoint.compareUnsignedSlice(prev, 0, curr, 0, LongPoint.BYTES) < 0)
            assertEquals(sampleLongs[i], LongPoint.decodeDimension(curr))
        }
        val packedL = LongPoint.pack(10L, -20L, 300L)
        val unpackedL = LongArray(3)
        LongPoint.unpack(packedL, 0, unpackedL)
        assertContentEquals(longArrayOf(10L, -20L, 300L), unpackedL)

        val sampleDoubles = doubleArrayOf(
            Double.NEGATIVE_INFINITY,
            -Double.MAX_VALUE,
            -12.5,
            -Double.MIN_VALUE,
            -0.0,
            +0.0,
            Double.MIN_VALUE,
            12.5,
            Double.MAX_VALUE,
            Double.POSITIVE_INFINITY,
        )
        for (i in 1 until sampleDoubles.size) {
            val prev = DoublePoint.encode(sampleDoubles[i - 1])
            val curr = DoublePoint.encode(sampleDoubles[i])
            assertTrue(BinaryPoint.compareUnsignedSlice(prev, 0, curr, 0, DoublePoint.BYTES) < 0)
            assertEquals(sampleDoubles[i].toRawBits(), DoublePoint.decodeDimension(curr).toRawBits())
        }
        assertEquals((+0.0).toRawBits(), DoublePoint.nextUp(-0.0).toRawBits())
        assertEquals((-0.0).toRawBits(), DoublePoint.nextDown(+0.0).toRawBits())
        assertTrue(DoublePoint.nextUp(Double.NaN).isNaN())
        assertTrue(DoublePoint.nextDown(Double.NaN).isNaN())
        assertEquals(Double.POSITIVE_INFINITY, DoublePoint.nextUp(Double.POSITIVE_INFINITY))
        assertEquals(Double.NEGATIVE_INFINITY, DoublePoint.nextDown(Double.NEGATIVE_INFINITY))
        val packedD = DoublePoint.pack(-1.25, 3.5)
        val unpackedD = DoubleArray(2)
        DoublePoint.unpack(packedD, 0, unpackedD)
        assertContentEquals(doubleArrayOf(-1.25, 3.5), unpackedD)

        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document.of(
                StringField("id", "d0"),
                LongPoint.field("l1", -100L),
                LongPoint.field("l2", 0L, 10L),
                DoublePoint.field("d1", -0.0),
                DoublePoint.field("d2", 1.0, 2.0),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d1"),
                LongPoint.field("l1", 500L),
                LongPoint.field("l2", 20L, 30L),
                DoublePoint.field("d1", +0.0),
                DoublePoint.field("d2", 5.0, 6.0),
            ),
        )
        index.addDocument(
            Document.of(
                StringField("id", "d2"),
                LongPoint.field("l1", 10_000L),
                LongPoint.field("l2", 50L, 60L),
                DoublePoint.field("d1", 9.5),
                DoublePoint.field("d2", 9.0, 10.0),
            ),
        )

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            fun ids(q: Query): List<String> =
                searcher.search(q, 10, Sort.INDEXORDER).scoreDocs.map { searcher.storedDocument(it.docId).get("id")!! }

            assertEquals(listOf("d1"), ids(LongPoint.newExactQuery("l1", 500L)))
            assertEquals(listOf("d0", "d1"), ids(LongPoint.newRangeQuery("l1", -100L, 500L)))
            assertEquals(listOf("d0", "d2"), ids(LongPoint.newSetQuery("l1", -100L, 10_000L)))
            assertEquals(listOf("d1"), ids(LongPoint.newRangeQuery("l2", longArrayOf(15L, 25L), longArrayOf(25L, 35L))))

            assertEquals(listOf("d0"), ids(DoublePoint.newExactQuery("d1", -0.0)))
            assertEquals(listOf("d1"), ids(DoublePoint.newExactQuery("d1", +0.0)))
            assertEquals(listOf("d0", "d1"), ids(DoublePoint.newRangeQuery("d1", -0.0, +0.0)))
            assertEquals(listOf("d1", "d2"), ids(DoublePoint.newSetQuery("d1", +0.0, 9.5)))
            assertEquals(
                listOf("d1"),
                ids(DoublePoint.newRangeQuery("d2", doubleArrayOf(4.0, 5.0), doubleArrayOf(6.0, 7.0))),
            )

            assertEquals(MatchNoDocsQuery, LongPointMultiRangeBuilder("l1", 1).build())
            assertEquals(MatchNoDocsQuery, DoublePointMultiRangeBuilder("d1", 1).build())
            assertFailsWith<IllegalArgumentException> { LongPointMultiRangeBuilder("l1", 1).add(10L, 5L) }
            assertFailsWith<IllegalArgumentException> { DoublePointMultiRangeBuilder("d1", 1).add(5.0, -5.0) }

            val longMulti = LongPointMultiRangeBuilder("l2", 2).apply {
                add(longArrayOf(-1L, 5L), longArrayOf(1L, 12L))
                add(longArrayOf(45L, 55L), longArrayOf(55L, 65L))
            }.build()
            assertEquals(listOf("d0", "d2"), ids(longMulti))

            val doubleMulti = DoublePointMultiRangeBuilder("d2", 2).apply {
                add(doubleArrayOf(0.5, 1.5), doubleArrayOf(1.5, 2.5))
                add(doubleArrayOf(8.5, 9.5), doubleArrayOf(9.5, 10.5))
            }.build()
            assertEquals(listOf("d0", "d2"), ids(doubleMulti))
        }
    }

    @Test
    fun unifiedNumericFieldsQueriesSortsAndDistanceFeature() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(
            Document(
                buildList {
                    add(StringField("id", "d0"))
                    add(TextField("body", "item"))
                    addAll(LongField.fields("lf", 300L, stored = true))
                    addAll(IntField.fields("inf", 30, stored = true))
                    addAll(DoubleField.fields("df", 30.5, stored = true))
                    addAll(FloatField.fields("ff", 3.5f, stored = true))
                },
            ),
        )
        index.addDocument(
            Document(
                buildList {
                    add(StringField("id", "d1"))
                    add(TextField("body", "item"))
                    addAll(LongField.fields("lf", 100L, stored = false))
                    addAll(IntField.fields("inf", 10, stored = false))
                    addAll(DoubleField.fields("df", -2.5, stored = false))
                    addAll(FloatField.fields("ff", -0.5f, stored = false))
                },
            ),
        )
        index.addDocument(
            Document(
                buildList {
                    add(StringField("id", "d2"))
                    add(TextField("body", "item"))
                    addAll(LongField.fields("lf", 200L, stored = true))
                    addAll(IntField.fields("inf", 20, stored = true))
                    addAll(DoubleField.fields("df", 10.25, stored = true))
                    addAll(FloatField.fields("ff", 1.25f, stored = true))
                },
            ),
        )
        index.addDocument(Document.of(StringField("id", "d3"), TextField("body", "item")))

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            fun ids(q: Query, sort: Sort = Sort.INDEXORDER): List<String> =
                searcher.search(q, 10, sort).scoreDocs.map { searcher.storedDocument(it.docId).get("id")!! }

            assertEquals(listOf("d0"), ids(LongField.newExactQuery("lf", 300L)))
            assertEquals(listOf("d1", "d2"), ids(LongField.newRangeQuery("lf", 50L, 250L)))
            assertEquals(listOf("d0", "d1"), ids(LongField.newSetQuery("lf", 100L, 300L)))

            assertEquals(listOf("d2"), ids(IntField.newExactQuery("inf", 20)))
            assertEquals(listOf("d0", "d2"), ids(IntField.newRangeQuery("inf", 20, 35)))
            assertEquals(listOf("d1", "d2"), ids(IntField.newSetQuery("inf", 10, 20)))

            assertEquals(listOf("d2"), ids(DoubleField.newExactQuery("df", 10.25)))
            assertEquals(listOf("d1", "d2"), ids(DoubleField.newRangeQuery("df", -5.0, 20.0)))
            assertEquals(listOf("d0", "d1"), ids(DoubleField.newSetQuery("df", -2.5, 30.5)))

            assertEquals(listOf("d1"), ids(FloatField.newExactQuery("ff", -0.5f)))
            assertEquals(listOf("d0", "d2"), ids(FloatField.newRangeQuery("ff", 1.0f, 4.0f)))
            assertEquals(listOf("d1", "d2"), ids(FloatField.newSetQuery("ff", -0.5f, 1.25f)))

            assertEquals(
                listOf("d1", "d2", "d0", "d3"),
                ids(MatchAllDocsQuery, Sort.of(LongField.newSortField("lf", missingValue = 999L))),
            )
            assertEquals(
                listOf("d0", "d2", "d1", "d3"),
                ids(MatchAllDocsQuery, Sort.of(IntField.newSortField("inf", reverse = true, missingValue = -1))),
            )
            assertEquals(
                listOf("d1", "d2", "d0", "d3"),
                ids(MatchAllDocsQuery, Sort.of(DoubleField.newSortField("df", missingValue = 1000.0))),
            )
            assertEquals(
                listOf("d0", "d2", "d1", "d3"),
                ids(MatchAllDocsQuery, Sort.of(FloatField.newSortField("ff", reverse = true, missingValue = -10.0f))),
            )

            // StoredField emitted only when stored = true
            assertEquals("300", reader.storedFields().document(0).get("lf"))
            assertEquals(null, reader.storedFields().document(1).get("lf"))

            // LongField.newDistanceFeatureQuery ranks closest to origin=200 first
            val distHits = searcher.search(LongField.newDistanceFeatureQuery("lf", weight = 2.0f, origin = 200L, pivotDistance = 50L), 3)
            assertEquals("d2", searcher.storedDocument(distHits.scoreDocs[0].docId).get("id"))
        }
    }

    @Test
    fun docValuesStatsDiversifiedAndProfilerManagersWorkWithSearchAndReduce() {
        val index = InMemoryIndex(StandardAnalyzer)
        index.addDocument(Document.of(StringField("id", "d0"), TextField("body", "kotlin"), NumericDocValuesField("group", 1L), NumericDocValuesField("price", 10L)))
        index.addDocument(Document.of(StringField("id", "d1"), TextField("body", "kotlin search"), NumericDocValuesField("group", 1L), NumericDocValuesField("price", 20L)))
        index.addDocument(Document.of(StringField("id", "d2"), TextField("body", "kotlin search"), NumericDocValuesField("group", 1L), NumericDocValuesField("price", 30L)))
        index.addDocument(Document.of(StringField("id", "d3"), TextField("body", "kotlin engine"), NumericDocValuesField("group", 2L), NumericDocValuesField("price", 40L)))
        index.addDocument(Document.of(StringField("id", "d4"), TextField("body", "kotlin")))

        index.asReader().use { reader ->
            val searcher = IndexSearcher(reader)

            // DocValuesStatsCollector as Collector + DocValuesStatsCollectorManager
            val statsCollector = DocValuesStatsCollector(DocValuesStats.LongDocValuesStats("price"))
            searcher.search(TermQuery("body", "kotlin"), statsCollector)
            assertEquals(4, statsCollector.stats.count)
            assertEquals(1, statsCollector.stats.missing)

            val statsMgr = DocValuesStatsCollectorManager { DocValuesStats.LongDocValuesStats("price") }
            val managedStats = searcher.search(TermQuery("body", "kotlin"), statsMgr)
            assertEquals(4, managedStats.count)
            assertEquals(100L, managedStats.sum())
            assertEquals(25.0, managedStats.mean, 1e-9)

            // Multi-collector reduce across separate slices
            val sliceA = statsMgr.newCollector()
            val sliceB = statsMgr.newCollector()
            searcher.search(TermQuery("body", "search"), sliceA)
            searcher.search(TermQuery("body", "engine"), sliceB)
            val reducedStats = statsMgr.reduce(listOf(sliceA, sliceB))
            assertEquals(3, reducedStats.count)
            assertEquals(90L, reducedStats.sum())
            assertTrue(abs(reducedStats.mean - 30.0) < 1e-9)

            // DiversifiedTopDocsCollector as SimpleCollector + DiversifiedTopDocsCollectorManager
            val divMgr = DiversifiedTopDocsCollectorManager.byNumericField(numHits = 3, maxHitsPerKey = 2, field = "group")
            val singlePass = searcher.search(TermQuery("body", "kotlin"), divMgr)
            assertEquals(5, singlePass.totalHits)
            assertEquals(3, singlePass.scoreDocs.size)
            assertTrue(singlePass.scoreDocs.count { it.key == 1L } <= 2)

            // Verify multi-slice reduce enforces global maxHitsPerKey=1 across slices
            val strictMgr = DiversifiedTopDocsCollectorManager.byNumericField(numHits = 2, maxHitsPerKey = 1, field = "group")
            val divA = strictMgr.newCollector()
            val divB = strictMgr.newCollector()
            searcher.search(TermQuery("body", "search"), divA) // two docs in group 1
            searcher.search(TermQuery("body", "kotlin"), divB) // includes group 2 & group 0 (missing)
            val mergedDiv = strictMgr.reduce(listOf(divA, divB))
            assertEquals(2, mergedDiv.scoreDocs.size)
            assertEquals(2, mergedDiv.scoreDocs.map { it.key }.distinct().size)

            // ProfilerCollector + ProfilerCollectorManager + QueryProfilerIndexSearcher overloads
            val profilerMgr = ProfilerCollectorManager.of("top_hits") { TopScoreDocCollector(3) }
            val profileRes = searcher.search(TermQuery("body", "kotlin"), profilerMgr)
            assertEquals("TopScoreDocCollector", profileRes.name)
            assertEquals("top_hits", profileRes.reason)
            assertTrue(profileRes.time >= 0L)

            val sliceP1 = profilerMgr.newCollector()
            val sliceP2 = profilerMgr.newCollector()
            searcher.search(TermQuery("body", "search"), sliceP1)
            searcher.search(TermQuery("body", "engine"), sliceP2)
            val reducedProfile = profilerMgr.reduce(listOf(sliceP1, sliceP2))
            assertEquals(sliceP1.time + sliceP2.time, reducedProfile.time)

            val qpSearcher = QueryProfilerIndexSearcher(reader)
            val countManager = TotalHitCountCollectorManager()
            val count = qpSearcher.search(TermQuery("body", "kotlin"), countManager)
            assertEquals(5, count)
            assertEquals(1, qpSearcher.getProfileResult().size)
            assertEquals(1, qpSearcher.getCollectorProfileResults().size)
        }
    }
}
