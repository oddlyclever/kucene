package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DoubleRange as KuceneDoubleRange
import com.oddlyclever.kucene.DoubleRangeFacetCounts as KuceneDoubleRangeFacetCounts
import com.oddlyclever.kucene.DrillDownQuery as KuceneDrillDownQuery
import com.oddlyclever.kucene.DrillSideways as KuceneDrillSideways
import com.oddlyclever.kucene.FacetResult as KuceneFacetResult
import com.oddlyclever.kucene.FacetsConfig as KuceneFacetsConfig
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.LabelAndValue as KuceneLabelAndValue
import com.oddlyclever.kucene.LongRange as KuceneLongRange
import com.oddlyclever.kucene.LongRangeFacetCounts as KuceneLongRangeFacetCounts
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.DoublePoint
import org.apache.lucene.document.Field
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.facet.DrillDownQuery as LuceneDrillDownQuery
import org.apache.lucene.facet.DrillSideways as LuceneDrillSideways
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetsCollector
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.range.DoubleRange as LuceneDoubleRange
import org.apache.lucene.facet.range.DoubleRangeFacetCounts as LuceneDoubleRangeFacetCounts
import org.apache.lucene.facet.range.LongRange as LuceneLongRange
import org.apache.lucene.facet.range.LongRangeFacetCounts as LuceneLongRangeFacetCounts
import org.apache.lucene.facet.sortedset.DefaultSortedSetDocValuesReaderState
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneRangeAndDrillSidewaysParityTest {

    private data class ItemSpec(
        val id: String,
        val body: String,
        val price: Long?,
        val rating: Double?,
        val author: String,
        val tags: List<String>,
        val category: List<String>,
    )

    private fun buildFixtureIndex(dir: Path) {
        val luceneCfg = LuceneFacetsConfig().apply {
            setMultiValued("tag", true)
            setHierarchical("cat", true)
        }
        val items = listOf(
            ItemSpec("d0", "search guide", 10L, 1.5, "alice", listOf("java", "kotlin"), listOf("tech", "search")),
            ItemSpec("d1", "search reference", 20L, 2.0, "bob", listOf("kotlin"), listOf("tech", "database")),
            ItemSpec("d2", "cooking book", 25L, 4.5, "alice", listOf("home"), listOf("life", "food")),
            ItemSpec("d3", "search cooking", 50L, 4.5, "carol", listOf("java", "home"), listOf("tech", "search")),
            ItemSpec("d4", "search deleted", 15L, 3.0, "alice", listOf("java"), listOf("tech", "search")),
            ItemSpec("d5", "out of range search", 500L, 9.9, "bob", listOf("kotlin"), listOf("tech", "database")),
            ItemSpec("d6", "missing values search", null, null, "carol", listOf("java"), listOf("life", "craft")),
            ItemSpec("d7", "negative boundary", -5L, -0.0, "alice", listOf("home"), listOf("life", "food")),
        )

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                for ((i, item) in items.withIndex()) {
                    val doc = Document()
                    doc.add(StringField("id", item.id, Field.Store.YES))
                    doc.add(TextField("body", item.body, Field.Store.NO))
                    if (item.price != null) {
                        doc.add(NumericDocValuesField("price", item.price))
                        doc.add(LongPoint("price", item.price))
                    }
                    if (item.rating != null) {
                        doc.add(DoubleDocValuesField("rating", item.rating))
                        doc.add(DoublePoint("rating", item.rating))
                    }
                    doc.add(SortedSetDocValuesFacetField("author", item.author))
                    for (t in item.tags) {
                        doc.add(SortedSetDocValuesFacetField("tag", t))
                    }
                    doc.add(SortedSetDocValuesFacetField("cat", *item.category.toTypedArray()))
                    writer.addDocument(luceneCfg.build(doc))
                    if (i == 3) {
                        writer.commit() // Force multiple segments
                    }
                }
                writer.deleteDocuments(Term("id", "d4"))
                writer.commit()
            }
        }
    }

    private fun toLabelPairs(res: LuceneFacetResult?): Pair<Int, List<KuceneLabelAndValue>>? {
        if (res == null) return null
        return res.value.toInt() to res.labelValues.map { KuceneLabelAndValue(it.label, it.value.toInt()) }
    }

    private fun toLabelPairs(res: KuceneFacetResult?): Pair<Int, List<KuceneLabelAndValue>>? {
        if (res == null) return null
        return res.value to res.labelValues
    }

    @Test
    fun longAndDoubleRangeFacetsMatchLucene10() {
        val tempDir = Files.createTempDirectory("kucene-range-parity")
        try {
            buildFixtureIndex(tempDir)

            FSDirectory.open(tempDir).use { luceneDir ->
                DirectoryReader.open(luceneDir).use { lReader ->
                    val lSearcher = LuceneIndexSearcher(lReader)
                    Lucene10IndexReader.open(MMapDirectory(tempDir)).use { kBase ->
                        val kReader = kBase.asStoreReader()
                        val kSearcher = KuceneIndexSearcher(kReader)

                        val lFc = FacetsCollectorManager.search(lSearcher, LuceneMatchAllDocsQuery(), 10, FacetsCollectorManager()).facetsCollector()
                        val kAll = kSearcher.search(com.oddlyclever.kucene.MatchAllDocsQuery, 100).scoreDocs.map { it.docId }

                        val lLongRanges = arrayOf(
                            LuceneLongRange("negOrZero", Long.MIN_VALUE, true, 0L, true),
                            LuceneLongRange("under20", 0L, false, 20L, false),
                            LuceneLongRange("20to50incl", 20L, true, 50L, true),
                            LuceneLongRange("20to50excl", 20L, false, 50L, false),
                        )
                        val kLongRanges = listOf(
                            KuceneLongRange("negOrZero", Long.MIN_VALUE, true, 0L, true),
                            KuceneLongRange("under20", 0L, false, 20L, false),
                            KuceneLongRange("20to50incl", 20L, true, 50L, true),
                            KuceneLongRange("20to50excl", 20L, false, 50L, false),
                        )

                        val lLong = LuceneLongRangeFacetCounts("price", lFc, *lLongRanges)
                        val kLong = KuceneLongRangeFacetCounts("price", kReader, kAll, kLongRanges)
                        assertEquals(toLabelPairs(lLong.getAllChildren("price")), toLabelPairs(kLong.allChildren("price")))
                        assertEquals(toLabelPairs(lLong.getTopChildren(2, "price")), toLabelPairs(kLong.topChildren(2, "price")))

                        val lDoubleRanges = arrayOf(
                            LuceneDoubleRange("negZero", -1.0, true, 0.0, true),
                            LuceneDoubleRange("gtZeroLt2", 0.0, false, 2.0, false),
                            LuceneDoubleRange("2to4_5", 2.0, true, 4.5, true),
                            LuceneDoubleRange("gt4_5", 4.5, false, 10.0, true),
                        )
                        val kDoubleRanges = listOf(
                            KuceneDoubleRange("negZero", -1.0, true, 0.0, true),
                            KuceneDoubleRange("gtZeroLt2", 0.0, false, 2.0, false),
                            KuceneDoubleRange("2to4_5", 2.0, true, 4.5, true),
                            KuceneDoubleRange("gt4_5", 4.5, false, 10.0, true),
                        )

                        val lDouble = LuceneDoubleRangeFacetCounts("rating", lFc, *lDoubleRanges)
                        val kDouble = KuceneDoubleRangeFacetCounts("rating", kReader, kAll, kDoubleRanges)
                        assertEquals(toLabelPairs(lDouble.getAllChildren("rating")), toLabelPairs(kDouble.allChildren("rating")))
                        assertEquals(toLabelPairs(lDouble.getTopChildren(3, "rating")), toLabelPairs(kDouble.topChildren(3, "rating")))
                    }
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun drillDownAndDrillSidewaysMatchLucene10() {
        val tempDir = Files.createTempDirectory("kucene-sideways-parity")
        try {
            buildFixtureIndex(tempDir)
            val lCfg = LuceneFacetsConfig().apply {
                setMultiValued("tag", true)
                setHierarchical("cat", true)
            }
            val kCfg = KuceneFacetsConfig().apply {
                setMultiValued("tag", true)
                setHierarchical("cat", true)
            }

            FSDirectory.open(tempDir).use { luceneDir ->
                DirectoryReader.open(luceneDir).use { lReader ->
                    val lSearcher = LuceneIndexSearcher(lReader)
                    val lState = DefaultSortedSetDocValuesReaderState(lReader, lCfg)
                    val lDs = LuceneDrillSideways(lSearcher, lCfg, lState)

                    Lucene10IndexReader.open(MMapDirectory(tempDir)).use { kBase ->
                        val kReader = kBase.asStoreReader()
                        val kSearcher = KuceneIndexSearcher(kReader)
                        val kDs = KuceneDrillSideways(kSearcher, kCfg)

                        // Case 1: Base query + single dim + multi-value OR on tag
                        val lQ1 = LuceneDrillDownQuery(lCfg, LuceneTermQuery(Term("body", "search")))
                        lQ1.add("author", "alice")
                        lQ1.add("tag", "java")
                        lQ1.add("tag", "kotlin")

                        val kQ1 = KuceneDrillDownQuery(kCfg, KuceneTermQuery("body", "search"))
                        kQ1.add("author", "alice")
                        kQ1.add("tag", "java")
                        kQ1.add("tag", "kotlin")

                        val lHits1 = lSearcher.search(lQ1, 10)
                        val kHits1 = kSearcher.search(kQ1, 10)
                        assertEquals(
                            lHits1.scoreDocs.map { lSearcher.storedFields().document(it.doc).get("id") },
                            kHits1.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id") },
                        )
                        for (i in lHits1.scoreDocs.indices) {
                            assertEquals(lHits1.scoreDocs[i].score, kHits1.scoreDocs[i].score.toFloat(), 1e-5f)
                        }

                        val lRes1 = lDs.search(lQ1, 10)
                        val kRes1 = kDs.search(kQ1, 10)
                        for (dim in listOf("author", "tag", "cat")) {
                            assertEquals(
                                toLabelPairs(lRes1.facets.getTopChildren(10, dim)),
                                toLabelPairs(kRes1.facets.topChildren(10, dim)),
                                "Mismatch for dim='$dim' in case 1",
                            )
                        }
                        assertEquals(
                            lRes1.facets.getAllDims(10).map { it.dim to toLabelPairs(it) },
                            kRes1.facets.allDims(10).map { it.dim to toLabelPairs(it) },
                        )

                        // Case 2: Browsing (null baseQuery) with hierarchical drill-down on cat
                        val lQ2 = LuceneDrillDownQuery(lCfg)
                        lQ2.add("cat", "tech", "search")
                        lQ2.add("price", LongPoint.newRangeQuery("price", 0L, 40L))

                        val kQ2 = KuceneDrillDownQuery(kCfg)
                        kQ2.add("cat", "tech", "search")
                        kQ2.add("price", KuceneLongRange("0to40", 0L, true, 40L, true).toQuery("price"))

                        val lRes2 = lDs.search(lQ2, 10)
                        val kRes2 = kDs.search(kQ2, 10)
                        assertEquals(
                            lRes2.hits.scoreDocs.map { lSearcher.storedFields().document(it.doc).get("id") },
                            kRes2.hits.scoreDocs.map { kSearcher.storedDocument(it.docId).get("id") },
                        )
                        for (dim in listOf("author", "tag", "cat")) {
                            assertEquals(
                                toLabelPairs(lRes2.facets.getTopChildren(10, dim)),
                                toLabelPairs(kRes2.facets.topChildren(10, dim)),
                                "Mismatch for dim='$dim' in case 2",
                            )
                        }
                    }
                }
            }
        } finally {
            tempDir.toFile().deleteRecursively()
        }
    }
}
