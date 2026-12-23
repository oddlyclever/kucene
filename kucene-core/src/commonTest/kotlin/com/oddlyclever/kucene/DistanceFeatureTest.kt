package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class DistanceFeatureTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(NumericDocValuesField("t", 100), LatLonDocValuesField("p", 45.0, -75.0), LongPointField("n", 3), DoublePointField("d", 1.5))))
        addDocument(Document(listOf(NumericDocValuesField("t", 600), LatLonDocValuesField("p", 46.0, -75.0), LongPointField("n", 7), DoublePointField("d", 2.5))))
        addDocument(Document(listOf(LongPointField("n", 9))))
    }

    private fun scores(q: Query) = index.search(q, 10).scoreDocs.associate { it.docId to it.score.toDouble() }

    @Test
    fun distanceFeaturesScoreByCloseness() {
        val s = scores(LongDistanceFeatureQuery("t", 100, 500))
        assertEquals(1.0, s.getValue(0))
        assertEquals((500 / 1000.0).toFloat().toDouble(), s.getValue(1))
        assertEquals(2.0, scores(BoostQuery(LongDistanceFeatureQuery("t", 100, 500), 2f)).getValue(0))
        val geo = scores(LatLonPointDistanceFeatureQuery("p", 45.0, -75.0, 10_000.0))
        assertTrue(geo.getValue(0) > geo.getValue(1))
        assertFailsWith<IllegalArgumentException> { LongDistanceFeatureQuery("t", 0, 0) }
        assertEquals(100L, LongDistanceFeatureQuery("t", 120, 5).select(longArrayOf(100, 150)))
    }

    @Test
    fun setsAndDocValuesGeo() {
        assertEquals(setOf(0, 2), scores(PointInSetQuery.longs("n", 3, 9, 11)).keys)
        assertEquals(setOf(1), scores(PointInSetQuery.doubles("d", 2.5)).keys)
        assertEquals(setOf(0), scores(LatLonDocValuesQuery("p", GeoShape.Distance(45.0, -75.0, 1000.0))).keys)
        assertEquals(setOf(0, 1), scores(LatLonDocValuesQuery("p", GeoShape.Box(44.0, 47.0, -76.0, -74.0))).keys)
        assertEquals(setOf(1, 2), scores(IndexOrDocValuesQuery(LongRangeQuery("n", 5, 10), MatchAllDocsQuery)).keys)
    }
}
