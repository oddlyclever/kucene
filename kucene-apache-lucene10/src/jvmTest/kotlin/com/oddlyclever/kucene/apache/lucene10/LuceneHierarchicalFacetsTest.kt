package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetsConfig
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.sortedset.DefaultSortedSetDocValuesReaderState
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetCounts
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.search.IndexSearcher
import org.apache.lucene.search.TermQuery
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class LuceneHierarchicalFacetsTest {
    private fun assertSameResult(
        expected: org.apache.lucene.facet.FacetResult?,
        actual: FacetResult?,
        label: String,
    ) {
        if (expected == null) {
            assertEquals(null, actual, "$label expected null")
            return
        }
        assertEquals(expected.dim, actual?.dim, "$label dim")
        assertEquals(expected.path.toList(), actual?.path, "$label path")
        assertEquals(expected.value.toInt(), actual?.value, "$label value")
        assertEquals(expected.childCount, actual?.childCount, "$label childCount")
        assertEquals(
            expected.labelValues.map { it.label to it.value.toInt() },
            actual?.labelValues?.map { it.label to it.value },
            "$label labelValues",
        )
    }

    @Test
    fun hierarchicalAndRequireDimCountMatchLuceneAcrossLuceneAndKuceneIndexes() {
        val random = Random(42)
        val config = FacetsConfig().apply {
            setHierarchical("date", true)
            setHierarchical("category", true)
            setMultiValued("category", true)
            setMultiValued("tag", true)
            setRequireDimCount("tag", true)
            setMultiValued("rawtag", true)
        }

        val years = listOf("2023", "2024", "2025")
        val months = listOf("01", "06", "10", "12")
        val days = listOf("05", "15", "28")
        val categories = listOf(
            listOf("Books", "Fiction"),
            listOf("Books", "SciFi"),
            listOf("Books", "History\u001FModern"),
            listOf("Music", "Jazz"),
            listOf("Music", "Rock\u001EAlt"),
        )
        val tags = listOf("alpha", "beta", "gamma", "delta")
        val regions = listOf("na", "eu", "apac")

        data class Spec(
            val id: Int,
            val parity: String,
            val date: List<String>,
            val cats: List<List<String>>,
            val docTags: List<String>,
            val region: String,
        )

        val docs = List(500) { i ->
            Spec(
                id = i,
                parity = if (i % 2 == 0) "even" else "odd",
                date = listOf(
                    years[random.nextInt(years.size)],
                    months[random.nextInt(months.size)],
                    days[random.nextInt(days.size)],
                ),
                cats = List(1 + random.nextInt(2)) { categories[random.nextInt(categories.size)] },
                docTags = tags.shuffled(random).take(1 + random.nextInt(3)),
                region = regions[random.nextInt(regions.size)],
            )
        }
        val deletedIds = listOf(0, 7, 15, 100, 101, 102, 249, 499)

        // Write with Apache Lucene 10.6 across multiple segments with deletions
        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig().setMaxBufferedDocs(110)).use { w ->
            for (d in docs) {
                val ssdvDoc = Document().apply {
                    add(StringField("id", "${d.id}", Field.Store.NO))
                    add(StringField("parity", d.parity, Field.Store.NO))
                    add(SortedSetDocValuesFacetField("date", *d.date.toTypedArray()))
                    for (c in d.cats) add(SortedSetDocValuesFacetField("category", *c.toTypedArray()))
                    for (t in d.docTags) {
                        add(SortedSetDocValuesFacetField("tag", t))
                        add(SortedSetDocValuesFacetField("rawtag", t))
                    }
                    add(SortedSetDocValuesFacetField("region", d.region))
                }
                w.addDocument(config.build(ssdvDoc))
            }
            for (id in deletedIds) w.deleteDocuments(LuceneTerm("id", "$id"))
            w.commit()
        }

        // Write identically with Kucene
        val kuceneWritten = ByteArrayDirectory()
        Lucene10IndexWriter(kuceneWritten, Lucene10IndexWriterConfig(maxBufferedDocs = 110)).use { w ->
            for (d in docs) {
                w.addDocument(Lucene10Document(buildList {
                    add(IndexableField.Indexed.keyword("id", "${d.id}"))
                    add(IndexableField.Indexed.keyword("parity", d.parity))
                    addAll(SortedSetFacetCounts.facetFields("date", d.date, hierarchical = true))
                    for (c in d.cats) addAll(SortedSetFacetCounts.facetFields("category", c, hierarchical = true))
                    for (t in d.docTags) {
                        addAll(SortedSetFacetCounts.facetFields("tag", listOf(t), hierarchical = false, requireDimCount = true))
                        addAll(SortedSetFacetCounts.facetFields("rawtag", t))
                    }
                    addAll(SortedSetFacetCounts.facetFields("region", d.region))
                }))
            }
            w.deleteDocuments(*deletedIds.map { Term("id", "$it".encodeToByteArray()) }.toTypedArray())
            w.commit()
        }

        // Copy Lucene dir -> ByteArrayDirectory and Kucene dir -> ByteBuffersDirectory
        val luceneBytesDir = luceneDir.toKucene()
        val kuceneInLuceneDir = ByteBuffersDirectory().also { kuceneWritten.copyInto(it) }

        val multiValued = setOf("category", "tag", "rawtag")
        val hierarchical = setOf("date", "category")

        val queries: List<Pair<String, Array<String>>> = listOf(
            "date" to emptyArray(),
            "date" to arrayOf("2025"),
            "date" to arrayOf("2025", "10"),
            "date" to arrayOf("2025", "10", "15"),
            "date" to arrayOf("1999"),
            "category" to emptyArray(),
            "category" to arrayOf("Books"),
            "category" to arrayOf("Music"),
            "category" to arrayOf("Books", "Fiction"),
            "tag" to emptyArray(),
            "rawtag" to emptyArray(),
            "region" to emptyArray(),
        )

        DirectoryReader.open(luceneDir).use { lReader ->
            // Verify Lucene itself also reads Kucene's written hierarchical index cleanly
            DirectoryReader.open(kuceneInLuceneDir).use { kAsLuceneReader ->
                val stateL = DefaultSortedSetDocValuesReaderState(lReader, config)
                val stateKL = DefaultSortedSetDocValuesReaderState(kAsLuceneReader, config)
                val lAll = SortedSetDocValuesFacetCounts(stateL)
                val klAll = SortedSetDocValuesFacetCounts(stateKL)
                for ((dim, path) in queries) {
                    assertSameResult(lAll.getTopChildren(5, dim, *path), klAll.getTopChildren(5, dim, *path).toKucene(), "kl top $dim ${path.toList()}")
                }

                val lSearcher = IndexSearcher(lReader)
                val lEven = SortedSetDocValuesFacetCounts(
                    stateL,
                    lSearcher.search(TermQuery(LuceneTerm("parity", "even")), FacetsCollectorManager()),
                )
                val lEmpty = SortedSetDocValuesFacetCounts(
                    stateL,
                    lSearcher.search(TermQuery(LuceneTerm("parity", "none")), FacetsCollectorManager()),
                )

                for (dir in listOf(luceneBytesDir, kuceneWritten)) {
                    Lucene10IndexReader.open(dir).use { kReader ->
                        val kAll = SortedSetFacetCounts(
                            reader = kReader,
                            multiValuedDims = multiValued,
                            hierarchicalDims = hierarchical,
                        )
                        val evenDocs = kReader.termQuery("parity", "even".encodeToByteArray(), n = Int.MAX_VALUE).map { it.doc }
                        val kEven = SortedSetFacetCounts(
                            reader = kReader,
                            matchingDocs = evenDocs,
                            multiValuedDims = multiValued,
                            hierarchicalDims = hierarchical,
                        )
                        val kEmpty = SortedSetFacetCounts(
                            reader = kReader,
                            matchingDocs = emptyList(),
                            multiValuedDims = multiValued,
                            hierarchicalDims = hierarchical,
                        )

                        for ((lCounts, kCounts, tag) in listOf(
                            Triple(lAll, kAll, "all"),
                            Triple(lEven, kEven, "even"),
                            Triple(lEmpty, kEmpty, "empty"),
                        )) {
                            for ((dim, path) in queries) {
                                for (topN in listOf(1, 2, 10)) {
                                    assertSameResult(
                                        lCounts.getTopChildren(topN, dim, *path),
                                        kCounts.topChildren(topN, dim, *path),
                                        "$tag topChildren($topN, $dim, ${path.toList()})",
                                    )
                                }
                                assertSameResult(
                                    lCounts.getAllChildren(dim, *path),
                                    kCounts.allChildren(dim, *path),
                                    "$tag allChildren($dim, ${path.toList()})",
                                )
                            }

                            val expectedDims = lCounts.getAllDims(10)
                            val actualDims = kCounts.allDims(10)
                            assertEquals(expectedDims.size, actualDims.size, "$tag allDims size")
                            for (idx in expectedDims.indices) {
                                assertSameResult(expectedDims[idx], actualDims[idx], "$tag allDims[$idx]")
                            }

                            val specQueries: List<Pair<String, Array<String>>> = listOf(
                                "date" to emptyArray(),
                                "date" to arrayOf("2025"),
                                "date" to arrayOf("2025", "10", "15"),
                                "date" to arrayOf("2099"),
                                "category" to arrayOf("Books", "History\u001FModern"),
                                "region" to arrayOf("eu"),
                                "region" to arrayOf("missing"),
                            )
                            for ((dim, path) in specQueries) {
                                assertEquals(
                                    lCounts.getSpecificValue(dim, *path).toInt(),
                                    kCounts.specificValue(dim, *path),
                                    "$tag specificValue($dim, ${path.toList()})",
                                )
                            }
                        }

                        assertFailsWith<IllegalArgumentException> { kAll.topChildren(5, "region", "na") }
                        assertFailsWith<IllegalArgumentException> { kAll.allChildren("tag", "alpha") }
                        assertFailsWith<IllegalArgumentException> { kAll.specificValue("tag") }
                    }
                }
            }
        }
    }

    private fun org.apache.lucene.facet.FacetResult?.toKucene(): FacetResult? = this?.let {
        FacetResult(
            dim = it.dim,
            value = it.value.toInt(),
            childCount = it.childCount,
            labelValues = it.labelValues.map { lv -> LabelAndValue(lv.label, lv.value.toInt()) },
            path = it.path.toList(),
        )
    }
}
