package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

class MoreLikeThisTest {
    @Test
    fun picksDistinctiveRepeatedTerms() {
        val index = InMemoryIndex()
        val texts = List(20) { i -> if (i < 6) "kotlin search engine kotlin index" else "cooking recipe pasta sauce" }
        for (t in texts) index.addDocument(Document(listOf(TextField("contents", t))))
        val mlt = MoreLikeThis(IndexSearcher(index.asReader())).apply { minDocFreq = 2 }
        val q = mlt.like("contents", "kotlin kotlin search search pasta") as BooleanQuery
        // pasta occurs once in the source (below minTermFreq); clauses run from the lowest-scoring term up.
        assertEquals(listOf("search", "kotlin"), q.clauses.map { (it.query as TermQuery).term })
        val hits = IndexSearcher(index.asReader()).search(q, 10).scoreDocs.map { it.docId }
        assertEquals((0 until 6).toSet(), hits.toSet())
        // Java HashMap order: buckets by String.hashCode ("b" is 98, "a" 97, "c" 99 in a 16-slot table).
        assertEquals(listOf("a", "b", "c"), MoreLikeThis.javaHashMapOrder(listOf("c", "b", "a")))
    }
}
