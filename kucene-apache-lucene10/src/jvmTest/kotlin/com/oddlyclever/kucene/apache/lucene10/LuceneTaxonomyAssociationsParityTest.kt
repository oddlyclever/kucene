package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery as KuceneMatchAllDocsQuery
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetField
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.taxonomy.AssociationAggregationFunction as LuceneAssocAgg
import org.apache.lucene.facet.taxonomy.FloatAssociationFacetField
import org.apache.lucene.facet.taxonomy.IntAssociationFacetField
import org.apache.lucene.facet.taxonomy.PrintTaxonomyStats as LucenePrintTaxonomyStats
import org.apache.lucene.facet.taxonomy.TaxonomyFacetFloatAssociations as LuceneTaxonomyFacetFloatAssociations
import org.apache.lucene.facet.taxonomy.TaxonomyFacetIntAssociations as LuceneTaxonomyFacetIntAssociations
import org.apache.lucene.facet.taxonomy.TaxonomyFacetLabels as LuceneTaxonomyFacetLabels
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyReader as LuceneDirectoryTaxonomyReader
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter as LuceneDirectoryTaxonomyWriter
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.DoubleValuesSource
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneTaxonomyAssociationsParityTest {

    private fun normalizeInt(res: LuceneFacetResult?): Pair<Int, List<LabelAndValue>>? {
        if (res == null) return null
        return res.value.toInt() to res.labelValues.map { LabelAndValue(it.label, it.value.toInt()) }
    }

    private fun normalizeInt(res: FacetResult?): Pair<Int, List<LabelAndValue>>? {
        if (res == null) return null
        return res.value to res.labelValues
    }

    private fun normalizeFloat(res: LuceneFacetResult?): Pair<Float, List<FloatLabelAndValue>>? {
        if (res == null) return null
        return res.value.toFloat() to res.labelValues.map { FloatLabelAndValue(it.label, it.value.toFloat()) }
    }

    private fun normalizeFloat(res: FloatFacetResult?): Pair<Float, List<FloatLabelAndValue>>? {
        if (res == null) return null
        return res.value to res.labelValues
    }

    @Test
    fun luceneWrittenAssociationsLabelsAndStatsMatchKucene() {
        val indexDir = Files.createTempDirectory("kucene-assoc-idx-l2k")
        val taxoDir = Files.createTempDirectory("kucene-assoc-taxo-l2k")
        try {
            val lCfg = LuceneFacetsConfig().apply {
                setMultiValued("int_tags", true)
                setIndexFieldName("float_tags", "\$float_assoc")
                setMultiValued("float_tags", true)
                setHierarchical("date", true)
                setIndexFieldName("date", "\$ord_facets")
                setMultiValued("kw", true)
                setIndexFieldName("kw", "\$ord_facets")
            }
            val kCfg = TaxonomyFacetsConfig().apply {
                setMultiValued("int_tags", true)
                setIndexFieldName("float_tags", "\$float_assoc")
                setMultiValued("float_tags", true)
                setHierarchical("date", true)
                setIndexFieldName("date", "\$ord_facets")
                setMultiValued("kw", true)
                setIndexFieldName("kw", "\$ord_facets")
            }

            FSDirectory.open(indexDir).use { lIdxFs ->
                FSDirectory.open(taxoDir).use { lTaxoFs ->
                    IndexWriter(lIdxFs, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                        LuceneDirectoryTaxonomyWriter(lTaxoFs).use { taxoWriter ->
                            fun add(id: String, group: String, wVal: Long, vararg fields: Field) {
                                val doc = Document().apply {
                                    add(StringField("id", id, Field.Store.YES))
                                    add(StringField("grp", group, Field.Store.NO))
                                    add(NumericDocValuesField("weight", wVal))
                                    for (f in fields) add(f)
                                }
                                writer.addDocument(lCfg.build(taxoWriter, doc))
                            }

                            add(
                                "d0",
                                "alpha",
                                2L,
                                IntAssociationFacetField(3, "int_tags", "lucene"),
                                IntAssociationFacetField(2, "int_tags", "solr"),
                                FloatAssociationFacetField(0.5f, "float_tags", "x"),
                                FloatAssociationFacetField(1.5f, "float_tags", "y"),
                                FacetField("date", "2024", "05"),
                                FacetField("kw", "a"),
                                FacetField("kw", "b"),
                            )
                            add(
                                "d1",
                                "alpha",
                                5L,
                                IntAssociationFacetField(7, "int_tags", "lucene"),
                                IntAssociationFacetField(4, "int_tags", "kmp"),
                                FloatAssociationFacetField(2.5f, "float_tags", "x"),
                                FacetField("date", "2024", "06"),
                                FacetField("kw", "b"),
                            )
                            writer.commit()
                            add(
                                "d2",
                                "beta",
                                10L,
                                IntAssociationFacetField(9, "int_tags", "solr"),
                                FloatAssociationFacetField(3.0f, "float_tags", "z"),
                                FacetField("date", "2023", "12"),
                                FacetField("kw", "c"),
                            )
                            writer.commit()
                            taxoWriter.commit()
                        }
                    }

                    DirectoryReader.open(lIdxFs).use { lr ->
                        LuceneDirectoryTaxonomyReader(lTaxoFs).use { lTaxo ->
                            val ls = LuceneIndexSearcher(lr)
                            MMapDirectory(indexDir).use { kIdxStore ->
                                MMapDirectory(taxoDir).use { kTaxoStore ->
                                    Lucene10IndexReader.open(kIdxStore).use { kr ->
                                        DirectoryTaxonomyReader.open(kTaxoStore).use { kTaxo ->
                                            val ks = KuceneIndexSearcher(kr.asStoreReader())

                                            val lAllFc = ls.search(LuceneMatchAllDocsQuery(), FacetsCollectorManager())
                                            val lAlphaFc = ls.search(LuceneTermQuery(Term("grp", "alpha")), FacetsCollectorManager())
                                            val kAlphaHits = ks.search(KuceneTermQuery("grp", "alpha"), 10).scoreDocs.map { it.docId }

                                            // 1. Int associations (SUM & MAX, all & filtered)
                                            for ((lAgg, kAgg) in listOf(
                                                LuceneAssocAgg.SUM to AssociationAggregationFunction.SUM,
                                                LuceneAssocAgg.MAX to AssociationAggregationFunction.MAX,
                                            )) {
                                                val lIntAll = LuceneTaxonomyFacetIntAssociations(lTaxo, lCfg, lAllFc, lAgg)
                                                val kIntAll = TaxonomyFacetIntAssociations(kr, kTaxo, kCfg, kAgg)
                                                assertEquals(normalizeInt(lIntAll.getTopChildren(10, "int_tags")), normalizeInt(kIntAll.topChildren(10, "int_tags")))
                                                assertEquals(lIntAll.getSpecificValue("int_tags", "lucene").toInt(), kIntAll.specificValue("int_tags", "lucene"))
                                                assertEquals(lIntAll.getSpecificValue("int_tags", "none").toInt(), kIntAll.specificValue("int_tags", "none"))

                                                val lIntAlpha = LuceneTaxonomyFacetIntAssociations(lTaxo, lCfg, lAlphaFc, lAgg)
                                                val kIntAlpha = TaxonomyFacetIntAssociations(kr, kTaxo, kCfg, kAgg, kAlphaHits)
                                                assertEquals(normalizeInt(lIntAlpha.getTopChildren(10, "int_tags")), normalizeInt(kIntAlpha.topChildren(10, "int_tags")))
                                            }

                                            // 2. Float associations (binary doc values & DoubleValuesSource)
                                            for ((lAgg, kAgg) in listOf(
                                                LuceneAssocAgg.SUM to AssociationAggregationFunction.SUM,
                                                LuceneAssocAgg.MAX to AssociationAggregationFunction.MAX,
                                            )) {
                                                val lFloatBin = LuceneTaxonomyFacetFloatAssociations("\$float_assoc", lTaxo, lCfg, lAllFc, lAgg)
                                                val kFloatBin = TaxonomyFacetFloatAssociations(kr, kTaxo, kCfg, kAgg, indexFieldName = "\$float_assoc")
                                                assertEquals(normalizeFloat(lFloatBin.getTopChildren(10, "float_tags")), normalizeFloat(kFloatBin.topChildren(10, "float_tags")))
                                                assertEquals(lFloatBin.getSpecificValue("float_tags", "x").toFloat(), kFloatBin.specificValue("float_tags", "x"))

                                                val lFloatVs = LuceneTaxonomyFacetFloatAssociations(
                                                    "\$ord_facets",
                                                    lTaxo,
                                                    lCfg,
                                                    lAlphaFc,
                                                    lAgg,
                                                    DoubleValuesSource.fromLongField("weight"),
                                                )
                                                val kWeights = mapOf(0 to 2f, 1 to 5f, 2 to 10f)
                                                val kFloatVs = TaxonomyFacetFloatAssociations.fromValuesSource(
                                                    reader = kr,
                                                    taxoReader = kTaxo,
                                                    config = kCfg,
                                                    aggregationFunction = kAgg,
                                                    matchingDocs = kAlphaHits,
                                                    indexFieldName = "\$ord_facets",
                                                ) { doc -> kWeights[doc] }
                                                assertEquals(normalizeFloat(lFloatVs.getTopChildren(10, "date")), normalizeFloat(kFloatVs.topChildren(10, "date")))
                                                assertEquals(normalizeFloat(lFloatVs.getTopChildren(10, "date", "2024")), normalizeFloat(kFloatVs.topChildren(10, "date", "2024")))
                                                assertEquals(lFloatVs.getSpecificValue("date", "2024").toFloat(), kFloatVs.specificValue("date", "2024"))
                                                assertEquals(normalizeFloat(lFloatVs.getTopChildren(10, "kw")), normalizeFloat(kFloatVs.topChildren(10, "kw")))
                                            }

                                            // 3. TaxonomyFacetLabels parity per leaf + per dim
                                            val lLabels = LuceneTaxonomyFacetLabels(lTaxo, "\$ord_facets")
                                            val kLabels = TaxonomyFacetLabels(kTaxo, "\$ord_facets")
                                            for (segIdx in lr.leaves().indices) {
                                                val lLeaf = lr.leaves()[segIdx]
                                                val kSeg = kr.segments[segIdx]
                                                val lrReader = lLabels.getFacetLabelReader(lLeaf)
                                                val krReader = kLabels.facetLabelReader(kSeg)
                                                for (doc in 0 until lLeaf.reader().maxDoc()) {
                                                    val eList = ArrayList<List<String>>()
                                                    while (true) {
                                                        val lbl = lrReader.nextFacetLabel(doc) ?: break
                                                        eList.add(lbl.components.toList())
                                                    }
                                                    val gList = ArrayList<List<String>>()
                                                    while (true) {
                                                        gList.add(krReader.nextFacetLabel(doc) ?: break)
                                                    }
                                                    assertEquals(eList, gList, "labels seg=$segIdx doc=$doc")
                                                }
                                            }
                                            assertEquals(listOf(listOf("kw", "a"), listOf("kw", "b")), kLabels.labelsForDoc(kr, 0, "kw"))

                                            // 4. PrintTaxonomyStats parity
                                            for (printTree in listOf(false, true)) {
                                                val baos = ByteArrayOutputStream()
                                                LucenePrintTaxonomyStats.printStats(lTaxo, PrintStream(baos, true, StandardCharsets.UTF_8), printTree)
                                                val expectedStats = baos.toString(StandardCharsets.UTF_8)
                                                assertEquals(expectedStats, PrintTaxonomyStats.formatStats(kTaxo, printTree))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            indexDir.toFile().deleteRecursively()
            taxoDir.toFile().deleteRecursively()
        }
    }

    @Test
    fun kuceneWrittenAssociationsReadByLucene10() {
        val indexDir = Files.createTempDirectory("kucene-assoc-idx-k2l")
        val taxoDir = Files.createTempDirectory("kucene-assoc-taxo-k2l")
        try {
            val kCfg = TaxonomyFacetsConfig().apply {
                setMultiValued("int_tags", true)
                setIndexFieldName("float_tags", "\$float_assoc")
                setMultiValued("float_tags", true)
            }
            val lCfg = LuceneFacetsConfig().apply {
                setMultiValued("int_tags", true)
                setIndexFieldName("float_tags", "\$float_assoc")
                setMultiValued("float_tags", true)
            }

            MMapDirectory(indexDir).use { kIdxStore ->
                MMapDirectory(taxoDir).use { kTaxoStore ->
                    DirectoryTaxonomyWriter(kTaxoStore).use { taxoWriter ->
                        Lucene10IndexWriter(kIdxStore).use { writer ->
                            fun add(id: String, ints: List<IntAssociationFacetFieldSpec>, floats: List<FloatAssociationFacetFieldSpec>) {
                                val fields = ArrayList<IndexableField>()
                                fields.add(IndexableField.Indexed.keyword("id", id))
                                fields.addAll(TaxonomyAssociationFields.buildIntAssociationFields(taxoWriter, kCfg, ints))
                                fields.addAll(TaxonomyAssociationFields.buildFloatAssociationFields(taxoWriter, kCfg, floats))
                                writer.addDocument(Lucene10Document(fields))
                            }
                            add(
                                "k0",
                                listOf(IntAssociationFacetFieldSpec(4, "int_tags", "a"), IntAssociationFacetFieldSpec(10, "int_tags", "b")),
                                listOf(FloatAssociationFacetFieldSpec(1.25f, "float_tags", "u")),
                            )
                            add(
                                "k1",
                                listOf(IntAssociationFacetFieldSpec(6, "int_tags", "a")),
                                listOf(FloatAssociationFacetFieldSpec(2.75f, "float_tags", "u"), FloatAssociationFacetFieldSpec(0.5f, "float_tags", "v")),
                            )
                            writer.commit()
                        }
                        taxoWriter.commit()
                    }
                }
            }

            FSDirectory.open(indexDir).use { lIdxFs ->
                FSDirectory.open(taxoDir).use { lTaxoFs ->
                    DirectoryReader.open(lIdxFs).use { lr ->
                        LuceneDirectoryTaxonomyReader(lTaxoFs).use { lTaxo ->
                            val ls = LuceneIndexSearcher(lr)
                            val fc = ls.search(LuceneMatchAllDocsQuery(), FacetsCollectorManager())
                            val lInt = LuceneTaxonomyFacetIntAssociations(lTaxo, lCfg, fc, LuceneAssocAgg.SUM)
                            val lFloat = LuceneTaxonomyFacetFloatAssociations("\$float_assoc", lTaxo, lCfg, fc, LuceneAssocAgg.SUM)
                            assertEquals(
                                -1 to listOf(LabelAndValue("a", 10), LabelAndValue("b", 10)),
                                normalizeInt(lInt.getTopChildren(10, "int_tags")),
                            )
                            assertEquals(
                                -1f to listOf(FloatLabelAndValue("u", 4.0f), FloatLabelAndValue("v", 0.5f)),
                                normalizeFloat(lFloat.getTopChildren(10, "float_tags")),
                            )
                        }
                    }
                }
            }
        } finally {
            indexDir.toFile().deleteRecursively()
            taxoDir.toFile().deleteRecursively()
        }
    }
}
