package com.oddlyclever.kucene

import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.document.Document as LuceneDocument
import org.apache.lucene.document.Field as LuceneField
import org.apache.lucene.document.StringField as LuceneStringField
import org.apache.lucene.document.TextField as LuceneTextField
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.PostingsEnum as LucenePostingsEnum
import org.apache.lucene.index.Term as LuceneTerm
import org.apache.lucene.queries.intervals.FilteredIntervalsSource as LuceneFilteredIntervalsSource
import org.apache.lucene.queries.intervals.IntervalFilter as LuceneIntervalFilter
import org.apache.lucene.queries.intervals.IntervalIterator as LuceneIntervalIterator
import org.apache.lucene.queries.intervals.IntervalQuery as LuceneIntervalQuery
import org.apache.lucene.queries.intervals.Intervals as LuceneIntervals
import org.apache.lucene.queries.payloads.AveragePayloadFunction as LuceneAveragePayloadFunction
import org.apache.lucene.queries.payloads.MaxPayloadFunction as LuceneMaxPayloadFunction
import org.apache.lucene.queries.payloads.MinPayloadFunction as LuceneMinPayloadFunction
import org.apache.lucene.queries.payloads.SumPayloadFunction as LuceneSumPayloadFunction
import org.apache.lucene.queries.spans.FilterSpans as LuceneFilterSpans
import org.apache.lucene.queries.spans.NearSpansOrdered as LuceneNearSpansOrdered
import org.apache.lucene.queries.spans.NearSpansUnordered as LuceneNearSpansUnordered
import org.apache.lucene.queries.spans.SpanPositionCheckQuery as LuceneSpanPositionCheckQuery
import org.apache.lucene.queries.spans.SpanScorer as LuceneSpanScorer
import org.apache.lucene.queries.spans.SpanTermQuery as LuceneSpanTermQuery
import org.apache.lucene.queries.spans.Spans as LuceneSpans
import org.apache.lucene.queries.spans.TermSpans as LuceneTermSpans
import org.apache.lucene.search.DocIdSetIterator as LuceneDISI
import org.apache.lucene.search.IndexSearcher as LuceneIndexSearcher
import org.apache.lucene.store.ByteBuffersDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LuceneQueriesPayloadsIntervalsSpansParityTest {

    @Test
    fun payloadFunctionsMatchLucene106() {
        val pairs = listOf(
            AveragePayloadFunction to LuceneAveragePayloadFunction(),
            MaxPayloadFunction to LuceneMaxPayloadFunction(),
            MinPayloadFunction to LuceneMinPayloadFunction(),
            SumPayloadFunction to LuceneSumPayloadFunction(),
        )
        val inputs = listOf(1.5f, 4.25f, 0.75f, 3.0f)
        for ((kFn, lFn) in pairs) {
            var kScore = 0f
            var lScore = 0f
            for ((i, f) in inputs.withIndex()) {
                kScore = kFn.currentScore(i, kScore, f)
                lScore = lFn.currentScore(i, "f", i, i + 1, i, lScore, f)
                assertEquals(lScore, kScore, 1e-6f)
            }
            assertEquals(lFn.docScore(0, "f", inputs.size, lScore), kFn.docScore(inputs.size, kScore), 1e-6f)
            assertEquals(lFn.docScore(0, "f", 0, 0f), kFn.docScore(0, 0f), 1e-6f)
        }
    }

    @Test
    fun intervalIteratorFilteredIntervalsAndSpansMatchLucene106() {
        val docs = listOf(
            "d0" to "socket timeout retry socket",
            "d1" to "retry timeout a socket",
            "d2" to "socket x y timeout retry",
            "d3" to "other unrelated terms",
        )
        val kIndex = InMemoryIndex()
        val lDir = ByteBuffersDirectory()
        IndexWriter(lDir, IndexWriterConfig(StandardAnalyzer())).use { lw ->
            for ((id, body) in docs) {
                kIndex.addDocument(Document.of(StringField("id", id), TextField("body", body, stored = true)))
                lw.addDocument(
                    LuceneDocument().apply {
                        add(LuceneStringField("id", id, LuceneField.Store.YES))
                        add(LuceneTextField("body", body, LuceneField.Store.YES))
                    },
                )
            }
        }

        val kReader = kIndex.asReader()
        val kLeafCtx = kReader.leaves().single()
        val lReader = DirectoryReader.open(lDir)
        val lLeafCtx = lReader.leaves().single()

        // 1. Compare IntervalIterator & FilteredIntervalsSource
        val kOrdered = Intervals.ordered(Intervals.term("socket"), Intervals.term("timeout"))
        val lOrdered = LuceneIntervals.ordered(LuceneIntervals.term("socket"), LuceneIntervals.term("timeout"))
        val kFilteredSrc = object : FilteredIntervalsSource("narrow", kOrdered) {
            override fun accept(it: IntervalIterator): Boolean = it.gaps() <= 1
        }
        val lFilteredSrc = object : LuceneFilteredIntervalsSource("narrow", lOrdered) {
            override fun accept(it: LuceneIntervalIterator): Boolean = it.gaps() <= 1
        }
        val kSearcher = IndexSearcher(kReader)
        val lSearcher = LuceneIndexSearcher(lReader)
        val kIntervalIds = kSearcher.search(IntervalQuery("body", kFilteredSrc), 10).scoreDocs.map { kSearcher.storedDocument(it.docId).get("id") }
        val lIntervalIds = lSearcher.search(LuceneIntervalQuery("body", lFilteredSrc), 10).scoreDocs.map { lSearcher.storedFields().document(it.doc).get("id") }
        assertEquals(lIntervalIds.toSet(), kIntervalIds.toSet())

        val kIntIt = kOrdered.intervals("body", kLeafCtx)!!
        val lIntIt = lOrdered.intervals("body", lLeafCtx)!!
        val kIntFilter = object : IntervalFilter(kIntIt) {
            override fun accept(): Boolean = input.gaps() <= 2
        }
        val lIntFilter = object : LuceneIntervalFilter(lIntIt) {
            override fun accept(): Boolean = `in`.gaps() <= 2
        }
        val kIntervals = ArrayList<Triple<Int, Int, Int>>()
        while (kIntFilter.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
            while (kIntFilter.nextInterval() != IntervalIterator.NO_MORE_INTERVALS) {
                kIntervals.add(Triple(kIntFilter.docID(), kIntFilter.start(), kIntFilter.end()))
            }
        }
        val lIntervals = ArrayList<Triple<Int, Int, Int>>()
        while (lIntFilter.nextDoc() != LuceneDISI.NO_MORE_DOCS) {
            while (lIntFilter.nextInterval() != LuceneIntervalIterator.NO_MORE_INTERVALS) {
                lIntervals.add(Triple(lIntFilter.docID(), lIntFilter.start(), lIntFilter.end()))
            }
        }
        assertEquals(lIntervals, kIntervals)

        // 2. Compare NearSpansOrdered & NearSpansUnordered & FilterSpans & SpanScorer sloppyFreq
        val kTerms = kLeafCtx.reader.terms("body")!!
        val lTerms = lLeafCtx.reader().terms("body")!!
        fun kTermSpans(t: String): TermSpans {
            val te = kTerms.iterator()
            assertTrue(te.seekExact(t))
            return TermSpans(te.postings(PostingsEnum.ALL), "body", t, 1f)
        }
        fun lTermSpans(t: String): LuceneTermSpans {
            val te = lTerms.iterator()
            assertTrue(te.seekExact(org.apache.lucene.util.BytesRef(t)))
            return LuceneTermSpans(te.postings(null, LucenePostingsEnum.ALL.toInt())!!, LuceneTerm("body", t), 1f)
        }

        val kOrdNear = NearSpansOrdered(2, listOf(kTermSpans("socket"), kTermSpans("timeout")))
        val lOrdNear = LuceneNearSpansOrdered(2, listOf(lTermSpans("socket"), lTermSpans("timeout")))
        val kOrdList = ArrayList<Triple<Int, Int, Int>>()
        while (kOrdNear.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
            while (kOrdNear.nextStartPosition() != Spans.NO_MORE_POSITIONS) {
                kOrdList.add(Triple(kOrdNear.docID(), kOrdNear.startPosition(), kOrdNear.endPosition()))
            }
        }
        val lOrdList = ArrayList<Triple<Int, Int, Int>>()
        while (lOrdNear.nextDoc() != LuceneDISI.NO_MORE_DOCS) {
            while (lOrdNear.nextStartPosition() != LuceneSpans.NO_MORE_POSITIONS) {
                lOrdList.add(Triple(lOrdNear.docID(), lOrdNear.startPosition(), lOrdNear.endPosition()))
            }
        }
        assertEquals(lOrdList, kOrdList)

        val kUnordNear = NearSpansUnordered(2, listOf(kTermSpans("socket"), kTermSpans("timeout")))
        val lUnordNear = LuceneNearSpansUnordered(2, listOf(lTermSpans("socket"), lTermSpans("timeout")))
        val kUnordList = ArrayList<Triple<Int, Int, Int>>()
        while (kUnordNear.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
            while (kUnordNear.nextStartPosition() != Spans.NO_MORE_POSITIONS) {
                kUnordList.add(Triple(kUnordNear.docID(), kUnordNear.startPosition(), kUnordNear.endPosition()))
            }
        }
        val lUnordList = ArrayList<Triple<Int, Int, Int>>()
        while (lUnordNear.nextDoc() != LuceneDISI.NO_MORE_DOCS) {
            while (lUnordNear.nextStartPosition() != LuceneSpans.NO_MORE_POSITIONS) {
                lUnordList.add(Triple(lUnordNear.docID(), lUnordNear.startPosition(), lUnordNear.endPosition()))
            }
        }
        assertEquals(lUnordList, kUnordList)

        // 3. Compare SpanPositionCheckQuery results
        val kPosQuery = object : SpanPositionCheckQuery(SpanTermQuery("body", "socket")) {
            override fun acceptPosition(spans: Spans): FilterSpans.AcceptStatus =
                if (spans.startPosition() == 0) FilterSpans.AcceptStatus.YES else FilterSpans.AcceptStatus.NO
        }
        val lPosQuery = object : LuceneSpanPositionCheckQuery(LuceneSpanTermQuery(LuceneTerm("body", "socket"))) {
            override fun acceptPosition(spans: LuceneSpans): LuceneFilterSpans.AcceptStatus =
                if (spans.startPosition() == 0) LuceneFilterSpans.AcceptStatus.YES else LuceneFilterSpans.AcceptStatus.NO

            override fun toString(field: String?): String = "posCheck"
        }
        val kPosIds = kSearcher.search(kPosQuery, 10).scoreDocs.map { kSearcher.storedDocument(it.docId).get("id") }
        val lPosIds = lSearcher.search(lPosQuery, 10).scoreDocs.map { lSearcher.storedFields().document(it.doc).get("id") }
        assertEquals(lPosIds.toSet(), kPosIds.toSet())

        // 4. Compare SpanScorer sloppyFreq on FilterSpans against Lucene 10.6 NearSpansUnordered width formula
        val kFilt = object : FilterSpans(NearSpansUnordered(2, listOf(kTermSpans("socket"), kTermSpans("timeout")))) {
            override fun accept(candidate: Spans): AcceptStatus = AcceptStatus.YES
        }
        val lFilt = object : LuceneFilterSpans(LuceneNearSpansUnordered(2, listOf(lTermSpans("socket"), lTermSpans("timeout")))) {
            override fun accept(candidate: LuceneSpans): AcceptStatus = AcceptStatus.YES
        }
        val kScorer = SpanScorer(kFilt)
        val kFreqs = ArrayList<Pair<Int, Float>>()
        while (kScorer.iterator().nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
            kFreqs.add(kScorer.docID() to kScorer.sloppyFreq())
        }
        val lFreqs = ArrayList<Pair<Int, Float>>()
        while (lFilt.nextDoc() != LuceneDISI.NO_MORE_DOCS) {
            var freq = 0f
            while (lFilt.nextStartPosition() != LuceneSpans.NO_MORE_POSITIONS) {
                freq += 1.0f / (1.0f + lFilt.width())
            }
            lFreqs.add(lFilt.docID() to freq)
        }
        assertEquals(lFreqs.size, kFreqs.size)
        for ((expected, actual) in lFreqs.zip(kFreqs)) {
            assertEquals(expected.first, actual.first)
            assertEquals(expected.second, actual.second, 1e-6f)
        }

        lReader.close()
        lDir.close()
    }
}
