package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.Directory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * How [Lucene104ScalarQuantizedVectorsFormat] stores each quantized dimension (Lucene's
 * `QuantizedByteVectorValues.ScalarEncoding`). [wireNumber] is the code Lucene writes in the `.vemq` file.
 *
 * @property bits bits per indexed dimension.
 * @property queryBits bits per query dimension; differs from [bits] for the asymmetric encodings.
 */
public enum class ScalarEncoding(
    public val wireNumber: Int,
    public val bits: Int,
    private val bitsPerDim: Int,
    public val queryBits: Int,
    private val queryBitsPerDim: Int,
) {
    UnsignedByte(0, 8, 8, 8, 8),
    PackedNibble(1, 4, 4, 4, 4),
    SevenBit(2, 7, 8, 7, 8),
    SingleBitQueryNibble(3, 1, 1, 4, 4),
    DibitQueryNibble(4, 2, 2, 4, 4),
    ;

    /** Whether queries are quantized to more bits than indexed vectors. */
    public val isAsymmetric: Boolean get() = bits != queryBits

    /** The dimension count rounded up so that both the indexed and query records fill whole bytes. */
    public fun discreteDimensions(dimensions: Int): Int {
        if (this == DibitQueryNibble) {
            val queryDiscretized = (dimensions * 4 + 7) / 8 * 8 / 4
            val docDiscretized = (dimensions + 7) / 8 * 8
            return max(queryDiscretized, docDiscretized)
        }
        if (queryBits == bits) return (dimensions * bitsPerDim + 7) / 8 * 8 / bitsPerDim
        val queryDiscretized = (dimensions * queryBitsPerDim + 7) / 8 * 8 / queryBitsPerDim
        val docDiscretized = (dimensions * bitsPerDim + 7) / 8 * 8 / bitsPerDim
        return max(queryDiscretized, docDiscretized)
    }

    /** Bytes one indexed vector of [dimensions] occupies, before its corrections. */
    public fun docPackedLength(dimensions: Int): Int {
        val discretized = discreteDimensions(dimensions)
        return if (this == DibitQueryNibble) 2 * ((discretized + 7) / 8) else (discretized * bitsPerDim + 7) / 8
    }

    public companion object {
        /** Returns the encoding Lucene writes as [wireNumber]. */
        public fun fromWireNumber(wireNumber: Int): ScalarEncoding =
            entries.firstOrNull { it.wireNumber == wireNumber } ?: throw CorruptIndexException("Could not get ScalarEncoding from wire number: $wireNumber")
    }
}

/**
 * The corrective terms stored after each quantized vector: the optimized interval it was quantized over,
 * the similarity-dependent correction (squared norm of the centred vector for Euclidean, the dot product
 * with the centroid otherwise) and the sum of the quantized components.
 */
public data class QuantizationResult(
    public val lowerInterval: Float,
    public val upperInterval: Float,
    public val additionalCorrection: Float,
    public val quantizedComponentSum: Int,
)

/**
 * Lucene's `OptimizedScalarQuantizer`: centres a vector on a centroid, picks the quantization interval
 * that minimises an anisotropic loss (five refinement passes from the minimum-MSE grid), and rounds each
 * component onto `2^bits` steps. The arithmetic follows Lucene's float and double steps exactly (rounding
 * through float32 explicitly, so Kotlin/JS agrees too), so the quantized bytes and corrections match
 * Lucene's bit for bit.
 */
public class OptimizedScalarQuantizer(
    private val similarity: VectorSimilarityFunction,
    lambda: Float = 0.1f,
    private val iters: Int = 5,
) {
    private val lambda: Float = f32(lambda)

    /**
     * Quantizes [vector] (centred on [centroid]) to [bits] bits per component into [destination], and
     * returns its corrections. [vector] is not modified.
     */
    public fun scalarQuantize(vector: FloatArray, destination: ByteArray, bits: Int, centroid: FloatArray): QuantizationResult {
        require(bits in 1..8) { "bits must be in 1..8, got $bits" }
        require(vector.size <= destination.size) { "destination is shorter than the vector" }
        val v = vector.copyOf()
        val interval = FloatArray(2)
        val points = 1 shl bits
        var vecMean = 0.0
        var vecVar = 0.0
        var norm2 = 0f
        var centroidDot = 0f
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        for (i in v.indices) {
            if (similarity != VectorSimilarityFunction.Euclidean) centroidDot = f32(centroidDot + f32(v[i] * centroid[i]))
            v[i] = f32(v[i] - centroid[i])
            lo = min(lo, v[i])
            hi = max(hi, v[i])
            norm2 = f32(norm2 + f32(v[i] * v[i]))
            val delta = v[i] - vecMean
            vecMean += delta / (i + 1)
            vecVar += delta * (v[i] - vecMean)
        }
        vecVar /= v.size
        val vecStd = sqrt(vecVar)
        interval[0] = f32(clamp(MINIMUM_MSE_GRID[bits - 1][0] * vecStd + vecMean, lo.toDouble(), hi.toDouble()))
        interval[1] = f32(clamp(MINIMUM_MSE_GRID[bits - 1][1] * vecStd + vecMean, lo.toDouble(), hi.toDouble()))
        optimizeIntervals(interval, v, norm2, points)
        val nSteps = ((1 shl bits) - 1).toFloat()
        val a = interval[0]
        val b = interval[1]
        val step = f32(f32(b - a) / nSteps)
        var sum = 0
        for (h in v.indices) {
            val xi = f32(clamp(v[h].toDouble(), a.toDouble(), b.toDouble()))
            val assignment = javaRound(f32(f32(xi - a) / step))
            sum += assignment
            destination[h] = assignment.toByte()
        }
        return QuantizationResult(a, b, if (similarity == VectorSimilarityFunction.Euclidean) norm2 else centroidDot, sum)
    }

    private fun loss(vector: FloatArray, interval: FloatArray, points: Int, norm2: Float): Double {
        val a = interval[0].toDouble()
        val b = interval[1].toDouble()
        val step = (b - a) / (points - 1.0f)
        val stepInv = 1.0 / step
        var xe = 0.0
        var e = 0.0
        for (f in vector) {
            val xi = f.toDouble()
            val xiq = a + step * javaRound((clamp(xi, a, b) - a) * stepInv)
            xe += xi * (xi - xiq)
            e += (xi - xiq) * (xi - xiq)
        }
        return (1.0 - lambda) * xe * xe / norm2 + lambda * e
    }

    private fun optimizeIntervals(interval: FloatArray, vector: FloatArray, norm2: Float, points: Int) {
        var initialLoss = loss(vector, interval, points, norm2)
        val scale = f32(f32(1.0f - lambda) / norm2)
        if (!scale.isFinite()) return
        repeat(iters) {
            val a = interval[0]
            val b = interval[1]
            val stepInv = f32((points - 1.0f) / f32(b - a))
            var daa = 0.0
            var dab = 0.0
            var dbb = 0.0
            var dax = 0.0
            var dbx = 0.0
            for (xi in vector) {
                val k = javaRound((clamp(xi.toDouble(), a.toDouble(), b.toDouble()) - a) * stepInv).toFloat()
                val s = f32(k / (points - 1))
                daa += (1.0 - s) * (1.0 - s)
                dab += (1.0 - s) * s
                dbb += f32(s * s).toDouble()
                dax += xi * (1.0 - s)
                dbx += f32(xi * s).toDouble()
            }
            val m0 = scale * dax * dax + lambda * daa
            val m1 = scale * dax * dbx + lambda * dab
            val m2 = scale * dbx * dbx + lambda * dbb
            val det = m0 * m2 - m1 * m1
            if (det == 0.0) return
            val aOpt = f32((m2 * dax - m1 * dbx) / det)
            val bOpt = f32((m0 * dbx - m1 * dax) / det)
            if (abs(f32(interval[0] - aOpt)) < 1e-8 && abs(f32(interval[1] - bOpt)) < 1e-8) return
            val newLoss = loss(vector, floatArrayOf(aOpt, bOpt), points, norm2)
            if (newLoss > initialLoss) return
            interval[0] = aOpt
            interval[1] = bOpt
            initialLoss = newLoss
        }
    }

    public companion object {
        private val MINIMUM_MSE_GRID = arrayOf(
            floatArrayOf(-0.798f, 0.798f), floatArrayOf(-1.493f, 1.493f), floatArrayOf(-2.051f, 2.051f), floatArrayOf(-2.514f, 2.514f),
            floatArrayOf(-2.916f, 2.916f), floatArrayOf(-3.278f, 3.278f), floatArrayOf(-3.611f, 3.611f), floatArrayOf(-3.922f, 3.922f),
        ).map { row -> FloatArray(row.size) { f32(row[it]) } }

        private fun clamp(x: Double, a: Double, b: Double): Double = min(max(x, a), b)

        /** Java's `Math.round(float)`: nearest int, ties towards positive infinity, NaN to 0. */
        private fun javaRound(x: Float): Int = if (x.isNaN()) 0 else kotlin.math.floor(x + 0.5f).toInt()

        /** Java's `Math.round(double)`. */
        private fun javaRound(x: Double): Long = if (x.isNaN()) 0L else kotlin.math.floor(x + 0.5).toLong()

        /** Approximately reconstructs a vector from its quantized components, as Lucene's `deQuantize` does. */
        public fun deQuantize(quantized: ByteArray, dimension: Int, bits: Int, lowerInterval: Float, upperInterval: Float, centroid: FloatArray): FloatArray {
            val nSteps = (1 shl bits) - 1
            val step = f32(f32(upperInterval - lowerInterval) / nSteps).toDouble()
            return FloatArray(dimension) { h -> f32((quantized[h].toInt() and 0xFF) * step + lowerInterval + centroid[h]) }
        }

        /**
         * Lucene's scalar `VectorUtil.dotProduct` without FMA: four accumulators over blocks of four for
         * vectors longer than 32, then a plain tail.
         */
        public fun dotProduct(a: FloatArray, b: FloatArray): Float {
            var res = 0f
            var i = 0
            if (a.size > 32) {
                var acc1 = 0f
                var acc2 = 0f
                var acc3 = 0f
                var acc4 = 0f
                val upper = a.size and 3.inv()
                while (i < upper) {
                    acc1 = f32(f32(a[i] * b[i]) + acc1)
                    acc2 = f32(f32(a[i + 1] * b[i + 1]) + acc2)
                    acc3 = f32(f32(a[i + 2] * b[i + 2]) + acc3)
                    acc4 = f32(f32(a[i + 3] * b[i + 3]) + acc4)
                    i += 4
                }
                res = f32(res + f32(f32(f32(acc1 + acc2) + acc3) + acc4))
            }
            while (i < a.size) {
                res = f32(f32(a[i] * b[i]) + res)
                i++
            }
            return res
        }

        /** Lucene's `VectorUtil.l2normalize` (leaving zero vectors and near-unit vectors as they are), in place. */
        public fun l2normalize(v: FloatArray) {
            val l1norm = dotProduct(v, v).toDouble()
            if (l1norm == 0.0 || abs(l1norm - 1.0) <= f32(1e-4f)) return
            val l2norm = f32(sqrt(l1norm))
            for (i in v.indices) v[i] = f32(v[i] / l2norm)
        }

        internal fun pack(encoding: ScalarEncoding, unpacked: ByteArray, packed: ByteArray) {
            when (encoding) {
                ScalarEncoding.UnsignedByte, ScalarEncoding.SevenBit -> unpacked.copyInto(packed)
                ScalarEncoding.PackedNibble -> for (i in packed.indices) {
                    packed[i] = ((unpacked[i].toInt() shl 4) or unpacked[packed.size + i].toInt()).toByte()
                }
                ScalarEncoding.SingleBitQueryNibble -> {
                    var i = 0
                    while (i < unpacked.size) {
                        var result = 0
                        var j = 7
                        while (j >= 0 && i < unpacked.size) {
                            result = result or ((unpacked[i].toInt() and 1) shl j)
                            i++
                            j--
                        }
                        packed[(i + 7) / 8 - 1] = result.toByte()
                    }
                }
                ScalarEncoding.DibitQueryNibble -> {
                    val half = packed.size / 2
                    var i = 0
                    var index = 0
                    while (i < unpacked.size) {
                        var lower = 0
                        var upper = 0
                        var j = 7
                        while (j >= 0 && i < unpacked.size) {
                            lower = lower or ((unpacked[i].toInt() and 1) shl j)
                            upper = upper or (((unpacked[i].toInt() shr 1) and 1) shl j)
                            i++
                            j--
                        }
                        packed[index] = lower.toByte()
                        packed[index + half] = upper.toByte()
                        index++
                    }
                }
            }
        }

        internal fun unpack(encoding: ScalarEncoding, packed: ByteArray, unpacked: ByteArray) {
            when (encoding) {
                ScalarEncoding.UnsignedByte, ScalarEncoding.SevenBit -> packed.copyInto(unpacked, endIndex = unpacked.size)
                ScalarEncoding.PackedNibble -> for (i in packed.indices) {
                    unpacked[i] = ((packed[i].toInt() shr 4) and 0x0F).toByte()
                    unpacked[packed.size + i] = (packed[i].toInt() and 0x0F).toByte()
                }
                ScalarEncoding.SingleBitQueryNibble -> for (i in unpacked.indices) {
                    unpacked[i] = ((packed[i / 8].toInt() shr (7 - i % 8)) and 1).toByte()
                }
                ScalarEncoding.DibitQueryNibble -> {
                    val half = packed.size / 2
                    for (i in unpacked.indices) {
                        val shift = 7 - i % 8
                        val lower = (packed[i / 8].toInt() shr shift) and 1
                        val upper = (packed[i / 8 + half].toInt() shr shift) and 1
                        unpacked[i] = (lower or (upper shl 1)).toByte()
                    }
                }
            }
        }
    }
}

/**
 * One field's quantized vectors as stored in `.veq`, in ordinal order.
 *
 * @property quantized each vector's quantized components, unpacked to one per byte, padded with zeros to
 * [ScalarEncoding.discreteDimensions].
 */
public class QuantizedFieldVectors(
    public val fieldNumber: Int,
    public val similarity: VectorSimilarityFunction,
    public val dimension: Int,
    public val encoding: ScalarEncoding,
    public val centroid: FloatArray,
    public val centroidDp: Float,
    public val docs: IntArray,
    public val quantized: List<ByteArray>,
    public val corrections: List<QuantizationResult>,
) {
    /** Approximately reconstructs vector [ord] from its quantized components. */
    public fun dequantize(ord: Int): FloatArray {
        val c = corrections[ord]
        return OptimizedScalarQuantizer.deQuantize(quantized[ord], dimension, encoding.bits, c.lowerInterval, c.upperInterval, centroid)
    }
}

/**
 * Lucene 10.4+ optimized scalar quantization of float vectors (`.veq`/`.vemq`), compatible with Lucene's
 * `Lucene104ScalarQuantizedVectorsFormat`. Each vector is centred on the field's centroid, quantized with
 * [OptimizedScalarQuantizer] and packed per [ScalarEncoding], followed by its [QuantizationResult]. The raw
 * vectors are kept beside them in [Lucene99FlatVectorsFormat] files with the same segment suffix, for
 * rescoring. Byte-encoded fields are stored raw only.
 *
 * Lucene only reaches this format through [Lucene104HnswScalarQuantizedVectorsFormat], whose per-field
 * suffix is [Lucene104HnswScalarQuantizedVectorsFormat.SUFFIX].
 */
public object Lucene104ScalarQuantizedVectorsFormat {
    public const val META_EXTENSION: String = "vemq"
    public const val VECTOR_DATA_EXTENSION: String = "veq"
    internal const val META_CODEC_NAME = "Lucene104ScalarQuantizedVectorsFormatMeta"
    internal const val VECTOR_DATA_CODEC_NAME = "Lucene104ScalarQuantizedVectorsFormatData"
    internal const val VERSION_CURRENT = 0

    /**
     * Writes [fields] for [segment] under [segmentSuffix]: their raw vectors in flat files, and the float
     * fields' quantized vectors with [encoding], producing the bytes Lucene's flush writes.
     */
    public fun write(dir: Directory, segment: SegmentInfo, fields: List<FieldVectors>, segmentSuffix: String, encoding: ScalarEncoding = ScalarEncoding.UnsignedByte) {
        Lucene99FlatVectorsFormat.write(dir, segment, fields, segmentSuffix)
        dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, VECTOR_DATA_EXTENSION)).use { data ->
                CodecUtil.writeIndexHeader(meta, META_CODEC_NAME, VERSION_CURRENT, segment.id, segmentSuffix)
                CodecUtil.writeIndexHeader(data, VECTOR_DATA_CODEC_NAME, VERSION_CURRENT, segment.id, segmentSuffix)
                for (field in fields) {
                    if (field.encoding != VectorEncoding.Float32) continue
                    val cosine = field.similarity == VectorSimilarityFunction.Cosine
                    val vectors = field.floatVectors!!.map { raw ->
                        if (!cosine) {
                            raw
                        } else {
                            val magnitude = f32(sqrt(OptimizedScalarQuantizer.dotProduct(raw, raw).toDouble()))
                            FloatArray(raw.size) { f32(raw[it] / magnitude) }
                        }
                    }
                    val sums = FloatArray(field.dimension)
                    for (v in vectors) for (i in sums.indices) sums[i] = f32(sums[i] + v[i])
                    val centroid = FloatArray(field.dimension)
                    if (vectors.isNotEmpty()) {
                        for (i in centroid.indices) centroid[i] = f32(sums[i] / vectors.size)
                        if (cosine) OptimizedScalarQuantizer.l2normalize(centroid)
                    }
                    val pad = ((4 - data.filePointer % 4) % 4).toInt()
                    repeat(pad) { data.writeByte(0) }
                    val offset = data.filePointer
                    val quantizer = OptimizedScalarQuantizer(field.similarity)
                    val scratch = ByteArray(encoding.discreteDimensions(field.dimension))
                    val packed = ByteArray(encoding.docPackedLength(field.dimension))
                    for (v in vectors) {
                        scratch.fill(0)
                        val c = quantizer.scalarQuantize(v, scratch, encoding.bits, centroid)
                        OptimizedScalarQuantizer.pack(encoding, scratch, packed)
                        data.writeBytes(packed, 0, packed.size)
                        data.writeInt(c.lowerInterval.toBits())
                        data.writeInt(c.upperInterval.toBits())
                        data.writeInt(c.additionalCorrection.toBits())
                        data.writeInt(c.quantizedComponentSum)
                    }
                    val length = data.filePointer - offset
                    meta.writeInt(field.fieldNumber)
                    meta.writeInt(field.encoding.code.toInt())
                    meta.writeInt(field.similarity.code.toInt())
                    meta.writeVInt(field.dimension)
                    meta.writeVLong(offset)
                    meta.writeVLong(length)
                    meta.writeVInt(field.docs.size)
                    if (field.docs.isNotEmpty()) {
                        meta.writeVInt(encoding.wireNumber)
                        // Lucene writes the centroid through a little-endian float buffer.
                        for (x in centroid) {
                            val bits = x.toBits()
                            meta.writeByte(bits.toByte())
                            meta.writeByte((bits ushr 8).toByte())
                            meta.writeByte((bits ushr 16).toByte())
                            meta.writeByte((bits ushr 24).toByte())
                        }
                        meta.writeInt(OptimizedScalarQuantizer.dotProduct(centroid, centroid).toBits())
                    }
                    Lucene99FlatVectorsFormat.writeOrdToDoc(meta, data, field.docs, segment.maxDoc)
                }
                meta.writeInt(-1)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(data)
            }
        }
    }

    /**
     * Reads the quantized vectors of every float field for [segment] under [segmentSuffix], keyed by field
     * number. The raw vectors are read with [Lucene99FlatVectorsFormat.read] and the same suffix.
     *
     * @throws CorruptIndexException if the files are damaged, name an unknown encoding, or a field's data
     * length does not match its vector count.
     */
    public fun read(dir: Directory, segment: SegmentInfo, segmentSuffix: String): Map<Int, QuantizedFieldVectors> {
        class Entry(
            val similarity: VectorSimilarityFunction,
            val dimension: Int,
            val offset: Long,
            val size: Int,
            val encoding: ScalarEncoding,
            val centroid: FloatArray,
            val centroidDp: Float,
            val docs: Lucene99FlatVectorsFormat.OrdToDoc,
        )
        val entries = LinkedHashMap<Int, Entry>()
        dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            CodecUtil.checkIndexHeader(meta, META_CODEC_NAME, VERSION_CURRENT, VERSION_CURRENT, segment.id, segmentSuffix)
            while (true) {
                val fieldNumber = meta.readInt()
                if (fieldNumber == -1) break
                VectorEncoding.fromCode(meta.readInt().toByte())
                val similarity = VectorSimilarityFunction.fromCode(meta.readInt().toByte())
                val dimension = meta.readVInt()
                val offset = meta.readVLong()
                val length = meta.readVLong()
                val size = meta.readVInt()
                var encoding = ScalarEncoding.UnsignedByte
                var centroid = FloatArray(0)
                var centroidDp = 0f
                if (size > 0) {
                    encoding = ScalarEncoding.fromWireNumber(meta.readVInt())
                    centroid = FloatArray(dimension) {
                        val b0 = meta.readByte().toInt() and 0xFF
                        val b1 = meta.readByte().toInt() and 0xFF
                        val b2 = meta.readByte().toInt() and 0xFF
                        val b3 = meta.readByte().toInt() and 0xFF
                        Float.fromBits(b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24))
                    }
                    centroidDp = Float.fromBits(meta.readInt())
                }
                val expected = (encoding.docPackedLength(dimension) + 16).toLong() * size
                if (expected != length) throw CorruptIndexException("vector data length $length not matching size = $size * ${encoding.docPackedLength(dimension) + 16}")
                entries[fieldNumber] = Entry(similarity, dimension, offset, size, encoding, centroid, centroidDp, Lucene99FlatVectorsFormat.readOrdToDoc(meta, size))
            }
            CodecUtil.checkFooter(meta)
        }
        dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, VECTOR_DATA_EXTENSION)).use { data ->
            CodecUtil.checkIndexHeader(data, VECTOR_DATA_CODEC_NAME, VERSION_CURRENT, VERSION_CURRENT, segment.id, segmentSuffix)
            CodecUtil.checksumEntireFile(data)
            return entries.mapValues { (fieldNumber, e) ->
                val docs = e.docs.resolve(data, segment.maxDoc)
                data.seek(e.offset)
                val packed = ByteArray(e.encoding.docPackedLength(e.dimension))
                val quantized = ArrayList<ByteArray>(e.size)
                val corrections = ArrayList<QuantizationResult>(e.size)
                repeat(e.size) {
                    data.readBytes(packed, 0, packed.size)
                    val unpacked = ByteArray(e.encoding.discreteDimensions(e.dimension))
                    OptimizedScalarQuantizer.unpack(e.encoding, packed, unpacked)
                    quantized += unpacked
                    corrections += QuantizationResult(Float.fromBits(data.readInt()), Float.fromBits(data.readInt()), Float.fromBits(data.readInt()), data.readInt())
                }
                QuantizedFieldVectors(fieldNumber, e.similarity, e.dimension, e.encoding, e.centroid, e.centroidDp, docs, quantized, corrections)
            }
        }
    }
}

/**
 * Lucene 10.4+ HNSW over scalar-quantized vectors (`Lucene104HnswScalarQuantizedVectorsFormat`): the graph
 * in [Lucene99HnswVectorsFormat] files and the vectors in [Lucene104ScalarQuantizedVectorsFormat] files,
 * all under the per-field suffix [SUFFIX].
 */
public object Lucene104HnswScalarQuantizedVectorsFormat {
    /** The name Lucene registers this format under, recorded in each field's `PerFieldKnnVectorsFormat.format`. */
    public const val NAME: String = "Lucene104HnswBinaryQuantizedVectorsFormat"

    /** The segment suffix of the first (and usually only) per-field instance of this format. */
    public const val SUFFIX: String = "${NAME}_0"

    /** Writes [fields] (vectors with their graphs) for [segment] under [segmentSuffix]. */
    public fun write(
        dir: Directory,
        segment: SegmentInfo,
        fields: List<Pair<FieldVectors, HnswGraphData?>>,
        segmentSuffix: String = SUFFIX,
        encoding: ScalarEncoding = ScalarEncoding.UnsignedByte,
    ) {
        Lucene104ScalarQuantizedVectorsFormat.write(dir, segment, fields.map { it.first }, segmentSuffix, encoding)
        Lucene99HnswVectorsFormat.write(dir, segment, fields, segmentSuffix)
    }
}
