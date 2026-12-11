package com.oddlyclever.kucene.compat.lucene10.codecs

import com.oddlyclever.kucene.compat.lucene.codecs.PostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.BlockReader
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.UniformSplitPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.UniformSplitTerms
import com.oddlyclever.kucene.compat.lucene.codecs.uniformsplit.sharedterms.STUniformSplitPostingsFormat
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.RegExp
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
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Kucene writes and reads UniformSplit dictionaries on every target; Lucene parity is in jvmTest. */
class UniformSplitRoundTripTest {
    private val numDocs = 40

    /** field -> sorted term -> sorted (doc, freq). Fields "a" and "b" share half of their terms. */
    private val data: Map<String, Map<String, List<Pair<Int, Int>>>> = buildMap {
        for ((field, offset) in listOf("a" to 0, "b" to 150)) {
            val terms = LinkedHashMap<String, List<Pair<Int, Int>>>()
            for (i in offset until offset + 300) {
                val term = "term_${i.toString().padStart(4, '0')}"
                terms[term] = (0 until 1 + i % 5).map { k -> ((i * 7 + k * 3) % numDocs) }.distinct().sorted().map { it to 1 + (it + i) % 3 }
            }
            put(field, terms.entries.sortedBy { it.key }.associate { it.key to it.value })
        }
    }

    private val fieldInfos = FieldInfos(
        listOf(FieldInfo("a", 0, IndexOptions.DOCS_AND_FREQS), FieldInfo("b", 1, IndexOptions.DOCS_AND_FREQS)),
    )

    private val fields = object : Fields() {
        override fun iterator(): Iterator<String> = data.keys.sorted().iterator()
        override fun size(): Int = data.size
        override fun terms(field: String): Terms? {
            val terms = data[field] ?: return null
            val keys = terms.keys.toList()
            return object : Terms() {
                override fun size(): Long = keys.size.toLong()
                override fun docCount(): Int = terms.values.flatMap { p -> p.map { it.first } }.toSet().size
                override fun sumTotalTermFreq(): Long = terms.values.sumOf { p -> p.sumOf { it.second.toLong() } }
                override fun iterator(): TermsEnum = object : TermsEnum() {
                    private var idx = -1
                    override fun next(): String? = (++idx).let { if (it < keys.size) keys[it] else null }
                    override fun seekCeil(term: String): SeekStatus = throw UnsupportedOperationException()
                    override fun term(): String = keys[idx]
                    override fun docFreq(): Int = terms.getValue(keys[idx]).size
                    override fun totalTermFreq(): Long = terms.getValue(keys[idx]).sumOf { it.second.toLong() }
                    override fun postings(flags: Int): PostingsEnum = listPostings(terms.getValue(keys[idx]))
                }
            }
        }
    }

    private fun listPostings(docs: List<Pair<Int, Int>>): PostingsEnum = object : PostingsEnum() {
        private var i = -1
        override fun docID(): Int = if (i < 0) -1 else if (i >= docs.size) NO_MORE_DOCS else docs[i].first
        override fun nextDoc(): Int {
            i++
            return docID()
        }
        override fun advance(target: Int): Int = slowAdvance(target)
        override fun cost(): Long = docs.size.toLong()
        override fun freq(): Int = docs[i].second
        override fun nextPosition(): Int = -1
        override fun startOffset(): Int = -1
        override fun endOffset(): Int = -1
    }

    private fun roundTrip(format: PostingsFormat) {
        val dir = ByteBuffersDirectory()
        val si = SegmentInfo("_u0", ByteArray(16) { 7 }, numDocs, "TestCodec")
        val suffix = "${format.getName()}_0"
        format.fieldsConsumer(SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fieldInfos, segmentSuffix = suffix)).use { it.write(fields, null) }
        format.fieldsProducer(SegmentReadState(dir, si, fieldInfos, segmentSuffix = suffix)).use { producer ->
            producer.checkIntegrity()
            assertEquals(listOf("a", "b"), producer.toList())
            for ((field, expected) in data) {
                val terms = assertNotNull(producer.terms(field)) as UniformSplitTerms
                assertEquals(expected.size.toLong(), terms.size())
                assertEquals(BytesRef(expected.keys.last().encodeToByteArray()).length, terms.getMax()?.length)
                val te = terms.iterator()
                for ((term, docs) in expected) {
                    assertEquals(term, te.next())
                    assertEquals(docs.size, te.docFreq())
                    val pe = te.postings(PostingsEnum.FREQS)
                    for ((doc, freq) in docs) {
                        assertEquals(doc, pe.nextDoc())
                        assertEquals(freq, pe.freq())
                    }
                    assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())
                }
                assertEquals(null, te.next())

                val seek = terms.iterator()
                val keys = expected.keys.toList()
                for (probe in listOf(keys.first(), keys[keys.size / 3], keys.last())) {
                    assertTrue(seek.seekExact(probe))
                    assertEquals(probe, seek.term())
                }
                assertFalse(seek.seekExact(keys[10] + "x"))
                assertEquals(SeekStatus.NOT_FOUND, seek.seekCeil(keys[10] + "x"))
                assertEquals(keys[11], seek.term())
                assertEquals(SeekStatus.NOT_FOUND, seek.seekCeil("a"))
                assertEquals(keys.first(), seek.term())
                assertEquals(SeekStatus.END, seek.seekCeil("zzz"))

                // A saved term state repositions without the dictionary, as in Lucene.
                val saver = terms.iterator() as BlockReader
                assertTrue(saver.seekExact(keys[42]))
                val state = saver.termState()
                val restored = terms.iterator() as BlockReader
                restored.seekExact(BytesRef(keys[42].encodeToByteArray()), state)
                assertEquals(keys[42], restored.term())
                assertEquals(expected.getValue(keys[42]).size, restored.docFreq())
                assertEquals(keys[43], restored.next())

                val compiled = CompiledAutomaton(RegExp("term_0[12].7").toAutomaton())
                val matches = generateSequence(terms.intersect(compiled)::next).toList()
                assertEquals(keys.filter { Regex("term_0[12].7").matches(it) }, matches)
                assertFailsWith<UnsupportedOperationException> { terms.intersect(compiled).seekCeil(keys[0]) }
            }
        }
    }

    @Test
    fun uniformSplitRoundTrips() = roundTrip(UniformSplitPostingsFormat())

    @Test
    fun uniformSplitSmallBlocksRoundTrip() = roundTrip(UniformSplitPostingsFormat(4, 1, null, null, true))

    @Test
    fun sharedTermsUniformSplitRoundTrips() = roundTrip(STUniformSplitPostingsFormat())

    @Test
    fun invalidSettingsAreRejected() {
        assertFailsWith<IllegalArgumentException> { UniformSplitPostingsFormat(0, 0, null, null, false) }
        assertFailsWith<IllegalArgumentException> { UniformSplitPostingsFormat(10, 10, null, null, false) }
        assertFailsWith<IllegalArgumentException> { UniformSplitPostingsFormat(999, 2, null, null, false) }
        assertFailsWith<IllegalArgumentException> {
            UniformSplitPostingsFormat(10, 1, { _, _ -> error("unused") }, null, false)
        }
    }
}
