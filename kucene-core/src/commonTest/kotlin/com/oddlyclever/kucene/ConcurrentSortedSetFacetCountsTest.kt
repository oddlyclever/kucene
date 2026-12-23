package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FilterLeafReader
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class ConcurrentSortedSetFacetCountsTest {

    private fun makeSegment(
        docs: List<Pair<String, List<Pair<String, List<String>>>>>,
        config: FacetsConfig,
        deletedLocal: Set<Int> = emptySet(),
    ): LeafReader {
        val idx = InMemoryIndex()
        for ((tag, facets) in docs) {
            val fields = ArrayList<Field>()
            fields.add(StringField("tag", tag, stored = true))
            val addedMultiDims = HashSet<String>()
            for ((dim, path) in facets) {
                if (config.isHierarchical(dim)) {
                    for (len in 1..path.size + 1) {
                        val prefix = buildList(len) {
                            add(dim)
                            addAll(path.take(len - 1))
                        }
                        fields.add(
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(prefix),
                            ),
                        )
                    }
                } else {
                    if (config.isMultiValued(dim) && config.isRequireDimCount(dim) && addedMultiDims.add(dim)) {
                        fields.add(
                            SortedSetDocValuesField(
                                FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                                FacetsConfig.pathToString(listOf(dim)),
                            ),
                        )
                    }
                    fields.add(
                        SortedSetDocValuesField(
                            FacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                            FacetsConfig.pathToString(listOf(dim) + path),
                        ),
                    )
                }
            }
            idx.addDocument(Document(fields))
        }
        val baseLeaf = idx.asReader().leaves().single().reader
        if (deletedLocal.isEmpty()) return baseLeaf
        return object : FilterLeafReader(baseLeaf) {
            override val numDocs: Int get() = maxDoc - deletedLocal.size
            override val liveDocs: Bits = object : Bits {
                override fun get(index: Int): Boolean = index !in deletedLocal
                override val length: Int get() = maxDoc
            }
        }
    }

    @Test
    fun concurrentBrowseAndFilteredMatchSequentialAcrossSegments() {
        val cfg = FacetsConfig().apply {
            setHierarchical("cat", true)
            setMultiValued("author", true)
            setRequireDimCount("author", true)
        }

        val seg0 = makeSegment(
            docs = listOf(
                "match" to listOf("cat" to listOf("a", "b"), "author" to listOf("alice"), "author" to listOf("bob")),
                "skip" to listOf("cat" to listOf("a", "c"), "author" to listOf("charlie")),
            ),
            config = cfg,
            deletedLocal = setOf(1),
        )
        val seg1 = makeSegment(
            docs = listOf(
                "match" to listOf("cat" to listOf("a", "b"), "author" to listOf("bob")),
                "other" to listOf("cat" to listOf("x"), "author" to listOf("alice")),
            ),
            config = cfg,
        )

        val reader = object : IndexReader() {
            private val contexts = listOf(
                LeafReaderContext(reader = seg0, ord = 0, docBase = 0),
                LeafReaderContext(reader = seg1, ord = 1, docBase = seg0.maxDoc),
            )
            override fun leaves(): List<LeafReaderContext> = contexts
            override fun doClose() {
                seg0.close()
                seg1.close()
            }
        }
        reader.use { r ->
            val state = DefaultSortedSetDocValuesReaderState(r, cfg)

            // Browse all with custom reverse-order dispatcher
            var taskCount = 0
            val concAll = ConcurrentSortedSetDocValuesFacetCounts(state) { tasks ->
                taskCount = tasks.size
                for (i in tasks.indices.reversed()) {
                    tasks[i]()
                }
            }
            val seqAll = SortedSetDocValuesFacetCounts(state)

            assertEquals(2, taskCount)
            assertEquals(seqAll.allDims(10), concAll.allDims(10))
            assertEquals(seqAll.allChildren("cat"), concAll.allChildren("cat"))
            assertEquals(seqAll.allChildren("cat", "a"), concAll.allChildren("cat", "a"))
            assertEquals(seqAll.specificValue("cat", "a", "b"), concAll.specificValue("cat", "a", "b"))
            assertEquals(2, concAll.specificValue("cat", "a", "b"))
            assertEquals(0, concAll.specificValue("cat", "a", "c")) // deleted doc
            assertEquals(-1, concAll.specificValue("cat", "missing"))

            // Filtered search
            val searcher = IndexSearcher(r)
            val fc = FacetsCollector()
            searcher.search(TermQuery("tag", "match"), fc)
            val concFiltered = ConcurrentSortedSetDocValuesFacetCounts(state, fc)
            val seqFiltered = SortedSetDocValuesFacetCounts(state, fc)

            assertEquals(seqFiltered.allDims(10), concFiltered.allDims(10))
            val authorRes = concFiltered.topChildren(5, "author")
            assertNotNull(authorRes)
            assertEquals(2, authorRes.value) // requireDimCount=true -> 2 matching docs
            assertEquals(listOf(LabelAndValue("bob", 2), LabelAndValue("alice", 1)), authorRes.labelValues)
            assertNull(concFiltered.topChildren(5, "missing_dim"))
        }
    }
}
