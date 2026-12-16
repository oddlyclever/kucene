package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.BkdConfig
import com.oddlyclever.kucene.compat.lucene.BkdWriter
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.DocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldPoints
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.PackedInts
import com.oddlyclever.kucene.compat.lucene.PointIntersectVisitor
import com.oddlyclever.kucene.compat.lucene.PointRelation
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.fst.ByteSequenceOutputs
import com.oddlyclever.kucene.compat.lucene.fst.BytesRef as FstBytesRef
import com.oddlyclever.kucene.compat.lucene.fst.Fst
import com.oddlyclever.kucene.compat.lucene.fst.FstCompiler
import com.oddlyclever.kucene.compat.lucene.fst.InputType
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

internal class BigEndianIndexOutput(private val out: IndexOutput) : IndexOutput(out.resourceDescription, out.name) {
    override val filePointer: Long get() = out.filePointer
    override val checksum: Long get() = out.checksum

    override fun writeByte(b: Byte) = out.writeByte(b)

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) = out.writeBytes(src, offset, length)

    override fun writeShort(i: Short) {
        val v = i.toInt()
        out.writeByte(((v ushr 8) and 0xFF).toByte())
        out.writeByte((v and 0xFF).toByte())
    }

    override fun writeInt(i: Int) = out.writeBEInt(i)

    override fun writeLong(l: Long) = out.writeBELong(l)

    fun writeFooter() = CodecUtil.writeFooter(out)

    fun writeIndexHeader(codec: String, version: Int, id: ByteArray, suffix: String) =
        CodecUtil.writeIndexHeader(out, codec, version, id, suffix)

    fun writeLittleEndianLong(l: Long) {
        out.writeByte((l and 0xFFL).toByte())
        out.writeByte(((l ushr 8) and 0xFFL).toByte())
        out.writeByte(((l ushr 16) and 0xFFL).toByte())
        out.writeByte(((l ushr 24) and 0xFFL).toByte())
        out.writeByte(((l ushr 32) and 0xFFL).toByte())
        out.writeByte(((l ushr 40) and 0xFFL).toByte())
        out.writeByte(((l ushr 48) and 0xFFL).toByte())
        out.writeByte(((l ushr 56) and 0xFFL).toByte())
    }

    override fun close() = out.close()
}

class Lucene8xReadersCommonTest {

    private fun testSegment(codec: String, maxDoc: Int): SegmentInfo = SegmentInfo(
        name = "_0",
        id = ByteArray(CodecUtil.ID_LENGTH) { (it + 11).toByte() },
        version = LuceneVersion(8, 11, 4),
        minVersion = null,
        maxDoc = maxDoc,
        isCompoundFile = false,
        hasBlocks = false,
        diagnostics = emptyMap(),
        files = emptySet(),
        attributes = emptyMap(),
        codecName = codec,
    )

    @Test
    fun endiannessReverserChecksumAndSliceRoundTrip() {
        val dir = ByteArrayDirectory()
        dir.createOutput("be.bin").use { raw ->
            val be = BigEndianIndexOutput(raw)
            be.writeShort(0x1234.toShort())
            be.writeInt(0x76543210)
            be.writeLong(0x0102030405060708L)
            CodecUtil.writeFooter(raw)
        }
        EndiannessReverserUtil.openChecksumInput(dir, "be.bin").use { cin ->
            assertEquals(0x1234.toShort(), cin.readShort())
            assertEquals(0x76543210, cin.readInt())
            assertEquals(0x0102030405060708L, cin.readLong())
            CodecUtil.checkFooter(cin)
        }
        EndiannessReverserUtil.openInput(dir, "be.bin").use { input ->
            val ra = input.randomAccessSlice(2L, 12L)
            assertEquals(0x76543210, ra.readInt(0L))
            assertEquals(0x0102030405060708L, ra.readLong(4L))
            val ints = IntArray(1)
            val slice = input.slice("int", 2L, 4L)
            slice.readInts(ints, 0, 1)
            assertEquals(0x76543210, ints[0])
        }
    }

    @Test
    fun norms80ReadsEmptyAllAndSparseFormats() {
        val dir = ByteArrayDirectory()
        val si = testSegment("Lucene84", 5)
        val fieldInfos = FieldInfos(
            listOf(
                FieldInfo("empty_f", 0, omitNorms = false, indexOptions = IndexOptions.Docs),
                FieldInfo("const_all", 1, omitNorms = false, indexOptions = IndexOptions.Docs),
                FieldInfo("sparse_i16", 2, omitNorms = false, indexOptions = IndexOptions.Docs),
            ),
        )
        writeLucene80Norms(
            dir = dir,
            segment = si,
            entries = listOf(
                0 to (IntArray(0) to LongArray(0)),
                1 to (IntArray(5) { it } to LongArray(5) { 42L }),
                2 to (intArrayOf(0, 2, 4) to longArrayOf(-300L, 17L, 512L)),
            ),
        )
        val norms = Lucene80NormsFormat.read(dir, si, fieldInfos)
        assertEquals(0, norms[0]!!.docs.size)
        assertContentEquals(intArrayOf(0, 1, 2, 3, 4), norms[1]!!.docs)
        assertContentEquals(LongArray(5) { 42L }, norms[1]!!.values)
        assertContentEquals(intArrayOf(0, 2, 4), norms[2]!!.docs)
        assertContentEquals(longArrayOf(-300L, 17L, 512L), norms[2]!!.values)
    }

    @Test
    fun points86Reads1dAnd2dMultiLeaf() {
        val dir = ByteArrayDirectory()
        val si = testSegment("Lucene87", 150)
        val f1 = FieldInfo("num", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4)
        val f2 = FieldInfo("box", 1, pointDimensionCount = 2, pointIndexDimensionCount = 2, pointNumBytes = 4)
        val fieldInfos = FieldInfos(listOf(f1, f2))

        val points1d = FieldPoints.fromPairs(
            fieldNumber = 0,
            config = BkdConfig(1, 1, 4, maxPointsInLeafNode = 16),
            points = (0 until 150).map { it to NumericPointUtils.encodeInt(it * 10 - 500) },
        )
        val points2d = FieldPoints.fromPairs(
            fieldNumber = 1,
            config = BkdConfig(2, 2, 4, maxPointsInLeafNode = 16),
            points = (0 until 100).map {
                val p = ByteArray(8)
                NumericPointUtils.intToSortableBytes(it, p, 0)
                NumericPointUtils.intToSortableBytes(100 - it, p, 4)
                it to p
            },
        )
        writeLucene86Points(dir, si, listOf(points1d, points2d))

        Lucene86PointsFormat.open(dir, si, fieldInfos).use { reader ->
            reader.checkIntegrity()
            val pv1 = reader["num"]!!
            assertEquals(150L, pv1.size)
            assertEquals(150, pv1.docCount)
            val matched = pv1.rangeQuery(NumericPointUtils.encodeInt(0), NumericPointUtils.encodeInt(100))
            assertContentEquals((50..60).toList().toIntArray(), matched.sortedArray())

            val pv2 = reader.byNumber(1)!!
            assertEquals(100L, pv2.size)
            val found2d = ArrayList<Int>()
            pv2.intersect(object : PointIntersectVisitor {
                override fun visit(docId: Int) = Unit
                override fun visit(docId: Int, packedValue: ByteArray) {
                    val x = NumericPointUtils.sortableBytesToInt(packedValue, 0)
                    val y = NumericPointUtils.sortableBytesToInt(packedValue, 4)
                    if (x in 10..20 && y in 80..90) found2d += docId
                }
                override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                    PointRelation.CellCrossesQuery
            })
            assertContentEquals((10..20).toList().toIntArray(), found2d.toIntArray().sortedArray())
            assertNull(reader.getValues("missing"))
        }
    }

    @Test
    fun points60SingleLeafRoundTrip() {
        val dir = ByteArrayDirectory()
        val si = testSegment("Lucene84", 4)
        val fieldInfos = FieldInfos(
            listOf(FieldInfo("p", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4)),
        )
        val docs = intArrayOf(0, 1, 2, 3)
        val vals = List(4) { i -> NumericPointUtils.encodeInt((i + 1) * 100) }
        writeLucene60SingleLeafPoints(dir, si, fieldNumber = 0, bytesPerDim = 4, docs = docs, values = vals)

        Lucene60PointsFormat.open(dir, si, fieldInfos).use { reader ->
            reader.checkIntegrity()
            val pv = reader["p"]!!
            assertEquals(4L, pv.size)
            assertEquals(4, pv.docCount)
            assertContentEquals(
                intArrayOf(1, 2),
                pv.rangeQuery(NumericPointUtils.encodeInt(200), NumericPointUtils.encodeInt(300)).sortedArray(),
            )
        }
    }

    @Test
    fun blockTree40WithLucene50AndLucene84PostingsMultiBlock() {
        for (codecName in listOf("Lucene80", "Lucene84")) {
            val dir = ByteArrayDirectory()
            val maxDoc = 150
            val si = testSegment(codecName, maxDoc)
            val field = FieldInfo(
                name = "body",
                number = 0,
                omitNorms = false,
                indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets,
                storePayloads = true,
            )
            val fieldInfos = FieldInfos(listOf(field))
            val docFreq140 = (0 until 135).map { d ->
                Triple(d, 2, listOf(intArrayOf(d * 5, d * 10, d * 10 + 3, 1), intArrayOf(d * 5 + 2, d * 10 + 5, d * 10 + 9, 2)))
            }
            val specs = listOf(
                SimpleTermSpec("alpha", listOf(Triple(7, 1, listOf(intArrayOf(3, 10, 15, 42))))),
                SimpleTermSpec("beta_long_lowercase_suffix", docFreq140),
                SimpleTermSpec("omega", listOf(Triple(12, 1, listOf(intArrayOf(1, 0, 5, 0))))),
            )
            writeMinimalLucene8xInverted(dir, si, field, specs, isLucene84 = codecName == "Lucene84")

            Lucene8xTerms.open(dir, si, fieldInfos).use { lookup ->
                val hit = lookup.lookup(field, "alpha".encodeToByteArray())
                assertNotNull(hit)
                assertEquals(1, hit.docFreq)
                assertContentEquals(intArrayOf(7), hit.postings.docs)
                assertContentEquals(intArrayOf(1), hit.postings.freqs)

                val storeTerms = lookup.storeTerms(field)!!
                val te = storeTerms.iterator()
                val collected = ArrayList<String>()
                while (true) {
                    val t = te.next() ?: break
                    collected += t
                }
                assertEquals(listOf("alpha", "beta_long_lowercase_suffix", "omega"), collected)

                assertEquals(SeekStatus.NOT_FOUND, te.seekCeil("beta"))
                assertEquals("beta_long_lowercase_suffix", te.term())
                val pe = te.postings(PostingsEnum.ALL)
                assertEquals(40, pe.advance(40))
                assertEquals(2, pe.freq())
                assertEquals(40 * 5, pe.nextPosition())
                assertEquals(40 * 10, pe.startOffset())
                assertEquals(40 * 10 + 3, pe.endOffset())
                assertContentEquals(byteArrayOf(1), pe.payload())
                assertEquals(40 * 5 + 2, pe.nextPosition())
                assertContentEquals(byteArrayOf(2), pe.payload())

                val impactsEnum = te.impacts(PostingsEnum.FREQS)
                impactsEnum.advanceShallow(50)
                assertTrue(impactsEnum.blockImpacts().isNotEmpty())

                assertTrue(te.seekExact("omega"))
                val omegaPe = te.postings(PostingsEnum.FREQS)
                assertEquals(12, omegaPe.nextDoc())
                assertEquals(DocIdSetIterator.NO_MORE_DOCS, omegaPe.nextDoc())

                assertFalse(te.seekExact("zzz"))
            }
        }
    }

    @Test
    fun lucene84ForUtilAllBitWidthsRoundTrip() {
        val forUtil = Lucene84ForUtil()
        val deltaUtil = Lucene84ForDeltaUtil(forUtil)
        val outArr = LongArray(Lucene84ForUtil.BLOCK_SIZE)
        for (bpv in 1..32) {
            val mask = if (bpv == 32) 0xFFFFFFFFL else (1L shl bpv) - 1L
            val input = LongArray(Lucene84ForUtil.BLOCK_SIZE) { i ->
                val v = ((i.toLong() * 2654435761L + bpv * 97L) and mask)
                if (v == 0L) 1L else v
            }
            val dir = ByteArrayDirectory()
            dir.createOutput("for_$bpv").use { raw ->
                val be = BigEndianIndexOutput(raw)
                be.writeByte(bpv.toByte())
                writeLucene84RawBlock(input, bpv, be)
            }
            EndiannessReverserUtil.openInput(dir, "for_$bpv").use { inStream ->
                val b = inStream.readByte().toInt() and 0xFF
                forUtil.decode(b, inStream, outArr)
                assertContentEquals(input, outArr, "ForUtil decode mismatch at bpv=$bpv")
                inStream.seek(0L)
                deltaUtil.decodeAndPrefixSum(inStream, 100L, outArr)
                var expectedAcc = 100L
                for (i in 0 until Lucene84ForUtil.BLOCK_SIZE) {
                    expectedAcc += input[i]
                    assertEquals(expectedAcc, outArr[i], "ForDeltaUtil mismatch at bpv=$bpv idx=$i")
                }
            }
        }
    }

    internal data class SimpleTermSpec(
        val text: String,
        // docId, freq, list of [pos, startOff, endOff, payloadByte]
        val postings: List<Triple<Int, Int, List<IntArray>>>,
    )

    internal fun writeLucene80Norms(
        dir: ByteArrayDirectory,
        segment: SegmentInfo,
        entries: List<Pair<Int, Pair<IntArray, LongArray>>>,
    ) {
        val dataName = IndexFileNames.segmentFileName(segment.name, "", Lucene80NormsFormat.DATA_EXTENSION)
        val metaName = IndexFileNames.segmentFileName(segment.name, "", Lucene80NormsFormat.METADATA_EXTENSION)
        dir.createOutput(dataName).use { rawData ->
            dir.createOutput(metaName).use { rawMeta ->
                val data = BigEndianIndexOutput(rawData)
                val meta = BigEndianIndexOutput(rawMeta)
                data.writeIndexHeader(Lucene80NormsFormat.DATA_CODEC, 0, segment.id, "")
                meta.writeIndexHeader(Lucene80NormsFormat.METADATA_CODEC, 0, segment.id, "")
                for ((fieldNum, pair) in entries) {
                    val (docs, vals) = pair
                    meta.writeInt(fieldNum)
                    when (docs.size) {
                        0 -> {
                            meta.writeLong(-2L)
                            meta.writeLong(0L)
                            meta.writeShort((-1).toShort())
                            meta.writeByte((-1).toByte())
                        }
                        segment.maxDoc -> {
                            meta.writeLong(-1L)
                            meta.writeLong(0L)
                            meta.writeShort((-1).toShort())
                            meta.writeByte((-1).toByte())
                        }
                        else -> {
                            val disiStart = data.filePointer
                            meta.writeLong(disiStart)
                            writeSparseIndexedDisi(docs, data)
                            meta.writeLong(data.filePointer - disiStart)
                            meta.writeShort(0)
                            meta.writeByte(9)
                        }
                    }
                    meta.writeInt(docs.size)
                    val min = vals.minOrNull() ?: 0L
                    val max = vals.maxOrNull() ?: 0L
                    val bpv = when {
                        min == max -> 0
                        min >= Byte.MIN_VALUE && max <= Byte.MAX_VALUE -> 1
                        min >= Short.MIN_VALUE && max <= Short.MAX_VALUE -> 2
                        min >= Int.MIN_VALUE && max <= Int.MAX_VALUE -> 4
                        else -> 8
                    }
                    meta.writeByte(bpv.toByte())
                    if (bpv == 0) {
                        meta.writeLong(min)
                    } else {
                        meta.writeLong(data.filePointer)
                        for (v in vals) {
                            when (bpv) {
                                1 -> data.writeByte(v.toByte())
                                2 -> data.writeShort(v.toInt().toShort())
                                4 -> data.writeInt(v.toInt())
                                else -> data.writeLong(v)
                            }
                        }
                    }
                }
                meta.writeInt(-1)
                data.writeFooter()
                meta.writeFooter()
            }
        }
    }

    private fun writeSparseIndexedDisi(docs: IntArray, out: BigEndianIndexOutput) {
        var i = 0
        while (i < docs.size) {
            val block = docs[i] ushr 16
            var j = i
            while (j < docs.size && (docs[j] ushr 16) == block) j++
            val count = j - i
            out.writeShort(block.toShort())
            out.writeShort((count - 1).toShort())
            for (k in i until j) {
                out.writeShort((docs[k] and 0xFFFF).toShort())
            }
            i = j
        }
        // NO_MORE_DOCS sentinel block
        out.writeShort((DocIdSetIterator.NO_MORE_DOCS ushr 16).toShort())
        out.writeShort(0)
        out.writeShort((DocIdSetIterator.NO_MORE_DOCS and 0xFFFF).toShort())
    }

    internal fun writeLucene86Points(dir: ByteArrayDirectory, segment: SegmentInfo, fields: List<FieldPoints>) {
        val metaName = IndexFileNames.segmentFileName(segment.name, "", Lucene86PointsFormat.META_EXTENSION)
        val indexName = IndexFileNames.segmentFileName(segment.name, "", Lucene86PointsFormat.INDEX_EXTENSION)
        val dataName = IndexFileNames.segmentFileName(segment.name, "", Lucene86PointsFormat.DATA_EXTENSION)
        dir.createOutput(metaName).use { rawMeta ->
            dir.createOutput(indexName).use { rawIdx ->
                dir.createOutput(dataName).use { rawData ->
                    val meta = BigEndianIndexOutput(rawMeta)
                    val idx = BigEndianIndexOutput(rawIdx)
                    val data = BigEndianIndexOutput(rawData)
                    meta.writeIndexHeader(Lucene86PointsFormat.META_CODEC_NAME, 0, segment.id, "")
                    idx.writeIndexHeader(Lucene86PointsFormat.INDEX_CODEC_NAME, 0, segment.id, "")
                    data.writeIndexHeader(Lucene86PointsFormat.DATA_CODEC_NAME, 0, segment.id, "")
                    for (fp in fields) {
                        meta.writeInt(fp.fieldNumber)
                        BkdWriter(fp.config, BkdConfig.VERSION_META_FILE).writeField(fp, meta, idx, data)
                    }
                    meta.writeInt(-1)
                    idx.writeFooter()
                    data.writeFooter()
                    meta.writeLong(idx.filePointer)
                    meta.writeLong(data.filePointer)
                    meta.writeFooter()
                }
            }
        }
    }

    internal fun writeLucene60SingleLeafPoints(
        dir: ByteArrayDirectory,
        segment: SegmentInfo,
        fieldNumber: Int,
        bytesPerDim: Int,
        docs: IntArray,
        values: List<ByteArray>,
    ) {
        val dimName = IndexFileNames.segmentFileName(segment.name, "", Lucene60PointsFormat.DATA_EXTENSION)
        val diiName = IndexFileNames.segmentFileName(segment.name, "", Lucene60PointsFormat.INDEX_EXTENSION)
        val fieldFP: Long
        dir.createOutput(dimName).use { rawData ->
            val data = BigEndianIndexOutput(rawData)
            data.writeIndexHeader(Lucene60PointsFormat.DATA_CODEC_NAME, 0, segment.id, "")
            val leafFP = data.filePointer
            data.writeVInt(docs.size)
            data.writeByte(32) // BkdDocIds.BPV_32
            for (d in docs) {
                data.writeInt(d)
            }
            data.writeVInt(0) // commonPrefixLengths[0]
            data.writeByte((-2).toByte()) // compressedDim = -2 (visitSparseRawDocValues)
            for (v in values) {
                data.writeVInt(1)
                data.writeBytes(v, 0, bytesPerDim)
            }

            fieldFP = data.filePointer
            CodecUtil.writeHeader(data, BkdConfig.CODEC_NAME, BkdConfig.VERSION_LOW_CARDINALITY_LEAVES)
            data.writeVInt(1)
            data.writeVInt(1)
            data.writeVInt(docs.size.coerceAtLeast(16))
            data.writeVInt(bytesPerDim)
            data.writeVInt(1) // numLeaves
            data.writeBytes(values.first(), 0, bytesPerDim)
            data.writeBytes(values.last(), 0, bytesPerDim)
            data.writeVLong(docs.size.toLong())
            data.writeVInt(docs.size)

            val packedBuf = ByteArrayDataOutput()
            packedBuf.writeVLong(leafFP)
            val packedBytes = packedBuf.toByteArray()
            data.writeVInt(packedBytes.size)
            data.writeBytes(packedBytes, 0, packedBytes.size)
            data.writeFooter()
        }
        dir.createOutput(diiName).use { rawIdx ->
            val idx = BigEndianIndexOutput(rawIdx)
            idx.writeIndexHeader(Lucene60PointsFormat.META_CODEC_NAME, 0, segment.id, "")
            idx.writeVInt(1)
            idx.writeVInt(fieldNumber)
            idx.writeVLong(fieldFP)
            idx.writeFooter()
        }
    }

    internal fun writeMinimalLucene8xInverted(
        dir: ByteArrayDirectory,
        segment: SegmentInfo,
        field: FieldInfo,
        terms: List<SimpleTermSpec>,
        isLucene84: Boolean,
    ) {
        val segSuffix = if (isLucene84) "Lucene84_0" else "Lucene50_0"
        val docName = IndexFileNames.segmentFileName(segment.name, segSuffix, "doc")
        val posName = IndexFileNames.segmentFileName(segment.name, segSuffix, "pos")
        val payName = IndexFileNames.segmentFileName(segment.name, segSuffix, "pay")
        val timName = IndexFileNames.segmentFileName(segment.name, segSuffix, "tim")
        val tipName = IndexFileNames.segmentFileName(segment.name, segSuffix, "tip")
        val tmdName = IndexFileNames.segmentFileName(segment.name, segSuffix, "tmd")

        val docOut = BigEndianIndexOutput(dir.createOutput(docName))
        val posOut = BigEndianIndexOutput(dir.createOutput(posName))
        val payOut = BigEndianIndexOutput(dir.createOutput(payName))
        docOut.writeIndexHeader(if (isLucene84) Lucene84PostingsFormat.DOC_CODEC else Lucene50PostingsFormat.DOC_CODEC, 1, segment.id, segSuffix)
        if (!isLucene84) {
            docOut.writeVInt(PackedInts.VERSION_CURRENT)
            for (bpv in 1..32) {
                val fb = PackedInts.fastestFormatAndBits(128, bpv, PackedInts.DEFAULT)
                docOut.writeVInt((fb.format.id shl 5) or (fb.bitsPerValue - 1))
            }
        }
        posOut.writeIndexHeader(if (isLucene84) Lucene84PostingsFormat.POS_CODEC else Lucene50PostingsFormat.POS_CODEC, 1, segment.id, segSuffix)
        payOut.writeIndexHeader(if (isLucene84) Lucene84PostingsFormat.PAY_CODEC else Lucene50PostingsFormat.PAY_CODEC, 1, segment.id, segSuffix)

        val blockSize = 128
        val termStates = ArrayList<Lucene8xBlockTermState>()
        for (term in terms) {
            val st = Lucene8xBlockTermState()
            st.docFreq = term.postings.size
            st.totalTermFreq = term.postings.sumOf { it.second.toLong() }
            st.docStartFP = docOut.filePointer
            st.posStartFP = posOut.filePointer
            st.payStartFP = payOut.filePointer

            var block0EndDelta = 0L
            var hasSkip = false
            var skipTailBytes = ByteArray(0)
            if (term.postings.size == 1) {
                st.singletonDocID = term.postings[0].first
            } else {
                var idx = 0
                var prevDoc = 0
                if (term.postings.size > blockSize) {
                    hasSkip = true
                    val docsBlock = term.postings.subList(0, blockSize)
                    val docDeltas = IntArray(blockSize) { i ->
                        val d = docsBlock[i].first - prevDoc
                        prevDoc = docsBlock[i].first
                        d
                    }
                    val freqs = IntArray(blockSize) { docsBlock[it].second }
                    if (isLucene84) {
                        writeLucene84ForDelta(docDeltas, docOut)
                        writeLucene84PFor(freqs, docOut)
                    } else {
                        writeLucene50Block(docDeltas, docOut)
                        writeLucene50Block(freqs, docOut)
                    }
                    block0EndDelta = docOut.filePointer - st.docStartFP
                    idx = blockSize
                }
                for (k in idx until term.postings.size) {
                    val (d, f, _) = term.postings[k]
                    val delta = d - prevDoc
                    prevDoc = d
                    if (f == 1) {
                        docOut.writeVInt((delta shl 1) or 1)
                    } else {
                        docOut.writeVInt(delta shl 1)
                        docOut.writeVInt(f)
                    }
                }
            }

            // Write all full 128-position blocks, then remaining vInt tail
            val flatOccs = ArrayList<Triple<Int, Int, IntArray>>()
            for ((_, _, occs) in term.postings) {
                var prevP = 0
                var prevO = 0
                for (occ in occs) {
                    val pDelta = occ[0] - prevP
                    prevP = occ[0]
                    val oDelta = occ[1] - prevO
                    prevO = occ[1]
                    flatOccs += Triple(pDelta, oDelta, intArrayOf(occ[2] - occ[1], occ[3]))
                }
            }
            var writtenPos = 0
            while (writtenPos + blockSize <= flatOccs.size) {
                val posDeltas = IntArray(blockSize)
                val payLens = IntArray(blockSize)
                val offStarts = IntArray(blockSize)
                val offLens = IntArray(blockSize)
                val payBuf = ByteArrayDataOutput()
                for (i in 0 until blockSize) {
                    val (pd, od, olPay) = flatOccs[writtenPos + i]
                    posDeltas[i] = pd
                    offStarts[i] = od
                    offLens[i] = olPay[0]
                    payLens[i] = 1
                    payBuf.writeByte(olPay[1].toByte())
                }
                if (isLucene84) {
                    writeLucene84PFor(posDeltas, posOut)
                    writeLucene84PFor(payLens, payOut)
                    val payBytes = payBuf.toByteArray()
                    payOut.writeVInt(payBytes.size)
                    payOut.writeBytes(payBytes, 0, payBytes.size)
                    writeLucene84PFor(offStarts, payOut)
                    writeLucene84PFor(offLens, payOut)
                } else {
                    writeLucene50Block(posDeltas, posOut)
                    writeLucene50Block(payLens, payOut)
                    val payBytes = payBuf.toByteArray()
                    payOut.writeVInt(payBytes.size)
                    payOut.writeBytes(payBytes, 0, payBytes.size)
                    writeLucene50Block(offStarts, payOut)
                    writeLucene50Block(offLens, payOut)
                }
                writtenPos += blockSize
            }
            if (flatOccs.size > blockSize) {
                st.lastPosBlockOffset = posOut.filePointer - st.posStartFP
            }
            if (hasSkip) {
                st.skipOffset = docOut.filePointer - st.docStartFP
                val lastInFirstBlock = term.postings[blockSize - 1].first
                val skipPosDelta = posOut.filePointer - st.posStartFP
                val skipPayDelta = payOut.filePointer - st.payStartFP
                docOut.writeVInt(lastInFirstBlock)
                docOut.writeVLong(block0EndDelta)
                docOut.writeVLong(skipPosDelta)
                docOut.writeVInt(0) // posBufferUpto (block0 total positions = 256 -> multiple of 128)
                docOut.writeVInt(0) // payloadByteUpto
                docOut.writeVLong(skipPayDelta)
                docOut.writeVInt(1) // impact byte len
                docOut.writeByte(2) // freq=2, norm=1
            }
            var curPayLen = -1
            var curOffLen = -1
            for (i in writtenPos until flatOccs.size) {
                val (pDelta, oDelta, olPay) = flatOccs[i]
                val payLen = 1
                if (payLen != curPayLen) {
                    curPayLen = payLen
                    posOut.writeVInt((pDelta shl 1) or 1)
                    posOut.writeVInt(payLen)
                } else {
                    posOut.writeVInt(pDelta shl 1)
                }
                posOut.writeByte(olPay[1].toByte())
                val oLen = olPay[0]
                if (oLen != curOffLen) {
                    curOffLen = oLen
                    posOut.writeVInt((oDelta shl 1) or 1)
                    posOut.writeVInt(oLen)
                } else {
                    posOut.writeVInt(oDelta shl 1)
                }
            }
            termStates += st
        }
        docOut.writeFooter(); docOut.close()
        posOut.writeFooter(); posOut.close()
        payOut.writeFooter(); payOut.close()

        val timOut = BigEndianIndexOutput(dir.createOutput(timName))
        val tipOut = BigEndianIndexOutput(dir.createOutput(tipName))
        val tmdOut = BigEndianIndexOutput(dir.createOutput(tmdName))

        timOut.writeIndexHeader(Lucene40BlockTreeConstants.TERMS_CODEC_NAME, Lucene40BlockTreeConstants.VERSION_META_FILE, segment.id, segSuffix)
        tipOut.writeIndexHeader(Lucene40BlockTreeConstants.TERMS_INDEX_CODEC_NAME, Lucene40BlockTreeConstants.VERSION_META_FILE, segment.id, segSuffix)
        tmdOut.writeIndexHeader(Lucene40BlockTreeConstants.TERMS_META_CODEC_NAME, Lucene40BlockTreeConstants.VERSION_META_FILE, segment.id, segSuffix)
        tmdOut.writeIndexHeader(if (isLucene84) Lucene84PostingsFormat.TERMS_CODEC else Lucene50PostingsFormat.TERMS_CODEC, 1, segment.id, segSuffix)
        tmdOut.writeVInt(128)

        val blockFP = timOut.filePointer
        timOut.writeVInt((terms.size shl 1) or 1) // entCount, isLastInFloor=true
        val suffixes = ByteArrayDataOutput()
        val lengths = ByteArrayDataOutput()
        val stats = ByteArrayDataOutput()
        val meta = ByteArrayDataOutput()
        val sumDf = termStates.sumOf { it.docFreq.toLong() }
        val sumTtf = termStates.sumOf { it.totalTermFreq }
        var prevDocStart = 0L
        var prevPosStart = 0L
        var prevPayStart = 0L
        var prevSingleton = 0
        for (i in terms.indices) {
            val bytes = terms[i].text.encodeToByteArray()
            suffixes.writeBytes(bytes, 0, bytes.size)
            lengths.writeVInt(bytes.size)
            val st = termStates[i]
            if (st.docFreq == 1) {
                stats.writeVInt(1)
            } else {
                stats.writeVInt(st.docFreq shl 1)
                stats.writeVLong(st.totalTermFreq - st.docFreq)
            }
            if (isLucene84) {
                val deltaFp = st.docStartFP - prevDocStart
                if (deltaFp == 0L && i > 0 && st.singletonDocID != -1 && termStates[i - 1].singletonDocID != -1) {
                    val d = st.singletonDocID - prevSingleton
                    val zz = (d shl 1) xor (d shr 31)
                    meta.writeVLong((zz.toLong() shl 1) or 1L)
                    prevSingleton = st.singletonDocID
                } else {
                    meta.writeVLong(deltaFp shl 1)
                    prevDocStart = st.docStartFP
                    if (st.docFreq == 1) {
                        meta.writeVInt(st.singletonDocID)
                        prevSingleton = st.singletonDocID
                    }
                }
            } else {
                meta.writeVLong(st.docStartFP - prevDocStart)
                prevDocStart = st.docStartFP
            }
            meta.writeVLong(st.posStartFP - prevPosStart)
            prevPosStart = st.posStartFP
            meta.writeVLong(st.payStartFP - prevPayStart)
            prevPayStart = st.payStartFP
            if (!isLucene84 && st.docFreq == 1) meta.writeVInt(st.singletonDocID)
            if (st.totalTermFreq > 128) meta.writeVLong(st.lastPosBlockOffset)
            if (st.docFreq > 128) meta.writeVLong(st.skipOffset)
        }
        val sufBytes = suffixes.toByteArray()
        timOut.writeVLong((sufBytes.size.toLong() shl 3) or 0x04L) // isLeafBlock=true, NO_COMPRESSION
        timOut.writeBytes(sufBytes, 0, sufBytes.size)
        val lenBytes = lengths.toByteArray()
        timOut.writeVInt(lenBytes.size shl 1)
        timOut.writeBytes(lenBytes, 0, lenBytes.size)
        val statBytes = stats.toByteArray()
        timOut.writeVInt(statBytes.size)
        timOut.writeBytes(statBytes, 0, statBytes.size)
        val metaBytes = meta.toByteArray()
        timOut.writeVInt(metaBytes.size)
        timOut.writeBytes(metaBytes, 0, metaBytes.size)

        val rootCodeOut = ByteArrayDataOutput()
        rootCodeOut.writeVLong((blockFP shl 2) or Lucene40BlockTreeConstants.OUTPUT_FLAG_HAS_TERMS.toLong())
        val rootCode = rootCodeOut.toByteArray()

        val fstBuilder = FstCompiler.Builder(InputType.Byte1, ByteSequenceOutputs).build()
        fstBuilder.add(ByteArray(0), FstBytesRef(rootCode))
        val fstMeta = fstBuilder.compile()!!
        val fst = Fst.fromFstReader(fstMeta, fstBuilder.getFstReader())!!

        val metaFstTmp = ByteArrayDataOutput()
        val dataFstTmp = ByteArrayDataOutput()
        fst.save(metaFstTmp, dataFstTmp)
        val dataFstBytes = dataFstTmp.toByteArray()
        val metaFstBytes = metaFstTmp.toByteArray()
        val indexStartFP = tipOut.filePointer
        tipOut.writeBytes(dataFstBytes, 0, dataFstBytes.size)

        tmdOut.writeVInt(1) // numFields
        tmdOut.writeVInt(field.number)
        tmdOut.writeVLong(terms.size.toLong())
        tmdOut.writeVInt(rootCode.size)
        tmdOut.writeBytes(rootCode, 0, rootCode.size)
        tmdOut.writeVLong(sumTtf)
        tmdOut.writeVLong(sumDf)
        val fieldDocCount = terms.flatMap { it.postings.map { p -> p.first } }.distinct().size
        tmdOut.writeVInt(fieldDocCount)
        val minBytes = terms.first().text.encodeToByteArray()
        val maxBytes = terms.last().text.encodeToByteArray()
        tmdOut.writeVInt(minBytes.size); tmdOut.writeBytes(minBytes, 0, minBytes.size)
        tmdOut.writeVInt(maxBytes.size); tmdOut.writeBytes(maxBytes, 0, maxBytes.size)
        tmdOut.writeVLong(indexStartFP)
        tmdOut.writeBytes(metaFstBytes, 0, metaFstBytes.size)

        timOut.writeFooter()
        tipOut.writeFooter()
        tmdOut.writeLong(tipOut.filePointer)
        tmdOut.writeLong(timOut.filePointer)
        tmdOut.writeFooter()
        timOut.close(); tipOut.close(); tmdOut.close()
    }

    private fun writeLucene50Block(data: IntArray, out: BigEndianIndexOutput) {
        val v0 = data[0]
        if (data.all { it == v0 }) {
            out.writeByte(0)
            out.writeVInt(v0)
            return
        }
        var or = 0
        for (v in data) or = or or v
        val bpv = maxOf(1, 32 - or.countLeadingZeroBits())
        val fb = PackedInts.fastestFormatAndBits(128, bpv, PackedInts.DEFAULT)
        val enc = PackedInts.getEncoder(fb.format, PackedInts.VERSION_CURRENT, fb.bitsPerValue)
        val iters = (128 + enc.byteValueCount() - 1) / enc.byteValueCount()
        val buf = ByteArray(iters * enc.byteBlockCount())
        enc.encode(data, 0, buf, 0, iters)
        val encodedSize = fb.format.byteCount(PackedInts.VERSION_CURRENT, 128, fb.bitsPerValue).toInt()
        out.writeByte(fb.bitsPerValue.toByte())
        out.writeBytes(buf, 0, encodedSize)
    }

    private fun writeLucene84ForDelta(deltas: IntArray, out: BigEndianIndexOutput) {
        var or = 0L
        for (d in deltas) or = or or d.toLong()
        val bpv = maxOf(1, 64 - or.countLeadingZeroBits())
        out.writeByte(bpv.toByte())
        writeLucene84RawBlock(LongArray(128) { deltas[it].toLong() }, bpv, out)
    }

    private fun writeLucene84PFor(values: IntArray, out: BigEndianIndexOutput) {
        val v0 = values[0]
        if (values.all { it == v0 }) {
            out.writeByte(0)
            out.writeVLong(v0.toLong())
            return
        }
        var or = 0L
        for (v in values) or = or or v.toLong()
        val bpv = maxOf(1, 64 - or.countLeadingZeroBits())
        out.writeByte(bpv.toByte())
        writeLucene84RawBlock(LongArray(128) { values[it].toLong() }, bpv, out)
    }

    private fun writeLucene84RawBlock(vals: LongArray, bpv: Int, out: BigEndianIndexOutput) {
        val primSize = when {
            bpv <= 8 -> 8
            bpv <= 16 -> 16
            else -> 32
        }
        val numLongs = (128 * primSize) ushr 6
        val collapsed = LongArray(numLongs)
        when (primSize) {
            8 -> for (i in 0 until 16) {
                collapsed[i] = (vals[i] shl 56) or (vals[16 + i] shl 48) or (vals[32 + i] shl 40) or
                    (vals[48 + i] shl 32) or (vals[64 + i] shl 24) or (vals[80 + i] shl 16) or
                    (vals[96 + i] shl 8) or vals[112 + i]
            }
            16 -> for (i in 0 until 32) {
                collapsed[i] = (vals[i] shl 48) or (vals[32 + i] shl 32) or (vals[64 + i] shl 16) or vals[96 + i]
            }
            else -> for (i in 0 until 64) {
                collapsed[i] = (vals[i] shl 32) or vals[64 + i]
            }
        }
        val numLongsPerShift = bpv shl 1
        val tmp = LongArray(numLongsPerShift)
        var idx = 0
        var shift = primSize - bpv
        for (i in 0 until numLongsPerShift) tmp[i] = collapsed[idx++] shl shift
        shift -= bpv
        while (shift >= 0) {
            for (i in 0 until numLongsPerShift) tmp[i] = tmp[i] or (collapsed[idx++] shl shift)
            shift -= bpv
        }
        val remBitsPerLong = shift + bpv
        val maskRem = if (remBitsPerLong >= 64) -1L else if (remBitsPerLong == 0) 0L else {
            val one = (1L shl remBitsPerLong) - 1L
            when (primSize) {
                8 -> (one or (one shl 8)).let { it or (it shl 16) }.let { it or (it shl 32) }
                16 -> (one or (one shl 16)).let { it or (it shl 32) }
                else -> one or (one shl 32)
            }
        }
        var tmpIdx = 0
        var remBitsPerVal = bpv
        while (idx < numLongs) {
            if (remBitsPerVal >= remBitsPerLong) {
                remBitsPerVal -= remBitsPerLong
                val ti = tmpIdx++
                tmp[ti] = tmp[ti] or ((collapsed[idx] ushr remBitsPerVal) and maskRem)
                if (remBitsPerVal == 0) {
                    idx++
                    remBitsPerVal = bpv
                }
            } else {
                val b1 = remBitsPerVal
                val b2 = remBitsPerLong - remBitsPerVal
                val m1 = if (b1 == 0) 0L else {
                    val o = (1L shl b1) - 1L
                    when (primSize) {
                        8 -> (o or (o shl 8)).let { it or (it shl 16) }.let { it or (it shl 32) }
                        16 -> (o or (o shl 16)).let { it or (it shl 32) }
                        else -> o or (o shl 32)
                    }
                }
                val m2 = if (b2 == 0) 0L else {
                    val o = (1L shl b2) - 1L
                    when (primSize) {
                        8 -> (o or (o shl 8)).let { it or (it shl 16) }.let { it or (it shl 32) }
                        16 -> (o or (o shl 16)).let { it or (it shl 32) }
                        else -> o or (o shl 32)
                    }
                }
                tmp[tmpIdx] = tmp[tmpIdx] or ((collapsed[idx++] and m1) shl b2)
                remBitsPerVal = bpv - b2
                tmp[tmpIdx] = tmp[tmpIdx] or ((collapsed[idx] ushr remBitsPerVal) and m2)
                tmpIdx++
            }
        }
        for (l in tmp) out.writeLittleEndianLong(l)
    }
}
