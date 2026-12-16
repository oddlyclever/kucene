package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexReader
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.LeafReaderContext
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.StoredDocument
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class CustomSortAndFullPrecisionVectorTest {

    @Test
    fun fullPrecisionFloatVectorSimilarityValuesSourceAndFunctionScoreQuery() {
        val leaf = object : LeafReader() {
            override val maxDoc: Int = 3
            override val numDocs: Int = 3
            override val liveDocs = null
            override val fieldInfos = FieldInfos(
                listOf(
                    FieldInfo(
                        name = "fv",
                        number = 0,
                        vectorDimension = 2,
                        vectorEncoding = VectorEncoding.FLOAT32,
                        vectorSimilarity = VectorSimilarityKind.COSINE,
                    ),
                ),
            )

            override fun terms(field: String): Terms? = null
            override fun norms(field: String): NumericDocValues? = null
            override fun storedFields(): StoredFields = object : StoredFields {
                override fun document(docId: Int): StoredDocument = StoredDocument(emptyList())
            }

            override fun close() {}

            override fun floatVectorValues(field: String): FloatVectorValues? = if (field == "fv") {
                object : FloatVectorValues() {
                    private val vecs = arrayOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 2f))
                    private val docs = intArrayOf(0, 2)
                    override fun dimension(): Int = 2
                    override fun size(): Int = 2
                    override fun vectorValue(ord: Int): FloatArray = vecs[ord]
                    override fun ordToDoc(ord: Int): Int = docs[ord]
                }
            } else {
                null
            }
        }
        val reader = object : IndexReader() {
            private val leavesList = listOf(LeafReaderContext(leaf, 0, 0))
            override fun leaves(): List<LeafReaderContext> = leavesList
            override fun doClose() {}
        }
        val searcher = IndexSearcher(reader)

        assertFailsWith<IllegalArgumentException> {
            FullPrecisionFloatVectorSimilarityValuesSource(floatArrayOf(), "fv")
        }

        // Default field similarity (COSINE) vs explicit override (MAXIMUM_INNER_PRODUCT)
        val defaultSrc = FullPrecisionFloatVectorSimilarityValuesSource(floatArrayOf(0f, 3f), "fv")
        val mipSrc = DoubleValuesSource.fullPrecisionFloatVectorSimilarity(
            floatArrayOf(0f, 3f),
            "fv",
            VectorSimilarityKind.MAXIMUM_INNER_PRODUCT,
        )
        assertNotEquals(defaultSrc as DoubleValuesSource, mipSrc)
        assertTrue(defaultSrc.toString().contains("FullPrecisionFloatVectorSimilarityValuesSource"))
        assertEquals(defaultSrc, FullPrecisionFloatVectorSimilarityValuesSource(floatArrayOf(0f, 3f), "fv"))
        assertEquals(defaultSrc.hashCode(), FullPrecisionFloatVectorSimilarityValuesSource(floatArrayOf(0f, 3f), "fv").hashCode())

        val ctx = reader.leaves().single()
        val dv = defaultSrc.getValues(ctx)
        assertTrue(dv.advanceExact(0))
        assertEquals(VectorScores.score(VectorSimilarityKind.COSINE, floatArrayOf(0f, 3f), floatArrayOf(1f, 0f)).toDouble(), dv.doubleValue(), 1e-6)
        assertFalse(dv.advanceExact(1))
        assertTrue(dv.advanceExact(2))
        assertEquals(VectorScores.score(VectorSimilarityKind.COSINE, floatArrayOf(0f, 3f), floatArrayOf(0f, 2f)).toDouble(), dv.doubleValue(), 1e-6)

        // FunctionScoreQuery using FullPrecisionFloatVectorSimilarityValuesSource with MIP override
        val mipHits = searcher.search(FunctionScoreQuery(MatchAllDocsQuery, mipSrc), 10)
        assertEquals(2, mipHits.scoreDocs[0].docId)
        assertTrue(mipHits.scoreDocs[0].score > 5.0)
    }

    private fun distanceComparatorSource(target: Long): FieldComparatorSource = object : FieldComparatorSource() {
        override fun newComparator(
            fieldname: String,
            numHits: Int,
            enableSkipping: Pruning,
            reversed: Boolean,
        ): FieldComparator<*> = object : SimpleFieldComparator<Long>() {
            private val values = LongArray(maxOf(1, numHits))
            private var bottom = 0L
            private var topValue = 0L
            private var docValues: NumericDocValues? = null

            override fun doSetNextReader(context: LeafReaderContext) {
                docValues = context.reader.numericDocValues(fieldname)
            }

            override fun compare(slot1: Int, slot2: Int): Int = values[slot1].compareTo(values[slot2])

            override fun setTopValue(value: Long) {
                topValue = value
            }

            override fun value(slot: Int): Long = values[slot]

            override fun setBottom(slot: Int) {
                bottom = values[slot]
            }

            override fun compareBottom(doc: Int): Int = bottom.compareTo(distance(doc))

            override fun compareTop(doc: Int): Int = topValue.compareTo(distance(doc))

            override fun copy(slot: Int, doc: Int) {
                values[slot] = distance(doc)
            }

            private fun distance(doc: Int): Long {
                val dv = docValues
                val raw = if (dv != null && dv.advanceExact(doc)) dv.longValue() else Long.MAX_VALUE / 2
                return abs(raw - target)
            }
        }
    }

    @Test
    fun customFieldComparatorSourceSortsInSearcherCollectorInMemoryIndexAndSearchAfter() {
        val index = InMemoryIndex().apply {
            addDocument(Document.of(TextField("body", "alpha beta"), NumericDocValuesField("price", 40L), NumericDocValuesField("tie", 2L))) // dist to 25 = 15
            addDocument(Document.of(TextField("body", "alpha"), NumericDocValuesField("price", 24L), NumericDocValuesField("tie", 5L))) // dist to 25 = 1
            addDocument(Document.of(TextField("body", "alpha"), NumericDocValuesField("price", 10L), NumericDocValuesField("tie", 1L))) // dist to 25 = 15 (smaller tie!)
            addDocument(Document.of(TextField("body", "alpha"), NumericDocValuesField("price", 28L), NumericDocValuesField("tie", 9L))) // dist to 25 = 3
        }
        val searcher = IndexSearcher(index.asReader())

        // Nearest to 25, tie-breaking by ascending "tie"
        val ascSort = Sort.of(
            SortField.Custom("price", distanceComparatorSource(25L)),
            SortField.Numeric("tie"),
        )
        val ascHits = searcher.search(TermQuery("body", "alpha"), 10, ascSort)
        assertEquals(listOf(1, 3, 2, 0), ascHits.scoreDocs.map { it.docId })

        // Verify InMemoryIndex.search(query, topN, sort), TopFieldCollectorManager, and searchAfter agree
        assertEquals(listOf(1, 3, 2, 0), index.search(TermQuery("body", "alpha"), 10, ascSort).scoreDocs.map { it.docId })
        val tfc = searcher.search(TermQuery("body", "alpha"), TopFieldCollectorManager(ascSort, 10))
        assertEquals(listOf(1, 3, 2, 0), tfc.fieldDocs.map { it.docId })

        val page1 = searcher.search(TermQuery("body", "alpha"), 2, ascSort)
        val page2 = searcher.searchAfter(page1.scoreDocs.last(), TermQuery("body", "alpha"), 2, ascSort)
        assertEquals(listOf(2, 0), page2.scoreDocs.map { it.docId })
        val fdPage1 = searcher.searchFieldDocs(TermQuery("body", "alpha"), 2, ascSort)
        val fdPage2 = searcher.searchAfterFieldDocs(fdPage1.fieldDocs.last(), TermQuery("body", "alpha"), 2, ascSort)
        assertEquals(listOf(2, 0), fdPage2.fieldDocs.map { it.docId })

        // Reversed custom sort + score-aware custom comparator
        val revSort = Sort.of(SortField.Custom("price", distanceComparatorSource(25L), reverse = true), SortField.Numeric("tie"))
        assertEquals(listOf(2, 0, 3, 1), searcher.search(TermQuery("body", "alpha"), 10, revSort).scoreDocs.map { it.docId })

        val scoreCmpSource = object : FieldComparatorSource() {
            override fun newComparator(fieldname: String, numHits: Int, enableSkipping: Pruning, reversed: Boolean): FieldComparator<*> =
                object : FieldComparator<Double>() {
                    private val vals = DoubleArray(maxOf(1, numHits))
                    override fun compare(slot1: Int, slot2: Int): Int = vals[slot1].compareTo(vals[slot2])
                    override fun setTopValue(value: Double) {}
                    override fun value(slot: Int): Double = vals[slot]
                    override fun getLeafComparator(context: LeafReaderContext): LeafFieldComparator = object : LeafFieldComparator {
                        private var scorer: Scorable? = null
                        override fun setBottom(slot: Int) {}
                        override fun compareBottom(doc: Int): Int = 0
                        override fun compareTop(doc: Int): Int = 0
                        override fun copy(slot: Int, doc: Int) {
                            vals[slot] = -(scorer?.score()?.toDouble() ?: 0.0)
                        }
                        override fun setScorer(scorer: Scorable) {
                            this.scorer = scorer
                        }
                    }
                }
        }
        val byScore = searcher.search(TermQuery("body", "beta"), 10)
        val byCustomScore = searcher.search(
            BooleanQuery(listOf(BooleanClause(TermQuery("body", "alpha"), Occur.Must), BooleanClause(TermQuery("body", "beta"), Occur.Should))),
            10,
            Sort.of(SortField.Custom("score", scoreCmpSource)),
        )
        assertEquals(byScore.scoreDocs.first().docId, byCustomScore.scoreDocs.first().docId)
    }
}
