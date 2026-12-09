package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class SortedSetFacetsRoundTripTest {
    @Test
    fun countsFacetsOnEveryTarget() {
        assertEquals(listOf("a\u001Fb", "c"), SortedSetFacetCounts.stringToPath(SortedSetFacetCounts.pathToString(listOf("a\u001Fb", "c"))))
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir).use { w ->
            for (i in 0 until 30) w.addDocument(Lucene10Document(SortedSetFacetCounts.facetFields("color", listOf("red", "red", "blue")[i % 3])))
            w.commit()
        }
        Lucene10IndexReader.open(dir).use { r ->
            val result = SortedSetFacetCounts(r).topChildren(5, "color")!!
            assertEquals(30, result.value)
            assertEquals(listOf(LabelAndValue("red", 20), LabelAndValue("blue", 10)), result.labelValues)
        }
    }

    @Test
    fun countsHierarchicalAndRequireDimCountFacetsOnEveryTarget() {
        val dir = ByteArrayDirectory()
        Lucene10IndexWriter(dir).use { w ->
            // Doc 0: Publish Date 2025/10/15, multi-valued hierarchical Category Books/Fiction & Books/SciFi, flat tag a & b with requireDimCount
            w.addDocument(Lucene10Document(buildList {
                add(IndexableField.Indexed.keyword("tag", "doc0"))
                addAll(SortedSetFacetCounts.facetFields("Publish Date", listOf("2025", "10", "15"), hierarchical = true))
                addAll(SortedSetFacetCounts.facetFields("Category", listOf("Books", "Fiction"), hierarchical = true))
                addAll(SortedSetFacetCounts.facetFields("Category", listOf("Books", "SciFi"), hierarchical = true))
                addAll(SortedSetFacetCounts.facetFields("tag", listOf("a"), hierarchical = false, requireDimCount = true))
                addAll(SortedSetFacetCounts.facetFields("tag", listOf("b"), hierarchical = false, requireDimCount = true))
            }))
            // Doc 1: Publish Date 2025/10/20, Category Books/Fiction, tag a
            w.addDocument(Lucene10Document(buildList {
                add(IndexableField.Indexed.keyword("tag", "doc1"))
                addAll(SortedSetFacetCounts.facetFields("Publish Date", listOf("2025", "10", "20"), hierarchical = true))
                addAll(SortedSetFacetCounts.facetFields("Category", listOf("Books", "Fiction"), hierarchical = true))
                addAll(SortedSetFacetCounts.facetFields("tag", listOf("a"), hierarchical = false, requireDimCount = true))
            }))
            // Doc 2: Publish Date 2024/06/05, Category Music/Jazz
            w.addDocument(Lucene10Document(buildList {
                add(IndexableField.Indexed.keyword("tag", "doc2"))
                addAll(SortedSetFacetCounts.facetFields("Publish Date", listOf("2024", "06", "05"), hierarchical = true))
                addAll(SortedSetFacetCounts.facetFields("Category", listOf("Music", "Jazz"), hierarchical = true))
            }))
            w.commit()
        }

        Lucene10IndexReader.open(dir).use { r ->
            val facets = SortedSetFacetCounts(
                reader = r,
                multiValuedDims = setOf("Category", "tag"),
                hierarchicalDims = setOf("Publish Date", "Category"),
            )

            val dateRoot = facets.topChildren(5, "Publish Date")!!
            assertEquals(3, dateRoot.value)
            assertEquals(emptyList(), dateRoot.path)
            assertEquals(listOf(LabelAndValue("2025", 2), LabelAndValue("2024", 1)), dateRoot.labelValues)

            val date2025 = facets.topChildren(5, "Publish Date", "2025")!!
            assertEquals(2, date2025.value)
            assertEquals(listOf("2025"), date2025.path)
            assertEquals(listOf(LabelAndValue("10", 2)), date2025.labelValues)

            val dateOct = facets.topChildren(5, "Publish Date", "2025", "10")!!
            assertEquals(2, dateOct.value)
            assertEquals(listOf("2025", "10"), dateOct.path)
            assertEquals(listOf(LabelAndValue("15", 1), LabelAndValue("20", 1)), dateOct.labelValues)

            // Leaf node: topChildren returns null, allChildren returns count with 0 children
            assertNull(facets.topChildren(5, "Publish Date", "2025", "10", "15"))
            val leafAll = facets.allChildren("Publish Date", "2025", "10", "15")!!
            assertEquals(1, leafAll.value)
            assertEquals(0, leafAll.childCount)
            assertEquals(emptyList(), leafAll.labelValues)

            // Multi-valued hierarchical dim counts each document once per shared ancestor
            val catRoot = facets.topChildren(5, "Category")!!
            assertEquals(3, catRoot.value)
            assertEquals(listOf(LabelAndValue("Books", 2), LabelAndValue("Music", 1)), catRoot.labelValues)
            val catBooks = facets.topChildren(5, "Category", "Books")!!
            assertEquals(2, catBooks.value)
            assertEquals(listOf(LabelAndValue("Fiction", 2), LabelAndValue("SciFi", 1)), catBooks.labelValues)

            // Flat multi-valued dim with requireDimCount reports exact doc count (2 docs, 3 total values)
            val tagRoot = facets.topChildren(5, "tag")!!
            assertEquals(2, tagRoot.value)
            assertEquals(listOf(LabelAndValue("a", 2), LabelAndValue("b", 1)), tagRoot.labelValues)

            // specificValue across existing and missing paths
            assertEquals(2, facets.specificValue("Category", "Books"))
            assertEquals(1, facets.specificValue("Category", "Books", "SciFi"))
            assertEquals(-1, facets.specificValue("Category", "Books", "NonExistent"))

            // Filtered to empty docs -> path indexed in reader returns 0 via specificValue
            val emptyCounts = SortedSetFacetCounts(
                reader = r,
                matchingDocs = emptyList(),
                multiValuedDims = setOf("Category", "tag"),
                hierarchicalDims = setOf("Publish Date", "Category"),
            )
            assertEquals(0, emptyCounts.specificValue("Category", "Books"))
            assertEquals(-1, emptyCounts.specificValue("Category", "Unknown"))
            assertNull(emptyCounts.allChildren("Category", "Books"))

            // Non-hierarchical path rejected
            assertFailsWith<IllegalArgumentException> { facets.topChildren(5, "tag", "sub") }
            assertFailsWith<IllegalArgumentException> { facets.allChildren("tag", "sub") }
            assertFailsWith<IllegalArgumentException> { facets.specificValue("tag") }
        }
    }
}
