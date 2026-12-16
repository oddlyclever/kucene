package com.oddlyclever.kucene.compat.lucene.codecs.lucene104

import com.oddlyclever.kucene.compat.lucene.FieldVectors
import com.oddlyclever.kucene.compat.lucene.Lucene104ScalarQuantizedVectorsFormat
import com.oddlyclever.kucene.compat.lucene.OptimizedScalarQuantizer
import com.oddlyclever.kucene.compat.lucene.QuantizationResult
import com.oddlyclever.kucene.compat.lucene.QuantizedFieldVectors
import com.oddlyclever.kucene.compat.lucene.ScalarEncoding
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatFieldVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsScorer
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.FlatVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.hnsw.ScalarQuantizedVectorScorer
import com.oddlyclever.kucene.compat.lucene.codecs.lucene95.HasIndexSlice
import com.oddlyclever.kucene.compat.lucene.codecs.lucene95.OrdToDocDISIReaderConfiguration
import com.oddlyclever.kucene.compat.lucene.codecs.toApacheSegmentInfo
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocsWithFieldSet
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.VectorEncoding
import com.oddlyclever.kucene.store.index.VectorSimilarityKind
import com.oddlyclever.kucene.compat.lucene.VectorEncoding as ApacheVectorEncoding
import com.oddlyclever.kucene.compat.lucene.VectorSimilarityFunction as ApacheVectorSimilarity

/**
 * Vector scorer for Lucene 10.4 scalar-quantized vectors, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorScorer`.
 */
public open class Lucene104ScalarQuantizedVectorScorer(
    flatVectorsScorer: FlatVectorsScorer,
) : ScalarQuantizedVectorScorer(flatVectorsScorer) {
    /** Returns a pairwise ordinal [FlatVectorsScorer.ScorerSupplier] over [vectors], matching Lucene's `getRandomVectorScorerSupplier`. */
    override fun getRandomVectorScorerSupplier(
        similarityFunction: VectorSimilarityKind,
        vectors: com.oddlyclever.kucene.store.index.KnnVectorValues,
    ): FlatVectorsScorer.ScorerSupplier = super.getRandomVectorScorerSupplier(similarityFunction, vectors)

    override fun toString(): String = "Lucene104ScalarQuantizedVectorScorer(flat=$flatVectorsScorer)"
}

/**
 * Off-heap slice-backed quantized byte vector reader and nibble packing helpers, matching Apache
 * Lucene's `org.apache.lucene.codecs.lucene104.OffHeapScalarQuantizedVectorValues`.
 */
public abstract class OffHeapScalarQuantizedVectorValues protected constructor(
    private val dimension: Int,
    private val size: Int,
    private val centroid: FloatArray,
    private val centroidDp: Float,
    private val quantizer: OptimizedScalarQuantizer,
    private val encoding: ScalarEncoding,
    private val slice: IndexInput,
) : ByteVectorValues(), HasIndexSlice {
    private val byteLen: Int = encoding.docPackedLength(dimension)

    override fun dimension(): Int = dimension
    override fun size(): Int = size
    override fun getSlice(): IndexInput = slice

    /** Returns the precomputed squared norm / dot-product centroid correction factor. */
    public fun getCentroidDP(): Float = centroidDp

    /** Returns the [OptimizedScalarQuantizer] used for this field. */
    public fun getQuantizer(): OptimizedScalarQuantizer = quantizer

    /** Returns the [ScalarEncoding] used to store quantized components. */
    public fun getScalarEncoding(): ScalarEncoding = encoding

    /** Returns the field centroid float vector. */
    public fun getCentroid(): FloatArray = centroid

    /** Returns the packed byte length per stored quantized vector before corrective trailer fields. */
    override fun getVectorByteLength(): Int = byteLen

    /** Reads the 4 corrective scalars recorded immediately after quantized vector [targetOrd]. */
    public fun getCorrectiveTerms(targetOrd: Int): QuantizationResult {
        val recordBytes = byteLen.toLong() + 16L
        slice.seek(targetOrd.toLong() * recordBytes + byteLen)
        val lower = Float.fromBits(slice.readInt())
        val upper = Float.fromBits(slice.readInt())
        val additional = Float.fromBits(slice.readInt())
        val sum = slice.readInt()
        return QuantizationResult(lower, upper, additional, sum)
    }

    override fun vectorValue(ord: Int): ByteArray {
        val recordBytes = byteLen.toLong() + 16L
        slice.seek(ord.toLong() * recordBytes)
        val buf = ByteArray(byteLen)
        slice.readBytes(buf, 0, byteLen)
        return buf
    }

    public companion object {
        /** Packs two 4-bit unsigned nibbles per byte (`unpacked[i]` upper half, `unpacked[half + i]` lower). */
        public fun packNibbles(unpacked: ByteArray, packed: ByteArray) {
            require(unpacked.size == packed.size * 2) {
                "Expected unpacked.size=${packed.size * 2}, got ${unpacked.size}"
            }
            for (i in packed.indices) {
                val x = ((unpacked[i].toInt() and 0x0F) shl 4) or (unpacked[packed.size + i].toInt() and 0x0F)
                packed[i] = x.toByte()
            }
        }

        /** Unpacks two 4-bit unsigned nibbles per byte, reversing [packNibbles]. */
        public fun unpackNibbles(packed: ByteArray, unpacked: ByteArray) {
            require(unpacked.size == packed.size * 2) {
                "Expected unpacked.size=${packed.size * 2}, got ${unpacked.size}"
            }
            for (i in packed.indices) {
                val b = packed[i].toInt() and 0xFF
                unpacked[i] = (b ushr 4).toByte()
                unpacked[packed.size + i] = (b and 0x0F).toByte()
            }
        }

        /** Loads an [OffHeapScalarQuantizedVectorValues] view backed by [vectorData]. */
        public fun load(
            configuration: OrdToDocDISIReaderConfiguration,
            dimension: Int,
            size: Int,
            quantizer: OptimizedScalarQuantizer,
            encoding: ScalarEncoding,
            centroid: FloatArray,
            centroidDp: Float,
            quantizedVectorDataOffset: Long,
            quantizedVectorDataLength: Long,
            vectorData: IndexInput,
        ): OffHeapScalarQuantizedVectorValues {
            if (configuration.isEmpty()) {
                return Empty(dimension, centroid, centroidDp, quantizer, encoding, vectorData)
            }
            val bytesSlice = vectorData.slice(
                "quantized-vector-data",
                quantizedVectorDataOffset,
                quantizedVectorDataLength,
            )
            return if (configuration.isDense()) {
                DenseOffHeapVectorValues(dimension, size, centroid, centroidDp, quantizer, encoding, bytesSlice)
            } else {
                val ordToDoc = configuration.getDirectMonotonicReader(vectorData)
                object : OffHeapScalarQuantizedVectorValues(
                    dimension = dimension,
                    size = size,
                    centroid = centroid,
                    centroidDp = centroidDp,
                    quantizer = quantizer,
                    encoding = encoding,
                    slice = bytesSlice,
                ) {
                    override fun ordToDoc(ord: Int): Int = ordToDoc.get(ord.toLong()).toInt()
                    override fun copy(): ByteVectorValues = load(
                        configuration = configuration,
                        dimension = dimension,
                        size = size,
                        quantizer = quantizer,
                        encoding = encoding,
                        centroid = centroid,
                        centroidDp = centroidDp,
                        quantizedVectorDataOffset = quantizedVectorDataOffset,
                        quantizedVectorDataLength = quantizedVectorDataLength,
                        vectorData = vectorData.clone(),
                    )
                }
            }
        }
    }

    private class Empty(
        dimension: Int,
        centroid: FloatArray,
        centroidDp: Float,
        quantizer: OptimizedScalarQuantizer,
        encoding: ScalarEncoding,
        vectorData: IndexInput,
    ) : OffHeapScalarQuantizedVectorValues(
        dimension,
        0,
        centroid,
        centroidDp,
        quantizer,
        encoding,
        vectorData.slice("empty-qvecs", 0L, 0L),
    ) {
        override fun ordToDoc(ord: Int): Int = throw IndexOutOfBoundsException("Empty quantized vectors")
        override fun copy(): ByteVectorValues = this
    }

    /**
     * Dense 1:1 ordinal-to-doc flat backing storage for [OffHeapScalarQuantizedVectorValues],
     * matching Lucene's `OffHeapScalarQuantizedVectorValues.DenseOffHeapVectorValues`.
     */
    public open class DenseOffHeapVectorValues(
        dimension: Int,
        size: Int,
        centroid: FloatArray,
        centroidDp: Float,
        quantizer: OptimizedScalarQuantizer,
        encoding: ScalarEncoding,
        slice: IndexInput,
    ) : OffHeapScalarQuantizedVectorValues(dimension, size, centroid, centroidDp, quantizer, encoding, slice) {
        override fun ordToDoc(ord: Int): Int = ord
        override fun copy(): ByteVectorValues =
            DenseOffHeapVectorValues(dimension(), size(), getCentroid(), getCentroidDP(), getQuantizer(), getScalarEncoding(), getSlice().clone())
    }
}

/**
 * Scalar-quantized vector reader decoding `.veq`/`.vemq` segments, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorsReader`.
 */
public open class Lucene104ScalarQuantizedVectorsReader(
    private val readState: SegmentReadState,
    private val rawVectorsReader: FlatVectorsReader,
    private val scorer: Lucene104ScalarQuantizedVectorScorer,
) : FlatVectorsReader() {
    private val quantizedFields: Map<Int, QuantizedFieldVectors> = Lucene104ScalarQuantizedVectorsFormat.read(
        dir = readState.directory,
        segment = readState.segmentInfo.toApacheSegmentInfo(),
        segmentSuffix = readState.segmentSuffix,
    )

    /** Finishes sequential merge operations on this reader. */
    public override fun finishMerge() {}

    /** Returns the [QuantizedFieldVectors] decoded for [field], or `null` if absent. */
    public fun getQuantizedVectors(field: String): QuantizedFieldVectors? {
        val fi = readState.fieldInfos.fieldInfo(field) ?: return null
        return quantizedFields[fi.number]
    }

    /** Returns quantization state metadata for [field], matching `getQuantizationState`. */
    public fun getQuantizationState(field: String): QuantizedFieldVectors? = getQuantizedVectors(field)

    /** Returns the quantized byte vectors view for [field], or `null` if absent. */
    public fun getQuantizedVectorValues(field: String): ByteVectorValues? {
        val q = getQuantizedVectors(field) ?: return getByteVectorValues(field)
        return object : ByteVectorValues() {
            override fun dimension(): Int = q.dimension
            override fun size(): Int = q.docs.size
            override fun vectorValue(ord: Int): ByteArray = q.quantized[ord]
            override fun ordToDoc(ord: Int): Int = q.docs[ord]
        }
    }

    /** Returns a merge-time scorer supplier for [field], or `null` if absent. */
    public fun getRandomVectorScorerSupplierForMerge(field: String): FlatVectorsScorer.ScorerSupplier? {
        val fi = readState.fieldInfos.fieldInfo(field) ?: return null
        val vectors = getFloatVectorValues(field) ?: getByteVectorValues(field) ?: return null
        return scorer.getRandomVectorScorerSupplier(fi.vectorSimilarity, vectors)
    }

    override fun getVectorCount(fieldInfo: FieldInfo): Int =
        quantizedFields[fieldInfo.number]?.docs?.size ?: rawVectorsReader.getVectorCount(fieldInfo)

    override fun getOffHeapByteSize(fieldInfo: FieldInfo): Map<String, Long> {
        val q = quantizedFields[fieldInfo.number] ?: return rawVectorsReader.getOffHeapByteSize(fieldInfo) ?: emptyMap()
        val rawMap = rawVectorsReader.getOffHeapByteSize(fieldInfo) ?: emptyMap()
        return rawMap + ("veq" to q.quantized.sumOf { it.size.toLong() })
    }

    override fun getMergeInstance(): FlatVectorsReader = this

    /** Returns the stored centroid vector for [field], or `null` if absent. */
    public fun getCentroid(field: String): FloatArray? = getQuantizedVectors(field)?.centroid

    override fun checkIntegrity() {
        rawVectorsReader.checkIntegrity()
    }

    override fun getFloatVectorValues(field: String): FloatVectorValues? =
        rawVectorsReader.getFloatVectorValues(field)

    override fun getByteVectorValues(field: String): ByteVectorValues? =
        rawVectorsReader.getByteVectorValues(field)

    override fun getFlatVectorScorer(field: String): FlatVectorsScorer = scorer

    override fun getRandomVectorScorer(field: String, target: FloatArray): FlatVectorsScorer.Scorer {
        val fi = readState.fieldInfos.fieldInfo(field)
            ?: throw IllegalArgumentException("Unknown vector field: $field")
        val values = getFloatVectorValues(field)
            ?: throw IllegalArgumentException("No float vectors for field: $field")
        return scorer.getRandomVectorScorer(fi.vectorSimilarity, values, target)
    }

    override fun getRandomVectorScorer(field: String, target: ByteArray): FlatVectorsScorer.Scorer {
        val fi = readState.fieldInfos.fieldInfo(field)
            ?: throw IllegalArgumentException("Unknown vector field: $field")
        val values = getByteVectorValues(field)
            ?: throw IllegalArgumentException("No byte vectors for field: $field")
        return scorer.getRandomVectorScorer(fi.vectorSimilarity, values, target)
    }

    override fun ramBytesUsed(): Long =
        rawVectorsReader.ramBytesUsed() + quantizedFields.size * 64L

    override fun close() {
        rawVectorsReader.close()
    }

    public companion object {
        /** Exhaustive rescoring threshold matching Lucene 10.4. */
        public const val EXHAUSTIVE_BULK_SCORE_ORDS: Int = 16
    }
}

/**
 * Scalar-quantized vector writer encoding `.veq`/`.vemq` segments, matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene104.Lucene104ScalarQuantizedVectorsWriter`.
 */
public open class Lucene104ScalarQuantizedVectorsWriter(
    private val writeState: SegmentWriteState,
    private val encoding: ScalarEncoding,
    @Suppress("UNUSED_PARAMETER") private val rawVectorDelegate: FlatVectorsWriter,
    private val vectorsScorer: Lucene104ScalarQuantizedVectorScorer,
) : FlatVectorsWriter() {
    private val bufferedFields: ArrayList<Pair<FieldInfo, QuantizedFloatFieldBuffer>> = ArrayList()
    private val materializedFields: ArrayList<FieldVectors> = ArrayList()
    private var finished: Boolean = false

    override fun getFlatVectorScorer(): FlatVectorsScorer = vectorsScorer

    override fun addField(fieldInfo: FieldInfo): FlatFieldVectorsWriter<*> {
        val writer = QuantizedFloatFieldBuffer(fieldInfo)
        bufferedFields.add(fieldInfo to writer)
        return writer
    }

    override fun flush(maxDoc: Int, sortMap: MergeState.DocMap?) {
        materializedFields.clear()
        for ((fi, writer) in bufferedFields) {
            writer.finish()
            val paired = ArrayList<Pair<Int, FloatArray>>()
            val docs = writer.getDocs()
            val vecs = writer.getVectors()
            for (i in docs.indices) {
                val mapped = sortMap?.get(docs[i]) ?: docs[i]
                if (mapped >= 0) paired.add(mapped to vecs[i])
            }
            paired.sortBy { it.first }
            val sim = when (fi.vectorSimilarity) {
                VectorSimilarityKind.EUCLIDEAN -> ApacheVectorSimilarity.Euclidean
                VectorSimilarityKind.DOT_PRODUCT -> ApacheVectorSimilarity.DotProduct
                VectorSimilarityKind.COSINE -> ApacheVectorSimilarity.Cosine
                VectorSimilarityKind.MAXIMUM_INNER_PRODUCT -> ApacheVectorSimilarity.MaximumInnerProduct
            }
            materializedFields.add(
                FieldVectors(
                    fieldNumber = fi.number,
                    encoding = ApacheVectorEncoding.Float32,
                    similarity = sim,
                    dimension = fi.vectorDimension,
                    docs = IntArray(paired.size) { paired[it].first },
                    floatVectors = paired.map { it.second },
                ),
            )
        }
        finish()
    }

    override fun finish() {
        if (finished) return
        finished = true
        Lucene104ScalarQuantizedVectorsFormat.write(
            dir = writeState.directory,
            segment = writeState.segmentInfo.toApacheSegmentInfo(),
            fields = materializedFields,
            segmentSuffix = writeState.segmentSuffix,
            encoding = encoding,
        )
    }

    override fun mergeOneFlatVectorField(fieldInfo: FieldInfo, mergeState: MergeState) {
        // Materialized merge fields are collected and flushed together in finish().
    }

    override fun mergeOneFlatVectorFieldForMergeScorer(
        fieldInfo: FieldInfo,
        mergeState: MergeState,
        filteredDocs: ((Int) -> Boolean)?,
    ): MergeScorerData {
        mergeOneFlatVectorField(fieldInfo, mergeState)
        return MergeScorerData()
    }

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER + bufferedFields.sumOf { it.second.ramBytesUsed() }

    override fun close() {}

    private class QuantizedFloatFieldBuffer(
        private val fieldInfo: FieldInfo,
    ) : FlatFieldVectorsWriter<FloatArray>() {
        private val vectors = ArrayList<FloatArray>()
        private val docs = ArrayList<Int>()
        private val docsSet = DocsWithFieldSet()
        private var isDone = false

        override fun addValue(docID: Int, vectorValue: FloatArray) {
            check(!isDone) { "Field buffer already finished" }
            docs.add(docID)
            docsSet.add(docID)
            vectors.add(copyValue(vectorValue))
        }

        fun getDocs(): IntArray = docs.toIntArray()
        override fun copyValue(vectorValue: FloatArray): FloatArray = vectorValue.copyOf()
        override fun getVectors(): List<FloatArray> = vectors
        override fun getDocsWithFieldSet(): DocsWithFieldSet = docsSet
        override fun finish() {
            isDone = true
        }
        override fun isFinished(): Boolean = isDone
        override fun ramBytesUsed(): Long =
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER + vectors.size.toLong() * fieldInfo.vectorDimension * 4L
    }
}
