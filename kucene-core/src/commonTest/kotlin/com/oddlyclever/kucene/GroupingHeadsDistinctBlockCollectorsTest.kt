package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GroupingHeadsDistinctBlockCollectorsTest {

    @Test
    fun allGroupHeadsAndDistinctValuesCollectorsAndManagersWork() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", "k"), SortedDocValuesField("dept", "eng"), SortedDocValuesField("loc", "nyc"), NumericDocValuesField("score_n", 10L)))
            addDocument(Document.of(TextField("body", "k"), SortedDocValuesField("dept", "eng"), SortedDocValuesField("loc", "sfo"), NumericDocValuesField("score_n", 40L)))
            addDocument(Document.of(TextField("body", "k"), SortedDocValuesField("dept", "sales"), SortedDocValuesField("loc", "nyc"), NumericDocValuesField("score_n", 30L)))
            addDocument(Document.of(TextField("body", "k"), SortedDocValuesField("dept", "sales"), NumericDocValuesField("score_n", 5L))) // missing loc
            addDocument(Document.of(TextField("body", "k"), SortedDocValuesField("dept", "ops"), SortedDocValuesField("loc", "lon"), NumericDocValuesField("score_n", 20L)))
        }
        val reader = index.asReader()
        val searcher = IndexSearcher(reader)
        val q = TermQuery("body", "k")
        val headSort = Sort.of(SortField.Numeric("score_n", reverse = true), SortField.Doc())

        // AllGroupHeadsCollector
        val headCollector = AllGroupHeadsCollector.newCollector(TermGroupSelector("dept"), headSort)
        searcher.search(q, headCollector)
        assertEquals(3, headCollector.groupHeadsSize())
        assertEquals(setOf(1, 2, 4), headCollector.retrieveGroupHeads().toSet())
        val bits = headCollector.retrieveGroupHeads(reader.maxDoc)
        assertEquals(3, bits.cardinality())
        assertTrue(bits.get(1) && bits.get(2) && bits.get(4))

        // AllGroupHeadsCollectorManager
        val managedHeads = searcher.search(q, AllGroupHeadsCollectorManager(TermGroupSelector("dept"), headSort))
        assertEquals(3, managedHeads.size)
        assertEquals(setOf(1, 2, 4), managedHeads.retrieveGroupHeads().toSet())
        assertEquals(3, managedHeads.retrieveGroupHeads(reader.maxDoc).cardinality())

        // DistinctValuesCollector & DistinctValuesCollectorManager
        val topGroups = searcher.search(
            q,
            FirstPassGroupingCollectorManager(
                groupSelector = TermGroupSelector("dept"),
                groupSort = headSort,
                topNGroups = 3,
            ),
        )
        assertEquals(listOf("eng", "sales", "ops"), topGroups.map { it.groupValue })

        val dvCollector = DistinctValuesCollector(TermGroupSelector("dept"), topGroups, TermGroupSelector("loc"))
        searcher.search(q, dvCollector)
        val dvGroups = dvCollector.getGroups()
        assertEquals(setOf("nyc", "sfo"), dvGroups[0].uniqueValues)
        assertEquals(setOf("nyc", null), dvGroups[1].uniqueValues)
        assertEquals(setOf("lon"), dvGroups[2].uniqueValues)

        val managedDv = searcher.search(
            q,
            DistinctValuesCollectorManager(TermGroupSelector("dept"), topGroups, TermGroupSelector("loc")),
        )
        assertEquals(dvGroups, managedDv)

        // Empty query cases
        val noMatch = TermQuery("body", "missing")
        val emptyHeads = searcher.search(noMatch, AllGroupHeadsCollectorManager(TermGroupSelector("dept"), headSort))
        assertEquals(0, emptyHeads.size)
        val emptyDv = searcher.search(noMatch, DistinctValuesCollectorManager(TermGroupSelector("dept"), topGroups, TermGroupSelector("loc")))
        assertTrue(emptyDv.all { it.uniqueValues.isEmpty() })
    }

    @Test
    fun blockGroupingCollectorAndManagerGroupContiguousBlocks() {
        val index = InMemoryIndex().apply {
            // Block 0: d0, d1, parent d2
            addDocument(Document.of(TextField("skill", "kotlin"), NumericDocValuesField("rank", 15L)))
            addDocument(Document.of(TextField("skill", "kotlin"), NumericDocValuesField("rank", 45L)))
            addDocument(Document.of(StringField("type", "parent", true), NumericDocValuesField("rank", 0L)))
            // Block 1: d3, d4, parent d5
            addDocument(Document.of(TextField("skill", "kotlin"), NumericDocValuesField("rank", 60L)))
            addDocument(Document.of(TextField("skill", "kotlin"), NumericDocValuesField("rank", 25L)))
            addDocument(Document.of(StringField("type", "parent", true), NumericDocValuesField("rank", 0L)))
            // Block 2: d6, parent d7
            addDocument(Document.of(TextField("skill", "kotlin"), NumericDocValuesField("rank", 35L)))
            addDocument(Document.of(StringField("type", "parent", true), NumericDocValuesField("rank", 0L)))
        }
        val searcher = IndexSearcher(index.asReader())
        val parents = QueryBitSetProducer(TermQuery("type", "parent"))
        val groupSort = Sort.of(SortField.Numeric("rank", reverse = true))
        val withinSort = Sort.of(SortField.Numeric("rank", reverse = true), SortField.Doc())

        val bc = BlockGroupingCollector(
            groupSort = groupSort,
            topNGroups = 3,
            needsScores = false,
            lastDocPerGroup = parents,
        )
        searcher.search(TermQuery("skill", "kotlin"), bc)
        assertFailsWith<IllegalArgumentException> {
            bc.getTopGroups(withinGroupSort = Sort.RELEVANCE, maxDocsPerGroup = 2)
        }
        val res = assertNotNull(bc.getTopGroups(withinGroupSort = withinSort, groupOffset = 0, withinGroupOffset = 0, maxDocsPerGroup = 2))
        assertEquals(3, res.totalGroupCount)
        assertEquals(5, res.totalGroupedHitCount)
        assertNull(res.groups[0].groupValue)
        // Best rank per block: Block 1 (doc 3=60), Block 0 (doc 1=45), Block 2 (doc 6=35)
        assertEquals(listOf(3, 4), res.groups[0].scoreDocs.map { it.docId })
        assertEquals(listOf(1, 0), res.groups[1].scoreDocs.map { it.docId })
        assertEquals(listOf(6), res.groups[2].scoreDocs.map { it.docId })

        assertNull(bc.getTopGroups(withinGroupSort = withinSort, groupOffset = 3, withinGroupOffset = 0, maxDocsPerGroup = 2))

        // Manager with groupOffset = 1, topNGroups = 2, withinGroupOffset = 1, maxDocsPerGroup = 2
        val managed = searcher.search(
            TermQuery("skill", "kotlin"),
            BlockGroupingCollectorManager(
                groupSort = groupSort,
                groupOffset = 1,
                topNGroups = 2,
                needsScores = true,
                lastDocPerGroup = parents,
                withinGroupSort = withinSort,
                withinGroupOffset = 1,
                maxDocsPerGroup = 2,
            ),
        )
        assertEquals(2, managed.groups.size)
        // Group index 1 = Block 0; docs sorted by rank [1(45), 0(15)], slice(offset=1, maxDocs=2) -> [0]
        assertEquals(listOf(0), managed.groups[0].scoreDocs.map { it.docId })
        // Group index 2 = Block 2; only 1 doc [6], offset=1 -> []
        assertTrue(managed.groups[1].scoreDocs.isEmpty())
    }
}
