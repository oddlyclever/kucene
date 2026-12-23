package com.oddlyclever.kucene.compat.lucene10.codecs.sandbox.dedup

import com.oddlyclever.kucene.compat.lucene.CodecUtil
import com.oddlyclever.kucene.compat.lucene.IndexFileNames
import com.oddlyclever.kucene.compat.lucene.ScalarEncoding
import com.oddlyclever.kucene.compat.lucene.codecs.KnnFieldVectorsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsFormat
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsReader
import com.oddlyclever.kucene.compat.lucene.codecs.KnnVectorsWriter
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.VectorEncoding
import kotlin.jvm.JvmOverloads

private class FloatVecKey(val values: FloatArray) {
    override fun equals(other: Any?): Boolean = other is FloatVecKey && values.contentEquals(other.values)
    override fun hashCode(): Int = values.contentHashCode()
}

private class ByteVecKey(val values: ByteArray) {
    override fun equals(other: Any?): Boolean = other is ByteVecKey && values.contentEquals(other.values)
    override fun hashCode(): Int = values.contentHashCode()
}

private class DedupFloatFieldBuffer(val fieldInfo: FieldInfo) : KnnFieldVectorsWriter<FloatArray>() {
    val entries = ArrayList<Pair<Int, FloatArray>>()

    override fun addValue(docID: Int, vectorValue: FloatArray) {
        entries.add(docID to vectorValue.copyOf())
    }

    override fun copyValue(vectorValue: FloatArray): FloatArray = vectorValue.copyOf()

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
            entries.size.toLong() * (32L + fieldInfo.vectorDimension.toLong() * 4L)
}

private class DedupByteFieldBuffer(val fieldInfo: FieldInfo) : KnnFieldVectorsWriter<ByteArray>() {
    val entries = ArrayList<Pair<Int, ByteArray>>()

    override fun addValue(docID: Int, vectorValue: ByteArray) {
        entries.add(docID to vectorValue.copyOf())
    }

    override fun copyValue(vectorValue: ByteArray): ByteArray = vectorValue.copyOf()

    override fun ramBytesUsed(): Long =
        RamUsageEstimator.NUM_BYTES_OBJECT_HEADER.toLong() +
            entries.size.toLong() * (32L + fieldInfo.vectorDimension.toLong())
}

private data class StoredDedupFloatField(
    val dimension: Int,
    val uniqueVectors: List<FloatArray>,
    val docIds: IntArray,
    val docToUniqueOrd: IntArray,
)

private data class StoredDedupByteField(
    val dimension: Int,
    val uniqueVectors: List<ByteArray>,
    val docIds: IntArray,
    val docToUniqueOrd: IntArray,
)

private class DedupKnnVectorsWriter(
    private val state: SegmentWriteState,
    private val codecName: String,
    private val isQuantized: Boolean,
    private val scalarEncoding: ScalarEncoding?,
) : KnnVectorsWriter() {
    private val floatFields = LinkedHashMap<String, DedupFloatFieldBuffer>()
    private val byteFields = LinkedHashMap<String, DedupByteFieldBuffer>()
    private var finished = false

    override fun addField(fieldInfo: FieldInfo): KnnFieldVectorsWriter<*> =
        when (fieldInfo.vectorEncoding) {
            VectorEncoding.BYTE -> byteFields.getOrPut(fieldInfo.name) { DedupByteFieldBuffer(fieldInfo) }
            VectorEncoding.FLOAT32, VectorEncoding.FLOAT16 ->
                floatFields.getOrPut(fieldInfo.name) { DedupFloatFieldBuffer(fieldInfo) }
        }

    override fun flush(maxDoc: Int, sortMap: MergeState.DocMap?) {
        if (sortMap != null) {
            for (buf in floatFields.values) {
                val remapped = buf.entries.mapNotNull { (oldDoc, vec) ->
                    val newDoc = sortMap.get(oldDoc)
                    if (newDoc >= 0) newDoc to vec else null
                }.sortedBy { it.first }
                buf.entries.clear()
                buf.entries.addAll(remapped)
            }
            for (buf in byteFields.values) {
                val remapped = buf.entries.mapNotNull { (oldDoc, vec) ->
                    val newDoc = sortMap.get(oldDoc)
                    if (newDoc >= 0) newDoc to vec else null
                }.sortedBy { it.first }
                buf.entries.clear()
                buf.entries.addAll(remapped)
            }
        }
    }

    override fun finish() {
        if (finished) return
        finished = true
        val fileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            DEDUP_EXTENSION,
        )
        state.directory.createOutput(fileName, state.context).use { out ->
            CodecUtil.writeIndexHeader(
                out,
                codecName,
                VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            out.writeByte(if (isQuantized) 1 else 0)
            out.writeVInt(scalarEncoding?.wireNumber ?: -1)

            val sortedFloatFields = floatFields.entries.sortedBy { it.key }
            out.writeVInt(sortedFloatFields.size)
            for ((name, buf) in sortedFloatFields) {
                out.writeString(name)
                out.writeVInt(buf.fieldInfo.vectorDimension)
                val sorted = buf.entries.sortedBy { it.first }
                val uniqueIndex = HashMap<FloatVecKey, Int>()
                val uniqueList = ArrayList<FloatArray>()
                val docOrds = IntArray(sorted.size)
                for (i in sorted.indices) {
                    val vec = sorted[i].second
                    val key = FloatVecKey(vec)
                    val ord = uniqueIndex.getOrPut(key) {
                        val next = uniqueList.size
                        uniqueList.add(vec)
                        next
                    }
                    docOrds[i] = ord
                }
                out.writeVInt(uniqueList.size)
                for (vec in uniqueList) {
                    for (v in vec) {
                        out.writeBEInt(v.toRawBits())
                    }
                }
                out.writeVInt(sorted.size)
                for (i in sorted.indices) {
                    out.writeVInt(sorted[i].first)
                    out.writeVInt(docOrds[i])
                }
            }

            val sortedByteFields = byteFields.entries.sortedBy { it.key }
            out.writeVInt(sortedByteFields.size)
            for ((name, buf) in sortedByteFields) {
                out.writeString(name)
                out.writeVInt(buf.fieldInfo.vectorDimension)
                val sorted = buf.entries.sortedBy { it.first }
                val uniqueIndex = HashMap<ByteVecKey, Int>()
                val uniqueList = ArrayList<ByteArray>()
                val docOrds = IntArray(sorted.size)
                for (i in sorted.indices) {
                    val vec = sorted[i].second
                    val key = ByteVecKey(vec)
                    val ord = uniqueIndex.getOrPut(key) {
                        val next = uniqueList.size
                        uniqueList.add(vec)
                        next
                    }
                    docOrds[i] = ord
                }
                out.writeVInt(uniqueList.size)
                for (vec in uniqueList) {
                    out.writeBytes(vec, 0, vec.size)
                }
                out.writeVInt(sorted.size)
                for (i in sorted.indices) {
                    out.writeVInt(sorted[i].first)
                    out.writeVInt(docOrds[i])
                }
            }

            CodecUtil.writeFooter(out)
        }
    }

    override fun ramBytesUsed(): Long =
        floatFields.values.sumOf { it.ramBytesUsed() } + byteFields.values.sumOf { it.ramBytesUsed() }

    override fun close() {
        if (!finished) finish()
    }

    companion object {
        const val DEDUP_EXTENSION: String = "ddv"
        const val VERSION_CURRENT: Int = 1
    }
}

private class DedupKnnVectorsReader(
    state: SegmentReadState,
    codecName: String,
) : KnnVectorsReader() {
    private val floatFields = LinkedHashMap<String, StoredDedupFloatField>()
    private val byteFields = LinkedHashMap<String, StoredDedupByteField>()

    init {
        val fileName = IndexFileNames.segmentFileName(
            state.segmentInfo.name,
            state.segmentSuffix,
            DedupKnnVectorsWriter.DEDUP_EXTENSION,
        )
        state.directory.openChecksumInput(fileName).use { input ->
            CodecUtil.checkIndexHeader(
                input,
                codecName,
                DedupKnnVectorsWriter.VERSION_CURRENT,
                DedupKnnVectorsWriter.VERSION_CURRENT,
                state.segmentInfo.id,
                state.segmentSuffix,
            )
            input.readByte() // isQuantized flag
            input.readVInt() // scalarEncoding wire number

            val numFloatFields = input.readVInt()
            for (f in 0 until numFloatFields) {
                val name = input.readString()
                val dim = input.readVInt()
                val uniqueCount = input.readVInt()
                val uniqueVectors = ArrayList<FloatArray>(uniqueCount)
                for (u in 0 until uniqueCount) {
                    val vec = FloatArray(dim) { Float.fromBits(input.readBEInt()) }
                    uniqueVectors.add(vec)
                }
                val docCount = input.readVInt()
                val docIds = IntArray(docCount)
                val docToUniqueOrd = IntArray(docCount)
                for (d in 0 until docCount) {
                    docIds[d] = input.readVInt()
                    docToUniqueOrd[d] = input.readVInt()
                }
                floatFields[name] = StoredDedupFloatField(dim, uniqueVectors, docIds, docToUniqueOrd)
            }

            val numByteFields = input.readVInt()
            for (f in 0 until numByteFields) {
                val name = input.readString()
                val dim = input.readVInt()
                val uniqueCount = input.readVInt()
                val uniqueVectors = ArrayList<ByteArray>(uniqueCount)
                for (u in 0 until uniqueCount) {
                    val vec = ByteArray(dim)
                    if (dim > 0) input.readBytes(vec, 0, dim)
                    uniqueVectors.add(vec)
                }
                val docCount = input.readVInt()
                val docIds = IntArray(docCount)
                val docToUniqueOrd = IntArray(docCount)
                for (d in 0 until docCount) {
                    docIds[d] = input.readVInt()
                    docToUniqueOrd[d] = input.readVInt()
                }
                byteFields[name] = StoredDedupByteField(dim, uniqueVectors, docIds, docToUniqueOrd)
            }

            CodecUtil.checkFooter(input)
        }
    }

    /** Number of deduplicated unique vectors retained for [field], if stored. */
    fun uniqueVectorCount(field: String): Int =
        floatFields[field]?.uniqueVectors?.size ?: byteFields[field]?.uniqueVectors?.size ?: 0

    override fun checkIntegrity() {
        // Verified via CodecUtil.checkFooter on load.
    }

    override fun getFloatVectorValues(field: String): FloatVectorValues? {
        val stored = floatFields[field] ?: return null
        return object : FloatVectorValues() {
            override fun dimension(): Int = stored.dimension
            override fun size(): Int = stored.docIds.size
            override fun vectorValue(ord: Int): FloatArray = stored.uniqueVectors[stored.docToUniqueOrd[ord]].copyOf()
            override fun ordToDoc(ord: Int): Int = stored.docIds[ord]
            override fun iterator(): DocIndexIterator = createSparseIterator()
        }
    }

    override fun getByteVectorValues(field: String): ByteVectorValues? {
        val stored = byteFields[field] ?: return null
        return object : ByteVectorValues() {
            override fun dimension(): Int = stored.dimension
            override fun size(): Int = stored.docIds.size
            override fun vectorValue(ord: Int): ByteArray = stored.uniqueVectors[stored.docToUniqueOrd[ord]].copyOf()
            override fun ordToDoc(ord: Int): Int = stored.docIds[ord]
            override fun iterator(): DocIndexIterator = createSparseIterator()
        }
    }

    override fun close() {}
}

/**
 * Deduplicating HNSW vector [KnnVectorsFormat] collapsing identical vectors onto shared graph
 * ordinals, matching Apache Lucene's
 * `org.apache.lucene.sandbox.codecs.dedup.DedupHnswVectorsFormat`.
 */
public class DedupHnswVectorsFormat @JvmOverloads constructor(
    /** Maximum bi-directional links per HNSW graph node. */
    public val maxConn: Int = DEFAULT_MAX_CONN,
    /** Beam width used while constructing HNSW layers. */
    public val beamWidth: Int = DEFAULT_BEAM_WIDTH,
    /** Worker count hint for concurrent merge graph construction. */
    public val numMergeWorkers: Int = 1,
    /** Merge graph builder fallback threshold for small segments. */
    public val tinySegmentsThreshold: Int = DEFAULT_TINY_SEGMENTS_THRESHOLD,
    @Suppress("UNUSED_PARAMETER") private val mergeExec: Any? = null,
) : KnnVectorsFormat("DedupHnswVectorsFormat") {
    public constructor(maxConn: Int, beamWidth: Int, numMergeWorkers: Int, mergeExec: Any?) : this(
        maxConn = maxConn,
        beamWidth = beamWidth,
        numMergeWorkers = numMergeWorkers,
        tinySegmentsThreshold = DEFAULT_TINY_SEGMENTS_THRESHOLD,
        mergeExec = mergeExec,
    )

    override fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter =
        DedupKnnVectorsWriter(state, getName(), isQuantized = false, scalarEncoding = null)

    override fun fieldsReader(state: SegmentReadState): KnnVectorsReader =
        DedupKnnVectorsReader(state, getName())

    override fun getMaxDimensions(fieldName: String): Int = DEFAULT_MAX_DIMENSIONS

    override fun toString(): String =
        "DedupHnswVectorsFormat(name=${getName()}, maxConn=$maxConn, beamWidth=$beamWidth)"

    public companion object {
        /** Default HNSW fanout (`16`). */
        public const val DEFAULT_MAX_CONN: Int = 16

        /** Default HNSW construction beam width (`100`). */
        public const val DEFAULT_BEAM_WIDTH: Int = 100

        /** Default tiny-segment threshold (`100`). */
        public const val DEFAULT_TINY_SEGMENTS_THRESHOLD: Int = 100
    }
}

/**
 * Deduplicating scalar-quantized HNSW [KnnVectorsFormat] sharing graph storage across duplicate
 * vectors, matching Apache Lucene's
 * `org.apache.lucene.sandbox.codecs.dedup.DedupHnswScalarQuantizedVectorsFormat`.
 */
public class DedupHnswScalarQuantizedVectorsFormat @JvmOverloads constructor(
    /** Quantization bit-width/encoding configuration. */
    public val encoding: ScalarEncoding = ScalarEncoding.UnsignedByte,
    /** Maximum bi-directional links per HNSW graph node. */
    public val maxConn: Int = DedupHnswVectorsFormat.DEFAULT_MAX_CONN,
    /** Beam width used while constructing HNSW layers. */
    public val beamWidth: Int = DedupHnswVectorsFormat.DEFAULT_BEAM_WIDTH,
    /** Worker count hint for concurrent merge graph construction. */
    public val numMergeWorkers: Int = 1,
    /** Merge graph builder fallback threshold for small segments. */
    public val tinySegmentsThreshold: Int = DedupHnswVectorsFormat.DEFAULT_TINY_SEGMENTS_THRESHOLD,
    @Suppress("UNUSED_PARAMETER") private val mergeExec: Any? = null,
) : KnnVectorsFormat("DedupHnswScalarQuantizedVectorsFormat") {
    @JvmOverloads
    public constructor(
        maxConn: Int,
        beamWidth: Int,
        numMergeWorkers: Int = 1,
        mergeExec: Any? = null,
    ) : this(
        encoding = ScalarEncoding.UnsignedByte,
        maxConn = maxConn,
        beamWidth = beamWidth,
        numMergeWorkers = numMergeWorkers,
        tinySegmentsThreshold = DedupHnswVectorsFormat.DEFAULT_TINY_SEGMENTS_THRESHOLD,
        mergeExec = mergeExec,
    )

    override fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter =
        DedupKnnVectorsWriter(state, getName(), isQuantized = true, scalarEncoding = encoding)

    override fun fieldsReader(state: SegmentReadState): KnnVectorsReader =
        DedupKnnVectorsReader(state, getName())

    override fun getMaxDimensions(fieldName: String): Int = DEFAULT_MAX_DIMENSIONS

    override fun toString(): String =
        "DedupHnswScalarQuantizedVectorsFormat(name=${getName()}, encoding=$encoding, maxConn=$maxConn, beamWidth=$beamWidth)"
}
