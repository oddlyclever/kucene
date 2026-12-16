package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.Document as KuceneDocument
import com.oddlyclever.kucene.DoubleDocValuesField
import com.oddlyclever.kucene.DoubleRange as KuceneDoubleRange
import com.oddlyclever.kucene.DoubleValuesSource as KuceneDoubleValuesSource
import com.oddlyclever.kucene.FacetsCollectorManager as KuceneFacetsCollectorManager
import com.oddlyclever.kucene.FacetsConfig as KuceneFacetsConfig
import com.oddlyclever.kucene.InMemoryIndex
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.LongRange as KuceneLongRange
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MultiDoubleValuesSource as KuceneMultiDoubleValuesSource
import com.oddlyclever.kucene.MultiLongValuesSource as KuceneMultiLongValuesSource
import com.oddlyclever.kucene.NumericDocValuesField
import com.oddlyclever.kucene.RandomSamplingFacetsCollector as KuceneRandomSamplingFacetsCollector
import com.oddlyclever.kucene.Sort as KuceneSort
import com.oddlyclever.kucene.SortedSetDocValuesField
import com.oddlyclever.kucene.StringField as KuceneStringField
import com.oddlyclever.kucene.store.MMapDirectory
import com.oddlyclever.kucene.store.index.TaxonomyReader as KuceneTaxonomyReader
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField as LuceneDoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetField
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetsCollectorManager as LuceneFacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.MultiDoubleValuesSource as LuceneMultiDoubleValuesSource
import org.apache.lucene.facet.MultiLongValuesSource as LuceneMultiLongValuesSource
import org.apache.lucene.facet.RandomSamplingFacetsCollector as LuceneRandomSamplingFacetsCollector
import org.apache.lucene.facet.range.DoubleRange as LuceneRangeDoubleRange
import org.apache.lucene.facet.range.LongRange as LuceneRangeLongRange
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField
import org.apache.lucene.facet.taxonomy.AssociationAggregationFunction as LuceneAssociationAggregationFunction
import org.apache.lucene.facet.taxonomy.FastTaxonomyFacetCounts as LuceneFastTaxonomyFacetCounts
import org.apache.lucene.facet.taxonomy.FloatAssociationFacetField as LuceneFloatAssociationFacetField
import org.apache.lucene.facet.taxonomy.IntAssociationFacetField as LuceneIntAssociationFacetField
import org.apache.lucene.facet.taxonomy.PrintTaxonomyStats as LucenePrintTaxonomyStats
import org.apache.lucene.facet.taxonomy.TaxonomyFacetFloatAssociations as LuceneTaxonomyFacetFloatAssociations
import org.apache.lucene.facet.taxonomy.TaxonomyFacetIntAssociations as LuceneTaxonomyFacetIntAssociations
import org.apache.lucene.facet.taxonomy.TaxonomyReader as LuceneTaxonomyReader
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyReader as LuceneDirectoryTaxonomyReader
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter as LuceneDirectoryTaxonomyWriter
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.search.DoubleValuesSource as LuceneDoubleValuesSource
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.FSDirectory
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LuceneFacetGapParityTest {

    private fun normalize(res: LuceneFacetResult): Pair<String, Pair<Int, List<LabelAndValue>>> =
        res.dim to (res.value.toInt() to res.labelValues.map { LabelAndValue(it.label, it.value.toInt()) })

    private fun normalize(res: FacetResult): Pair<String, Pair<Int, List<LabelAndValue>>> =
        res.dim to (res.value to res.labelValues)

    @Test
    fun taxonomyGetTopDimsBulkPrintStatsAndOpenIfChangedMatchLucene() {
        val indexDir = Files.createTempDirectory("kucene-facet-gap-idx")
        val taxoDir = Files.createTempDirectory("kucene-facet-gap-taxo")
        try {
            val lCfg = LuceneFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
                setIndexFieldName("score_int", "assoc_int")
                setIndexFieldName("weight_flt", "assoc_flt")
            }
            val kCfg = TaxonomyFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
                setIndexFieldName("score_int", "assoc_int")
                setIndexFieldName("weight_flt", "assoc_flt")
            }

            FSDirectory.open(indexDir).use { lIdxFs ->
                FSDirectory.open(taxoDir).use { lTaxoFs ->
                    LuceneDirectoryTaxonomyWriter(lTaxoFs).use { lTw ->
                        IndexWriter(lIdxFs, IndexWriterConfig(StandardAnalyzer())).use { lIw ->
                            fun addDoc(id: String, author: String, tags: List<String>, date: Array<String>, s: Int, w: Float) {
                                val d = Document()
                                d.add(StringField("id", id, Field.Store.YES))
                                d.add(FacetField("author", author))
                                for (t in tags) d.add(FacetField("tag", t))
                                d.add(FacetField("date", *date))
                                d.add(LuceneIntAssociationFacetField(s, "score_int", "team"))
                                d.add(LuceneFloatAssociationFacetField(w, "weight_flt", "team"))
                                lIw.addDocument(lCfg.build(lTw, d))
                            }
                            addDoc("1", "alice", listOf("kmp", "search"), arrayOf("2026", "04"), 10, 1.5f)
                            addDoc("2", "bob", listOf("kmp"), arrayOf("2026", "05"), 25, 2.5f)
                            addDoc("3", "alice", listOf("kmp", "facets"), arrayOf("2025", "12"), 15, 3.0f)
                            lIw.commit()
                        }
                        lTw.setLiveCommitData(mapOf("v" to "1").entries)
                        lTw.commit()
                    }
                }
            }

            // Initial readers open and compare getTopDims, bulk lookups, children, printStats
            val kIdxDir = MMapDirectory(indexDir)
            val kTaxoDir = MMapDirectory(taxoDir)
            Lucene10IndexReader.open(kIdxDir).use { kIr ->
                DirectoryTaxonomyReader.open(kTaxoDir).use { kTr ->
                    FSDirectory.open(indexDir).use { lIdxFs ->
                        FSDirectory.open(taxoDir).use { lTaxoFs ->
                            DirectoryReader.open(lIdxFs).use { lIr ->
                                LuceneDirectoryTaxonomyReader(lTaxoFs).use { lTr ->
                                    assertEquals(lTr.commitUserData, kTr.getCommitUserData())
                                    assertNull(LuceneTaxonomyReader.openIfChanged(lTr))
                                    assertNull(KuceneTaxonomyReader.openIfChanged(kTr))

                                    val paths = listOf(listOf("author", "alice"), listOf("tag", "kmp"), listOf("date", "2026"))
                                    val lOrds = lTr.getBulkOrdinals(*paths.map { org.apache.lucene.facet.taxonomy.FacetLabel(*it.toTypedArray()) }.toTypedArray())
                                    val kOrds = kTr.getBulkOrdinals(paths)
                                    assertContentEquals(lOrds, kOrds)

                                    val lPaths = lTr.getBulkPath(*lOrds).map { it?.components?.toList() }
                                    val kPaths = kTr.getBulkPath(kOrds)
                                    assertEquals(lPaths, kPaths)

                                    // PrintTaxonomyStats exact parity
                                    val baos = ByteArrayOutputStream()
                                    PrintStream(baos, true, StandardCharsets.UTF_8).use { ps ->
                                        LucenePrintTaxonomyStats.printStats(lTr, ps, true)
                                    }
                                    val kStats = StringBuilder()
                                    PrintTaxonomyStats.printStats(kTr, kStats, true)
                                    assertEquals(baos.toString(StandardCharsets.UTF_8), kStats.toString())

                                    // FastTaxonomyFacetCounts.getTopDims
                                    val lFc = LuceneFacetsCollectorManager.search(LuceneIndexSearcher(lIr), LuceneMatchAllDocsQuery(), 10, LuceneFacetsCollectorManager()).facetsCollector()
                                    val lFast = LuceneFastTaxonomyFacetCounts(lTr, lCfg, lFc)
                                    val kFast = FastTaxonomyFacetCounts(kIr, kTr, kCfg)
                                    assertEquals(lFast.getTopDims(2, 3).map(::normalize), kFast.getTopDims(2, 3).map(::normalize))

                                    // Association getTopDims
                                    val lInt = LuceneTaxonomyFacetIntAssociations("assoc_int", lTr, lCfg, lFc, LuceneAssociationAggregationFunction.SUM)
                                    val kInt = TaxonomyFacetIntAssociations(kIr, kTr, kCfg, AssociationAggregationFunction.SUM, indexFieldName = "assoc_int")
                                    assertEquals(lInt.getTopDims(2, 2).map(::normalize), kInt.getTopDims(2, 2).map(::normalize))

                                    val lFlt = LuceneTaxonomyFacetFloatAssociations("assoc_flt", lTr, lCfg, lFc, LuceneAssociationAggregationFunction.SUM)
                                    val kFlt = TaxonomyFacetFloatAssociations(kIr, kTr, kCfg, AssociationAggregationFunction.SUM, indexFieldName = "assoc_flt")
                                    assertEquals(lFlt.getTopDims(2, 2).map { it.dim to it.value.toFloat() }, kFlt.getTopDims(2, 2).map { it.dim to it.value })
                                }
                            }
                        }
                    }

                    // Append new taxonomy commit & verify openIfChanged
                    FSDirectory.open(taxoDir).use { lTaxoFs ->
                        LuceneDirectoryTaxonomyWriter(lTaxoFs).use { lTw ->
                            lTw.addCategory(org.apache.lucene.facet.taxonomy.FacetLabel("author", "carol"))
                            lTw.setLiveCommitData(mapOf("v" to "2").entries)
                            lTw.commit()
                        }
                        LuceneDirectoryTaxonomyReader(lTaxoFs).use { lTrFresh ->
                            val kTrUpdated = KuceneTaxonomyReader.openIfChanged(kTr)
                            assertNotNull(kTrUpdated)
                            kTrUpdated.use { updated ->
                                assertEquals(lTrFresh.size, updated.size)
                                assertEquals(lTrFresh.commitUserData, updated.getCommitUserData())
                            }
                        }
                    }
                }
            }
        } finally {
            taxoDir.toFile().deleteRecursively()
            indexDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun drillDownTermsIndexingRangesCollectorsAndSamplerMatchLucene() {
        // 1. DrillDownTermsIndexing parity
        val lDoc = Document().apply {
            add(SortedSetDocValuesFacetField("loc", "us"))
        }
        val lCfg = LuceneFacetsConfig().apply {
            setDrillDownTermsIndexing("loc", LuceneFacetsConfig.DrillDownTermsIndexing.DIMENSION_AND_FULL_PATH)
        }
        val builtLDoc = lCfg.build(lDoc)
        assertEquals(LuceneFacetsConfig.DrillDownTermsIndexing.DIMENSION_AND_FULL_PATH, lCfg.getDimConfig("loc").drillDownTermsIndexing)
        assertEquals(setOf("loc", "loc\u001fus"), builtLDoc.getFields(LuceneFacetsConfig.DEFAULT_INDEX_FIELD_NAME).mapNotNull { it.stringValue() }.toSet())
        val kCfg = KuceneFacetsConfig().apply {
            setHierarchical("loc", true)
            setDrillDownTermsIndexing("loc", KuceneFacetsConfig.DrillDownTermsIndexing.DIMENSION_AND_FULL_PATH)
        }
        val kDoc = kCfg.build(
            KuceneDocument(
                listOf(
                    SortedSetDocValuesField(
                        KuceneFacetsConfig.DEFAULT_INDEX_FIELD_NAME,
                        KuceneFacetsConfig.pathToString(listOf("loc", "us", "ca")),
                    ),
                ),
            ),
        )
        val kTerms = kDoc.fields.filterIsInstance<KuceneStringField>().map { it.value }
        assertEquals(listOf("loc", KuceneFacetsConfig.pathToString(listOf("loc", "us", "ca"))), kTerms)
        assertEquals(
            lCfg.getDimConfig("loc").drillDownTermsIndexing.name,
            kCfg.getDrillDownTermsIndexing("loc").name,
        )

        // 2. Range getQuery, FacetsCollectorManager.search/searchAfter, MatchingDocs.bits, RandomSamplingFacetsCollector
        ByteBuffersDirectory().use { lDir ->
            val kIdx = InMemoryIndex()
            IndexWriter(lDir, IndexWriterConfig(StandardAnalyzer())).use { lIw ->
                for (i in 1..20) {
                    val price = (i * 10).toLong()
                    val rating = i * 0.25
                    val d = Document().apply {
                        add(StringField("id", i.toString(), Field.Store.YES))
                        add(LuceneNumericDocValuesField("price", price))
                        add(LuceneDoubleDocValuesField("rating", rating))
                    }
                    lIw.addDocument(d)
                    kIdx.addDocument(
                        KuceneDocument(
                            listOf(
                                KuceneStringField("id", i.toString(), stored = true),
                                NumericDocValuesField("price", price),
                                DoubleDocValuesField("rating", rating),
                            ),
                        ),
                    )
                }
                lIw.commit()
            }

            DirectoryReader.open(lDir).use { lIr ->
                val lSearcher = LuceneIndexSearcher(lIr)
                val kSearcher = KuceneIndexSearcher(kIdx.asReader())

                // LongRange.getQuery & DoubleRange.getQuery + MultiValuesSource conversions
                val lLongRange = LuceneRangeLongRange("mid", 50L, true, 150L, false)
                val kLongRange = KuceneLongRange("mid", 50L, true, 150L, false)
                val lDoubleRange = LuceneRangeDoubleRange("hi", 2.0, true, 4.5, true)
                val kDoubleRange = KuceneDoubleRange("hi", 2.0, true, 4.5, true)

                assertEquals(
                    lSearcher.count(lLongRange.getQuery(LuceneMatchAllDocsQuery(), LuceneMultiLongValuesSource.fromLongField("price"))),
                    kSearcher.count(kLongRange.getQuery(MatchAllDocsQuery, KuceneMultiLongValuesSource.fromLongField("price"))),
                )
                assertEquals(
                    lSearcher.count(lDoubleRange.getQuery(LuceneMatchAllDocsQuery(), LuceneMultiDoubleValuesSource.fromDoubleField("rating"))),
                    kSearcher.count(kDoubleRange.getQuery(MatchAllDocsQuery, KuceneMultiDoubleValuesSource.fromDoubleField("rating"))),
                )
                assertEquals(
                    lSearcher.count(lDoubleRange.getQuery(LuceneMatchAllDocsQuery(), LuceneDoubleValuesSource.fromDoubleField("rating"))),
                    kSearcher.count(kDoubleRange.getQuery(MatchAllDocsQuery, KuceneDoubleValuesSource.fromDoubleField("rating"))),
                )

                // FacetsCollectorManager.search & searchAfter
                val lFcm = LuceneFacetsCollectorManager()
                val lRes1 = LuceneFacetsCollectorManager.search(lSearcher, LuceneMatchAllDocsQuery(), 8, LuceneSort.INDEXORDER, lFcm)
                val kRes1 = KuceneFacetsCollectorManager.search(kSearcher, MatchAllDocsQuery, 8, KuceneSort.INDEXORDER)
                assertEquals(lRes1.topDocs().scoreDocs.size, kRes1.topDocs.scoreDocs.size)
                val lBitsCount = lRes1.facetsCollector().matchingDocs.sumOf { md ->
                    val disi = md.bits.iterator()
                    var count = 0
                    while (disi.nextDoc() != org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS) count++
                    count
                }
                assertEquals(lBitsCount, kRes1.facetsCollector.getMatchingDocs().sumOf { it.bits.cardinality() })

                val lRes2 = LuceneFacetsCollectorManager.searchAfter(lSearcher, lRes1.topDocs().scoreDocs.last(), LuceneMatchAllDocsQuery(), 5, LuceneSort.INDEXORDER, lFcm)
                val kRes2 = KuceneFacetsCollectorManager.searchAfter(kSearcher, kRes1.topDocs.scoreDocs.last(), MatchAllDocsQuery, 5, KuceneSort.INDEXORDER)
                assertEquals(
                    lRes2.topDocs().scoreDocs.map { it.doc },
                    kRes2.topDocs.scoreDocs.map { it.docId },
                )

                // RandomSamplingFacetsCollector exact seed deterministic sample match
                val lSampler = LuceneRandomSamplingFacetsCollector(6, 777L)
                lSearcher.search(LuceneMatchAllDocsQuery(), lSampler)
                val kSampler = KuceneRandomSamplingFacetsCollector(6, 777L)
                kSearcher.search(MatchAllDocsQuery, kSampler)
                assertEquals(lSampler.matchingDocs.sumOf { it.totalHits }, kSampler.getMatchingDocs().sumOf { it.totalHits })
                val lSampledIds = lSampler.matchingDocs.flatMap { md ->
                    val ids = ArrayList<Int>()
                    val disi = md.bits.iterator()
                    while (true) {
                        val d = disi.nextDoc()
                        if (d == org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS) break
                        ids.add(md.context.docBase + d)
                    }
                    ids
                }
                val kSampledIds = kSampler.getMatchingDocs().flatMap { md -> md.docs.map { md.context.docBase + it } }
                assertEquals(lSampledIds, kSampledIds)
            }
        }
    }
}
