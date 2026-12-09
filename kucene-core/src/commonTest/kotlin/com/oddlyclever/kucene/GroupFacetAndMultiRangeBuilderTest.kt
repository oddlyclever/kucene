package com.oddlyclever.kucene

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

class GroupFacetAndMultiRangeBuilderTest {

    @Test
    fun groupFacetCollectorAndTermGroupFacetCollectorWork() {
        val idx = InMemoryIndex().apply {
            addDocument(
                Document(
                    listOf(
                        StringField("k", "all", stored = false),
                        SortedDocValuesField("grp", "g1"),
                        SortedDocValuesField("fac", "apple"),
                        SortedSetDocValuesField("tags", "alpha"),
                        SortedSetDocValuesField("tags", "apricot"),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("k", "all", stored = false),
                        SortedDocValuesField("grp", "g1"),
                        SortedDocValuesField("fac", "banana"),
                        SortedSetDocValuesField("tags", "beta"),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("k", "all", stored = false),
                        SortedDocValuesField("grp", "g2"),
                        SortedDocValuesField("fac", "apple"),
                        SortedSetDocValuesField("tags", "alpha"),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("k", "other", stored = false),
                        SortedDocValuesField("grp", "g3"),
                        SortedDocValuesField("fac", "cherry"),
                        SortedSetDocValuesField("tags", "gamma"),
                    ),
                ),
            )
        }
        val searcher = IndexSearcher(idx.asReader())

        // Single-valued facet collector via GroupFacetCollector
        val singleCollector: GroupFacetCollector = TermGroupFacetCollector.createTermGroupFacetCollector(
            groupField = "grp",
            facetField = "fac",
            facetFieldMultivalued = false,
            facetPrefix = "a",
            initialSize = 16,
        )
        searcher.search(TermQuery("k", "all"), singleCollector)
        val singleRes = singleCollector.mergeSegmentResults(size = 10, minCount = 1, orderByCount = true)
        assertEquals(2, singleRes.totalCount)
        assertEquals(0, singleRes.totalMissingCount)
        assertEquals(listOf(GroupedFacetEntry("apple", 2)), singleRes.getFacetEntries(0, 10))

        // Multi-valued facet collector with minCount = 0 and orderByCount = false
        val multiCollector = TermGroupFacetCollector.createTermGroupFacetCollector(
            groupField = "grp",
            facetField = "tags",
            facetFieldMultivalued = true,
            facetPrefix = null,
        )
        searcher.search(TermQuery("k", "all"), multiCollector)
        val multiRes = multiCollector.mergeSegmentResults(size = 10, minCount = 0, orderByCount = false)
        assertEquals(
            listOf(
                GroupedFacetEntry("alpha", 2),
                GroupedFacetEntry("apricot", 1),
                GroupedFacetEntry("beta", 1),
                GroupedFacetEntry("gamma", 0),
            ),
            multiRes.getFacetEntries(0, 10),
        )

        assertFailsWith<IllegalArgumentException> {
            TermGroupFacetCollector.createTermGroupFacetCollector("grp", "fac", false, initialSize = 0)
        }
    }

    @Test
    fun docValuesMultiRangeQueryBuildersWork() {
        assertSame(
            MatchNoDocsQuery,
            DocValuesMultiRangeQuery.SortedNumericStabbingBuilder("num").add(20L, 10L).build(),
        )
        assertSame(
            MatchNoDocsQuery,
            DocValuesMultiRangeQuery.SortedSetStabbingBuilder("tag").add("z", "a").build(),
        )

        val numQ = DocValuesMultiRangeQuery.SortedNumericStabbingBuilder("num")
            .add(99L, 50L) // inverted -> ignored
            .add(10L, 15L)
            .add(14L, 20L)
            .add(55L, 55L)
            .build()
        assertTrue(numQ is SortedNumericDocValuesMultiRangeQuery)

        val setQ = DocValuesMultiRangeQuery.SortedSetStabbingBuilder("tag")
            .add("z", "a") // inverted -> ignored
            .add("apple")
            .add("cat".encodeToByteArray(), "dog".encodeToByteArray())
            .add("zoo".encodeToByteArray())
            .build()
        assertTrue(setQ is SortedSetDocValuesMultiRangeQuery)

        val idx = InMemoryIndex().apply {
            addDocument(Document(listOf(SortedNumericDocValuesField("num", 12L), SortedSetDocValuesField("tag", "apple"))))
            addDocument(Document(listOf(SortedNumericDocValuesField("num", 55L), SortedSetDocValuesField("tag", "cow"))))
            addDocument(Document(listOf(SortedNumericDocValuesField("num", 30L), SortedSetDocValuesField("tag", "zebra"))))
        }
        val searcher = IndexSearcher(idx.asReader())
        assertEquals(listOf(0, 1), searcher.search(numQ, 10).scoreDocs.map { it.docId })
        assertEquals(listOf(0, 1), searcher.search(setQ, 10).scoreDocs.map { it.docId })
    }
}
