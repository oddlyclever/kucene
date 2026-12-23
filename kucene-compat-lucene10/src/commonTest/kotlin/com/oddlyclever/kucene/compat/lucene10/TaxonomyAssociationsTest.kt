package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TaxonomyAssociationsTest {

    @Test
    fun intAndFloatAssociationsRoundTripAndAggregate() {
        val taxoDir = ByteArrayDirectory()
        val indexDir = ByteArrayDirectory()
        val cfg = TaxonomyFacetsConfig().apply {
            setMultiValued("tags", true)
        }

        DirectoryTaxonomyWriter(taxoDir).use { taxoWriter ->
            Lucene10IndexWriter(indexDir).use { writer ->
                fun addDoc(
                    id: String,
                    ints: List<IntAssociationFacetFieldSpec>,
                    floats: List<FloatAssociationFacetFieldSpec>,
                ) {
                    val fields = ArrayList<IndexableField>()
                    fields.add(IndexableField.Indexed.keyword("id", id))
                    val assocCfg = TaxonomyFacetsConfig().apply {
                        setMultiValued("tags", true)
                        setIndexFieldName("f_tags", "\$float_assocs")
                    }
                    fields.addAll(TaxonomyAssociationFields.buildIntAssociationFields(taxoWriter, cfg, ints))
                    fields.addAll(TaxonomyAssociationFields.buildFloatAssociationFields(taxoWriter, assocCfg, floats))
                    writer.addDocument(Lucene10Document(fields))
                }

                addDoc(
                    "d0",
                    listOf(
                        IntAssociationFacetFieldSpec(3, "tags", "lucene"),
                        IntAssociationFacetFieldSpec(2, "tags", "solr"),
                    ),
                    listOf(
                        FloatAssociationFacetFieldSpec(0.5f, "f_tags", "a"),
                        FloatAssociationFacetFieldSpec(1.25f, "f_tags", "b"),
                    ),
                )
                addDoc(
                    "d1",
                    listOf(
                        IntAssociationFacetFieldSpec(5, "tags", "lucene"),
                        IntAssociationFacetFieldSpec(4, "tags", "kmp"),
                    ),
                    listOf(
                        FloatAssociationFacetFieldSpec(2.0f, "f_tags", "a"),
                    ),
                )
                writer.commit()
            }
            taxoWriter.commit()
        }

        Lucene10IndexReader.open(indexDir).use { reader ->
            DirectoryTaxonomyReader.open(taxoDir).use { taxoReader ->
                val sumInt = TaxonomyFacetIntAssociations(reader, taxoReader, cfg, AssociationAggregationFunction.SUM)
                assertEquals(
                    listOf(LabelAndValue("lucene", 8), LabelAndValue("kmp", 4), LabelAndValue("solr", 2)),
                    sumInt.topChildren(10, "tags")?.labelValues,
                )
                assertEquals(8, sumInt.specificValue("tags", "lucene"))
                assertEquals(-1, sumInt.specificValue("tags", "missing"))
                assertFailsWith<IllegalArgumentException> { sumInt.specificValue("tags") }

                val maxInt = TaxonomyFacetIntAssociations(reader, taxoReader, cfg, AssociationAggregationFunction.MAX)
                assertEquals(
                    listOf(LabelAndValue("lucene", 5), LabelAndValue("kmp", 4), LabelAndValue("solr", 2)),
                    maxInt.topChildren(10, "tags")?.labelValues,
                )

                val floatCfg = TaxonomyFacetsConfig().apply {
                    setIndexFieldName("f_tags", "\$float_assocs")
                }
                val sumFloat = TaxonomyFacetFloatAssociations(
                    reader = reader,
                    taxoReader = taxoReader,
                    config = floatCfg,
                    aggregationFunction = AssociationAggregationFunction.SUM,
                    indexFieldName = "\$float_assocs",
                )
                val fTop = sumFloat.topChildren(10, "f_tags")
                assertNotNull(fTop)
                assertEquals(3.75f, fTop.value)
                assertEquals(
                    listOf(FloatLabelAndValue("a", 2.5f), FloatLabelAndValue("b", 1.25f)),
                    fTop.labelValues,
                )
                assertEquals(2.5f, sumFloat.specificValue("f_tags", "a"))
                assertEquals(-1f, sumFloat.specificValue("f_tags", "missing"))

                val d0Hits = IndexSearcher(reader.asStoreReader()).search(TermQuery("id", "d0"), 10).scoreDocs.map { it.docId }
                val filtered = TaxonomyFacetIntAssociations(reader, taxoReader, cfg, AssociationAggregationFunction.SUM, d0Hits)
                assertEquals(listOf(LabelAndValue("lucene", 3), LabelAndValue("solr", 2)), filtered.topChildren(10, "tags")?.labelValues)
            }
        }
    }

    @Test
    fun floatAssociationsFromValuesSourceLabelsAndPrintStats() {
        val taxoDir = ByteArrayDirectory()
        val indexDir = ByteArrayDirectory()
        val cfg = TaxonomyFacetsConfig().apply {
            setHierarchical("date", true)
            setMultiValued("tag", true)
        }

        DirectoryTaxonomyWriter(taxoDir).use { taxoWriter ->
            Lucene10IndexWriter(indexDir).use { writer ->
                fun addDoc(vararg specs: FacetFieldSpec) {
                    writer.addDocument(Lucene10Document(cfg.buildFields(taxoWriter, specs.toList())))
                }
                addDoc(FacetFieldSpec("date", "2024", "05"), FacetFieldSpec("tag", "java"), FacetFieldSpec("tag", "kotlin"))
                addDoc(FacetFieldSpec("date", "2024", "06"), FacetFieldSpec("tag", "kotlin"))
                writer.commit()
            }
            taxoWriter.commit()
        }

        Lucene10IndexReader.open(indexDir).use { reader ->
            DirectoryTaxonomyReader.open(taxoDir).use { taxoReader ->
                val weights = floatArrayOf(1.5f, 2.5f)
                val allHits = IndexSearcher(reader.asStoreReader()).search(MatchAllDocsQuery, 10).scoreDocs.map { it.docId }
                val dynamicFloat = TaxonomyFacetFloatAssociations.fromValuesSource(
                    reader = reader,
                    taxoReader = taxoReader,
                    config = cfg,
                    aggregationFunction = AssociationAggregationFunction.SUM,
                    matchingDocs = allHits,
                ) { doc -> weights[doc] }

                assertEquals(4.0f, dynamicFloat.topChildren(10, "date")?.value)
                assertEquals(4.0f, dynamicFloat.specificValue("date", "2024"))
                assertEquals(
                    listOf(FloatLabelAndValue("06", 2.5f), FloatLabelAndValue("05", 1.5f)),
                    dynamicFloat.topChildren(10, "date", "2024")?.labelValues,
                )

                val labels = TaxonomyFacetLabels(taxoReader)
                val segReader = labels.facetLabelReader(reader.segments[0])
                val doc0Dates = mutableListOf<List<String>>()
                while (true) {
                    doc0Dates += segReader.nextFacetLabel(0, "date") ?: break
                }
                assertEquals(listOf(listOf("date", "2024", "05")), doc0Dates)
                val doc1Tags = labels.labelsForDoc(reader, 1, "tag")
                assertEquals(listOf(listOf("tag", "kotlin")), doc1Tags)
                while (segReader.nextFacetLabel(1) != null) {
                    // consume remaining labels on doc 1 before checking exhaustion
                }
                assertNull(segReader.nextFacetLabel(1))
                assertFailsWith<IllegalArgumentException> { segReader.nextFacetLabel(0) }
                assertFailsWith<IllegalArgumentException> { segReader.nextFacetLabel(1, "unknown_dim") }

                val stats = PrintTaxonomyStats.formatStats(taxoReader, printTree = true)
                assertTrue(stats.startsWith("${taxoReader.size} total categories.\n"))
                assertTrue("/date: 1 immediate children; 4 total categories" in stats)
                assertTrue("  /2024\n    /06\n    /05" in stats)
            }
        }
    }
}
