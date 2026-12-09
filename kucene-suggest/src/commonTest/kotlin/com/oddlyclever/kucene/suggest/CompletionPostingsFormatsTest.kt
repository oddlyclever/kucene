package com.oddlyclever.kucene.suggest

import com.oddlyclever.kucene.CharTermAttribute
import com.oddlyclever.kucene.PositionIncrementAttribute
import com.oddlyclever.kucene.StandardAnalyzer
import com.oddlyclever.kucene.TokenStream
import com.oddlyclever.kucene.compat.lucene.fst.IntsRef
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.automaton.Automata
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.TermsEnum
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class SimpleTermStream(private val words: List<String>) : TokenStream() {
    private val termAtt = addAttribute<CharTermAttribute>()
    private val posAtt = addAttribute<PositionIncrementAttribute>()
    private var idx = 0

    override fun reset() {
        idx = 0
    }

    override fun incrementToken(): Boolean {
        if (idx >= words.size) return false
        clearAttributes()
        termAtt.setEmpty().append(words[idx++])
        posAtt.setPositionIncrement(1)
        return true
    }
}

private class TestCompletionScorer(
    weight: CompletionWeight,
    suggester: NRTSuggester,
    private val allowedDocIds: Set<Int>?,
) : CompletionScorer(
    weight = weight,
    suggester = suggester,
    reader = SuggestIndexWriterReaderStub(),
    filterDocs = if (allowedDocIds == null) null else object : com.oddlyclever.kucene.store.index.Bits {
        override val length: Int = 100
        override fun get(index: Int): Boolean = index in allowedDocIds
    },
    filtered = allowedDocIds != null,
    automaton = weight.getAutomaton(),
    internalMarker = true,
)

private class SuggestIndexWriterReaderStub : com.oddlyclever.kucene.store.index.LeafReader() {
    override val fieldInfos: FieldInfos = FieldInfos.EMPTY
    override val maxDoc: Int = 10
    override val numDocs: Int = 10
    override val liveDocs: com.oddlyclever.kucene.store.index.Bits? = null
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

class CompletionPostingsFormatsTest {
    @Test
    fun allCompletionPostingsFormatsAndRoundTripWriteReadWork() {
        val formats = listOf(
            Completion50PostingsFormat() to "completion",
            Completion84PostingsFormat() to "Completion84",
            Completion90PostingsFormat() to "Completion90",
            Completion99PostingsFormat() to "Completion99",
            Completion912PostingsFormat() to "Completion912",
            Completion101PostingsFormat() to "Completion101",
            Completion104PostingsFormat() to "Completion104",
        )
        for ((fmt, expectedName) in formats) {
            assertEquals(expectedName, fmt.getName())
        }

        val dir = ByteBuffersDirectory()
        val si = SegmentInfo("_0", ByteArray(16) { it.toByte() }, 2, "TestCodec")
        val fi = FieldInfos(listOf(FieldInfo("suggest", 0, IndexOptions.DOCS_AND_FREQS_AND_POSITIONS)))
        val writeState = SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)
        val postingsData = mapOf("hello" to (0 to 12), "help" to (1 to 35))

        val fields = object : Fields() {
            override fun iterator(): Iterator<String> = listOf("suggest").iterator()
            override fun size(): Int = 1
            override fun terms(field: String): Terms? {
                if (field != "suggest") return null
                val keys = postingsData.keys.sorted()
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
        fmt.fieldsConsumer(writeState).use { consumer ->
            consumer.write(fields, null)
        }

        val readState = SegmentReadState(dir, si, fi)
        fmt.fieldsProducer(readState).use { producer ->
            producer.checkIntegrity()
            val cTerms = producer.terms("suggest") as? CompletionTerms
            assertNotNull(cTerms)
            assertEquals(12L, cTerms.getMinWeight())
            assertEquals(35L, cTerms.getMaxWeight())
            assertEquals(0.toByte(), cTerms.getType())

            val nrt = assertNotNull(cTerms.suggester())
            val q = PrefixCompletionQuery(StandardAnalyzer, "suggest", "help")
            val weight = CompletionWeight(q, Automata.makeString("help"))
            val scorer = TestCompletionScorer(weight, nrt, null)
            val collector = TopSuggestDocsCollector(5)
            assertEquals(10, scorer.score(collector, null, 0, 10))
            val hits = collector.get()
            assertEquals(1, hits.scoreLookupDocs.size)
            assertEquals("help", hits.scoreLookupDocs[0].key)
            assertEquals(35f, hits.scoreLookupDocs[0].score)
        }
    }

    @Test
    fun completionTokenStreamNrtEncodeDecodeWeightAndScorerWork() {
        val stream = CompletionTokenStream(SimpleTermStream(listOf("apache", "lucene")))
        val payload = byteArrayOf(1, 2, 3)
        stream.setPayload(payload)
        assertContentEquals(payload, stream.getPayload())

        stream.reset()
        assertTrue(stream.incrementToken())
        val termAtt = stream.getAttribute<CharTermAttribute>()!!
        val payloadAtt = stream.getAttribute<com.oddlyclever.kucene.PayloadAttribute>()!!
        assertEquals("apache${CompletionAnalyzer.SEP_LABEL}lucene", termAtt.toString())
        assertContentEquals(payload, payloadAtt.getPayload())
        assertFalse(stream.incrementToken())
        stream.end()
        stream.close()

        val automaton = CompletionTokenStream(SimpleTermStream(listOf("search", "engine"))).toAutomaton()
        assertTrue(automaton.getNumStates() > 0)

        assertEquals(Int.MAX_VALUE.toLong(), NRTSuggester.encode(0L))
        assertEquals(0L, NRTSuggester.encode(Int.MAX_VALUE.toLong()))
        assertEquals(42L, NRTSuggester.decode(NRTSuggester.encode(42L)))
        assertFailsWith<UnsupportedOperationException> { NRTSuggester.encode(-1L) }
        assertFailsWith<UnsupportedOperationException> { NRTSuggester.encode(Int.MAX_VALUE.toLong() + 1L) }

        val nrt = NRTSuggester.fromEntries(listOf(Triple("lucene", 10L, 0), Triple("solr", 20L, 1)))
        val reader = CompletionsTermsReader(nrt, 10L, 20L, 1)
        assertTrue(reader.ramBytesUsed() > 0L)
        assertEquals(1, reader.getChildResources().size)

        val weight = CompletionWeight(PrefixCompletionQuery(StandardAnalyzer, "f", "l"), Automata.makeString("lucene"))
        val scorer = TestCompletionScorer(weight, nrt, setOf(0))
        assertEquals(5f, scorer.score(0f, 5f))
        assertEquals(5f, scorer.score(5f, 0f))
        assertEquals(12f, scorer.score(3f, 4f))
        assertTrue(scorer.accept(0, null))
        assertFalse(scorer.accept(1, null))
        assertFalse(weight.explain(com.oddlyclever.kucene.store.index.LeafReaderContext(SuggestIndexWriterReaderStub(), 0, 0), 0).isMatch)
        weight.hashCode()
    }
}
