package com.oddlyclever.kucene.queryparser

import com.oddlyclever.kucene.QueryTerm
import com.oddlyclever.kucene.queryparser.surround.query.BasicQueryFactory
import org.apache.lucene.index.Term
import org.apache.lucene.queryparser.surround.query.BasicQueryFactory as LuceneBasicQueryFactory
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneQueryParserMethodGapsParityTest {

    @Test
    fun basicQueryFactoryTermOverloadsMatchLucene106() {
        val kFactory = BasicQueryFactory(10)
        val lFactory = LuceneBasicQueryFactory(10)
        val kTerm = QueryTerm("body", "lucene")
        val lTerm = Term("body", "lucene")

        val kTq = kFactory.newTermQuery(kTerm)
        val lTq = lFactory.newTermQuery(lTerm)
        assertEquals(lTq.term.field(), kTq.field)
        assertEquals(lTq.term.text(), kTq.term)

        val kSq = kFactory.newSpanTermQuery(kTerm)
        val lSq = lFactory.newSpanTermQuery(lTerm)
        assertEquals(lSq.term.field(), kSq.field)
        assertEquals(lSq.term.text(), kSq.term)
        assertEquals(lFactory.nrQueriesMade, kFactory.getNrQueriesMade())
    }
}
