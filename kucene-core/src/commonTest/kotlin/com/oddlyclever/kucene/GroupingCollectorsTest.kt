package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupingCollectorsTest {

    private fun buildTestSearcher(): IndexSearcher {
        val index = InMemoryIndex().apply {
            // Segment/docs with category, numeric priority, and missing group doc
            addDocument(
                Document.of(
                    TextField("body", "kotlin search"),
                    SortedDocValuesField("cat", "books"),
                    NumericDocValuesField("prio", 20L),
                    StringField("id", "d0", true),
                ),
            )
            addDocument(
                Document.of(
                    TextField("body", "kotlin lucene"),
                    SortedDocValuesField("cat", "music"),
                    NumericDocValuesField("prio", 50L),
                    StringField("id", "d1", true),
                ),
            )
            addDocument(
                Document.of(
                    TextField("body", "kotlin kmp"),
                    SortedDocValuesField("cat", "books"),
                    NumericDocValuesField("prio", 40L),
                    StringField("id", "d2", true),
                ),
            )
            addDocument(
                Document.of(
                    TextField("body", "kotlin mobile"),
                    SortedDocValuesField("cat", "games"),
                    NumericDocValuesField("prio", 10L),
                    StringField("id", "d3", true),
                ),
            )
            addDocument(
                Document.of(
                    TextField("body", "kotlin uncategorized"),
                    NumericDocValuesField("prio", 30L),
                    StringField("id", "d4", true),
                ),
            )
        }
        return IndexSearcher(index.asReader())
    }

    @Test
    fun firstPassTopGroupsAndAllGroupsCollectorsMatchExpectedResults() {
        val searcher = buildTestSearcher()
        val selector = TermGroupSelector("cat")
        val groupSort = Sort.of(SortField.Numeric("prio", reverse = true))
        val withinSort = Sort.of(SortField.Numeric("prio", reverse = true), SortField.Doc())
        val query = TermQuery("body", "kotlin")

        // AllGroupsCollector
        val allGroupsCollector = AllGroupsCollector(selector)
        searcher.search(query, allGroupsCollector)
        assertEquals(4, allGroupsCollector.getGroupCount())
        assertEquals(setOf("books", "music", "games", null), allGroupsCollector.getGroups().toSet())

        val managedAllGroups = searcher.search(query, AllGroupsCollectorManager(selector))
        assertEquals(setOf("books", "music", "games", null), managedAllGroups.toSet())

        // FirstPassGroupingCollector with ignoreDocsWithoutGroupField = true, offset + topN
        val fpIgnoreNull = FirstPassGroupingCollector(selector, groupSort, topNGroups = 3, ignoreDocsWithoutGroupField = true)
        searcher.search(query, fpIgnoreNull)
        val top3 = assertNotNull(fpIgnoreNull.getTopGroups(0))
        assertEquals(listOf("music", "books", "games"), top3.map { it.groupValue })
        assertEquals(listOf("books", "games"), fpIgnoreNull.getTopGroups(1)?.map { it.groupValue })
        assertNull(fpIgnoreNull.getTopGroups(3))

        // FirstPassGroupingCollectorManager (offset = 1, topNGroups = 2)
        val managedGroups = searcher.search(
            query,
            FirstPassGroupingCollectorManager(
                groupSelector = selector,
                groupSort = groupSort,
                groupOffset = 1,
                topNGroups = 2,
                ignoreDocsWithoutGroupField = true,
            ),
        )
        assertEquals(listOf("books", "games"), managedGroups.map { it.groupValue })

        // TopGroupsCollector & TopGroupsCollectorManager
        val topCollector = TopGroupsCollector(
            groupSelector = selector,
            groups = managedGroups,
            groupSort = groupSort,
            withinGroupSort = withinSort,
            maxDocsPerGroup = 2,
            getMaxScores = true,
        )
        searcher.search(query, topCollector)
        val secondPass = topCollector.getTopGroups(0)
        assertEquals(5, secondPass.totalHitCount)
        assertEquals(3, secondPass.totalGroupedHitCount)
        assertEquals(listOf("books", "games"), secondPass.groups.map { it.groupValue })
        assertEquals(listOf(2, 0), secondPass.groups[0].scoreDocs.map { it.docId })
        assertTrue(secondPass.maxScore >= 0.0)

        val managedTop = searcher.search(
            query,
            TopGroupsCollectorManager(
                groupSelector = selector,
                searchGroups = top3,
                groupSort = groupSort,
                sortWithinGroup = withinSort,
                withinGroupOffset = 0,
                maxDocsPerGroup = 1,
                getMaxScores = false,
            ),
        )
        assertEquals(listOf("music", "books", "games"), managedTop.groups.map { it.groupValue })
        assertEquals(listOf(1), managedTop.groups[0].scoreDocs.map { it.docId })
        assertEquals(listOf(2), managedTop.groups[1].scoreDocs.map { it.docId })
        assertEquals(listOf(3), managedTop.groups[2].scoreDocs.map { it.docId })
    }

    @Test
    fun groupingCollectorsHandleRangeSelectorsAndEmptyResults() {
        val searcher = buildTestSearcher()
        val rangeSelector = LongRangeGroupSelector("prio", LongRangeFactory(min = 0L, width = 25L, max = 50L))
        val groupSort = Sort.of(SortField.Numeric("prio", reverse = true))
        val query = MatchAllDocsQuery

        val allManaged = searcher.search(query, AllGroupsCollectorManager { rangeSelector })
        assertEquals(3, allManaged.size)

        val firstPass = searcher.search(
            query,
            FirstPassGroupingCollectorManager(
                groupSelectorFactory = { rangeSelector },
                groupSort = groupSort,
                groupOffset = 0,
                topNGroups = 5,
            ),
        )
        assertEquals(3, firstPass.size)
        val topManaged = searcher.search(
            query,
            TopGroupsCollectorManager(
                groupSelectorFactory = { rangeSelector },
                searchGroups = firstPass,
                groupSort = groupSort,
                sortWithinGroup = Sort.RELEVANCE,
                withinGroupOffset = 0,
                maxDocsPerGroup = 10,
            ),
        )
        assertEquals(5, topManaged.totalHitCount)
        assertEquals(5, topManaged.totalGroupedHitCount)

        // Empty query result paths
        val noMatch = TermQuery("body", "absent_term")
        val fpEmpty = FirstPassGroupingCollector(rangeSelector, groupSort, topNGroups = 5)
        searcher.search(noMatch, fpEmpty)
        assertNull(fpEmpty.getTopGroups(0))
        assertTrue(searcher.search(noMatch, FirstPassGroupingCollectorManager(rangeSelector, groupSort, 0, 5)).isEmpty())
        assertTrue(searcher.search(noMatch, AllGroupsCollectorManager(rangeSelector)).isEmpty())
        val emptyTop = searcher.search(noMatch, TopGroupsCollectorManager(rangeSelector, firstPass, groupSort, Sort.RELEVANCE, 0, 5))
        assertEquals(0, emptyTop.totalHitCount)
        assertEquals(3, emptyTop.groups.size)
        assertTrue(emptyTop.groups.all { it.totalHits == 0 })
    }
}
