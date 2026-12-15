package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.LeafReaderContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TopDocsCollectorAndFieldValueHitQueueTest {

    private class SimpleHitCollector(size: Int) : TopDocsCollector<ScoreDoc>(HitQueue(size, prePopulate = false)) {
        private lateinit var leafScorer: Scorable
        private var docBase = 0

        override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE

        override fun getLeafCollector(context: LeafReaderContext): LeafCollector {
            docBase = context.docBase
            return object : LeafCollector {
                override fun setScorer(scorer: Scorable) {
                    leafScorer = scorer
                }

                override fun collect(doc: Int) {
                    totalHits++
                    pq!!.insertWithOverflow(ScoreDoc(docBase + doc, leafScorer.score()))
                }
            }
        }
    }

    @Test
    fun hitQueueAndTopDocsCollectorPaginationWorkProperly() {
        val prePop = HitQueue(2, prePopulate = true)
        assertEquals(2, prePop.size())
        assertEquals(Double.NEGATIVE_INFINITY, prePop.top()?.score?.toDouble())

        val hq = HitQueue(3)
        hq.insertWithOverflow(ScoreDoc(2, 1.5f))
        hq.insertWithOverflow(ScoreDoc(5, 3.0f))
        hq.insertWithOverflow(ScoreDoc(1, 3.0f))
        hq.insertWithOverflow(ScoreDoc(4, 2.0f))
        // Lowest score in top-3 should be 2.0 at doc 4 (ties broken by ascending docId)
        assertEquals(listOf(ScoreDoc(1, 3.0f), ScoreDoc(5, 3.0f), ScoreDoc(4, 2.0f)), hq.drainToListHighestFirst())

        val idx = InMemoryIndex()
        idx.addDocument(Document.of(TextField("body", "lucene search"), NumericDocValuesField("rank", 10L)))
        idx.addDocument(Document.of(TextField("body", "lucene kucene search"), NumericDocValuesField("rank", 20L)))
        idx.addDocument(Document.of(TextField("body", "search"), NumericDocValuesField("rank", 5L)))
        idx.addDocument(Document.of(TextField("body", "search search search"), NumericDocValuesField("rank", 15L)))

        idx.asReader().use { reader ->
            val searcher = IndexSearcher(reader)
            val q = TermQuery("body", "search")

            val cAll = SimpleHitCollector(10)
            searcher.search(q, cAll)
            assertEquals(4, cAll.getTotalHits())
            val full = cAll.topDocs()
            assertEquals(4, full.scoreDocs.size)

            val cPage = SimpleHitCollector(10)
            searcher.search(q, cPage)
            val page = cPage.topDocs(start = 1, howMany = 2)
            assertEquals(4, page.totalHits)
            assertEquals(full.scoreDocs.subList(1, 3), page.scoreDocs)

            val cEmpty = SimpleHitCollector(10)
            searcher.search(q, cEmpty)
            assertEquals(TopDocsCollector.EMPTY_TOPDOCS, cEmpty.topDocs(start = 10, howMany = 2))
            assertFailsWith<IllegalArgumentException> { cEmpty.topDocs(start = -1, howMany = 1) }
            assertFailsWith<IllegalArgumentException> { cEmpty.topDocs(start = 0, howMany = -1) }
        }
    }

    @Test
    fun builtInComparatorsAndFieldValueHitQueueSortMatchesLuceneConventions() {
        val idx = InMemoryIndex()
        idx.addDocument(
            Document.of(
                TextField("body", "item"),
                NumericDocValuesField("num", 30L),
                DoubleDocValuesField("dbl", 1.5),
                SortedDocValuesField("tag", "beta"),
                BinaryDocValuesField("bin", byteArrayOf(3, 1)),
            ),
        )
        idx.addDocument(
            Document.of(
                TextField("body", "item"),
                NumericDocValuesField("num", 10L),
                DoubleDocValuesField("dbl", 2.5),
                // intentionally missing tag & bin to test missingFirst/missingLast
            ),
        )
        idx.addDocument(
            Document.of(
                TextField("body", "item"),
                NumericDocValuesField("num", 10L),
                DoubleDocValuesField("dbl", 0.5),
                SortedDocValuesField("tag", "alpha"),
                BinaryDocValuesField("bin", byteArrayOf(1, 2)),
            ),
        )

        idx.asReader().use { reader ->
            val ctx = reader.leaves().single()

            // Test FieldValueHitQueue with SortField.Numeric + SortField.DoubleField (reverse)
            val fields = listOf(
                SortField.Numeric("num", reverse = false),
                SortField.DoubleField("dbl", reverse = true),
            )
            val q = FieldValueHitQueue.create<FieldValueHitQueue.Entry>(fields, size = 3)
            val leafComps = q.getComparators(ctx)
            for (doc in 0 until 3) {
                leafComps.forEach { it.copy(doc, doc) }
                q.add(FieldValueHitQueue.Entry(slot = doc, doc = doc, score = doc.toDouble()))
            }
            val popped = ArrayList<FieldDoc>()
            while (q.size() > 0) {
                popped.add(q.fillFields(q.pop()!!))
            }
            popped.reverse()
            // num=10 dbl=2.5 (doc 1), num=10 dbl=0.5 (doc 2), num=30 dbl=1.5 (doc 0)
            assertEquals(listOf(1, 2, 0), popped.map { it.docId })
            assertEquals(listOf(10L, 2.5), popped[0].fields)

            // Test StringValComparator missingFirst vs missingLast & TermValComparator binary unsigned compare
            val strMissingFirst = SortField.StringField("tag", missingLast = false).getComparator(3)
            @Suppress("UNCHECKED_CAST")
            val scFirst = strMissingFirst as FieldComparator<String?>
            val lcfFirst = scFirst.getLeafComparator(ctx)
            for (d in 0 until 3) lcfFirst.copy(d, d)
            assertNull(scFirst.value(1))
            assertTrue(scFirst.compare(1, 2) < 0)

            val strMissingLast = SortField.StringField("tag", missingLast = true).getComparator(3)
            val lcfLast = strMissingLast.getLeafComparator(ctx)
            for (d in 0 until 3) lcfLast.copy(d, d)
            assertTrue(strMissingLast.compare(1, 2) > 0)

            val binComp = SortField.withoutPruning(SortField.Binary("bin", missingLast = true)).getComparator(3)
            val lcfBin = binComp.getLeafComparator(ctx)
            for (d in 0 until 3) lcfBin.copy(d, d)
            assertContentEquals(byteArrayOf(1, 2), binComp.value(2) as ByteArray)
            assertTrue(binComp.compare(2, 0) < 0)
            assertTrue(binComp.compare(1, 0) > 0)

            // DocComparator & RelevanceComparator
            val docComp = SortField.Doc().getComparator(2) as DocComparator
            val lDoc = docComp.getLeafComparator(ctx)
            lDoc.copy(0, 2)
            lDoc.copy(1, 0)
            assertTrue(docComp.compare(1, 0) < 0)

            val relComp = SortField.Score().getComparator(2) as RelevanceComparator
            val lRel = relComp.getLeafComparator(ctx)
            var mockScore = 2.0f
            val scorer = object : Scorable() {
                override fun score(): Float = mockScore
            }
            lRel.setScorer(scorer)
            lRel.copy(0, 0)
            mockScore = 5.0f
            lRel.copy(1, 1)
            assertTrue(relComp.compare(1, 0) < 0)
        }
    }
}
