package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.PriorityQueue
import org.apache.lucene.analysis.standard.StandardAnalyzer as LuceneStandardAnalyzer
import org.apache.lucene.document.BinaryDocValuesField as LuceneBinaryDocValuesField
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.DoubleDocValuesField as LuceneDoubleDocValuesField
import org.apache.lucene.document.NumericDocValuesField as LuceneNumericDocValuesField
import org.apache.lucene.document.SortedDocValuesField as LuceneSortedDocValuesField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.LeafReaderContext as LuceneLeafReaderContext
import org.apache.lucene.search.Collector as LuceneCollector
import org.apache.lucene.search.FieldValueHitQueue as LuceneFieldValueHitQueue
import org.apache.lucene.search.HitQueue as LuceneHitQueue
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.search.LeafCollector as LuceneLeafCollector
import org.apache.lucene.search.MatchAllDocsQuery as LuceneMatchAllDocsQuery
import org.apache.lucene.search.Scorable as LuceneScorable
import org.apache.lucene.search.ScoreDoc as LuceneScoreDoc
import org.apache.lucene.search.ScoreMode as LuceneScoreMode
import org.apache.lucene.search.SortField as LuceneSortField
import org.apache.lucene.search.TopDocsCollector as LuceneTopDocsCollector
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.BytesRef
import org.apache.lucene.util.PriorityQueue as LucenePriorityQueue
import kotlin.test.Test
import kotlin.test.assertEquals

class LucenePriorityQueueAndHitQueueParityTest {

    private class KCollector(size: Int) : TopDocsCollector<ScoreDoc>(HitQueue(size, prePopulate = false)) {
        private var docBase = 0
        private lateinit var scorer: Scorable

        override fun scoreMode(): ScoreMode = ScoreMode.COMPLETE

        override fun getLeafCollector(context: com.oddlyclever.kucene.store.index.LeafReaderContext): LeafCollector {
            docBase = context.docBase
            return object : LeafCollector {
                override fun setScorer(scorer: Scorable) {
                    this@KCollector.scorer = scorer
                }

                override fun collect(doc: Int) {
                    totalHits++
                    pq!!.insertWithOverflow(ScoreDoc(docBase + doc, scorer.score().toDouble()))
                }
            }
        }
    }

    private class LCollector(size: Int) : LuceneTopDocsCollector<LuceneScoreDoc>(LuceneHitQueue(size, false)) {
        private var docBase = 0
        private lateinit var scorer: LuceneScorable

        override fun scoreMode(): LuceneScoreMode = LuceneScoreMode.COMPLETE

        override fun getLeafCollector(context: LuceneLeafReaderContext): LuceneLeafCollector {
            docBase = context.docBase
            return object : LuceneLeafCollector {
                override fun setScorer(scorer: LuceneScorable) {
                    this@LCollector.scorer = scorer
                }

                override fun collect(doc: Int) {
                    totalHits++
                    pq.insertWithOverflow(LuceneScoreDoc(docBase + doc, scorer.score()))
                }
            }
        }
    }

    @Test
    fun priorityQueueHitQueueAndTopDocsCollectorMatchLucene106() {
        val inputs = listOf(42, 7, 99, 13, 7, 55, 100, 1, 88)
        val kPq = PriorityQueue.usingComparator<Int>(4, naturalOrder())
        val lPq: LucenePriorityQueue<Int> = object : LucenePriorityQueue<Int>(4) {
            override fun lessThan(a: Int, b: Int): Boolean = a < b
        }
        val kEvicted = inputs.map { kPq.insertWithOverflow(it) }
        val lEvicted = inputs.map { lPq.insertWithOverflow(it) }
        assertEquals(lEvicted, kEvicted)
        assertEquals(
            List(lPq.size()) { lPq.pop() },
            kPq.drainToListLowestFirst(),
        )

        val scorePairs = listOf(
            0 to 1.2f,
            3 to 2.5f,
            1 to 2.5f,
            4 to 0.5f,
            2 to 3.0f,
            5 to 2.5f,
        )
        val kHq = HitQueue(4)
        val lHq = LuceneHitQueue(4, false)
        for ((doc, score) in scorePairs) {
            kHq.insertWithOverflow(ScoreDoc(doc, score.toDouble()))
            lHq.insertWithOverflow(LuceneScoreDoc(doc, score))
        }
        val kPopped = kHq.drainToListHighestFirst().map { it.docId to it.score.toFloat() }
        val lPopped = Array(lHq.size()) { LuceneScoreDoc(0, 0f) }.also { arr ->
            for (i in arr.size - 1 downTo 0) arr[i] = lHq.pop()
        }.map { it.doc to it.score }
        assertEquals(lPopped, kPopped)

        // TopDocsCollector pagination parity over matching docs
        val kIdx = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        IndexWriter(lDir, IndexWriterConfig(LuceneStandardAnalyzer())).use { iw ->
            val texts = listOf("a", "b c", "a d e", "a f", "g", "a h i j")
            for (t in texts) {
                kIdx.addDocument(Document.of(TextField("f", t)))
                iw.addDocument(LuceneDocument().apply { add(LuceneTextField("f", t, org.apache.lucene.document.Field.Store.NO)) })
            }
        }
        kIdx.asReader().use { kr ->
            DirectoryReader.open(lDir).use { lr ->
                val ks = IndexSearcher(kr)
                val ls = LuceneIndexSearcher(lr)

                val kc = KCollector(5)
                val lc = LCollector(5)
                ks.search(TermQuery("f", "a"), kc)
                ls.search(org.apache.lucene.search.TermQuery(org.apache.lucene.index.Term("f", "a")), lc)

                val kt = kc.topDocs(start = 1, howMany = 2)
                val lt = lc.topDocs(1, 2)
                assertEquals(lt.totalHits.value.toInt(), kt.totalHits)
                assertEquals(lt.scoreDocs.map { it.doc }, kt.scoreDocs.map { it.docId })
            }
        }
    }

    @Test
    fun fieldValueHitQueueMatchesLucene106MultiFieldOrder() {
        val docs = listOf(
            Triple(20L, 1.5, "charlie"),
            Triple(10L, 3.0, "beta"),
            Triple(10L, 3.0, "alpha"),
            Triple(10L, 2.0, null),
            Triple(30L, 0.5, "delta"),
        )
        val kIdx = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        IndexWriter(lDir, IndexWriterConfig(LuceneStandardAnalyzer())).use { iw ->
            for ((idx, row) in docs.withIndex()) {
                val (num, dbl, str) = row
                val kFields = mutableListOf<Field>(
                    TextField("id", idx.toString()),
                    NumericDocValuesField("num", num),
                    DoubleDocValuesField("dbl", dbl),
                )
                val lDoc = LuceneDocument().apply {
                    add(LuceneTextField("id", idx.toString(), org.apache.lucene.document.Field.Store.NO))
                    add(LuceneNumericDocValuesField("num", num))
                    add(LuceneDoubleDocValuesField("dbl", dbl))
                }
                if (str != null) {
                    kFields.add(SortedDocValuesField("str", str))
                    lDoc.add(LuceneSortedDocValuesField("str", BytesRef(str)))
                }
                kIdx.addDocument(Document(kFields))
                iw.addDocument(lDoc)
            }
        }

        val kFields = listOf(
            SortField.Numeric("num", reverse = false),
            SortField.DoubleField("dbl", reverse = true),
            SortField.StringField("str", reverse = false, missingLast = false),
        )
        val lFields = arrayOf(
            LuceneSortField("num", LuceneSortField.Type.LONG, false),
            LuceneSortField("dbl", LuceneSortField.Type.DOUBLE, true),
            LuceneSortField("str", LuceneSortField.Type.STRING, false).apply { setMissingValue(LuceneSortField.STRING_FIRST) },
        )

        kIdx.asReader().use { kr ->
            DirectoryReader.open(lDir).use { lr ->
                val kq = FieldValueHitQueue.create<FieldValueHitQueue.Entry>(kFields, docs.size)
                val kCtx = kr.leaves().single()
                val kComps = kq.getComparators(kCtx)

                val lq = LuceneFieldValueHitQueue.create<LuceneFieldValueHitQueue.Entry>(lFields, docs.size)
                val lCtx = lr.leaves().single()
                val lComps = lq.getComparators(lCtx)

                for (d in docs.indices) {
                    kComps.forEach { it.copy(d, d) }
                    kq.add(FieldValueHitQueue.Entry(d, d))
                    lComps.forEach { it.copy(d, d) }
                    lq.add(LuceneFieldValueHitQueue.Entry(d, d))
                }

                val kDocs = ArrayList<Int>()
                while (kq.size() > 0) kDocs.add(kq.pop()!!.doc)
                kDocs.reverse()

                val lDocs = ArrayList<Int>()
                while (lq.size() > 0) lDocs.add(lq.pop()!!.doc)
                lDocs.reverse()

                assertEquals(lDocs, kDocs)
            }
        }
    }
}
