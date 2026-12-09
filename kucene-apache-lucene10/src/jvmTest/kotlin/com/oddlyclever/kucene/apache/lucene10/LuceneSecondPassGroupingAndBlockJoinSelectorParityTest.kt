package com.oddlyclever.kucene.apache.lucene10

import com.oddlyclever.kucene.BlockJoinSelector as KuceneBlockJoinSelector
import com.oddlyclever.kucene.FirstPassGroupingCollectorManager as KuceneFirstPassGroupingCollectorManager
import com.oddlyclever.kucene.GroupReducer as KuceneGroupReducer
import com.oddlyclever.kucene.IndexSearcher as KuceneIndexSearcher
import com.oddlyclever.kucene.SecondPassGroupingCollector as KuceneSecondPassGroupingCollector
import com.oddlyclever.kucene.TermGroupSelector as KuceneTermGroupSelector
import com.oddlyclever.kucene.TermQuery as KuceneTermQuery
import com.oddlyclever.kucene.TopScoreDocCollector as KuceneTopScoreDocCollector
import com.oddlyclever.kucene.store.MMapDirectory
import com.oddlyclever.kucene.store.index.BitSetIterator as KuceneBitSetIterator
import com.oddlyclever.kucene.store.index.DocIdSetIterator as KuceneDocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet as KuceneFixedBitSet
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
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
import org.apache.lucene.search.DocIdSetIterator as LuceneDocIdSetIterator
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.ScoreMode as LuceneScoreMode
import org.apache.lucene.search.Sort as LuceneSort
import org.apache.lucene.search.TermQuery as LuceneTermQuery
import org.apache.lucene.search.TopScoreDocCollector as LuceneTopScoreDocCollector
import org.apache.lucene.search.TopScoreDocCollectorManager as LuceneTopScoreDocCollectorManager
import org.apache.lucene.search.grouping.FirstPassGroupingCollector as LuceneFirstPassGroupingCollector
import org.apache.lucene.search.grouping.GroupReducer as LuceneGroupReducer
import org.apache.lucene.search.grouping.SecondPassGroupingCollector as LuceneSecondPassGroupingCollector
import org.apache.lucene.search.grouping.TermGroupSelector as LuceneTermGroupSelector
import org.apache.lucene.search.join.BlockJoinSelector as LuceneBlockJoinSelector
import org.apache.lucene.search.join.QueryBitSetProducer as LuceneQueryBitSetProducer
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BitSet as LuceneBitSet
import org.apache.lucene.util.BitSetIterator as LuceneBitSetIterator
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.FixedBitSet as LuceneFixedBitSet
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LuceneSecondPassGroupingAndBlockJoinSelectorParityTest {

    private fun buildFixture(dir: Path) {
        fun childDoc(id: String, dept: String, price: Long?, tag: String): Document = Document().apply {
            add(StringField("id", id, Field.Store.YES))
            add(StringField("type", "child", Field.Store.YES))
            add(TextField("body", "kotlin", Field.Store.NO))
            add(SortedDocValuesField("dept", BytesRef(dept)))
            if (price != null) {
                add(NumericDocValuesField("price", price))
                add(SortedNumericDocValuesField("prices", price))
                add(SortedNumericDocValuesField("prices", price * 2))
            }
            add(SortedDocValuesField("tag", BytesRef(tag)))
            add(SortedSetDocValuesField("tags", BytesRef(tag)))
            add(SortedSetDocValuesField("tags", BytesRef("${tag}_hi")))
        }

        fun parentDoc(id: String, dept: String): Document = Document().apply {
            add(StringField("id", id, Field.Store.YES))
            add(StringField("type", "parent", Field.Store.YES))
            add(SortedDocValuesField("dept", BytesRef(dept)))
        }

        FSDirectory.open(dir).use { luceneDir ->
            IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer())).use { writer ->
                writer.addDocuments(
                    listOf(
                        childDoc("c0", "eng", 30L, "beta"),
                        childDoc("c1", "eng", null, "alpha"),
                        parentDoc("p0", "eng"),
                    ),
                )
                writer.addDocuments(
                    listOf(
                        childDoc("c2", "sales", 50L, "gamma"),
                        childDoc("c3", "sales", 10L, "delta"),
                        parentDoc("p1", "sales"),
                    ),
                )
                writer.commit()

                writer.addDocuments(
                    listOf(
                        childDoc("c4", "ops", 40L, "omega"),
                        parentDoc("p2", "ops"),
                    ),
                )
                writer.commit()
            }
        }
    }

    private class LuceneTopReducer : LuceneGroupReducer<BytesRef, LuceneTopScoreDocCollector>() {
        override fun needsScores(): Boolean = true
        override fun newCollector(): LuceneTopScoreDocCollector =
            LuceneTopScoreDocCollectorManager(5, Int.MAX_VALUE).newCollector()
    }

    private class KuceneTopReducer : KuceneGroupReducer<String, KuceneTopScoreDocCollector>() {
        override fun needsScores(): Boolean = true
        override fun newCollector(): KuceneTopScoreDocCollector = KuceneTopScoreDocCollector(5)
    }

    @Test
    fun secondPassGroupingAndBlockJoinSelectorMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_second_pass_bjs_parity")
        try {
            buildFixture(dir)

            FSDirectory.open(dir).use { lDir ->
                DirectoryReader.open(lDir).use { lReader ->
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kBase ->
                        val kReader = kBase.asStoreReader()
                        val lSearcher = LuceneIndexSearcher(lReader)
                        val kSearcher = KuceneIndexSearcher(kReader)

                        // 1. SecondPassGroupingCollector + GroupReducer parity
                        val lFirst = LuceneFirstPassGroupingCollector(LuceneTermGroupSelector("dept"), LuceneSort.RELEVANCE, 2)
                        lSearcher.search(LuceneTermQuery(Term("body", "kotlin")), lFirst)
                        val lGroups = assertNotNull(lFirst.getTopGroups(0))
                        val lReducer = LuceneTopReducer()
                        val lSecond = LuceneSecondPassGroupingCollector(LuceneTermGroupSelector("dept"), lGroups, lReducer)
                        lSearcher.search(LuceneTermQuery(Term("body", "kotlin")), lSecond)

                        val kGroups = kSearcher.search(
                            KuceneTermQuery("body", "kotlin"),
                            KuceneFirstPassGroupingCollectorManager(KuceneTermGroupSelector("dept"), topNGroups = 2),
                        )
                        val kReducer = KuceneTopReducer()
                        val kSecond = KuceneSecondPassGroupingCollector(KuceneTermGroupSelector("dept"), kGroups, kReducer)
                        kSearcher.search(KuceneTermQuery("body", "kotlin"), kSecond)

                        for (g in lGroups) {
                            val key = g.groupValue.utf8ToString()
                            val lDocs = lReducer.getCollector(g.groupValue).topDocs().scoreDocs.map { it.doc to it.score }
                            val kDocs = kReducer.getCollector(key).topDocs().scoreDocs.map { it.docId to it.score.toFloat() }
                            assertEquals(lDocs, kDocs)
                        }

                        // 2. BlockJoinSelector parity across every leaf segment (MIN + MAX)
                        val lParentsProducer = LuceneQueryBitSetProducer(LuceneTermQuery(Term("type", "parent")))
                        val lChildrenProducer = LuceneQueryBitSetProducer(LuceneTermQuery(Term("type", "child")))
                        for (leafIdx in lReader.leaves().indices) {
                            val lCtx = lReader.leaves()[leafIdx]
                            val kCtx = kReader.leaves()[leafIdx]
                            val maxDoc = lCtx.reader().maxDoc()

                            val lParents: LuceneBitSet = assertNotNull(lParentsProducer.getBitSet(lCtx))
                            val lChildren: LuceneBitSet = assertNotNull(lChildrenProducer.getBitSet(lCtx))

                            val kParents = KuceneFixedBitSet(maxDoc)
                            val kChildren = KuceneFixedBitSet(maxDoc)
                            for (d in 0 until maxDoc) {
                                if (lParents.get(d)) kParents.set(d)
                                if (lChildren.get(d)) kChildren.set(d)
                            }

                            for ((lType, kType) in listOf(
                                LuceneBlockJoinSelector.Type.MIN to KuceneBlockJoinSelector.Type.MIN,
                                LuceneBlockJoinSelector.Type.MAX to KuceneBlockJoinSelector.Type.MAX,
                            )) {
                                // NumericDocValues with childMissingValue = 5L
                                val lNum = LuceneBlockJoinSelector.wrap(
                                    lCtx.reader().getNumericDocValues("price"),
                                    lType,
                                    lParents,
                                    LuceneBitSetIterator(lChildren, lChildren.cardinality().toLong()),
                                    5L,
                                )
                                val kNum = KuceneBlockJoinSelector.wrap(
                                    kCtx.reader.numericDocValues("price")!!,
                                    kType,
                                    kParents,
                                    KuceneBitSetIterator(kChildren),
                                    5L,
                                )
                                while (true) {
                                    val ld = lNum.nextDoc()
                                    val kd = kNum.nextDoc()
                                    assertEquals(ld, kd)
                                    if (ld == LuceneDocIdSetIterator.NO_MORE_DOCS) break
                                    assertEquals(lNum.longValue(), kNum.longValue())
                                }

                                // SortedNumericDocValues MAX/MIN
                                val lSn = LuceneBlockJoinSelector.wrap(
                                    lCtx.reader().getSortedNumericDocValues("prices"),
                                    lType,
                                    lParents,
                                    LuceneBitSetIterator(lChildren, lChildren.cardinality().toLong()),
                                    null,
                                )
                                val kSn = KuceneBlockJoinSelector.wrap(
                                    kCtx.reader.sortedNumericDocValues("prices")!!,
                                    kType,
                                    kParents,
                                    KuceneBitSetIterator(kChildren),
                                )
                                for (d in 0 until maxDoc) {
                                    val la = lSn.advanceExact(d)
                                    val ka = kSn.advanceExact(d)
                                    assertEquals(la, ka)
                                    if (la) assertEquals(lSn.longValue(), kSn.longValue())
                                }

                                // SortedSetDocValues (all children have tags)
                                val lSs = LuceneBlockJoinSelector.wrap(
                                    lCtx.reader().getSortedSetDocValues("tags"),
                                    lType,
                                    lParents,
                                    LuceneBitSetIterator(lChildren, lChildren.cardinality().toLong()),
                                    false,
                                )
                                val kSs = KuceneBlockJoinSelector.wrap(
                                    kCtx.reader.sortedSetDocValues("tags")!!,
                                    kType,
                                    kParents,
                                    KuceneBitSetIterator(kChildren),
                                    false,
                                )
                                while (true) {
                                    val ld = lSs.nextDoc()
                                    val kd = kSs.nextDoc()
                                    assertEquals(ld, kd)
                                    if (ld == LuceneDocIdSetIterator.NO_MORE_DOCS) break
                                    assertEquals(lSs.lookupOrd(lSs.ordValue()).utf8ToString(), kSs.stringValue())
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
