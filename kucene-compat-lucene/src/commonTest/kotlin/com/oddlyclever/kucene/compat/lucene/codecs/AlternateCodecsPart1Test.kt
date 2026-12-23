package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.codecs.bitvectors.FlatBitVectorsScorer
import com.oddlyclever.kucene.compat.lucene.codecs.bitvectors.HnswBitVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.BlockTermsReader
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.BlockTermsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.FixedGapTermsIndexReader
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.FixedGapTermsIndexWriter
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.VariableGapTermsIndexReader
import com.oddlyclever.kucene.compat.lucene.codecs.blockterms.VariableGapTermsIndexWriter
import com.oddlyclever.kucene.compat.lucene.codecs.bloom.BloomFilteringPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.memory.DirectPostingsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.memory.FSTTermsReader
import com.oddlyclever.kucene.compat.lucene.codecs.memory.FSTTermsWriter
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FloatVectorValues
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
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class TestTermState(
    var offset: Long = 0L,
) : BlockTermState() {
    override fun clone(): TestTermState = TestTermState(offset).also { it.copyFrom(this) }
}

private class TestPostingsWriter(
    state: SegmentWriteState,
) : PushPostingsWriterBase() {
    private val docsOut: IndexOutput = state.directory.createOutput(
        IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, "tdoc"),
        state.context,
    )
    private val docs = ArrayList<Pair<Int, Int>>()

    init {
        CodecUtil.writeIndexHeader(docsOut, "TestPostingsDoc", 1, state.segmentInfo.id, state.segmentSuffix)
    }

    override fun init(termsOut: IndexOutput, state: SegmentWriteState) {
        CodecUtil.writeIndexHeader(termsOut, "TestPostingsTerms", 1, state.segmentInfo.id, state.segmentSuffix)
    }

    override fun newTermState(): BlockTermState = TestTermState()

    override fun startTerm(norms: NumericDocValues?) {
        docs.clear()
    }

    override fun startDoc(docID: Int, freq: Int) {
        docs.add(docID to freq)
    }

    override fun addPosition(position: Int, payload: ByteArray?, startOffset: Int, endOffset: Int) {}

    override fun finishDoc() {}

    override fun finishTerm(state: BlockTermState) {
        val typed = state as TestTermState
        typed.offset = docsOut.filePointer
        docsOut.writeVInt(docs.size)
        for ((d, f) in docs) {
            docsOut.writeVInt(d)
            docsOut.writeVInt(f)
        }
    }

    override fun encodeTerm(out: DataOutput, fieldInfo: FieldInfo, state: BlockTermState, absolute: Boolean) {
        out.writeVLong((state as TestTermState).offset)
    }

    override fun close() {
        CodecUtil.writeFooter(docsOut)
        docsOut.close()
    }
}

private class TestPostingsReader(
    state: SegmentReadState,
) : PostingsReaderBase() {
    private val docsIn: IndexInput = state.directory.openInput(
        IndexFileNames.segmentFileName(state.segmentInfo.name, state.segmentSuffix, "tdoc"),
        state.context,
    )

    init {
        CodecUtil.checkIndexHeader(docsIn, "TestPostingsDoc", 1, 1, state.segmentInfo.id, state.segmentSuffix)
    }

    override fun init(termsIn: IndexInput, state: SegmentReadState) {
        CodecUtil.checkIndexHeader(termsIn, "TestPostingsTerms", 1, 1, state.segmentInfo.id, state.segmentSuffix)
    }

    override fun newTermState(): BlockTermState = TestTermState()

    override fun decodeTerm(inInput: DataInput, fieldInfo: FieldInfo, state: BlockTermState, absolute: Boolean) {
        (state as TestTermState).offset = inInput.readVLong()
    }

    override fun postings(fieldInfo: FieldInfo, state: BlockTermState, reuse: PostingsEnum?, flags: Int): PostingsEnum {
        val cloned = docsIn.clone()
        cloned.seek((state as TestTermState).offset)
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
            override fun blockImpacts() = listOf(com.oddlyclever.kucene.store.index.Impact(1, 1L))
        }
    }

    override fun checkIntegrity() {
        CodecUtil.checksumEntireFile(docsIn)
    }

    override fun close() {
        docsIn.close()
    }
}

private class TestPostingsFormat : PostingsFormat("TestBlock") {
    override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
        val pw = TestPostingsWriter(state)
        return BlockTermsWriter(FixedGapTermsIndexWriter(state, termIndexInterval = 2), state, pw)
    }

    override fun fieldsProducer(state: SegmentReadState): FieldsProducer {
        val ir = FixedGapTermsIndexReader(state)
        return BlockTermsReader(ir, TestPostingsReader(state), state)
    }
}

class AlternateCodecsPart1Test {
    private fun sampleFields(): Pair<FieldInfos, Fields> {
        val fi = FieldInfos(listOf(FieldInfo("body", 0, IndexOptions.DOCS_AND_FREQS)))
        val termPostings = listOf(
            "alpha" to listOf(0 to 2, 2 to 1),
            "beta" to listOf(1 to 3),
            "delta" to listOf(2 to 2),
            "epsilon" to listOf(0 to 1, 2 to 2),
            "gamma" to listOf(0 to 1, 1 to 1, 2 to 4),
            "zeta" to listOf(1 to 2),
        ).sortedBy { it.first }
        val fields = object : Fields() {
            override fun iterator(): Iterator<String> = listOf("body").iterator()
            override fun size(): Int = 1
            override fun terms(field: String): Terms? {
                if (field != "body") return null
                return object : Terms() {
                    override fun size(): Long = termPostings.size.toLong()
                    override fun docCount(): Int = 3
                    override fun sumTotalTermFreq(): Long = termPostings.sumOf { t -> t.second.sumOf { it.second.toLong() } }
                    override fun iterator(): TermsEnum = object : TermsEnum() {
                        private var idx = -1
                        override fun next(): String? = (++idx).let { if (it < termPostings.size) termPostings[it].first else null }
                        override fun seekCeil(term: String): SeekStatus {
                            val i = termPostings.indexOfFirst { it.first >= term }
                            return when {
                                i < 0 -> {
                                    idx = termPostings.size
                                    SeekStatus.END
                                }
                                termPostings[i].first == term -> {
                                    idx = i
                                    SeekStatus.FOUND
                                }
                                else -> {
                                    idx = i
                                    SeekStatus.NOT_FOUND
                                }
                            }
                        }

                        override fun term(): String = termPostings[idx].first
                        override fun docFreq(): Int = termPostings[idx].second.size
                        override fun totalTermFreq(): Long = termPostings[idx].second.sumOf { it.second.toLong() }
                        override fun postings(flags: Int): PostingsEnum {
                            val docs = termPostings[idx].second
                            return object : PostingsEnum() {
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
        }
        return fi to fields
    }

    @Test
    fun flatBitVectorsScorerAndHnswBitVectorsFormatRoundTrip() {
        val scorer = FlatBitVectorsScorer()
        assertEquals("FlatBitVectorsScorer()", scorer.toString())

        assertFailsWith<IllegalArgumentException> { HnswBitVectorsFormat(maxConn = 0) }
        assertFailsWith<IllegalArgumentException> { HnswBitVectorsFormat(beamWidth = 0) }
        assertFailsWith<IllegalArgumentException> { HnswBitVectorsFormat(16, 100, 1, "unused") }

        val dir = ByteBuffersDirectory()
        val si = SegmentInfo("_b0", ByteArray(16) { 3 }, 3, "Lucene104")
        val vecFi = FieldInfo("bits", 0, vectorDimension = 2, vectorEncoding = VectorEncoding.BYTE)
        val floatFi = FieldInfo("floats", 1, vectorDimension = 2, vectorEncoding = VectorEncoding.FLOAT32)
        val fi = FieldInfos(listOf(vecFi))
        val format = HnswBitVectorsFormat()
        assertEquals(HnswBitVectorsFormat.NAME, format.getName())

        @Suppress("UNCHECKED_CAST")
        format.fieldsWriter(SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)).use { writer ->
            assertFailsWith<IllegalArgumentException> { writer.addField(floatFi) }
            val fw = writer.addField(vecFi) as KnnFieldVectorsWriter<ByteArray>
            fw.addValue(0, byteArrayOf(0b0000_0000, 0b0000_0000))
            fw.addValue(1, byteArrayOf(-1, -1))
            fw.addValue(2, byteArrayOf(0b0000_1111, 0b0000_0000))
            writer.flush(3, null)
            writer.finish()
        }

        val names = dir.listAll()
        assertTrue(names.any { it.endsWith(".vec") })
        assertTrue(names.any { it.endsWith(".vemf") })
        assertTrue(names.any { it.endsWith(".vex") })
        assertTrue(names.any { it.endsWith(".vem") })

        format.fieldsReader(SegmentReadState(dir, si, fi)).use { reader ->
            reader.checkIntegrity()
            val bv = assertNotNull(reader.getByteVectorValues("bits"))
            assertEquals(2, bv.dimension())
            assertEquals(3, bv.size())
            assertContentEquals(byteArrayOf(-1, -1), bv.vectorValue(1))

            val qScorer = scorer.getRandomVectorScorer(VectorSimilarityKind.EUCLIDEAN, bv, byteArrayOf(0, 0))
            assertEquals(1.0f, qScorer.score(0), 1e-6f)
            assertEquals(0.0f, qScorer.score(1), 1e-6f)
            assertEquals(0.75f, qScorer.score(2), 1e-6f)

            val supplier = scorer.getRandomVectorScorerSupplier(VectorSimilarityKind.EUCLIDEAN, bv)
            assertEquals(1.0f, supplier.scorer(2).score(2), 1e-6f)
            assertEquals(0.75f, supplier.copy().scorer(0).score(2), 1e-6f)

            assertFailsWith<UnsupportedOperationException> {
                scorer.getRandomVectorScorer(VectorSimilarityKind.EUCLIDEAN, bv, floatArrayOf(1f, 2f))
            }
            val dummyFloats = object : FloatVectorValues() {
                override fun dimension(): Int = 2
                override fun size(): Int = 0
                override fun vectorValue(ord: Int): FloatArray = floatArrayOf()
                override fun ordToDoc(ord: Int): Int = ord
            }
            assertFailsWith<IllegalArgumentException> {
                scorer.getRandomVectorScorerSupplier(VectorSimilarityKind.EUCLIDEAN, dummyFloats)
            }
        }
    }

    @Test
    fun bloomDirectAndFstFormatsRoundTrip() {
        val (fi, fields) = sampleFields()
        val testDelegate = TestPostingsFormat()

        for (fmt in listOf(BloomFilteringPostingsFormat(testDelegate), DirectPostingsFormat(testDelegate))) {
            val dir = ByteBuffersDirectory()
            val si = SegmentInfo("_p0", ByteArray(16) { 5 }, 3, "TestCodec")
            fmt.fieldsConsumer(SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)).use { consumer ->
                consumer.write(fields, null)
            }
            fmt.fieldsProducer(SegmentReadState(dir, si, fi)).use { producer ->
                producer.checkIntegrity()
                val terms = assertNotNull(producer.terms("body"))
                assertEquals(6L, terms.size())
                val te = terms.iterator()
                assertTrue(te.seekExact("gamma"))
                assertEquals(3, te.docFreq())
                val pe = te.postings(PostingsEnum.FREQS)
                assertEquals(0, pe.nextDoc())
                assertEquals(1, pe.freq())
                assertFalse(te.seekExact("missing_term"))
            }
        }

        // FSTTermsWriter / FSTTermsReader with TestPostingsWriter / TestPostingsReader
        val dir = ByteBuffersDirectory()
        val si = SegmentInfo("_fst", ByteArray(16) { 6 }, 3, "TestCodec")
        val ws = SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)
        FSTTermsWriter(ws, TestPostingsWriter(ws)).use { writer ->
            writer.write(fields, null)
        }
        assertTrue(dir.listAll().any { it.endsWith(".tfp") })
        val rs = SegmentReadState(dir, si, fi)
        FSTTermsReader(rs, TestPostingsReader(rs)).use { reader ->
            reader.checkIntegrity()
            val terms = assertNotNull(reader.terms("body"))
            assertEquals(6L, terms.size())
            val te = terms.iterator()
            assertTrue(te.seekExact("gamma"))
            assertEquals(3, te.docFreq())
            assertEquals(6L, te.totalTermFreq())
            val pe = te.postings(PostingsEnum.FREQS)
            assertEquals(0, pe.nextDoc())
            assertEquals(1, pe.freq())
            assertEquals(1, pe.nextDoc())
            assertEquals(2, pe.nextDoc())
            assertEquals(4, pe.freq())
            assertEquals(DocIdSetIterator.NO_MORE_DOCS, pe.nextDoc())
            assertFalse(te.seekExact("missing_term"))
        }
    }

    @Test
    fun blockTermsWithFixedAndVariableGapIndexesRoundTrip() {
        val (fi, fields) = sampleFields()
        val info = fi.fieldInfo("body")!!

        // FixedGapTermsIndexWriter / Reader
        run {
            val dir = ByteBuffersDirectory()
            val si = SegmentInfo("_f0", ByteArray(16) { 7 }, 3, "TestCodec")
            val ws = SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)
            BlockTermsWriter(FixedGapTermsIndexWriter(ws, termIndexInterval = 2), ws, TestPostingsWriter(ws)).use { writer ->
                writer.write(fields, null)
            }
            assertTrue(dir.listAll().any { it.endsWith(".tii") })
            assertTrue(dir.listAll().any { it.endsWith(".tib") })
            val rs = SegmentReadState(dir, si, fi)
            val idxReader = FixedGapTermsIndexReader(rs)
            assertTrue(idxReader.supportsOrd())
            val fe = assertNotNull(idxReader.getFieldEnum(info))
            assertTrue(fe.seek(BytesRef.fromUtf8("delta")) >= 0L)
            BlockTermsReader(idxReader, TestPostingsReader(rs), rs).use { reader ->
                reader.checkIntegrity()
                val terms = assertNotNull(reader.terms("body"))
                val te = terms.iterator()
                assertTrue(te.seekExact("beta"))
                assertEquals(1, te.docFreq())
                val pe = te.postings(PostingsEnum.FREQS)
                assertEquals(1, pe.nextDoc())
                assertEquals(3, pe.freq())
                assertEquals(SeekStatus.NOT_FOUND, te.seekCeil("charlie"))
                assertEquals("delta", te.term())
            }
        }

        // VariableGapTermsIndexWriter / Reader
        run {
            val dir = ByteBuffersDirectory()
            val si = SegmentInfo("_v0", ByteArray(16) { 9 }, 3, "TestCodec")
            val ws = SegmentWriteState(InfoStream.NO_OUTPUT, dir, si, fi)
            val policy = VariableGapTermsIndexWriter.EveryNOrDocFreqTermSelector(docFreqThresh = 3, interval = 2)
            BlockTermsWriter(VariableGapTermsIndexWriter(ws, policy), ws, TestPostingsWriter(ws)).use { writer ->
                writer.write(fields, null)
            }
            assertTrue(dir.listAll().any { it.endsWith(".tmv") })
            assertTrue(dir.listAll().any { it.endsWith(".tiv") })
            assertTrue(dir.listAll().any { it.endsWith(".tib") })
            val rs = SegmentReadState(dir, si, fi)
            val idxReader = VariableGapTermsIndexReader(rs)
            assertFalse(idxReader.supportsOrd())
            BlockTermsReader(idxReader, TestPostingsReader(rs), rs).use { reader ->
                reader.checkIntegrity()
                val terms = assertNotNull(reader.terms("body"))
                val te = terms.iterator()
                assertTrue(te.seekExact("gamma"))
                assertEquals(3, te.docFreq())
                val pe = te.postings(PostingsEnum.FREQS)
                assertEquals(0, pe.nextDoc())
                assertEquals(1, pe.freq())
            }
        }
    }
}
