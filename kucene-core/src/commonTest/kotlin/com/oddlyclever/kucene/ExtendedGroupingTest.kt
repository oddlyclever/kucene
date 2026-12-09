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
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ExtendedGroupingTest {

    @Test
    fun rangeAndValueSourceGroupingAndCollectors() {
        val index = InMemoryIndex().apply {
            addDocument(
                Document(
                    listOf(
                        StringField("kind", "item"),
                        SortedDocValuesField("grp", "g1"),
                        NumericDocValuesField("price", 5L),
                        DoubleDocValuesField("weight", 0.5),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("kind", "item"),
                        SortedDocValuesField("grp", "g1"),
                        NumericDocValuesField("price", 15L),
                        DoubleDocValuesField("weight", 1.5),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("kind", "item"),
                        SortedDocValuesField("grp", "g2"),
                        NumericDocValuesField("price", 25L),
                        DoubleDocValuesField("weight", 2.5),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("kind", "item"),
                        SortedDocValuesField("grp", "g2"),
                        NumericDocValuesField("price", 120L),
                        DoubleDocValuesField("weight", 10.5),
                    ),
                ),
            )
            addDocument(
                Document(
                    listOf(
                        StringField("kind", "item"),
                        // missing grp, price, weight -> null group
                    ),
                ),
            )
        }

        val searcher = IndexSearcher(index.asReader())

        // LongRangeFactory & LongRangeGroupSelector
        val longFactory = LongRangeFactory(min = 10L, width = 20L, max = 100L)
        assertEquals(LongRangeGroup(Long.MIN_VALUE, 10L), longFactory.getRange(5L))
        assertEquals(LongRangeGroup(10L, 30L), longFactory.getRange(15L))
        assertEquals(LongRangeGroup(100L, Long.MAX_VALUE), longFactory.getRange(120L))

        val longSearch = TypedGroupingSearch(LongRangeGroupSelector("price", longFactory)).apply {
            groupSort = Sort(listOf(SortField.Numeric("price", reverse = false, missingValue = Long.MAX_VALUE)))
            sortWithinGroup = Sort(listOf(SortField.Numeric("price", reverse = true)))
            groupDocsLimit = 5
            allGroups = true
        }
        val longTop = longSearch.search(searcher, MatchAllDocsQuery, 0, 10)
        assertEquals(4, longTop.totalGroupCount)
        assertEquals(listOf(LongRangeGroup(Long.MIN_VALUE, 10L), LongRangeGroup(10L, 30L), LongRangeGroup(100L, Long.MAX_VALUE), null), longTop.groups.map { it.groupValue })
        assertEquals(listOf(2, 1), longTop.groups[1].scoreDocs.map { it.docId })

        // DoubleRangeFactory & DoubleRangeGroupSelector
        val doubleFactory = DoubleRangeFactory(min = 1.0, width = 2.0, max = 10.0)
        assertEquals(DoubleRangeGroup(Double.MIN_VALUE, 1.0), doubleFactory.getRange(0.5))
        assertEquals(DoubleRangeGroup(1.0, 3.0), doubleFactory.getRange(2.5))
        assertEquals(DoubleRangeGroup(10.0, Double.MAX_VALUE), doubleFactory.getRange(10.5))

        val doubleSearch = TypedGroupingSearch(DoubleRangeGroupSelector("weight", doubleFactory)).apply {
            allGroups = true
        }
        val doubleGroups = doubleSearch.collectAllGroups(searcher, MatchAllDocsQuery)
        assertEquals(
            setOf(
                DoubleRangeGroup(Double.MIN_VALUE, 1.0),
                DoubleRangeGroup(1.0, 3.0),
                DoubleRangeGroup(10.0, Double.MAX_VALUE),
                null,
            ),
            doubleGroups,
        )

        // ValueSourceGroupSelector
        val vsSearch = TypedGroupingSearch(ValueSourceGroupSelector(DoubleValuesSource.fromDoubleField("weight"))).apply {
            allGroups = true
        }
        val vsAll = vsSearch.collectAllGroups(searcher, MatchAllDocsQuery)
        assertEquals(setOf(0.5, 1.5, 2.5, 10.5, null), vsAll)

        // AllGroups + AllGroupHeads on GroupingSearch
        val termGrouping = GroupingSearch("grp").apply {
            sortWithinGroup = Sort(listOf(SortField.Numeric("price", reverse = true)))
        }
        assertEquals(setOf("g1", "g2", null), termGrouping.collectAllGroups(searcher, MatchAllDocsQuery))
        assertEquals(setOf(1, 3, 4), termGrouping.collectAllGroupHeads(searcher, MatchAllDocsQuery))

        // DistinctValues collection (including null missing value)
        val distinct = collectDistinctValues(
            searcher = searcher,
            query = MatchAllDocsQuery,
            groupSelector = TermGroupSelector("grp"),
            valueSelector = ValueSourceGroupSelector(DoubleValuesSource.fromDoubleField("weight")),
            groups = listOf("g1", "g2", null),
        )
        assertEquals(setOf(0.5, 1.5), distinct[0].uniqueValues)
        assertEquals(setOf(2.5, 10.5), distinct[1].uniqueValues)
        assertEquals(setOf(null), distinct[2].uniqueValues)

        assertFailsWith<IllegalArgumentException> { LongRangeFactory(0L, 0L, 10L) }
        assertFailsWith<IllegalArgumentException> { DoubleRangeFactory(0.0, -1.0, 10.0) }
    }

    @Test
    fun termGroupFacetsAndBlockGrouping() {
        // Multi-segment fixture with single-valued + multi-valued facets and contiguous parent/child blocks:
        // Block 1: child 0, child 1, parent 2
        // Block 2: child 3, parent 4
        val leaf = BlockAndFacetLeafReader()
        val searcher = IndexSearcher(MultiReader(listOf(SingleLeafReader(leaf))))

        // Single-valued facet across distinct groups
        val svRes = collectTermGroupFacets(
            searcher = searcher,
            query = TermQuery("kind", "doc"),
            groupField = "grp",
            facetField = "color",
            facetFieldMultivalued = false,
            minCount = 1,
            orderByCount = true,
        )
        assertEquals(3, svRes.totalCount) // (g1,red), (g1,blue), (g2,red)
        assertEquals(1, svRes.totalMissingCount) // (g3,null)
        assertEquals(
            listOf(GroupedFacetEntry("red", 2), GroupedFacetEntry("blue", 1)),
            svRes.getFacetEntries(0, 10),
        )

        // Multi-valued facet with prefix and minCount = 0
        val mvRes = collectTermGroupFacets(
            searcher = searcher,
            query = TermQuery("kind", "doc"),
            groupField = "grp",
            facetField = "tags",
            facetFieldMultivalued = true,
            facetPrefix = "k",
            minCount = 0,
            orderByCount = false,
        )
        assertEquals(0, mvRes.totalMissingCount) // prefix non-null excludes missing
        assertEquals(
            listOf(
                GroupedFacetEntry("kmp", 2),
                GroupedFacetEntry("kotlin", 1),
                GroupedFacetEntry("kunused", 0),
            ),
            mvRes.getFacetEntries(0, 10),
        )

        // BlockGroupingSearch
        val blockSearch = BlockGroupingSearch(
            parentsFilter = TermQuery("role", "parent"),
            groupSort = Sort(listOf(SortField.Numeric("rank", reverse = true))),
            sortWithinGroup = Sort(listOf(SortField.Numeric("rank", reverse = true))),
        )
        val blockGroups = blockSearch.search(searcher, TermQuery("role", "child"), groupOffset = 0, groupLimit = 5, maxDocsPerGroup = 5)
        assertEquals(3, blockGroups.totalHitCount)
        assertEquals(2, blockGroups.totalGroupCount)
        assertEquals(null, blockGroups.groups[0].groupValue)
        // Block 2 (doc 3 has rank=30) comes before Block 1 (max rank=20 at doc 1)
        assertEquals(listOf(3), blockGroups.groups[0].scoreDocs.map { it.docId })
        assertEquals(listOf(1, 0), blockGroups.groups[1].scoreDocs.map { it.docId })
    }

    private class SingleLeafReader(private val leaf: LeafReader) : IndexReader() {
        private val ctx = listOf(LeafReaderContext(leaf, 0, 0))
        override fun leaves(): List<LeafReaderContext> = ctx
        override fun close() {}
    }

    private class BlockAndFacetLeafReader : LeafReader() {
        override val maxDoc: Int = 5
        override val numDocs: Int = 5
        override val fieldInfos: FieldInfos = FieldInfos(
            listOf(
                FieldInfo(name = "kind", number = 0, indexOptions = IndexOptions.DOCS, docValuesType = DocValuesType.NONE, omitNorms = true),
                FieldInfo(name = "role", number = 1, indexOptions = IndexOptions.DOCS, docValuesType = DocValuesType.NONE, omitNorms = true),
                FieldInfo(name = "grp", number = 2, indexOptions = IndexOptions.NONE, docValuesType = DocValuesType.SORTED, omitNorms = true),
                FieldInfo(name = "color", number = 3, indexOptions = IndexOptions.NONE, docValuesType = DocValuesType.SORTED, omitNorms = true),
                FieldInfo(name = "tags", number = 4, indexOptions = IndexOptions.NONE, docValuesType = DocValuesType.SORTED_SET, omitNorms = true),
                FieldInfo(name = "rank", number = 5, indexOptions = IndexOptions.NONE, docValuesType = DocValuesType.NUMERIC, omitNorms = true),
            ),
        )
        override val liveDocs: Bits? = null

        private val grps: Array<String?> = arrayOf("g1", "g1", "g2", "g3", "g4")
        private val colors: Array<String?> = arrayOf("red", "blue", "red", null, "green") // doc 4 not matched by kind:doc
        private val tagSets = arrayOf(
            listOf("kmp", "kotlin"),
            listOf("kmp"),
            listOf("java", "kmp"),
            emptyList(),
            listOf("kunused"), // doc 4 has zero-count term for kind:doc
        )
        private val ranks = longArrayOf(10L, 20L, 0L, 30L, 0L)

        override fun terms(field: String): Terms? = when (field) {
            "kind" -> SingleTermTerms("doc", listOf(0, 1, 2, 3))
            "role" -> MapTerms(mapOf("child" to listOf(0, 1, 3), "parent" to listOf(2, 4)), 5)
            else -> null
        }

        override fun norms(field: String): NumericDocValues? = null
        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
        }
        override fun close() {}

        override fun numericDocValues(field: String): NumericDocValues? {
            if (field != "rank") return null
            return object : NumericDocValues() {
                private var d = -1
                override fun docID(): Int = d
                override fun nextDoc(): Int = if (++d < 5) d else { d = NO_MORE_DOCS; d }
                override fun advance(target: Int): Int { d = target; return if (d < 5) d else { d = NO_MORE_DOCS; d } }
                override fun advanceExact(target: Int): Boolean { d = target; return d in 0 until 5 }
                override fun longValue(): Long = ranks[d]
                override fun cost(): Long = 5L
            }
        }

        override fun sortedDocValues(field: String): SortedDocValues? {
            val arr: Array<String?> = when (field) {
                "grp" -> grps
                "color" -> colors
                else -> return null
            }
            return object : SortedDocValues() {
                private var d = -1
                override fun docID(): Int = d
                override fun nextDoc(): Int {
                    d++
                    while (d < arr.size && arr[d] == null) d++
                    if (d >= arr.size) d = NO_MORE_DOCS
                    return d
                }
                override fun advance(target: Int): Int { d = target - 1; return nextDoc() }
                override fun advanceExact(target: Int): Boolean { d = target; return target in arr.indices && arr[target] != null }
                override fun stringValue(): String = arr[d]!!
                override fun cost(): Long = arr.size.toLong()
            }
        }

        override fun sortedSetDocValues(field: String): SortedSetDocValues? {
            if (field != "tags") return null
            return object : SortedSetDocValues() {
                private var d = -1
                override fun docID(): Int = d
                override fun nextDoc(): Int {
                    d++
                    while (d < tagSets.size && tagSets[d].isEmpty()) d++
                    if (d >= tagSets.size) d = NO_MORE_DOCS
                    return d
                }
                override fun advance(target: Int): Int { d = target - 1; return nextDoc() }
                override fun advanceExact(target: Int): Boolean { d = target; return target in tagSets.indices && tagSets[target].isNotEmpty() }
                override fun stringValues(): List<String> = tagSets[d]
                override fun cost(): Long = tagSets.size.toLong()
            }
        }
    }

    private class SingleTermTerms(term: String, postings: List<Int>) : MapTerms(mapOf(term to postings), postings.size)

    private open class MapTerms(inverted: Map<String, List<Int>>, private val docsCount: Int) : Terms() {
        private val entries = inverted.entries.sortedBy { it.key }
        override fun size(): Long = entries.size.toLong()
        override fun docCount(): Int = docsCount
        override fun sumTotalTermFreq(): Long = entries.sumOf { it.value.size.toLong() }
        override fun iterator(): TermsEnum = object : TermsEnum() {
            private var idx = -1
            override fun next(): String? = if (++idx < entries.size) entries[idx].key else null
            override fun seekCeil(term: String): SeekStatus {
                val p = entries.indexOfFirst { it.key >= term }
                return when {
                    p < 0 -> { idx = entries.size; SeekStatus.END }
                    entries[p].key == term -> { idx = p; SeekStatus.FOUND }
                    else -> { idx = p; SeekStatus.NOT_FOUND }
                }
            }
            override fun term(): String = entries[idx].key
            override fun docFreq(): Int = entries[idx].value.size
            override fun totalTermFreq(): Long = docFreq().toLong()
            override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                private val docs = entries[idx].value
                private var pIdx = -1
                override fun docID(): Int = if (pIdx in docs.indices) docs[pIdx] else if (pIdx >= docs.size) NO_MORE_DOCS else -1
                override fun nextDoc(): Int = if (++pIdx < docs.size) docs[pIdx] else NO_MORE_DOCS
                override fun advance(target: Int): Int {
                    while (true) {
                        val d = nextDoc()
                        if (d == NO_MORE_DOCS || d >= target) return d
                    }
                }
                override fun cost(): Long = docs.size.toLong()
                override fun freq(): Int = 1
                override fun nextPosition(): Int = -1
                override fun startOffset(): Int = -1
                override fun endOffset(): Int = -1
            }
        }
    }
}
