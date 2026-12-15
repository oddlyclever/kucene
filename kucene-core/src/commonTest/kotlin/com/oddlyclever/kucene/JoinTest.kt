package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class JoinTest {
    @Test
    fun termJoinCombinesFromScoresPerValue() {
        val index = InMemoryIndex()
        // Docs 0-1 are products, 2-5 are offers pointing at a product.
        index.addDocument(Document(listOf(StringField("id", "p1"))))
        index.addDocument(Document(listOf(StringField("id", "p2"))))
        index.addDocument(Document(listOf(TextField("body", "sale"), SortedDocValuesField("product", "p1"))))
        index.addDocument(Document(listOf(TextField("body", "sale sale"), SortedDocValuesField("product", "p1"))))
        index.addDocument(Document(listOf(TextField("body", "sale other words here"), SortedDocValuesField("product", "p2"))))
        index.addDocument(Document(listOf(TextField("body", "none"), SortedDocValuesField("product", "p2"))))
        val searcher = IndexSearcher(index.asReader())
        val from = searcher.search(TermQuery("body", "sale"), 10).scoreDocs.associate { it.docId to it.score.toFloat() }

        fun join(mode: JoinScoreMode) = index.search(JoinQuery("product", false, "id", TermQuery("body", "sale"), mode), 10)
            .scoreDocs.associate { it.docId to it.score.toFloat() }

        assertEquals(mapOf(0 to 1f, 1 to 1f), join(JoinScoreMode.None))
        assertEquals(mapOf(0 to (from.getValue(2).toDouble() + from.getValue(3)).toFloat(), 1 to from.getValue(4)), join(JoinScoreMode.Total))
        assertEquals(mapOf(0 to maxOf(from.getValue(2), from.getValue(3)), 1 to from.getValue(4)), join(JoinScoreMode.Max))
        assertEquals(mapOf(0 to minOf(from.getValue(2), from.getValue(3)), 1 to from.getValue(4)), join(JoinScoreMode.Min))
        assertEquals(((from.getValue(2).toDouble() + from.getValue(3)) / 2).toFloat(), join(JoinScoreMode.Avg).getValue(0))
    }

    @Test
    fun blockJoinsFollowChildrenThenParentLayout() {
        val index = InMemoryIndex()
        val blocks = listOf(listOf("java", "kotlin"), listOf("go"), emptyList(), listOf("kotlin", "kotlin kotlin", "rust"))
        val parents = ArrayList<Int>()
        var doc = 0
        for ((b, skills) in blocks.withIndex()) {
            for (s in skills) {
                index.addDocument(Document(listOf(TextField("skill", s))))
                doc++
            }
            index.addDocument(Document(listOf(StringField("type", "parent"), StringField("name", "r$b"))))
            parents += doc++
        }
        val parentsFilter = TermQuery("type", "parent")
        val searcher = IndexSearcher(index.asReader())
        val child = searcher.search(TermQuery("skill", "kotlin"), 10).scoreDocs.associate { it.docId to it.score.toFloat() }

        val total = index.search(ToParentBlockJoinQuery(TermQuery("skill", "kotlin"), parentsFilter, JoinScoreMode.Total), 10)
        assertEquals(setOf(parents[0], parents[3]), total.scoreDocs.map { it.docId }.toSet())
        val p3 = total.scoreDocs.first { it.docId == parents[3] }.score.toFloat()
        assertEquals((child.getValue(6).toDouble() + child.getValue(7)).toFloat(), p3)
        val none = index.search(ToParentBlockJoinQuery(TermQuery("skill", "kotlin"), parentsFilter, JoinScoreMode.None), 10)
        assertEquals(listOf(0.0, 0.0), none.scoreDocs.map { it.score.toDouble() })

        val children = index.search(ToChildBlockJoinQuery(TermQuery("name", "r3"), parentsFilter), 10)
        assertEquals(setOf(6, 7, 8), children.scoreDocs.map { it.docId }.toSet())
        assertEquals(0, index.search(ToChildBlockJoinQuery(TermQuery("name", "r2"), parentsFilter), 10).totalHits)

        assertFailsWith<IllegalStateException> { index.search(ToParentBlockJoinQuery(parentsFilter, parentsFilter, JoinScoreMode.Max), 10) }
        assertFailsWith<IllegalStateException> { index.search(ToChildBlockJoinQuery(TermQuery("skill", "go"), parentsFilter), 10) }
    }
}
