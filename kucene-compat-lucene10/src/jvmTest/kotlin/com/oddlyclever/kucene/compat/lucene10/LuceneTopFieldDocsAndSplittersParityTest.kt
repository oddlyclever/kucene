package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.FieldDoc
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TopDocs
import com.oddlyclever.kucene.TopFieldDocs
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.BinaryDocValuesField
import org.apache.lucene.document.Document
import org.apache.lucene.document.DoubleDocValuesField
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.misc.index.IndexSplitter as LuceneIndexSplitter
import org.apache.lucene.misc.index.MultiPassIndexSplitter as LuceneMultiPassIndexSplitter
import org.apache.lucene.misc.index.PKIndexSplitter as LucenePKIndexSplitter
import org.apache.lucene.search.BinarySortField as LuceneBinarySortField
import org.apache.lucene.search.FieldDoc as LuceneFieldDoc
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TopDocs as LuceneTopDocs
import org.apache.lucene.search.TopFieldDocs as LuceneTopFieldDocs
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import java.nio.file.Path
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneTopFieldDocsAndSplittersParityTest {

    private fun copyDir(src: Path, dst: Path) {
        Files.list(src).use { stream ->
            for (file in stream) {
                if (Files.isRegularFile(file) && file.fileName.toString() != "write.lock") {
                    Files.copy(file, dst.resolve(file.fileName))
                }
            }
        }
    }

    @Test
    fun topFieldDocsMergeAndSearchAfterParityWithLucene() {
        val root = Files.createTempDirectory("kucene-tfd-merge-parity")
        try {
            val s0Path = Files.createDirectory(root.resolve("shard0"))
            val s1Path = Files.createDirectory(root.resolve("shard1"))

            FSDirectory.open(s0Path).use { fs ->
                IndexWriter(fs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                    fun add(id: String, body: String, rank: Long, scoreVal: Double, tag: String?, bin: ByteArray?) {
                        val d = Document().apply {
                            add(StringField("id", id, Field.Store.YES))
                            add(TextField("body", body, Field.Store.NO))
                            add(NumericDocValuesField("rank", rank))
                            add(DoubleDocValuesField("weight", scoreVal))
                            if (tag != null) add(SortedDocValuesField("tag", BytesRef(tag)))
                            if (bin != null) add(BinaryDocValuesField("raw", BytesRef(bin)))
                        }
                        iw.addDocument(d)
                    }
                    add("s0_0", "search engine", 10L, 1.5, "beta", byteArrayOf(0x02, 0x01))
                    add("s0_1", "search fast engine", 20L, 2.5, null, null)
                    add("s0_2", "lucene search", 10L, 3.5, "alpha", byteArrayOf(0x01, 0x05))
                    iw.commit()
                }
            }

            FSDirectory.open(s1Path).use { fs ->
                IndexWriter(fs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                    fun add(id: String, body: String, rank: Long, scoreVal: Double, tag: String?, bin: ByteArray?) {
                        val d = Document().apply {
                            add(StringField("id", id, Field.Store.YES))
                            add(TextField("body", body, Field.Store.NO))
                            add(NumericDocValuesField("rank", rank))
                            add(DoubleDocValuesField("weight", scoreVal))
                            if (tag != null) add(SortedDocValuesField("tag", BytesRef(tag)))
                            if (bin != null) add(BinaryDocValuesField("raw", BytesRef(bin)))
                        }
                        iw.addDocument(d)
                    }
                    add("s1_0", "search", 10L, 1.5, "alpha", byteArrayOf(0x01, 0x02))
                    add("s1_1", "kucene search", 15L, 0.5, null, byteArrayOf(0x03, 0x00))
                    iw.commit()
                }
            }

            FSDirectory.open(s0Path).use { l0Fs ->
                FSDirectory.open(s1Path).use { l1Fs ->
                    DirectoryReader.open(l0Fs).use { l0Reader ->
                        DirectoryReader.open(l1Fs).use { l1Reader ->
                            Lucene10IndexReader.open(MMapDirectory(s0Path)).asStoreReader().use { k0Reader ->
                                Lucene10IndexReader.open(MMapDirectory(s1Path)).asStoreReader().use { k1Reader ->
                                    val ls0 = LuceneIndexSearcher(l0Reader)
                                    val ls1 = LuceneIndexSearcher(l1Reader)
                                    val ks0 = IndexSearcher(k0Reader)
                                    val ks1 = IndexSearcher(k1Reader)

                                    val sortPairs = listOf(
                                        LuceneSort(
                                            LuceneSortField("rank", LuceneSortField.Type.LONG),
                                            LuceneSortField("weight", LuceneSortField.Type.DOUBLE, true),
                                            LuceneSortField.FIELD_DOC,
                                        ) to Sort.of(
                                            SortField.Numeric("rank"),
                                            SortField.DoubleField("weight", reverse = true),
                                            SortField.Doc(),
                                        ),
                                        LuceneSort(
                                            LuceneSortField("tag", LuceneSortField.Type.STRING).apply {
                                                missingValue = LuceneSortField.STRING_LAST
                                            },
                                            LuceneSortField("rank", LuceneSortField.Type.LONG, true),
                                        ) to Sort.of(
                                            SortField.StringField("tag", missingLast = true),
                                            SortField.Numeric("rank", reverse = true),
                                        ),
                                        LuceneSort(
                                            LuceneBinarySortField("raw", true, LuceneSortField.STRING_LAST),
                                            LuceneSortField.FIELD_DOC,
                                        ) to Sort.of(
                                            SortField.Binary("raw", reverse = true, missingLast = true),
                                            SortField.Doc(),
                                        ),
                                    )

                                    val lq = LuceneTermQuery(LuceneTerm("body", "search"))
                                    val kq = TermQuery("body", "search")

                                    for ((lSort, kSort) in sortPairs) {
                                        val lt0 = ls0.search(lq, 10, lSort)
                                        val lt1 = ls1.search(lq, 10, lSort)
                                        val kt0 = ks0.searchFieldDocs(kq, 10, kSort)
                                        val kt1 = ks1.searchFieldDocs(kq, 10, kSort)

                                        assertEquals(lt0.scoreDocs.map { it.doc }, kt0.fieldDocs.map { it.docId })
                                        assertEquals(lt1.scoreDocs.map { it.doc }, kt1.fieldDocs.map { it.docId })

                                        // Tag shardIndex explicitly on both Lucene and Kucene hits before merging
                                        fun tagLucene(tfd: LuceneTopFieldDocs, sIdx: Int): LuceneTopFieldDocs =
                                            LuceneTopFieldDocs(
                                                tfd.totalHits,
                                                Array(tfd.scoreDocs.size) { i ->
                                                    val fd = tfd.scoreDocs[i] as LuceneFieldDoc
                                                    LuceneFieldDoc(fd.doc, fd.score, fd.fields, sIdx)
                                                },
                                                tfd.fields,
                                            )

                                        fun tagKucene(tfd: TopFieldDocs, sIdx: Int): TopFieldDocs =
                                            tfd.copy(fieldDocs = tfd.fieldDocs.map { it.copy(shardIndex = sIdx) })

                                        for ((start, topN) in listOf(0 to 5, 1 to 3, 2 to 2)) {
                                            val lMerged = LuceneTopDocs.merge(
                                                lSort,
                                                start,
                                                topN,
                                                arrayOf(tagLucene(lt0, 0), tagLucene(lt1, 1)),
                                            )
                                            val kMerged = TopDocs.merge(
                                                kSort,
                                                start,
                                                topN,
                                                listOf(tagKucene(kt0, 0), tagKucene(kt1, 1)),
                                            )
                                            assertEquals(lMerged.totalHits.value.toInt(), kMerged.totalHits)
                                            assertEquals(
                                                lMerged.scoreDocs.map { it.shardIndex to it.doc },
                                                kMerged.fieldDocs.map { it.shardIndex to it.docId },
                                            )
                                        }

                                        // Verify searchAfter(FieldDoc) parity on shard 0
                                        val lAfter = lt0.scoreDocs[0] as LuceneFieldDoc
                                        val kAfter = kt0.fieldDocs[0]
                                        val lPage2 = ls0.searchAfter(lAfter, lq, 2, lSort)
                                        val kPage2 = ks0.searchAfterFieldDocs(kAfter, kq, 2, kSort)
                                        assertEquals(
                                            lPage2.scoreDocs.map { it.doc },
                                            kPage2.fieldDocs.map { it.docId },
                                        )
                                    }

                                    // Verify score-bearing sort parity
                                    val lScoreSort = LuceneSort(LuceneSortField.FIELD_SCORE, LuceneSortField.FIELD_DOC)
                                    val kScoreSort = Sort.of(SortField.Score(), SortField.Doc())
                                    val lS = ls0.search(lq, 10, lScoreSort)
                                    val kS = ks0.searchFieldDocs(kq, 10, kScoreSort)
                                    assertEquals(lS.scoreDocs.map { it.doc }, kS.fieldDocs.map { it.docId })
                                    for (i in lS.scoreDocs.indices) {
                                        val lf = (lS.scoreDocs[i] as LuceneFieldDoc).fields[0] as Float
                                        val kf = kS.fieldDocs[i].fields[0] as Float
                                        assertEquals(0, (abs(lf - kf) < 1e-6f).let { if (it) 0 else 1 })
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun indexSplittersParityWithLuceneMisc() {
        val root = Files.createTempDirectory("kucene-splitters-parity")
        try {
            val srcLucene = Files.createDirectory(root.resolve("srcLucene"))
            val srcKucene = Files.createDirectory(root.resolve("srcKucene"))

            FSDirectory.open(srcLucene).use { fs ->
                IndexWriter(fs, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                    fun add(id: String) {
                        iw.addDocument(
                            Document().apply {
                                add(StringField("id", id, Field.Store.YES))
                                add(TextField("body", "lucene misc split $id", Field.Store.NO))
                            },
                        )
                    }
                    add("d01")
                    add("d02")
                    add("d03")
                    iw.commit() // segment 0

                    add("d04")
                    add("d_del")
                    add("d05")
                    add("d06")
                    iw.commit() // segment 1
                    iw.deleteDocuments(LuceneTerm("id", "d_del"))
                    iw.commit() // write live docs for segment 1
                }
            }
            copyDir(srcLucene, srcKucene)

            fun luceneStoredIds(dir: Path): List<String> =
                FSDirectory.open(dir).use { fs ->
                    DirectoryReader.open(fs).use { r ->
                        val s = LuceneIndexSearcher(r)
                        val sf = s.storedFields()
                        s.search(LuceneMatchAllDocsQuery(), 100).scoreDocs.map { sf.document(it.doc).get("id") }
                    }
                }

            // 1. MultiPassIndexSplitter round-robin and sequential parity
            for (seq in listOf(false, true)) {
                val lOutPaths = List(2) { Files.createDirectory(root.resolve("lMp_${seq}_$it")) }
                val kOutPaths = List(2) { Files.createDirectory(root.resolve("kMp_${seq}_$it")) }
                FSDirectory.open(srcLucene).use { lFs ->
                    DirectoryReader.open(lFs).use { lr ->
                        val lOuts = lOutPaths.map { FSDirectory.open(it) }.toTypedArray()
                        try {
                            LuceneMultiPassIndexSplitter().split(lr, lOuts, seq)
                        } finally {
                            lOuts.forEach { it.close() }
                        }
                    }
                }
                MultiPassIndexSplitter.split(
                    srcDir = MMapDirectory(srcKucene),
                    outputs = kOutPaths.map { MMapDirectory(it) },
                    sequential = seq,
                )
                for (i in 0..1) {
                    assertEquals(luceneStoredIds(lOutPaths[i]), luceneStoredIds(kOutPaths[i]))
                }
            }

            // 2. PKIndexSplitter parity by midTerm
            val lPk1 = Files.createDirectory(root.resolve("lPk1"))
            val lPk2 = Files.createDirectory(root.resolve("lPk2"))
            val kPk1 = Files.createDirectory(root.resolve("kPk1"))
            val kPk2 = Files.createDirectory(root.resolve("kPk2"))
            FSDirectory.open(srcLucene).use { sFs ->
                FSDirectory.open(lPk1).use { p1 ->
                    FSDirectory.open(lPk2).use { p2 ->
                        LucenePKIndexSplitter(sFs, p1, p2, LuceneTerm("id", "d04")).split()
                    }
                }
            }
            PKIndexSplitter(MMapDirectory(srcKucene), MMapDirectory(kPk1), MMapDirectory(kPk2), Term("id", "d04")).split()
            assertEquals(luceneStoredIds(lPk1), luceneStoredIds(kPk1))
            assertEquals(luceneStoredIds(lPk2), luceneStoredIds(kPk2))

            // 3. IndexSplitter parity (split segment 1, then remove segment 0)
            val lIdxSplitDir = Files.createDirectory(root.resolve("lIdxSplit"))
            val kIdxSplitDir = Files.createDirectory(root.resolve("kIdxSplit"))
            val lSegSplitter = LuceneIndexSplitter(srcLucene)
            val kSegSplitter = IndexSplitter(MMapDirectory(srcKucene))
            val lSegNames = (0 until lSegSplitter.infos.size()).map { lSegSplitter.infos.info(it).info.name }
            val kSegNames = kSegSplitter.listSegments().map { it.name }
            assertEquals(lSegNames, kSegNames)

            lSegSplitter.split(lIdxSplitDir, arrayOf(lSegNames[1]))
            kSegSplitter.split(MMapDirectory(kIdxSplitDir), kSegNames[1])
            assertEquals(luceneStoredIds(lIdxSplitDir), luceneStoredIds(kIdxSplitDir))

            lSegSplitter.remove(arrayOf(lSegNames[0]))
            kSegSplitter.remove(kSegNames[0])
            assertEquals(luceneStoredIds(srcLucene), luceneStoredIds(srcKucene))
        } finally {
            root.toFile().deleteRecursively()
        }
    }
}
