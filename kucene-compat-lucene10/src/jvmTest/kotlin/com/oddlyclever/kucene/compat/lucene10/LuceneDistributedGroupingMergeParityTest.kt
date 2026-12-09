package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.BlockGroupingSearch
import com.oddlyclever.kucene.GroupingSearch
import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.ScoreMergeMode
import com.oddlyclever.kucene.SearchGroup
import com.oddlyclever.kucene.Sort
import com.oddlyclever.kucene.SortField
import com.oddlyclever.kucene.TermQuery
import com.oddlyclever.kucene.TopGroups
import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.standard.StandardAnalyzer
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
import org.apache.lucene.index.Term
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.ScoreMode
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.grouping.BlockGroupingCollector
import org.apache.lucene.search.grouping.FirstPassGroupingCollector
import org.apache.lucene.search.grouping.SearchGroup as LuceneSearchGroup
import org.apache.lucene.search.grouping.TermGroupSelector
import org.apache.lucene.search.grouping.TopGroups as LuceneTopGroups
import org.apache.lucene.search.grouping.TopGroupsCollector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneDistributedGroupingMergeParityTest {

    private fun copyToByteArrayDir(lucene: ByteBuffersDirectory): ByteArrayDirectory {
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
    fun twoPassDistributedGroupingAndTopGroupsMergeParity() {
        val lDir0 = ByteBuffersDirectory()
        val lDir1 = ByteBuffersDirectory()

        fun populateShard(dir: ByteBuffersDirectory, rows: List<Triple<String, String?, Pair<String, Pair<Long, Double>>>>) {
            IndexWriter(dir, IndexWriterConfig(StandardAnalyzer())).use { iw ->
                for ((id, cat, rest) in rows) {
                    val (body, nums) = rest
                    val (rank, price) = nums
                    iw.addDocument(
                        Document().apply {
                            add(StringField("id", id, Field.Store.YES))
                            add(TextField("body", body, Field.Store.NO))
                            if (cat != null) add(SortedDocValuesField("cat", BytesRef(cat)))
                            add(NumericDocValuesField("rank", rank))
                            add(DoubleDocValuesField("price", price))
                        },
                    )
                }
                iw.commit()
            }
        }

        populateShard(
            lDir0,
            listOf(
                Triple("s0_0", "alpha", "search engine" to (10L to 25.0)),
                Triple("s0_1", "beta", "search" to (5L to 40.0)),
                Triple("s0_2", "alpha", "search fast engine" to (20L to 12.5)),
            ),
        )
        populateShard(
            lDir1,
            listOf(
                Triple("s1_0", "alpha", "search" to (7L to 8.0)),
                Triple("s1_1", null, "search kucene" to (2L to 99.0)),
                Triple("s1_2", "gamma", "search lucene" to (15L to 3.0)),
            ),
        )

        val kDir0 = copyToByteArrayDir(lDir0)
        val kDir1 = copyToByteArrayDir(lDir1)

        DirectoryReader.open(lDir0).use { lr0 ->
            DirectoryReader.open(lDir1).use { lr1 ->
                Lucene10IndexReader.open(kDir0).asStoreReader().use { kr0 ->
                    Lucene10IndexReader.open(kDir1).asStoreReader().use { kr1 ->
                        val ls0 = LuceneSearcher(lr0)
                        val ls1 = LuceneSearcher(lr1)
                        val ks0 = IndexSearcher(kr0)
                        val ks1 = IndexSearcher(kr1)

                        val lq = LuceneTermQuery(Term("body", "search"))
                        val kq = TermQuery("body", "search")

                        val configs = listOf(
                            Triple(
                                LuceneSort.RELEVANCE to LuceneSort.RELEVANCE,
                                Sort.RELEVANCE to Sort.RELEVANCE,
                                0 to 3,
                            ),
                            Triple(
                                LuceneSort(
                                    LuceneSortField("rank", LuceneSortField.Type.LONG),
                                    LuceneSortField("price", LuceneSortField.Type.DOUBLE, true),
                                ) to LuceneSort(
                                    LuceneSortField("price", LuceneSortField.Type.DOUBLE),
                                    LuceneSortField.FIELD_DOC,
                                ),
                                Sort.of(
                                    SortField.Numeric("rank"),
                                    SortField.DoubleField("price", reverse = true),
                                ) to Sort.of(
                                    SortField.DoubleField("price"),
                                    SortField.Doc(),
                                ),
                                1 to 2,
                            ),
                        )

                        for ((lSorts, kSorts, docPage) in configs) {
                            val (lGroupSort, lDocSort) = lSorts
                            val (kGroupSort, kDocSort) = kSorts
                            val (docOffset, docTopN) = docPage

                            val fpL0 = FirstPassGroupingCollector<BytesRef>(TermGroupSelector("cat"), lGroupSort, 10)
                            val fpL1 = FirstPassGroupingCollector<BytesRef>(TermGroupSelector("cat"), lGroupSort, 10)
                            @Suppress("DEPRECATION")
                            ls0.search(lq, fpL0)
                            @Suppress("DEPRECATION")
                            ls1.search(lq, fpL1)
                            val lTop0 = fpL0.getTopGroups(0) ?: emptyList()
                            val lTop1 = fpL1.getTopGroups(0) ?: emptyList()
                            val lMergedGroups = LuceneSearchGroup.merge<BytesRef>(listOf(lTop0, lTop1), 0, 10, lGroupSort)!!

                            val kPass1 = GroupingSearch("cat").apply {
                                groupSort = kGroupSort
                                sortWithinGroup = kDocSort
                            }
                            val kTop0 = kPass1.collectTopGroups(ks0, kq, 0, 10)
                            val kTop1 = kPass1.collectTopGroups(ks1, kq, 0, 10)
                            val kMergedGroups = SearchGroup.merge(listOf(kTop0, kTop1), 0, 10, kGroupSort)

                            assertEquals(
                                lMergedGroups.map { it.groupValue?.utf8ToString() },
                                kMergedGroups.map { it.groupValue },
                            )

                            val spL0 = TopGroupsCollector<BytesRef>(TermGroupSelector("cat"), lMergedGroups, lGroupSort, lDocSort, docOffset + docTopN, true)
                            val spL1 = TopGroupsCollector<BytesRef>(TermGroupSelector("cat"), lMergedGroups, lGroupSort, lDocSort, docOffset + docTopN, true)
                            @Suppress("DEPRECATION")
                            ls0.search(lq, spL0)
                            @Suppress("DEPRECATION")
                            ls1.search(lq, spL1)
                            val lMergedTop = LuceneTopGroups.merge<BytesRef>(
                                arrayOf(spL0.getTopGroups(0)!!, spL1.getTopGroups(0)!!),
                                lGroupSort,
                                lDocSort,
                                docOffset,
                                docTopN,
                                LuceneTopGroups.ScoreMergeMode.None,
                            )

                            val kPass2 = GroupingSearch("cat").apply {
                                groupSort = kGroupSort
                                sortWithinGroup = kDocSort
                                groupDocsOffset = 0
                                groupDocsLimit = docOffset + docTopN
                            }
                            val kMergedTop = TopGroups.merge(
                                listOf(kPass2.search(ks0, kq, kMergedGroups), kPass2.search(ks1, kq, kMergedGroups)),
                                kGroupSort,
                                kDocSort,
                                docOffset,
                                docTopN,
                                ScoreMergeMode.None,
                            )

                            assertEquals(lMergedTop.totalHitCount, kMergedTop.totalHitCount)
                            assertEquals(lMergedTop.totalGroupedHitCount, kMergedTop.totalGroupedHitCount)
                            assertEquals(lMergedTop.groups.size, kMergedTop.groups.size)
                            for (gIdx in lMergedTop.groups.indices) {
                                val lg = lMergedTop.groups[gIdx]
                                val kg = kMergedTop.groups[gIdx]
                                assertEquals(lg.groupValue()?.utf8ToString(), kg.groupValue)
                                assertEquals(lg.totalHits().value().toInt(), kg.totalHits)
                                assertEquals(
                                    lg.scoreDocs().map { it.shardIndex to it.doc },
                                    kg.scoreDocs.map { it.shardIndex to it.docId },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun mergeBlockGroupsParityWithLucene() {
        val lDir0 = ByteBuffersDirectory()
        val lDir1 = ByteBuffersDirectory()

        fun populateBlocks(dir: ByteBuffersDirectory, blocks: List<Pair<Long, List<Pair<String, Long>>>>) {
            IndexWriter(dir, IndexWriterConfig()).use { iw ->
                for ((rank, items) in blocks) {
                    val block: MutableList<Document> = items.mapTo(ArrayList()) { (sku, price) ->
                        Document().apply {
                            add(StringField("id", sku, Field.Store.YES))
                            add(StringField("role", "child", Field.Store.YES))
                            add(TextField("title", "product", Field.Store.NO))
                            add(NumericDocValuesField("rank", rank))
                            add(NumericDocValuesField("price", price))
                        }
                    }
                    block.add(
                        Document().apply {
                            add(StringField("role", "parent", Field.Store.YES))
                        },
                    )
                    iw.addDocuments(block)
                }
                iw.commit()
            }
        }

        populateBlocks(
            lDir0,
            listOf(
                30L to listOf("a1" to 50L, "a2" to 20L),
                5L to listOf("b1" to 15L),
            ),
        )
        populateBlocks(
            lDir1,
            listOf(
                12L to listOf("c1" to 30L, "c2" to 10L),
            ),
        )

        val kDir0 = copyToByteArrayDir(lDir0)
        val kDir1 = copyToByteArrayDir(lDir1)

        DirectoryReader.open(lDir0).use { lr0 ->
            DirectoryReader.open(lDir1).use { lr1 ->
                Lucene10IndexReader.open(kDir0).asStoreReader().use { kr0 ->
                    Lucene10IndexReader.open(kDir1).asStoreReader().use { kr1 ->
                        val ls0 = LuceneSearcher(lr0)
                        val ls1 = LuceneSearcher(lr1)
                        val ks0 = IndexSearcher(kr0)
                        val ks1 = IndexSearcher(kr1)

                        val lGroupSort = LuceneSort(LuceneSortField("rank", LuceneSortField.Type.LONG))
                        val lDocSort = LuceneSort(LuceneSortField("price", LuceneSortField.Type.LONG))
                        val kGroupSort = Sort.of(SortField.Numeric("rank"))
                        val kDocSort = Sort.of(SortField.Numeric("price"))

                        val lParents0 = ls0.createWeight(ls0.rewrite(LuceneTermQuery(Term("role", "parent"))), ScoreMode.COMPLETE_NO_SCORES, 1f)
                        val lParents1 = ls1.createWeight(ls1.rewrite(LuceneTermQuery(Term("role", "parent"))), ScoreMode.COMPLETE_NO_SCORES, 1f)
                        val bgL0 = BlockGroupingCollector(lGroupSort, 10, true, lParents0)
                        val bgL1 = BlockGroupingCollector(lGroupSort, 10, true, lParents1)
                        val lq = LuceneTermQuery(Term("title", "product"))
                        @Suppress("DEPRECATION")
                        ls0.search(lq, bgL0)
                        @Suppress("DEPRECATION")
                        ls1.search(lq, bgL1)
                        @Suppress("UNCHECKED_CAST")
                        val lMerged = LuceneTopGroups.mergeBlockGroups(
                            listOf(
                                bgL0.getTopGroups(lDocSort, 0, 0, 5)!! as LuceneTopGroups<Any?>,
                                bgL1.getTopGroups(lDocSort, 0, 0, 5)!! as LuceneTopGroups<Any?>,
                            ),
                            lGroupSort,
                            0,
                            3,
                            lDocSort,
                        )

                        val kBg = BlockGroupingSearch(TermQuery("role", "parent"), kGroupSort, kDocSort)
                        val k0 = kBg.search(ks0, TermQuery("title", "product"), 0, 10, maxDocsPerGroup = 5)
                        val k1 = kBg.search(ks1, TermQuery("title", "product"), 0, 10, maxDocsPerGroup = 5)
                        val kMerged = TopGroups.mergeBlockGroups(listOf(k0, k1), kGroupSort, 0, 3, kDocSort)

                        assertEquals(lMerged.totalHitCount, kMerged.totalHitCount)
                        assertEquals(lMerged.totalGroupedHitCount, kMerged.totalGroupedHitCount)
                        assertEquals(lMerged.groups.size, kMerged.groups.size)
                        for (gIdx in lMerged.groups.indices) {
                            assertEquals(
                                lMerged.groups[gIdx].scoreDocs().map { it.doc },
                                kMerged.groups[gIdx].scoreDocs.map { it.docId },
                            )
                        }
                    }
                }
            }
        }
    }
}
