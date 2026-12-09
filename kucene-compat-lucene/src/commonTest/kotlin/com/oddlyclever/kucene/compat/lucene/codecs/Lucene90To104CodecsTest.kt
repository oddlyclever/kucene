package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.OptimizedScalarQuantizer
import com.oddlyclever.kucene.compat.lucene.ScalarEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheVectorSimilarity
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.DefaultFlatVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorScorerUtil
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.PrefetchableFlatVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.ScalarQuantizedVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene104.OffHeapScalarQuantizedVectorValues
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.DeflateWithPresetDictCompressionMode
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.IndexedDISI
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.LZ4WithPresetDictCompressionMode
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.Lucene90PointsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.compressing.FieldsIndexWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.compressing.Lucene90CompressingStoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.compressing.Lucene90CompressingTermVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.lucene95.OffHeapByteVectorValues
import com.oddlyclever.kucene.compat.lucene.codecs.lucene95.OffHeapFloatVectorValues
import com.oddlyclever.kucene.compat.lucene.codecs.lucene95.OrdToDocDISIReaderConfiguration
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99FlatVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99FlatVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99HnswVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.lucene99.Lucene99HnswVectorsWriter
import com.oddlyclever.kucene.store.ByteBuffersDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.ByteBuffersDirectory
import com.oddlyclever.kucene.store.IOContext
import com.oddlyclever.kucene.store.InfoStream
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocsWithFieldSet
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
import com.oddlyclever.kucene.store.index.SegmentInfo
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.StoredFieldVisitor
import com.oddlyclever.kucene.store.index.StoredValue
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class Lucene90To104CodecsTest {

    @Test
    fun presetDictCompressionModesRoundTripFullAndSlices() {
        val sample = (
            "preset dictionary repeated shared prefix repeated shared prefix " +
                "payload block one payload block two payload block three "
            ).repeat(8).encodeToByteArray()

        for (mode in listOf(
            LZ4WithPresetDictCompressionMode(),
            DeflateWithPresetDictCompressionMode(),
        )) {
            val out = ByteBuffersDataOutput()
            mode.newCompressor().use { comp ->
                comp.compress(ByteBuffersDataInput(listOf(sample)), out)
            }
            val encoded = out.toArrayCopy()
            val decomp = mode.newDecompressor().clone()

            val full = decomp.decompressSlice(ByteBuffersDataInput(listOf(encoded)), sample.size)
            assertContentEquals(sample, full.bytes.copyOfRange(full.offset, full.offset + full.length))

            val off = sample.size / 2 + 7
            val sub = BytesRefBuilder()
            decomp.decompress(
                ByteBuffersDataInput(listOf(encoded)),
                sample.size,
                offset = off,
                length = 33,
                bytes = sub,
            )
            assertEquals(33, sub.length())
            assertContentEquals(sample.copyOfRange(off, off + 33), sub.bytes().copyOfRange(0, sub.length()))
        }
    }

    @Test
    fun indexedDisiAndOrdToDocDisiRoundTripDenseAndSparse() {
        val dir = ByteBuffersDirectory()
        val docsSet = DocsWithFieldSet()
        listOf(1, 5, 19, 256, 1024).forEach { docsSet.add(it) }

        dir.createOutput("vec.dat", IOContext.DEFAULT).use { dataOut ->
            dir.createOutput("vec.meta", IOContext.DEFAULT).use { metaOut ->
                OrdToDocDISIReaderConfiguration.writeStoredMeta(
                    directMonotonicBlockShift = 4,
                    outputMeta = metaOut,
                    vectorData = dataOut,
                    count = 5,
                    maxDoc = 2000,
                    docsWithField = docsSet,
                )
            }
        }

        dir.openInput("vec.meta", IOContext.READONCE).use { metaIn ->
            dir.openInput("vec.dat", IOContext.READONCE).use { dataIn ->
                val cfg = OrdToDocDISIReaderConfiguration.fromStoredMeta(metaIn, 5)
                assertEquals(false, cfg.isEmpty())
                assertEquals(false, cfg.isDense())

                val disi = cfg.getIndexedDISI(dataIn)
                val collected = ArrayList<Int>()
                while (true) {
                    val d = disi.nextDoc()
                    if (d == DocIdSetIterator.NO_MORE_DOCS) break
                    collected.add(d)
                }
                assertEquals(listOf(1, 5, 19, 256, 1024), collected)

                val ordToDoc = cfg.getDirectMonotonicReader(dataIn)
                assertEquals(5L, ordToDoc.get(1L))
                assertEquals(1024L, ordToDoc.get(4L))
            }
        }
    }

    @Test
    fun offHeapVectorValuesAndNibblePackingRoundTrip() {
        val dir = ByteBuffersDirectory()
        val docsSet = DocsWithFieldSet().apply {
            add(0)
            add(1)
            add(2)
        }
        val vecs = listOf(
            floatArrayOf(1f, 2f, 3f, 4f),
            floatArrayOf(5f, 6f, 7f, 8f),
            floatArrayOf(9f, 10f, 11f, 12f),
        )
        dir.createOutput("f.dat", IOContext.DEFAULT).use { dataOut ->
            for (v in vecs) {
                for (f in v) dataOut.writeInt(f.toRawBits())
            }
            dir.createOutput("f.meta", IOContext.DEFAULT).use { metaOut ->
                OrdToDocDISIReaderConfiguration.writeStoredMeta(4, metaOut, dataOut, 3, 3, docsSet)
            }
        }
        dir.openInput("f.meta", IOContext.READONCE).use { metaIn ->
            dir.openInput("f.dat", IOContext.READONCE).use { dataIn ->
                val cfg = OrdToDocDISIReaderConfiguration.fromStoredMeta(metaIn, 3)
                val offHeap = OffHeapFloatVectorValues.load(
                    configuration = cfg,
                    vectorEncoding = VectorEncoding.FLOAT32,
                    dimension = 4,
                    vectorDataOffset = 0L,
                    vectorDataLength = 3L * 4L * 4L,
                    vectorData = dataIn,
                )
                assertEquals(3, offHeap.size())
                assertEquals(4, offHeap.dimension())
                assertContentEquals(floatArrayOf(5f, 6f, 7f, 8f), offHeap.vectorValue(1))
            }
        }

        // Verify packNibbles / unpackNibbles
        val unpacked = byteArrayOf(1, 2, 15, 0, 7, 8, 9, 14)
        val packed = ByteArray(4)
        OffHeapScalarQuantizedVectorValues.packNibbles(unpacked, packed)
        val restored = ByteArray(8)
        OffHeapScalarQuantizedVectorValues.unpackNibbles(packed, restored)
        assertContentEquals(unpacked, restored)
    }

    @Test
    fun compressingStoredFieldsAndTermVectorsAndFieldsIndexWriterWork() {
        val dir = ByteBuffersDirectory()
        val fTitle = FieldInfo("title", 0)
        val fBody = FieldInfo("body", 1)
        val fieldInfos = FieldInfos(listOf(fTitle, fBody))
        val segInfo = SegmentInfo(
            name = "_0",
            id = ByteArray(16) { (it + 1).toByte() },
            maxDoc = 2,
            codecName = "Lucene90",
            attributes = mapOf("Lucene90StoredFieldsFormat.mode" to "BEST_SPEED"),
        )

        val sfFmt = Lucene90CompressingStoredFieldsFormat(
            formatName = "Lucene90StoredFieldsFastData",
            compressionMode = LZ4WithPresetDictCompressionMode(),
            chunkSize = 16384,
            maxDocsPerChunk = 128,
            blockShift = 10,
        )
        sfFmt.fieldsWriter(dir, segInfo, IOContext.DEFAULT).use { w ->
            w.startDocument()
            w.writeField(fTitle, StoredValue.Text("hello"))
            w.writeField(fBody, StoredValue.IntVal(42))
            w.finishDocument()

            w.startDocument()
            w.writeField(fTitle, StoredValue.Text("world"))
            w.finishDocument()
            w.finish(2)
        }
        val sfReader = sfFmt.fieldsReader(dir, segInfo, fieldInfos, IOContext.READONCE)
        assertEquals("hello", sfReader.document(0).get("title"))
        assertEquals("world", sfReader.document(1).get("title"))
        var visitedTitle: String? = null
        sfReader.document(
            0,
            object : StoredFieldVisitor() {
                override fun needsField(fieldInfo: FieldInfo): Status =
                    if (fieldInfo.name == "title") Status.YES else Status.NO

                override fun stringField(fieldInfo: FieldInfo, value: String) {
                    visitedTitle = value
                }
            },
        )
        assertEquals("hello", visitedTitle)

        val tvFmt = Lucene90CompressingTermVectorsFormat(
            formatName = "Lucene90TermVectorsData",
            segmentSuffix = "",
            compressionMode = DeflateWithPresetDictCompressionMode(),
            chunkSize = 4096,
            maxDocsPerChunk = 128,
            blockShift = 10,
        )
        tvFmt.vectorsWriter(dir, segInfo, IOContext.DEFAULT).use { tvw ->
            tvw.startDocument(1)
            tvw.startField(fTitle, 1, positions = true, offsets = false, payloads = false)
            tvw.startTerm("hello".encodeToByteArray(), 2)
            tvw.addPosition(0, -1, -1, null)
            tvw.addPosition(3, -1, -1, null)
            tvw.finishTerm()
            tvw.finishField()
            tvw.finishDocument()

            tvw.startDocument(0)
            tvw.finishDocument()
            tvw.finish(2)
        }
        val tv = tvFmt.vectorsReader(dir, segInfo, fieldInfos, IOContext.READONCE).get(0)
        assertNotNull(tv)
        assertEquals(1L, tv["title"]!!.size())

        // FieldsIndexWriter sanity
        dir.createOutput("idx.fdm", IOContext.DEFAULT).use { metaOut ->
            FieldsIndexWriter(dir, "_idx", "", "fdx", "Lucene90FieldsIndex", segInfo.id, 4).use { fiw ->
                fiw.writeIndex(2, 0L)
                fiw.finish(2, 128L, metaOut)
            }
        }
        assertTrue(dir.fileExists("_idx.fdx"))
    }

    @Test
    fun lucene99HnswAndLucene104ScalarQuantizedAndPointsFormatsRoundTrip() {
        val dir = ByteBuffersDirectory()
        val vecField = FieldInfo(
            name = "vec",
            number = 0,
            vectorDimension = 4,
            vectorEncoding = VectorEncoding.FLOAT32,
            vectorSimilarity = VectorSimilarityKind.COSINE,
        )
        val infos = FieldInfos(listOf(vecField))
        val seg = SegmentInfo("_1", ByteArray(16) { (it + 3).toByte() }, 2, "Lucene99")
        val writeState = SegmentWriteState(InfoStream.getDefault(), dir, seg, infos, segmentSuffix = "knn")
        val readState = SegmentReadState(dir, seg, infos, IOContext.READONCE, segmentSuffix = "knn")

        val scorer = FlatVectorScorerUtil.getLucene99FlatVectorsScorer()
        val flatFmt = object : FlatVectorsFormat("Flat99") {
            override fun fieldsWriter(state: SegmentWriteState): FlatVectorsWriter =
                Lucene99FlatVectorsWriter(state, scorer)

            override fun fieldsReader(state: SegmentReadState): FlatVectorsReader =
                Lucene99FlatVectorsReader(state, scorer)
        }
        val flatWriter = flatFmt.fieldsWriter(writeState)
        val hnswWriter = Lucene99HnswVectorsWriter(writeState, maxConn = 8, beamWidth = 16, flatVectorsFormat = flatFmt, flatVectorsWriter = flatWriter)
        @Suppress("UNCHECKED_CAST")
        val fvWriter = hnswWriter.addField(vecField) as KnnFieldVectorsWriter<FloatArray>
        fvWriter.addValue(0, floatArrayOf(1f, 0f, 0f, 0f))
        fvWriter.addValue(1, floatArrayOf(0f, 1f, 0f, 0f))
        hnswWriter.flush(2, null)
        hnswWriter.finish()

        val hnswReader = Lucene99HnswVectorsReader(readState, flatFmt.fieldsReader(readState))
        assertNotNull(hnswReader.getFloatVectorValues("vec"))
        assertNotNull(hnswReader.getGraph("vec"))
        assertEquals(2, hnswReader.getVectorCount(vecField))

        // Lucene104 scalar quantized round-trip + scorer
        val sqSeg = SegmentInfo("_2", ByteArray(16) { (it + 5).toByte() }, 2, "Lucene104")
        val sqWriteState = SegmentWriteState(InfoStream.getDefault(), dir, sqSeg, infos, segmentSuffix = "sq")
        val sqReadState = SegmentReadState(dir, sqSeg, infos, IOContext.READONCE, segmentSuffix = "sq")
        val sqScorer = Lucene104ScalarQuantizedVectorScorer(DefaultFlatVectorScorer.INSTANCE)
        val sqWriter = Lucene104ScalarQuantizedVectorsWriter(sqWriteState, ScalarEncoding.UnsignedByte, flatWriter, sqScorer)
        @Suppress("UNCHECKED_CAST")
        val sqFieldWriter = sqWriter.addField(vecField) as KnnFieldVectorsWriter<FloatArray>
        sqFieldWriter.addValue(0, floatArrayOf(1f, 0f, 0f, 0f))
        sqFieldWriter.addValue(1, floatArrayOf(0f, 1f, 0f, 0f))
        sqWriter.flush(2, null)

        val sqReader = Lucene104ScalarQuantizedVectorsReader(
            sqReadState,
            Lucene99FlatVectorsReader(sqReadState, scorer),
            sqScorer,
        )
        assertNotNull(sqReader.getQuantizedVectors("vec"))
        assertNotNull(sqReader.getCentroid("vec"))
        assertTrue(sqReader.getRandomVectorScorer("vec", floatArrayOf(1f, 0f, 0f, 0f)).score(0) > 0.9f)

        // Check ScorerUtil / Quantizer helper / PointsWriter finish
        val qByte = ByteArray(4)
        ScalarQuantizedVectorScorer.quantizeQuery(floatArrayOf(0.5f, 0.2f, 0f, 1f), qByte, VectorSimilarityKind.EUCLIDEAN, 0f, 1f)
        Lucene90PointsWriter(writeState).use { it.finish() }
        assertTrue(PrefetchableFlatVectorScorer(DefaultFlatVectorScorer.INSTANCE).toString().contains("DefaultFlatVectorScorer"))
        assertTrue(dir.fileExists("_1_knn.kdd"))
    }
}
