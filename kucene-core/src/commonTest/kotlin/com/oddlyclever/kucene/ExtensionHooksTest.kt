package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class ExtensionHooksTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "a"), LatLonPointField("p", 10.0, 20.0), NumericDocValuesField("n", 5))))
        addDocument(Document(listOf(TextField("body", "a"), LatLonPointField("p", -10.0, 20.0), NumericDocValuesField("n", -7))))
        addDocument(Document(listOf(TextField("body", "a"))))
    }

    @Test
    fun pointPredicateQueryFiltersPackedPoints() {
        val north = PointPredicateQuery("p", "northern") { packed -> (packed[0].toInt() and 0x80) != 0 }
        assertEquals(setOf(0), index.search(north, 10).scoreDocs.map { it.docId }.toSet())
    }

    @Test
    fun docValuesKeySortsByComputedKey() {
        val abs = SortField.DocValuesKey("n", "abs") { v -> kotlin.math.abs(v.first().toDouble()) }
        assertEquals(listOf(0, 1, 2), index.search(TermQuery("body", "a"), 10, Sort.of(abs)).scoreDocs.map { it.docId })
        assertEquals(listOf(2, 1, 0), index.search(TermQuery("body", "a"), 10, Sort.of(SortField.DocValuesKey("n", "abs", reverse = true, key = abs.key))).scoreDocs.map { it.docId })
    }
}

class PackedPointAndSortedNumericFieldTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(TextField("body", "a"), PackedPointField("pt", byteArrayOf(1, 2, 3, 4), 2), SortedNumericDocValuesField("m", 9), SortedNumericDocValuesField("m", -3))))
        addDocument(Document(listOf(TextField("body", "a"), PackedPointField("pt", byteArrayOf(5, 6, 7, 8), 2), SortedNumericDocValuesField("m", 4))))
        addDocument(Document(listOf(TextField("body", "a"))))
    }

    @Test
    fun packedPointsAndMultiValuedDocValuesReachQueriesAndSorts() {
        assertEquals(setOf(1), index.search(PointPredicateQuery("pt", "first byte 5") { it[0] == 5.toByte() }, 10).scoreDocs.map { it.docId }.toSet())
        val byMax = Sort.of(SortField.SortedNumeric("m", selector = SortedNumericSelector.Max, missingValue = 100.0))
        assertEquals(listOf(1, 0, 2), index.search(TermQuery("body", "a"), 10, byMax).scoreDocs.map { it.docId })
        assertEquals(setOf(0), index.search(DocValuesRangeQuery("m", -5, -1), 10).scoreDocs.map { it.docId }.toSet())
    }
}
