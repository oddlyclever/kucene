package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.DrillDownQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class TaxonomyFacetsTest {

    @Test
    fun taxonomyWriterAndReaderRoundTripAndCounting() {
        val taxoDir = ByteArrayDirectory()
        val indexDir = ByteArrayDirectory()
        val cfg = TaxonomyFacetsConfig().apply {
            setHierarchical("date", true)
            setMultiValued("tag", true)
            setRequireDimCount("tag", true)
            setMultiValued("bareMv", true)
        }

        DirectoryTaxonomyWriter(taxoDir).use { taxoWriter ->
            Lucene10IndexWriter(indexDir).use { writer ->
                fun addDoc(id: String, body: String, vararg specs: FacetFieldSpec) {
                    val fields = ArrayList<IndexableField>()
                    fields.add(IndexableField.Indexed.keyword("id", id))
                    fields.add(
                        IndexableField.Indexed(
                            "body",
                            body.split(' ').mapIndexed { pos, term ->
                                TokenOccurrence(term.encodeToByteArray(), pos)
                            },
                        ),
                    )
                    fields.addAll(cfg.buildFields(taxoWriter, specs.toList()))
                    writer.addDocument(Lucene10Document(fields))
                }

                addDoc(
                    "d0",
                    "search engine",
                    FacetFieldSpec("author", "alice"),
                    FacetFieldSpec("date", "2024", "05"),
                    FacetFieldSpec("tag", "java"),
                    FacetFieldSpec("tag", "kotlin"),
                    FacetFieldSpec("bareMv", "a"),
                )
                addDoc(
                    "d1",
                    "search guide",
                    FacetFieldSpec("author", "bob"),
                    FacetFieldSpec("date", "2024", "06"),
                    FacetFieldSpec("tag", "kotlin"),
                    FacetFieldSpec("bareMv", "b"),
                )
                writer.commit()
            }
            taxoWriter.commit()
        }

        // Re-open taxonomy writer and append new category + document
        DirectoryTaxonomyWriter(taxoDir).use { taxoWriter ->
            Lucene10IndexWriter(indexDir).use { writer ->
                val fields = ArrayList<IndexableField>()
                fields.add(IndexableField.Indexed.keyword("id", "d2"))
                fields.add(IndexableField.Indexed("body", listOf(TokenOccurrence("search".encodeToByteArray(), 0))))
                fields.addAll(
                    cfg.buildFields(
                        taxoWriter,
                        FacetFieldSpec("author", "alice"),
                        FacetFieldSpec("date", "2025", "01"),
                        FacetFieldSpec("tag", "rust"),
                    ),
                )
                writer.addDocument(Lucene10Document(fields))
                writer.deleteDocuments(Term("id", "d1"))
                writer.commit()
            }
            taxoWriter.commit()
        }

        DirectoryTaxonomyReader.open(taxoDir).use { taxoReader ->
            assertEquals(TaxonomyConstants.INVALID_ORDINAL, taxoReader.getParent(0))
            val aliceOrd = taxoReader.getOrdinal("author", "alice")
            val authorOrd = taxoReader.getOrdinal("author")
            assertEquals(authorOrd, taxoReader.getParent(aliceOrd))
            assertEquals(listOf("date", "2024", "05"), taxoReader.getPath(taxoReader.getOrdinal("date", "2024", "05")))

            Lucene10IndexReader.open(indexDir).use { reader ->
                val storeReader = reader.asStoreReader()
                val searcher = IndexSearcher(storeReader)
                val allLiveDocs = searcher.search(MatchAllDocsQuery, 10).scoreDocs.map { it.docId }.toSet()

                val facets = FastTaxonomyFacetCounts(reader, taxoReader, cfg, allLiveDocs)
                val authors = facets.topChildren(10, "author")
                assertNotNull(authors)
                assertEquals(2, authors.value)
                assertEquals(listOf(LabelAndValue("alice", 2)), authors.labelValues)

                // Hierarchical rollup: 2024=1, 2025=1 -> date=2
                val dates = facets.topChildren(10, "date")
                assertNotNull(dates)
                assertEquals(2, dates.value)
                assertEquals(listOf(LabelAndValue("2024", 1), LabelAndValue("2025", 1)), dates.labelValues)
                assertEquals(1, facets.specificValue("date", "2024"))
                assertEquals(2, facets.specificValue("date"))

                // Multi-valued with requireDimCount -> value=2
                val tags = facets.topChildren(10, "tag")
                assertNotNull(tags)
                assertEquals(2, tags.value)
                assertEquals(
                    listOf(LabelAndValue("java", 1), LabelAndValue("kotlin", 1), LabelAndValue("rust", 1)),
                    tags.labelValues,
                )

                // Multi-valued without requireDimCount -> value=-1
                val bare = facets.topChildren(10, "bareMv")
                assertNotNull(bare)
                assertEquals(-1, bare.value)
                assertNull(facets.topChildren(10, "missing"))
                assertEquals(-1, facets.specificValue("author", "missing"))
                assertFailsWith<IllegalArgumentException> { facets.specificValue("author") }

                // DrillDownQuery over taxonomy drill-down terms
                val ddq = DrillDownQuery(baseQuery = TermQuery("body", "search"))
                ddq.add("date", "2024")
                assertEquals(1, searcher.search(ddq, 10).totalHits)
            }
        }
    }
}
