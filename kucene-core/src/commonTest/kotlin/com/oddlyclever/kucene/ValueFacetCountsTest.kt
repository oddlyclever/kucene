package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.MultiReader
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ValueFacetCountsTest {

    @Test
    fun longValueFacetCountsSingleAndMultiValued() {
        val index = InMemoryIndex().apply {
            addDocument(
                Document(
                    listOf(
                        StringField("cat", "keep"),
                        NumericDocValuesField("code", 10L),
                        SortedNumericDocValuesField("tags", 5L),
                        SortedNumericDocValuesField("tags", 5L), // duplicate within doc
                        SortedNumericDocValuesField("tags", 2000L),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("cat", "keep"),
                        NumericDocValuesField("code", -7L),
                        SortedNumericDocValuesField("tags", 5L),
                        SortedNumericDocValuesField("tags", 10L),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("cat", "skip"),
                        NumericDocValuesField("code", 10L),
                        SortedNumericDocValuesField("tags", 2000L),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("cat", "keep"),
                        NumericDocValuesField("code", 5000L),
                    ),
                ),
            )
            // Missing doc values
            addDocument(Document(listOf(StringField("cat", "keep"))))
        }

        val reader = index.asReader()
        val searcher = IndexSearcher(reader)

        // All docs: single-valued NumericDocValues
        val allCode = LongValueFacetCounts("code", reader)
        assertEquals(4, allCode.topChildren(10, "code").value)
        assertEquals(
            listOf(
                LabelAndValue("10", 2),
                LabelAndValue("-7", 1),
                LabelAndValue("5000", 1),
            ),
            allCode.topChildren(10, "code").labelValues,
        )
        assertEquals(
            listOf(
                LabelAndValue("-7", 1),
                LabelAndValue("10", 2),
                LabelAndValue("5000", 1),
            ),
            allCode.allChildrenSortByValue().labelValues,
        )
        assertEquals(allCode.allChildrenSortByValue(), allCode.allChildren("code"))
        assertEquals(listOf(allCode.topChildren(2, "code")), allCode.allDims(2))
        assertFailsWith<UnsupportedOperationException> { allCode.specificValue("code", "10") }

        // All docs: multi-valued SortedNumericDocValues (duplicate 5 in doc 0 counted once)
        val allTags = LongValueFacetCounts("tags", reader)
        assertEquals(3, allTags.allChildren("tags").value)
        assertEquals(
            listOf(
                LabelAndValue("5", 2),
                LabelAndValue("2000", 2),
                LabelAndValue("10", 1),
            ),
            allTags.topChildren(10, "tags").labelValues,
        )
        assertEquals(
            listOf(
                LabelAndValue("5", 2),
                LabelAndValue("10", 1),
                LabelAndValue("2000", 2),
            ),
            allTags.allChildrenSortByValue().labelValues,
        )

        // Query-filtered counts
        val keptTags = LongValueFacetCounts("tags", searcher, TermQuery("cat", "keep"))
        assertEquals(2, keptTags.topChildren(10, "tags").value)
        assertEquals(
            listOf(
                LabelAndValue("5", 2),
                LabelAndValue("10", 1),
                LabelAndValue("2000", 1),
            ),
            keptTags.topChildren(10, "tags").labelValues,
        )

        // Empty query match
        val emptyCounts = LongValueFacetCounts("tags", searcher, TermQuery("cat", "none"))
        assertEquals(0, emptyCounts.topChildren(5, "tags").value)
        assertEquals(emptyList(), emptyCounts.topChildren(5, "tags").labelValues)
        assertEquals(emptyList(), emptyCounts.allChildren("tags").labelValues)

        // Validation errors
        assertFailsWith<IllegalArgumentException> { allCode.topChildren(0, "code") }
        assertFailsWith<IllegalArgumentException> { allCode.topChildren(5, "other") }
        assertFailsWith<IllegalArgumentException> { allCode.allChildren("code", "sub") }
    }

    @Test
    fun stringValueFacetCountsSortedAndMultiValuedAndLiveDocs() {
        val singleIndex = InMemoryIndex().apply {
            addDocument(Document(listOf(StringField("cat", "keep"), SortedDocValuesField("brand", "beta"))))
            addDocument(Document(listOf(StringField("cat", "keep"), SortedDocValuesField("brand", "alpha"))))
            addDocument(Document(listOf(StringField("cat", "keep"), SortedDocValuesField("brand", "alpha"))))
            addDocument(Document(listOf(StringField("cat", "skip"), SortedDocValuesField("brand", "gamma"))))
            addDocument(Document(listOf(StringField("cat", "keep")))) // missing brand
        }
        val searcher = IndexSearcher(singleIndex.asReader())
        val allBrands = StringValueFacetCounts("brand", searcher.reader)
        assertEquals(4, allBrands.topChildren(10, "brand").value)
        assertEquals(
            listOf(
                LabelAndValue("alpha", 2),
                LabelAndValue("beta", 1),
                LabelAndValue("gamma", 1),
            ),
            allBrands.topChildren(10, "brand").labelValues,
        )
        assertEquals(
            listOf(
                LabelAndValue("alpha", 2),
                LabelAndValue("beta", 1),
                LabelAndValue("gamma", 1),
            ),
            allBrands.allChildren("brand").labelValues,
        )
        assertEquals(1, allBrands.specificValue("brand", "gamma"))
        assertEquals(-1, allBrands.specificValue("brand", "missing"))

        val keptBrands = StringValueFacetCounts("brand", searcher, TermQuery("cat", "keep"))
        assertEquals(3, keptBrands.topChildren(10, "brand").value)
        assertEquals(0, keptBrands.specificValue("brand", "gamma")) // known in reader, unmatched in query
        assertEquals(-1, keptBrands.specificValue("brand", "never_indexed"))

        // Multi-valued SortedSetDocValues across 2 leaves with deletions + MultiFacets integration
        val leaf1 = SortedSetLeafReader(
            docs = listOf(
                listOf("kotlin", "search"),
                listOf("deleted_only"), // will be deleted
                listOf("java"),
            ),
            liveMask = booleanArrayOf(true, false, true),
        )
        val leaf2 = SortedSetLeafReader(
            docs = listOf(
                listOf("kotlin", "kmp"),
                emptyList(),
            ),
            liveMask = booleanArrayOf(true, true),
        )
        val multiReader = MultiReader(listOf(SingleLeafReader(leaf1), SingleLeafReader(leaf2)))
        val tagFacets = StringValueFacetCounts("tag", multiReader)
        assertEquals(3, tagFacets.topChildren(10, "tag").value)
        assertEquals(
            listOf(
                LabelAndValue("kotlin", 2),
                LabelAndValue("java", 1),
                LabelAndValue("kmp", 1),
                LabelAndValue("search", 1),
            ),
            tagFacets.topChildren(10, "tag").labelValues,
        )
        // "deleted_only" is still in segment term dictionary -> 0 (not -1)
        assertEquals(0, tagFacets.specificValue("tag", "deleted_only"))
        assertEquals(-1, tagFacets.specificValue("tag", "absent"))

        val multi = MultiFacets(mapOf("brand" to allBrands), tagFacets)
        assertEquals(4, multi.topChildren(5, "brand")?.value)
        assertEquals(3, multi.topChildren(5, "tag")?.value)

        // Validation errors
        assertFailsWith<IllegalArgumentException> { tagFacets.topChildren(0, "tag") }
        assertFailsWith<IllegalArgumentException> { tagFacets.topChildren(5, "wrong") }
        assertFailsWith<IllegalArgumentException> { tagFacets.specificValue("tag") }
        assertFailsWith<IllegalArgumentException> { tagFacets.specificValue("tag", "a", "b") }
    }

    private class SingleLeafReader(private val leaf: LeafReader) : IndexReader() {
        private val ctx = listOf(LeafReaderContext(leaf, 0, 0))
        override fun leaves(): List<LeafReaderContext> = ctx
        override fun close() {}
    }

    private class SortedSetLeafReader(
        private val docs: List<List<String>>,
        liveMask: BooleanArray,
    ) : LeafReader() {
        override val maxDoc: Int = docs.size
        override val numDocs: Int = liveMask.count { it }
        override val fieldInfos: FieldInfos = FieldInfos(
            listOf(
                FieldInfo(
                    name = "tag",
                    number = 0,
                    indexOptions = IndexOptions.NONE,
                    docValuesType = DocValuesType.SORTED_SET,
                    omitNorms = true,
                ),
            ),
        )
        override val liveDocs: Bits = object : Bits {
            override fun get(index: Int): Boolean = liveMask[index]
            override val length: Int = liveMask.size
        }

        private val sortedPerDoc = docs.map { it.distinct().sorted() }

        override fun terms(field: String): Terms? = null
        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
        }
        override fun close() {}

        override fun sortedSetDocValues(field: String): SortedSetDocValues? {
            if (field != "tag") return null
            return object : SortedSetDocValues() {
                private var doc = -1
                override fun docID(): Int = doc
                override fun nextDoc(): Int {
                    doc++
                    while (doc < docs.size && sortedPerDoc[doc].isEmpty()) doc++
                    if (doc >= docs.size) doc = NO_MORE_DOCS
                    return doc
                }
                override fun advance(target: Int): Int {
                    doc = target - 1
                    return nextDoc()
                }
                override fun advanceExact(target: Int): Boolean {
                    doc = target
                    return target in docs.indices && sortedPerDoc[target].isNotEmpty()
                }
                override fun stringValues(): List<String> = sortedPerDoc[doc]
                override fun cost(): Long = docs.size.toLong()
            }
        }
    }
}
