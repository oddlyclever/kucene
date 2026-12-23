package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.codecs.compressing.CompressionMode
import com.oddlyclever.kucene.compat.lucene.codecs.compressing.MatchingReaders
import com.oddlyclever.kucene.compat.lucene.codecs.perfield.PerFieldDocValuesFormat
import com.oddlyclever.kucene.compat.lucene.codecs.perfield.PerFieldKnnVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.perfield.PerFieldPostingsFormat
import com.oddlyclever.kucene.store.ByteBuffersDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.BinaryDocValues
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocValuesType
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.Fields
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.IndexOptions
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.SortedDocValues
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.SortedSetDocValues
import com.oddlyclever.kucene.store.index.StoredFields
import com.oddlyclever.kucene.store.index.TermVectors
import com.oddlyclever.kucene.store.index.Terms
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CodecsAndCompressingTest {

    @Test
    fun compressionModesRoundTripAndSlice() {
        val sample = (
            "apache lucene compressing codec test payload repeated repeated repeated " +
                "0123456789abcdef 0123456789abcdef end-marker"
            ).encodeToByteArray()

        for (mode in listOf(
            CompressionMode.FAST,
            CompressionMode.FAST_DECOMPRESSION,
            CompressionMode.HIGH_COMPRESSION,
        )) {
            val compressor = mode.newCompressor()
            val out = ByteBuffersDataOutput()
            compressor.compress(ByteBuffersDataInput(listOf(sample)), out)
            compressor.close()

            val encoded = out.toArrayCopy()
            val decompressor = mode.newDecompressor().clone()
            val full = decompressor.decompressSlice(ByteBuffersDataInput(listOf(encoded)), sample.size)
            assertContentEquals(sample, full.bytes.copyOfRange(full.offset, full.offset + full.length))

            val sub = BytesRefBuilder()
            decompressor.decompress(
                ByteBuffersDataInput(listOf(encoded)),
                sample.size,
                offset = 7,
                length = 18,
                bytes = sub,
            )
            assertEquals(18, sub.length())
            assertContentEquals(
                sample.copyOfRange(7, 25),
                sub.bytes().copyOfRange(0, sub.length()),
            )

            // Empty payload round-trip
            val emptyOut = ByteBuffersDataOutput()
            mode.newCompressor().use { it.compress(ByteArray(0), 0, 0, emptyOut) }
            val emptyDecoded = mode.newDecompressor()
                .decompressSlice(ByteBuffersDataInput(listOf(emptyOut.toArrayCopy())), 0)
            assertEquals(0, emptyDecoded.length)
        }
    }

    @Test
    fun blockTermStateCopiesAndClones() {
        val state = BlockTermState.create().apply {
            ord = 42L
            docFreq = 19
            totalTermFreq = 87L
            termBlockOrd = 5
            blockFilePointer = 4096L
        }
        val cloned = state.clone()
        assertEquals(42L, cloned.ord)
        assertEquals(19, cloned.docFreq)
        assertEquals(87L, cloned.totalTermFreq)
        assertEquals(5, cloned.termBlockOrd)
        assertEquals(4096L, cloned.blockFilePointer)
    }

    @Test
    fun multiLevelSkipListWritesAndSkipsToTarget() {
        val dir = ByteBuffersDirectory()
        val docs = IntArray(40) { (it + 1) * 5 } // 5, 10, ..., 200
        val lastWrittenPerLevel = IntArray(4)
        val writer = object : MultiLevelSkipListWriter(
            skipInterval = 4,
            skipMultiplier = 2,
            maxSkipLevels = 4,
            df = docs.size,
        ) {
            private var pendingDoc = 0

            fun record(index1Based: Int, docId: Int) {
                if (index1Based % 4 == 0) {
                    pendingDoc = docId
                    bufferSkip(index1Based)
                }
            }

            override fun resetSkip() {
                super.resetSkip()
                lastWrittenPerLevel.fill(0)
            }

            fun begin() = resetSkip()

            override fun writeSkipData(level: Int, skipBuffer: DataOutput) {
                val delta = pendingDoc - lastWrittenPerLevel[level]
                skipBuffer.writeVInt(delta)
                lastWrittenPerLevel[level] = pendingDoc
            }
        }
        writer.begin()
        for (i in docs.indices) {
            writer.record(i + 1, docs[i])
        }
        val ptr: Long
        dir.createOutput("_0.skp", IOContext.DEFAULT).use { out ->
            out.writeVInt(99)
            ptr = writer.writeSkip(out)
        }

        val lastDocs = IntArray(4)
        dir.openInput("_0.skp", IOContext.READONCE).use { inp ->
            val reader = object : MultiLevelSkipListReader(
                skipStreamInput = inp,
                maxNumberOfSkipLevels = 4,
                skipIntervalVal = 4,
                skipMultiplier = 2,
            ) {
                override fun readSkipData(level: Int, skipStream: IndexInput): Int {
                    val delta = skipStream.readVInt()
                    return delta
                }

                override fun setLastSkipData(level: Int) {
                    super.setLastSkipData(level)
                    lastDocs[level] = skipDoc[level]
                }
            }
            reader.init(ptr, docs.size)
            val skipped = reader.skipTo(137)
            assertTrue(reader.getDoc() < 137)
            assertTrue(reader.getDoc() >= 100)
            assertTrue(skipped >= 0)
            reader.close()
        }
    }

    @Test
    fun perFieldFormatsRouteByFieldNameAndSuffixedSegments() {
        val writtenSuffixes = LinkedHashMap<String, String>()
        val f1 = FieldInfo("title", 0, indexOptions = IndexOptions.DOCS, docValuesType = DocValuesType.NUMERIC)
        val f2 = FieldInfo("body", 1, indexOptions = IndexOptions.DOCS, docValuesType = DocValuesType.SORTED)
        val v1 = FieldInfo("vec_a", 0, vectorDimension = 4, vectorEncoding = VectorEncoding.FLOAT32)
        val v2 = FieldInfo("vec_b", 1, vectorDimension = 2, vectorEncoding = VectorEncoding.BYTE)
        val allInfos = FieldInfos(listOf(f1, f2, v1, v2))
        val segInfo = SegmentInfo("_0", ByteArray(16) { it.toByte() }, 3, "TestCodec")
        val dir = ByteBuffersDirectory()

        fun dummyPostingsFormat(fmtName: String): PostingsFormat = object : PostingsFormat(fmtName) {
            override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer {
                writtenSuffixes["pf:$fmtName"] = state.segmentSuffix
                return object : FieldsConsumer() {
                    override fun write(fields: Fields, norms: NormsProducer?) {}
                    override fun close() {}
                }
            }

            override fun fieldsProducer(state: SegmentReadState): FieldsProducer =
                object : FieldsProducer() {
                    override fun iterator(): Iterator<String> = emptyList<String>().iterator()
                    override fun terms(field: String): Terms? = null
                    override fun size(): Int = 0
                    override fun checkIntegrity() {}
                    override fun close() {}
                }
        }

        val pfA = dummyPostingsFormat("PfA")
        val pfB = dummyPostingsFormat("PfB")
        val perFieldPf = object : PerFieldPostingsFormat() {
            override fun getPostingsFormatForField(field: String): PostingsFormat =
                if (field == "title") pfA else pfB
        }
        val emptyFields = object : Fields() {
            override fun iterator(): Iterator<String> = listOf("title", "body").iterator()
            override fun terms(field: String): Terms? = null
            override fun size(): Int = 2
        }
        perFieldPf.fieldsConsumer(
            SegmentWriteState(InfoStream.getDefault(), dir, segInfo, allInfos, segmentSuffix = "outer"),
        ).use {
            it.write(emptyFields, null)
        }
        assertEquals("outer_PfA_0", writtenSuffixes["pf:PfA"])
        assertEquals("outer_PfB_1", writtenSuffixes["pf:PfB"])
        assertEquals("PfA_0", PerFieldPostingsFormat.getSuffix("PfA", "0"))
        assertEquals("outer_PfA_0", PerFieldPostingsFormat.getFullSegmentSuffix("outer", "PfA_0"))

        val dvA = object : DocValuesFormat("DvA") {
            override fun fieldsConsumer(state: SegmentWriteState): DocValuesConsumer {
                writtenSuffixes["dv:DvA"] = state.segmentSuffix
                return object : DocValuesConsumer() {
                    override fun addNumericField(field: FieldInfo, valuesProducer: DocValuesProducer) {}
                    override fun addBinaryField(field: FieldInfo, valuesProducer: DocValuesProducer) {}
                    override fun addSortedField(field: FieldInfo, valuesProducer: DocValuesProducer) {}
                    override fun addSortedNumericField(field: FieldInfo, valuesProducer: DocValuesProducer) {}
                    override fun addSortedSetField(field: FieldInfo, valuesProducer: DocValuesProducer) {}
                    override fun close() {}
                }
            }

            override fun fieldsProducer(state: SegmentReadState): DocValuesProducer = EmptyDocValues
        }
        val perFieldDv = object : PerFieldDocValuesFormat() {
            override fun getDocValuesFormatForField(field: String): DocValuesFormat = dvA
        }
        perFieldDv.fieldsConsumer(SegmentWriteState(InfoStream.getDefault(), dir, segInfo, allInfos)).use { consumer ->
            consumer.addNumericField(f1, EmptyDocValues)
            consumer.addSortedField(f2, EmptyDocValues)
        }
        assertEquals("DvA_0", writtenSuffixes["dv:DvA"])

        val flushedVectors = ArrayList<Pair<String, Int>>()
        val knnFmt = object : KnnVectorsFormat("TestKnn") {
            override fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter =
                object : BufferingKnnVectorsWriter(state) {
                    override fun writeField(fieldInfo: FieldInfo, floatVectorValues: FloatVectorValues) {
                        flushedVectors += fieldInfo.name to floatVectorValues.size()
                    }

                    override fun writeField(fieldInfo: FieldInfo, byteVectorValues: ByteVectorValues) {
                        flushedVectors += fieldInfo.name to byteVectorValues.size()
                    }
                }

            override fun fieldsReader(state: SegmentReadState): KnnVectorsReader =
                object : KnnVectorsReader() {
                    override fun checkIntegrity() {}
                    override fun getFloatVectorValues(field: String): FloatVectorValues? = null
                    override fun getByteVectorValues(field: String): ByteVectorValues? = null
                    override fun close() {}
                }

            override fun getMaxDimensions(fieldName: String): Int = 1024
        }
        val perFieldKnn = object : PerFieldKnnVectorsFormat() {
            override fun getKnnVectorsFormatForField(field: String): KnnVectorsFormat = knnFmt
        }
        perFieldKnn.fieldsWriter(SegmentWriteState(InfoStream.getDefault(), dir, segInfo, allInfos)).use { writer ->
            @Suppress("UNCHECKED_CAST")
            val fw = writer.addField(v1) as KnnFieldVectorsWriter<FloatArray>
            fw.addValue(0, floatArrayOf(1f, 0f, 0f, 0f))
            fw.addValue(2, floatArrayOf(0f, 1f, 0f, 0f))
            @Suppress("UNCHECKED_CAST")
            val bw = writer.addField(v2) as KnnFieldVectorsWriter<ByteArray>
            bw.addValue(1, byteArrayOf(3, 4))
            writer.flush(3, null)
            writer.finish()
        }
        assertEquals(listOf("vec_a" to 2, "vec_b" to 1), flushedVectors)
    }

    @Test
    fun matchingReadersDetectsCompatibleAndIncompatibleSchemas() {
        val merged = FieldInfos(
            listOf(
                FieldInfo("a", 0, IndexOptions.DOCS),
                FieldInfo("b", 1, IndexOptions.DOCS),
            ),
        )
        val same = FieldInfos(
            listOf(
                FieldInfo("a", 0, IndexOptions.DOCS),
                FieldInfo("b", 1, IndexOptions.DOCS),
            ),
        )
        val swapped = FieldInfos(
            listOf(
                FieldInfo("b", 0, IndexOptions.DOCS),
                FieldInfo("a", 1, IndexOptions.DOCS),
            ),
        )
        val segInfo = SegmentInfo("_0", ByteArray(16) { 1 }, 2, "TestCodec")
        val mergeState = MergeState(
            docMaps = arrayOf(MergeState.DocMap { it }, MergeState.DocMap { it }),
            segmentInfo = segInfo,
            mergeFieldInfos = merged,
            fieldInfos = arrayOf(same, swapped),
            liveDocs = arrayOf(null, null),
            maxDocs = intArrayOf(2, 2),
        )
        val mr = MatchingReaders(mergeState)
        assertTrue(mr.matchingReaders[0])
        assertFalse(mr.matchingReaders[1])
        assertEquals(1, mr.count)
    }

    @Test
    fun codecSpiRegistersAndFilterCodecDelegates() {
        val stubCodec = object : Codec("KuceneStubTestCodec") {
            override fun postingsFormat(): PostingsFormat = object : PostingsFormat("StubPF") {
                override fun fieldsConsumer(state: SegmentWriteState): FieldsConsumer =
                    object : FieldsConsumer() {
                        override fun write(fields: Fields, norms: NormsProducer?) {}
                        override fun close() {}
                    }
                override fun fieldsProducer(state: SegmentReadState): FieldsProducer =
                    object : FieldsProducer() {
                        override fun iterator(): Iterator<String> = emptyList<String>().iterator()
                        override fun terms(field: String): Terms? = null
                        override fun size(): Int = 0
                        override fun checkIntegrity() {}
                        override fun close() {}
                    }
            }

            override fun docValuesFormat(): DocValuesFormat = object : DocValuesFormat("StubDV") {
                override fun fieldsConsumer(state: SegmentWriteState): DocValuesConsumer =
                    throw UnsupportedOperationException()
                override fun fieldsProducer(state: SegmentReadState): DocValuesProducer = EmptyDocValues
            }

            override fun storedFieldsFormat(): StoredFieldsFormat = object : StoredFieldsFormat() {
                override fun fieldsReader(
                    directory: com.oddlyclever.kucene.store.Directory,
                    si: SegmentInfo,
                    fn: FieldInfos,
                    context: IOContext,
                ): StoredFields =
                    throw UnsupportedOperationException()
                override fun fieldsWriter(
                    directory: com.oddlyclever.kucene.store.Directory,
                    si: SegmentInfo,
                    context: IOContext,
                ): StoredFieldsWriter = throw UnsupportedOperationException()
            }

            override fun termVectorsFormat(): TermVectorsFormat = object : TermVectorsFormat() {
                override fun vectorsReader(
                    directory: com.oddlyclever.kucene.store.Directory,
                    segmentInfo: SegmentInfo,
                    fieldInfos: FieldInfos,
                    context: IOContext,
                ): TermVectors =
                    throw UnsupportedOperationException()
                override fun vectorsWriter(
                    directory: com.oddlyclever.kucene.store.Directory,
                    segmentInfo: SegmentInfo,
                    context: IOContext,
                ): TermVectorsWriter = throw UnsupportedOperationException()
            }

            override fun fieldInfosFormat(): FieldInfosFormat = object : FieldInfosFormat() {
                override fun read(
                    directory: com.oddlyclever.kucene.store.Directory,
                    segmentInfo: SegmentInfo,
                    segmentSuffix: String,
                    iocontext: IOContext,
                ): FieldInfos = FieldInfos.EMPTY
                override fun write(
                    directory: com.oddlyclever.kucene.store.Directory,
                    segmentInfo: SegmentInfo,
                    segmentSuffix: String,
                    infos: FieldInfos,
                    context: IOContext,
                ) {}
            }

            override fun segmentInfoFormat(): SegmentInfoFormat = object : SegmentInfoFormat() {
                override fun read(
                    directory: com.oddlyclever.kucene.store.Directory,
                    segmentName: String,
                    segmentID: ByteArray,
                    context: IOContext,
                ): SegmentInfo = throw UnsupportedOperationException()
                override fun write(
                    dir: com.oddlyclever.kucene.store.Directory,
                    info: SegmentInfo,
                    ioContext: IOContext,
                ) {}
            }

            override fun normsFormat(): NormsFormat = object : NormsFormat() {
                override fun normsConsumer(state: SegmentWriteState): NormsConsumer =
                    throw UnsupportedOperationException()
                override fun normsProducer(state: SegmentReadState): NormsProducer =
                    throw UnsupportedOperationException()
            }

            override fun liveDocsFormat(): LiveDocsFormat = object : LiveDocsFormat() {
                override fun readLiveDocs(
                    dir: com.oddlyclever.kucene.store.Directory,
                    info: SegmentInfo,
                    delGen: Long,
                    context: IOContext,
                ): Bits = object : Bits {
                    override fun get(index: Int): Boolean = false
                    override val length: Int = 0
                }
                override fun writeLiveDocs(
                    bits: Bits,
                    dir: com.oddlyclever.kucene.store.Directory,
                    info: SegmentInfo,
                    newDelCount: Int,
                    delGen: Long,
                    context: IOContext,
                ) {}
                override fun files(info: SegmentInfo, delGen: Long, files: MutableCollection<String>) {}
            }

            override fun compoundFormat(): CompoundFormat = object : CompoundFormat() {
                override fun getCompoundReader(
                    dir: com.oddlyclever.kucene.store.Directory,
                    si: SegmentInfo,
                ): com.oddlyclever.kucene.store.Directory = dir
                override fun write(
                    dir: com.oddlyclever.kucene.store.Directory,
                    si: SegmentInfo,
                    context: IOContext,
                ) {}
            }

            override fun pointsFormat(): PointsFormat = PointsFormat.EMPTY
            override fun knnVectorsFormat(): KnnVectorsFormat = KnnVectorsFormat.EMPTY
        }

        Codec.register(stubCodec)
        assertTrue("KuceneStubTestCodec" in Codec.availableCodecs())
        assertEquals(stubCodec, Codec.forName("KuceneStubTestCodec"))

        val filtered = object : FilterCodec("FilteredStub", stubCodec) {}
        assertEquals(stubCodec.pointsFormat(), filtered.pointsFormat())
        assertEquals(stubCodec.knnVectorsFormat(), filtered.knnVectorsFormat())
    }

    @Test
    fun competitiveImpactAccumulatorPrunesDominatedPairs() {
        val acc = CompetitiveImpactAccumulator()
        acc.add(5, 3L)
        acc.add(3, 5L)
        acc.add(10, 4L)
        acc.add(4, 200L)
        acc.add(12, 200L)
        val pairs = acc.getCompetitiveFreqNormPairs()
        assertTrue(pairs.all { it.freq >= 4 })
        assertTrue(pairs.zipWithNext().all { (a, b) -> a.freq < b.freq && a.norm.toULong() < b.norm.toULong() })
    }
}

private object EmptyDocValues : DocValuesProducer() {
    override fun getNumeric(field: FieldInfo): NumericDocValues? = null
    override fun getBinary(field: FieldInfo): BinaryDocValues? = null
    override fun getSorted(field: FieldInfo): SortedDocValues? = null
    override fun getSortedNumeric(field: FieldInfo): SortedNumericDocValues? = null
    override fun getSortedSet(field: FieldInfo): SortedSetDocValues? = null
    override fun checkIntegrity() {}
    override fun close() {}
}
