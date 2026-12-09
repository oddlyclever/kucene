package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.AllGroupHeadsCollector as KuceneAllGroupHeadsCollector
import com.oddlyclever.kucene.AllGroupHeadsCollectorManager as KuceneAllGroupHeadsCollectorManager
import com.oddlyclever.kucene.BlockGroupingCollector as KuceneBlockGroupingCollector
import com.oddlyclever.kucene.BlockGroupingCollectorManager as KuceneBlockGroupingCollectorManager
import com.oddlyclever.kucene.DistinctValuesCollector as KuceneDistinctValuesCollector
import com.oddlyclever.kucene.DistinctValuesCollectorManager as KuceneDistinctValuesCollectorManager
import com.oddlyclever.kucene.FirstPassGroupingCollectorManager as KuceneFirstPassGroupingCollectorManager
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.QueryBitSetProducer as KuceneQueryBitSetProducer
import com.oddlyclever.kucene.Sort as KuceneSort
import com.oddlyclever.kucene.SortField as KuceneSortField
import com.oddlyclever.kucene.TermGroupSelector as KuceneTermGroupSelector
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.store.MMapDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.document.TextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.ScoreMode as LuceneScoreMode
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.grouping.AllGroupHeadsCollectorManager as LuceneAllGroupHeadsCollectorManager
import org.apache.lucene.search.grouping.BlockGroupingCollector as LuceneBlockGroupingCollector
import org.apache.lucene.search.grouping.DistinctValuesCollector as LuceneDistinctValuesCollector
import org.apache.lucene.search.grouping.FirstPassGroupingCollector as LuceneFirstPassGroupingCollector
import org.apache.lucene.search.grouping.TermGroupSelector as LuceneTermGroupSelector
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneGroupingHeadsDistinctBlockParityTest {

    private fun buildFixture(dir: Path) {
        fun childDoc(id: String, dept: String, loc: String?, rank: Long): Document = Document().apply {
            add(StringField("id", id, Field.Store.YES))
            add(TextField("body", "kotlin", Field.Store.NO))
            add(SortedDocValuesField("dept", BytesRef(dept)))
            if (loc != null) add(SortedDocValuesField("loc", BytesRef(loc)))
            add(NumericDocValuesField("rank", rank))
        }

        fun parentDoc(id: String, dept: String, rank: Long): Document = Document().apply {
            add(StringField("id", id, Field.Store.YES))
            add(StringField("type", "parent", Field.Store.NO))
            add(SortedDocValuesField("dept", BytesRef(dept)))
            add(NumericDocValuesField("rank", rank))
        }

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                // Segment 1: two contiguous blocks
                writer.addDocuments(
                    listOf(
                        childDoc("c0", "eng", "nyc", 10L),
                        childDoc("c1", "eng", "sfo", 50L),
                        parentDoc("p0", "eng", 0L),
                    ),
                )
                writer.addDocuments(
                    listOf(
                        childDoc("c2", "sales", "nyc", 20L),
                        childDoc("c_del", "sales", "la", 99L),
                        parentDoc("p1", "sales", 0L),
                    ),
                )
                writer.commit()

                // Segment 2: third block
                writer.addDocuments(
                    listOf(
                        childDoc("c3", "ops", null, 35L),
                        childDoc("c4", "ops", "lon", 15L),
                        parentDoc("p2", "ops", 0L),
                    ),
                )
                writer.commit()

                writer.deleteDocuments(Term("id", "c_del"))
                writer.commit()
            }
        }
    }

    @Test
    fun allGroupHeadsDistinctValuesAndBlockGroupingMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_heads_distinct_block_parity")
        try {
            buildFixture(dir)

            val lHeadsSet: Set<Int>
            val lHeadBitsDocs: List<Int>
            val lDistinct: List<Pair<String?, Set<String?>>>
            val lBlockHitCounts: List<Int>
            val lBlockDocs: List<List<Int>>
            val lBlockTotalGroups: Int?

            FSDirectory.open(dir).use { luceneDir ->
                DirectoryReader.open(luceneDir).use { lReader ->
                    val lSearcher = LuceneIndexSearcher(lReader)
                    val lQuery = LuceneTermQuery(Term("body", "kotlin"))
                    val lSort = LuceneSort(
                        LuceneSortField("rank", LuceneSortField.Type.LONG, true),
                        LuceneSortField.FIELD_DOC,
                    )

                    val lHeads = lSearcher.search(
                        lQuery,
                        LuceneAllGroupHeadsCollectorManager(
                            { LuceneTermGroupSelector("dept") },
                            lSort,
                        ),
                    )
                    lHeadsSet = lHeads.retrieveGroupHeads().toSet()
                    val lBits = lHeads.retrieveGroupHeads(lReader.maxDoc())
                    lHeadBitsDocs = (0 until lReader.maxDoc()).filter { lBits.get(it) }

                    val lFp = LuceneFirstPassGroupingCollector(LuceneTermGroupSelector("dept"), lSort, 10)
                    lSearcher.search(lQuery, lFp)
                    val lTop = lFp.getTopGroups(0)
                    val lDv = LuceneDistinctValuesCollector(
                        LuceneTermGroupSelector("dept"),
                        lTop,
                        LuceneTermGroupSelector("loc"),
                    )
                    lSearcher.search(lQuery, lDv)
                    lDistinct = lDv.groups.map { gc ->
                        gc.groupValue?.utf8ToString() to gc.uniqueValues.map { it?.utf8ToString() }.toSet()
                    }

                    val parentWeight = lSearcher.createWeight(
                        lSearcher.rewrite(LuceneTermQuery(Term("type", "parent"))),
                        LuceneScoreMode.COMPLETE_NO_SCORES,
                        1f,
                    )
                    val lBc = LuceneBlockGroupingCollector(lSort, 10, false, parentWeight)
                    lSearcher.search(lQuery, lBc)
                    val lBg = lBc.getTopGroups(lSort, 0, 0, 5)
                    lBlockTotalGroups = lBg.totalGroupCount
                    lBlockHitCounts = lBg.groups.map { it.totalHits().value().toInt() }
                    lBlockDocs = lBg.groups.map { gd -> gd.scoreDocs().map { it.doc } }
                }
            }

            Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                val kReader = kBase.asStoreReader()
                val kSearcher = KuceneIndexSearcher(kReader)
                val kQuery = KuceneTermQuery("body", "kotlin")
                val kSort = KuceneSort.of(
                    KuceneSortField.Numeric("rank", reverse = true),
                    KuceneSortField.Doc(),
                )

                val kHeads = KuceneAllGroupHeadsCollector.newCollector(KuceneTermGroupSelector("dept"), kSort)
                kSearcher.search(kQuery, kHeads)
                assertEquals(lHeadsSet, kHeads.retrieveGroupHeads().toSet())
                val kBits = kHeads.retrieveGroupHeads(kReader.maxDoc)
                assertEquals(lHeadBitsDocs, (0 until kReader.maxDoc).filter { kBits.get(it) })

                val kManagedHeads = kSearcher.search(
                    kQuery,
                    KuceneAllGroupHeadsCollectorManager(KuceneTermGroupSelector("dept"), kSort),
                )
                assertEquals(lHeadsSet, kManagedHeads.retrieveGroupHeads().toSet())

                val kTop = kSearcher.search(
                    kQuery,
                    KuceneFirstPassGroupingCollectorManager(KuceneTermGroupSelector("dept"), kSort, 0, 10),
                )
                val kDv = KuceneDistinctValuesCollector(
                    KuceneTermGroupSelector("dept"),
                    kTop,
                    KuceneTermGroupSelector("loc"),
                )
                kSearcher.search(kQuery, kDv)
                assertEquals(
                    lDistinct,
                    kDv.getGroups().map { it.groupValue to it.uniqueValues },
                )
                val kManagedDv = kSearcher.search(
                    kQuery,
                    KuceneDistinctValuesCollectorManager(
                        KuceneTermGroupSelector("dept"),
                        kTop,
                        KuceneTermGroupSelector("loc"),
                    ),
                )
                assertEquals(lDistinct, kManagedDv.map { it.groupValue to it.uniqueValues })

                val kParents = KuceneQueryBitSetProducer(KuceneTermQuery("type", "parent"))
                val kBc = KuceneBlockGroupingCollector(kSort, 10, false, kParents)
                kSearcher.search(kQuery, kBc)
                val kBg = assertNotNull(kBc.getTopGroups(kSort, 0, 0, 5))
                assertEquals(lBlockTotalGroups, kBg.totalGroupCount)
                assertEquals(lBlockHitCounts, kBg.groups.map { it.totalHits })
                assertEquals(lBlockDocs, kBg.groups.map { gd -> gd.scoreDocs.map { it.docId } })

                val kManagedBg = kSearcher.search(
                    kQuery,
                    KuceneBlockGroupingCollectorManager(
                        groupSort = kSort,
                        groupOffset = 0,
                        topNGroups = 10,
                        needsScores = false,
                        lastDocPerGroup = kParents,
                        withinGroupSort = kSort,
                        withinGroupOffset = 0,
                        maxDocsPerGroup = 5,
                    ),
                )
                assertEquals(lBlockTotalGroups, kManagedBg.totalGroupCount)
                assertEquals(lBlockHitCounts, kManagedBg.groups.map { it.totalHits })
                assertEquals(lBlockDocs, kManagedBg.groups.map { gd -> gd.scoreDocs.map { it.docId } })
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
