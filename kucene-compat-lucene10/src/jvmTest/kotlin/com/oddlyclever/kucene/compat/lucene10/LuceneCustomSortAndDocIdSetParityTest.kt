package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.FieldComparator
import com.oddlyclever.kucene.FieldComparatorSource as KFieldComparatorSource
import com.oddlyclever.kucene.FieldDoc as KFieldDoc
import com.oddlyclever.kucene.FullPrecisionFloatVectorSimilarityValuesSource as KFullPrecisionSource
import com.oddlyclever.kucene.FunctionScoreQuery as KFunctionScoreQuery
import com.oddlyclever.kucene.IndexSearcher as KIndexSearcher
import com.oddlyclever.kucene.MatchAllDocsQuery as KMatchAllDocsQuery
import com.oddlyclever.kucene.Pruning as KPruning
import com.oddlyclever.kucene.SimpleFieldComparator as KSimpleFieldComparator
import com.oddlyclever.kucene.Sort as KSort
import com.oddlyclever.kucene.SortField as KSortField
import com.oddlyclever.kucene.TopFieldCollectorManager as KTopFieldCollectorManager
import com.oddlyclever.kucene.store.MMapDirectory
import com.oddlyclever.kucene.store.index.BitDocIdSet as KBitDocIdSet
import com.oddlyclever.kucene.store.index.DocIdSet as KDocIdSet
import com.oddlyclever.kucene.store.index.DocIdSetIterator as KDocIdSetIterator
import com.oddlyclever.kucene.store.index.FixedBitSet as KFixedBitSet
import com.oddlyclever.kucene.store.index.LeafReaderContext as KLeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues as KNumericDocValues
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.NumericDocValuesField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LeafReaderContext as LLeafReaderContext
import org.apache.lucene.index.LogDocMergePolicy
import org.apache.lucene.index.NumericDocValues as LNumericDocValues
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.queries.function.FunctionScoreQuery as LFunctionScoreQuery
import org.apache.lucene.search.DocIdSet as LDocIdSet
import org.apache.lucene.search.DocIdSetIterator as LDocIdSetIterator
import org.apache.lucene.search.FieldComparator as LFieldComparator
import org.apache.lucene.search.FieldComparatorSource as LFieldComparatorSource
import org.apache.lucene.search.FieldDoc as LFieldDoc
import org.apache.lucene.search.FullPrecisionFloatVectorSimilarityValuesSource as LFullPrecisionSource
import org.apache.lucene.search.IndexSearcher as LIndexSearcher
import org.apache.lucene.search.MatchAllDocsQuery as LMatchAllDocsQuery
import org.apache.lucene.search.Pruning as LPruning
import org.apache.lucene.search.SimpleFieldComparator as LSimpleFieldComparator
import org.apache.lucene.search.Sort as LSort
import org.apache.lucene.search.SortField as LSortField
import org.apache.lucene.search.TopFieldCollectorManager as LTopFieldCollectorManager
import org.apache.lucene.store.FSDirectory
import org.apache.lucene.util.BitDocIdSet as LBitDocIdSet
import org.apache.lucene.util.FixedBitSet as LFixedBitSet
import java.nio.file.Files
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals

class LuceneCustomSortAndDocIdSetParityTest {

    private fun drain(it: LDocIdSetIterator?): List<Int> = buildList {
        if (it == null) return@buildList
        while (true) {
            val d = it.nextDoc()
            if (d == LDocIdSetIterator.NO_MORE_DOCS) break
            add(d)
        }
    }

    private fun drain(it: KDocIdSetIterator?): List<Int> = buildList {
        if (it == null) return@buildList
        while (true) {
            val d = it.nextDoc()
            if (d == KDocIdSetIterator.NO_MORE_DOCS) break
            add(d)
        }
    }

    @Test
    fun docIdSetEmptyAllAndBitDocIdSetMatchLucene10() {
        assertEquals(drain(LDocIdSet.EMPTY.iterator()), drain(KDocIdSet.EMPTY.iterator()))
        assertEquals(drain(LDocIdSet.all(6).iterator()), drain(KDocIdSet.all(6).iterator()))

        val lBits = LFixedBitSet(128).apply { set(1); set(63); set(64); set(120) }
        val kBits = KFixedBitSet(128).apply { set(1); set(63); set(64); set(120) }
        val lSet = LBitDocIdSet(lBits)
        val kSet = KBitDocIdSet(kBits)

        assertEquals(lSet.iterator().cost(), kSet.iterator().cost())
        assertEquals(drain(lSet.iterator()), drain(kSet.iterator()))
        for (doc in 0 until 128) {
            assertEquals(lSet.bits()!!.get(doc), kSet.bits()!!.get(doc))
        }
    }

    private fun luceneDistanceComparatorSource(target: Long): LFieldComparatorSource = object : LFieldComparatorSource() {
        override fun newComparator(fieldname: String, numHits: Int, enableSkipping: LPruning, reversed: Boolean): LFieldComparator<*> =
            object : LSimpleFieldComparator<Long>() {
                private val vals = LongArray(maxOf(1, numHits))
                private var bottom = 0L
                private var topVal = 0L
                private var dv: LNumericDocValues? = null

                override fun doSetNextReader(context: LLeafReaderContext) {
                    dv = context.reader().getNumericDocValues(fieldname)
                }

                override fun compare(slot1: Int, slot2: Int): Int = vals[slot1].compareTo(vals[slot2])
                override fun setTopValue(value: Long) { topVal = value }
                override fun value(slot: Int): Long = vals[slot]
                override fun setBottom(slot: Int) { bottom = vals[slot] }
                override fun compareBottom(doc: Int): Int = bottom.compareTo(dist(doc))
                override fun compareTop(doc: Int): Int = topVal.compareTo(dist(doc))
                override fun copy(slot: Int, doc: Int) { vals[slot] = dist(doc) }
                private fun dist(doc: Int): Long {
                    val v = dv
                    val raw = if (v != null && v.advanceExact(doc)) v.longValue() else Long.MAX_VALUE / 2
                    return abs(raw - target)
                }
            }
    }

    private fun kuceneDistanceComparatorSource(target: Long): KFieldComparatorSource = object : KFieldComparatorSource() {
        override fun newComparator(fieldname: String, numHits: Int, enableSkipping: KPruning, reversed: Boolean): FieldComparator<*> =
            object : KSimpleFieldComparator<Long>() {
                private val vals = LongArray(maxOf(1, numHits))
                private var bottom = 0L
                private var topVal = 0L
                private var dv: KNumericDocValues? = null

                override fun doSetNextReader(context: KLeafReaderContext) {
                    dv = context.reader.numericDocValues(fieldname)
                }

                override fun compare(slot1: Int, slot2: Int): Int = vals[slot1].compareTo(vals[slot2])
                override fun setTopValue(value: Long) { topVal = value }
                override fun value(slot: Int): Long = vals[slot]
                override fun setBottom(slot: Int) { bottom = vals[slot] }
                override fun compareBottom(doc: Int): Int = bottom.compareTo(dist(doc))
                override fun compareTop(doc: Int): Int = topVal.compareTo(dist(doc))
                override fun copy(slot: Int, doc: Int) { vals[slot] = dist(doc) }
                private fun dist(doc: Int): Long {
                    val v = dv
                    val raw = if (v != null && v.advanceExact(doc)) v.longValue() else Long.MAX_VALUE / 2
                    return abs(raw - target)
                }
            }
    }

    @Test
    fun fullPrecisionVectorSimilarityAndCustomFieldComparatorSortMatchLucene10() {
        val dir = Files.createTempDirectory("kucene_custom_sort_vec")
        try {
            FSDirectory.open(dir).use { fsDir ->
                IndexWriter(fsDir, IndexWriterConfig(StandardAnalyzer()).apply { mergePolicy = LogDocMergePolicy() }).use { iw ->
                    // Segment 1
                    iw.addDocument(Document().apply {
                        add(StringField("id", "d0", Field.Store.YES))
                        add(NumericDocValuesField("price", 40L))
                        add(NumericDocValuesField("tie", 2L))
                        add(KnnFloatVectorField("vec", floatArrayOf(1f, 0f, 0f), VectorSimilarityFunction.COSINE))
                    })
                    iw.addDocument(Document().apply {
                        add(StringField("id", "d1", Field.Store.YES))
                        add(NumericDocValuesField("price", 24L))
                        add(NumericDocValuesField("tie", 5L))
                        add(KnnFloatVectorField("vec", floatArrayOf(0.8f, 0.6f, 0f), VectorSimilarityFunction.COSINE))
                    })
                    iw.commit()
                    // Segment 2 (doc d2 has no vector!)
                    iw.addDocument(Document().apply {
                        add(StringField("id", "d2", Field.Store.YES))
                        add(NumericDocValuesField("price", 10L))
                        add(NumericDocValuesField("tie", 1L))
                    })
                    iw.addDocument(Document().apply {
                        add(StringField("id", "d3", Field.Store.YES))
                        add(NumericDocValuesField("price", 28L))
                        add(NumericDocValuesField("tie", 9L))
                        add(KnnFloatVectorField("vec", floatArrayOf(0f, 1f, 0f), VectorSimilarityFunction.COSINE))
                    })
                    iw.commit()
                }
            }

            FSDirectory.open(dir).use { fsDir ->
                DirectoryReader.open(fsDir).use { lReader ->
                    val lSearcher = LIndexSearcher(lReader)
                    Lucene10IndexReader.open(MMapDirectory(dir)).use { kReader ->
                        val kSearcher = KIndexSearcher(kReader.asStoreReader())

                        // 1. FullPrecisionFloatVectorSimilarityValuesSource parity (field similarity & override)
                        val qVec = floatArrayOf(0f, 1f, 0f)
                        val lDefault = lSearcher.search(LFunctionScoreQuery(LMatchAllDocsQuery(), LFullPrecisionSource(qVec, "vec")), 10)
                        val kDefault = kSearcher.search(KFunctionScoreQuery(KMatchAllDocsQuery, KFullPrecisionSource(qVec, "vec")), 10)
                        assertEquals(
                            lDefault.scoreDocs.map { it.doc to it.score.toDouble() },
                            kDefault.scoreDocs.map { it.docId to it.score.toDouble() },
                        )

                        val lEuclid = lSearcher.search(
                            LFunctionScoreQuery(LMatchAllDocsQuery(), LFullPrecisionSource(qVec, "vec", VectorSimilarityFunction.EUCLIDEAN)),
                            10,
                        )
                        val kEuclid = kSearcher.search(
                            KFunctionScoreQuery(KMatchAllDocsQuery, KFullPrecisionSource(qVec, "vec", VectorSimilarityKind.EUCLIDEAN)),
                            10,
                        )
                        assertEquals(
                            lEuclid.scoreDocs.map { it.doc to it.score.toDouble() },
                            kEuclid.scoreDocs.map { it.docId to it.score.toDouble() },
                        )

                        // 2. Custom FieldComparatorSource sort (ascending & reversed) + TopFieldCollectorManager + searchAfter
                        val lSortAsc = LSort(LSortField("price", luceneDistanceComparatorSource(25L)), LSortField("tie", LSortField.Type.LONG))
                        val kSortAsc = KSort.of(KSortField.Custom("price", kuceneDistanceComparatorSource(25L)), KSortField.Numeric("tie"))
                        val lAsc = lSearcher.search(LMatchAllDocsQuery(), 10, lSortAsc)
                        val kAsc = kSearcher.search(KMatchAllDocsQuery, 10, kSortAsc)
                        assertEquals(lAsc.scoreDocs.map { it.doc }, kAsc.scoreDocs.map { it.docId })

                        val lTfc = lSearcher.search(LMatchAllDocsQuery(), LTopFieldCollectorManager(lSortAsc, 10, 1000))
                        val kTfc = kSearcher.search(KMatchAllDocsQuery, KTopFieldCollectorManager(kSortAsc, 10))
                        assertEquals(lTfc.scoreDocs.map { it.doc }, kTfc.fieldDocs.map { it.docId })

                        val lPage1 = lSearcher.search(LMatchAllDocsQuery(), 2, lSortAsc)
                        val lPage2 = lSearcher.searchAfter(lPage1.scoreDocs.last() as LFieldDoc, LMatchAllDocsQuery(), 2, lSortAsc)
                        val kPage1 = kSearcher.searchFieldDocs(KMatchAllDocsQuery, 2, kSortAsc)
                        val kPage2 = kSearcher.searchAfterFieldDocs(kPage1.fieldDocs.last(), KMatchAllDocsQuery, 2, kSortAsc)
                        assertEquals(lPage2.scoreDocs.map { it.doc }, kPage2.fieldDocs.map { it.docId })

                        val lSortRev = LSort(LSortField("price", luceneDistanceComparatorSource(25L), true), LSortField("tie", LSortField.Type.LONG))
                        val kSortRev = KSort.of(KSortField.Custom("price", kuceneDistanceComparatorSource(25L), reverse = true), KSortField.Numeric("tie"))
                        assertEquals(
                            lSearcher.search(LMatchAllDocsQuery(), 10, lSortRev).scoreDocs.map { it.doc },
                            kSearcher.search(KMatchAllDocsQuery, 10, kSortRev).scoreDocs.map { it.docId },
                        )
                    }
                }
            }
        } finally {
            dir.toFile().deleteRecursively()
        }
    }
}
