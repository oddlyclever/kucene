package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import org.apache.lucene.analysis.TokenStream
import org.apache.lucene.analysis.standard.StandardAnalyzer
import org.apache.lucene.analysis.tokenattributes.CharTermAttribute
import org.apache.lucene.analysis.tokenattributes.OffsetAttribute
import org.apache.lucene.analysis.tokenattributes.PayloadAttribute
import org.apache.lucene.analysis.tokenattributes.PositionIncrementAttribute
import org.apache.lucene.codecs.Codec
import org.apache.lucene.codecs.FilterCodec
import org.apache.lucene.codecs.TermVectorsFormat
import org.apache.lucene.codecs.compressing.CompressionMode
import org.apache.lucene.codecs.lucene104.Lucene104Codec
import org.apache.lucene.codecs.lucene90.compressing.Lucene90CompressingTermVectorsFormat
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.FieldType
import org.apache.lucene.document.TextField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexOptions as LuceneIndexOptions
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.PostingsEnum
import org.apache.lucene.index.SegmentCommitInfo as LuceneSegmentCommitInfo
import org.apache.lucene.index.SegmentInfos as LuceneSegmentInfos
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LuceneTermVectorsCompatibilityTest {
    private data class TokSpec(
        val term: String,
        val posInc: Int,
        val startOffset: Int,
        val endOffset: Int,
        val payload: ByteArray?,
    )

    private class FixedTokenStream(private val tokens: List<TokSpec>) : TokenStream() {
        private val termAttr = addAttribute(CharTermAttribute::class.java)
        private val posAttr = addAttribute(PositionIncrementAttribute::class.java)
        private val offAttr = addAttribute(OffsetAttribute::class.java)
        private val payAttr = addAttribute(PayloadAttribute::class.java)
        private var idx = 0

        override fun incrementToken(): Boolean {
            if (idx >= tokens.size) return false
            clearAttributes()
            val tok = tokens[idx++]
            termAttr.setEmpty()!!.append(tok.term)
            posAttr.positionIncrement = tok.posInc
            offAttr.setOffset(tok.startOffset, tok.endOffset)
            payAttr.payload = tok.payload?.let { BytesRef(it) }
            return true
        }

        override fun reset() {
            idx = 0
        }
    }

    private fun tvType(positions: Boolean, offsets: Boolean, payloads: Boolean): FieldType =
        FieldType(TextField.TYPE_NOT_STORED).apply {
            setIndexOptions(LuceneIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS)
            setStoreTermVectors(true)
            setStoreTermVectorPositions(positions)
            setStoreTermVectorOffsets(offsets)
            setStoreTermVectorPayloads(payloads)
            freeze()
        }

    @Test
    fun luceneWrittenFastTermVectorsReadIdenticallyByKucene() {
        val random = Random(64)
        val totalDocs = 260
        val luceneDir = ByteBuffersDirectory()
        val fullType = tvType(positions = true, offsets = true, payloads = true)
        val posOnlyType = tvType(positions = true, offsets = false, payloads = false)
        val offOnlyType = tvType(positions = false, offsets = true, payloads = false)
        val termsOnlyType = tvType(positions = false, offsets = false, payloads = false)

        IndexWriter(luceneDir, IndexWriterConfig(StandardAnalyzer()).setUseCompoundFile(false)).use { writer ->
            for (d in 0 until totalDocs) {
                val doc = Document()
                if (d % 15 != 0) {
                    val toks = listOf(
                        TokSpec("kucene", 1, 0, 6, byteArrayOf(1, d.toByte())),
                        TokSpec("lucene", 2, 10, 16, null),
                        TokSpec("kucene", 1, 20, 29, byteArrayOf(2, 3, (d and 0xFF).toByte())),
                        TokSpec("search_$d", 3, 35, 45, byteArrayOf(9)),
                    )
                    doc.add(Field("full", FixedTokenStream(toks), fullType))
                    doc.add(Field("pos", FixedTokenStream(toks), posOnlyType))
                    doc.add(Field("off", FixedTokenStream(toks), offOnlyType))
                    doc.add(Field("terms", "alpha beta gamma item_${d % 7}", termsOnlyType))
                    if (d % 3 == 0) {
                        for (extra in 0 until 7) {
                            doc.add(Field("extra_$extra", "v_${random.nextInt(50)} shared", fullType))
                        }
                    }
                }
                writer.addDocument(doc)
            }
            writer.forceMerge(1)
            writer.commit()
        }

        val kuceneDir = luceneDir.toKucene()
        val segment = SegmentInfos.readLatestCommit(kuceneDir, lucene10SegmentInfoReader).segments.single().info
        val fieldInfos = Lucene94FieldInfosFormat.read(kuceneDir, segment)

        DirectoryReader.open(luceneDir).use { reader ->
            val lTv = reader.termVectors()
            Lucene90TermVectorsFormat.open(kuceneDir, segment, fieldInfos).use { kTv ->
                for (d in 0 until totalDocs) {
                    val expectedFields = lTv.get(d)
                    val actualList = kTv.get(d)
                    if (expectedFields == null || expectedFields.size() == 0) {
                        assertNull(actualList, "expected null vectors for doc $d")
                        continue
                    }
                    assertEquals(expectedFields.size(), actualList!!.size, "field count doc $d")
                    val byName = actualList.associateBy { fieldInfos.byNumber(it.fieldNumber)!!.name }
                    for (fieldName in expectedFields) {
                        val lTerms = expectedFields.terms(fieldName)!!
                        val kField = byName.getValue(fieldName)
                        assertEquals(lTerms.hasPositions(), kField.hasPositions, "$fieldName hasPositions")
                        assertEquals(lTerms.hasOffsets(), kField.hasOffsets, "$fieldName hasOffsets")
                        assertEquals(lTerms.hasPayloads(), kField.hasPayloads, "$fieldName hasPayloads")

                        val te = lTerms.iterator()
                        var termIdx = 0
                        var pe: PostingsEnum? = null
                        while (true) {
                            val termRef = te.next() ?: break
                            val kEntry = kField.terms[termIdx++]
                            assertContentEquals(BytesRef.deepCopyOf(termRef).bytes, kEntry.term)
                            val freq = te.totalTermFreq().toInt()
                            assertEquals(freq, kEntry.freq)
                            if (lTerms.hasPositions() || lTerms.hasOffsets() || lTerms.hasPayloads()) {
                                val flags = (if (lTerms.hasPositions()) PostingsEnum.POSITIONS.toInt() else 0) or
                                    (if (lTerms.hasOffsets()) PostingsEnum.OFFSETS.toInt() else 0) or
                                    (if (lTerms.hasPayloads()) PostingsEnum.PAYLOADS.toInt() else 0)
                                pe = te.postings(pe, flags)
                                assertEquals(0, pe.nextDoc())
                                assertEquals(freq, pe.freq())
                                for (k in 0 until freq) {
                                    val pos = pe.nextPosition()
                                    if (lTerms.hasPositions()) assertEquals(pos, kEntry.positions!![k])
                                    if (lTerms.hasOffsets()) {
                                        assertEquals(pe.startOffset(), kEntry.startOffsets!![k])
                                        assertEquals(pe.endOffset(), kEntry.endOffsets!![k])
                                    }
                                    if (lTerms.hasPayloads()) {
                                        val pay = pe.payload?.let { BytesRef.deepCopyOf(it).bytes }
                                        if (pay == null) assertNull(kEntry.payloads!![k])
                                        else assertContentEquals(pay, kEntry.payloads!![k])
                                    }
                                }
                            }
                        }
                        assertEquals(termIdx, kField.terms.size)
                    }
                }
            }
        }
    }

    @Test
    fun kuceneWrittenFastTermVectorsPassLuceneCheckIndexAndReader() {
        val docs = buildSampleDocuments(200)
        val fields = listOf(
            FieldInfo("full", 0, storeTermVectors = true, indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets),
            FieldInfo("termsOnly", 1, storeTermVectors = true, indexOptions = IndexOptions.DocsAndFreqs),
            FieldInfo("offOnly", 2, storeTermVectors = true, indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets),
        )
        val fieldInfos = FieldInfos(fields)

        val dir = ByteArrayDirectory()
        val id = IndexFileNames.randomId()
        var segment = SegmentInfo(
            name = "_0",
            id = id,
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = docs.size,
            isCompoundFile = false,
            diagnostics = mapOf("source" to "flush"),
            attributes = mapOf(Lucene90StoredFieldsFormat.MODE_KEY to Lucene90StoredFieldsFormat.BEST_SPEED),
            codecName = "Lucene104",
        )
        Lucene94FieldInfosFormat.write(dir, segment, fieldInfos, Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER)
        Lucene90StoredFieldsFormat.write(dir, segment, List(docs.size) { emptyList() })
        Lucene90NormsFormat.write(dir, segment, emptyMap())
        Lucene90TermVectorsFormat.write(dir, segment, docs, mode = Lucene90TermVectorsFormat.BEST_SPEED, chunkSize = 512, maxDocsPerChunk = 16)
        val siName = IndexFileNames.segmentFileName(segment.name, "", Lucene99SegmentInfoFormat.SI_EXTENSION)
        segment = segment.copy(files = dir.listAll().toSet() + siName)
        Lucene99SegmentInfoFormat.write(dir, segment)
        SegmentInfos(indexCreatedVersionMajor = 10).apply {
            counter = 1
            version = 1
            segments += SegmentCommitInfo(segment, id = IndexFileNames.randomId())
        }.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)

        val target = ByteBuffersDirectory()
        dir.copyInto(target)
        val checkOut = ByteArrayOutputStream()
        val status = CheckIndex(target).use { it.setInfoStream(PrintStream(checkOut)); it.checkIndex() }
        assertTrue(status.clean, "CheckIndex failed:\n$checkOut")

        DirectoryReader.open(target).use { reader ->
            val tv = reader.termVectors()
            for (d in docs.indices) {
                verifyLuceneTermVectorsMatch(tv.get(d), docs[d], fieldInfos, d)
            }
        }
    }

    @Test
    fun bestCompressionTermVectorsRoundTripBidirectionallyWithLucene() {
        val highFmt = Lucene90CompressingTermVectorsFormat(
            Lucene90TermVectorsFormat.DATA_CODEC_HIGH,
            "",
            CompressionMode.HIGH_COMPRESSION,
            1024,
            32,
            10,
        )
        val docs = buildSampleDocuments(90)
        val fields = listOf(
            FieldInfo("full", 0, storeTermVectors = true, indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets),
            FieldInfo("termsOnly", 1, storeTermVectors = true, indexOptions = IndexOptions.DocsAndFreqs),
            FieldInfo("offOnly", 2, storeTermVectors = true, indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets),
        )
        val fieldInfos = FieldInfos(fields)

        // 1. Kucene BEST_COMPRESSION -> Lucene HIGH_COMPRESSION reader + integrity check
        val kDir = ByteArrayDirectory()
        val id = IndexFileNames.randomId()
        val kSegment = SegmentInfo(
            name = "_0",
            id = id,
            version = LuceneVersion.LUCENE_10_6_0,
            minVersion = LuceneVersion.LUCENE_10_6_0,
            maxDoc = docs.size,
            isCompoundFile = false,
            attributes = emptyMap(),
            codecName = "Lucene104",
        )
        Lucene94FieldInfosFormat.write(kDir, kSegment, fieldInfos, Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER)
        Lucene90TermVectorsFormat.write(
            dir = kDir,
            segment = kSegment,
            documents = docs,
            mode = Lucene90TermVectorsFormat.BEST_COMPRESSION,
            chunkSize = 1024,
            maxDocsPerChunk = 32,
        )
        val target = ByteBuffersDirectory()
        kDir.copyInto(target)
        val luceneSi = org.apache.lucene.index.SegmentInfo(
            target,
            org.apache.lucene.util.Version.LUCENE_10_6_0,
            org.apache.lucene.util.Version.LUCENE_10_6_0,
            "_0",
            docs.size,
            false,
            false,
            Lucene104Codec(),
            emptyMap(),
            id,
            emptyMap(),
            null,
        )
        val luceneFnm = Lucene104Codec().fieldInfosFormat().read(target, luceneSi, "", IOContext.READONCE)
        highFmt.vectorsReader(target, luceneSi, luceneFnm, IOContext.READONCE).use { lr ->
            lr.checkIntegrity()
            val tv = lr.get(0) // warmup & check
            verifyLuceneTermVectorsMatch(tv, docs[0], fieldInfos, 0)
            for (d in docs.indices) {
                verifyLuceneTermVectorsMatch(lr.get(d), docs[d], fieldInfos, d)
            }
        }

        // 2. Lucene HIGH_COMPRESSION writer -> Kucene BEST_COMPRESSION reader
        val lOutDir = ByteBuffersDirectory()
        val id2 = IndexFileNames.randomId()
        val lSi2 = org.apache.lucene.index.SegmentInfo(
            lOutDir,
            org.apache.lucene.util.Version.LUCENE_10_6_0,
            org.apache.lucene.util.Version.LUCENE_10_6_0,
            "_0",
            docs.size,
            false,
            false,
            Lucene104Codec(),
            emptyMap(),
            id2,
            emptyMap(),
            null,
        )
        highFmt.vectorsWriter(lOutDir, lSi2, IOContext.DEFAULT).use { lw ->
            for (docFields in docs) {
                lw.startDocument(docFields.size)
                for (f in docFields) {
                    val lfi = luceneFnm.fieldInfo(f.fieldNumber)!!
                    lw.startField(lfi, f.terms.size, f.hasPositions, f.hasOffsets, f.hasPayloads)
                    for (t in f.terms) {
                        lw.startTerm(BytesRef(t.term), t.freq)
                        if (f.hasPositions || f.hasOffsets || f.hasPayloads) {
                            for (k in 0 until t.freq) {
                                val pos = if (f.hasPositions) t.positions!![k] else -1
                                val start = if (f.hasOffsets) t.startOffsets!![k] else -1
                                val end = if (f.hasOffsets) t.endOffsets!![k] else -1
                                val pay = if (f.hasPayloads) t.payloads!![k]?.let { BytesRef(it) } else null
                                lw.addPosition(pos, start, end, pay)
                            }
                        }
                    }
                    lw.finishField()
                }
                lw.finishDocument()
            }
            lw.finish(docs.size)
        }
        val kReadBackDir = lOutDir.toKucene()
        val kSeg2 = kSegment.copy(id = id2)
        Lucene90TermVectorsFormat.open(kReadBackDir, kSeg2, fieldInfos).use { kr ->
            for (d in docs.indices) {
                val expected = docs[d]
                val actual = kr.get(d)
                if (expected.isEmpty()) assertNull(actual, "doc=$d")
                else assertEquals(expected, actual, "doc=$d")
            }
        }
    }

    private fun buildSampleDocuments(count: Int): List<List<FieldTermVector>> {
        val random = Random(88)
        return List(count) { d ->
            if (d % 11 == 0) {
                emptyList()
            } else {
                val fullTerms = listOf("apple", "banana_$d", "carrot", "delta_${d % 5}").sorted().mapIndexed { tIdx, s ->
                    val freq = 1 + (d + tIdx) % 3
                    val pos = IntArray(freq) { k -> tIdx * 5 + k * 2 }
                    val starts = IntArray(freq) { k -> tIdx * 20 + k * 9 + (d % 3) }
                    val ends = IntArray(freq) { k -> starts[k] + s.length + 1 }
                    val payloads = List(freq) { k -> if ((d + k) % 2 == 0) byteArrayOf((d and 0x7F).toByte(), (k + 1).toByte()) else null }
                    TermVectorEntry(s.encodeToByteArray(), freq, pos, starts, ends, payloads)
                }
                val simpleTerms = listOf("one", "two_${random.nextInt(10, 99)}")
                    .sorted()
                    .map { TermVectorEntry(it.encodeToByteArray(), 1 + random.nextInt(3)) }
                val offTerms = listOf(
                    TermVectorEntry(
                        "span".encodeToByteArray(),
                        freq = 2,
                        startOffsets = intArrayOf(2, 18),
                        endOffsets = intArrayOf(6, 25),
                    ),
                )
                listOf(
                    FieldTermVector(0, fullTerms, hasPositions = true, hasOffsets = true, hasPayloads = true),
                    FieldTermVector(1, simpleTerms, hasPositions = false, hasOffsets = false, hasPayloads = false),
                    FieldTermVector(2, offTerms, hasPositions = false, hasOffsets = true, hasPayloads = false),
                )
            }
        }
    }

    private fun verifyLuceneTermVectorsMatch(
        actualFields: org.apache.lucene.index.Fields?,
        expectedDoc: List<FieldTermVector>,
        fieldInfos: FieldInfos,
        doc: Int,
    ) {
        if (expectedDoc.isEmpty()) {
            assertTrue(actualFields == null || actualFields.size() == 0, "doc=$doc")
            return
        }
        assertEquals(expectedDoc.size, actualFields!!.size(), "doc=$doc field count")
        var pe: PostingsEnum? = null
        for (expectedField in expectedDoc) {
            val name = fieldInfos.byNumber(expectedField.fieldNumber)!!.name
            val lTerms = actualFields.terms(name)!!
            assertEquals(expectedField.hasPositions, lTerms.hasPositions(), "doc=$doc $name hasPositions")
            assertEquals(expectedField.hasOffsets, lTerms.hasOffsets(), "doc=$doc $name hasOffsets")
            assertEquals(expectedField.hasPayloads, lTerms.hasPayloads(), "doc=$doc $name hasPayloads")

            val te = lTerms.iterator()
            var tIdx = 0
            while (true) {
                val tRef = te.next() ?: break
                val exp = expectedField.terms[tIdx++]
                assertContentEquals(exp.term, BytesRef.deepCopyOf(tRef).bytes)
                assertEquals(exp.freq.toLong(), te.totalTermFreq())
                if (expectedField.hasPositions || expectedField.hasOffsets || expectedField.hasPayloads) {
                    val flags = (if (expectedField.hasPositions) PostingsEnum.POSITIONS.toInt() else 0) or
                        (if (expectedField.hasOffsets) PostingsEnum.OFFSETS.toInt() else 0) or
                        (if (expectedField.hasPayloads) PostingsEnum.PAYLOADS.toInt() else 0)
                    pe = te.postings(pe, flags)
                    assertEquals(0, pe.nextDoc())
                    for (k in 0 until exp.freq) {
                        val pos = pe.nextPosition()
                        if (expectedField.hasPositions) assertEquals(exp.positions!![k], pos)
                        if (expectedField.hasOffsets) {
                            assertEquals(exp.startOffsets!![k], pe.startOffset())
                            assertEquals(exp.endOffsets!![k], pe.endOffset())
                        }
                        if (expectedField.hasPayloads) {
                            val pay = pe.payload?.let { BytesRef.deepCopyOf(it).bytes }
                            val expectedPay = exp.payloads!![k]
                            if (expectedPay == null) assertNull(pay)
                            else assertContentEquals(expectedPay, pay)
                        }
                    }
                }
            }
            assertEquals(expectedField.terms.size, tIdx)
        }
    }
}
