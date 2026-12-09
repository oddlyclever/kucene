package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class SortSelectorTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "a"), NumericDocValuesField("n", 30), SortedDocValuesField("s", "cat"), LatLonPointField("p", 45.0, -75.0))))
        addDocument(Document(listOf(TextField("body", "a"), NumericDocValuesField("n", -5), SortedDocValuesField("s", "ant"), LatLonPointField("p", 45.5, -75.0))))
        addDocument(Document(listOf(TextField("body", "a"))))
    }

    private fun order(vararg fields: SortField) = index.search(TermQuery("body", "a"), 10, Sort.of(*fields)).scoreDocs.map { it.docId }

    @Test
    fun selectorsSortSingleValuedFieldsToo() {
        assertEquals(listOf(1, 2, 0), order(SortField.SortedNumeric("n")))
        assertEquals(listOf(0, 2, 1), order(SortField.SortedNumeric("n", reverse = true, selector = SortedNumericSelector.Max)))
        assertEquals(listOf(1, 0, 2), order(SortField.SortedNumeric("n", missingValue = 100.0)))
        assertEquals(listOf(2, 1, 0), order(SortField.SortedSet("s", selector = SortedSetSelector.MiddleMax)))
        assertEquals(listOf(1, 0, 2), order(SortField.SortedSet("s", missingLast = true)))
    }

    @Test
    fun nearestPointsByDistance() {
        val hits = IndexSearcher(index.asReader()).nearestLatLon("p", 45.4, -75.0, 5)
        assertEquals(listOf(1, 0), hits.map { it.docId })
        assertEquals(SloppyMath.haversinMeters(45.4, -75.0, GeoEncoding.decodeLatitude(GeoEncoding.encodeLatitude(45.5)), GeoEncoding.decodeLongitude(GeoEncoding.encodeLongitude(-75.0))), hits[0].distanceMeters)
    }
}
