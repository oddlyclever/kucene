package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class JoinUtilCrossIndexTest {

    @Test
    fun crossIndexTermAndNumericJoinsMatchAllScoreModes() {
        val fromIndex = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", "kotlin"), SortedDocValuesField("fk", "g1"), SortedSetDocValuesField("mfk", "g1"), SortedSetDocValuesField("mfk", "g2"), NumericDocValuesField("nf", 10L), SortedNumericDocValuesField("mnf", 10L), SortedNumericDocValuesField("mnf", 20L), FloatDocValuesField("ff", 1.5f), DoubleDocValuesField("df", 2.5)))
            addDocument(Document.of(TextField("body", "kotlin kotlin"), SortedDocValuesField("fk", "g1"), SortedSetDocValuesField("mfk", "g2"), NumericDocValuesField("nf", 10L), SortedNumericDocValuesField("mnf", 20L), FloatDocValuesField("ff", 1.5f), DoubleDocValuesField("df", 2.5)))
            addDocument(Document.of(TextField("body", "kotlin"), SortedDocValuesField("fk", "g2"), SortedSetDocValuesField("mfk", "g3"), NumericDocValuesField("nf", 30L), SortedNumericDocValuesField("mnf", 30L), FloatDocValuesField("ff", 3.5f), DoubleDocValuesField("df", 4.5)))
        }
        val toIndex = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "t0"), StringField("pk", "g1"), LongPoint.field("npk", 10L), IntPoint.field("ipk", 10), FloatPoint.field("fpk", 1.5f), DoublePoint.field("dpk", 2.5)))
            addDocument(Document.of(StringField("id", "t1"), StringField("pk", "g2"), LongPoint.field("npk", 20L), IntPoint.field("ipk", 20), FloatPoint.field("fpk", 2.5f), DoublePoint.field("dpk", 2.5)))
            addDocument(Document.of(StringField("id", "t2"), StringField("pk", "g1"), StringField("pk", "g2"), LongPoint.field("npk", 10L), LongPoint.field("npk", 30L)))
            addDocument(Document.of(StringField("id", "t3"), StringField("pk", "unmatched"), LongPoint.field("npk", 99L)))
        }

        val fromSearcher = IndexSearcher(fromIndex.asReader())
        val toSearcher = IndexSearcher(toIndex.asReader())
        val fromQuery = TermQuery("body", "kotlin")

        // Empty query returns MatchNoDocsQuery
        assertSameMatchNoDocs(
            JoinUtil.createJoinQuery("fk", false, "pk", TermQuery("body", "absent"), fromSearcher, JoinScoreMode.Total),
        )

        // Term cross-index join across all score modes
        for (mode in JoinScoreMode.entries) {
            val q = JoinUtil.createJoinQuery("fk", false, "pk", fromQuery, fromSearcher, mode)
            if (mode == JoinScoreMode.None) {
                assertTrue(q is TermInSetQuery)
            } else {
                assertTrue(q is TermsIncludingScoreQuery)
            }
            val hits = toSearcher.search(q, 10)
            assertEquals(setOf(0, 1, 2), hits.scoreDocs.map { it.docId }.toSet())
            if (mode == JoinScoreMode.None) {
                assertTrue(hits.scoreDocs.all { it.score.toDouble() == 1.0 })
            }
        }

        // Multi-valued term cross-index join
        val multiQ = JoinUtil.createJoinQuery("mfk", true, "pk", fromQuery, fromSearcher, JoinScoreMode.Max)
        assertTrue(multiQ is TermsIncludingScoreQuery)
        val multiHits = toSearcher.search(multiQ, 10)
        assertEquals(setOf(0, 1, 2), multiHits.scoreDocs.map { it.docId }.toSet())

        // Numeric cross-index joins (Long, Int, Float, Double)
        val longQ = JoinUtil.createJoinQuery("nf", false, "npk", JoinNumericType.Long, fromQuery, fromSearcher, JoinScoreMode.Total)
        assertTrue(longQ is PointInSetIncludingScoreQuery)
        assertEquals(setOf(0, 2), toSearcher.search(longQ, 10).scoreDocs.map { it.docId }.toSet())

        val intQ = JoinUtil.createJoinQuery("nf", false, "ipk", JoinNumericType.Int, fromQuery, fromSearcher, JoinScoreMode.Avg)
        assertEquals(listOf(0), toSearcher.search(intQ, 10).scoreDocs.map { it.docId })

        val floatQ = JoinUtil.createJoinQuery("ff", false, "fpk", JoinNumericType.Float, fromQuery, fromSearcher, JoinScoreMode.Min)
        assertEquals(listOf(0), toSearcher.search(floatQ, 10).scoreDocs.map { it.docId })

        val doubleQ = JoinUtil.createJoinQuery("df", false, "dpk", JoinNumericType.Double, fromQuery, fromSearcher, JoinScoreMode.None)
        assertEquals(setOf(0, 1), toSearcher.search(doubleQ, 10).scoreDocs.map { it.docId }.toSet())

        val multiLongQ = JoinUtil.createJoinQuery("mnf", true, "npk", JoinNumericType.Long, fromQuery, fromSearcher, JoinScoreMode.Total)
        assertEquals(setOf(0, 1, 2), toSearcher.search(multiLongQ, 10).scoreDocs.map { it.docId }.toSet())
    }

    private fun assertSameMatchNoDocs(q: Query) {
        assertEquals(MatchNoDocsQuery, q)
    }

    @Test
    fun blockJoinQueriesAcceptQueryBitSetProducer() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("item", "bolt")))
            addDocument(Document.of(TextField("item", "nut")))
            addDocument(Document.of(StringField("type", "parent"), TextField("title", "kit")))
        }
        val searcher = IndexSearcher(index.asReader())
        val parents = QueryBitSetProducer(TermQuery("type", "parent"))

        val q1 = ParentChildrenBlockJoinQuery(parents, TermQuery("item", "nut"), parentDocId = 2)
        val h1 = searcher.search(q1, 10)
        assertEquals(listOf(1), h1.scoreDocs.map { it.docId })

        val q2 = ParentsChildrenBlockJoinQuery(parents, TermQuery("title", "kit"), TermQuery("item", "bolt"))
        val h2 = searcher.search(q2, 10)
        assertEquals(listOf(0), h2.scoreDocs.map { it.docId })
    }
}
