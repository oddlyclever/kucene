package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DocValuesMultiRangeQuery
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.MatchNoDocsQuery
import com.oddlyclever.kucene.TermGroupFacetCollector
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.facet.FacetField as LuceneFacetField
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField as LuceneSSFacetField
import org.apache.lucene.facet.taxonomy.AssociationAggregationFunction as LuceneAssocAgg
import org.apache.lucene.facet.taxonomy.FloatAssociationFacetField as LuceneFloatAssocField
import org.apache.lucene.facet.taxonomy.IntAssociationFacetField as LuceneIntAssocField
import org.apache.lucene.facet.taxonomy.TaxonomyFacetFloatAssociations as LuceneTaxonomyFacetFloatAssociations
import org.apache.lucene.facet.taxonomy.TaxonomyFacetIntAssociations as LuceneTaxonomyFacetIntAssociations
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyReader as LuceneDirectoryTaxonomyReader
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter as LuceneDirectoryTaxonomyWriter
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.sandbox.search.DocValuesMultiRangeQuery as LuceneDocValuesMultiRangeQuery
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAll
import org.apache.lucene.search.TermQuery as LuceneTerm
import org.apache.lucene.search.grouping.TermGroupFacetCollector as LuceneTermGroupFacetCollector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class LuceneFacetGroupingSandboxBuilderParityTest {

    private fun copyToKucene(lucene: ByteBuffersDirectory): ByteArrayDirectory {
        val dir = ByteArrayDirectory()
        for (name in lucene.listAll()) {
            lucene.openInput(name, IOContext.DEFAULT).use { input ->
                val bytes = ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
                dir.createOutput(name).use { it.writeBytes(bytes, 0, bytes.size) }
            }
        }
        return dir
    }

    @Test
    fun termGroupFacetCollectorAndDocValuesMultiRangeBuildersMatchLucene106() {
        val luceneDir = ByteBuffersDirectory()
        IndexWriter(luceneDir, IndexWriterConfig().setMaxBufferedDocs(3)).use { w ->
            fun add(cat: String, grp: String, fac: String?, tags: List<String>, num: Long) {
                w.addDocument(
                    Document().apply {
                        add(StringField("cat", cat, Field.Store.NO))
                        add(SortedDocValuesField("grp", BytesRef(grp)))
                        if (fac != null) add(SortedDocValuesField("fac", BytesRef(fac)))
                        for (t in tags) add(SortedSetDocValuesField("tags", BytesRef(t)))
                        add(SortedNumericDocValuesField("num", num))
                    },
                )
            }
            add("a", "g1", "apricot", listOf("red", "round"), 10L)
            add("a", "g1", "banana", listOf("yellow", "long"), 14L)
            add("a", "g2", "apricot", listOf("red"), 25L)
            add("a", "g2", "blueberry", listOf("blue"), 55L)
            add("b", "g3", "cherry", listOf("red", "zero_hit"), 70L)
            w.commit()
        }
        val kDir = copyToKucene(luceneDir)

        DirectoryReader.open(luceneDir).use { lr ->
            val ls = LuceneSearcher(lr)
            Lucene10IndexReader.open(kDir).asStoreReader().use { kr ->
                val ks = IndexSearcher(kr)

                // 1. Single-valued TermGroupFacetCollector parity (with prefix & minCount=0)
                val lSingle = LuceneTermGroupFacetCollector.createTermGroupFacetCollector("grp", "fac", false, BytesRef("b"), 16)
                ls.search(LuceneTerm(Term("cat", "a")), lSingle)
                val lSingleRes = lSingle.mergeSegmentResults(10, 0, true)

                val kSingle = TermGroupFacetCollector.createTermGroupFacetCollector("grp", "fac", false, "b", 16)
                ks.search(TermQuery("cat", "a"), kSingle)
                val kSingleRes = kSingle.mergeSegmentResults(10, 0, true)

                assertEquals(lSingleRes.totalCount, kSingleRes.totalCount)
                assertEquals(lSingleRes.totalMissingCount, kSingleRes.totalMissingCount)
                assertEquals(
                    lSingleRes.getFacetEntries(0, 10).map { it.value.utf8ToString() to it.count },
                    kSingleRes.getFacetEntries(0, 10).map { it.value to it.count },
                )

                // 2. Multi-valued TermGroupFacetCollector parity (minCount=0, term order)
                val lMulti = LuceneTermGroupFacetCollector.createTermGroupFacetCollector("grp", "tags", true, null, 16)
                ls.search(LuceneTerm(Term("cat", "a")), lMulti)
                val lMultiRes = lMulti.mergeSegmentResults(10, 0, false)

                val kMulti = TermGroupFacetCollector.createTermGroupFacetCollector("grp", "tags", true, null, 16)
                ks.search(TermQuery("cat", "a"), kMulti)
                val kMultiRes = kMulti.mergeSegmentResults(10, 0, false)

                assertEquals(lMultiRes.totalCount, kMultiRes.totalCount)
                assertEquals(lMultiRes.totalMissingCount, kMultiRes.totalMissingCount)
                assertEquals(
                    lMultiRes.getFacetEntries(0, 10).map { it.value.utf8ToString() to it.count },
                    kMultiRes.getFacetEntries(0, 10).map { it.value to it.count },
                )

                // 3. DocValuesMultiRangeQuery stabbing builders parity
                assertSame(MatchNoDocsQuery, DocValuesMultiRangeQuery.SortedNumericStabbingBuilder("num").build())
                val lNumQ = LuceneDocValuesMultiRangeQuery.SortedNumericStabbingBuilder("num")
                    .add(10L, 15L)
                    .add(99L, 50L) // inverted -> skipped
                    .add(55L, 55L)
                    .build()
                val kNumQ = DocValuesMultiRangeQuery.SortedNumericStabbingBuilder("num")
                    .add(10L, 15L)
                    .add(99L, 50L)
                    .add(55L, 55L)
                    .build()
                assertEquals(
                    ls.search(lNumQ, 20).scoreDocs.map { it.doc to it.score.toDouble() },
                    ks.search(kNumQ, 20).scoreDocs.map { it.docId to it.score.toDouble() },
                )

                val lSetQ = LuceneDocValuesMultiRangeQuery.SortedSetStabbingBuilder("tags")
                    .add(BytesRef("red"))
                    .add(BytesRef("z"), BytesRef("a"))
                    .add(BytesRef("aa"), BytesRef("cc"))
                    .build()
                val kSetQ = DocValuesMultiRangeQuery.SortedSetStabbingBuilder("tags")
                    .add("red".encodeToByteArray())
                    .add("z", "a")
                    .add("aa", "cc")
                    .build()
                assertEquals(
                    ls.search(lSetQ, 20).scoreDocs.map { it.doc to it.score.toDouble() },
                    ks.search(kSetQ, 20).scoreDocs.map { it.docId to it.score.toDouble() },
                )
            }
        }
    }

    @Test
    fun intFloatAssociationAndFacetFieldsMatchLucene106() {
        for (i in intArrayOf(Int.MIN_VALUE, -42, 0, 123456, Int.MAX_VALUE)) {
            val lb = LuceneIntAssocField.intToBytesRef(i).bytes
            val kb = IntAssociationFacetField.intToBytesRef(i)
            assertContentEquals(lb, kb)
            assertEquals(LuceneIntAssocField.bytesRefToInt(BytesRef(kb)), IntAssociationFacetField.bytesRefToInt(kb))
        }
        for (f in floatArrayOf(-5.5f, 0f, 1.25f, 42.75f)) {
            val lb = LuceneFloatAssocField.floatToBytesRef(f).bytes
            val kb = FloatAssociationFacetField.floatToBytesRef(f)
            assertContentEquals(lb, kb)
            assertEquals(LuceneFloatAssocField.bytesRefToFloat(BytesRef(kb)), FloatAssociationFacetField.bytesRefToFloat(kb))
        }

        // Write end-to-end with Kucene IntAssociationFacetField/FloatAssociationFacetField/FacetField -> read in Lucene 10.6
        val idxDir = Files.createTempDirectory("k-assoc-par-idx")
        val taxoDir = Files.createTempDirectory("k-assoc-par-taxo")
        try {
            val kCfg = TaxonomyFacetsConfig().apply {
                setIndexFieldName("cat", "\$ord_facets")
                setIndexFieldName("weight", "\$w")
            }
            Lucene10IndexWriter(MMapDirectory(idxDir)).use { iw ->
                DirectoryTaxonomyWriter(MMapDirectory(taxoDir)).use { tw ->
                    val f1 = kCfg.buildFields(tw, FacetField("cat", "tools"))
                    val a1 = TaxonomyAssociationFields.buildAssociationFields(
                        tw,
                        kCfg,
                        IntAssociationFacetField(10, "counts", "alpha"),
                        FloatAssociationFacetField(2.5f, "weight", "heavy"),
                    )
                    iw.addDocument(Lucene10Document(f1 + a1))

                    val f2 = kCfg.buildFields(tw, FacetField("cat", "tools"))
                    val a2 = TaxonomyAssociationFields.buildAssociationFields(
                        tw,
                        kCfg,
                        IntAssociationFacetField(15, "counts", "alpha"),
                        FloatAssociationFacetField(1.25f, "weight", "heavy"),
                    )
                    iw.addDocument(Lucene10Document(f2 + a2))
                    tw.commit()
                    iw.commit()
                }
            }

            val lCfg = LuceneFacetsConfig().apply {
                setIndexFieldName("cat", "\$ord_facets")
                setIndexFieldName("weight", "\$w")
            }
            FSDirectory.open(idxDir).use { lIdxFs ->
                FSDirectory.open(taxoDir).use { lTaxoFs ->
                    DirectoryReader.open(lIdxFs).use { lr ->
                        LuceneDirectoryTaxonomyReader(lTaxoFs).use { ltr ->
                            val fc = LuceneSearcher(lr).search(LuceneMatchAll(), FacetsCollectorManager())
                            val lInt = LuceneTaxonomyFacetIntAssociations(ltr, lCfg, fc, LuceneAssocAgg.SUM).getTopChildren(10, "counts")!!
                            val lFloat = LuceneTaxonomyFacetFloatAssociations("\$w", ltr, lCfg, fc, LuceneAssocAgg.SUM).getTopChildren(10, "weight")!!

                            assertEquals(25, lInt.labelValues.single().value.toInt())
                            assertTrue(abs(3.75f - lFloat.labelValues.single().value.toFloat()) < 1e-5f)

                            // Verify SortedSetDocValuesFacetField compatibility alongside Lucene's constructor
                            val kSs = SortedSetDocValuesFacetField("sdim", "leaf")
                            val lSs = LuceneSSFacetField("sdim", "leaf")
                            assertEquals(lSs.dim, kSs.dim)
                            assertEquals(lSs.path.toList(), kSs.path)
                            val lFf = LuceneFacetField("x", "y")
                            val kFf = FacetField("x", "y")
                            assertEquals(lFf.dim, kFf.dim)
                            assertEquals(lFf.path.toList(), kFf.path)
                        }
                    }
                }
            }
        } finally {
            idxDir.toFile().deleteRecursively()
            taxoDir.toFile().deleteRecursively()
        }
    }
}
