package com.oddlyclever.kucene.compat.lucene.codecs.lucene95

import com.oddlyclever.kucene.compat.lucene.DirectMonotonicReader
import com.oddlyclever.kucene.compat.lucene.DirectMonotonicWriter
import com.oddlyclever.kucene.compat.lucene.codecs.lucene90.IndexedDISI
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.RandomAccessInput
import com.oddlyclever.kucene.store.index.ByteVectorValues
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.DocsWithFieldSet
import com.oddlyclever.kucene.store.index.FloatVectorValues
import com.oddlyclever.kucene.store.index.KnnVectorValues
import com.oddlyclever.kucene.store.index.VectorEncoding

/**
 * Exposes the underlying random-access [IndexInput] slice backing an off-heap vector container,
 * matching Apache Lucene's `org.apache.lucene.codecs.lucene95.HasIndexSlice`.
 */
public interface HasIndexSlice {
    /** Returns the [IndexInput] slice backing this off-heap vector reader. */
    public fun getSlice(): IndexInput
}

/**
 * Metadata configuration encoding sparse, dense, or empty ordinal-to-doc mappings for vector
 * fields using [IndexedDISI] and [DirectMonotonicReader], matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene95.OrdToDocDISIReaderConfiguration`.
 */
public open class OrdToDocDISIReaderConfiguration internal constructor(
    public val size: Int,
    internal val jumpTableEntryCount: Short,
    internal val addressesOffset: Long,
    internal val addressesLength: Long,
    internal val docsWithFieldOffset: Long,
    internal val docsWithFieldLength: Long,
    internal val denseRankPower: Byte,
    internal val meta: DirectMonotonicReader.Meta?,
) {
    /** Returns `true` when the field contains no vectors (`docsWithFieldOffset == -2`). */
    public fun isEmpty(): Boolean = docsWithFieldOffset == -2L

    /** Returns `true` when every document in the segment has a vector (`docsWithFieldOffset == -1`). */
    public fun isDense(): Boolean = docsWithFieldOffset == -1L

    /** Opens an [IndexedDISI] over sparse document IDs in [slice]. */
    public fun getIndexedDISI(slice: IndexInput): IndexedDISI {
        require(docsWithFieldOffset > -1L) { "Field is not sparse (docsWithFieldOffset=$docsWithFieldOffset)" }
        return IndexedDISI(
            slice = slice,
            offset = docsWithFieldOffset,
            length = docsWithFieldLength,
            jumpTableEntryCount = jumpTableEntryCount.toInt(),
            denseRankPower = denseRankPower,
            cost = size.toLong(),
        )
    }

    /** Opens a [DirectMonotonicReader] mapping dense vector ordinals to document IDs in [slice]. */
    public fun getDirectMonotonicReader(slice: IndexInput): DirectMonotonicReader {
        val monotonicMeta = checkNotNull(meta) { "Sparse ord-to-doc DirectMonotonic meta is absent" }
        val dataSlice = slice.slice("addresses", addressesOffset, addressesLength)
        val ra = object : RandomAccessInput {
            override val length: Long get() = dataSlice.length
            override fun readByte(pos: Long): Byte {
                dataSlice.seek(pos)
                return dataSlice.readByte()
            }
        }
        return DirectMonotonicReader.getInstance(monotonicMeta, ra)
    }

    public companion object {
        /** Writes ordinal-to-doc metadata into [outputMeta] and sparse tables into [vectorData]. */
        public fun writeStoredMeta(
            directMonotonicBlockShift: Int,
            outputMeta: IndexOutput,
            vectorData: IndexOutput,
            count: Int,
            maxDoc: Int,
            docsWithField: DocsWithFieldSet,
        ) {
            when {
                count == 0 -> {
                    outputMeta.writeLong(-2L)
                    outputMeta.writeLong(0L)
                    outputMeta.writeShort(-1)
                    outputMeta.writeByte(-1)
                }
                count == maxDoc -> {
                    outputMeta.writeLong(-1L)
                    outputMeta.writeLong(0L)
                    outputMeta.writeShort(-1)
                    outputMeta.writeByte(-1)
                }
                else -> {
                    val offset = vectorData.filePointer
                    outputMeta.writeLong(offset)
                    val jumpTableEntryCount = IndexedDISI.writeBitSet(
                        it = docsWithField.iterator(),
                        out = vectorData,
                        denseRankPower = IndexedDISI.DEFAULT_DENSE_RANK_POWER,
                    )
                    outputMeta.writeLong(vectorData.filePointer - offset)
                    outputMeta.writeShort(jumpTableEntryCount)
                    outputMeta.writeByte(IndexedDISI.DEFAULT_DENSE_RANK_POWER)

                    val start = vectorData.filePointer
                    outputMeta.writeLong(start)
                    outputMeta.writeVInt(directMonotonicBlockShift)
                    val ordToDocWriter = DirectMonotonicWriter.getInstance(
                        metaOut = outputMeta,
                        dataOut = vectorData,
                        numValues = count.toLong(),
                        blockShift = directMonotonicBlockShift,
                    )
                    val it = docsWithField.iterator()
                    while (true) {
                        val doc = it.nextDoc()
                        if (doc == DocIdSetIterator.NO_MORE_DOCS) break
                        ordToDocWriter.add(doc.toLong())
                    }
                    ordToDocWriter.finish()
                    outputMeta.writeLong(vectorData.filePointer - start)
                }
            }
        }

        /** Reads [OrdToDocDISIReaderConfiguration] from [inputMeta] for a field of [size] vectors. */
        public fun fromStoredMeta(inputMeta: IndexInput, size: Int): OrdToDocDISIReaderConfiguration {
            val docsWithFieldOffset = inputMeta.readLong()
            val docsWithFieldLength = inputMeta.readLong()
            val jumpTableEntryCount = inputMeta.readShort()
            val denseRankPower = inputMeta.readByte()
            var addressesOffset = 0L
            var blockShift = 0
            var meta: DirectMonotonicReader.Meta? = null
            var addressesLength = 0L
            if (docsWithFieldOffset > -1L) {
                addressesOffset = inputMeta.readLong()
                blockShift = inputMeta.readVInt()
                meta = DirectMonotonicReader.loadMeta(inputMeta, size.toLong(), blockShift)
                addressesLength = inputMeta.readLong()
            }
            return OrdToDocDISIReaderConfiguration(
                size = size,
                jumpTableEntryCount = jumpTableEntryCount,
                addressesOffset = addressesOffset,
                addressesLength = addressesLength,
                docsWithFieldOffset = docsWithFieldOffset,
                docsWithFieldLength = docsWithFieldLength,
                denseRankPower = denseRankPower,
                meta = meta,
            )
        }
    }
}

/**
 * Off-heap slice-backed [FloatVectorValues] reader matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene95.OffHeapFloatVectorValues`.
 */
public abstract class OffHeapFloatVectorValues protected constructor(
    private val dimension: Int,
    private val size: Int,
    private val slice: IndexInput,
) : FloatVectorValues(), HasIndexSlice {
    protected val byteSize: Int = dimension * Float.SIZE_BYTES
    private val valueScratch: FloatArray = FloatArray(dimension)

    override fun dimension(): Int = dimension

    override fun size(): Int = size

    override fun getSlice(): IndexInput = slice

    override fun vectorValue(ord: Int): FloatArray {
        slice.seek(ord.toLong() * byteSize.toLong())
        for (i in 0 until dimension) {
            valueScratch[i] = Float.fromBits(slice.readInt())
        }
        return valueScratch.copyOf()
    }

    override fun prefetch(ordsToPrefetch: IntArray?, numOrds: Int) {}

    public companion object {
        /** Loads an [OffHeapFloatVectorValues] view backed by [vectorData] according to [configuration]. */
        public fun load(
            configuration: OrdToDocDISIReaderConfiguration,
            @Suppress("UNUSED_PARAMETER") vectorEncoding: VectorEncoding,
            dimension: Int,
            vectorDataOffset: Long,
            vectorDataLength: Long,
            vectorData: IndexInput,
        ): OffHeapFloatVectorValues {
            if (configuration.isEmpty()) {
                return Empty(dimension, vectorData)
            }
            val bytesSlice = vectorData.slice("vector-data", vectorDataOffset, vectorDataLength)
            return if (configuration.isDense()) {
                DenseOffHeapVectorValues(dimension, configuration.size, bytesSlice)
            } else {
                Sparse(dimension, configuration.size, bytesSlice, configuration, vectorData)
            }
        }
    }

    private class Empty(dimension: Int, backing: IndexInput) :
        OffHeapFloatVectorValues(dimension, 0, backing.slice("empty-float-vectors", 0L, 0L)) {
        override fun ordToDoc(ord: Int): Int = throw IndexOutOfBoundsException("Empty vectors")
        override fun iterator(): DocIndexIterator = KnnVectorValues.fromDISI(DocIdSetIterator.empty())
        override fun copy(): FloatVectorValues = this
    }

    /**
     * Dense 1:1 ordinal-to-doc flat backing storage for [OffHeapFloatVectorValues], matching
     * Lucene's `OffHeapFloatVectorValues.DenseOffHeapVectorValues`.
     */
    public class DenseOffHeapVectorValues(dimension: Int, size: Int, slice: IndexInput) :
        OffHeapFloatVectorValues(dimension, size, slice) {
        override fun ordToDoc(ord: Int): Int = ord
        override fun copy(): FloatVectorValues = DenseOffHeapVectorValues(dimension(), size(), getSlice().clone())
    }

    private class Sparse(
        dimension: Int,
        size: Int,
        slice: IndexInput,
        private val configuration: OrdToDocDISIReaderConfiguration,
        private val vectorData: IndexInput,
    ) : OffHeapFloatVectorValues(dimension, size, slice) {
        private val disi = configuration.getIndexedDISI(vectorData)
        private val ordToDocReader = configuration.getDirectMonotonicReader(vectorData)

        override fun ordToDoc(ord: Int): Int = ordToDocReader.get(ord.toLong()).toInt()
        override fun iterator(): DocIndexIterator = IndexedDISI.asDocIndexIterator(disi)
        override fun copy(): FloatVectorValues =
            Sparse(dimension(), size(), getSlice().clone(), configuration, vectorData.clone())
    }
}

/**
 * Off-heap slice-backed [ByteVectorValues] reader matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene95.OffHeapByteVectorValues`.
 */
public abstract class OffHeapByteVectorValues protected constructor(
    private val dimension: Int,
    private val size: Int,
    private val slice: IndexInput,
) : ByteVectorValues(), HasIndexSlice {
    protected val byteSize: Int = dimension
    private val valueScratch: ByteArray = ByteArray(dimension)

    override fun dimension(): Int = dimension

    override fun size(): Int = size

    override fun getSlice(): IndexInput = slice

    override fun vectorValue(ord: Int): ByteArray {
        slice.seek(ord.toLong() * byteSize.toLong())
        slice.readBytes(valueScratch, 0, dimension)
        return valueScratch.copyOf()
    }

    override fun prefetch(ordsToPrefetch: IntArray?, numOrds: Int) {}

    public companion object {
        /** Loads an [OffHeapByteVectorValues] view backed by [vectorData] according to [configuration]. */
        public fun load(
            configuration: OrdToDocDISIReaderConfiguration,
            @Suppress("UNUSED_PARAMETER") vectorEncoding: VectorEncoding,
            dimension: Int,
            vectorDataOffset: Long,
            vectorDataLength: Long,
            vectorData: IndexInput,
        ): OffHeapByteVectorValues {
            if (configuration.isEmpty()) {
                return Empty(dimension, vectorData)
            }
            val bytesSlice = vectorData.slice("vector-data", vectorDataOffset, vectorDataLength)
            return if (configuration.isDense()) {
                DenseOffHeapVectorValues(dimension, configuration.size, bytesSlice)
            } else {
                Sparse(dimension, configuration.size, bytesSlice, configuration, vectorData)
            }
        }
    }

    private class Empty(dimension: Int, backing: IndexInput) :
        OffHeapByteVectorValues(dimension, 0, backing.slice("empty-byte-vectors", 0L, 0L)) {
        override fun ordToDoc(ord: Int): Int = throw IndexOutOfBoundsException("Empty vectors")
        override fun iterator(): DocIndexIterator = KnnVectorValues.fromDISI(DocIdSetIterator.empty())
        override fun copy(): ByteVectorValues = this
    }

    /**
     * Dense 1:1 ordinal-to-doc flat backing storage for [OffHeapByteVectorValues], matching
     * Lucene's `OffHeapByteVectorValues.DenseOffHeapVectorValues`.
     */
    public class DenseOffHeapVectorValues(dimension: Int, size: Int, slice: IndexInput) :
        OffHeapByteVectorValues(dimension, size, slice) {
        override fun ordToDoc(ord: Int): Int = ord
        override fun copy(): ByteVectorValues = DenseOffHeapVectorValues(dimension(), size(), getSlice().clone())
    }

    private class Sparse(
        dimension: Int,
        size: Int,
        slice: IndexInput,
        private val configuration: OrdToDocDISIReaderConfiguration,
        private val vectorData: IndexInput,
    ) : OffHeapByteVectorValues(dimension, size, slice) {
        private val disi = configuration.getIndexedDISI(vectorData)
        private val ordToDocReader = configuration.getDirectMonotonicReader(vectorData)

        override fun ordToDoc(ord: Int): Int = ordToDocReader.get(ord.toLong()).toInt()
        override fun iterator(): DocIndexIterator = IndexedDISI.asDocIndexIterator(disi)
        override fun copy(): ByteVectorValues =
            Sparse(dimension(), size(), getSlice().clone(), configuration, vectorData.clone())
    }
}
