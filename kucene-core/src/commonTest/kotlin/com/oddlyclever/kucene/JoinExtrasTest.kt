package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class JoinExtrasTest {
    private val index = InMemoryIndex().apply {
        addDocument(Document(listOf(StringField("type", "child"), TextField("body", "red"), SortedNumericDocValuesField("price", 30))))
        addDocument(Document(listOf(StringField("type", "child"), TextField("body", "blue"), SortedNumericDocValuesField("price", 10))))
        addDocument(Document(listOf(StringField("type", "parent"), NumericDocValuesField("ref", 1), LongPointField("id", 2))))
        addDocument(Document(listOf(StringField("type", "child"), TextField("body", "red"), SortedNumericDocValuesField("price", 20))))
        addDocument(Document(listOf(StringField("type", "parent"), NumericDocValuesField("ref", 2), LongPointField("id", 1))))
    }
    private val searcher = IndexSearcher(index.asReader())
    private val parents = TermQuery("type", "parent")

    @Test
    fun parentChildrenAndBlockJoinSort() {
        assertEquals(setOf(0), searcher.search(ParentChildrenBlockJoinQuery(parents, TermQuery("body", "red"), 2), 10).scoreDocs.map { it.docId }.toSet())
        assertEquals(setOf(3), searcher.search(ParentChildrenBlockJoinQuery(parents, TermQuery("body", "red"), 4), 10).scoreDocs.map { it.docId }.toSet())
        val byMinChild = SortField.ToParentBlockJoin("price", BlockJoinSortType.Long, parents, TermQuery("type", "child"))
        assertEquals(listOf(2, 4), searcher.search(parents, 10, Sort.of(byMinChild)).scoreDocs.map { it.docId })
        assertEquals(listOf(4, 2), searcher.search(parents, 10, Sort.of(byMinChild.copy(reverse = true, reverseChildren = false))).scoreDocs.map { it.docId })
    }
}
