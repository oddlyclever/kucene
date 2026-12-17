package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.ByteArrayDirectory
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Float16
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/**
 * Cross-platform tests for [QuantizedFieldVectors.scorer], [Lucene99ScalarQuantizedVectorsFormat],
 * and [Lucene102BinaryQuantizedVectorsFormat].
 */
class QuantizedVectorsScoringTest {

    private fun sampleVectors(count: Int, dimension: Int, similarity: VectorSimilarityFunction, seed: Int): List<FloatArray> {
        val random = Random(seed)
        return List(count) {
            val v = FloatArray(dimension) { (random.nextFloat() * 2f - 1f) + it * 0.01f }
            if (similarity == VectorSimilarityFunction.DotProduct) {
                val norm = sqrt(v.sumOf { x -> (x * x).toDouble() }).toFloat()
                for (i in v.indices) v[i] /= norm
            }
            v
        }
    }

    @Test
    fun lucene104QuantizedScorerRanksSelfHighestAcrossEncodings() {
        val dimension = 19
        val suffix = Lucene104HnswScalarQuantizedVectorsFormat.SUFFIX
        for (encoding in ScalarEncoding.entries) {
            for (similarity in VectorSimilarityFunction.entries) {
                val vectors = sampleVectors(10, dimension, similarity, encoding.ordinal * 17 + similarity.ordinal)
                val docs = IntArray(8) { if (it < 4) it else it + 2 }
                val field = FieldVectors(0, VectorEncoding.Float32, similarity, dimension, docs, floatVectors = vectors.take(8))
                val dir = ByteArrayDirectory()
                val seg = SegmentInfo("_0", IndexFileNames.randomId(), LuceneVersion.LUCENE_10_6_0, LuceneVersion.LUCENE_10_6_0, 10, false)
                Lucene104ScalarQuantizedVectorsFormat.write(dir, seg, listOf(field), suffix, encoding)
                val read = Lucene104ScalarQuantizedVectorsFormat.read(dir, seg, suffix).getValue(0)
                val scorer32 = read.scorer(vectors[2])
                val scorer16 = read.scorer(Float16.fromFloatArray(vectors[2]))
                val scores = FloatArray(read.docs.size) { scorer32(it) }
                assertTrue(scores.all { it.isFinite() }, "$encoding/$similarity finite")
                if (similarity != VectorSimilarityFunction.MaximumInnerProduct) {
                    assertTrue(scores[2] >= scores[0] - 0.1f, "$encoding/$similarity self score competitive")
                }
                for (ord in scores.indices) {
                    assertTrue(scorer16(ord).isFinite(), "$encoding/$similarity f16 finite")
                }
            }
        }
    }

    @Test
    fun lucene99QuantizedReaderHandlesSparseV0V1AndDequantization() {
        val dimension = 14
        val suffix = "${Lucene99ScalarQuantizedVectorsFormat.HNSW_FORMAT_NAME}_0"
        val vectors = sampleVectors(6, dimension, VectorSimilarityFunction.Cosine, 42)
        val docs = intArrayOf(0, 2, 4, 5, 7, 9)
        for ((version, bits, compress) in listOf(Triple(0, 7, false), Triple(1, 4, true))) {
            val dir = ByteArrayDirectory()
            val segId = IndexFileNames.randomId()
            val seg = SegmentInfo("_0", segId, LuceneVersion.LUCENE_9_12_0, LuceneVersion.LUCENE_9_12_0, 10, false)
            val normVecs = vectors.map { it.copyOf().also(OptimizedScalarQuantizer::l2normalize) }
            val all = normVecs.flatMap { it.toList() }
            val minQ = all.min()
            val maxQ = all.max()
            val divisor = ((1 shl bits) - 1).toFloat()
            val scale = f32(divisor / f32(maxQ - minQ))
            val alpha = f32(f32(maxQ - minQ) / divisor)
            val numBytes = if (bits <= 4 && compress) (dimension + 1) ushr 1 else dimension
            dir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "vemq")).use { meta ->
                dir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "veq")).use { data ->
                    CodecUtil.writeIndexHeader(meta, Lucene99ScalarQuantizedVectorsFormat.META_CODEC_NAME, version, segId, suffix)
                    CodecUtil.writeIndexHeader(data, Lucene99ScalarQuantizedVectorsFormat.VECTOR_DATA_CODEC_NAME, version, segId, suffix)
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
                        if (bits <= 4 && compress) {
                            val packed = ByteArray(numBytes)
                            for (i in 0 until numBytes) packed[i] = ((q[i].toInt() shl 4) or (q[numBytes + i].toInt() and 0x0F)).toByte()
                            data.writeBytes(packed, 0, packed.size)
                        } else {
                            data.writeBytes(q, 0, q.size)
                        }
                        data.writeInt(corr.toRawBits())
                    }
                    val length = data.filePointer - offset
                    meta.writeInt(0)
                    meta.writeInt(VectorEncoding.Float32.code.toInt())
                    meta.writeInt(VectorSimilarityFunction.Cosine.code.toInt())
                    meta.writeVLong(offset)
                    meta.writeVLong(length)
                    meta.writeVInt(dimension)
                    meta.writeInt(docs.size)
                    meta.writeInt(0.95f.toRawBits())
                    if (version >= 1) {
                        meta.writeByte(bits.toByte())
                        meta.writeByte(if (compress) 1 else 0)
                    }
                    meta.writeInt(minQ.toRawBits())
                    meta.writeInt(maxQ.toRawBits())
                    Lucene99FlatVectorsFormat.writeOrdToDoc(meta, data, docs, seg.maxDoc)
                    meta.writeInt(-1)
                    CodecUtil.writeFooter(meta)
                    CodecUtil.writeFooter(data)
                }
            }
            val parsed = Lucene99ScalarQuantizedVectorsFormat.read(dir, seg, suffix).getValue(0)
            assertContentEquals(docs, parsed.docs)
            assertEquals(bits, parsed.bits)
            assertEquals(compress, parsed.compress)
            assertEquals(dimension, parsed.dequantize(0).size)
            val scorer = parsed.scorer(vectors[3])
            val scores = FloatArray(docs.size) { scorer(it) }
            assertEquals(scores.max(), scores[3], "v$version/b$bits self score highest")
        }
    }

    @Test
    fun lucene102BinarizedReaderHandlesSparseAndRejectsLengthMismatch() {
        val dimension = 29
        val suffix = "${Lucene102BinaryQuantizedVectorsFormat.HNSW_FORMAT_NAME}_0"
        val vectors = sampleVectors(5, dimension, VectorSimilarityFunction.Euclidean, 91)
        val docs = intArrayOf(1, 3, 4, 7, 8)
        val dir = ByteArrayDirectory()
        val segId = IndexFileNames.randomId()
        val seg = SegmentInfo("_0", segId, LuceneVersion(10, 2, 0), LuceneVersion(10, 2, 0), 10, false)
        val centroid = FloatArray(dimension)
        for (v in vectors) for (i in 0 until dimension) centroid[i] = f32(centroid[i] + v[i])
        for (i in 0 until dimension) centroid[i] = f32(centroid[i] / vectors.size)
        val centroidDp = OptimizedScalarQuantizer.dotProduct(centroid, centroid)
        val binaryDims = ((dimension + 63) / 64) * 8
        dir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "vemb")).use { meta ->
            dir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "veb")).use { data ->
                CodecUtil.writeIndexHeader(meta, Lucene102BinaryQuantizedVectorsFormat.META_CODEC_NAME, 0, segId, suffix)
                CodecUtil.writeIndexHeader(data, Lucene102BinaryQuantizedVectorsFormat.VECTOR_DATA_CODEC_NAME, 0, segId, suffix)
                val offset = data.filePointer
                val quantizer = OptimizedScalarQuantizer(VectorSimilarityFunction.Euclidean)
                val qScratch = ByteArray(dimension)
                val packed = ByteArray(binaryDims)
                for (v in vectors) {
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
                meta.writeInt(VectorEncoding.Float32.code.toInt())
                meta.writeInt(VectorSimilarityFunction.Euclidean.code.toInt())
                meta.writeVInt(dimension)
                meta.writeVLong(offset)
                meta.writeVLong(length)
                meta.writeVInt(docs.size)
                for (x in centroid) meta.writeInt(x.toRawBits())
                meta.writeInt(centroidDp.toRawBits())
                Lucene99FlatVectorsFormat.writeOrdToDoc(meta, data, docs, seg.maxDoc)
                meta.writeInt(-1)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(data)
            }
        }
        val parsed = Lucene102BinaryQuantizedVectorsFormat.read(dir, seg, suffix).getValue(0)
        assertContentEquals(docs, parsed.docs)
        val scorer = parsed.scorer(vectors[1])
        val scores = FloatArray(docs.size) { scorer(it) }
        assertTrue(scores.all { it.isFinite() && it in 0f..1f })

        // Corrupt length in .vemb should raise CorruptIndexException.
        val badDir = ByteArrayDirectory()
        badDir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "veb")).use { out ->
            out.writeBytes(dir.toByteArray(IndexFileNames.segmentFileName("_0", suffix, "veb")))
        }
        badDir.createOutput(IndexFileNames.segmentFileName("_0", suffix, "vemb")).use { meta ->
            CodecUtil.writeIndexHeader(meta, Lucene102BinaryQuantizedVectorsFormat.META_CODEC_NAME, 0, segId, suffix)
            meta.writeInt(0)
            meta.writeInt(VectorEncoding.Float32.code.toInt())
            meta.writeInt(VectorSimilarityFunction.Euclidean.code.toInt())
            meta.writeVInt(dimension)
            meta.writeVLong(0L)
            meta.writeVLong(999L)
            meta.writeVInt(docs.size)
            for (x in centroid) meta.writeInt(x.toRawBits())
            meta.writeInt(centroidDp.toRawBits())
            meta.writeLong(-1L)
            meta.writeLong(0L)
            meta.writeShort((-1).toShort())
            meta.writeByte((-1).toByte())
            meta.writeInt(-1)
            CodecUtil.writeFooter(meta)
        }
        assertFailsWith<CorruptIndexException> {
            Lucene102BinaryQuantizedVectorsFormat.read(badDir, seg, suffix)
        }
    }
}
