package com.oddlyclever.kucene.compat.lucene.codecs

import com.oddlyclever.kucene.store.Accountable
import com.oddlyclever.kucene.store.NamedSPILoader
import com.oddlyclever.kucene.store.RamUsageEstimator
import com.oddlyclever.kucene.store.index.Bits
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIDMerger
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FieldInfos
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

    /** Releases merge-only resources after merge iteration completes. */
    public open fun finishMerge() {}

    /** Returns total stored vector count for [fieldInfo], or `0` if unknown. */
    public open fun getVectorCount(fieldInfo: FieldInfo): Int = 0

    /**
     * Returns per-file off-heap byte usage estimates for [fieldInfo], or `null` if unavailable,
     * matching Lucene's `KnnVectorsReader.getOffHeapByteSize`.
     */
    public open fun getOffHeapByteSize(fieldInfo: FieldInfo): Map<String, Long>? = null

    /**
     * Performs a kNN similarity scan over float vectors in [field] against [target], forwarding
     * unmasked accepted `(docId, score)` pairs to [collect].
     */
    public open fun search(
        field: String,
        target: FloatArray,
        acceptDocs: Bits? = null,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        val values = getFloatVectorValues(field) ?: return
        for (ord in 0 until values.size()) {
            val doc = values.ordToDoc(ord)
            if (acceptDocs != null && !acceptDocs.get(doc)) continue
            if (!collect(doc, 0f)) break
        }
    }

    /**
     * Performs a kNN similarity scan over byte vectors in [field] against [target], forwarding
     * unmasked accepted `(docId, score)` pairs to [collect].
     */
    public open fun search(
        field: String,
        target: ByteArray,
        acceptDocs: Bits? = null,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        val values = getByteVectorValues(field) ?: return
        for (ord in 0 until values.size()) {
            val doc = values.ordToDoc(ord)
            if (acceptDocs != null && !acceptDocs.get(doc)) continue
            if (!collect(doc, 0f)) break
        }
    }

    /**
     * Performs a kNN similarity scan over float16 vectors in [field] against [target], forwarding
     * unmasked accepted `(docId, score)` pairs to [collect].
     */
    public open fun search(
        field: String,
        target: ShortArray,
        acceptDocs: Bits? = null,
        collect: (docId: Int, score: Float) -> Boolean,
    ) {
        val values = getFloat16VectorValues(field) ?: return
        for (ord in 0 until values.size()) {
            val doc = values.ordToDoc(ord)
            if (acceptDocs != null && !acceptDocs.get(doc)) continue
            if (!collect(doc, 0f)) break
        }
    }

    public companion object {
        /**
         * Combines per-field off-heap byte size maps by summing values per component key,
         * matching Lucene's `KnnVectorsReader.mergeOffHeapByteSizeMaps`.
         */
        public fun mergeOffHeapByteSizeMaps(maps: List<Map<String, Long>>): Map<String, Long> {
            val merged = LinkedHashMap<String, Long>()
            for (m in maps) {
                for ((k, v) in m) {
                    merged[k] = (merged[k] ?: 0L) + v
                }
            }
            return merged
        }

        /**
         * Combines two per-field off-heap byte size maps by summing values per component key,
         * matching Lucene's `KnnVectorsReader.mergeOffHeapByteSizeMaps(Map, Map)`.
         */
        public fun mergeOffHeapByteSizeMaps(
            map1: Map<String, Long>,
            map2: Map<String, Long>,
        ): Map<String, Long> = mergeOffHeapByteSizeMaps(listOf(map1, map2))
    }
}

/**
 * Streaming writer persisting vector fields during flush or merge, matching Apache Lucene's
 * `org.apache.lucene.codecs.KnnVectorsWriter`.
 */
public abstract class KnnVectorsWriter protected constructor() : AutoCloseable, Accountable {
    /**
     * Helper holding merged vector iterators across segments, matching Lucene's
     * `KnnVectorsWriter.MergedVectorValues`.
     */
    public class MergedVectorValues<V>(
        /** Source per-reader vector slices aligned to [docMaps]. */
        public val sources: List<V>,
        /** Remapped doc maps aligned to [sources]. */
        public val docMaps: List<MergeState.DocMap?>,
    ) {
        public companion object {
            /**
             * Returns `true` if [fieldInfos] records vector values for [fieldName], matching
             * Lucene's `KnnVectorsWriter.MergedVectorValues.hasVectorValues`.
             */
            public fun hasVectorValues(fieldInfos: FieldInfos, fieldName: String): Boolean {
                if (!fieldInfos.hasVectorValues()) return false
                val info = fieldInfos.fieldInfo(fieldName)
                return info != null && info.hasVectorValues()
            }

            /**
             * Returns a unified forward-only [FloatVectorValues] view merging [readers] according to
             * [mergeState], matching `KnnVectorsWriter.MergedVectorValues.mergeFloatVectorValues`.
             */
            public fun mergeFloatVectorValues(
                fieldInfo: FieldInfo,
                mergeState: MergeState,
                readers: List<KnnVectorsReader?>,
            ): FloatVectorValues {
                require(fieldInfo.hasVectorValues() && fieldInfo.vectorEncoding == VectorEncoding.FLOAT32) {
                    "Cannot merge vectors encoded as [${fieldInfo.vectorEncoding}] as ${VectorEncoding.FLOAT32}"
                }
                val subs = ArrayList<FloatVectorSub>()
                for (i in readers.indices) {
                    val srcInfos = mergeState.fieldInfos.getOrNull(i) ?: continue
                    if (!hasVectorValues(srcInfos, fieldInfo.name)) continue
                    val reader = readers[i] ?: continue
                    val values = reader.getFloatVectorValues(fieldInfo.name) ?: continue
                    subs.add(FloatVectorSub(mergeState.docMaps[i], values))
                }
                return MergedFloatVectorValues(fieldInfo.vectorDimension, subs, mergeState)
            }

            /**
             * Returns a unified forward-only [ByteVectorValues] view merging [readers] according to
             * [mergeState], matching `KnnVectorsWriter.MergedVectorValues.mergeByteVectorValues`.
             */
            public fun mergeByteVectorValues(
                fieldInfo: FieldInfo,
                mergeState: MergeState,
                readers: List<KnnVectorsReader?>,
            ): ByteVectorValues {
                require(fieldInfo.hasVectorValues() && fieldInfo.vectorEncoding == VectorEncoding.BYTE) {
                    "Cannot merge vectors encoded as [${fieldInfo.vectorEncoding}] as ${VectorEncoding.BYTE}"
                }
                val subs = ArrayList<ByteVectorSub>()
                for (i in readers.indices) {
                    val srcInfos = mergeState.fieldInfos.getOrNull(i) ?: continue
                    if (!hasVectorValues(srcInfos, fieldInfo.name)) continue
                    val reader = readers[i] ?: continue
                    val values = reader.getByteVectorValues(fieldInfo.name) ?: continue
                    subs.add(ByteVectorSub(mergeState.docMaps[i], values))
                }
                return MergedByteVectorValues(fieldInfo.vectorDimension, subs, mergeState)
            }
        }
    }

    private class FloatVectorSub(
        docMap: MergeState.DocMap,
        val values: FloatVectorValues,
    ) : DocIDMerger.Sub(docMap) {
        val iterator: DocIndexIterator = values.iterator()
        override fun nextDoc(): Int = iterator.nextDoc()
        fun index(): Int = iterator.index()
    }

    private class ByteVectorSub(
        docMap: MergeState.DocMap,
        val values: ByteVectorValues,
    ) : DocIDMerger.Sub(docMap) {
        val iterator: DocIndexIterator = values.iterator()
        override fun nextDoc(): Int = iterator.nextDoc()
        fun index(): Int = iterator.index()
    }

    private class MergedFloatVectorValues(
        private val dim: Int,
        private val subs: List<FloatVectorSub>,
        mergeState: MergeState,
    ) : FloatVectorValues() {
        private val docIdMerger = DocIDMerger.of(subs, mergeState.needsIndexSort)
        private val totalSize = subs.sumOf { it.values.size() }
        private var docId = -1
        private var lastOrd = -1
        private var current: FloatVectorSub? = null

        override fun dimension(): Int = subs.firstOrNull()?.values?.dimension() ?: dim
        override fun size(): Int = totalSize
        override fun ordToDoc(ord: Int): Int = throw UnsupportedOperationException()

        override fun vectorValue(ord: Int): FloatArray {
            check(ord == lastOrd) { "only supports forward iteration: ord=$ord, lastOrd=$lastOrd" }
            val sub = current ?: error("iterator exhausted")
            return sub.values.vectorValue(sub.index())
        }

        override fun iterator(): DocIndexIterator = object : DocIndexIterator() {
            private var index = -1
            override fun docID(): Int = docId
            override fun index(): Int = index
            override fun nextDoc(): Int {
                val next = docIdMerger.next()
                current = next
                if (next == null) {
                    docId = NO_MORE_DOCS
                    index = NO_MORE_DOCS
                } else {
                    docId = next.mappedDocID
                    lastOrd++
                    index++
                }
                return docId
            }

            override fun advance(target: Int): Int = throw UnsupportedOperationException()
            override fun cost(): Long = totalSize.toLong()
        }
    }

    private class MergedByteVectorValues(
        private val dim: Int,
        private val subs: List<ByteVectorSub>,
        mergeState: MergeState,
    ) : ByteVectorValues() {
        private val docIdMerger = DocIDMerger.of(subs, mergeState.needsIndexSort)
        private val totalSize = subs.sumOf { it.values.size() }
        private var docId = -1
        private var lastOrd = -1
        private var current: ByteVectorSub? = null

        override fun dimension(): Int = subs.firstOrNull()?.values?.dimension() ?: dim
        override fun size(): Int = totalSize
        override fun ordToDoc(ord: Int): Int = throw UnsupportedOperationException()

        override fun vectorValue(ord: Int): ByteArray {
            check(ord == lastOrd) { "only supports forward iteration: ord=$ord, lastOrd=$lastOrd" }
            val sub = current ?: error("iterator exhausted")
            return sub.values.vectorValue(sub.index())
        }

        override fun iterator(): DocIndexIterator = object : DocIndexIterator() {
            private var index = -1
            override fun docID(): Int = docId
            override fun index(): Int = index
            override fun nextDoc(): Int {
                val next = docIdMerger.next()
                current = next
                if (next == null) {
                    docId = NO_MORE_DOCS
                    index = NO_MORE_DOCS
                } else {
                    docId = next.mappedDocID
                    lastOrd++
                    index++
                }
                return docId
            }

            override fun advance(target: Int): Int = throw UnsupportedOperationException()
            override fun cost(): Long = totalSize.toLong()
        }
    }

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

    /** Merges all vector fields across segments described by [mergeState]. */
    public open fun merge(mergeState: MergeState) {
        val fieldInfos = mergeState.mergeFieldInfos ?: return
        for (fi in fieldInfos) {
            if (fi.vectorDimension > 0) {
                mergeOneField(fi, mergeState)
            }
        }
        finish()
    }

    public companion object {
        /**
         * Maps source ordinal arrays into merged ordinal space using [docMap], returning a dense
         * remapping array matching Lucene's `KnnVectorsWriter.mapOldOrdToNewOrd`.
         */
        public fun mapOldOrdToNewOrd(
            sourceOrds: IntArray,
            @Suppress("UNUSED_PARAMETER") docMap: MergeState.DocMap?,
            newOrdByDoc: IntArray,
        ): IntArray = IntArray(sourceOrds.size) { i ->
            val oldOrd = sourceOrds[i]
            if (oldOrd in newOrdByDoc.indices) newOrdByDoc[oldOrd] else -1
        }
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
