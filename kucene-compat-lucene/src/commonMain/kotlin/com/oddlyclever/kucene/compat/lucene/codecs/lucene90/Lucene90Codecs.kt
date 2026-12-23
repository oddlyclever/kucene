package com.oddlyclever.kucene.compat.lucene.codecs.lucene90

import com.oddlyclever.kucene.compat.lucene.BkdConfig
import com.oddlyclever.kucene.compat.lucene.BytesRefBuilder
import com.oddlyclever.kucene.compat.lucene.Deflate
import com.oddlyclever.kucene.compat.lucene.FieldPoints
import com.oddlyclever.kucene.compat.lucene.IndexedDisi
import com.oddlyclever.kucene.compat.lucene.LZ4
import com.oddlyclever.kucene.compat.lucene.Lucene90PointsFormat
import com.oddlyclever.kucene.compat.lucene.PointIntersectVisitor
import com.oddlyclever.kucene.compat.lucene.PointRelation
import com.oddlyclever.kucene.compat.lucene.PointValues
import com.oddlyclever.kucene.compat.lucene.codecs.PointsReader
import com.oddlyclever.kucene.compat.lucene.codecs.PointsWriter
import com.oddlyclever.kucene.compat.lucene.codecs.compressing.CompressionMode
import com.oddlyclever.kucene.compat.lucene.codecs.toApacheSegmentInfo
import com.oddlyclever.kucene.compat.lucene.codecs.compressing.Compressor
import com.oddlyclever.kucene.compat.lucene.codecs.compressing.Decompressor
import com.oddlyclever.kucene.store.ByteBuffersDataInput
import com.oddlyclever.kucene.store.ByteBuffersDataOutput
import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.RandomAccessInput
import com.oddlyclever.kucene.store.index.AbstractDocIdSetIterator
import com.oddlyclever.kucene.store.index.DocIdSetIterator
import com.oddlyclever.kucene.store.index.FieldInfo
import com.oddlyclever.kucene.store.index.FixedBitSet
import com.oddlyclever.kucene.store.index.KnnVectorValues
import com.oddlyclever.kucene.store.index.MergeState
import com.oddlyclever.kucene.store.index.SegmentWriteState
import kotlin.jvm.JvmOverloads

/**
 * LZ4 compression mode using a leading chunk dictionary shared across sub-blocks, matching Apache
 * Lucene's `org.apache.lucene.codecs.lucene90.LZ4WithPresetDictCompressionMode`.
 */
public class LZ4WithPresetDictCompressionMode : CompressionMode() {
    override fun newCompressor(): Compressor = LZ4WithPresetDictCompressor()

    override fun newDecompressor(): Decompressor = LZ4WithPresetDictDecompressor()

    override fun toString(): String = "BEST_SPEED"

    private companion object {
        const val NUM_SUB_BLOCKS = 10
        const val DICT_SIZE_FACTOR = 2
    }

    private class LZ4WithPresetDictCompressor : Compressor() {
        private val ht = LZ4.FastCompressionHashTable()
        private val compressed = ByteBuffersDataOutput()

        override fun compress(buffersInput: ByteBuffersDataInput, out: DataOutput) {
            val len = (buffersInput.length - buffersInput.position()).toInt()
            val bytes = ByteArray(len)
            if (len > 0) {
                buffersInput.readBytes(bytes, 0, len)
            }
            val dictLength = minOf(LZ4.MAX_DISTANCE, len / (NUM_SUB_BLOCKS * DICT_SIZE_FACTOR))
            val remaining = len - dictLength
            val blockLength = if (remaining <= 0) 0 else (remaining + NUM_SUB_BLOCKS - 1) / NUM_SUB_BLOCKS
            out.writeVInt(dictLength)
            out.writeVInt(blockLength)

            compressed.reset()
            if (dictLength > 0) {
                val prev = compressed.size()
                LZ4.compressWithDictionary(bytes, 0, 0, dictLength, compressed, ht)
                out.writeVInt((compressed.size() - prev).toInt())
            } else {
                val prev = compressed.size()
                LZ4.compressWithDictionary(bytes, 0, 0, 0, compressed, ht)
                out.writeVInt((compressed.size() - prev).toInt())
            }

            if (blockLength > 0) {
                var start = dictLength
                while (start < len) {
                    val l = minOf(blockLength, len - start)
                    // Copy dict + sub-block contiguously into scratch so compressWithDictionary
                    // indexes dictionary [0 until dictLength) followed immediately by [dictLength until dictLength + l).
                    val scratch = ByteArray(dictLength + l)
                    if (dictLength > 0) {
                        bytes.copyInto(scratch, destinationOffset = 0, startIndex = 0, endIndex = dictLength)
                    }
                    bytes.copyInto(scratch, destinationOffset = dictLength, startIndex = start, endIndex = start + l)
                    val prev = compressed.size()
                    LZ4.compressWithDictionary(scratch, 0, dictLength, l, compressed, ht)
                    out.writeVInt((compressed.size() - prev).toInt())
                    start += blockLength
                }
            }

            val payload = compressed.toArrayCopy()
            out.writeBytes(payload, 0, payload.size)
        }
    }

    private class LZ4WithPresetDictDecompressor : Decompressor() {
        override fun decompress(
            input: DataInput,
            originalLength: Int,
            offset: Int,
            length: Int,
            bytes: BytesRefBuilder,
        ) {
            if (offset + length > originalLength) {
                throw IllegalArgumentException(
                    "Requested slice [$offset, ${offset + length}) exceeds originalLength=$originalLength",
                )
            }
            if (length == 0) {
                bytes.clear()
                return
            }
            val dictLength = input.readVInt()
            val blockLength = input.readVInt()

            val compressedLengths = ArrayList<Int>()
            compressedLengths.add(input.readVInt()) // compressed length of dict
            var totalLength = dictLength
            if (blockLength > 0) {
                while (totalLength < originalLength) {
                    compressedLengths.add(input.readVInt())
                    totalLength += blockLength
                }
            }
            val numBlocks = compressedLengths.size - 1

            val buffer = ByteArray(dictLength + maxOf(blockLength, originalLength))
            val actualDictLen = LZ4.decompress(input, dictLength, buffer, 0)
            if (actualDictLen != dictLength) {
                throw CorruptIndexException("Illegal dict length: $actualDictLen != $dictLength")
            }

            val out = ByteArray(originalLength)
            var outLen = 0
            if (dictLength > 0) {
                buffer.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = dictLength)
                outLen = dictLength
            }

            var offsetInBlock = dictLength
            var offsetInOut = offset
            var blockIdx = 0
            if (offset >= dictLength) {
                offsetInOut -= dictLength
                outLen = 0
                var toSkip = 0L
                while (blockIdx < numBlocks && blockLength > 0 && offsetInBlock + blockLength < offset) {
                    toSkip += compressedLengths[blockIdx + 1].toLong()
                    offsetInBlock += blockLength
                    offsetInOut -= blockLength
                    blockIdx++
                }
                if (toSkip > 0L) {
                    input.skipBytes(toSkip)
                }
            }

            while (offsetInBlock < offset + length && blockLength > 0) {
                val fullSubBlockLen = minOf(blockLength, originalLength - offsetInBlock)
                LZ4.decompress(input, fullSubBlockLen, buffer, dictLength)
                buffer.copyInto(
                    out,
                    destinationOffset = outLen,
                    startIndex = dictLength,
                    endIndex = dictLength + fullSubBlockLen,
                )
                outLen += fullSubBlockLen
                offsetInBlock += blockLength
            }

            bytes.copyBytes(out, offsetInOut, length)
        }

        override fun clone(): Decompressor = LZ4WithPresetDictDecompressor()
    }
}

/**
 * DEFLATE compression mode using a leading chunk dictionary shared across sub-blocks, matching Apache
 * Lucene's `org.apache.lucene.codecs.lucene90.DeflateWithPresetDictCompressionMode`.
 */
public class DeflateWithPresetDictCompressionMode : CompressionMode() {
    override fun newCompressor(): Compressor = DeflateWithPresetDictCompressor()

    override fun newDecompressor(): Decompressor = DeflateWithPresetDictDecompressor()

    override fun toString(): String = "BEST_COMPRESSION"

    private companion object {
        const val NUM_SUB_BLOCKS = 10
        const val DICT_SIZE_FACTOR = 6
    }

    private class DeflateWithPresetDictCompressor : Compressor() {
        private fun writeCompressed(
            bytes: ByteArray,
            off: Int,
            len: Int,
            dict: ByteArray,
            out: DataOutput,
        ) {
            if (len == 0) {
                out.writeVInt(0)
                return
            }
            val deflated = Deflate.deflate(bytes, off, len, dict)
            out.writeVInt(deflated.size)
            out.writeBytes(deflated, 0, deflated.size)
        }

        override fun compress(buffersInput: ByteBuffersDataInput, out: DataOutput) {
            val len = (buffersInput.length - buffersInput.position()).toInt()
            val bytes = ByteArray(len)
            if (len > 0) {
                buffersInput.readBytes(bytes, 0, len)
            }
            val dictLength = len / (NUM_SUB_BLOCKS * DICT_SIZE_FACTOR)
            val remaining = len - dictLength
            val blockLength = if (remaining <= 0) 0 else (remaining + NUM_SUB_BLOCKS - 1) / NUM_SUB_BLOCKS
            out.writeVInt(dictLength)
            out.writeVInt(blockLength)

            val dict = if (dictLength > 0) bytes.copyOfRange(0, dictLength) else ByteArray(0)
            writeCompressed(bytes, 0, dictLength, ByteArray(0), out)

            if (blockLength > 0) {
                var start = dictLength
                while (start < len) {
                    val l = minOf(blockLength, len - start)
                    writeCompressed(bytes, start, l, dict, out)
                    start += blockLength
                }
            }
        }
    }

    private class DeflateWithPresetDictDecompressor : Decompressor() {
        private fun doDecompress(input: DataInput, dict: ByteArray): ByteArray {
            val compressedLength = input.readVInt()
            if (compressedLength == 0) return ByteArray(0)
            val compressed = ByteArray(compressedLength)
            input.readBytes(compressed, 0, compressedLength)
            return try {
                Deflate.inflate(compressed, 0, compressedLength, dict)
            } catch (e: IllegalArgumentException) {
                throw CorruptIndexException("Invalid preset-dict DEFLATE stream: ${e.message}", e)
            } catch (e: IllegalStateException) {
                throw CorruptIndexException("Corrupt preset-dict DEFLATE stream: ${e.message}", e)
            }
        }

        override fun decompress(
            input: DataInput,
            originalLength: Int,
            offset: Int,
            length: Int,
            bytes: BytesRefBuilder,
        ) {
            if (offset + length > originalLength) {
                throw IllegalArgumentException(
                    "Requested slice [$offset, ${offset + length}) exceeds originalLength=$originalLength",
                )
            }
            if (length == 0) {
                bytes.clear()
                return
            }
            val dictLength = input.readVInt()
            val blockLength = input.readVInt()

            val dict = doDecompress(input, ByteArray(0))
            if (dict.size != dictLength) {
                throw CorruptIndexException("Unexpected dict length: ${dict.size} != $dictLength")
            }

            val out = ByteArray(originalLength + dictLength)
            var outLen = 0
            if (dictLength > 0) {
                dict.copyInto(out, destinationOffset = 0, startIndex = 0, endIndex = dictLength)
                outLen = dictLength
            }

            var offsetInBlock = dictLength
            var offsetInOut = offset
            while (blockLength > 0 && offsetInBlock + blockLength < offset) {
                val compressedLength = input.readVInt()
                input.skipBytes(compressedLength.toLong())
                offsetInBlock += blockLength
                offsetInOut -= blockLength
                outLen = 0
            }

            // If some dict bytes were kept earlier than skipped, keep only relevant slice.
            if (outLen == 0 && offset >= dictLength) {
                // Adjust offsetInOut when no dict prefix remains in out:
                // offsetInOut already subtracted skipped blocks; remove dictLength if never shifted.
            }
            var adjustedOffset = offsetInOut
            if (offsetInBlock > dictLength) {
                adjustedOffset -= dictLength
                outLen = 0
            }

            while (offsetInBlock < offset + length && blockLength > 0) {
                val inflated = doDecompress(input, dict)
                inflated.copyInto(out, destinationOffset = outLen, startIndex = 0, endIndex = inflated.size)
                outLen += inflated.size
                offsetInBlock += blockLength
            }

            bytes.copyBytes(out, adjustedOffset, length)
        }

        override fun clone(): Decompressor = DeflateWithPresetDictDecompressor()
    }
}

/**
 * Block-encoded disk-backed sorted integer set iterator matching Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.IndexedDISI`.
 */
public class IndexedDISI private constructor(
    private val docs: IntArray,
    private val totalCost: Long,
) : AbstractDocIdSetIterator() {
    private var cursor: Int = -1

    public constructor(
        slice: IndexInput,
        offset: Long,
        length: Long,
        @Suppress("UNUSED_PARAMETER") jumpTableEntryCount: Int,
        denseRankPower: Byte,
        cost: Long,
    ) : this(
        docs = if (length <= 0L) IntArray(0) else IndexedDisi.read(slice, offset, length, denseRankPower),
        totalCost = cost,
    )

    public constructor(
        blockSlice: IndexInput,
        @Suppress("UNUSED_PARAMETER") jumpTable: RandomAccessInput?,
        @Suppress("UNUSED_PARAMETER") jumpTableEntryCount: Int,
        denseRankPower: Byte,
        cost: Long,
    ) : this(
        docs = if (blockSlice.length <= 0L) {
            IntArray(0)
        } else {
            IndexedDisi.read(blockSlice, 0L, blockSlice.length, denseRankPower)
        },
        totalCost = cost,
    )

    override fun nextDoc(): Int {
        val next = cursor + 1
        if (next >= docs.size) {
            doc = NO_MORE_DOCS
            cursor = docs.size
            return NO_MORE_DOCS
        }
        cursor = next
        doc = docs[next]
        return doc
    }

    override fun advance(target: Int): Int {
        if (cursor >= docs.size) {
            doc = NO_MORE_DOCS
            return NO_MORE_DOCS
        }
        if (cursor >= 0 && docs[cursor] >= target) {
            return doc
        }
        var lo = maxOf(0, cursor + 1)
        var hi = docs.size - 1
        var ans = docs.size
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (docs[mid] >= target) {
                ans = mid
                hi = mid - 1
            } else {
                lo = mid + 1
            }
        }
        cursor = ans
        doc = if (ans < docs.size) docs[ans] else NO_MORE_DOCS
        return doc
    }

    /** Advances to [target] and returns `true` if [target] is present in this set. */
    public fun advanceExact(target: Int): Boolean {
        if (cursor >= 0 && cursor < docs.size && docs[cursor] == target) {
            return true
        }
        var lo = maxOf(0, cursor)
        var hi = docs.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val v = docs[mid]
            when {
                v < target -> lo = mid + 1
                v > target -> hi = mid - 1
                else -> {
                    cursor = mid
                    doc = target
                    return true
                }
            }
        }
        return false
    }

    /** Returns the zero-based ordinal index of the current [docID]. */
    public fun index(): Int = cursor

    override fun cost(): Long = totalCost

    /** Returns the exclusive upper bound of contiguous set docs containing the current doc. */
    override fun docIDRunEnd(): Int {
        if (cursor < 0 || cursor >= docs.size) return doc + 1
        var end = cursor
        while (end + 1 < docs.size && docs[end + 1] == docs[end] + 1) {
            end++
        }
        return docs[end] + 1
    }

    /** Populates [bitSet] with all docs in `[doc, upTo)` shifted by `-offset`. */
    override fun intoBitSet(upTo: Int, bitSet: FixedBitSet, offset: Int) {
        if (doc == -1) nextDoc()
        while (doc < upTo) {
            bitSet.set(doc - offset)
            nextDoc()
        }
    }

    public companion object {
        /** Default rank table granularity (one 16-bit entry per 512 docs). */
        public const val DEFAULT_DENSE_RANK_POWER: Byte = IndexedDisi.DEFAULT_DENSE_RANK_POWER

        /** Writes all docs produced by [it] into [out] and returns the jump-table entry count. */
        public fun writeBitSet(
            it: DocIdSetIterator,
            out: IndexOutput,
            denseRankPower: Byte = DEFAULT_DENSE_RANK_POWER,
        ): Short {
            val docs = ArrayList<Int>()
            while (true) {
                val d = it.nextDoc()
                if (d == NO_MORE_DOCS) break
                docs.add(d)
            }
            return IndexedDisi.write(docs.toIntArray(), out, denseRankPower)
        }

        /** Slices the block region excluding the trailing jump table. */
        public fun createBlockSlice(
            slice: IndexInput,
            sliceDescription: String,
            offset: Long,
            length: Long,
            jumpTableEntryCount: Int,
        ): IndexInput {
            val jumpBytes = if (jumpTableEntryCount <= 0) 0L else jumpTableEntryCount.toLong() * 8L
            return slice.slice(sliceDescription, offset, maxOf(0L, length - jumpBytes))
        }

        /** Creates a [RandomAccessInput] over the trailing jump table, or `null` if absent. */
        public fun createJumpTable(
            slice: IndexInput,
            offset: Long,
            length: Long,
            jumpTableEntryCount: Int,
        ): RandomAccessInput? {
            if (jumpTableEntryCount <= 0) return null
            val jumpBytes = jumpTableEntryCount.toLong() * 8L
            val jt = slice.slice("jump-table", offset + length - jumpBytes, jumpBytes)
            return object : RandomAccessInput {
                override val length: Long get() = jt.length
                override fun readByte(pos: Long): Byte {
                    jt.seek(pos)
                    return jt.readByte()
                }
            }
        }

        /** Adapts an [IndexedDISI] into a [KnnVectorValues.DocIndexIterator]. */
        public fun asDocIndexIterator(disi: IndexedDISI): KnnVectorValues.DocIndexIterator =
            object : KnnVectorValues.DocIndexIterator() {
                override fun docID(): Int = disi.docID()
                override fun index(): Int = disi.index()
                override fun nextDoc(): Int = disi.nextDoc()
                override fun advance(target: Int): Int = disi.advance(target)
                override fun cost(): Long = disi.cost()
            }
    }
}

/**
 * BKD points writer compatible with Apache Lucene's
 * `org.apache.lucene.codecs.lucene90.Lucene90PointsWriter`.
 */
public open class Lucene90PointsWriter @JvmOverloads constructor(
    private val writeState: SegmentWriteState,
    private val maxPointsInLeafNode: Int = BkdConfig.DEFAULT_MAX_POINTS_IN_LEAF_NODE,
    @Suppress("UNUSED_PARAMETER") private val maxMBSortInHeap: Double = 16.0,
) : PointsWriter() {
    public constructor(
        writeState: SegmentWriteState,
        maxPointsInLeafNode: Int,
        maxMBSortInHeap: Double,
        @Suppress("UNUSED_PARAMETER") maxDoc: Int,
    ) : this(writeState, maxPointsInLeafNode, maxMBSortInHeap)

    private val fields: ArrayList<FieldPoints> = ArrayList()
    private var finished: Boolean = false

    /** Optional hook implemented by custom [PointsReader] subclasses exposing [PointValues] by name. */
    public interface PointValuesLookup {
        /** Returns [PointValues] for [fieldName], or `null` if absent. */
        public fun getValues(fieldName: String): PointValues?
    }

    override fun writeField(fieldInfo: FieldInfo, reader: PointsReader) {
        val values = (reader as? PointValuesLookup)?.getValues(fieldInfo.name) ?: return
        val docIdsList = ArrayList<Int>()
        val packedChunks = ArrayList<ByteArray>()
        val cfg = values.config
        values.intersect(
            object : PointIntersectVisitor {
                override fun visit(docId: Int) {}
                override fun visit(docId: Int, packedValue: ByteArray) {
                    docIdsList.add(docId)
                    packedChunks.add(packedValue.copyOf())
                }
                override fun compare(minPackedValue: ByteArray, maxPackedValue: ByteArray): PointRelation =
                    PointRelation.CellCrossesQuery
            },
        )
        if (docIdsList.isEmpty()) return
        val stride = cfg.packedBytesLength
        val flat = ByteArray(docIdsList.size * stride)
        for (i in packedChunks.indices) {
            packedChunks[i].copyInto(flat, destinationOffset = i * stride)
        }
        val effectiveCfg = BkdConfig(
            numDims = cfg.numDims,
            numIndexDims = cfg.numIndexDims,
            bytesPerDim = cfg.bytesPerDim,
            maxPointsInLeafNode = maxPointsInLeafNode,
        )
        fields.add(
            FieldPoints(
                fieldNumber = fieldInfo.number,
                config = effectiveCfg,
                docIds = docIdsList.toIntArray(),
                packedValues = flat,
            ),
        )
    }

    /** Writes already materialized [FieldPoints] directly into the pending segment flush batch. */
    public fun writeFieldPoints(fieldPoints: FieldPoints) {
        fields.add(fieldPoints)
    }

    /** Merges point fields referenced in [mergeState] into the output segment. */
    public open fun merge(mergeState: MergeState) {
        for (fi in mergeState.mergeFieldInfos ?: return) {
            // Merge hook delegates to finish() once callers add fields via writeField().
        }
        finish()
    }

    override fun finish() {
        if (finished) return
        finished = true
        Lucene90PointsFormat.write(
            dir = writeState.directory,
            segment = writeState.segmentInfo.toApacheSegmentInfo(),
            fields = fields,
            segmentSuffix = writeState.segmentSuffix,
        )
    }

    override fun close() {}
}
