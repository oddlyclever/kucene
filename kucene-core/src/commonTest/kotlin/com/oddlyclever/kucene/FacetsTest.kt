package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class FacetsTest {

    @Test
    fun longAndDoubleRangeBoundsAndCounts() {
        val index = InMemoryIndex().apply {
            addDocument(Document(listOf(TextField("title", "item"), NumericDocValuesField("price", 10L), DoubleDocValuesField("rating", 1.5))))
            addDocument(Document(listOf(TextField("title", "item"), NumericDocValuesField("price", 20L), DoubleDocValuesField("rating", 2.0))))
            addDocument(Document(listOf(TextField("title", "item"), NumericDocValuesField("price", 25L), DoubleDocValuesField("rating", 4.5))))
            addDocument(Document(listOf(TextField("title", "item"), NumericDocValuesField("price", 500L), DoubleDocValuesField("rating", 5.0))))
            addDocument(Document(listOf(TextField("title", "item")))) // missing doc values
        }

        val searcher = IndexSearcher(index.asReader())
        val longCounts = LongRangeFacetCounts(
            "price",
            searcher,
            MatchAllDocsQuery,
            LongRange("under20", 0L, true, 20L, false),
            LongRange("20to30", 20L, true, 30L, true),
            LongRange("allLow", 0L, true, 50L, true),
        )
        val allLong = longCounts.allChildren("price")
        assertEquals(3, allLong.value) // doc 3 (500) matched no range, doc 4 missing
        assertEquals(
            listOf(
                LabelAndValue("under20", 1),
                LabelAndValue("20to30", 2),
                LabelAndValue("allLow", 3),
            ),
            allLong.labelValues,
        )
        val topLong = longCounts.topChildren(2, "price")
        assertEquals(listOf(LabelAndValue("allLow", 3), LabelAndValue("20to30", 2)), topLong.labelValues)
        assertEquals(3, topLong.childCount)
        assertFailsWith<UnsupportedOperationException> { longCounts.specificValue("price", "under20") }

        val doubleCounts = DoubleRangeFacetCounts(
            "rating",
            searcher,
            MatchAllDocsQuery,
            DoubleRange("lt2", 0.0, true, 2.0, false),
            DoubleRange("2to4.5", 2.0, true, 4.5, true),
            DoubleRange("gt4.5", 4.5, false, 10.0, true),
        )
        val allDouble = doubleCounts.allChildren("rating")
        assertEquals(4, allDouble.value)
        assertEquals(
            listOf(
                LabelAndValue("lt2", 1),
                LabelAndValue("2to4.5", 2),
                LabelAndValue("gt4.5", 1),
            ),
            allDouble.labelValues,
        )

        // Impossible exclusive ranges throw
        assertFailsWith<IllegalArgumentException> { LongRange("bad", 5L, false, 5L, true) }
        assertFailsWith<IllegalArgumentException> { DoubleRange("nan", Double.NaN, true, 1.0, true) }
    }

    @Test
    fun drillDownAndDrillSidewaysMultiSegment() {
        val cfg = FacetsConfig().apply {
            setMultiValued("tag", true)
        }
        val docs = listOf(
            FacetDoc("alice book", listOf("author" to "alice", "tag" to "fiction", "format" to "ebook")),
            FacetDoc("bob book", listOf("author" to "bob", "tag" to "fiction", "format" to "print")),
            FacetDoc("alice guide", listOf("author" to "alice", "tag" to "tech", "format" to "print")),
            FacetDoc("carol book", listOf("author" to "carol", "tag" to "fiction", "format" to "ebook")),
            FacetDoc("deleted book", listOf("author" to "alice", "tag" to "fiction", "format" to "ebook")),
        )
        val reader = MultiSegmentFacetReader(docs, splitAt = 2, deletedGlobalDocs = setOf(4))
        val searcher = IndexSearcher(reader)

        // Pure drill-down: author=alice AND tag=fiction -> only doc 0 (doc 4 is deleted)
        val ddq = DrillDownQuery(cfg, TermQuery("body", "book"))
        ddq.add("author", "alice")
        ddq.add("tag", "fiction")
        val ddHits = searcher.search(ddq, 10)
        assertEquals(listOf(0), ddHits.scoreDocs.map { it.docId })
        assertTrue(searcher.explain(ddq, 0).isMatch)

        // DrillSideways on author=alice with base=MatchAllDocsQuery and tag=fiction
        val dsQ = DrillDownQuery(cfg)
        dsQ.add("author", "alice")
        dsQ.add("tag", "fiction")

        val ds = DrillSideways(searcher, cfg)
        val result = ds.search(dsQ, 10)
        assertEquals(listOf(0), result.hits.scoreDocs.map { it.docId })

        // For "author" (sideways, keeping tag=fiction): alice=1, bob=1, carol=1
        val authorFacet = result.facets.topChildren(10, "author")
        assertNotNull(authorFacet)
        assertEquals(
            listOf(LabelAndValue("alice", 1), LabelAndValue("bob", 1), LabelAndValue("carol", 1)),
            authorFacet.labelValues,
        )

        // For "tag" (sideways, keeping author=alice): fiction=1, tech=1
        val tagFacet = result.facets.topChildren(10, "tag")
        assertNotNull(tagFacet)
        assertEquals(
            listOf(LabelAndValue("fiction", 1), LabelAndValue("tech", 1)),
            tagFacet.labelValues,
        )

        // For non-drilled "format" (drill-down counts): ebook=1
        val formatFacet = result.facets.topChildren(10, "format")
        assertNotNull(formatFacet)
        assertEquals(listOf(LabelAndValue("ebook", 1)), formatFacet.labelValues)
    }

    private data class FacetDoc(
        val body: String,
        val facets: List<Pair<String, String>>,
    )

    private class MultiSegmentFacetReader(
        allDocs: List<FacetDoc>,
        splitAt: Int,
        deletedGlobalDocs: Set<Int>,
    ) : IndexReader() {
        private val leafContexts: List<LeafReaderContext> = buildList {
            val part1 = allDocs.subList(0, splitAt)
            val part2 = allDocs.subList(splitAt, allDocs.size)
            add(LeafReaderContext(SimpleFacetLeaf(part1, deletedGlobalDocs.filter { it < splitAt }.toSet()), 0, 0))
            add(LeafReaderContext(SimpleFacetLeaf(part2, deletedGlobalDocs.filter { it >= splitAt }.map { it - splitAt }.toSet()), 1, splitAt))
        }

        override fun leaves(): List<LeafReaderContext> = leafContexts

        override fun close() {}
    }

    private class SimpleFacetLeaf(
        private val docs: List<FacetDoc>,
        private val deleted: Set<Int>,
    ) : LeafReader() {
        override val maxDoc: Int = docs.size
        override val numDocs: Int = docs.size - deleted.size
        override val liveDocs: Bits? =
            if (deleted.isEmpty()) null else object : Bits {
                override val length: Int = docs.size
                override fun get(index: Int): Boolean = index !in deleted
            }
        override val fieldInfos: FieldInfos = FieldInfos(
            listOf(
                FieldInfo("body", 0, IndexOptions.DOCS, omitNorms = true),
                FieldInfo(
                    FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                    1,
                    IndexOptions.DOCS,
                    omitNorms = true,
                    docValuesType = DocValuesType.SORTED_SET,
                ),
            ),
        )

        private val bodyInverted = HashMap<String, List<Int>>().apply {
            val map = HashMap<String, MutableList<Int>>()
            docs.forEachIndexed { docId, d ->
                for (w in d.body.split(' ').filter { it.isNotEmpty() }.distinct()) {
                    map.getOrPut(w) { ArrayList() }.add(docId)
                }
            }
            putAll(map)
        }

        private val facetInverted = HashMap<String, List<Int>>().apply {
            val map = HashMap<String, MutableList<Int>>()
            docs.forEachIndexed { docId, d ->
                for ((dim, label) in d.facets) {
                    val encoded = FacetsConfig.pathToString(listOf(dim, label))
                    map.getOrPut(encoded) { ArrayList() }.add(docId)
                }
            }
            putAll(map)
        }

        private val encodedPerDoc: List<List<String>> = docs.map { d ->
            d.facets.map { (dim, label) -> FacetsConfig.pathToString(listOf(dim, label)) }.sorted()
        }

        override fun terms(field: String): Terms? = when (field) {
            "body" -> MapTerms(bodyInverted, maxDoc)
            FacetsConfig.DEFAULT_INDEX_FIELD_NAME -> MapTerms(facetInverted, maxDoc)
            else -> null
        }

        override fun norms(field: String): NumericDocValues? = null

        override fun storedFields(): StoredFields = object : StoredFields {
            override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
        }

        override fun close() {}

        override fun sortedSetDocValues(field: String): SortedSetDocValues? {
            if (field != FacetsConfig.DEFAULT_INDEX_FIELD_NAME) return null
            return object : SortedSetDocValues() {
                private var doc = -1
                override fun docID(): Int = doc
                override fun nextDoc(): Int {
                    doc++
                    while (doc < docs.size && encodedPerDoc[doc].isEmpty()) doc++
                    if (doc >= docs.size) doc = NO_MORE_DOCS
                    return doc
                }
                override fun advance(target: Int): Int {
                    doc = target - 1
                    return nextDoc()
                }
                override fun advanceExact(target: Int): Boolean {
                    doc = target
                    return target in docs.indices && encodedPerDoc[target].isNotEmpty()
                }
                override fun stringValues(): List<String> = encodedPerDoc[doc]
                override fun cost(): Long = docs.size.toLong()
            }
        }
    }

    private class MapTerms(
        inverted: Map<String, List<Int>>,
        private val docCountVal: Int,
    ) : Terms() {
        private val entries = inverted.entries.sortedBy { it.key }
        override fun size(): Long = entries.size.toLong()
        override fun docCount(): Int = docCountVal
        override fun sumTotalTermFreq(): Long = entries.sumOf { it.value.size.toLong() }
        override fun iterator(): TermsEnum = object : TermsEnum() {
            private var idx = -1
            override fun next(): String? {
                idx++
                return if (idx < entries.size) entries[idx].key else null
            }
            override fun seekCeil(term: String): SeekStatus {
                val pos = entries.indexOfFirst { it.key >= term }
                return when {
                    pos < 0 -> {
                        idx = entries.size
                        SeekStatus.END
                    }
                    entries[pos].key == term -> {
                        idx = pos
                        SeekStatus.FOUND
                    }
                    else -> {
                        idx = pos
                        SeekStatus.NOT_FOUND
                    }
                }
            }
            override fun term(): String = entries[idx].key
            override fun docFreq(): Int = entries[idx].value.size
            override fun totalTermFreq(): Long = docFreq().toLong()
            override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                private val postings = entries[idx].value
                private var pIdx = -1
                override fun docID(): Int = if (pIdx in postings.indices) postings[pIdx] else if (pIdx >= postings.size) NO_MORE_DOCS else -1
                override fun nextDoc(): Int {
                    pIdx++
                    return if (pIdx < postings.size) postings[pIdx] else NO_MORE_DOCS
                }
                override fun advance(target: Int): Int {
                    while (true) {
                        val d = nextDoc()
                        if (d == NO_MORE_DOCS || d >= target) return d
                    }
                }
                override fun cost(): Long = postings.size.toLong()
                override fun freq(): Int = 1
                override fun nextPosition(): Int = -1
                override fun startOffset(): Int = -1
                override fun endOffset(): Int = -1
            }
        }
    }
}
