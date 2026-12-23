package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.compat.lucene.BkdConfig
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.DocValuesField
import com.oddlyclever.kucene.compat.lucene.DocValuesType
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldPoints
import com.oddlyclever.kucene.compat.lucene.IndexOptions
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.NumericPointUtils
import com.oddlyclever.kucene.compat.lucene.PointIntersectVisitor
import com.oddlyclever.kucene.compat.lucene.PointRelation
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.PostingsEnum
import com.oddlyclever.kucene.store.index.SeekStatus
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.apache.lucene.backward_codecs.lucene60.Lucene60PointsFormat as ApacheLucene60PointsFormat
import org.apache.lucene.backward_codecs.lucene80.Lucene80DocValuesFormat as ApacheLucene80DocValuesFormat
import org.apache.lucene.backward_codecs.lucene80.Lucene80NormsFormat as ApacheLucene80NormsFormat
import org.apache.lucene.backward_codecs.lucene84.Lucene84Codec as ApacheLucene84Codec
import org.apache.lucene.backward_codecs.lucene86.Lucene86PointsFormat as ApacheLucene86PointsFormat
import org.apache.lucene.backward_codecs.store.EndiannessReverserUtil as ApacheEndiannessReverserUtil
import org.apache.lucene.codecs.Codec as ApacheCodec
import org.apache.lucene.codecs.DocValuesProducer as ApacheDocValuesProducer
import org.apache.lucene.codecs.NormsProducer as ApacheNormsProducer
import org.apache.lucene.index.BinaryDocValues as ApacheBinaryDocValues
import org.apache.lucene.index.DocValuesSkipIndexType
import org.apache.lucene.index.DocValuesType as ApacheDocValuesType
import org.apache.lucene.index.EmptyDocValuesProducer
import org.apache.lucene.index.FieldInfo as ApacheFieldInfo
import org.apache.lucene.index.FieldInfos as ApacheFieldInfos
import org.apache.lucene.index.IndexOptions as ApacheIndexOptions
import org.apache.lucene.index.NumericDocValues as ApacheNumericDocValues
import org.apache.lucene.index.PointValues as ApachePointValues
import org.apache.lucene.index.SegmentInfo as ApacheSegmentInfo
import org.apache.lucene.index.SegmentReadState as ApacheSegmentReadState
import org.apache.lucene.index.SegmentWriteState as ApacheSegmentWriteState
import org.apache.lucene.index.SortedDocValues as ApacheSortedDocValues
import org.apache.lucene.index.SortedNumericDocValues as ApacheSortedNumericDocValues
import org.apache.lucene.index.SortedSetDocValues as ApacheSortedSetDocValues
import org.apache.lucene.index.VectorEncoding
import org.apache.lucene.index.VectorSimilarityFunction
import org.apache.lucene.search.DocIdSetIterator.NO_MORE_DOCS as APACHE_NO_MORE_DOCS
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.store.IOContext
import org.apache.lucene.util.BytesRef as ApacheBytesRef
import org.apache.lucene.util.InfoStream
import org.apache.lucene.util.Version as ApacheVersion

class Lucene8xReadersParityTest {

    private val commonHelper = Lucene8xReadersCommonTest()

    private fun copyToLuceneDirectory(src: ByteArrayDirectory): ByteBuffersDirectory {
        val dst = ByteBuffersDirectory()
        for (name in src.listAll()) {
            val bytes = src.openInput(name).use { input ->
                ByteArray(input.length.toInt()).also { input.readBytes(it, 0, it.size) }
            }
            dst.createOutput(name, IOContext.DEFAULT).use { out ->
                out.writeBytes(bytes, 0, bytes.size)
            }
        }
        return dst
    }

    private fun copyToKuceneDirectory(src: ByteBuffersDirectory): ByteArrayDirectory {
        val dst = ByteArrayDirectory()
        for (name in src.listAll()) {
            val bytes = src.openInput(name, IOContext.READONCE).use { input ->
                ByteArray(input.length().toInt()).also { input.readBytes(it, 0, it.size) }
            }
            dst.createOutput(name).use { out ->
                out.writeBytes(bytes, 0, bytes.size)
            }
        }
        return dst
    }

    private fun apacheField(
        name: String,
        number: Int,
        omitNorms: Boolean = true,
        indexOptions: ApacheIndexOptions = ApacheIndexOptions.NONE,
        storePayloads: Boolean = false,
        docValuesType: ApacheDocValuesType = ApacheDocValuesType.NONE,
        attributes: MutableMap<String, String> = HashMap(),
        pointDimCount: Int = 0,
        pointIndexDimCount: Int = 0,
        pointNumBytes: Int = 0,
    ): ApacheFieldInfo = ApacheFieldInfo(
        name,
        number,
        false,
        omitNorms,
        storePayloads,
        indexOptions,
        docValuesType,
        DocValuesSkipIndexType.NONE,
        -1L,
        attributes,
        pointDimCount,
        pointIndexDimCount,
        pointNumBytes,
        0,
        VectorEncoding.FLOAT32,
        VectorSimilarityFunction.EUCLIDEAN,
        false,
        false,
    )

    private fun apacheSegmentInfo(
        dir: ByteBuffersDirectory,
        id: ByteArray,
        maxDoc: Int,
        codec: ApacheCodec = ApacheLucene84Codec(),
    ): ApacheSegmentInfo = ApacheSegmentInfo(
        dir,
        ApacheVersion.fromBits(8, 11, 4),
        ApacheVersion.fromBits(8, 11, 4),
        "_0",
        maxDoc,
        false,
        false,
        codec,
        emptyMap(),
        id,
        emptyMap(),
        null,
    )

    private fun kuceneSegment(id: ByteArray, maxDoc: Int, codecName: String = "Lucene84"): SegmentInfo = SegmentInfo(
        name = "_0",
        id = id.copyOf(),
        version = LuceneVersion(8, 11, 4),
        minVersion = null,
        maxDoc = maxDoc,
        isCompoundFile = false,
        hasBlocks = false,
        diagnostics = emptyMap(),
        files = emptySet(),
        attributes = emptyMap(),
        codecName = codecName,
    )

    @Test
    fun endiannessReverserParityWithLucene() {
        val luceneDir = ByteBuffersDirectory()
        val id = ByteArray(16) { (it + 3).toByte() }
        ApacheEndiannessReverserUtil.createOutput(luceneDir, "data.bin", IOContext.DEFAULT).use { out ->
            org.apache.lucene.codecs.CodecUtil.writeIndexHeader(out, "TestEndian", 0, id, "")
            out.writeShort((-12345).toShort())
            out.writeInt(0x13579BDF)
            out.writeLong(0x1122334455667788L)
            org.apache.lucene.codecs.CodecUtil.writeFooter(out)
        }
        val kuceneDir = copyToKuceneDirectory(luceneDir)
        ApacheEndiannessReverserUtil.openChecksumInput(luceneDir, "data.bin", IOContext.READONCE).use { ain ->
            EndiannessReverserUtil.openChecksumInput(kuceneDir, "data.bin").use { kin ->
                assertEquals(
                    org.apache.lucene.codecs.CodecUtil.checkIndexHeader(ain, "TestEndian", 0, 0, id, ""),
                    CodecUtil.checkIndexHeader(kin, "TestEndian", 0, 0, id, ""),
                )
                assertEquals(ain.readShort(), kin.readShort())
                assertEquals(ain.readInt(), kin.readInt())
                assertEquals(ain.readLong(), kin.readLong())
                assertEquals(org.apache.lucene.codecs.CodecUtil.checkFooter(ain), CodecUtil.checkFooter(kin))
            }
        }
    }

    @Test
    fun docValues80ParityAllTypesBothCompressionModes() {
        for (mode in listOf(
            ApacheLucene80DocValuesFormat.Mode.BEST_SPEED,
            ApacheLucene80DocValuesFormat.Mode.BEST_COMPRESSION,
        )) {
            val maxDoc = 17_000
            val id = ByteArray(16) { (it + 7).toByte() }
            val luceneDir = ByteBuffersDirectory()
            val si = apacheSegmentInfo(luceneDir, id, maxDoc)
            val fields = listOf(
                apacheField("num_const", 0, docValuesType = ApacheDocValuesType.NUMERIC),
                apacheField("num_gcd", 1, docValuesType = ApacheDocValuesType.NUMERIC),
                apacheField("num_table", 2, docValuesType = ApacheDocValuesType.NUMERIC),
                apacheField("num_multiblock", 3, docValuesType = ApacheDocValuesType.NUMERIC),
                apacheField("bin_sparse", 4, docValuesType = ApacheDocValuesType.BINARY),
                apacheField("sorted_dense_lz4", 5, docValuesType = ApacheDocValuesType.SORTED),
                apacheField("ss_single", 6, docValuesType = ApacheDocValuesType.SORTED_SET),
                apacheField("ss_multi", 7, docValuesType = ApacheDocValuesType.SORTED_SET),
                apacheField("sn_multi", 8, docValuesType = ApacheDocValuesType.SORTED_NUMERIC),
            )
            val afi = ApacheFieldInfos(fields.toTypedArray())
            val format = ApacheLucene80DocValuesFormat(mode)
            val writeState = ApacheSegmentWriteState(InfoStream.getDefault(), luceneDir, si, afi, null, IOContext.DEFAULT)

            val expectedNumGcd = (0 until maxDoc).associateWith { (it * 25L) - 1000L }
            val tableChoices = longArrayOf(-50L, 0L, 123L, 999999L, -42L)
            val expectedNumTable = (0 until maxDoc step 3).associateWith { tableChoices[it % tableChoices.size] }
            val expectedNumMultiBlock = (0 until maxDoc).associateWith {
                if (it < 16384) (it % 7).toLong() else 1_000_000L + it * 13L
            }
            val expectedBinSparse = (0 until maxDoc step 17).associateWith { d ->
                if (d % 34 == 0) "bin-$d".encodeToByteArray() else "longer_binary_payload_$d!".encodeToByteArray()
            }
            val vocab = (0 until 90).map { "term_${it.toString().padStart(3, '0')}_suffix".encodeToByteArray() }
            val expectedSorted = (0 until maxDoc).associateWith { vocab[it % vocab.size] }
            val expectedSsSingle = (0 until maxDoc step 5).associateWith { "single_${it % 12}".encodeToByteArray() }
            val expectedSsMulti = (0 until maxDoc step 4).associateWith { d ->
                listOf("m_${d % 7}".encodeToByteArray(), "n_${(d + 3) % 7}".encodeToByteArray()).distinct()
            }
            val expectedSnMulti = (0 until maxDoc step 6).associateWith { d ->
                longArrayOf(d.toLong() * 3L, d.toLong() * 3L + 5L, d.toLong() * 3L + 11L)
            }

            format.fieldsConsumer(writeState).use { consumer ->
                val producerInput: ApacheDocValuesProducer = object : EmptyDocValuesProducer() {
                    override fun getNumeric(field: ApacheFieldInfo): ApacheNumericDocValues = when (field.name) {
                        "num_const" -> mapNumeric(expectedNumGcd.keys.take(500).associateWith { 777L })
                        "num_gcd" -> mapNumeric(expectedNumGcd)
                        "num_table" -> mapNumeric(expectedNumTable)
                        "num_multiblock" -> mapNumeric(expectedNumMultiBlock)
                        else -> error(field.name)
                    }

                    override fun getBinary(field: ApacheFieldInfo): ApacheBinaryDocValues = mapBinary(expectedBinSparse)

                    override fun getSorted(field: ApacheFieldInfo): ApacheSortedDocValues =
                        listSorted(expectedSorted, vocab)

                    override fun getSortedSet(field: ApacheFieldInfo): ApacheSortedSetDocValues =
                        if (field.name == "ss_single") {
                            val singleVocab = (0 until 12).map { "single_$it".encodeToByteArray() }.sortedWith(::cmpUnsigned)
                            mapSortedSet(expectedSsSingle.mapValues { listOf(it.value) }, singleVocab)
                        } else {
                            val mVocab = ((0 until 7).map { "m_$it" } + (0 until 7).map { "n_$it" })
                                .map { it.encodeToByteArray() }
                                .sortedWith(::cmpUnsigned)
                            mapSortedSet(expectedSsMulti, mVocab)
                        }

                    override fun getSortedNumeric(field: ApacheFieldInfo): ApacheSortedNumericDocValues =
                        mapSortedNumeric(expectedSnMulti)
                }
                for (f in fields) {
                    when (f.docValuesType) {
                        ApacheDocValuesType.NUMERIC -> consumer.addNumericField(f, producerInput)
                        ApacheDocValuesType.BINARY -> consumer.addBinaryField(f, producerInput)
                        ApacheDocValuesType.SORTED -> consumer.addSortedField(f, producerInput)
                        ApacheDocValuesType.SORTED_SET -> consumer.addSortedSetField(f, producerInput)
                        ApacheDocValuesType.SORTED_NUMERIC -> consumer.addSortedNumericField(f, producerInput)
                        else -> Unit
                    }
                }
            }

            val kuceneDir = copyToKuceneDirectory(luceneDir)
            val kfi = FieldInfos(
                fields.map { f ->
                    FieldInfo(
                        name = f.name,
                        number = f.number,
                        docValuesType = when (f.docValuesType) {
                            ApacheDocValuesType.NUMERIC -> DocValuesType.Numeric
                            ApacheDocValuesType.BINARY -> DocValuesType.Binary
                            ApacheDocValuesType.SORTED -> DocValuesType.Sorted
                            ApacheDocValuesType.SORTED_SET -> DocValuesType.SortedSet
                            ApacheDocValuesType.SORTED_NUMERIC -> DocValuesType.SortedNumeric
                            else -> DocValuesType.None
                        },
                        attributes = f.attributes().toMap(),
                    )
                },
            )
            val kuceneDv = Lucene80DocValuesFormat.read(kuceneDir, kuceneSegment(id, maxDoc), kfi)

            val readState = ApacheSegmentReadState(luceneDir, si, afi, IOContext.READONCE)
            format.fieldsProducer(readState).use { producer ->
                producer.checkIntegrity()

                fun assertNumeric(fieldNum: Int, apache: ApacheNumericDocValues) {
                    val kf = kuceneDv[fieldNum] as DocValuesField.Numeric
                    var idx = 0
                    while (true) {
                        val doc = apache.nextDoc()
                        if (doc == APACHE_NO_MORE_DOCS) break
                        assertEquals(doc, kf.docs[idx])
                        assertEquals(apache.longValue(), kf.values[idx])
                        idx++
                    }
                    assertEquals(idx, kf.docs.size)
                }
                assertNumeric(0, producer.getNumeric(afi.fieldInfo("num_const")))
                assertNumeric(1, producer.getNumeric(afi.fieldInfo("num_gcd")))
                assertNumeric(2, producer.getNumeric(afi.fieldInfo("num_table")))
                assertNumeric(3, producer.getNumeric(afi.fieldInfo("num_multiblock")))

                val kBin = kuceneDv[4] as DocValuesField.Binary
                val aBin = producer.getBinary(afi.fieldInfo("bin_sparse"))
                var bIdx = 0
                while (true) {
                    val doc = aBin.nextDoc()
                    if (doc == APACHE_NO_MORE_DOCS) break
                    assertEquals(doc, kBin.docs[bIdx])
                    assertContentEquals(aBin.binaryValue().copyBytes(), kBin.values[bIdx])
                    bIdx++
                }
                assertEquals(bIdx, kBin.docs.size)

                val kSorted = kuceneDv[5] as DocValuesField.Sorted
                val aSorted = producer.getSorted(afi.fieldInfo("sorted_dense_lz4"))
                var sIdx = 0
                while (true) {
                    val doc = aSorted.nextDoc()
                    if (doc == APACHE_NO_MORE_DOCS) break
                    assertEquals(doc, kSorted.docs[sIdx])
                    assertContentEquals(aSorted.lookupOrd(aSorted.ordValue()).copyBytes(), kSorted.values[sIdx])
                    sIdx++
                }
                assertEquals(sIdx, kSorted.docs.size)

                for (fieldNum in listOf(6, 7)) {
                    val name = if (fieldNum == 6) "ss_single" else "ss_multi"
                    val kSs = kuceneDv[fieldNum] as DocValuesField.SortedSet
                    val aSs = producer.getSortedSet(afi.fieldInfo(name))
                    var ssIdx = 0
                    while (true) {
                        val doc = aSs.nextDoc()
                        if (doc == APACHE_NO_MORE_DOCS) break
                        assertEquals(doc, kSs.docs[ssIdx])
                        val cnt = aSs.docValueCount()
                        assertEquals(cnt, kSs.values[ssIdx].size)
                        for (k in 0 until cnt) {
                            assertContentEquals(aSs.lookupOrd(aSs.nextOrd()).copyBytes(), kSs.values[ssIdx][k])
                        }
                        ssIdx++
                    }
                    assertEquals(ssIdx, kSs.docs.size)
                }

                val kSn = kuceneDv[8] as DocValuesField.SortedNumeric
                val aSn = producer.getSortedNumeric(afi.fieldInfo("sn_multi"))
                var snIdx = 0
                while (true) {
                    val doc = aSn.nextDoc()
                    if (doc == APACHE_NO_MORE_DOCS) break
                    assertEquals(doc, kSn.docs[snIdx])
                    val cnt = aSn.docValueCount()
                    assertEquals(cnt, kSn.values[snIdx].size)
                    for (k in 0 until cnt) {
                        assertEquals(aSn.nextValue(), kSn.values[snIdx][k])
                    }
                    snIdx++
                }
                assertEquals(snIdx, kSn.docs.size)
            }
        }
    }

    @Test
    fun norms80ParityAgainstLuceneProducer() {
        val dir = ByteArrayDirectory()
        val maxDoc = 12
        val si = kuceneSegment(ByteArray(16) { (it + 1).toByte() }, maxDoc)
        val entries = listOf(
            0 to (IntArray(0) to LongArray(0)),
            1 to (IntArray(maxDoc) { it } to LongArray(maxDoc) { 19L }),
            2 to (intArrayOf(1, 3, 9) to longArrayOf(-5L, 12L, 100L)),
            3 to (intArrayOf(0, 5, 11) to longArrayOf(-30_000L, 123L, 30_000L)),
            4 to (intArrayOf(2, 4) to longArrayOf(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong())),
            5 to (intArrayOf(6, 7) to longArrayOf(-9_000_000_000L, 9_000_000_000L)),
        )
        commonHelper.writeLucene80Norms(dir, si, entries)
        val kFields = entries.map { (num, _) -> FieldInfo("f$num", num, omitNorms = false, indexOptions = IndexOptions.Docs) }
        val kfi = FieldInfos(kFields)
        val kNorms = Lucene80NormsFormat.read(dir, si, kfi)

        val lDir = copyToLuceneDirectory(dir)
        val aFields = entries.map { (num, _) -> apacheField("f$num", num, omitNorms = false, indexOptions = ApacheIndexOptions.DOCS) }
        val afi = ApacheFieldInfos(aFields.toTypedArray())
        val asi = apacheSegmentInfo(lDir, si.id, maxDoc)
        val aRead = ApacheSegmentReadState(lDir, asi, afi, IOContext.READONCE)
        ApacheLucene80NormsFormat().normsProducer(aRead).use { aProducer: ApacheNormsProducer ->
            aProducer.checkIntegrity()
            for ((num, _) in entries) {
                val aVals = aProducer.getNorms(afi.fieldInfo(num))
                val kVals = kNorms[num]!!
                var i = 0
                while (true) {
                    val doc = aVals.nextDoc()
                    if (doc == APACHE_NO_MORE_DOCS) break
                    assertEquals(doc, kVals.docs[i])
                    assertEquals(aVals.longValue(), kVals.values[i])
                    i++
                }
                assertEquals(i, kVals.docs.size)
            }
        }
    }

    @Test
    fun points60And86ParityAgainstLuceneReaders() {
        val id = ByteArray(16) { (it + 21).toByte() }
        // Lucene86 (.kdm/.kdi/.kdd)
        run {
            val dir86 = ByteArrayDirectory()
            val si = kuceneSegment(id, 120, "Lucene87")
            val fi = FieldInfos(listOf(FieldInfo("num", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4)))
            val fp = FieldPoints.fromPairs(0, BkdConfig(1, 1, 4, maxPointsInLeafNode = 16), (0 until 120).map { it to NumericPointUtils.encodeInt(it * 3) })
            commonHelper.writeLucene86Points(dir86, si, listOf(fp))

            val lDir = copyToLuceneDirectory(dir86)
            val afi = ApacheFieldInfos(arrayOf(apacheField("num", 0, pointDimCount = 1, pointIndexDimCount = 1, pointNumBytes = 4)))
            val asi = apacheSegmentInfo(lDir, id, 120)
            val lReader = ApacheLucene86PointsFormat().fieldsReader(ApacheSegmentReadState(lDir, asi, afi, IOContext.READONCE))
            val kReader = Lucene86PointsFormat.open(dir86, si, fi)
            lReader.use { a ->
                kReader.use { k ->
                    a.checkIntegrity()
                    k.checkIntegrity()
                    val aPv = a.getValues("num")
                    val kPv = k["num"]!!
                    assertEquals(aPv.size(), kPv.size)
                    assertEquals(aPv.docCount, kPv.docCount)
                    assertContentEquals(aPv.minPackedValue, kPv.minPackedValue)
                    assertContentEquals(aPv.maxPackedValue, kPv.maxPackedValue)
                    assertContentEquals(collectAll(aPv).toIntArray(), collectAll(kPv).toIntArray())
                }
            }
        }

        // Lucene60 (.dii/.dim)
        run {
            val dir60 = ByteArrayDirectory()
            val si = kuceneSegment(id, 6, "Lucene84")
            val fi = FieldInfos(listOf(FieldInfo("p", 0, pointDimensionCount = 1, pointIndexDimensionCount = 1, pointNumBytes = 4)))
            commonHelper.writeLucene60SingleLeafPoints(dir60, si, 0, 4, intArrayOf(0, 2, 4, 5), listOf(10, 20, 30, 40).map { NumericPointUtils.encodeInt(it) })

            val lDir = copyToLuceneDirectory(dir60)
            val afi = ApacheFieldInfos(arrayOf(apacheField("p", 0, pointDimCount = 1, pointIndexDimCount = 1, pointNumBytes = 4)))
            val asi = apacheSegmentInfo(lDir, id, 6)
            val lReader = ApacheLucene60PointsFormat().fieldsReader(ApacheSegmentReadState(lDir, asi, afi, IOContext.READONCE))
            val kReader = Lucene60PointsFormat.open(dir60, si, fi)
            lReader.use { a ->
                kReader.use { k ->
                    a.checkIntegrity()
                    k.checkIntegrity()
                    val aPv = a.getValues("p")
                    val kPv = k["p"]!!
                    assertEquals(aPv.size(), kPv.size)
                    assertEquals(aPv.docCount, kPv.docCount)
                    assertContentEquals(collectAll(aPv).toIntArray(), collectAll(kPv).toIntArray())
                }
            }
        }
    }

    @Test
    fun blockTree40AndPostings50And84ParityAgainstLucene() {
        for (codecName in listOf("Lucene80", "Lucene84")) {
            val is84 = codecName == "Lucene84"
            val dir = ByteArrayDirectory()
            val maxDoc = 140
            val si = kuceneSegment(ByteArray(16) { (it + 31).toByte() }, maxDoc, codecName)
            val kField = FieldInfo("body", 0, omitNorms = false, indexOptions = IndexOptions.DocsAndFreqsAndPositionsAndOffsets, storePayloads = true)
            val kfi = FieldInfos(listOf(kField))
            val specs = listOf(
                Lucene8xReadersCommonTest.SimpleTermSpec("apple", listOf(Triple(2, 1, listOf(intArrayOf(1, 0, 5, 7))))),
                Lucene8xReadersCommonTest.SimpleTermSpec("banana", listOf(Triple(9, 1, listOf(intArrayOf(0, 0, 6, 8))))),
                Lucene8xReadersCommonTest.SimpleTermSpec(
                    "multi",
                    (0 until 135).map { d -> Triple(d, 2, listOf(intArrayOf(d * 3, d * 8, d * 8 + 4, 1), intArrayOf(d * 3 + 1, d * 8 + 5, d * 8 + 9, 2))) },
                ),
            )
            commonHelper.writeMinimalLucene8xInverted(dir, si, kField, specs, isLucene84 = is84)

            val lDir = copyToLuceneDirectory(dir)
            val aField = apacheField(
                name = "body",
                number = 0,
                omitNorms = false,
                indexOptions = ApacheIndexOptions.DOCS_AND_FREQS_AND_POSITIONS_AND_OFFSETS,
                storePayloads = true,
            )
            val afi = ApacheFieldInfos(arrayOf(aField))
            val asi = apacheSegmentInfo(lDir, si.id, maxDoc)
            val segSuffix = if (is84) "Lucene84_0" else "Lucene50_0"
            val aPostings = if (is84) {
                org.apache.lucene.backward_codecs.lucene84.Lucene84PostingsReader(ApacheSegmentReadState(lDir, asi, afi, IOContext.READONCE, segSuffix))
            } else {
                org.apache.lucene.backward_codecs.lucene50.Lucene50PostingsReader(ApacheSegmentReadState(lDir, asi, afi, IOContext.READONCE, segSuffix))
            }
            val aProducer = org.apache.lucene.backward_codecs.lucene40.blocktree.Lucene40BlockTreeTermsReader(
                aPostings,
                ApacheSegmentReadState(lDir, asi, afi, IOContext.READONCE, segSuffix),
            )

            aProducer.use { apacheTermsProducer ->
                apacheTermsProducer.checkIntegrity()
                Lucene8xTerms.open(dir, si, kfi).use { kLookup ->
                    val aTerms = apacheTermsProducer.terms("body")!!
                    val kTerms = kLookup.storeTerms(kField)!!
                    assertEquals(aTerms.size(), kTerms.size())
                    assertEquals(aTerms.docCount, kTerms.docCount())
                    assertEquals(aTerms.sumTotalTermFreq, kTerms.sumTotalTermFreq())
                    assertEquals(aTerms.sumDocFreq, kTerms.sumDocFreq())

                    val aTe = aTerms.iterator()
                    val kTe = kTerms.iterator()
                    while (true) {
                        val aB = aTe.next()
                        val kS = kTe.next()
                        if (aB == null) {
                            assertEquals(null, kS)
                            break
                        }
                        assertEquals(aB.utf8ToString(), kS)
                        assertEquals(aTe.docFreq(), kTe.docFreq())
                        assertEquals(aTe.totalTermFreq(), kTe.totalTermFreq())

                        val aPe = aTe.postings(null, org.apache.lucene.index.PostingsEnum.ALL.toInt())
                        val kPe = kTe.postings(PostingsEnum.ALL)
                        while (true) {
                            val ad = aPe.nextDoc()
                            val kd = kPe.nextDoc()
                            assertEquals(ad, kd)
                            if (ad == APACHE_NO_MORE_DOCS) break
                            val freq = aPe.freq()
                            assertEquals(freq, kPe.freq())
                            repeat(freq) {
                                assertEquals(aPe.nextPosition(), kPe.nextPosition())
                                assertEquals(aPe.startOffset(), kPe.startOffset())
                                assertEquals(aPe.endOffset(), kPe.endOffset())
                                assertContentEquals(aPe.payload?.copyBytes(), kPe.payload())
                            }
                        }
                    }

                    assertEquals(SeekStatus.NOT_FOUND, kTe.seekCeil("ba"))
                    assertEquals("banana", kTe.term())
                    val kHit = kLookup.lookup(kField, "multi".encodeToByteArray())
                    assertNotNull(kHit)
                    assertEquals(135, kHit.docFreq)
                }
            }
        }
    }

    private fun ApacheBytesRef.copyBytes(): ByteArray = bytes.copyOfRange(offset, offset + length)

    private fun collectAll(pv: ApachePointValues): List<Int> {
        val docs = ArrayList<Int>()
        pv.intersect(object : ApachePointValues.IntersectVisitor {
            override fun visit(docID: Int) { docs += docID }
            override fun visit(docID: Int, packedValue: ByteArray) { docs += docID }
            override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray) =
                ApachePointValues.Relation.CELL_CROSSES_QUERY
        })
        return docs.sorted()
    }

    private fun collectAll(pv: com.oddlyclever.kucene.compat.lucene.PointValues): List<Int> {
        val docs = ArrayList<Int>()
        pv.intersect(object : PointIntersectVisitor {
            override fun visit(docId: Int) { docs += docId }
            override fun visit(docId: Int, packedValue: ByteArray) { docs += docId }
            override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray) =
                PointRelation.CellCrossesQuery
        })
        return docs.sorted()
    }

    private fun mapNumeric(values: Map<Int, Long>): ApacheNumericDocValues {
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : ApacheNumericDocValues() {
            var idx = -1
            override fun docID() = if (idx < 0) -1 else if (idx >= sortedDocs.size) APACHE_NO_MORE_DOCS else sortedDocs[idx]
            override fun nextDoc() = run { idx++; docID() }
            override fun advance(target: Int): Int {
                while (nextDoc() < target) {}
                return docID()
            }
            override fun advanceExact(target: Int) = error("unused")
            override fun cost() = sortedDocs.size.toLong()
            override fun longValue() = values.getValue(sortedDocs[idx])
        }
    }

    private fun mapBinary(values: Map<Int, ByteArray>): ApacheBinaryDocValues {
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : ApacheBinaryDocValues() {
            var idx = -1
            override fun docID() = if (idx < 0) -1 else if (idx >= sortedDocs.size) APACHE_NO_MORE_DOCS else sortedDocs[idx]
            override fun nextDoc() = run { idx++; docID() }
            override fun advance(target: Int): Int {
                while (nextDoc() < target) {}
                return docID()
            }
            override fun advanceExact(target: Int) = error("unused")
            override fun cost() = sortedDocs.size.toLong()
            override fun binaryValue() = ApacheBytesRef(values.getValue(sortedDocs[idx]))
        }
    }

    private fun listSorted(values: Map<Int, ByteArray>, vocab: List<ByteArray>): ApacheSortedDocValues {
        val sortedVocab = vocab.sortedWith(::cmpUnsigned)
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : ApacheSortedDocValues() {
            var idx = -1
            override fun docID() = if (idx < 0) -1 else if (idx >= sortedDocs.size) APACHE_NO_MORE_DOCS else sortedDocs[idx]
            override fun nextDoc() = run { idx++; docID() }
            override fun advance(target: Int): Int {
                while (nextDoc() < target) {}
                return docID()
            }
            override fun advanceExact(target: Int) = error("unused")
            override fun cost() = sortedDocs.size.toLong()
            override fun ordValue(): Int {
                val target = values.getValue(sortedDocs[idx])
                return sortedVocab.indexOfFirst { it.contentEquals(target) }
            }
            override fun lookupOrd(ord: Int) = ApacheBytesRef(sortedVocab[ord])
            override fun getValueCount() = sortedVocab.size
        }
    }

    private fun mapSortedSet(values: Map<Int, List<ByteArray>>, sortedVocab: List<ByteArray>): ApacheSortedSetDocValues {
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : ApacheSortedSetDocValues() {
            var idx = -1
            var ords = LongArray(0)
            var oIdx = 0
            override fun docID() = if (idx < 0) -1 else if (idx >= sortedDocs.size) APACHE_NO_MORE_DOCS else sortedDocs[idx]
            override fun nextDoc(): Int {
                idx++
                oIdx = 0
                if (idx < sortedDocs.size) {
                    val list = values.getValue(sortedDocs[idx]).sortedWith(::cmpUnsigned)
                    ords = list.map { b -> sortedVocab.indexOfFirst { it.contentEquals(b) }.toLong() }.toLongArray()
                }
                return docID()
            }
            override fun advance(target: Int): Int {
                while (nextDoc() < target) {}
                return docID()
            }
            override fun advanceExact(target: Int) = error("unused")
            override fun cost() = sortedDocs.size.toLong()
            override fun nextOrd() = ords[oIdx++]
            override fun docValueCount() = ords.size
            override fun lookupOrd(ord: Long) = ApacheBytesRef(sortedVocab[ord.toInt()])
            override fun getValueCount() = sortedVocab.size.toLong()
        }
    }

    private fun mapSortedNumeric(values: Map<Int, LongArray>): ApacheSortedNumericDocValues {
        val sortedDocs = values.keys.sorted().toIntArray()
        return object : ApacheSortedNumericDocValues() {
            var idx = -1
            var vIdx = 0
            var cur = LongArray(0)
            override fun docID() = if (idx < 0) -1 else if (idx >= sortedDocs.size) APACHE_NO_MORE_DOCS else sortedDocs[idx]
            override fun nextDoc(): Int {
                idx++
                vIdx = 0
                if (idx < sortedDocs.size) cur = values.getValue(sortedDocs[idx]).sortedArray()
                return docID()
            }
            override fun advance(target: Int): Int {
                while (nextDoc() < target) {}
                return docID()
            }
            override fun advanceExact(target: Int) = error("unused")
            override fun cost() = sortedDocs.size.toLong()
            override fun nextValue() = cur[vIdx++]
            override fun docValueCount() = cur.size
        }
    }

    private fun cmpUnsigned(a: ByteArray, b: ByteArray): Int {
        val n = minOf(a.size, b.size)
        for (i in 0 until n) {
            val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (d != 0) return d
        }
        return a.size - b.size
    }
}
