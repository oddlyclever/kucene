package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.LeafReader
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.apache.lucene.search.suggest.InputIterator as LuceneInputIterator
import org.apache.lucene.search.suggest.UnsortedInputIterator as LuceneUnsortedInputIterator
import org.apache.lucene.search.suggest.document.Completion101PostingsFormat as LuceneCompletion101PostingsFormat
import org.apache.lucene.search.suggest.document.Completion104PostingsFormat as LuceneCompletion104PostingsFormat
import org.apache.lucene.search.suggest.document.Completion50PostingsFormat as LuceneCompletion50PostingsFormat
import org.apache.lucene.search.suggest.document.Completion84PostingsFormat as LuceneCompletion84PostingsFormat
import org.apache.lucene.search.suggest.document.Completion90PostingsFormat as LuceneCompletion90PostingsFormat
import org.apache.lucene.search.suggest.document.Completion912PostingsFormat as LuceneCompletion912PostingsFormat
import org.apache.lucene.search.suggest.document.Completion99PostingsFormat as LuceneCompletion99PostingsFormat
import org.apache.lucene.util.BytesRef as LuceneBytesRef

class LuceneCompletionPostingsParityTest {
    @Test
    fun allCompletionPostingsFormatNamesMatchLucene106() {
        val pairs = listOf(
            LuceneCompletion50PostingsFormat().name to Completion50PostingsFormat().getName(),
            LuceneCompletion84PostingsFormat().name to Completion84PostingsFormat().getName(),
            LuceneCompletion90PostingsFormat().name to Completion90PostingsFormat().getName(),
            LuceneCompletion99PostingsFormat().name to Completion99PostingsFormat().getName(),
            LuceneCompletion912PostingsFormat().name to Completion912PostingsFormat().getName(),
            LuceneCompletion101PostingsFormat().name to Completion101PostingsFormat().getName(),
            LuceneCompletion104PostingsFormat().name to Completion104PostingsFormat().getName(),
        )
        for ((expected, actual) in pairs) {
            assertEquals(expected, actual)
        }
    }

    @Test
    fun completionScorerScoreCombinesWeightAndBoostIdenticallyToLucene() {
        val dummyLeaf = object : LeafReader() {
            override val fieldInfos: FieldInfos = FieldInfos.EMPTY
            override val maxDoc: Int = 1
            override val numDocs: Int = 1
            override val liveDocs: Bits? = null
            override fun terms(field: String): Terms? = null
            override fun numericDocValues(field: String) = null
            override fun binaryDocValues(field: String) = null
            override fun sortedDocValues(field: String) = null
            override fun sortedNumericDocValues(field: String) = null
            override fun sortedSetDocValues(field: String) = null
            override fun norms(field: String) = null
            override fun storedFields() = throw UnsupportedOperationException()
            override fun close() {}
        }
        val kuceneWeight = CompletionWeight(PrefixCompletionQuery(StandardAnalyzer, "s", "a"), Automata.makeString("a"))
        val kuceneScorer = object : CompletionScorer(
            weight = kuceneWeight,
            suggester = NRTSuggester.fromEntries(emptyList()),
            reader = dummyLeaf,
            filterDocs = null,
            filtered = false,
            automaton = Automata.makeString("a"),
        ) {}
        // Lucene CompletionScorer.score(float weight, float boost):
        // if (boost == 0f) return weight; if (weight == 0f) return boost; return weight * boost;
        assertEquals(5f, kuceneScorer.score(0f, 5f))
        assertEquals(7f, kuceneScorer.score(7f, 0f))
        assertEquals(12f, kuceneScorer.score(3f, 4f))
        assertEquals(0f, kuceneScorer.score(0f, 0f))
    }

    @Test
    fun unsortedInputIteratorMatchesLucene106() {
        val entries = listOf(
            Triple("zebra", 3L, "p3"),
            Triple("alpha", 10L, "p1"),
            Triple("middle", 5L, "p2"),
        )
        val kIter = UnsortedInputIterator(
            entries.map { (t, w, p) -> SuggestEntry(t, w, p.encodeToByteArray(), setOf("ctx")) },
        )
        val lBase = object : LuceneInputIterator {
            private var idx = -1
            override fun next(): LuceneBytesRef? = if (++idx < entries.size) LuceneBytesRef(entries[idx].first) else null
            override fun weight(): Long = entries[idx].second
            override fun payload(): LuceneBytesRef = LuceneBytesRef(entries[idx].third)
            override fun hasPayloads(): Boolean = true
            override fun contexts(): Set<LuceneBytesRef> = setOf(LuceneBytesRef("ctx"))
            override fun hasContexts(): Boolean = true
        }
        val lIter = LuceneUnsortedInputIterator(lBase)

        val kOut = ArrayList<Triple<String, Long, String>>()
        while (true) {
            val t = kIter.next() ?: break
            kOut.add(Triple(t.term, kIter.weight(), kIter.payload()!!.decodeToString()))
        }
        val lOut = ArrayList<Triple<String, Long, String>>()
        while (true) {
            val t = lIter.next() ?: break
            lOut.add(Triple(t.utf8ToString(), lIter.weight(), lIter.payload().utf8ToString()))
        }
        assertEquals(lOut.toSet(), kOut.toSet())
    }

    @Test
    fun completionPostingsRoundTripProducesCompletionTermsAndReader() {
        val dir = ByteBuffersDirectory()
        val si = SegmentInfo("_0", ByteArray(16) { it.toByte() }, 2, "TestCodec")
        val fi = FieldInfos(listOf(FieldInfo("suggest", 0, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS)))
        val postingsData = mapOf("hello" to (0 to 12), "help" to (1 to 35))
        val keys = postingsData.keys.sorted()

        val fields = object : Fields() {
            override fun iterator(): Iterator<String> = listOf("suggest").iterator()
            override fun size(): Int = 1
            override fun terms(field: String): Terms? {
                if (field != "suggest") return null
                return object : Terms() {
                    override fun size(): Long = keys.size.toLong()
                    override fun docCount(): Int = 2
                    override fun sumTotalTermFreq(): Long = 47L
                    override fun iterator(): TermsEnum = object : TermsEnum() {
                        private var idx = -1
                        override fun next(): String? = (++idx).let { if (it < keys.size) keys[it] else null }
                        override fun seekCeil(term: String): SeekStatus {
                            idx = keys.indexOf(term)
                            return if (idx >= 0) SeekStatus.FOUND else SeekStatus.END
                        }
                        override fun term(): String = keys[idx]
                        override fun docFreq(): Int = 1
                        override fun totalTermFreq(): Long = postingsData[keys[idx]]!!.second.toLong()
                        override fun postings(flags: Int): PostingsEnum {
                            val (doc, freq) = postingsData[keys[idx]]!!
                            return object : PostingsEnum() {
                                private var cur = -1
                                override fun docID(): Int = cur
                                override fun nextDoc(): Int {
                                    cur = if (cur == -1) doc else NO_MORE_DOCS
                                    return cur
                                }
                                override fun advance(target: Int): Int = slowAdvance(target)
                                override fun cost(): Long = 1L
                                override fun freq(): Int = freq
                                override fun nextPosition(): Int = 0
                                override fun startOffset(): Int = -1
                                override fun endOffset(): Int = -1
                            }
                        }
                    }
                }
            }
        }

        val fmt = Completion104PostingsFormat()
        fmt.fieldsConsumer(SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)).use { it.write(fields, null) }
        fmt.fieldsProducer(SegmentReadState(dir, si, fi)).use { producer ->
            producer.checkIntegrity()
            val cTerms = assertNotNull(producer.terms("suggest") as? CompletionTerms)
            assertEquals(12L, cTerms.getMinWeight())
            assertEquals(35L, cTerms.getMaxWeight())
            assertNotNull(cTerms.suggester())
        }
    }
}
