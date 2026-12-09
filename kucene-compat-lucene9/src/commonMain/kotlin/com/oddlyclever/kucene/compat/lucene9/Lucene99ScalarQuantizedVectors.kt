package com.oddlyclever.kucene.compat.lucene9

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.DirectMonotonic
import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.IndexedDisi
import com.oddlyclever.kucene.compat.lucene.Lucene99FlatVectorsFormat
import com.oddlyclever.kucene.compat.lucene.SegmentInfo as ApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.VectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.Directory
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import kotlin.math.floor
import kotlin.math.sqrt

/**
 * Uniform min/max scalar quantizer mapping float components into `bits`-bit unsigned integers
 * (`4` or `7` bits), matching Apache Lucene 9.9+'s `ScalarQuantizer`.
 */
public class ScalarQuantizer99(
    public val minQuantile: Float,
    public val maxQuantile: Float,
    public val bits: Byte,
) {
    init {
        require(minQuantile.isFinite() && maxQuantile.isFinite()) {
            "Quantiles must be finite: min=$minQuantile max=$maxQuantile"
        }
        require(maxQuantile >= minQuantile) {
            "maxQuantile ($maxQuantile) must be >= minQuantile ($minQuantile)"
        }
        require(bits == 4.toByte() || bits == 7.toByte() || bits == 8.toByte()) {
            "Unsupported quantization bits: $bits"
        }
    }

    private val divisor: Float = ((1 shl bits.toInt()) - 1).toFloat()

    /** Multiplier scaling clamped shifted floats into quantized integer buckets. */
    public val scale: Float = if (maxQuantile == minQuantile) 0f else divisor / (maxQuantile - minQuantile)

    /** Step size per quantized unit (`(maxQuantile - minQuantile) / ((1 shl bits) - 1)`). */
    public val alpha: Float = (maxQuantile - minQuantile) / divisor

    /** Multiplicative constant applied to dot products between quantized vectors. */
    public val constantMultiplier: Float get() = alpha * alpha

    /**
     * Quantizes [src] into [dest] and returns the per-vector corrective offset for [similarity]
     * (`0f` for Euclidean similarity).
     */
    public fun quantize(src: FloatArray, dest: ByteArray, similarity: VectorSimilarityFunction): Float {
        require(src.size == dest.size) { "src (${src.size}) and dest (${dest.size}) must match" }
        var correction = 0f
        for (i in src.indices) {
            val v = src[i]
            val dx = v - minQuantile
            val dxc = v.coerceIn(minQuantile, maxQuantile) - minQuantile
            // floor(x + 0.5f) matches Java's Math.round(float) for non-negative values on all targets.
            val rounded = floor(scale * dxc + 0.5f).toInt().coerceIn(0, (1 shl bits.toInt()) - 1)
            val dxq = rounded * alpha
            dest[i] = rounded.toByte()
            correction += minQuantile * (v - minQuantile / 2.0f) + (dx - dxq) * dxq
        }
        return if (similarity == VectorSimilarityFunction.Euclidean) 0f else correction
    }

    /** Restores approximate float values from unsigned quantized bytes [src] into [dest]. */
    public fun deQuantize(src: ByteArray, dest: FloatArray) {
        require(src.size == dest.size) { "src (${src.size}) and dest (${dest.size}) must match" }
        for (i in src.indices) {
            dest[i] = alpha * (src[i].toInt() and 0xFF) + minQuantile
        }
    }

    public companion object {
        private const val MIN_CONFIDENCE_INTERVAL = 0.9f

        /** Default confidence interval Lucene 9.9+ uses when none is specified explicitly. */
        public fun calculateDefaultConfidenceInterval(dimension: Int): Float =
            maxOf(MIN_CONFIDENCE_INTERVAL, 1f - 1f / (dimension + 1))

        /**
         * Derives quantile bounds `[minQuantile, maxQuantile]` from [vectors] at [confidenceInterval]
         * (`null` uses [calculateDefaultConfidenceInterval]).
         */
        public fun fromVectors(
            vectors: List<FloatArray>,
            confidenceInterval: Float? = null,
            bits: Byte = 7,
        ): ScalarQuantizer99 {
            if (vectors.isEmpty()) return ScalarQuantizer99(0f, 0f, bits)
            val dim = vectors[0].size
            val ci = (confidenceInterval ?: calculateDefaultConfidenceInterval(dim))
                .coerceIn(MIN_CONFIDENCE_INTERVAL, 1f)

            val allValues = FloatArray(vectors.size * dim)
            var outIdx = 0
            for (v in vectors) {
                v.copyInto(allValues, outIdx)
                outIdx += dim
            }
            allValues.sort()
            if (allValues.size <= 2 || ci == 1f) {
                return ScalarQuantizer99(allValues.first(), allValues.last(), bits)
            }
            val selectorIndex = (allValues.size * (1f - ci) / 2f + 0.5f).toInt()
                .coerceIn(0, (allValues.size - 1) / 2)
            val minQ = allValues[selectorIndex]
            val maxQ = allValues[allValues.size - 1 - selectorIndex]
            return ScalarQuantizer99(minQ, maxOf(minQ, maxQ), bits)
        }
    }
}

/**
 * Scalar-quantized representation of one float vector field read from or written to `.vemq`/`.veq`.
 */
public class QuantizedFieldVectors(
    public val fieldNumber: Int,
    public val similarity: VectorSimilarityFunction,
    public val dimension: Int,
    public val docs: IntArray,
    public val quantizer: ScalarQuantizer99?,
    public val bits: Byte,
    public val compress: Boolean,
    public val quantizedVectors: List<ByteArray>,
    public val scoreCorrections: FloatArray,
    public val dequantizedVectors: List<FloatArray>,
)

/**
 * Lucene 9.9+ scalar quantized flat vector storage (`.vemq`/`.veq` paired with `.vemf`/`.vec`),
 * compatible with Apache Lucene's `Lucene99ScalarQuantizedVectorsFormat`.
 */
public object Lucene99ScalarQuantizedVectorsFormat {
    public const val META_EXTENSION: String = "vemq"
    public const val VECTOR_DATA_EXTENSION: String = "veq"
    internal const val META_CODEC_NAME = "Lucene99ScalarQuantizedVectorsFormatMeta"
    internal const val VECTOR_DATA_CODEC_NAME = "Lucene99ScalarQuantizedVectorsFormatData"

    public const val VERSION_START: Int = 0
    public const val VERSION_ADD_BITS: Int = 1
    public const val VERSION_CURRENT: Int = VERSION_ADD_BITS
    private const val DIRECT_MONOTONIC_BLOCK_SHIFT = 16

    /**
     * Writes both raw vectors (`.vemf`/`.vec`) and scalar-quantized vectors (`.vemq`/`.veq`) for
     * [fields] under [segmentSuffix].
     */
    public fun write(
        dir: Directory,
        segment: ApacheSegmentInfo,
        fields: List<FieldVectors>,
        segmentSuffix: String,
        bits: Int = 7,
        compress: Boolean = false,
        confidenceInterval: Float? = null,
    ) {
        require(bits == 4 || bits == 7) { "bits must be 4 or 7, got $bits" }
        require(!(bits > 4 && compress)) { "compress=true only applies when bits=4" }

        Lucene99FlatVectorsFormat.write(dir, segment, fields, segmentSuffix)

        dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            dir.createOutput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, VECTOR_DATA_EXTENSION)).use { data ->
                CodecUtil.writeIndexHeader(meta, META_CODEC_NAME, VERSION_CURRENT, segment.id, segmentSuffix)
                CodecUtil.writeIndexHeader(data, VECTOR_DATA_CODEC_NAME, VERSION_CURRENT, segment.id, segmentSuffix)

                for (field in fields) {
                    if (field.encoding != VectorEncoding.Float32) continue
                    val rawVectors = field.floatVectors!!
                    val normalizedForCosine = if (field.similarity == VectorSimilarityFunction.Cosine) {
                        rawVectors.map(::normalizeIfNeeded)
                    } else {
                        rawVectors
                    }
                    val effectivelyCompressed = compress && bits <= 4 && (field.dimension and 1) == 0
                    val ci = confidenceInterval ?: ScalarQuantizer99.calculateDefaultConfidenceInterval(field.dimension)
                    val quantizer = if (rawVectors.isEmpty()) null else ScalarQuantizer99.fromVectors(normalizedForCosine, ci, bits.toByte())

                    val dataOffset = data.filePointer
                    if (quantizer != null) {
                        val qBuf = ByteArray(field.dimension)
                        val compressedBuf = if (effectivelyCompressed) ByteArray((field.dimension + 1) ushr 1) else null
                        for (vec in normalizedForCosine) {
                            val correction = quantizer.quantize(vec, qBuf, field.similarity)
                            if (compressedBuf != null) {
                                compressBytes4Bit(qBuf, compressedBuf)
                                data.writeBytes(compressedBuf, 0, compressedBuf.size)
                            } else {
                                data.writeBytes(qBuf, 0, qBuf.size)
                            }
                            data.writeInt(correction.toRawBits())
                        }
                    }
                    val dataLength = data.filePointer - dataOffset

                    meta.writeInt(field.fieldNumber)
                    meta.writeInt(encodingCode(field.encoding))
                    meta.writeInt(similarityCode(field.similarity))
                    meta.writeVLong(dataOffset)
                    meta.writeVLong(dataLength)
                    meta.writeVInt(field.dimension)
                    meta.writeInt(field.docs.size)
                    if (quantizer != null) {
                        meta.writeInt(ci.toRawBits())
                        meta.writeByte(bits.toByte())
                        meta.writeByte(if (effectivelyCompressed) 1 else 0)
                        meta.writeInt(quantizer.minQuantile.toRawBits())
                        meta.writeInt(quantizer.maxQuantile.toRawBits())
                    }
                    writeOrdToDoc(meta, data, field.docs, segment.maxDoc)
                }

                meta.writeInt(-1)
                CodecUtil.writeFooter(meta)
                CodecUtil.writeFooter(data)
            }
        }
    }

    /**
     * Reads scalar-quantized vectors (`.vemq`/`.veq`) for [segment] under [segmentSuffix], keyed by
     * field number.
     */
    public fun read(
        dir: Directory,
        segment: ApacheSegmentInfo,
        segmentSuffix: String,
    ): Map<Int, QuantizedFieldVectors> {
        class Entry(
            val similarity: VectorSimilarityFunction,
            val offset: Long,
            val length: Long,
            val dimension: Int,
            val size: Int,
            val quantizer: ScalarQuantizer99?,
            val bits: Byte,
            val compress: Boolean,
            val docsOffset: Long,
            val docsLength: Long,
            val denseRankPower: Byte,
        )

        val entries = LinkedHashMap<Int, Entry>()
        val metaVersion = dir.openChecksumInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, META_EXTENSION)).use { meta ->
            val v = CodecUtil.checkIndexHeader(meta, META_CODEC_NAME, VERSION_START, VERSION_CURRENT, segment.id, segmentSuffix)
            while (true) {
                val fieldNumber = meta.readInt()
                if (fieldNumber == -1) break
                val encoding = encodingFromCode(meta.readInt())
                if (encoding != VectorEncoding.Float32) {
                    throw CorruptIndexException("ScalarQuantizedVectors expected Float32 encoding, got $encoding")
                }
                val similarity = similarityFromCode(meta.readInt())
                val dataOffset = meta.readVLong()
                val dataLength = meta.readVLong()
                val dimension = meta.readVInt()
                val size = meta.readInt()
                val quantizer: ScalarQuantizer99?
                val bits: Byte
                val compress: Boolean
                if (size > 0) {
                    if (v < VERSION_ADD_BITS) {
                        meta.readInt() // confidenceInterval (unused in v0 validation aside from non-null/dynamic checks)
                        bits = 7.toByte()
                        compress = false
                        val minQ = Float.fromBits(meta.readInt())
                        val maxQ = Float.fromBits(meta.readInt())
                        quantizer = ScalarQuantizer99(minQ, maxQ, bits)
                    } else {
                        meta.readInt() // confidenceInterval
                        bits = meta.readByte()
                        compress = meta.readByte().toInt() == 1
                        val minQ = Float.fromBits(meta.readInt())
                        val maxQ = Float.fromBits(meta.readInt())
                        quantizer = ScalarQuantizer99(minQ, maxQ, bits)
                    }
                } else {
                    quantizer = null
                    bits = 7.toByte()
                    compress = false
                }
                val numBytes = if (bits <= 4 && compress) (dimension + 1) ushr 1 else dimension
                val expectedLen = (numBytes + 4).toLong() * size.toLong()
                if (expectedLen != dataLength) {
                    throw CorruptIndexException("Quantized vector data length mismatch: $dataLength vs expected $expectedLen")
                }
                val (docsOffset, docsLength, denseRankPower) = readOrdToDocMeta(meta, size)
                entries[fieldNumber] = Entry(similarity, dataOffset, dataLength, dimension, size, quantizer, bits, compress, docsOffset, docsLength, denseRankPower)
            }
            CodecUtil.checkFooter(meta)
            v
        }

        dir.openInput(IndexFileNames.segmentFileName(segment.name, segmentSuffix, VECTOR_DATA_EXTENSION)).use { data ->
            CodecUtil.checkIndexHeader(data, VECTOR_DATA_CODEC_NAME, metaVersion, metaVersion, segment.id, segmentSuffix)
            CodecUtil.retrieveChecksum(data)
            return entries.mapValues { (fieldNumber, e) ->
                val docs = resolveOrdToDoc(data, e.docsOffset, e.docsLength, e.denseRankPower, e.size, segment.maxDoc)
                val qVectors = ArrayList<ByteArray>(e.size)
                val corrections = FloatArray(e.size)
                val dequantized = ArrayList<FloatArray>(e.size)
                if (e.size > 0) {
                    val compressed = e.bits <= 4 && e.compress
                    val storedBytes = if (compressed) (e.dimension + 1) ushr 1 else e.dimension
                    data.seek(e.offset)
                    for (ord in 0 until e.size) {
                        val rawOrCompressed = ByteArray(e.dimension)
                        data.readBytes(rawOrCompressed, 0, storedBytes)
                        corrections[ord] = Float.fromBits(data.readInt())
                        if (compressed) {
                            decompressBytes4Bit(rawOrCompressed, storedBytes)
                        }
                        qVectors += rawOrCompressed
                        val floats = FloatArray(e.dimension)
                        e.quantizer!!.deQuantize(rawOrCompressed, floats)
                        dequantized += floats
                    }
                }
                QuantizedFieldVectors(
                    fieldNumber = fieldNumber,
                    similarity = e.similarity,
                    dimension = e.dimension,
                    docs = docs,
                    quantizer = e.quantizer,
                    bits = e.bits,
                    compress = e.compress,
                    quantizedVectors = qVectors,
                    scoreCorrections = corrections,
                    dequantizedVectors = dequantized,
                )
            }
        }
    }

    private fun normalizeIfNeeded(v: FloatArray): FloatArray {
        var normSq = 0.0
        for (x in v) normSq += x.toDouble() * x.toDouble()
        if (normSq == 0.0 || kotlin.math.abs(normSq - 1.0) <= 1e-5) return v
        val inv = (1.0 / sqrt(normSq)).toFloat()
        return FloatArray(v.size) { i -> v[i] * inv }
    }

    private fun compressBytes4Bit(raw: ByteArray, compressed: ByteArray) {
        val half = compressed.size
        for (i in 0 until half) {
            compressed[i] = (((raw[i].toInt() and 0x0F) shl 4) or (raw[half + i].toInt() and 0x0F)).toByte()
        }
    }

    private fun decompressBytes4Bit(buf: ByteArray, storedBytes: Int) {
        for (i in 0 until storedBytes) {
            val packed = buf[i].toInt() and 0xFF
            buf[storedBytes + i] = (packed and 0x0F).toByte()
            buf[i] = (packed ushr 4).toByte()
        }
    }

    private fun writeOrdToDoc(meta: DataOutput, data: IndexOutput, docs: IntArray, maxDoc: Int) {
        when (docs.size) {
            0, maxDoc -> {
                meta.writeLong(if (docs.isEmpty()) -2L else -1L)
                meta.writeLong(0L)
                meta.writeShort((-1).toShort())
                meta.writeByte((-1).toByte())
            }
            else -> {
                val offset = data.filePointer
                meta.writeLong(offset)
                val jumps = IndexedDisi.write(docs, data)
                meta.writeLong(data.filePointer - offset)
                meta.writeShort(jumps)
                meta.writeByte(IndexedDisi.DEFAULT_DENSE_RANK_POWER)
                val start = data.filePointer
                meta.writeLong(start)
                meta.writeVInt(DIRECT_MONOTONIC_BLOCK_SHIFT)
                DirectMonotonic.write(meta, data, LongArray(docs.size) { docs[it].toLong() }, DIRECT_MONOTONIC_BLOCK_SHIFT)
                meta.writeLong(data.filePointer - start)
            }
        }
    }

    private fun readOrdToDocMeta(meta: DataInput, size: Int): Triple<Long, Long, Byte> {
        val docsOffset = meta.readLong()
        val docsLength = meta.readLong()
        meta.readShort() // jumpTableEntryCount
        val denseRankPower = meta.readByte()
        if (docsOffset > -1L) {
            meta.readLong() // directMonotonicOffsetsStart
            val blockShift = meta.readVInt()
            DirectMonotonic.readMeta(meta, size.toLong(), blockShift)
            meta.readLong() // directMonotonicOffsetsLength
        }
        return Triple(docsOffset, docsLength, denseRankPower)
    }

    private fun resolveOrdToDoc(
        data: IndexInput,
        docsOffset: Long,
        docsLength: Long,
        denseRankPower: Byte,
        size: Int,
        maxDoc: Int,
    ): IntArray = when (docsOffset) {
        -2L -> IntArray(0)
        -1L -> IntArray(maxDoc) { it }
        else -> IndexedDisi.read(data, docsOffset, docsLength, denseRankPower).also {
            if (it.size != size) {
                throw CorruptIndexException("quantized vector doc count mismatch: ${it.size} vs $size")
            }
        }
    }

    private fun encodingCode(encoding: VectorEncoding): Int = when (encoding) {
        VectorEncoding.Byte -> 0
        VectorEncoding.Float32 -> 1
        VectorEncoding.Float16 -> 2
    }

    private fun encodingFromCode(code: Int): VectorEncoding = when (code) {
        0 -> VectorEncoding.Byte
        1 -> VectorEncoding.Float32
        2 -> VectorEncoding.Float16
        else -> throw CorruptIndexException("invalid vector encoding: $code")
    }

    private fun similarityCode(similarity: VectorSimilarityFunction): Int = when (similarity) {
        VectorSimilarityFunction.Euclidean -> 0
        VectorSimilarityFunction.DotProduct -> 1
        VectorSimilarityFunction.Cosine -> 2
        VectorSimilarityFunction.MaximumInnerProduct -> 3
    }

    private fun similarityFromCode(code: Int): VectorSimilarityFunction = when (code) {
        0 -> VectorSimilarityFunction.Euclidean
        1 -> VectorSimilarityFunction.DotProduct
        2 -> VectorSimilarityFunction.Cosine
        3 -> VectorSimilarityFunction.MaximumInnerProduct
        else -> throw CorruptIndexException("invalid distance function: $code")
    }
}
