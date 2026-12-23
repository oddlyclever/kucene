package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.DrillDownQuery
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.compat.lucene.StoredValue
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.facet.FacetField
import org.apache.lucene.facet.FacetResult as LuceneFacetResult
import org.apache.lucene.facet.FacetsCollectorManager
import org.apache.lucene.facet.FacetsConfig as LuceneFacetsConfig
import org.apache.lucene.facet.taxonomy.FastTaxonomyFacetCounts as LuceneFastTaxonomyFacetCounts
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyReader as LuceneDirectoryTaxonomyReader
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter as LuceneDirectoryTaxonomyWriter
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneTaxonomyFacetsParityTest {

    private fun normalize(res: LuceneFacetResult?): Pair<Int, List<LabelAndValue>>? {
        if (res == null) return null
        return res.value.toInt() to res.labelValues.map { LabelAndValue(it.label, it.value.toInt()) }
    }

    private fun normalize(res: FacetResult?): Pair<Int, List<LabelAndValue>>? {
        if (res == null) return null
        return res.value to res.labelValues
    }

    private fun toSortedSet(res: LuceneFacetResult?): Pair<Int, Set<LabelAndValue>>? {
        if (res == null) return null
        return res.value.toInt() to res.labelValues.mapTo(HashSet()) { LabelAndValue(it.label, it.value.toInt()) }
    }

    private fun toSortedSet(res: FacetResult?): Pair<Int, Set<LabelAndValue>>? {
        if (res == null) return null
        return res.value to res.labelValues.toHashSet()
    }

    @Test
    fun luceneWrittenTaxonomyReadsAndCountsIdenticallyInKucene() {
        val indexDir = Files.createTempDirectory("kucene-taxo-idx-l2k")
        val taxoDir = Files.createTempDirectory("kucene-taxo-dir-l2k")
        try {
            val lCfg = LuceneFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
                setMultiValued("flag", true)
                setHierarchical("treeMv", true)
                setMultiValued("treeMv", true)
            }
            val kCfg = TaxonomyFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
                setMultiValued("flag", true)
                setHierarchical("treeMv", true)
                setMultiValued("treeMv", true)
            }

            FSDirectory.open(indexDir).use { lIdxFs ->
                FSDirectory.open(taxoDir).use { lTaxoFs ->
                    LuceneDirectoryTaxonomyWriter(lTaxoFs).use { lTaxoWriter ->
                        IndexWriter(lIdxFs, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                            fun addDoc(
                                id: String,
                                body: String,
                                author: String,
                                date: Array<String>,
                                tags: List<String>,
                                flags: List<String>,
                                tree: List<Array<String>>,
                            ) {
                                val doc = Document()
                                doc.add(StringField("id", id, Field.Store.YES))
                                doc.add(TextField("body", body, Field.Store.NO))
                                doc.add(FacetField("author", author))
                                doc.add(FacetField("date", *date))
                                for (t in tags) doc.add(FacetField("tag", t))
                                for (f in flags) doc.add(FacetField("flag", f))
                                for (tr in tree) doc.add(FacetField("treeMv", *tr))
                                writer.addDocument(lCfg.build(lTaxoWriter, doc))
                            }

                            addDoc("d0", "search fast", "alice", arrayOf("2024", "05", "01"), listOf("java", "kotlin"), listOf("x"), listOf(arrayOf("a", "b")))
                            addDoc("d1", "search slow", "bob", arrayOf("2024", "05", "02"), listOf("kotlin"), listOf("x", "y"), listOf(arrayOf("a", "c"), arrayOf("d", "e")))
                            writer.commit() // force 2 segments
                            lTaxoWriter.commit()
                            addDoc("d2", "search guide", "alice", arrayOf("2024", "06", "10"), listOf("rust", "kotlin"), listOf("y"), listOf(arrayOf("a", "b")))
                            addDoc("d3", "other topic", "carol", arrayOf("2025", "01", "01"), listOf("go"), listOf("z"), listOf(arrayOf("d", "e")))
                            addDoc("d4", "search deleted", "alice", arrayOf("2024", "05", "01"), listOf("java"), listOf("x"), listOf(arrayOf("a", "b")))
                            writer.deleteDocuments(Term("id", "d4"))
                            writer.commit()
                            lTaxoWriter.commit()
                        }
                    }

                    DirectoryReader.open(lIdxFs).use { lReader ->
                        LuceneDirectoryTaxonomyReader(lTaxoFs).use { lTaxoReader ->
                            val lSearcher = LuceneIndexSearcher(lReader)
                            Lucene10IndexReader.open(MMapDirectory(indexDir)).use { kReader ->
                                DirectoryTaxonomyReader.open(MMapDirectory(taxoDir)).use { kTaxoReader ->
                                    assertEquals(lTaxoReader.size, kTaxoReader.size)
                                    val lParents = lTaxoReader.parallelTaxonomyArrays.parents()
                                    for (ord in 0 until lTaxoReader.size) {
                                        assertEquals(lParents.get(ord), kTaxoReader.getParent(ord))
                                        val lPath = lTaxoReader.getPath(ord).components.toList()
                                        assertEquals(lPath, kTaxoReader.getPath(ord))
                                        assertEquals(ord, kTaxoReader.getOrdinal(lPath))
                                    }

                                    val kStoreReader = kReader.asStoreReader()
                                    val kSearcher = KuceneIndexSearcher(kStoreReader)

                                    // Filtered query ("body:search") + MatchAllDocsQuery
                                    for (filterTerm in listOf(null, "search")) {
                                        val lQuery = if (filterTerm == null) LuceneMatchAllDocsQuery() else LuceneTermQuery(Term("body", filterTerm))
                                        val lFc = FacetsCollectorManager.search(lSearcher, lQuery, 10, FacetsCollectorManager()).facetsCollector()
                                        val lFacets = LuceneFastTaxonomyFacetCounts(lTaxoReader, lCfg, lFc)

                                        val kDocs =
                                            if (filterTerm == null) null
                                            else kSearcher.search(KuceneTermQuery("body", filterTerm), 100).scoreDocs.map { it.docId }
                                        val kFacets = FastTaxonomyFacetCounts(kReader, kTaxoReader, kCfg, kDocs)

                                        for (dim in listOf("author", "date", "tag", "flag", "treeMv")) {
                                            assertEquals(
                                                normalize(lFacets.getTopChildren(10, dim)),
                                                normalize(kFacets.topChildren(10, dim)),
                                                "topChildren mismatch for dim='$dim' filter=$filterTerm",
                                            )
                                            assertEquals(
                                                toSortedSet(lFacets.getAllChildren(dim)),
                                                toSortedSet(kFacets.allChildren(dim)),
                                                "allChildren mismatch for dim='$dim' filter=$filterTerm",
                                            )
                                        }
                                        assertEquals(
                                            normalize(lFacets.getTopChildren(10, "date", "2024", "05")),
                                            normalize(kFacets.topChildren(10, "date", "2024", "05")),
                                        )
                                        assertEquals(
                                            lFacets.getSpecificValue("date", "2024").toInt(),
                                            kFacets.specificValue("date", "2024"),
                                        )
                                        assertEquals(
                                            lFacets.getSpecificValue("tag").toInt(),
                                            kFacets.specificValue("tag"),
                                        )
                                        assertEquals(
                                            lFacets.getAllDims(10).map { it.dim to normalize(it) },
                                            kFacets.allDims(10).map { it.dim to normalize(it) },
                                        )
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
    fun kuceneWrittenTaxonomyReadsAndCountsIdenticallyInLucene() {
        val indexDir = Files.createTempDirectory("kucene-taxo-idx-k2l")
        val taxoDir = Files.createTempDirectory("kucene-taxo-dir-k2l")
        try {
            val kCfg = TaxonomyFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
            }
            val lCfg = LuceneFacetsConfig().apply {
                setHierarchical("date", true)
                setMultiValued("tag", true)
                setRequireDimCount("tag", true)
            }

            DirectoryTaxonomyWriter(MMapDirectory(taxoDir)).use { kTaxoWriter ->
                Lucene10IndexWriter(MMapDirectory(indexDir)).use { kWriter ->
                    fun addDoc(id: String, body: String, author: String, date: Array<String>, tags: List<String>) {
                        val fields = ArrayList<IndexableField>()
                        fields.add(IndexableField.Indexed.keyword("id", id))
                        fields.add(IndexableField.Stored("id", StoredValue.Text(id)))
                        fields.add(
                            IndexableField.Indexed(
                                "body",
                                body.split(' ').mapIndexed { pos, t -> TokenOccurrence(t.encodeToByteArray(), pos) },
                            ),
                        )
                        val specs = ArrayList<FacetFieldSpec>()
                        specs.add(FacetFieldSpec("author", author))
                        specs.add(FacetFieldSpec("date", date.toList()))
                        for (t in tags) specs.add(FacetFieldSpec("tag", t))
                        fields.addAll(kCfg.buildFields(kTaxoWriter, specs))
                        kWriter.addDocument(Lucene10Document(fields))
                    }

                    addDoc("k0", "alpha search", "alice", arrayOf("2024", "05"), listOf("java", "kotlin"))
                    addDoc("k1", "beta search", "bob", arrayOf("2024", "06"), listOf("kotlin"))
                    kWriter.commit()
                }
                kTaxoWriter.commit()
            }

            // Second write session appending categories to existing Kucene taxonomy
            DirectoryTaxonomyWriter(MMapDirectory(taxoDir)).use { kTaxoWriter ->
                Lucene10IndexWriter(MMapDirectory(indexDir)).use { kWriter ->
                    val fields = ArrayList<IndexableField>()
                    fields.add(IndexableField.Indexed.keyword("id", "k2"))
                    fields.add(IndexableField.Stored("id", StoredValue.Text("k2")))
                    fields.add(
                        IndexableField.Indexed(
                            "body",
                            listOf(TokenOccurrence("gamma".encodeToByteArray(), 0), TokenOccurrence("search".encodeToByteArray(), 1)),
                        ),
                    )
                    fields.addAll(
                        kCfg.buildFields(
                            kTaxoWriter,
                            FacetFieldSpec("author", "alice"),
                            FacetFieldSpec("date", "2025", "01"),
                            FacetFieldSpec("tag", "rust"),
                        ),
                    )
                    kWriter.addDocument(Lucene10Document(fields))
                    kWriter.commit()
                }
                kTaxoWriter.commit()
            }

            FSDirectory.open(indexDir).use { lIdxFs ->
                FSDirectory.open(taxoDir).use { lTaxoFs ->
                    DirectoryReader.open(lIdxFs).use { lReader ->
                        LuceneDirectoryTaxonomyReader(lTaxoFs).use { lTaxoReader ->
                            val lSearcher = LuceneIndexSearcher(lReader)
                            val lFc = FacetsCollectorManager.search(lSearcher, LuceneMatchAllDocsQuery(), 10, FacetsCollectorManager()).facetsCollector()
                            val lFacets = LuceneFastTaxonomyFacetCounts(lTaxoReader, lCfg, lFc)

                            Lucene10IndexReader.open(MMapDirectory(indexDir)).use { kReader ->
                                DirectoryTaxonomyReader.open(MMapDirectory(taxoDir)).use { kTaxoReader ->
                                    assertEquals(lTaxoReader.size, kTaxoReader.size)
                                    val kFacets = FastTaxonomyFacetCounts(kReader, kTaxoReader, kCfg)

                                    for (dim in listOf("author", "date", "tag")) {
                                        assertEquals(
                                            normalize(lFacets.getTopChildren(10, dim)),
                                            normalize(kFacets.topChildren(10, dim)),
                                            "topChildren mismatch for dim='$dim'",
                                        )
                                    }
                                    assertEquals(
                                        lFacets.getAllDims(10).map { it.dim to normalize(it) },
                                        kFacets.allDims(10).map { it.dim to normalize(it) },
                                    )

                                    // Verify drill-down search works via Kucene IndexSearcher
                                    val kSearcher = KuceneIndexSearcher(kReader.asStoreReader())
                                    val ddq = DrillDownQuery(baseQuery = KuceneTermQuery("body", "search"))
                                    ddq.add("date", "2024")
                                    val hits = kSearcher.search(ddq, 10)
                                    assertEquals(listOf("k0", "k1"), hits.scoreDocs.mapNotNull { kSearcher.storedDocument(it.docId).get("id") }.sorted())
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
}
