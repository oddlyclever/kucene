package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class FacetFieldCompletionTest {

    @Test
    fun facetFieldSortedSetFieldAndAssociationFieldsWork() {
        FacetField.verifyLabel("ok")
        assertFailsWith<IllegalArgumentException> { FacetField.verifyLabel("") }
        assertFailsWith<IllegalArgumentException> { SortedSetDocValuesFacetField("", "leaf") }
        assertFailsWith<IllegalArgumentException> { SortedSetDocValuesFacetField("dim") }

        val taxoField = FacetField("author", "Jane")
        assertEquals("author", taxoField.dim)
        assertEquals(listOf("Jane"), taxoField.path)

        val ssField = SortedSetDocValuesFacetField("topic", "search", "facets")
        val ssIndexed = SortedSetFacetCounts.facetFields(ssField, field = "\$ss_facets")
        assertEquals(6, ssIndexed.size) // 3 hierarchy prefixes (dim + 2 path segments) * (SortedSet DV + keyword term)

        for (v in intArrayOf(Int.MIN_VALUE, -123456, -1, 0, 1, 42, Int.MAX_VALUE)) {
            val encoded = IntAssociationFacetField.intToBytesRef(v)
            assertEquals(4, encoded.size)
            assertEquals(v, IntAssociationFacetField.bytesRefToInt(encoded))
        }
        for (v in floatArrayOf(-12.5f, -0.25f, 0f, 1.5f, 99.75f)) {
            val encoded = FloatAssociationFacetField.floatToBytesRef(v)
            assertEquals(4, encoded.size)
            assertEquals(v, FloatAssociationFacetField.bytesRefToFloat(encoded))
        }

        val intField = IntAssociationFacetField(17, "tags", "kotlin")
        val floatField = FloatAssociationFacetField(3.5f, "scores", "relevance")
        assertEquals(17, intField.intValue)
        assertEquals(3.5f, floatField.floatValue)
        assertContentEquals(IntAssociationFacetField.intToBytesRef(17), intField.assoc)

        val idxDir = ByteArrayDirectory()
        val taxoDir = ByteArrayDirectory()
        val cfg = TaxonomyFacetsConfig().apply {
            setIndexFieldName("scores", "\$float_assoc")
        }
        Lucene10IndexWriter(idxDir).use { iw ->
            DirectoryTaxonomyWriter(taxoDir).use { tw ->
                iw.addDocument(
                    Lucene10Document(
                        TaxonomyAssociationFields.buildAssociationFields(tw, cfg, intField, floatField) + ssIndexed,
                    ),
                )
                iw.addDocument(
                    Lucene10Document(
                        TaxonomyAssociationFields.buildAssociationFields(
                            tw,
                            cfg,
                            IntAssociationFacetField(25, "tags", "kotlin"),
                            FloatAssociationFacetField(1.5f, "scores", "relevance"),
                        ),
                    ),
                )
                tw.commit()
                iw.commit()
            }
        }

        Lucene10IndexReader.open(idxDir).use { reader ->
            DirectoryTaxonomyReader.open(taxoDir).use { tr ->
                val intFacets = TaxonomyFacetIntAssociations(reader, tr, cfg, AssociationAggregationFunction.SUM)
                val intRes = intFacets.topChildren(10, "tags")!!
                assertEquals(42, intRes.labelValues.single().value)

                val floatFacets = TaxonomyFacetFloatAssociations(
                    reader,
                    tr,
                    cfg,
                    AssociationAggregationFunction.SUM,
                    indexFieldName = "\$float_assoc",
                )
                val floatRes = floatFacets.topChildren(10, "scores")!!
                assertTrue(abs(5.0f - floatRes.labelValues.single().value) < 1e-5f)
            }
            val ssCounts = SortedSetFacetCounts(reader, field = "\$ss_facets", hierarchicalDims = setOf("topic"))
            assertEquals(1, ssCounts.topChildren(10, "topic")?.value)
            reader.asStoreReader().use { storeReader ->
                assertEquals(2, IndexSearcher(storeReader).count(MatchAllDocsQuery))
            }
        }
    }
}
