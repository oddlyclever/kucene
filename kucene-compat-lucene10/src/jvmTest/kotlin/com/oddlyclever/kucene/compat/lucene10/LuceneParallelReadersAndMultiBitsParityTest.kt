package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BooleanClause
import com.oddlyclever.kucene.BooleanQuery as KuceneBooleanQuery
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.Occur
import com.oddlyclever.kucene.Sort as KuceneSort
import com.oddlyclever.kucene.SortField as KuceneSortField
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import com.oddlyclever.kucene.store.index.MultiBits as KuceneMultiBits
import com.oddlyclever.kucene.store.index.ParallelCompositeReader as KuceneParallelCompositeReader
import com.oddlyclever.kucene.store.index.ReaderUtil as KuceneReaderUtil
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LogDocMergePolicy
import org.apache.lucene.index.MultiBits as LuceneMultiBits
import org.apache.lucene.index.ParallelCompositeReader as LuceneParallelCompositeReader
import org.apache.lucene.index.ReaderUtil as LuceneReaderUtil
import org.apache.lucene.index.Term
import org.apache.lucene.search.BooleanClause as LuceneBooleanClause
import org.apache.lucene.search.BooleanQuery as LuceneBooleanQuery
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.store.FSDirectory
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneParallelReadersAndMultiBitsParityTest {

    private fun buildAlignedIndexes(dirA: Path, dirB: Path) {
        fun cfg() = IndexWriterConfig(StandardAnalyzer()).apply { mergePolicy = LogDocMergePolicy() }

        FSDirectory.open(dirA).use { dA ->
            IndexWriter(dA, cfg()).use { w ->
                w.addDocument(Document().apply { add(StringField("id", "0", Field.Store.YES)); add(TextField("title", "kotlin search", Field.Store.YES)); add(TextField("shared", "fromA", Field.Store.NO)) })
                w.addDocument(Document().apply { add(StringField("id", "1", Field.Store.YES)); add(TextField("title", "kotlin deleted", Field.Store.YES)); add(TextField("shared", "fromA", Field.Store.NO)) })
                w.commit()
                w.addDocument(Document().apply { add(StringField("id", "2", Field.Store.YES)); add(TextField("title", "kotlin engine", Field.Store.YES)); add(TextField("shared", "fromA", Field.Store.NO)) })
                w.commit()
                w.deleteDocuments(Term("id", "1"))
                w.commit()
            }
        }
        FSDirectory.open(dirB).use { dB ->
            IndexWriter(dB, cfg()).use { w ->
                w.addDocument(Document().apply { add(StringField("tag", "fast", Field.Store.YES)); add(NumericDocValuesField("rank", 10L)); add(TextField("shared", "fromB", Field.Store.NO)) })
                w.addDocument(Document().apply { add(StringField("tag", "fast", Field.Store.YES)); add(NumericDocValuesField("rank", 99L)); add(TextField("shared", "fromB", Field.Store.NO)) })
                w.commit()
                w.addDocument(Document().apply { add(StringField("tag", "fast", Field.Store.YES)); add(NumericDocValuesField("rank", 30L)); add(TextField("shared", "fromB", Field.Store.NO)) })
                w.commit()
            }
        }
    }

    @Test
    fun parallelCompositeReaderMultiBitsAndReaderUtilMatchLucene10() {
        val dirA = Files.createTempDirectory("kucene_parallel_a")
        val dirB = Files.createTempDirectory("kucene_parallel_b")
        try {
            buildAlignedIndexes(dirA, dirB)

            FSDirectory.open(dirA).use { lDirA ->
                FSDirectory.open(dirB).use { lDirB ->
                    DirectoryReader.open(lDirA).use { lRA ->
                        DirectoryReader.open(lDirB).use { lRB ->
                            Lucene10IndexReader.open(MMapDirectory(dirA)).use { kRA ->
                                Lucene10IndexReader.open(MMapDirectory(dirB)).use { kRB ->
                                    LuceneParallelCompositeReader(false, lRA, lRB).use { lPar ->
                                        KuceneParallelCompositeReader(false, kRA.asStoreReader(), kRB.asStoreReader()).use { kPar ->
                                            assertEquals(lPar.maxDoc(), kPar.maxDoc)
                                            assertEquals(lPar.numDocs(), kPar.numDocs)

                                            // MultiBits & ReaderUtil parity
                                            val lLive = assertNotNull(LuceneMultiBits.getLiveDocs(lPar))
                                            val kLive = assertNotNull(KuceneMultiBits.getLiveDocs(kPar))
                                            for (d in 0 until lPar.maxDoc()) {
                                                assertEquals(lLive.get(d), kLive.get(d))
                                                assertEquals(
                                                    LuceneReaderUtil.subIndex(d, lPar.leaves()),
                                                    KuceneReaderUtil.subIndex(d, kPar.leaves()),
                                                )
                                            }

                                            // Cross-reader query & sort parity
                                            val lSearcher = LuceneIndexSearcher(lPar)
                                            val kSearcher = KuceneIndexSearcher(kPar)

                                            val lQ = LuceneBooleanQuery.Builder()
                                                .add(LuceneTermQuery(Term("title", "kotlin")), LuceneBooleanClause.Occur.MUST)
                                                .add(LuceneTermQuery(Term("tag", "fast")), LuceneBooleanClause.Occur.MUST)
                                                .build()
                                            val kQ = KuceneBooleanQuery(
                                                listOf(
                                                    BooleanClause(KuceneTermQuery("title", "kotlin"), Occur.Must),
                                                    BooleanClause(KuceneTermQuery("tag", "fast"), Occur.Must),
                                                ),
                                            )

                                            val lSorted = lSearcher.search(lQ, 10, LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG, true)))
                                            val kSorted = kSearcher.search(kQ, 10, KuceneSort.of(KuceneSortField.Numeric("rank", reverse = true)))
                                            assertEquals(
                                                lSorted.scoreDocs.map { it.doc },
                                                kSorted.scoreDocs.map { it.docId },
                                            )

                                            // Overlapping field first-reader precedence + merged stored fields
                                            assertEquals(
                                                lSearcher.count(LuceneTermQuery(Term("shared", "fromB"))),
                                                kSearcher.count(KuceneTermQuery("shared", "fromB")),
                                            )
                                            assertEquals(
                                                lSearcher.count(LuceneTermQuery(Term("shared", "fromA"))),
                                                kSearcher.count(KuceneTermQuery("shared", "fromA")),
                                            )
                                            val lDoc2 = lPar.storedFields().document(2)
                                            val kDoc2 = kPar.storedFields().document(2)
                                            assertEquals(lDoc2.get("title"), kDoc2.get("title"))
                                            assertEquals(lDoc2.get("tag"), kDoc2.get("tag"))
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            dirA.toFile().deleteRecursively()
            dirB.toFile().deleteRecursively()
        }
    }
}
