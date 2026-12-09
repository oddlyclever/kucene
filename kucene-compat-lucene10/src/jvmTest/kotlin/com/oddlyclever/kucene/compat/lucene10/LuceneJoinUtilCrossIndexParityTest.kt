package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.JoinNumericType as KuceneJoinNumericType
import com.oddlyclever.kucene.JoinScoreMode as KuceneJoinScoreMode
import com.oddlyclever.kucene.JoinUtil as KuceneJoinUtil
import com.oddlyclever.kucene.Sort as KuceneSort
import com.oddlyclever.kucene.SortField as KuceneSortField
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.IntPoint
import org.apache.lucene.document.LongPoint
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.SortedNumericDocValuesField
import org.apache.lucene.document.SortedSetDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.join.JoinUtil as LuceneJoinUtil
import org.apache.lucene.search.join.ScoreMode as LuceneJoinScoreMode
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneJoinUtilCrossIndexParityTest {

    private fun buildFromIndex(dir: Path) {
        fun doc(id: String, body: String, fk: String?, mfk: List<String>, nf: Long?, mnf: List<Long>): Document =
            Document().apply {
                add(StringField("id", id, Field.Store.YES))
                add(TextField("body", body, Field.Store.NO))
                if (fk != null) add(SortedDocValuesField("fk", BytesRef(fk)))
                for (t in mfk) add(SortedSetDocValuesField("mfk", BytesRef(t)))
                if (nf != null) add(NumericDocValuesField("nf", nf))
                for (v in mnf) add(SortedNumericDocValuesField("mnf", v))
            }

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                writer.addDocument(doc("f0", "kotlin", "g1", listOf("g1", "g2"), 10L, listOf(10L, 20L)))
                writer.addDocument(doc("f1", "kotlin kotlin", "g1", listOf("g2"), 10L, listOf(20L)))
                writer.addDocument(doc("f_del", "kotlin", "g3", listOf("g3"), 99L, listOf(99L)))
                writer.commit()

                writer.addDocument(doc("f2", "kotlin search", "g2", listOf("g2", "g4"), 30L, listOf(30L)))
                writer.addDocument(doc("f3", "other", "g1", listOf("g1"), 10L, listOf(10L)))
                writer.commit()

                writer.deleteDocuments(Term("id", "f_del"))
                writer.commit()
            }
        }
    }

    private fun buildToIndex(dir: Path) {
        fun doc(id: String, pks: List<String>, nps: List<Long>): Document = Document().apply {
            add(StringField("id", id, Field.Store.YES))
            for (p in pks) add(StringField("pk", p, Field.Store.NO))
            for (n in nps) {
                add(LongPoint("npk", n))
                add(IntPoint("ipk", n.toInt()))
            }
        }

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                writer.addDocument(doc("t0", listOf("g1"), listOf(10L)))
                writer.addDocument(doc("t1", listOf("g2"), listOf(20L)))
                writer.addDocument(doc("t_del", listOf("g1"), listOf(10L)))
                writer.commit()

                writer.addDocument(doc("t2", listOf("g1", "g2"), listOf(10L, 30L)))
                writer.addDocument(doc("t3", listOf("unused"), listOf(99L)))
                writer.commit()

                writer.deleteDocuments(Term("id", "t_del"))
                writer.commit()
            }
        }
    }

    @Test
    fun crossIndexJoinUtilTermAndNumericMatchLucene10() {
        val fromDir = Files.createTempDirectory("kucene_joinutil_from")
        val toDir = Files.createTempDirectory("kucene_joinutil_to")
        try {
            buildFromIndex(fromDir)
            buildToIndex(toDir)

            FSDirectory.open(fromDir).use { lFromDir ->
                FSDirectory.open(toDir).use { lToDir ->
                    DirectoryReader.open(lFromDir).use { lFromReader ->
                        DirectoryReader.open(lToDir).use { lToReader ->
                            Lucene10IndexReader.open(MMapDirectory(fromDir)).use { kFromBase ->
                                Lucene10IndexReader.open(MMapDirectory(toDir)).use { kToBase ->
                                    val lFrom = LuceneIndexSearcher(lFromReader)
                                    val lTo = LuceneIndexSearcher(lToReader)
                                    val kFrom = KuceneIndexSearcher(kFromBase.asStoreReader())
                                    val kTo = KuceneIndexSearcher(kToBase.asStoreReader())

                                    val modes = listOf(
                                        LuceneJoinScoreMode.None to KuceneJoinScoreMode.None,
                                        LuceneJoinScoreMode.Avg to KuceneJoinScoreMode.Avg,
                                        LuceneJoinScoreMode.Max to KuceneJoinScoreMode.Max,
                                        LuceneJoinScoreMode.Min to KuceneJoinScoreMode.Min,
                                        LuceneJoinScoreMode.Total to KuceneJoinScoreMode.Total,
                                    )
                                    val lFromQuery = LuceneTermQuery(Term("body", "kotlin"))
                                    val kFromQuery = KuceneTermQuery("body", "kotlin")

                                    for ((lMode, kMode) in modes) {
                                        for (multivalued in listOf(false, true)) {
                                            val fromField = if (multivalued) "mfk" else "fk"
                                            val lq = LuceneJoinUtil.createJoinQuery(fromField, multivalued, "pk", lFromQuery, lFrom, lMode)
                                            val kq = KuceneJoinUtil.createJoinQuery(fromField, multivalued, "pk", kFromQuery, kFrom, kMode)

                                            val lTop = lTo.search(lq, 10)
                                            val kTop = kTo.search(kq, 10)
                                            assertEquals(
                                                lTop.scoreDocs.map { it.doc to it.score },
                                                kTop.scoreDocs.map { it.docId to it.score.toFloat() },
                                                "term join mismatch mode=$kMode multi=$multivalued",
                                            )
                                        }

                                        for (multivalued in listOf(false, true)) {
                                            val fromField = if (multivalued) "mnf" else "nf"
                                            val lq = LuceneJoinUtil.createJoinQuery(fromField, multivalued, "npk", java.lang.Long::class.java, lFromQuery, lFrom, lMode)
                                            val kq = KuceneJoinUtil.createJoinQuery(fromField, multivalued, "npk", KuceneJoinNumericType.Long, kFromQuery, kFrom, kMode)

                                            val lTop = lTo.search(lq, 10)
                                            val kTop = kTo.search(kq, 10)
                                            assertEquals(
                                                lTop.scoreDocs.map { it.doc to it.score },
                                                kTop.scoreDocs.map { it.docId to it.score.toFloat() },
                                                "numeric join mismatch mode=$kMode multi=$multivalued",
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            fromDir.toFile().deleteRecursively()
            toDir.toFile().deleteRecursively()
        }
    }
}
