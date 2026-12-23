package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.FacetResult as KuceneFacetResult
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.LabelAndValue as KuceneLabelAndValue
import com.oddlyclever.kucene.LongValueFacetCounts as KuceneLongValueFacetCounts
import com.oddlyclever.kucene.StringValueFacetCounts as KuceneStringValueFacetCounts
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.LongValueFacetCounts as LuceneLongValueFacetCounts
import org.apache.lucene.facet.StringDocValuesReaderState
import org.apache.lucene.facet.StringValueFacetCounts as LuceneStringValueFacetCounts
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneValueFacetCountsParityTest {

    private data class Item(
        val id: String,
        val cat: String,
        val code: Long?,
        val tagIds: List<Long>,
        val brand: String?,
        val labels: List<String>,
    )

    private fun buildFixtureIndex(dir: Path) {
        val items = listOf(
            // Segment 1
            Item("d0", "keep", 10L, listOf(5L, 5L, 2000L), "beta", listOf("kotlin", "café")),
            Item("d1", "keep", -7L, listOf(5L, 10L), "alpha", listOf("alpha", "kotlin")),
            Item("d2", "skip", 10L, listOf(2000L), "gamma", listOf("naïve", "skip_only")),
            Item("d3", "del", 99L, listOf(99L), "deleted_brand", listOf("deleted_only")),
            // Segment 2
            Item("d4", "keep", 5000L, listOf(5L, 10L, 5000L), "alpha", listOf("alpha", "search")),
            Item("d5", "keep", 10L, listOf(-3L, 2000L), "café", listOf("beta", "café")),
            Item("d6", "keep", null, emptyList(), null, emptyList()), // missing all doc values
            Item("d7", "skip", 0L, listOf(0L), "delta", listOf("naïve")),
        )

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                for ((i, item) in items.withIndex()) {
                    val doc = Document()
                    doc.add(StringField("id", item.id, Field.Store.YES))
                    doc.add(StringField("cat", item.cat, Field.Store.NO))
                    if (item.code != null) {
                        doc.add(NumericDocValuesField("code", item.code))
                    }
                    for (t in item.tagIds) {
                        doc.add(SortedNumericDocValuesField("tagIds", t))
                    }
                    if (item.brand != null) {
                        doc.add(SortedDocValuesField("brand", BytesRef(item.brand)))
                    }
                    for (lbl in item.labels) {
                        doc.add(SortedSetDocValuesField("labels", BytesRef(lbl)))
                    }
                    writer.addDocument(doc)
                    if (i == 3) {
                        writer.commit() // Force multiple segments
                    }
                }
                writer.deleteDocuments(Term("id", "d3"))
                writer.commit()
            }
        }
    }

    private fun toPair(res: LuceneFacetResult): Pair<Int, List<KuceneLabelAndValue>> =
        res.value.toInt() to res.labelValues.map { KuceneLabelAndValue(it.label, it.value.toInt()) }

    private fun toPair(res: KuceneFacetResult): Pair<Int, List<KuceneLabelAndValue>> =
        res.value to res.labelValues

    @Test
    fun longAndStringValueFacetCountsMatchLucene10() {
        val tempDir = Files.createTempDirectory("kucene-value-facet-parity")
        try {
            buildFixtureIndex(tempDir)

            FSDirectory.open(tempDir).use { luceneDir ->
                DirectoryReader.open(luceneDir).use { lReader ->
                    val lSearcher = LuceneIndexSearcher(lReader)
                    Lucene10IndexReader.open(MMapDirectory(tempDir)).use { kBase ->
                        val kReader = kBase.asStoreReader()
                        val kSearcher = KuceneIndexSearcher(kReader)

                        // --- LongValueFacetCounts (all docs) ---
                        val lAllCode = LuceneLongValueFacetCounts("code", lReader)
                        val kAllCode = KuceneLongValueFacetCounts("code", kReader)
                        assertEquals(toPair(lAllCode.getTopChildren(10, "code")), toPair(kAllCode.topChildren(10, "code")))
                        assertEquals(toPair(lAllCode.allChildrenSortByValue), toPair(kAllCode.allChildrenSortByValue()))
                        assertEquals(lAllCode.getAllDims(3).map(::toPair), kAllCode.allDims(3).map(::toPair))

                        val lAllTags = LuceneLongValueFacetCounts("tagIds", lReader)
                        val kAllTags = KuceneLongValueFacetCounts("tagIds", kReader)
                        assertEquals(toPair(lAllTags.getTopChildren(10, "tagIds")), toPair(kAllTags.topChildren(10, "tagIds")))
                        assertEquals(toPair(lAllTags.allChildrenSortByValue), toPair(kAllTags.allChildrenSortByValue()))

                        // --- LongValueFacetCounts (filtered query) ---
                        val lKeepFc = FacetsCollectorManager.search(
                            lSearcher,
                            LuceneTermQuery(Term("cat", "keep")),
                            10,
                            FacetsCollectorManager(),
                        ).facetsCollector()
                        val lKeepCode = LuceneLongValueFacetCounts("code", lKeepFc)
                        val kKeepCode = KuceneLongValueFacetCounts("code", kSearcher, KuceneTermQuery("cat", "keep"))
                        assertEquals(toPair(lKeepCode.getTopChildren(10, "code")), toPair(kKeepCode.topChildren(10, "code")))
                        assertEquals(toPair(lKeepCode.allChildrenSortByValue), toPair(kKeepCode.allChildrenSortByValue()))

                        val lKeepTags = LuceneLongValueFacetCounts("tagIds", lKeepFc)
                        val kKeepTags = KuceneLongValueFacetCounts("tagIds", kSearcher, KuceneTermQuery("cat", "keep"))
                        assertEquals(toPair(lKeepTags.getTopChildren(10, "tagIds")), toPair(kKeepTags.topChildren(10, "tagIds")))
                        assertEquals(toPair(lKeepTags.allChildrenSortByValue), toPair(kKeepTags.allChildrenSortByValue()))

                        // --- StringValueFacetCounts (single-valued SortedDocValues, all docs + filtered) ---
                        val brandState = StringDocValuesReaderState(lReader, "brand")
                        val lAllBrand = LuceneStringValueFacetCounts(brandState)
                        val kAllBrand = KuceneStringValueFacetCounts("brand", kReader)
                        assertEquals(toPair(lAllBrand.getTopChildren(10, "brand")), toPair(kAllBrand.topChildren(10, "brand")))
                        assertEquals(toPair(lAllBrand.getAllChildren("brand")), toPair(kAllBrand.allChildren("brand")))
                        assertEquals(lAllBrand.getAllDims(3).map(::toPair), kAllBrand.allDims(3).map(::toPair))
                        for (probe in listOf("alpha", "café", "deleted_brand", "unknown_brand")) {
                            assertEquals(
                                lAllBrand.getSpecificValue("brand", probe).toInt(),
                                kAllBrand.specificValue("brand", probe),
                                "Mismatch specificValue for brand=$probe",
                            )
                        }

                        val lKeepBrand = LuceneStringValueFacetCounts(brandState, lKeepFc)
                        val kKeepBrand = KuceneStringValueFacetCounts("brand", kSearcher, KuceneTermQuery("cat", "keep"))
                        assertEquals(toPair(lKeepBrand.getTopChildren(10, "brand")), toPair(kKeepBrand.topChildren(10, "brand")))
                        for (probe in listOf("alpha", "gamma", "deleted_brand", "unknown_brand")) {
                            assertEquals(
                                lKeepBrand.getSpecificValue("brand", probe).toInt(),
                                kKeepBrand.specificValue("brand", probe),
                                "Mismatch filtered specificValue for brand=$probe",
                            )
                        }

                        // --- StringValueFacetCounts (multi-valued SortedSetDocValues, all docs + filtered) ---
                        val labelsState = StringDocValuesReaderState(lReader, "labels")
                        val lAllLabels = LuceneStringValueFacetCounts(labelsState)
                        val kAllLabels = KuceneStringValueFacetCounts("labels", kReader)
                        assertEquals(toPair(lAllLabels.getTopChildren(10, "labels")), toPair(kAllLabels.topChildren(10, "labels")))
                        assertEquals(toPair(lAllLabels.getAllChildren("labels")), toPair(kAllLabels.allChildren("labels")))

                        val lKeepLabels = LuceneStringValueFacetCounts(labelsState, lKeepFc)
                        val kKeepLabels = KuceneStringValueFacetCounts("labels", kSearcher, KuceneTermQuery("cat", "keep"))
                        assertEquals(toPair(lKeepLabels.getTopChildren(10, "labels")), toPair(kKeepLabels.topChildren(10, "labels")))
                        for (probe in listOf("kotlin", "café", "naïve", "skip_only", "deleted_only", "nonexistent")) {
                            assertEquals(
                                lKeepLabels.getSpecificValue("labels", probe).toInt(),
                                kKeepLabels.specificValue("labels", probe),
                                "Mismatch filtered specificValue for label=$probe",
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
