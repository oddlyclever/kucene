package com.oddlyclever.kucene

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DistributedGroupingMergeTest {

    @Test
    fun searchGroupMergeAcrossShardsAndTieBreak() {
        val groupSort = Sort.of(SortField.Numeric("rank"), SortField.StringField("sub"))
        val shard0 = listOf(
            SearchGroup("tech", listOf(10L, "z")),
            SearchGroup("books", listOf(20L, "a")),
            SearchGroup<String>(null, listOf(25L, "a")),
        )
        val shard1 = listOf(
            SearchGroup("tech", listOf(5L, "c")),
            SearchGroup("music", listOf(10L, "z")),
        )
        val shard2 = listOf(
            SearchGroup("books", listOf(20L, "a")),
            SearchGroup("games", listOf(5L, "b")),
        )

        val allMerged = SearchGroup.merge(listOf(shard0, shard1, shard2), offset = 0, topN = 10, groupSort = groupSort)
        assertEquals(listOf("games", "tech", "music", "books", null), allMerged.map { it.groupValue })
        assertEquals(listOf<Any?>(5L, "c"), allMerged[1].sortValues)

        val paged = SearchGroup.merge(listOf(shard0, shard1, shard2), offset = 1, topN = 2, groupSort = groupSort)
        assertEquals(listOf("tech", "music"), paged.map { it.groupValue })
    }

    @Test
    fun twoPassDistributedGroupingAndTopGroupsMerge() {
        val idx0 = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "s0_0"), TextField("body", "lucene"), SortedDocValuesField("cat", "a"), NumericDocValuesField("rank", 10L), DoubleDocValuesField("price", 30.0)))
            addDocument(Document.of(StringField("id", "s0_1"), TextField("body", "lucene search"), SortedDocValuesField("cat", "b"), NumericDocValuesField("rank", 5L), DoubleDocValuesField("price", 10.0)))
            addDocument(Document.of(StringField("id", "s0_2"), TextField("body", "lucene"), SortedDocValuesField("cat", "a"), NumericDocValuesField("rank", 20L), DoubleDocValuesField("price", 5.0)))
        }
        val idx1 = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "s1_0"), TextField("body", "lucene search engine"), SortedDocValuesField("cat", "a"), NumericDocValuesField("rank", 8L), DoubleDocValuesField("price", 12.0)))
            addDocument(Document.of(StringField("id", "s1_1"), TextField("body", "lucene"), NumericDocValuesField("rank", 1L), DoubleDocValuesField("price", 99.0))) // null group
            addDocument(Document.of(StringField("id", "s1_2"), TextField("body", "lucene"), SortedDocValuesField("cat", "c"), NumericDocValuesField("rank", 30L), DoubleDocValuesField("price", 1.0)))
        }

        val ks0 = IndexSearcher(idx0.asReader())
        val ks1 = IndexSearcher(idx1.asReader())
        val query = TermQuery("body", "lucene")

        val groupSort = Sort.of(SortField.Numeric("rank"))
        val docSort = Sort.of(SortField.DoubleField("price"), SortField.Doc())

        val pass1 = GroupingSearch("cat").apply {
            this.groupSort = groupSort
            sortWithinGroup = docSort
        }
        val fp0 = pass1.collectTopGroups(ks0, query, groupOffset = 0, groupLimit = 4)
        val fp1 = pass1.collectTopGroups(ks1, query, groupOffset = 0, groupLimit = 4)

        val mergedGroups = SearchGroup.merge(listOf(fp0, fp1), offset = 0, topN = 3, groupSort = groupSort)
        // Winning ranks per group: null(1), "b"(5), "a"(8), "c"(30)
        assertEquals(listOf(null, "b", "a"), mergedGroups.map { it.groupValue })

        val pass2 = GroupingSearch("cat").apply {
            this.groupSort = groupSort
            sortWithinGroup = docSort
            groupDocsOffset = 0
            groupDocsLimit = 10
            allGroups = true
        }
        val tp0 = pass2.search(ks0, query, mergedGroups)
        val tp1 = pass2.search(ks1, query, mergedGroups)

        val merged = TopGroups.merge(
            shardGroups = listOf(tp0, tp1),
            groupSort = groupSort,
            docSort = docSort,
            docOffset = 0,
            docTopN = 5,
            scoreMergeMode = ScoreMergeMode.None,
        )
        assertEquals(6, merged.totalHitCount)
        assertEquals(5, merged.totalGroupedHitCount)
        assertEquals(5, merged.totalGroupCount)
        assertEquals(listOf(null, "b", "a"), merged.groups.map { it.groupValue })
        assertTrue(merged.groups[0].score.isNaN())
        // Group "a" has 3 docs sorted by ascending price: s0_2(5.0, shard0,doc2), s1_0(12.0, shard1,doc0), s0_0(30.0, shard0,doc0)
        assertEquals(
            listOf(0 to 2, 1 to 0, 0 to 0),
            merged.groups[2].scoreDocs.map { it.shardIndex to it.docId },
        )

        // Check docOffset pagination
        val pagedMerged = TopGroups.merge(
            shardGroups = listOf(tp0, tp1),
            groupSort = groupSort,
            docSort = docSort,
            docOffset = 1,
            docTopN = 2,
        )
        assertEquals(listOf(1 to 0, 0 to 0), pagedMerged.groups[2].scoreDocs.map { it.shardIndex to it.docId })

        // Verify ScoreMergeMode.Total & Avg
        val scored0 = TypedTopGroups(
            totalHitCount = 2,
            totalGroupedHitCount = 2,
            totalGroupCount = 1,
            groups = listOf(
                TypedGroupDocs(
                    groupValue = "k",
                    maxScore = 2.0,
                    totalHits = 2,
                    scoreDocs = listOf(ScoreDoc(0, 2.0f), ScoreDoc(1, 1.0f)),
                    score = 3.0,
                ),
            ),
            maxScore = 2.0,
        )
        val scored1 = TypedTopGroups(
            totalHitCount = 1,
            totalGroupedHitCount = 1,
            totalGroupCount = 1,
            groups = listOf(
                TypedGroupDocs(
                    groupValue = "k",
                    maxScore = 5.0,
                    totalHits = 1,
                    scoreDocs = listOf(ScoreDoc(0, 5.0f)),
                    score = 5.0,
                ),
            ),
            maxScore = 5.0,
        )
        val totalScoreMerged = TypedTopGroups.merge(listOf(scored0, scored1), Sort.RELEVANCE, Sort.RELEVANCE, 0, 5, ScoreMergeMode.Total)
        assertEquals(8.0, totalScoreMerged.groups[0].score)
        val avgScoreMerged = TypedTopGroups.merge(listOf(scored0, scored1), Sort.RELEVANCE, Sort.RELEVANCE, 0, 5, ScoreMergeMode.Avg)
        assertTrue(abs((8.0 / 3.0) - avgScoreMerged.groups[0].score) < 1e-6)

        // Mismatched group values throw
        assertFailsWith<IllegalArgumentException> {
            TopGroups.merge(listOf(tp0, tp1.copy(groups = tp1.groups.reversed())), groupSort, docSort, 0, 5)
        }
    }

    @Test
    fun mergeBlockGroupsAcrossTwoBlockShards() {
        val idx0 = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "c0"), StringField("role", "child"), TextField("title", "item"), NumericDocValuesField("rank", 20L), NumericDocValuesField("price", 50L)))
            addDocument(Document.of(StringField("id", "p0"), StringField("role", "parent")))
            addDocument(Document.of(StringField("id", "c1"), StringField("role", "child"), TextField("title", "item"), NumericDocValuesField("rank", 5L), NumericDocValuesField("price", 10L)))
            addDocument(Document.of(StringField("id", "p1"), StringField("role", "parent")))
        }
        val idx1 = InMemoryIndex().apply {
            addDocument(Document.of(StringField("id", "c2"), StringField("role", "child"), TextField("title", "item"), NumericDocValuesField("rank", 10L), NumericDocValuesField("price", 30L)))
            addDocument(Document.of(StringField("id", "p2"), StringField("role", "parent")))
        }

        val groupSort = Sort.of(SortField.Numeric("rank"))
        val docSort = Sort.of(SortField.Numeric("price"))
        val bg = BlockGroupingSearch(TermQuery("role", "parent"), groupSort, docSort)
        val g0 = bg.search(IndexSearcher(idx0.asReader()), TermQuery("title", "item"), 0, 10, maxDocsPerGroup = 5)
        val g1 = bg.search(IndexSearcher(idx1.asReader()), TermQuery("title", "item"), 0, 10, maxDocsPerGroup = 5)

        val merged = TopGroups.mergeBlockGroups(listOf(g0, g1), groupSort, groupOffset = 0, topNGroups = 3, docSort = docSort)
        assertEquals(3, merged.totalHitCount)
        assertEquals(3, merged.totalGroupedHitCount)
        assertEquals(3, merged.totalGroupCount)
        // Blocks sorted by rank ascending: rank=5, rank=10, rank=20
        assertEquals(listOf(5L, 10L, 20L), merged.groups.map { it.groupSortValues[0] })
        assertNull(merged.groups[0].groupValue)

        val sliced = TopGroups.mergeBlockGroups(listOf(g0, g1), groupSort, groupOffset = 1, topNGroups = 1, docSort = docSort)
        assertEquals(1, sliced.groups.size)
        assertEquals(listOf(10L), sliced.groups.map { it.groupSortValues[0] })
    }
}
