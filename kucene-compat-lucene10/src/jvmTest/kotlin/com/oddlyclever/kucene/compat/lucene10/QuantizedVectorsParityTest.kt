package com.oddlyclever.kucene.compat.lucene10

import com.oddlyclever.kucene.IndexSearcher
import com.oddlyclever.kucene.KnnFloatVectorQuery
import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.FieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos
import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.HnswGraphData
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.Lucene102BinaryQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene90StoredFieldsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene94FieldInfosFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99HnswVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99ScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.Lucene99SegmentInfoFormat
import com.oddlyclever.kucene.compat.lucene.LuceneVersion
import com.oddlyclever.kucene.compat.lucene.OptimizedScalarQuantizer
import com.oddlyclever.kucene.compat.lucene.SegmentCommitInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfo
import com.oddlyclever.kucene.compat.lucene.SegmentInfos
import com.oddlyclever.kucene.compat.lucene.VectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as KSimilarity
import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.Float16
import org.apache.lucene.codecs.KnnVectorsFormat
import org.apache.lucene.codecs.lucene104.Lucene104Codec as LuceneCodec
import org.apache.lucene.codecs.lucene104.Lucene104HnswScalarQuantizedVectorsFormat as LuceneHnswSq
import org.apache.lucene.document.Document
import org.apache.lucene.document.Field
import org.apache.lucene.document.KnnFloatVectorField
import org.apache.lucene.document.StringField
import org.apache.lucene.index.CheckIndex
import org.apache.lucene.index.DirectoryReader
import org.apache.lucene.index.IndexWriter
import org.apache.lucene.index.IndexWriterConfig
import org.apache.lucene.index.VectorSimilarityFunction as LuceneSimilarity
import org.apache.lucene.search.IndexSearcher as LuceneSearcher
import org.apache.lucene.search.KnnFloatVectorQuery as LuceneKnnFloatQuery
import org.apache.lucene.store.ByteBuffersDirectory
import org.apache.lucene.util.quantization.QuantizedByteVectorValues.ScalarEncoding as LuceneEncoding
import java.io.ByteArrayOutputStream
import java.io.PrintStream
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * End-to-end differential parity tests verifying quantized vector reading and kNN scoring
 * against Apache Lucene 10.6 across `Lucene104HnswScalarQuantizedVectorsFormat` (all five
 * encodings), `Lucene99HnswScalarQuantizedVectorsFormat`, and
 * `Lucene102HnswBinaryQuantizedVectorsFormat`.
 */
class QuantizedVectorsParityTest {

    private fun f32(x: Float): Float = Float.fromBits(x.toRawBits())

    private fun sampleVectors(count: Int, dimension: Int, similarity: KSimilarity, seed: Int): List<FloatArray> {
        val random = Random(seed)
        return List(count) {
            val v = FloatArray(dimension) { (random.nextFloat() * 2f - 1f) + it * 0.01f }
            if (similarity == KSimilarity.DotProduct) {
                val norm = sqrt(v.sumOf { x -> (x * x).toDouble() }).toFloat()
                for (i in v.indices) v[i] /= norm
            }
            v
        }
    }

    private fun compareSearch(
        label: String,
        lReader: DirectoryReader,
        kReader: Lucene10IndexReader,
        targets: List<FloatArray>,
        ks: IntArray = intArrayOf(1, 5, 12),
    ) {
        val ls = LuceneSearcher(lReader)
        val kr = kReader.asStoreReader()
        val kSearcher = IndexSearcher(kr)
        for (k in ks) {
            for ((ti, target) in targets.withIndex()) {
                val lHits = ls.search(LuceneKnnFloatQuery("v", target, k), k)
                val kHits = kSearcher.search(KnnFloatVectorQuery("v", target, k), k)
                assertEquals(lHits.scoreDocs.map { it.doc }, kHits.scoreDocs.map { it.docId }, "$label k=$k q=$ti docs")
                for (i in lHits.scoreDocs.indices) {
                    assertEquals(lHits.scoreDocs[i].score, kHits.scoreDocs[i].score, 1e-5f, "$label k=$k q=$ti score $i")
                }
            }
        }
    }

    @Test
    fun lucene104ScalarQuantizedKnnParityAllEncodingsAndSimilarities() {
        val dimension = 37
        for (encoding in LuceneEncoding.entries) {
            for (similarity in LuceneSimilarity.entries) {
                val label = "Lucene104/$encoding/$similarity"
                val codec = object : LuceneCodec() {
                    override fun getKnnVectorsFormatForField(field: String): KnnVectorsFormat = LuceneHnswSq(encoding, 16, 100)
                }
                val luceneDir = ByteBuffersDirectory()
                val random = Random(similarity.ordinal * 97 + encoding.ordinal)
                val targets = ArrayList<FloatArray>()
                IndexWriter(luceneDir, IndexWriterConfig().setCodec(codec).setUseCompoundFile(false)).use { w ->
                    for (d in 0 until 60) {
                        val doc = Document().apply {
                            add(StringField("id", "$d", Field.Store.NO))
                            if (d % 6 != 4) {
                                val v = FloatArray(dimension) { random.nextFloat() * 2f - 1f + it * 0.01f }
                                if (similarity == LuceneSimilarity.DOT_PRODUCT) {
                                    val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
                                    for (i in v.indices) v[i] /= norm
                                }
                                if (targets.size < 3) targets += v.copyOf()
                                add(KnnFloatVectorField("v", v, similarity))
                            }
                        }
                        w.addDocument(doc)
                    }
                    w.commit()
                }
                targets += FloatArray(dimension) { 0.1f }.let { v ->
                    if (similarity == LuceneSimilarity.DOT_PRODUCT) {
                        val norm = sqrt(v.sumOf { (it * it).toDouble() }).toFloat()
                        FloatArray(dimension) { v[it] / norm }
                    } else v
                }

                val kuceneDir = luceneDir.toKucene()
                DirectoryReader.open(luceneDir).use { lReader ->
                    Lucene10IndexReader.open(kuceneDir).use { kReader ->
                        compareSearch(label, lReader, kReader, targets)
                    }
                }
            }
        }
    }

    @Test
    fun lucene99ScalarQuantizedKnnParityAllModesAndSimilarities() {
        val modes = listOf(
            Triple(0, 7, false),
            Triple(1, 7, false),
            Triple(1, 4, false),
            Triple(1, 4, true),
        )
        val dimension = 16
        val count = 12
        for ((version, bits, compress) in modes) {
            for (similarity in KSimilarity.entries) {
                for (dropRaw in listOf(false, true)) {
                    val label = "Lucene99/v$version/b$bits/c$compress/drop=$dropRaw/$similarity"
                    val vectors = sampleVectors(count, dimension, similarity, similarity.ordinal * 31 + bits + if (compress) 100 else 0)
                    val dir = writeLucene99QuantizedSegment(dimension, similarity, vectors, version, bits, compress, dropRaw)
                    val luceneDir = ByteBuffersDirectory()
                    dir.copyInto(luceneDir)
                    val baos = ByteArrayOutputStream()
                    val status = CheckIndex(luceneDir).use { ci -> ci.setInfoStream(PrintStream(baos)); ci.checkIndex() }
                    assertTrue(status.clean, "$label CheckIndex:\n$baos")
                    val targets = listOf(vectors[0].copyOf(), vectors[count / 2].copyOf(), vectors.last().copyOf())
                    DirectoryReader.open(luceneDir).use { lReader ->
                        Lucene10IndexReader.open(dir).use { kReader ->
                            val lv = lReader.leaves().single().reader().getFloatVectorValues("v")
                            val kv = (kReader.asStoreReader().leaves().single().reader as Lucene10LeafReader).floatVectorValues("v")!!
                            assertEquals(lv.size(), kv.size(), "$label vector size")
                            for (ord in 0 until lv.size()) {
                                assertContentEquals(lv.vectorValue(ord), kv.vectorValue(ord), "$label vector $ord")
                            }
                            compareSearch(label, lReader, kReader, targets, intArrayOf(1, 4, 8))
                        }
                    }
                }
            }
        }
    }

    @Test
    fun lucene102BinaryQuantizedKnnParityAllSimilarities() {
        for (dimension in intArrayOf(37, 64)) {
            for (similarity in KSimilarity.entries) {
                val label = "Lucene102/d$dimension/$similarity"
                val count = 12
                val vectors = sampleVectors(count, dimension, similarity, similarity.ordinal * 53 + dimension)
                val dir = writeLucene102BinarizedSegment(dimension, similarity, vectors)
                val luceneDir = ByteBuffersDirectory()
                dir.copyInto(luceneDir)
                val baos = ByteArrayOutputStream()
                val status = CheckIndex(luceneDir).use { ci -> ci.setInfoStream(PrintStream(baos)); ci.checkIndex() }
                assertTrue(status.clean, "$label CheckIndex:\n$baos")
                val targets = listOf(vectors[0].copyOf(), vectors[count / 2].copyOf(), vectors.last().copyOf())
                DirectoryReader.open(luceneDir).use { lReader ->
                    Lucene10IndexReader.open(dir).use { kReader ->
                        compareSearch(label, lReader, kReader, targets, intArrayOf(1, 4, 8))
                    }
                }
            }
        }
    }

    @Test
    fun float16QuantizedScorerMatchesFloat32Inflated() {
        val dimension = 24
        val vectors = sampleVectors(16, dimension, KSimilarity.Cosine, 77)
        val field = FieldVectors(0, VectorEncoding.Float32, KSimilarity.Cosine, dimension, IntArray(16) { it }, floatVectors = vectors)
        val dir = ByteArrayDirectory()
        val seg = SegmentInfo("_0", IndexFileNames.randomId(), LuceneVersion.LUCENE_10_6_0, LuceneVersion.LUCENE_10_6_0, 16, false)
        com.oddlyclever.kucene.compat.lucene.Lucene104HnswScalarQuantizedVectorsFormat.write(
            dir, seg, listOf(field to null), com.oddlyclever.kucene.compat.lucene.Lucene104HnswScalarQuantizedVectorsFormat.SUFFIX,
            com.oddlyclever.kucene.compat.lucene.ScalarEncoding.SingleBitQueryNibble,
        )
        val qv = com.oddlyclever.kucene.compat.lucene.Lucene104ScalarQuantizedVectorsFormat.read(
            dir, seg, com.oddlyclever.kucene.compat.lucene.Lucene104HnswScalarQuantizedVectorsFormat.SUFFIX,
        ).getValue(0)
        val halfTarget = Float16.fromFloatArray(vectors[3])
        val inflated = Float16.toFloatArray(halfTarget)
        val s16 = qv.scorer(halfTarget)
        val s32 = qv.scorer(inflated)
        for (ord in 0 until 16) {
            assertEquals(s32(ord), s16(ord), 0f, "ord $ord")
        }
    }

    private fun writeLucene99QuantizedSegment(
        dimension: Int,
        similarity: KSimilarity,
        vectors: List<FloatArray>,
        version: Int,
        bits: Int,
        compress: Boolean,
        dropRaw: Boolean,
    ): ByteArrayDirectory {
        val formatName = Lucene99ScalarQuantizedVectorsFormat.HNSW_FORMAT_NAME
        val suffix = "${formatName}_0"
        val dir = ByteArrayDirectory()
        val segId = IndexFileNames.randomId()
        val maxDoc = vectors.size
        val docs = IntArray(maxDoc) { it }
        val fi = FieldInfo(
            name = "v", number = 0, vectorDimension = dimension,
            vectorEncoding = VectorEncoding.Float32, vectorSimilarity = similarity,
            attributes = mapOf("PerFieldKnnVectorsFormat.format" to formatName, "PerFieldKnnVectorsFormat.suffix" to "0"),
        )
        var seg = SegmentInfo(
            "_0", segId, LuceneVersion.LUCENE_10_6_0, LuceneVersion.LUCENE_10_6_0, maxDoc, false,
            diagnostics = mapOf("source" to "flush", "lucene.version" to LuceneVersion.LUCENE_10_6_0.toString()),
            attributes = mapOf(Lucene90StoredFieldsFormat.MODE_KEY to Lucene90StoredFieldsFormat.BEST_SPEED),
            codecName = "Lucene104",
        )
        Lucene94FieldInfosFormat.write(dir, seg, FieldInfos(listOf(fi)), Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER)
        Lucene90StoredFieldsFormat.write(dir, seg, List(maxDoc) { emptyList() })

        val fullField = FieldVectors(0, VectorEncoding.Float32, similarity, dimension, docs, floatVectors = vectors)
        val rawField = if (dropRaw) {
            FieldVectors(0, VectorEncoding.Float32, similarity, dimension, IntArray(0), floatVectors = emptyList())
        } else {
            fullField
        }
        Lucene99FlatVectorsFormat.write(dir, seg, listOf(rawField), suffix)
        val graph = linearGraph(maxDoc)
        Lucene99HnswVectorsFormat.write(dir, seg, listOf(fullField to graph), suffix)

        val cosine = similarity == KSimilarity.Cosine
        val normVecs = vectors.map { v ->
            val copy = v.copyOf()
            if (cosine) OptimizedScalarQuantizer.l2normalize(copy)
            copy
        }
        val flat = normVecs.flatMap { it.toList() }.sorted()
        val minQ = flat.first()
        val maxQ = flat.last()
        val divisor = ((1 shl bits) - 1).toFloat()
        val scale = f32(divisor / f32(maxQ - minQ))
        val alpha = f32(f32(maxQ - minQ) / divisor)
        val numBytes = if (bits <= 4 && compress) (dimension + 1) ushr 1 else dimension

        dir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "vemq")).use { meta ->
            dir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "veq")).use { data ->
                CodecUtil.writeIndexHeader(meta, "Lucene99ScalarQuantizedVectorsFormatMeta", version, segId, suffix)
                CodecUtil.writeIndexHeader(data, "Lucene99ScalarQuantizedVectorsFormatData", version, segId, suffix)
                val offset = data.filePointer
                for (v in normVecs) {
                    val q = ByteArray(dimension)
                    var corr = 0f
                    for (i in 0 until dimension) {
                        val x = v[i]
                        val dx = f32(x - minQ)
                        val dxc = f32(max(minQ, min(maxQ, x)) - minQ)
                        val r = floor(f32(scale * dxc) + 0.5f).toInt()
                        val dxq = f32(r.toFloat() * alpha)
                        q[i] = r.toByte()
                        corr = f32(corr + f32(f32(minQ * f32(x - f32(minQ / 2.0f))) + f32(f32(dx - dxq) * dxq)))
                    }
                    val queryCorr = if (similarity == KSimilarity.Euclidean) 0f else corr
                    if (bits <= 4 && compress && numBytes < dimension) {
                        val packed = ByteArray(numBytes)
                        for (i in 0 until numBytes) {
                            packed[i] = ((q[i].toInt() shl 4) or (q[numBytes + i].toInt() and 0x0F)).toByte()
                        }
                        data.writeBytes(packed, 0, packed.size)
                    } else {
                        data.writeBytes(q, 0, q.size)
                    }
                    data.writeInt(queryCorr.toRawBits())
                }
                val length = data.filePointer - offset
                meta.writeInt(0)
                meta.writeInt(1) // Float32
                meta.writeInt(similarity.ordinal)
                meta.writeVLong(offset)
                meta.writeVLong(length)
                meta.writeVInt(dimension)
                meta.writeInt(maxDoc)
                meta.writeInt(0.95f.toRawBits())
                if (version >= 1) {
                    meta.writeByte(bits.toByte())
                    meta.writeByte(if (compress) 1 else 0)
                }
                meta.writeInt(minQ.toRawBits())
                meta.writeInt(maxQ.toRawBits())
                // dense OrdToDoc metadata
                meta.writeLong(-1L)
                meta.writeLong(0L)
                meta.writeShort((-1).toShort())
                meta.writeByte((-1).toByte())
                meta.writeInt(-1)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(data)
            }
        }
        seg = seg.copy(files = dir.listAll().toSet() + "_0.si")
        Lucene99SegmentInfoFormat.write(dir, seg)
        SegmentInfos(10).apply {
            segments += SegmentCommitInfo(seg, id = IndexFileNames.randomId())
            counter = 1
        }.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        return dir
    }

    private fun writeLucene102BinarizedSegment(
        dimension: Int,
        similarity: KSimilarity,
        vectors: List<FloatArray>,
    ): ByteArrayDirectory {
        val formatName = Lucene102BinaryQuantizedVectorsFormat.HNSW_FORMAT_NAME
        val suffix = "${formatName}_0"
        val dir = ByteArrayDirectory()
        val segId = IndexFileNames.randomId()
        val maxDoc = vectors.size
        val docs = IntArray(maxDoc) { it }
        val fi = FieldInfo(
            name = "v", number = 0, vectorDimension = dimension,
            vectorEncoding = VectorEncoding.Float32, vectorSimilarity = similarity,
            attributes = mapOf("PerFieldKnnVectorsFormat.format" to formatName, "PerFieldKnnVectorsFormat.suffix" to "0"),
        )
        var seg = SegmentInfo(
            "_0", segId, LuceneVersion.LUCENE_10_6_0, LuceneVersion.LUCENE_10_6_0, maxDoc, false,
            diagnostics = mapOf("source" to "flush", "lucene.version" to LuceneVersion.LUCENE_10_6_0.toString()),
            attributes = mapOf(Lucene90StoredFieldsFormat.MODE_KEY to Lucene90StoredFieldsFormat.BEST_SPEED),
            codecName = "Lucene104",
        )
        Lucene94FieldInfosFormat.write(dir, seg, FieldInfos(listOf(fi)), Lucene94FieldInfosFormat.FORMAT_DOCVALUE_SKIPPER)
        Lucene90StoredFieldsFormat.write(dir, seg, List(maxDoc) { emptyList() })

        val field = FieldVectors(0, VectorEncoding.Float32, similarity, dimension, docs, floatVectors = vectors)
        Lucene99FlatVectorsFormat.write(dir, seg, listOf(field), suffix)
        Lucene99HnswVectorsFormat.write(dir, seg, listOf(field to linearGraph(maxDoc)), suffix)

        val cosine = similarity == KSimilarity.Cosine
        val normVecs = vectors.map { raw ->
            val c = raw.copyOf()
            if (cosine) OptimizedScalarQuantizer.l2normalize(c)
            c
        }
        val centroid = FloatArray(dimension)
        for (v in normVecs) for (i in 0 until dimension) centroid[i] = f32(centroid[i] + v[i])
        for (i in 0 until dimension) centroid[i] = f32(centroid[i] / normVecs.size)
        if (cosine) OptimizedScalarQuantizer.l2normalize(centroid)
        val centroidDp = OptimizedScalarQuantizer.dotProduct(centroid, centroid)
        val binaryDims = ((dimension + 63) / 64) * 8

        dir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "vemb")).use { meta ->
            dir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "veb")).use { data ->
                CodecUtil.writeIndexHeader(meta, "Lucene102BinaryQuantizedVectorsFormatMeta", 0, segId, suffix)
                CodecUtil.writeIndexHeader(data, "Lucene102BinaryQuantizedVectorsFormatData", 0, segId, suffix)
                val offset = data.filePointer
                val quantizer = OptimizedScalarQuantizer(similarity)
                val qScratch = ByteArray(dimension)
                val packed = ByteArray(binaryDims)
                for (v in normVecs) {
                    qScratch.fill(0)
                    packed.fill(0)
                    val c = quantizer.scalarQuantize(v, qScratch, 1, centroid)
                    for (i in 0 until dimension) {
                        if ((qScratch[i].toInt() and 1) != 0) {
                            packed[i ushr 3] = (packed[i ushr 3].toInt() or (1 shl (7 - (i and 7)))).toByte()
                        }
                    }
                    data.writeBytes(packed, 0, binaryDims)
                    data.writeInt(c.lowerInterval.toRawBits())
                    data.writeInt(c.upperInterval.toRawBits())
                    data.writeInt(c.additionalCorrection.toRawBits())
                    data.writeShort(c.quantizedComponentSum.toShort())
                }
                val length = data.filePointer - offset
                meta.writeInt(0)
                meta.writeInt(1) // Float32
                meta.writeInt(similarity.ordinal)
                meta.writeVInt(dimension)
                meta.writeVLong(offset)
                meta.writeVLong(length)
                meta.writeVInt(maxDoc)
                for (x in centroid) meta.writeInt(x.toRawBits())
                meta.writeInt(centroidDp.toRawBits())
                meta.writeLong(-1L)
                meta.writeLong(0L)
                meta.writeShort((-1).toShort())
                meta.writeByte((-1).toByte())
                meta.writeInt(-1)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(data)
            }
        }
        seg = seg.copy(files = dir.listAll().toSet() + "_0.si")
        Lucene99SegmentInfoFormat.write(dir, seg)
        SegmentInfos(10).apply {
            segments += SegmentCommitInfo(seg, id = IndexFileNames.randomId())
            counter = 1
        }.commit(dir, SegmentInfos.VERSION_10_6, LuceneVersion.LUCENE_10_6_0)
        return dir
    }

    private fun linearGraph(size: Int): HnswGraphData {
        val level0 = IntArray(size) { it }
        val neighbors0 = List(size) { i ->
            when {
                size <= 1 -> IntArray(0)
                i == 0 -> intArrayOf(1)
                i == size - 1 -> intArrayOf(size - 2)
                else -> intArrayOf(i - 1, i + 1)
            }
        }
        return HnswGraphData(16, listOf(level0), listOf(neighbors0))
    }
}
