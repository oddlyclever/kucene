package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.ConcurrentSortedSetDocValuesFacetCounts
import com.oddlyclever.kucene.DefaultSortedSetDocValuesReaderState
import com.oddlyclever.kucene.FacetsCollector
import com.oddlyclever.kucene.FacetsConfig as KuceneFacetsConfig
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StoredField as LuceneStoredField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.sortedset.ConcurrentSortedSetDocValuesFacetCounts as LuceneConcurrentSortedSetDocValuesFacetCounts
import org.apache.lucene.facet.sortedset.DefaultSortedSetDocValuesReaderState as LuceneDefaultSortedSetDocValuesReaderState
import org.apache.lucene.facet.sortedset.SortedSetDocValuesFacetField
import org.apache.lucene.facet.taxonomy.AssociationFacetField as LuceneAssociationFacetField
import org.apache.lucene.facet.taxonomy.FacetLabel
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyReader as LuceneDirectoryTaxonomyReader
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter as LuceneDirectoryTaxonomyWriter
import org.apache.lucene.facet.taxonomy.directory.ReindexingEnrichedDirectoryTaxonomyWriter as LuceneReindexingEnrichedDirectoryTaxonomyWriter
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.DocValues
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import java.util.concurrent.Executors
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneFacetCompletionParityTest {

    @Test
    fun parallelTaxonomyArraysAndAssociationFieldMatchLucene106() {
        val lTaxoTemp = Files.createTempDirectory("kucene-ltaxo-pta")
        val kTaxoTemp = Files.createTempDirectory("kucene-ktaxo-pta")
        val lIdxTemp = Files.createTempDirectory("kucene-lidx-assoc")
        val kIdxTemp = Files.createTempDirectory("kucene-kidx-assoc")

        try {
            val lCfg = LuceneFacetsConfig().apply {
                setMultiValued("raw", true)
                setIndexFieldName("raw", "\$raw_assoc")
            }
            val kCfg = TaxonomyFacetsConfig().apply {
                setMultiValued("raw", true)
                setIndexFieldName("raw", "\$raw_assoc")
            }

            val payloadA = byteArrayOf(0x11, 0x22, 0x33)
            val payloadB = byteArrayOf(0x44, 0x55, 0x66, 0x77, -0x01)

            FSDirectory.open(lTaxoTemp).use { lTDir ->
                FSDirectory.open(lIdxTemp).use { lIDir ->
                    LuceneDirectoryTaxonomyWriter(lTDir).use { lTw ->
                        IndexWriter(lIDir, IndexWriterConfig(StandardAnalyzer())).use { lIw ->
                            val doc = LuceneDocument().apply {
                                add(LuceneAssociationFacetField(BytesRef(payloadA), "raw", "alpha"))
                                add(LuceneAssociationFacetField(BytesRef(payloadB), "raw", "beta"))
                            }
                            lIw.addDocument(lCfg.build(lTw, doc))
                            lIw.commit()
                        }
                        lTw.commit()
                    }
                }
            }

            MMapDirectory(kTaxoTemp).use { kTDir ->
                MMapDirectory(kIdxTemp).use { kIDir ->
                    DirectoryTaxonomyWriter(kTDir).use { kTw ->
                        Lucene10IndexWriter(kIDir).use { kIw ->
                            val fields = TaxonomyAssociationFields.buildAssociationFields(
                                kTw,
                                kCfg,
                                AssociationFacetField(payloadA, "raw", "alpha"),
                                AssociationFacetField(payloadB, "raw", "beta"),
                            )
                            kIw.addDocument(Lucene10Document(fields))
                            kIw.commit()
                        }
                        kTw.commit()
                    }
                }
            }

            // Compare ParallelTaxonomyArrays and BinaryDocValues bytes verbatim against Lucene 10.6
            FSDirectory.open(lTaxoTemp).use { lTDir ->
                MMapDirectory(kTaxoTemp).use { kTDir ->
                    LuceneDirectoryTaxonomyReader(lTDir).use { lTr ->
                        DirectoryTaxonomyReader.open(kTDir).use { kTr ->
                            val lPta = lTr.parallelTaxonomyArrays
                            val kPta = kTr.getParallelTaxonomyArrays()
                            assertEquals(lTr.size, kTr.size)
                            for (i in 0 until lTr.size) {
                                assertEquals(lPta.parents().get(i), kPta.parents().get(i), "parent@$i")
                                assertEquals(lPta.children().get(i), kPta.children().get(i), "child@$i")
                                assertEquals(lPta.siblings().get(i), kPta.siblings().get(i), "sibling@$i")
                            }
                        }
                    }
                }
            }

            FSDirectory.open(lIdxTemp).use { lIDir ->
                MMapDirectory(kIdxTemp).use { kIDir ->
                    DirectoryReader.open(lIDir).use { lIr ->
                        Lucene10IndexReader.open(kIDir).use { kIr ->
                            val lDv = DocValues.getBinary(lIr.leaves().single().reader(), "\$raw_assoc")
                            val kDv = kIr.asStoreReader().leaves().single().reader.binaryDocValues("\$raw_assoc")!!
                            assertEquals(0, lDv.nextDoc())
                            assertEquals(0, kDv.nextDoc())
                            val lBytes = lDv.binaryValue()
                            val lCopy = ByteArray(lBytes.length) { i -> lBytes.bytes[lBytes.offset + i] }
                            assertContentEquals(lCopy, kDv.binaryValue())
                        }
                    }
                }
            }
        } finally {
            lTaxoTemp.toFile().deleteRecursively()
            kTaxoTemp.toFile().deleteRecursively()
            lIdxTemp.toFile().deleteRecursively()
            kIdxTemp.toFile().deleteRecursively()
        }
    }

    @Test
    fun reindexingEnrichedDirectoryTaxonomyWriterMatchesLucene106() {
        val lTemp = Files.createTempDirectory("kucene-l-reindexed")
        val kTemp = Files.createTempDirectory("kucene-k-reindexed")
        try {
            FSDirectory.open(lTemp).use { lDir ->
                LuceneReindexingEnrichedDirectoryTaxonomyWriter(lDir) { label, doc ->
                    doc.add(LuceneStoredField("tag", "v1:${label}"))
                }.use { lw ->
                    lw.addCategory(FacetLabel("a", "b"))
                    lw.addCategory(FacetLabel("a", "c"))
                    lw.commit()
                    lw.reindexWithNewOrdinalData { label, doc ->
                        doc.add(LuceneStoredField("tag", "v2:${label}"))
                    }
                }
            }

            MMapDirectory(kTemp).use { kDir ->
                ReindexingEnrichedDirectoryTaxonomyWriter(kDir) { path, fields ->
                    fields.add(IndexableField.Stored("tag", StoredValue.Text("v1:${path.joinToString("/")}")))
                }.use { kw ->
                    kw.addCategory("a", "b")
                    kw.addCategory("a", "c")
                    kw.commit()
                    kw.reindexWithNewOrdinalData { path, fields ->
                        fields.add(IndexableField.Stored("tag", StoredValue.Text("v2:${path.joinToString("/")}")))
                    }
                }
            }

            // Cross-open kucene's reindexed taxonomy directory using Lucene 10.6 DirectoryTaxonomyReader!
            FSDirectory.open(kTemp).use { fsK ->
                LuceneDirectoryTaxonomyReader(fsK).use { lReadK ->
                    FSDirectory.open(lTemp).use { fsL ->
                        LuceneDirectoryTaxonomyReader(fsL).use { lReadL ->
                            assertEquals(lReadL.size, lReadK.size)
                            for (ord in 0 until lReadL.size) {
                                assertEquals(lReadL.getPath(ord), lReadK.getPath(ord))
                                assertEquals(
                                    lReadL.parallelTaxonomyArrays.parents().get(ord),
                                    lReadK.parallelTaxonomyArrays.parents().get(ord),
                                )
                            }
                        }
                    }
                }
            }
        } finally {
            lTemp.toFile().deleteRecursively()
            kTemp.toFile().deleteRecursively()
        }
    }

    @Test
    fun concurrentSortedSetDocValuesFacetCountsMatchLucene106() {
        val tempDir = Files.createTempDirectory("kucene-conc-ssdv")
        val pool = Executors.newFixedThreadPool(2)
        try {
            val lCfg = LuceneFacetsConfig().apply {
                setHierarchical("cat", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
            }
            val kCfg = KuceneFacetsConfig().apply {
                setHierarchical("cat", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
            }

            FSDirectory.open(tempDir).use { dir ->
                IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { w ->
                    fun writeDoc(id: String, grp: String, catPath: Array<String>, tags: List<String>) {
                        val doc = LuceneDocument().apply {
                            add(LuceneStringField("id", id, LuceneField.Store.YES))
                            add(LuceneStringField("grp", grp, LuceneField.Store.NO))
                            add(SortedSetDocValuesFacetField("cat", *catPath))
                            for (t in tags) add(SortedSetDocValuesFacetField("tag", t))
                        }
                        w.addDocument(lCfg.build(doc))
                    }
                    // Commit two segments plus delete one doc in segment 0
                    writeDoc("1", "keep", arrayOf("books", "sci"), listOf("a", "b"))
                    writeDoc("2", "drop", arrayOf("books", "art"), listOf("c"))
                    w.commit()
                    writeDoc("3", "keep", arrayOf("books", "sci"), listOf("b"))
                    writeDoc("4", "other", arrayOf("music", "jazz"), listOf("a"))
                    w.deleteDocuments(Term("id", "2"))
                    w.commit()
                }
            }

            FSDirectory.open(tempDir).use { lDir ->
                MMapDirectory(tempDir).use { kDir ->
                    DirectoryReader.open(lDir).use { lr ->
                        Lucene10IndexReader.open(kDir).use { kr ->
                            val kStore = kr.asStoreReader()
                            val lState = LuceneDefaultSortedSetDocValuesReaderState(lr, lCfg)
                            val kState = DefaultSortedSetDocValuesReaderState(kStore, kCfg)

                            val executorDispatch: (List<() -> Unit>) -> Unit = { tasks ->
                                val futures = tasks.map { task -> pool.submit { task() } }
                                for (f in futures) f.get()
                            }

                            // 1. Browse all
                            val lConcAll = LuceneConcurrentSortedSetDocValuesFacetCounts(lState, pool)
                            val kConcAll = ConcurrentSortedSetDocValuesFacetCounts(kState, dispatch = executorDispatch)
                            assertEquals(lConcAll.getTopChildren(10, "cat")!!.value.toInt(), kConcAll.topChildren(10, "cat")!!.value)
                            assertEquals(
                                lConcAll.getAllChildren("cat", "books")!!.labelValues.map { it.label to it.value.toInt() },
                                kConcAll.allChildren("cat", "books")!!.labelValues.map { it.label to it.value },
                            )
                            assertEquals(
                                lConcAll.getTopChildren(10, "tag")!!.labelValues.map { it.label to it.value.toInt() },
                                kConcAll.topChildren(10, "tag")!!.labelValues.map { it.label to it.value },
                            )

                            // 2. Filtered FacetsCollector
                            val lSearcher = LuceneIndexSearcher(lr)
                            val kSearcher = KuceneIndexSearcher(kStore)
                            val lFc = FacetsCollectorManager.search(
                                lSearcher,
                                LuceneTermQuery(Term("grp", "keep")),
                                10,
                                FacetsCollectorManager(),
                            ).facetsCollector()
                            val kFc = FacetsCollector()
                            kSearcher.search(KuceneTermQuery("grp", "keep"), kFc)

                            val lConcFiltered = LuceneConcurrentSortedSetDocValuesFacetCounts(lState, lFc, pool)
                            val kConcFiltered = ConcurrentSortedSetDocValuesFacetCounts(kState, kFc, executorDispatch)
                            assertEquals(
                                lConcFiltered.getAllDims(10).map { it.dim to it.value.toInt() },
                                kConcFiltered.allDims(10).map { it.dim to it.value },
                            )
                            val lBooks = lConcFiltered.getSpecificValue("cat", "books", "sci").toInt()
                            assertNotNull(kConcFiltered.topChildren(5, "tag"))
                            assertEquals(lBooks, kConcFiltered.specificValue("cat", "books", "sci"))
                        }
                    }
                }
            }
        } finally {
            pool.shutdownNow()
            tempDir.toFile().deleteRecursively()
        }
    }
}
