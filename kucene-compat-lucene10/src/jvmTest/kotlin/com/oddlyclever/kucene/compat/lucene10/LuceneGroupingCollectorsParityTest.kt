package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.AllGroupsCollector as KuceneAllGroupsCollector
import com.oddlyclever.kucene.AllGroupsCollectorManager as KuceneAllGroupsCollectorManager
import com.oddlyclever.kucene.FirstPassGroupingCollector as KuceneFirstPassGroupingCollector
import com.oddlyclever.kucene.FirstPassGroupingCollectorManager as KuceneFirstPassGroupingCollectorManager
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.LongRangeFactory as KuceneLongRangeFactory
import com.oddlyclever.kucene.LongRangeGroupSelector as KuceneLongRangeGroupSelector
import com.oddlyclever.kucene.Sort as KuceneSort
import com.oddlyclever.kucene.SortField as KuceneSortField
import com.oddlyclever.kucene.TermGroupSelector as KuceneTermGroupSelector
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.TopGroupsCollector as KuceneTopGroupsCollector
import com.oddlyclever.kucene.TopGroupsCollectorManager as KuceneTopGroupsCollectorManager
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
import org.apache.lucene.search.LongValuesSource
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.grouping.AllGroupsCollector as LuceneAllGroupsCollector
import org.apache.lucene.search.grouping.FirstPassGroupingCollector as LuceneFirstPassGroupingCollector
import org.apache.lucene.search.grouping.LongRangeFactory as LuceneLongRangeFactory
import org.apache.lucene.search.grouping.LongRangeGroupSelector as LuceneLongRangeGroupSelector
import org.apache.lucene.search.grouping.TermGroupSelector as LuceneTermGroupSelector
import org.apache.lucene.search.grouping.TopGroupsCollector as LuceneTopGroupsCollector
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BytesRef
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneGroupingCollectorsParityTest {

    private fun buildMultiSegmentFixture(dir: Path) {
        data class DocSpec(val id: String, val body: String, val cat: String?, val prio: Long)

        val docs = listOf(
            // Segment 1
            DocSpec("d0", "kotlin search", "books", 10L),
            DocSpec("d1", "kotlin lucene", "music", 50L),
            DocSpec("d2", "kotlin deleted", "deleted_cat", 99L),
            DocSpec("d3", "kotlin guide", null, 35L),
            // Segment 2
            DocSpec("d4", "kotlin core", "books", 40L),
            DocSpec("d5", "kotlin indie", "games", 25L),
            DocSpec("d6", "kotlin other", "music", 15L),
        )

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                for ((idx, spec) in docs.withIndex()) {
                    val doc = Document().apply {
                        add(StringField("id", spec.id, Field.Store.YES))
                        add(TextField("body", spec.body, Field.Store.NO))
                        if (spec.cat != null) {
                            add(SortedDocValuesField("cat", BytesRef(spec.cat)))
                        }
                        add(NumericDocValuesField("prio", spec.prio))
                    }
                    writer.addDocument(doc)
                    if (idx == 3) writer.commit()
                }
                writer.deleteDocuments(Term("id", "d2"))
                writer.commit()
            }
        }
    }

    @Test
    fun firstPassTopGroupsAndAllGroupsCollectorsMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_grouping_collectors_parity")
        try {
            buildMultiSegmentFixture(dir)

            val lAllCatGroups: Set<String?>
            val lFirstOrder: List<String?>
            val lTopOrder: List<String?>
            val lTopDocsByGroup: List<List<Int>>
            val lTotalHits: Int
            val lGroupedHits: Int
            val lRangeCount: Int

            FSDirectory.open(dir).use { luceneDir ->
                DirectoryReader.open(luceneDir).use { lReader ->
                    val lSearcher = LuceneIndexSearcher(lReader)
                    val lQuery = LuceneTermQuery(Term("body", "kotlin"))
                    val lGroupSort = LuceneSort(
                        LuceneSortField("prio", LuceneSortField.Type.LONG, true),
                        LuceneSortField.FIELD_DOC,
                    )
                    val lWithinSort = LuceneSort(
                        LuceneSortField("prio", LuceneSortField.Type.LONG, true),
                        LuceneSortField.FIELD_DOC,
                    )

                    val lAll = LuceneAllGroupsCollector(LuceneTermGroupSelector("cat"))
                    lSearcher.search(lQuery, lAll)
                    lAllCatGroups = lAll.groups.map { it?.utf8ToString() }.toSet()

                    val lFp = LuceneFirstPassGroupingCollector(LuceneTermGroupSelector("cat"), lGroupSort, 10)
                    lSearcher.search(lQuery, lFp)
                    val lSelected = lFp.getTopGroups(0)
                    lFirstOrder = lSelected.map { it.groupValue?.utf8ToString() }

                    val lTg = LuceneTopGroupsCollector(
                        LuceneTermGroupSelector("cat"),
                        lSelected,
                        lGroupSort,
                        lWithinSort,
                        5,
                        true,
                    )
                    lSearcher.search(lQuery, lTg)
                    val lRes = lTg.getTopGroups(0)
                    lTopOrder = lRes.groups.map { it.groupValue?.utf8ToString() }
                    lTopDocsByGroup = lRes.groups.map { gd -> gd.scoreDocs().map { it.doc } }
                    lTotalHits = lRes.totalHitCount
                    lGroupedHits = lRes.totalGroupedHitCount

                    val lRangeSel = LuceneLongRangeGroupSelector(
                        LongValuesSource.fromLongField("prio"),
                        LuceneLongRangeFactory(0L, 20L, 60L),
                    )
                    val lRangeAll = LuceneAllGroupsCollector(lRangeSel)
                    lSearcher.search(lQuery, lRangeAll)
                    lRangeCount = lRangeAll.groupCount
                }
            }

            Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                val kReader = kBase.asStoreReader()
                val kSearcher = KuceneIndexSearcher(kReader)
                val kQuery = KuceneTermQuery("body", "kotlin")
                val kGroupSort = KuceneSort.of(
                    KuceneSortField.Numeric("prio", reverse = true),
                    KuceneSortField.Doc(),
                )
                val kWithinSort = KuceneSort.of(
                    KuceneSortField.Numeric("prio", reverse = true),
                    KuceneSortField.Doc(),
                )

                val kAll = KuceneAllGroupsCollector(KuceneTermGroupSelector("cat"))
                kSearcher.search(kQuery, kAll)
                assertEquals(lAllCatGroups, kAll.getGroups().toSet())
                assertEquals(lAllCatGroups, kSearcher.search(kQuery, KuceneAllGroupsCollectorManager(KuceneTermGroupSelector("cat"))).toSet())

                val kFp = KuceneFirstPassGroupingCollector(KuceneTermGroupSelector("cat"), kGroupSort, 10)
                kSearcher.search(kQuery, kFp)
                val kSelected = assertNotNull(kFp.getTopGroups(0))
                assertEquals(lFirstOrder, kSelected.map { it.groupValue })

                val kManagedFp = kSearcher.search(
                    kQuery,
                    KuceneFirstPassGroupingCollectorManager(KuceneTermGroupSelector("cat"), kGroupSort, 0, 10),
                )
                assertEquals(lFirstOrder, kManagedFp.map { it.groupValue })

                val kTg = KuceneTopGroupsCollector(
                    KuceneTermGroupSelector("cat"),
                    kSelected,
                    kGroupSort,
                    kWithinSort,
                    5,
                    true,
                )
                kSearcher.search(kQuery, kTg)
                val kRes = kTg.getTopGroups(0)
                assertEquals(lTopOrder, kRes.groups.map { it.groupValue })
                assertEquals(lTopDocsByGroup, kRes.groups.map { gd -> gd.scoreDocs.map { it.docId } })
                assertEquals(lTotalHits, kRes.totalHitCount)
                assertEquals(lGroupedHits, kRes.totalGroupedHitCount)

                val kManagedTop = kSearcher.search(
                    kQuery,
                    KuceneTopGroupsCollectorManager(
                        groupSelector = KuceneTermGroupSelector("cat"),
                        searchGroups = kManagedFp,
                        groupSort = kGroupSort,
                        sortWithinGroup = kWithinSort,
                        withinGroupOffset = 0,
                        maxDocsPerGroup = 5,
                        getMaxScores = true,
                    ),
                )
                assertEquals(lTopOrder, kManagedTop.groups.map { it.groupValue })
                assertEquals(lTopDocsByGroup, kManagedTop.groups.map { gd -> gd.scoreDocs.map { it.docId } })

                val kRangeAll = KuceneAllGroupsCollector(
                    KuceneLongRangeGroupSelector("prio", KuceneLongRangeFactory(0L, 20L, 60L)),
                )
                kSearcher.search(kQuery, kRangeAll)
                assertEquals(lRangeCount, kRangeAll.getGroupCount())
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
