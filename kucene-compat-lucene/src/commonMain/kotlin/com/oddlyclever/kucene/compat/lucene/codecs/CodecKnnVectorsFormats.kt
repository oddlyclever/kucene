package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.NamedSPILoader
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.Float16VectorValues
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.KnnVectorValues.DocIndexIterator
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.SegmentReadState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import com.oddlyclever.kucene.store.index.VectorEncoding

/**
 * Encodes and decodes dense kNN vectors and HNSW graphs, matching Apache Lucene's
 * `org.apache.lucene.codecs.KnnVectorsFormat`.
 */
public abstract class KnnVectorsFormat protected constructor(
    private val name: String,
) : NamedSPILoader.NamedSPI {
    override fun getName(): String = name

    /** Opens a [KnnVectorsWriter] for [state]. */
    public abstract fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter

    /** Opens a [KnnVectorsReader] for [state]. */
    public abstract fun fieldsReader(state: SegmentReadState): KnnVectorsReader

    /** Returns the maximum vector dimensionality supported for [fieldName]. */
    public abstract fun getMaxDimensions(fieldName: String): Int

    override fun toString(): String = "KnnVectorsFormat(name=$name)"

    public companion object {
        /** Default maximum supported vector dimensionality (`1024`). */
        public const val DEFAULT_MAX_DIMENSIONS: Int = 1024

        private val loader: NamedSPILoader<KnnVectorsFormat> = NamedSPILoader()

        /** Shared empty [KnnVectorsFormat] supporting no indexed vector fields. */
        public val EMPTY: KnnVectorsFormat = object : KnnVectorsFormat("EMPTY") {
            override fun fieldsWriter(state: SegmentWriteState): KnnVectorsWriter =
                throw UnsupportedOperationException("KnnVectorsFormat.EMPTY cannot write")

            override fun fieldsReader(state: SegmentReadState): KnnVectorsReader = object : KnnVectorsReader() {
                override fun checkIntegrity() {}
                override fun getFloatVectorValues(field: String): FloatVectorValues? = null
                override fun getByteVectorValues(field: String): ByteVectorValues? = null
                override fun close() {}
            }

            override fun getMaxDimensions(fieldName: String): Int = 0
        }

        /** Looks up a registered [KnnVectorsFormat] by [name]. */
        public fun forName(name: String): KnnVectorsFormat = loader.lookup(name)

        /** Returns the set of all registered [KnnVectorsFormat] names. */
        public fun availableKnnVectorsFormats(): Set<String> = loader.availableServices()

        /** Registers [format] in the global kNN vectors format SPI loader. */
        public fun register(format: KnnVectorsFormat) {
            loader.register(format)
        }
    }
}

/**
 * Codec reader providing access to per-field vector values, matching Apache Lucene's
 * `org.apache.lucene.codecs.KnnVectorsReader`.
 */
public abstract class KnnVectorsReader protected constructor() : AutoCloseable {
    /** Verifies checksum integrity of vector storage files. */
    public abstract fun checkIntegrity()

    /** Returns [FloatVectorValues] for [field], or `null` if absent. */
    public abstract fun getFloatVectorValues(field: String): FloatVectorValues?

    /** Returns [ByteVectorValues] for [field], or `null` if absent. */
    public abstract fun getByteVectorValues(field: String): ByteVectorValues?

    /** Returns [Float16VectorValues] for [field], or `null` if absent. */
    public open fun getFloat16VectorValues(field: String): Float16VectorValues? = null

    /** Returns a reader instance optimized for merge iteration. */
    public open fun getMergeInstance(): KnnVectorsReader = this
}

/**
 * Streaming writer persisting vector fields during flush or merge, matching Apache Lucene's
 * `org.apache.lucene.codecs.KnnVectorsWriter`.
 */
public abstract class KnnVectorsWriter protected constructor() : AutoCloseable, Accountable {
    /** Registers a field writer for [fieldInfo]. */
    public abstract fun addField(fieldInfo: FieldInfo): KnnFieldVectorsWriter<*>

    /** Flushes all buffered vectors up to [maxDoc] with optional [sortMap] permutation. */
    public abstract fun flush(maxDoc: Int, sortMap: MergeState.DocMap?)

    /** Finalizes all written vector files. */
    public abstract fun finish()

    /** Merges a single vector field [fieldInfo] described by [mergeState]. */
    public open fun mergeOneField(fieldInfo: FieldInfo, mergeState: MergeState) {
        // Subclasses override with codec-specific merging.
    }
}

/**
 * Per-field accumulator accepting `(docID, vectorValue)` insertions during segment flush, matching
 * Apache Lucene's `org.apache.lucene.codecs.KnnFieldVectorsWriter`.
 */
public abstract class KnnFieldVectorsWriter<T> protected constructor() : Accountable {
    /** Records [vectorValue] for [docID]. */
    public abstract fun addValue(docID: Int, vectorValue: T)

    /** Returns an independent defensive copy of [vectorValue]. */
    public abstract fun copyValue(vectorValue: T): T
}

/**
 * Concrete [KnnVectorsWriter] buffering per-field float or byte vectors in RAM before flushing,
 * matching Apache Lucene's `org.apache.lucene.codecs.BufferingKnnVectorsWriter`.
 */
public open class BufferingKnnVectorsWriter(
    /** Write state for the segment being flushed. */
    protected val state: SegmentWriteState,
) : KnnVectorsWriter() {
    private val floatFields: MutableMap<String, BufferedFloatField> = LinkedHashMap()
    private val float16Fields: MutableMap<String, BufferedFloat16Field> = LinkedHashMap()
    private val byteFields: MutableMap<String, BufferedByteField> = LinkedHashMap()

    override fun addField(fieldInfo: FieldInfo): KnnFieldVectorsWriter<*> =
        when (fieldInfo.vectorEncoding) {
            VectorEncoding.BYTE -> BufferedByteField(fieldInfo).also { byteFields[fieldInfo.name] = it }
            VectorEncoding.FLOAT32 -> BufferedFloatField(fieldInfo).also { floatFields[fieldInfo.name] = it }
            VectorEncoding.FLOAT16 -> BufferedFloat16Field(fieldInfo).also { float16Fields[fieldInfo.name] = it }
        }

    override fun flush(maxDoc: Int, sortMap: MergeState.DocMap?) {
        for (field in floatFields.values) {
            writeField(field.fieldInfo, field.asValues(sortMap))
        }
        for (field in float16Fields.values) {
            writeField(field.fieldInfo, field.asValues(sortMap))
        }
        for (field in byteFields.values) {
            writeField(field.fieldInfo, field.asValues(sortMap))
        }
    }

    override fun finish() {}

    override fun close() {}

    override fun ramBytesUsed(): Long =
        floatFields.values.sumOf { it.ramBytesUsed() } +
            float16Fields.values.sumOf { it.ramBytesUsed() } +
            byteFields.values.sumOf { it.ramBytesUsed() }

    /** Codec hook writing buffered [floatVectorValues] for [fieldInfo]. */
    protected open fun writeField(fieldInfo: FieldInfo, floatVectorValues: FloatVectorValues) {}

    /** Codec hook writing buffered [float16VectorValues] for [fieldInfo]. */
    protected open fun writeField(fieldInfo: FieldInfo, float16VectorValues: Float16VectorValues) {}

    /** Codec hook writing buffered [byteVectorValues] for [fieldInfo]. */
    protected open fun writeField(fieldInfo: FieldInfo, byteVectorValues: ByteVectorValues) {}

    private class BufferedFloat16Field(
        val fieldInfo: FieldInfo,
    ) : KnnFieldVectorsWriter<ShortArray>() {
        val docs: ArrayList<Int> = ArrayList()
        val vectors: ArrayList<ShortArray> = ArrayList()

        override fun addValue(docID: Int, vectorValue: ShortArray) {
            docs.add(docID)
            vectors.add(copyValue(vectorValue))
        }

        override fun copyValue(vectorValue: ShortArray): ShortArray = vectorValue.copyOf()

        override fun ramBytesUsed(): Long =
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER +
                vectors.sumOf { RamUsageEstimator.sizeOf(it) }

        fun asValues(sortMap: MergeState.DocMap?): Float16VectorValues {
            val paired = docs.indices.map { idx ->
                val d = sortMap?.get(docs[idx]) ?: docs[idx]
                d to vectors[idx]
            }.sortedBy { it.first }
            return object : Float16VectorValues() {
                override fun dimension(): Int = fieldInfo.vectorDimension
                override fun size(): Int = paired.size
                override fun vectorValue(ord: Int): ShortArray = paired[ord].second
                override fun ordToDoc(ord: Int): Int = paired[ord].first
                override fun iterator(): DocIndexIterator = createSparseIterator()
            }
        }
    }

    private class BufferedFloatField(
        val fieldInfo: FieldInfo,
    ) : KnnFieldVectorsWriter<FloatArray>() {
        val docs: ArrayList<Int> = ArrayList()
        val vectors: ArrayList<FloatArray> = ArrayList()

        override fun addValue(docID: Int, vectorValue: FloatArray) {
            docs.add(docID)
            vectors.add(copyValue(vectorValue))
        }

        override fun copyValue(vectorValue: FloatArray): FloatArray = vectorValue.copyOf()

        override fun ramBytesUsed(): Long =
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER +
                vectors.sumOf { RamUsageEstimator.sizeOf(it) }

        fun asValues(sortMap: MergeState.DocMap?): FloatVectorValues {
            val paired = docs.indices.map { idx ->
                val d = sortMap?.get(docs[idx]) ?: docs[idx]
                d to vectors[idx]
            }.sortedBy { it.first }
            return object : FloatVectorValues() {
                override fun dimension(): Int = fieldInfo.vectorDimension
                override fun size(): Int = paired.size
                override fun vectorValue(ord: Int): FloatArray = paired[ord].second
                override fun ordToDoc(ord: Int): Int = paired[ord].first
                override fun iterator(): DocIndexIterator = createSparseIterator()
            }
        }
    }

    private class BufferedByteField(
        val fieldInfo: FieldInfo,
    ) : KnnFieldVectorsWriter<ByteArray>() {
        val docs: ArrayList<Int> = ArrayList()
        val vectors: ArrayList<ByteArray> = ArrayList()

        override fun addValue(docID: Int, vectorValue: ByteArray) {
            docs.add(docID)
            vectors.add(copyValue(vectorValue))
        }

        override fun copyValue(vectorValue: ByteArray): ByteArray = vectorValue.copyOf()

        override fun ramBytesUsed(): Long =
            RamUsageEstimator.NUM_BYTES_OBJECT_HEADER +
                vectors.sumOf { RamUsageEstimator.sizeOf(it) }

        fun asValues(sortMap: MergeState.DocMap?): ByteVectorValues {
            val paired = docs.indices.map { idx ->
                val d = sortMap?.get(docs[idx]) ?: docs[idx]
                d to vectors[idx]
            }.sortedBy { it.first }
            return object : ByteVectorValues() {
                override fun dimension(): Int = fieldInfo.vectorDimension
                override fun size(): Int = paired.size
                override fun vectorValue(ord: Int): ByteArray = paired[ord].second
                override fun ordToDoc(ord: Int): Int = paired[ord].first
                override fun iterator(): DocIndexIterator = createSparseIterator()
            }
        }
    }
}
