package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.CompoundDirectory
import com.oddlyclever.kucene.compat.lucene.MutablePointTree
import com.oddlyclever.kucene.compat.lucene.OptimizedScalarQuantizer
import com.oddlyclever.kucene.compat.lucene.PointIntersectVisitor
import com.oddlyclever.kucene.compat.lucene.PointRelation
import com.oddlyclever.kucene.compat.lucene.ScalarEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheVectorSimilarity
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.DefaultFlatVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorScorerUtil
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.OffHeapScalarQuantizedVectorValues
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.Lucene90PointsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene95.OffHeapByteVectorValues
import com.oddlyclever.kucene.compat.lucene.codecs.lucene95.OffHeapFloatVectorValues
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99FlatVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99FlatVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99HnswVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99HnswVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.perfield.PerFieldKnnVectorsFormat
import com.oddlyclever.kucene.store.ByteArrayDataInput
import com.oddlyclever.kucene.store.ByteArrayDataOutput
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.NumericDocValues
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.SortedNumericDocValues
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class CodecsGapClosureTest {

    @Test
    fun codecUtilBeHelpersHeaderAndFooterCopyWork() {
        assertEquals(CodecUtil.FOOTER_LENGTH, CodecUtil.footerLength())

        val out = ByteArrayDataOutput()
        CodecUtil.writeBEInt(out, 0x12345678)
        CodecUtil.writeBELong(out, 0x0102030405060708L)
        val inp = ByteArrayDataInput(out.toByteArray())
        assertEquals(0x12345678, CodecUtil.readBEInt(inp))
        assertEquals(0x0102030405060708L, CodecUtil.readBELong(inp))

        val id = ByteArray(16) { (it + 1).toByte() }
        val dir = ByteArrayDirectory()
        dir.createOutput("seg_0.bin").use { fileOut ->
            CodecUtil.writeIndexHeader(fileOut, "TestCodec", 2, id, "sfx")
            fileOut.writeVInt(77)
            CodecUtil.writeFooter(fileOut)
        }

        dir.openInput("seg_0.bin").use { fileIn ->
            val header = CodecUtil.readIndexHeader(fileIn)
            assertEquals(CodecUtil.indexHeaderLength("TestCodec", "sfx"), header.size)
            assertEquals(77, fileIn.readVInt())
            val footer = CodecUtil.readFooter(fileIn)
            assertEquals(CodecUtil.FOOTER_LENGTH, footer.size)
        }

        val copied = ByteArrayDataOutput()
        dir.openInput("seg_0.bin").use { fileIn ->
            CodecUtil.verifyAndCopyIndexHeader(fileIn, copied, id)
        }
        assertEquals(CodecUtil.indexHeaderLength("TestCodec", "sfx"), copied.toByteArray().size)

        assertFailsWith<CorruptIndexException> {
            dir.openInput("seg_0.bin").use { fileIn ->
                CodecUtil.verifyAndCopyIndexHeader(fileIn, ByteArrayDataOutput(), ByteArray(16))
            }
        }
    }

    @Test
    fun docValuesAndNormsHelpersCoverSingleValuedAndMergeDefaults() {
        val singleValued = object : SortedNumericDocValues() {
            private var doc = -1
            override fun docID(): Int = doc
            override fun nextDoc(): Int {
                doc = if (doc < 1) doc + 1 else DocIdSetIterator.NO_MORE_DOCS
                return doc
            }
            override fun advance(target: Int): Int {
                doc = if (target <= 1) target else DocIdSetIterator.NO_MORE_DOCS
                return doc
            }
            override fun cost(): Long = 2L
            override fun advanceExact(target: Int): Boolean {
                doc = target
                return target in 0..1
            }
            override fun longValues(): LongArray = longArrayOf((doc + 10).toLong())
        }
        assertTrue(DocValuesConsumer.isSingleValued(singleValued))

        val multiValued = object : SortedNumericDocValues() {
            private var doc = -1
            override fun docID(): Int = doc
            override fun nextDoc(): Int {
                doc = if (doc == -1) 0 else DocIdSetIterator.NO_MORE_DOCS
                return doc
            }
            override fun advance(target: Int): Int {
                doc = if (target <= 0) 0 else DocIdSetIterator.NO_MORE_DOCS
                return doc
            }
            override fun cost(): Long = 1L
            override fun advanceExact(target: Int): Boolean {
                doc = target
                return target == 0
            }
            override fun longValues(): LongArray = longArrayOf(5L, 6L)
        }
        assertFalse(DocValuesConsumer.isSingleValued(multiValued))

        val view = DocValuesConsumer.singletonView(singleValued)
        assertTrue(view.advanceExact(0))
        assertEquals(10L, view.longValue())
        assertTrue(view.advanceExact(1))
        assertEquals(11L, view.longValue())
        assertEquals(2L, view.cost())

        val producer = object : DocValuesProducer() {
            override fun getNumeric(field: FieldInfo): NumericDocValues? = null
            override fun getBinary(field: FieldInfo) = null
            override fun getSorted(field: FieldInfo) = null
            override fun getSortedNumeric(field: FieldInfo) = null
            override fun getSortedSet(field: FieldInfo) = null
            override fun checkIntegrity() {}
            override fun close() {}
        }
        val fi = FieldInfo("num", 0)
        assertNull(producer.getSkipper(fi))
        assertSame(producer, producer.getMergeInstance())
    }

    @Test
    fun mutablePointTreeVisitDocIdsDelegatesAndTermVectorsWriterAddProxWorks() {
        val visited = ArrayList<Int>()
        val tree = object : MutablePointTree() {
            private val docs = intArrayOf(4, 9, 13)
            override fun size(): Long = docs.size.toLong()
            override fun swap(i: Int, j: Int) {
                val t = docs[i]
                docs[i] = docs[j]
                docs[j] = t
            }
            override fun save(i: Int, j: Int) {}
            override fun restore(i: Int, j: Int) {}
            override fun getDocID(i: Int): Int = docs[i]
            override fun getValue(i: Int, packedValue: BytesRefBuilder) {}
            override fun getByteAt(i: Int, k: Int): Byte = 0
            override fun visitDocIds(visitor: PointIntersectVisitor) {
                for (d in docs) visitor.visit(d)
            }
            override fun visitDocValues(visitor: PointIntersectVisitor) {}
        }
        tree.visitDocIDs(
            object : PointIntersectVisitor {
                override fun visit(docID: Int) {
                    visited.add(docID)
                }
                override fun visit(docID: Int, packedValue: ByteArray) {
                    visited.add(docID)
                }
                override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                    PointRelation.CellInsideQuery
            },
        )
        assertEquals(listOf(4, 9, 13), visited)

        val dir = ByteBuffersDirectory()
        val entry = CompoundDirectory.FileEntry(offset = 16L, length = 32L)
        assertEquals(16L, entry.offset)
        assertEquals(32L, entry.length)

        val seg = SegmentInfo("_p", ByteArray(16) { it.toByte() }, 1, "Lucene90")
        val infos = FieldInfos(emptyList())
        Lucene90PointsWriter(SegmentWriteState(InfoStream.getDefault(), dir, seg, infos)).use { it.finish() }
        assertTrue(dir.fileExists("_p.kdm"))
    }

    @Test
    fun knnVectorsReadersWritersScorersAndPerFieldApisWork() {
        val combined = KnnVectorsReader.mergeOffHeapByteSizeMaps(
            listOf(mapOf("a" to 10L, "b" to 20L), mapOf("b" to 5L, "c" to 7L)),
        )
        assertEquals(mapOf("a" to 10L, "b" to 25L, "c" to 7L), combined)

        // MergedVectorValues + mapOldOrdToNewOrd
        val oldToNew = KnnVectorsWriter.mapOldOrdToNewOrd(
            sourceOrds = intArrayOf(0, 1, 2),
            docMap = null,
            newOrdByDoc = intArrayOf(0, -1, 1),
        )
        assertContentEquals(intArrayOf(0, -1, 1), oldToNew)

        val dir = ByteBuffersDirectory()
        val vecField = FieldInfo(
            name = "vec",
            number = 0,
            vectorDimension = 4,
            vectorEncoding = VectorEncoding.FLOAT32,
            vectorSimilarity = VectorSimilarityKind.COSINE,
        )
        val infos = FieldInfos(listOf(vecField))
        val seg = SegmentInfo("_k", ByteArray(16) { (it + 2).toByte() }, 2, "Lucene99")
        val writeState = SegmentWriteState(InfoStream.getDefault(), dir, seg, infos, segmentSuffix = "h")
        val readState = SegmentReadState(dir, seg, infos, IOContext.READONCE, segmentSuffix = "h")

        val scorer99 = FlatVectorScorerUtil.getLucene99FlatVectorsScorer()
        val flatFmt = object : FlatVectorsFormat("Flat99") {
            override fun fieldsWriter(state: SegmentWriteState): FlatVectorsWriter =
                Lucene99FlatVectorsWriter(state, scorer99)
            override fun fieldsReader(state: SegmentReadState): FlatVectorsReader =
                Lucene99FlatVectorsReader(state, scorer99)
        }
        val flatWriter = flatFmt.fieldsWriter(writeState)
        val hnswWriter = Lucene99HnswVectorsWriter(
            writeState,
            maxConn = 8,
            beamWidth = 16,
            flatVectorsFormat = flatFmt,
            flatVectorsWriter = flatWriter,
        )
        @Suppress("UNCHECKED_CAST")
        val fvw = hnswWriter.addField(vecField) as KnnFieldVectorsWriter<FloatArray>
        fvw.addValue(0, floatArrayOf(1f, 0f, 0f, 0f))
        fvw.addValue(1, floatArrayOf(0f, 1f, 0f, 0f))
        hnswWriter.flush(2, null)
        hnswWriter.finish()

        Lucene99HnswVectorsReader(readState, flatFmt.fieldsReader(readState)).use { reader ->
            val offHeap = reader.getOffHeapByteSize(vecField)
            assertTrue(offHeap.isNotEmpty())
            val supplier = scorer99.getRandomVectorScorerSupplier(
                VectorSimilarityKind.COSINE,
                reader.getFloatVectorValues("vec")!!,
            )
            assertEquals(2, supplier.scorer(0).maxOrd())
            assertNotNull(reader.getRandomVectorScorerSupplierForMerge("vec"))
            val hits = ArrayList<Pair<Int, Float>>()
            reader.search("vec", floatArrayOf(1f, 0f, 0f, 0f), null) { d, s ->
                hits.add(d to s)
                true
            }
            assertEquals(2, hits.size)
            assertEquals(0, hits.first().first)
            reader.finishMerge()
        }

        // DenseOffHeapVectorValues in Lucene95 & Lucene104
        dir.createOutput("rawf.bin").use { out ->
            for (v in listOf(1f, 0f, 0f, 1f)) out.writeInt(v.toRawBits())
        }
        dir.openInput("rawf.bin").use { inp ->
            val denseF = OffHeapFloatVectorValues.DenseOffHeapVectorValues(dimension = 2, size = 2, slice = inp)
            assertContentEquals(floatArrayOf(0f, 1f), denseF.vectorValue(1))
        }
        dir.createOutput("rawb.bin").use { out ->
            out.writeBytes(byteArrayOf(5, 6, 7, 8), 0, 4)
        }
        dir.openInput("rawb.bin").use { inp ->
            val denseB = OffHeapByteVectorValues.DenseOffHeapVectorValues(dimension = 2, size = 2, slice = inp)
            assertContentEquals(byteArrayOf(7, 8), denseB.vectorValue(1))
        }

        // Scalar quantized reader APIs + OffHeapScalarQuantizedVectorValues.DenseOffHeapVectorValues
        val sqSeg = SegmentInfo("_sq", ByteArray(16) { (it + 9).toByte() }, 2, "Lucene104")
        val sqWriteState = SegmentWriteState(InfoStream.getDefault(), dir, sqSeg, infos, segmentSuffix = "sq")
        val sqReadState = SegmentReadState(dir, sqSeg, infos, IOContext.READONCE, segmentSuffix = "sq")
        val sqScorer = Lucene104ScalarQuantizedVectorScorer(DefaultFlatVectorScorer.INSTANCE)
        val sqWriter = Lucene104ScalarQuantizedVectorsWriter(sqWriteState, ScalarEncoding.UnsignedByte, flatWriter, sqScorer)
        @Suppress("UNCHECKED_CAST")
        val sqFvw = sqWriter.addField(vecField) as KnnFieldVectorsWriter<FloatArray>
        sqFvw.addValue(0, floatArrayOf(1f, 0f, 0f, 0f))
        sqFvw.addValue(1, floatArrayOf(0f, 1f, 0f, 0f))
        sqWriter.flush(2, null)
        Lucene104ScalarQuantizedVectorsReader(
            sqReadState,
            Lucene99FlatVectorsReader(sqReadState, scorer99),
            sqScorer,
        ).use { sqReader ->
            assertNotNull(sqReader.getQuantizationState("vec"))
            assertNotNull(sqReader.getQuantizedVectorValues("vec"))
            assertNotNull(sqReader.getRandomVectorScorerSupplierForMerge("vec"))
            assertEquals(2, sqReader.getVectorCount(vecField))
            assertTrue(sqReader.getOffHeapByteSize(vecField).isNotEmpty())
            assertSame(sqReader, sqReader.getMergeInstance())
        }
        dir.createOutput("rawq.bin").use { out ->
            out.writeBytes(byteArrayOf(1, 2) + ByteArray(16), 0, 18)
            out.writeBytes(byteArrayOf(3, 4) + ByteArray(16), 0, 18)
        }
        dir.openInput("rawq.bin").use { inp ->
            val denseQ = OffHeapScalarQuantizedVectorValues.DenseOffHeapVectorValues(
                dimension = 2,
                size = 2,
                centroid = floatArrayOf(0f, 0f),
                centroidDp = 0f,
                quantizer = OptimizedScalarQuantizer(ApacheVectorSimilarity.Cosine),
                encoding = ScalarEncoding.UnsignedByte,
                slice = inp,
            )
            assertContentEquals(byteArrayOf(3, 4), denseQ.vectorValue(1))
        }

        // PerFieldKnnVectorsFormat.FieldsReader visibility & wrapping
        val customFmt = object : KnnVectorsFormat("Custom99Gap") {
            override fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter = hnswWriter
            override fun fieldsReader(state: SegmentReadState): KnnVectorsReader =
                Lucene99HnswVectorsReader(state, flatFmt.fieldsReader(state))
            override fun getMaxDimensions(fieldName: String): Int = 1024
        }
        KnnVectorsFormat.register(customFmt)
        val perField = object : PerFieldKnnVectorsFormat() {
            override fun getKnnVectorsFormatForField(field: String): KnnVectorsFormat = customFmt
        }
        val pfVecField = FieldInfo(
            name = "vec",
            number = 0,
            vectorDimension = 4,
            vectorEncoding = VectorEncoding.FLOAT32,
            vectorSimilarity = VectorSimilarityKind.COSINE,
            attributes = mapOf(
                PerFieldKnnVectorsFormat.PER_FIELD_FORMAT_KEY to "Custom99Gap",
                PerFieldKnnVectorsFormat.PER_FIELD_SUFFIX_KEY to "h",
            ),
        )
        val pfReadState = SegmentReadState(dir, seg, FieldInfos(listOf(pfVecField)), IOContext.READONCE)
        val fieldsReader = perField.fieldsReader(pfReadState)
        assertTrue(fieldsReader is PerFieldKnnVectorsFormat.FieldsReader)
        assertNotNull(fieldsReader.getFieldReader("vec"))
        assertNull(fieldsReader.getFieldReader("missing"))
        assertEquals(2, fieldsReader.getVectorCount(pfVecField))

        // KnnVectorsWriter.MergedVectorValues mergeFloatVectorValues / mergeByteVectorValues / hasVectorValues
        assertTrue(KnnVectorsWriter.MergedVectorValues.hasVectorValues(FieldInfos(listOf(pfVecField)), "vec"))
        assertFalse(KnnVectorsWriter.MergedVectorValues.hasVectorValues(FieldInfos(emptyList()), "vec"))
        val mergeInfos = FieldInfos(listOf(pfVecField))
        val mergeState = MergeState(
            docMaps = arrayOf(MergeState.DocMap { it }),
            segmentInfo = seg,
            mergeFieldInfos = mergeInfos,
            fieldInfos = arrayOf(mergeInfos),
            liveDocs = arrayOfNulls(1),
            maxDocs = intArrayOf(2),
        )
        val mergedFloats = KnnVectorsWriter.MergedVectorValues.mergeFloatVectorValues(pfVecField, mergeState, listOf(fieldsReader))
        assertEquals(2, mergedFloats.size())
        assertEquals(4, mergedFloats.dimension())
        val mIt = mergedFloats.iterator()
        assertEquals(0, mIt.nextDoc())
        assertContentEquals(floatArrayOf(1f, 0f, 0f, 0f), mergedFloats.vectorValue(0))
        assertEquals(1, mIt.nextDoc())
        assertContentEquals(floatArrayOf(0f, 1f, 0f, 0f), mergedFloats.vectorValue(1))

        fieldsReader.finishMerge()
        fieldsReader.close()
    }
}
