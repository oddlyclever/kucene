package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class GroupingTest {
    @Test
    fun groupsHitsByAuthorWithANullGroup() {
        val index = InMemoryIndex()
        val authors = listOf("ann", "bob", "ann", null, "cat", "bob", "ann")
        for ((i, a) in authors.withIndex()) {
            val fields = mutableListOf<Field>(StoredField("id", "$i"), TextField("body", "news " + "news ".repeat(i % 3)), NumericDocValuesField("price", (10 - i).toLong()))
            if (a != null) fields += SortedDocValuesField("author", a)
            index.addDocument(Document(fields))
        }
        val searcher = IndexSearcher(index.asReader())
        val g = GroupingSearch("author").apply {
            allGroups = true
            groupDocsLimit = 2
            groupSort = Sort(listOf(SortField.Numeric("price")))
        }
        val result = g.search(searcher, TermQuery("body", "news"), 0, 10)
        assertEquals(7, result.totalHitCount)
        assertEquals(4, result.totalGroupCount)
        assertEquals(listOf("ann", "bob", "cat", null), result.groups.map { it.groupValue })
        // Within a group, relevance: doc 2 repeats the term; docs 0 and 6 tie, and the lower doc wins.
        assertEquals(listOf(2, 0), result.groups[0].scoreDocs.map { it.docId })
        assertEquals(3, result.groups[0].totalHits)
    }
}
