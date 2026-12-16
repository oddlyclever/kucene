package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords.BlockTreeOrdsPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords.OrdsBlockTreeTermsReader
import com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords.OrdsBlockTreeTermsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords.OrdsFieldReader
import com.oddlyclever.kucene.compat.lucene.codecs.blocktreeords.OrdsSegmentTermsEnum
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.automaton.CompiledAutomaton
import com.oddlyclever.kucene.store.automaton.RegExp
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.Impact
import com.oddlyclever.kucene.store.index.ImpactsEnum
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.NumericDocValues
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
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class OrdsTestTermState(
    var offset: Long = 0L,
) : BlockTermState() {
    override fun clone(): OrdsTestTermState = OrdsTestTermState(offset).also { it.copyFrom(this) }
}

private class OrdsTestPostingsWriter(
    state: SegmentWriteState,
) : PushPostingsWriterBase() {
    private val docsOut: IndexOutput = state.directory.createOutput(
        IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, "odoc"),
        state.context,
    )
    private val docs = ArrayList<Pair<Int, Int>>()

    init {
        CodecUtil.writeIndexHeader(docsOut, "OrdsTestDoc", 1, state.segmentInfo.id, state.segmentSuffix)
    }

    override fun init(termsOut: IndexOutput, state: SegmentWriteState) {
        CodecUtil.writeIndexHeader(termsOut, "OrdsTestTerms", 1, state.segmentInfo.id, state.segmentSuffix)
    }

    override fun newTermState(): BlockTermState = OrdsTestTermState()

    override fun startTerm(norms: NumericDocValues?) {
        docs.clear()
    }

    override fun startDoc(docID: Int, freq: Int) {
        docs.add(docID to freq)
    }

    override fun addPosition(position: Int, payload: ByteArray?, startOffset: Int, endOffset: Int) {}

    override fun finishDoc() {}

    override fun finishTerm(state: BlockTermState) {
        val typed = state as OrdsTestTermState
        typed.offset = docsOut.filePointer
        docsOut.writeVInt(docs.size)
        for ((d, f) in docs) {
            docsOut.writeVInt(d)
            docsOut.writeVInt(f)
        }
    }

    override fun encodeTerm(out: DataOutput, fieldInfo: FieldInfo, state: BlockTermState, absolute: Boolean) {
        out.writeVLong((state as OrdsTestTermState).offset)
    }

    override fun close() {
        CodecUtil.writeFooter(docsOut)
        docsOut.close()
    }
}

private class OrdsTestPostingsReader(
    state: SegmentReadState,
) : PostingsReaderBase() {
    private val docsIn: IndexInput = state.directory.openInput(
        IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, "odoc"),
        state.context,
    )

    init {
        CodecUtil.checkIndexHeader(docsIn, "OrdsTestDoc", 1, 1, state.segmentInfo.id, state.segmentSuffix)
    }

    override fun init(termsIn: IndexInput, state: SegmentReadState) {
        CodecUtil.checkIndexHeader(termsIn, "OrdsTestTerms", 1, 1, state.segmentInfo.id, state.segmentSuffix)
    }

    override fun newTermState(): BlockTermState = OrdsTestTermState()

    override fun decodeTerm(inInput: DataInput, fieldInfo: FieldInfo, state: BlockTermState, absolute: Boolean) {
        (state as OrdsTestTermState).offset = inInput.readVLong()
    }

    override fun postings(fieldInfo: FieldInfo, state: BlockTermState, reuse: PostingsEnum?, flags: Int): PostingsEnum {
        val cloned = docsIn.clone()
        cloned.seek((state as OrdsTestTermState).offset)
        val count = cloned.readVInt()
        val entries = List(count) { cloned.readVInt() to cloned.readVInt() }
        cloned.close()
        return object : PostingsEnum() {
            private var p = -1
            override fun docID(): Int = when {
                p < 0 -> -1
                p >= entries.size -> NO_MORE_DOCS
                else -> entries[p].first
            }

            override fun nextDoc(): Int {
                p++
                return docID()
            }

            override fun advance(target: Int): Int = slowAdvance(target)
            override fun cost(): Long = entries.size.toLong()
            override fun freq(): Int = entries[p].second
            override fun nextPosition(): Int = -1
            override fun startOffset(): Int = -1
            override fun endOffset(): Int = -1
        }
    }

    override fun impacts(fieldInfo: FieldInfo, state: BlockTermState, flags: Int): ImpactsEnum {
        val pe = postings(fieldInfo, state, null, flags)
        return object : ImpactsEnum() {
            override fun docID(): Int = pe.docID()
            override fun nextDoc(): Int = pe.nextDoc()
            override fun advance(target: Int): Int = pe.advance(target)
            override fun cost(): Long = pe.cost()
            override fun freq(): Int = pe.freq()
            override fun nextPosition(): Int = pe.nextPosition()
            override fun startOffset(): Int = pe.startOffset()
            override fun endOffset(): Int = pe.endOffset()
            override fun advanceShallow(target: Int): Int = NO_MORE_DOCS
            override fun blockImpacts(): List<Impact> = listOf(Impact(1, 1L))
        }
    }

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(docsIn)
    }

    override fun close() {
        docsIn.close()
    }
}

class BlockTreeOrdsTest {

    private fun buildFields(
        entriesByField: Map<String, List<Pair<String, List<Pair<Int, Int>>>>>,
        infos: FieldInfos,
    ): Fields = object : Fields() {
        override fun iterator(): Iterator<String> = entriesByField.keys.iterator()

        override fun size(): Int = entriesByField.size

        override fun terms(field: String): Terms? {
            val entries = entriesByField[field] ?: return null
            val fi = infos.fieldInfo(field) ?: return null
            val hasFreqs = fi.indexOptions != IndexOptions.DOCS
            val docCount = entries.flatMap { e -> e.second.map { it.first } }.distinct().size
            val sumTtf = entries.sumOf { e -> e.second.sumOf { it.second.toLong() } }
            return object : Terms() {
                override fun size(): Long = entries.size.toLong()
                override fun docCount(): Int = docCount
                override fun sumTotalTermFreq(): Long = sumTtf
                override fun hasFreqs(): Boolean = hasFreqs
                override fun iterator(): TermsEnum = object : TermsEnum() {
                    private var idx = -1
                    override fun next(): String? {
                        idx++
                        return if (idx < entries.size) entries[idx].first else null
                    }

                    override fun seekCeil(term: String): SeekStatus {
                        val pos = entries.binarySearch { it.first.compareTo(term) }
                        return if (pos >= 0) {
                            idx = pos
                            SeekStatus.FOUND
                        } else {
                            idx = -(pos + 1)
                            if (idx >= entries.size) SeekStatus.END else SeekStatus.NOT_FOUND
                        }
                    }

                    override fun term(): String = entries[idx].first
                    override fun docFreq(): Int = entries[idx].second.size
                    override fun totalTermFreq(): Long = entries[idx].second.sumOf { it.second.toLong() }
                    override fun postings(flags: Int): PostingsEnum = object : PostingsEnum() {
                        private val docs = entries[idx].second
                        private var p = -1
                        override fun docID(): Int = when {
                            p < 0 -> -1
                            p >= docs.size -> NO_MORE_DOCS
                            else -> docs[p].first
                        }

                        override fun nextDoc(): Int {
                            p++
                            return docID()
                        }

                        override fun advance(target: Int): Int = slowAdvance(target)
                        override fun cost(): Long = docs.size.toLong()
                        override fun freq(): Int = docs[p].second
                        override fun nextPosition(): Int = -1
                        override fun startOffset(): Int = -1
                        override fun endOffset(): Int = -1
                    }
                }
            }
        }
    }

    @Test
    fun blockTreeOrdsFormatValidationAndRoundTripWithOrdSeekAndIntersect() {
        val dir = ByteBuffersDirectory()
        val segId = ByteArray(16) { (it + 9).toByte() }
        val fiDocsOnly = FieldInfo("id", 0, indexOptions = IndexOptions.DOCS, omitNorms = true)
        val fiFreq = FieldInfo("body", 1, indexOptions = IndexOptions.DOCS_AND_FREQS, omitNorms = false)
        val fieldInfos = FieldInfos(listOf(fiDocsOnly, fiFreq))
        val si = SegmentInfo("_o0", segId, 40, "BlockTreeOrds")
        val writeState = SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fieldInfos, segmentSuffix = "bt")

        assertFailsWith<IllegalArgumentException> { BlockTreeOrdsPostingsFormat(1, 10) }
        assertFailsWith<IllegalArgumentException> { BlockTreeOrdsPostingsFormat(10, 8) }
        assertFailsWith<IllegalArgumentException> { BlockTreeOrdsPostingsFormat(6, 9) }
        assertEquals("BlockTreeOrds(blocksize=128)", BlockTreeOrdsPostingsFormat().toString())

        val bodyTerms = buildList {
            for (i in 0 until 240) {
                val grp = when {
                    i < 60 -> "aa"
                    i < 130 -> "ab"
                    i < 190 -> "ba_${(i % 5)}"
                    else -> "zz"
                }
                val term = "${grp}_term_${i.toString().padStart(3, '0')}"
                val postings = listOf((i % 37) to (1 + i % 4), ((i + 1) % 37) to 2).distinctBy { it.first }.sortedBy { it.first }
                add(term to postings)
            }
        }.sortedBy { it.first }

        val idTerms = (0 until 50).map { i ->
            "doc_${i.toString().padStart(3, '0')}" to listOf((i % 40) to 1)
        }.sortedBy { it.first }

        val sourceFields = buildFields(
            linkedMapOf("body" to bodyTerms, "id" to idTerms),
            fieldInfos,
        )

        OrdsBlockTreeTermsWriter(writeState, OrdsTestPostingsWriter(writeState), minItemsInBlock = 4, maxItemsInBlock = 10).use { w ->
            w.write(sourceFields, null)
        }

        val readState = SegmentReadState(dir, si, fieldInfos, segmentSuffix = "bt")
        OrdsBlockTreeTermsReader(OrdsTestPostingsReader(readState), readState).use { reader ->
            reader.checkIntegrity()
            assertEquals(2, reader.size())
            assertEquals(listOf("body", "id"), reader.iterator().asSequence().toList())

            val bodyReader = reader.terms("body") as OrdsFieldReader
            assertEquals(bodyTerms.size.toLong(), bodyReader.size())
            assertEquals(bodyTerms.first().first, bodyReader.getMin()!!.decodeToString())
            assertEquals(bodyTerms.last().first, bodyReader.getMax()!!.decodeToString())

            // Sequential walk verifying term and ordinal alignment
            val te: OrdsSegmentTermsEnum = bodyReader.iterator()
            for (expectedOrd in bodyTerms.indices) {
                val t = assertNotNull(te.next())
                assertEquals(bodyTerms[expectedOrd].first, t)
                assertEquals(expectedOrd.toLong(), te.ord())
                assertEquals(bodyTerms[expectedOrd].second.size, te.docFreq())
            }
            assertNull(te.next())

            // Random and boundary seekExact(ord)
            assertFailsWith<IllegalArgumentException> { te.seekExact(-1L) }
            assertFailsWith<IllegalArgumentException> { te.seekExact(bodyTerms.size.toLong()) }
            val probeOrds = listOf(0L, 239L, 127L, 59L, 60L, 130L, 189L, 15L, 200L)
            for (o in probeOrds) {
                te.seekExact(o)
                val (expectedTerm, expectedPostings) = bodyTerms[o.toInt()]
                assertEquals(expectedTerm, te.term())
                assertEquals(o, te.ord())
                assertEquals(expectedPostings.size, te.docFreq())
                val pe = te.postings(PostingsEnum.FREQS)
                for ((expDoc, expFreq) in expectedPostings) {
                    assertEquals(expDoc, pe.nextDoc())
                    assertEquals(expFreq, pe.freq())
                }
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())
            }

            // TermState round-trip
            assertTrue(te.seekExact("ab_term_088"))
            val savedOrd = te.ord()
            val savedState = te.termState()
            assertTrue(te.seekExact("zz_term_235"))
            te.seekExact(BytesRef.fromUtf8("ab_term_088"), savedState)
            assertEquals("ab_term_088", te.term())
            assertEquals(savedOrd, te.ord())
            assertEquals(bodyTerms[savedOrd.toInt()].second.size, te.docFreq())

            // seekCeil & seekExact on missing terms
            assertFalse(te.seekExact("ab_term_088_missing"))
            assertEquals(SeekStatus.NOT_FOUND, te.seekCeil("000_before"))
            assertEquals(bodyTerms.first().first, te.term())
            assertEquals(SeekStatus.END, te.seekCeil("zzzzz"))

            // Automaton intersect with and without startTerm
            val compiled = CompiledAutomaton(RegExp("ba_.*_1[45].").toAutomaton())
            val expectedIntersect = bodyTerms.map { it.first }.filter { it.matches(Regex("ba_.*_1[45].")) }
            val ie = bodyReader.intersect(compiled)
            val actualIntersect = generateSequence { ie.next() }.toList()
            assertEquals(expectedIntersect, actualIntersect)

            val startAfter = BytesRef.fromUtf8(expectedIntersect[expectedIntersect.size / 2])
            val ieStart = bodyReader.intersect(compiled, startAfter)
            val actualAfter = generateSequence { ieStart.next() }.toList()
            assertEquals(expectedIntersect.drop(expectedIntersect.size / 2 + 1), actualAfter)

            // DOCS-only field omits separate totalTermFreq encoding
            val idReader = reader.terms("id") as OrdsFieldReader
            assertFalse(idReader.hasFreqs())
            assertEquals(idReader.getSumDocFreq(), idReader.sumTotalTermFreq())
            val idEnum = idReader.iterator()
            idEnum.seekExact(37L)
            assertEquals(idTerms[37].first, idEnum.term())
            assertEquals(37L, idEnum.ord())
        }
        dir.close()
    }
}
