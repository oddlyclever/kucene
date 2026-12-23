package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals

/** Query accessors return what Lucene 10.6's do; `getClauses` is compared as a multiset, since Lucene's order is unspecified. */
class LuceneQueryAccessorsParityTest {
    @Test
    fun booleanQueryClausesByOccur() {
        val l = org.apache.lucene.search.BooleanQuery.Builder()
            .add(org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("f", "a")), org.apache.lucene.search.BooleanClause.Occur.MUST)
            .add(org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("f", "b")), org.apache.lucene.search.BooleanClause.Occur.SHOULD)
            .add(org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("f", "c")), org.apache.lucene.search.BooleanClause.Occur.MUST)
            .build()
        val k = BooleanQuery(listOf(
            BooleanClause(TermQuery("f", "a"), Occur.Must), BooleanClause(TermQuery("f", "b"), Occur.Should), BooleanClause(TermQuery("f", "c"), Occur.Must),
        ))
        val pairs = listOf(
            org.apache.lucene.search.BooleanClause.Occur.MUST to Occur.Must, org.apache.lucene.search.BooleanClause.Occur.SHOULD to Occur.Should,
            org.apache.lucene.search.BooleanClause.Occur.FILTER to Occur.Filter, org.apache.lucene.search.BooleanClause.Occur.MUST_NOT to Occur.MustNot,
        )
        for ((lo, ko) in pairs) {
            assertEquals(
                l.getClauses(lo).map { (it as org.apache.lucene.search.TermQuery).term.text() }.sorted(),
                k.getClauses(ko).map { (it as TermQuery).term }.sorted(),
                "$ko",
            )
        }
    }
}
