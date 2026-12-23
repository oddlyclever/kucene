package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.facet.FacetField
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.taxonomy.FastTaxonomyFacetCounts as LuceneFastTaxonomyFacetCounts
import org.apache.lucene.facet.taxonomy.OrdinalMappingLeafReader as LuceneOrdinalMappingLeafReader
import org.apache.lucene.facet.taxonomy.SearcherTaxonomyManager as LuceneSearcherTaxonomyManager
import org.apache.lucene.facet.taxonomy.TaxonomyMergeUtils as LuceneTaxonomyMergeUtils
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyReader as LuceneDirectoryTaxonomyReader
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter as LuceneDirectoryTaxonomyWriter
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.index.VectorSimilarityFunction as LuceneVectorSimilarity
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.KnnFloatVectorQuery as LuceneKnnFloatVectorQuery
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LuceneIndexAndTaxonomyMergeParityTest {

    private fun copyDir(src: Path, dst: Path) {
        Files.list(src).use { stream ->
            for (file in stream) {
                if (Files.isRegularFile(file) && file.fileName.toString() != "write.lock") {
                    Files.copy(file, dst.resolve(file.fileName))
                }
            }
        }
    }

    private fun normalize(res: LuceneFacetResult?): Pair<Int, Set<LabelAndValue>>? {
        if (res == null) return null
        return res.value.toInt() to res.labelValues.mapTo(HashSet()) { LabelAndValue(it.label, it.value.toInt()) }
    }

    private fun normalize(res: FacetResult?): Pair<Int, Set<LabelAndValue>>? {
        if (res == null) return null
        return res.value to res.labelValues.toHashSet()
    }

    @Test
    fun taxonomyMergeUtilsBinaryAndCountsParity() {
        val root = Files.createTempDirectory("kucene-taxo-merge-parity")
        try {
            val lSrc1Idx = Files.createDirectory(root.resolve("lSrc1Idx"))
            val lSrc1Taxo = Files.createDirectory(root.resolve("lSrc1Taxo"))
            val lSrc2Idx = Files.createDirectory(root.resolve("lSrc2Idx"))
            val lSrc2Taxo = Files.createDirectory(root.resolve("lSrc2Taxo"))

            val kSrc1Idx = Files.createDirectory(root.resolve("kSrc1Idx"))
            val kSrc1Taxo = Files.createDirectory(root.resolve("kSrc1Taxo"))
            val kSrc2Idx = Files.createDirectory(root.resolve("kSrc2Idx"))
            val kSrc2Taxo = Files.createDirectory(root.resolve("kSrc2Taxo"))

            val lMergedIdx = Files.createDirectory(root.resolve("lMergedIdx"))
            val lMergedTaxo = Files.createDirectory(root.resolve("lMergedTaxo"))
            val kMergedIdx = Files.createDirectory(root.resolve("kMergedIdx"))
            val kMergedTaxo = Files.createDirectory(root.resolve("kMergedTaxo"))

            val lCfg = LuceneFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
                setIndexFieldName("custom", "\$custom_facets")
            }
            val kCfg = TaxonomyFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
                setIndexFieldName("custom", "\$custom_facets")
            }

            // Build source 1 with Apache Lucene 10.6
            FSDirectory.open(lSrc1Idx).use { iFs ->
                FSDirectory.open(lSrc1Taxo).use { tFs ->
                    LuceneDirectoryTaxonomyWriter(tFs).use { tw ->
                        IndexWriter(iFs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                            val d0 = Document().apply {
                                add(StringField("id", "d0", Field.Store.YES))
                                add(TextField("body", "lucene search engine", Field.Store.NO))
                                add(SortedNumericDocValuesField("scores", 11L))
                                add(FacetField("author", "alice"))
                                add(FacetField("date", "2024", "05"))
                                add(FacetField("tag", "java"))
                                add(FacetField("tag", "kotlin"))
                                add(FacetField("custom", "c1"))
                            }
                            iw.addDocument(lCfg.build(tw, d0))

                            val dDel = Document().apply {
                                add(StringField("id", "d_del", Field.Store.YES))
                                add(TextField("body", "to delete", Field.Store.NO))
                                add(SortedNumericDocValuesField("scores", 99L))
                                add(FacetField("author", "deleted_author"))
                                add(FacetField("date", "2024", "01"))
                                add(FacetField("tag", "stale"))
                                add(FacetField("custom", "c_del"))
                            }
                            iw.addDocument(lCfg.build(tw, dDel))
                            iw.deleteDocuments(LuceneTerm("id", "d_del"))
                            iw.commit()
                        }
                        tw.commit()
                    }
                }
            }

            // Build source 2 with Apache Lucene 10.6 (overlapping + disjoint categories, multiple segments)
            FSDirectory.open(lSrc2Idx).use { iFs ->
                FSDirectory.open(lSrc2Taxo).use { tFs ->
                    LuceneDirectoryTaxonomyWriter(tFs).use { tw ->
                        IndexWriter(iFs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                            val d1 = Document().apply {
                                add(StringField("id", "d1", Field.Store.YES))
                                add(TextField("body", "kucene multiplatform search", Field.Store.NO))
                                add(SortedNumericDocValuesField("scores", 22L))
                                add(FacetField("author", "bob"))
                                add(FacetField("date", "2024", "06"))
                                add(FacetField("tag", "kotlin"))
                                add(FacetField("tag", "rust"))
                                add(FacetField("custom", "c2"))
                            }
                            iw.addDocument(lCfg.build(tw, d1))
                            iw.commit()

                            val d2 = Document().apply {
                                add(StringField("id", "d2", Field.Store.YES))
                                add(TextField("body", "hybrid fusion", Field.Store.NO))
                                add(SortedNumericDocValuesField("scores", 33L))
                                add(FacetField("author", "alice"))
                                add(FacetField("date", "2025", "01"))
                                add(FacetField("tag", "rust"))
                                add(FacetField("custom", "c1"))
                            }
                            iw.addDocument(lCfg.build(tw, d2))
                            iw.commit()
                        }
                        tw.commit()
                    }
                }
            }

            copyDir(lSrc1Idx, kSrc1Idx)
            copyDir(lSrc1Taxo, kSrc1Taxo)
            copyDir(lSrc2Idx, kSrc2Idx)
            copyDir(lSrc2Taxo, kSrc2Taxo)

            // Merge via Apache Lucene 10.6
            val lMap1 = LuceneDirectoryTaxonomyWriter.MemoryOrdinalMap()
            val lMap2 = LuceneDirectoryTaxonomyWriter.MemoryOrdinalMap()
            FSDirectory.open(lMergedIdx).use { dstIFs ->
                FSDirectory.open(lMergedTaxo).use { dstTFs ->
                    LuceneDirectoryTaxonomyWriter(dstTFs).use { dstTw ->
                        IndexWriter(dstIFs, IndexWriterConfig(StandardAnalyzer())).use { dstIw ->
                            FSDirectory.open(lSrc1Idx).use { s1i ->
                                FSDirectory.open(lSrc1Taxo).use { s1t ->
                                    LuceneTaxonomyMergeUtils.merge(s1i, s1t, lMap1, dstIw, dstTw, lCfg)
                                }
                            }
                            FSDirectory.open(lSrc2Idx).use { s2i ->
                                FSDirectory.open(lSrc2Taxo).use { s2t ->
                                    LuceneTaxonomyMergeUtils.merge(s2i, s2t, lMap2, dstIw, dstTw, lCfg)
                                }
                            }
                        }
                    }
                }
            }

            // Merge identical sources via Kucene
            val kMap1 = DirectoryTaxonomyWriter.MemoryOrdinalMap()
            val kMap2 = DirectoryTaxonomyWriter.MemoryOrdinalMap()
            DirectoryTaxonomyWriter(MMapDirectory(kMergedTaxo)).use { dstTw ->
                Lucene10IndexWriter(MMapDirectory(kMergedIdx)).use { dstIw ->
                    TaxonomyMergeUtils.merge(MMapDirectory(kSrc1Idx), MMapDirectory(kSrc1Taxo), kMap1, dstIw, dstTw, kCfg)
                    TaxonomyMergeUtils.merge(MMapDirectory(kSrc2Idx), MMapDirectory(kSrc2Taxo), kMap2, dstIw, dstTw, kCfg)
                }
            }

            // 1. Exact OrdinalMap equality between Lucene and Kucene
            assertContentEquals(lMap1.getMap(), kMap1.getMap())
            assertContentEquals(lMap2.getMap(), kMap2.getMap())

            // 2. OrdinalMappingLeafReader sorted-numeric parity against Lucene
            FSDirectory.open(lSrc2Idx).use { s2Fs ->
                DirectoryReader.open(s2Fs).use { lS2 ->
                    Lucene10IndexReader.open(MMapDirectory(kSrc2Idx)).use { kS2 ->
                        val kStore = kS2.asStoreReader()
                        for (leafIdx in lS2.leaves().indices) {
                            val lMapped = LuceneOrdinalMappingLeafReader(lS2.leaves()[leafIdx].reader(), lMap2.getMap(), lCfg)
                            val kMapped = OrdinalMappingLeafReader(kStore.leaves()[leafIdx].reader, kMap2.getMap(), kCfg)
                            val lDv = lMapped.getSortedNumericDocValues("\$facets")!!
                            val kDv = kMapped.sortedNumericDocValues("\$facets")!!
                            for (doc in 0 until lS2.leaves()[leafIdx].reader().maxDoc()) {
                                assertEquals(lDv.advanceExact(doc), kDv.advanceExact(doc))
                                val lVals = LongArray(lDv.docValueCount()) { lDv.nextValue() }
                                val kVals = kDv.longValues()
                                assertContentEquals(lVals, kVals)
                            }
                        }
                    }
                }
            }

            // 3. Collect facet results from Lucene-merged index vs Lucene-reading-Kucene-merged vs Kucene-reading-Lucene-merged
            lateinit var lAuthorExpected: Pair<Int, Set<LabelAndValue>>
            lateinit var lDateExpected: Pair<Int, Set<LabelAndValue>>
            lateinit var lTagExpected: Pair<Int, Set<LabelAndValue>>
            lateinit var lCustomExpected: Pair<Int, Set<LabelAndValue>>

            FSDirectory.open(lMergedIdx).use { lIdxFs ->
                FSDirectory.open(lMergedTaxo).use { lTaxoFs ->
                    DirectoryReader.open(lIdxFs).use { lReader ->
                        LuceneDirectoryTaxonomyReader(lTaxoFs).use { lTaxo ->
                            val ls = LuceneIndexSearcher(lReader)
                            val fc = ls.search(LuceneMatchAllDocsQuery(), FacetsCollectorManager())
                            val defCounts = LuceneFastTaxonomyFacetCounts(lTaxo, lCfg, fc)
                            val custCounts = LuceneFastTaxonomyFacetCounts("\$custom_facets", lTaxo, lCfg, fc)
                            lAuthorExpected = normalize(defCounts.getTopChildren(10, "author"))!!
                            lDateExpected = normalize(defCounts.getTopChildren(10, "date"))!!
                            lTagExpected = normalize(defCounts.getTopChildren(10, "tag"))!!
                            lCustomExpected = normalize(custCounts.getTopChildren(10, "custom"))!!
                        }
                    }
                }
            }

            // Apache Lucene reading Kucene-merged directories
            FSDirectory.open(kMergedIdx).use { kIdxFs ->
                FSDirectory.open(kMergedTaxo).use { kTaxoFs ->
                    DirectoryReader.open(kIdxFs).use { readerFromKucene ->
                        LuceneDirectoryTaxonomyReader(kTaxoFs).use { taxoFromKucene ->
                            assertEquals(3, readerFromKucene.numDocs())
                            val ls = LuceneIndexSearcher(readerFromKucene)
                            val fc = ls.search(LuceneMatchAllDocsQuery(), FacetsCollectorManager())
                            val defCounts = LuceneFastTaxonomyFacetCounts(taxoFromKucene, lCfg, fc)
                            val custCounts = LuceneFastTaxonomyFacetCounts("\$custom_facets", taxoFromKucene, lCfg, fc)
                            assertEquals(lAuthorExpected, normalize(defCounts.getTopChildren(10, "author")))
                            assertEquals(lDateExpected, normalize(defCounts.getTopChildren(10, "date")))
                            assertEquals(lTagExpected, normalize(defCounts.getTopChildren(10, "tag")))
                            assertEquals(lCustomExpected, normalize(custCounts.getTopChildren(10, "custom")))
                        }
                    }
                }
            }

            // Kucene reading Lucene-merged directories
            Lucene10IndexReader.open(MMapDirectory(lMergedIdx)).use { kReader ->
                DirectoryTaxonomyReader.open(MMapDirectory(lMergedTaxo)).use { kTaxo ->
                    val defCounts = FastTaxonomyFacetCounts(kReader, kTaxo, kCfg)
                    val custCounts = FastTaxonomyFacetCounts(kReader, kTaxo, kCfg, indexFieldName = "\$custom_facets")
                    assertEquals(lAuthorExpected, normalize(defCounts.topChildren(10, "author")))
                    assertEquals(lDateExpected, normalize(defCounts.topChildren(10, "date")))
                    assertEquals(lTagExpected, normalize(defCounts.topChildren(10, "tag")))
                    assertEquals(lCustomExpected, normalize(custCounts.topChildren(10, "custom")))
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun indexMergeToolAndAddIndexesParityWithLucene() {
        val root = Files.createTempDirectory("kucene-index-merge-parity")
        try {
            val src1 = Files.createDirectory(root.resolve("src1"))
            val src2 = Files.createDirectory(root.resolve("src2"))
            val lMerged = Files.createDirectory(root.resolve("lMerged"))
            val kMerged = Files.createDirectory(root.resolve("kMerged"))

            FSDirectory.open(src1).use { fs ->
                IndexWriter(fs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                    iw.addDocument(
                        Document().apply {
                            add(StringField("id", "d1", Field.Store.YES))
                            add(TextField("body", "lucene kucene search", Field.Store.NO))
                            add(NumericDocValuesField("weight", 10L))
                            add(IntPoint("year", 2024))
                            add(KnnFloatVectorField("vec", floatArrayOf(1f, 0f), LuceneVectorSimilarity.COSINE))
                        },
                    )
                    iw.addDocument(
                        Document().apply {
                            add(StringField("id", "d_del", Field.Store.YES))
                            add(TextField("body", "lucene removed", Field.Store.NO))
                            add(NumericDocValuesField("weight", 99L))
                            add(IntPoint("year", 1999))
                            add(KnnFloatVectorField("vec", floatArrayOf(0f, 1f), LuceneVectorSimilarity.COSINE))
                        },
                    )
                    iw.deleteDocuments(LuceneTerm("id", "d_del"))
                    iw.commit()
                }
            }

            FSDirectory.open(src2).use { fs ->
                IndexWriter(fs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                    iw.addDocument(
                        Document().apply {
                            add(StringField("id", "d2", Field.Store.YES))
                            add(TextField("body", "search engine", Field.Store.NO))
                            add(NumericDocValuesField("weight", 25L))
                            add(IntPoint("year", 2025))
                            add(KnnFloatVectorField("vec", floatArrayOf(0.8f, 0.2f), LuceneVectorSimilarity.COSINE))
                        },
                    )
                    iw.commit()
                }
            }

            // Reference merge via Apache Lucene IndexWriter.addIndexes + forceMerge(1)
            FSDirectory.open(lMerged).use { outFs ->
                FSDirectory.open(src1).use { s1 ->
                    FSDirectory.open(src2).use { s2 ->
                        IndexWriter(outFs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                            iw.addIndexes(s1, s2)
                            iw.forceMerge(1)
                            iw.commit()
                        }
                    }
                }
            }

            // Kucene IndexMergeTool merge
            IndexMergeTool.merge(
                MMapDirectory(kMerged),
                MMapDirectory(src1),
                MMapDirectory(src2),
                forceMergeSegments = 1,
            )

            // Apache Lucene reads Kucene's merged index and matches reference BM25, points, and KNN hits
            FSDirectory.open(lMerged).use { lFs ->
                FSDirectory.open(kMerged).use { kFs ->
                    DirectoryReader.open(lFs).use { lReader ->
                        DirectoryReader.open(kFs).use { kReader ->
                            assertEquals(lReader.numDocs(), kReader.numDocs())
                            assertEquals(1, kReader.leaves().size)

                            val lsRef = LuceneIndexSearcher(lReader)
                            val lsKuc = LuceneIndexSearcher(kReader)

                            val q = LuceneTermQuery(LuceneTerm("body", "search"))
                            val lTop = lsRef.search(q, 10)
                            val kTop = lsKuc.search(q, 10)
                            assertEquals(lTop.totalHits.value, kTop.totalHits.value)
                            val lStored = lsRef.storedFields()
                            val kStored = lsKuc.storedFields()
                            for (i in lTop.scoreDocs.indices) {
                                assertEquals(
                                    lStored.document(lTop.scoreDocs[i].doc).get("id"),
                                    kStored.document(kTop.scoreDocs[i].doc).get("id"),
                                )
                                assertEquals(lTop.scoreDocs[i].score, kTop.scoreDocs[i].score, 1e-6f)
                            }

                            val knnQ = LuceneKnnFloatVectorQuery("vec", floatArrayOf(1f, 0f), 1)
                            val kKnn = lsKuc.search(knnQ, 1)
                            assertEquals("d1", kStored.document(kKnn.scoreDocs[0].doc).get("id"))

                            val ptQ = IntPoint.newRangeQuery("year", 2025, 2025)
                            val ptTop = lsKuc.search(ptQ, 10)
                            assertEquals(1, ptTop.totalHits.value)
                            assertEquals("d2", kStored.document(ptTop.scoreDocs[0].doc).get("id"))
                        }
                    }
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun searcherTaxonomyManagerEpochGuardParity() {
        val root = Files.createTempDirectory("kucene-stm-parity")
        try {
            val lIdx = Files.createDirectory(root.resolve("lIdx"))
            val lTaxo = Files.createDirectory(root.resolve("lTaxo"))
            val lOtherTaxo = Files.createDirectory(root.resolve("lOtherTaxo"))
            FSDirectory.open(lOtherTaxo).use { fs ->
                LuceneDirectoryTaxonomyWriter(fs).use { it.commit() }
            }

            FSDirectory.open(lIdx).use { iFs ->
                FSDirectory.open(lTaxo).use { tFs ->
                    IndexWriter(iFs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                        LuceneDirectoryTaxonomyWriter(tFs).use { tw ->
                            iw.addDocument(Document())
                            LuceneSearcherTaxonomyManager(iw, true, null, tw).use { lMgr ->
                                assertTrue(lMgr.maybeRefresh())
                                val snap1 = lMgr.acquire()
                                try {
                                    assertEquals(1, snap1.searcher().indexReader.numDocs())
                                } finally {
                                    lMgr.release(snap1)
                                }
                                iw.addDocument(Document())
                                assertTrue(lMgr.maybeRefresh())
                                val snap2 = lMgr.acquire()
                                try {
                                    assertEquals(2, snap2.searcher().indexReader.numDocs())
                                } finally {
                                    lMgr.release(snap2)
                                }
                                FSDirectory.open(lOtherTaxo).use { oFs ->
                                    tw.replaceTaxonomy(oFs)
                                }
                                iw.addDocument(Document())
                                assertFailsWith<IllegalStateException> {
                                    lMgr.maybeRefresh()
                                }
                            }
                        }
                    }
                }
            }

            val kIdx = MMapDirectory(Files.createDirectory(root.resolve("kIdx")))
            val kTaxo = MMapDirectory(Files.createDirectory(root.resolve("kTaxo")))
            val kOtherTaxo = MMapDirectory(Files.createDirectory(root.resolve("kOtherTaxo")))
            DirectoryTaxonomyWriter(kOtherTaxo).use { it.commit() }

            Lucene10IndexWriter(kIdx).use { iw ->
                DirectoryTaxonomyWriter(kTaxo).use { tw ->
                    iw.addDocument(Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "0"))))
                    SearcherTaxonomyManager(iw, tw).use { kMgr ->
                        assertFalse(kMgr.maybeRefresh())
                        iw.addDocument(Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "1"))))
                        assertTrue(kMgr.maybeRefresh())
                        tw.replaceTaxonomy(kOtherTaxo)
                        iw.addDocument(Lucene10Document(listOf(IndexableField.Indexed.keyword("id", "2"))))
                        assertFailsWith<IllegalStateException> {
                            kMgr.maybeRefresh()
                        }
                    }
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
