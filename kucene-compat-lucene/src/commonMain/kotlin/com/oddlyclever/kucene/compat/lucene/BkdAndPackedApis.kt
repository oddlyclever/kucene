package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput
import com.oddlyclever.kucene.store.RandomAccessInput

/** Lucene-named alias for [BkdConfig], matching `org.apache.lucene.util.bkd.BKDConfig`. */
public typealias BKDConfig = BkdConfig

/** Lucene-named alias for [BkdReader], matching `org.apache.lucene.util.bkd.BKDReader`. */
public typealias BKDReader = BkdReader

/** Lucene-named alias for [BkdWriter], matching `org.apache.lucene.util.bkd.BKDWriter`. */
public typealias BKDWriter = BkdWriter

/**
 * Streaming writer for fixed-width packed integers readable on the fly via [DirectReader],
 * matching Apache Lucene 10.6's `org.apache.lucene.util.packed.DirectWriter`.
 */
public class DirectWriter internal constructor(
    private val output: DataOutput,
    private val numValues: Long,
    private val bitsPerValue: Int,
) {
    private val bufferSize: Int
    private val buffer: LongArray
    private var bufferOffset: Int = 0
    private var count: Long = 0L
    private var finished: Boolean = false

    init {
        val rawBudget = (PackedInts.DEFAULT_BUFFER_SIZE * 8) / (64 + bitsPerValue)
        bufferSize = maxOf(64, (rawBudget + 63) and 0xFFFFFFC0.toInt())
        buffer = LongArray(bufferSize)
    }

    /** Appends [value] to the stream. */
    public fun add(value: Long) {
        check(!finished) { "DirectWriter is already finished" }
        if (bitsPerValue != 64) {
            val max = (1L shl bitsPerValue) - 1L
            require(value in 0L..max) { "Value $value out of range for $bitsPerValue bits" }
        }
        if (count >= numValues) {
            throw IllegalStateException("Writing past end of stream: expected $numValues")
        }
        buffer[bufferOffset++] = value
        count++
        if (bufferOffset == bufferSize) {
            flush(finalPadding = false)
        }
    }

    /** Flushes any buffered values and writes trailing padding bytes for safe word reads. */
    public fun finish() {
        check(!finished) { "DirectWriter is already finished" }
        if (count != numValues) {
            throw IllegalStateException("Wrong number of values added, expected: $numValues, got: $count")
        }
        flush(finalPadding = true)
        finished = true
    }

    private fun flush(finalPadding: Boolean) {
        if (bufferOffset == 0) {
            if (finalPadding) {
                repeat(paddingBytesNeeded(bitsPerValue)) { output.writeByte(0) }
            }
            return
        }
        val slice = buffer.copyOf(bufferOffset)
        if (finalPadding) {
            DirectPacked.write(output, slice, bitsPerValue)
        } else {
            val byteCount = ((slice.size.toLong() * bitsPerValue + 7L) / 8L).toInt()
            val bytes = ByteArray(byteCount)
            val mask = if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1L
            for (i in slice.indices) {
                val bit = i.toLong() * bitsPerValue
                var byteIndex = (bit ushr 3).toInt()
                val shift = (bit and 7L).toInt()
                val v = slice[i] and mask
                var remaining = bitsPerValue + shift
                val word = v shl shift
                val carry = if (shift == 0) 0L else v ushr (64 - shift)
                var produced = 0
                while (remaining > 0) {
                    val b = if (produced < 8) {
                        (word ushr (produced * 8)) and 0xFFL
                    } else {
                        (carry ushr ((produced - 8) * 8)) and 0xFFL
                    }
                    bytes[byteIndex] = (bytes[byteIndex].toInt() or b.toInt()).toByte()
                    byteIndex++
                    produced++
                    remaining -= 8
                }
            }
            output.writeBytes(bytes, 0, byteCount)
        }
        bufferOffset = 0
    }

    public companion object {
        /** Creates a [DirectWriter] writing [numValues] entries of width [bitsPerValue] to [output]. */
        public fun getInstance(output: DataOutput, numValues: Long, bitsPerValue: Int): DirectWriter {
            checkBitsPerValue(bitsPerValue)
            require(numValues >= 0L) { "numValues must be >= 0, got $numValues" }
            return DirectWriter(output, numValues, bitsPerValue)
        }

        /** Returns the supported bit width required to represent signed non-negative values `<= maxValue`. */
        public fun bitsRequired(maxValue: Long): Int {
            require(maxValue >= 0L) { "maxValue must be >= 0 (got: $maxValue)" }
            return unsignedBitsRequired(maxValue)
        }

        /** Returns the supported bit width required to represent unsigned values `<= maxValue`. */
        public fun unsignedBitsRequired(maxValue: Long): Int =
            DirectPacked.unsignedBitsRequired(maxValue)

        /** Returns the total number of bytes written for [numValues] entries at [bitsPerValue]. */
        public fun bytesRequired(numValues: Long, bitsPerValue: Int): Long {
            checkBitsPerValue(bitsPerValue)
            return DirectPacked.bytesRequired(numValues, bitsPerValue)
        }

        internal fun checkBitsPerValue(bitsPerValue: Int) {
            require(bitsPerValue in DirectPacked.SUPPORTED_BITS_PER_VALUE) {
                "Unsupported bitsPerValue $bitsPerValue. Did you use bitsRequired?"
            }
        }

        private fun paddingBytesNeeded(bitsPerValue: Int): Int {
            val paddingBits = when {
                bitsPerValue > 32 -> 64 - bitsPerValue
                bitsPerValue > 16 -> 32 - bitsPerValue
                bitsPerValue > 8 -> 16 - bitsPerValue
                else -> 0
            }
            return (paddingBits + 7) / 8
        }
    }
}

/**
 * Random-access reader over bit-packed streams written by [DirectWriter], matching Apache
 * Lucene 10.6's `org.apache.lucene.util.packed.DirectReader`.
 */
public open class DirectReader {
    public companion object {
        /** Returns a random-access [LongValues] reader at byte offset `0` in [slice]. */
        public fun getInstance(slice: RandomAccessInput, bitsPerValue: Int): LongValues =
            getInstance(slice, bitsPerValue, 0L)

        /** Returns a random-access [LongValues] reader starting at [offset] in [slice]. */
        public fun getInstance(
            slice: RandomAccessInput,
            bitsPerValue: Int,
            offset: Long,
        ): LongValues {
            DirectWriter.checkBitsPerValue(bitsPerValue)
            return RandomAccessDirectLongValues(slice, bitsPerValue, offset)
        }

        /** Returns a [LongValues] reader optimized for sequential merging from [offset]. */
        public fun getMergeInstance(
            slice: RandomAccessInput,
            bitsPerValue: Int,
            offset: Long,
        ): LongValues = getInstance(slice, bitsPerValue, offset)

        /** Returns a [LongValues] reader optimized for sequential merging of [numValues] items. */
        public fun getMergeInstance(
            slice: RandomAccessInput,
            bitsPerValue: Int,
            offset: Long,
            @Suppress("UNUSED_PARAMETER") numValues: Long,
        ): LongValues = getInstance(slice, bitsPerValue, offset)
    }

    private class RandomAccessDirectLongValues(
        private val slice: RandomAccessInput,
        private val bitsPerValue: Int,
        private val offset: Long,
    ) : LongValues() {
        private val mask: Long = if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1L

        override fun get(index: Long): Long {
            val bit = index * bitsPerValue
            val bytePos = offset + (bit ushr 3)
            val shift = (bit and 7L).toInt()
            val totalBits = shift + bitsPerValue
            val byteCount = (totalBits + 7) ushr 3
            var raw = 0L
            for (k in 0 until byteCount) {
                raw = raw or ((slice.readByte(bytePos + k).toLong() and 0xFFL) shl (8 * k))
            }
            val value = raw ushr shift
            return if (bitsPerValue == 64) value else value and mask
        }
    }
}

/**
 * Block-wise monotonic integer compressor writing metadata to [meta] and bit-packed deviations to
 * [data], matching Apache Lucene 10.6's `org.apache.lucene.util.packed.DirectMonotonicWriter`.
 */
public class DirectMonotonicWriter internal constructor(
    private val meta: IndexOutput,
    private val data: IndexOutput,
    private val numValues: Long,
    blockShift: Int,
) {
    private val baseDataPointer: Long = data.filePointer
    private val buffer: LongArray = LongArray(1 shl blockShift)
    private var bufferSize: Int = 0
    private var count: Long = 0L
    private var finished: Boolean = false
    private var previous: Long = Long.MIN_VALUE

    /** Appends monotonic [value] (`>= previous`). */
    public fun add(value: Long) {
        check(!finished) { "DirectMonotonicWriter is already finished" }
        require(value >= previous) { "Values do not come in order: $previous, $value" }
        if (count >= numValues) {
            throw IllegalStateException("Writing past end of stream: expected $numValues")
        }
        previous = value
        buffer[bufferSize++] = value
        count++
        if (bufferSize == buffer.size) {
            flush()
        }
    }

    /** Flushes remaining buffered values and completes both [meta] and [data] streams. */
    public fun finish() {
        check(!finished) { "DirectMonotonicWriter is already finished" }
        if (count != numValues) {
            throw IllegalStateException("Wrong number of values added, expected: $numValues, got: $count")
        }
        if (bufferSize > 0) {
            flush()
        }
        finished = true
    }

    private fun flush() {
        val n = bufferSize
        val avgInc = f32((buffer[n - 1] - buffer[0]).toDouble() / maxOf(1, n - 1))
        val adjusted = LongArray(n)
        var min = Long.MAX_VALUE
        for (i in 0 until n) {
            adjusted[i] = buffer[i] - f32(avgInc * f32(i.toFloat())).toLong()
            if (adjusted[i] < min) min = adjusted[i]
        }
        var maxDelta = 0L
        for (i in 0 until n) {
            adjusted[i] -= min
            maxDelta = maxDelta or adjusted[i]
        }
        meta.writeLong(min)
        meta.writeInt(avgInc.toRawBits())
        meta.writeLong(data.filePointer - baseDataPointer)
        if (maxDelta == 0L) {
            meta.writeByte(0)
        } else {
            val bits = DirectWriter.unsignedBitsRequired(maxDelta)
            val writer = DirectWriter.getInstance(data, n.toLong(), bits)
            for (i in 0 until n) {
                writer.add(adjusted[i])
            }
            writer.finish()
            meta.writeByte(bits.toByte())
        }
        bufferSize = 0
    }

    public companion object {
        /** Minimum supported `blockShift` (`2`). */
        public const val MIN_BLOCK_SHIFT: Int = 2

        /** Maximum supported `blockShift` (`22`). */
        public const val MAX_BLOCK_SHIFT: Int = 22

        /** Creates a [DirectMonotonicWriter] for [numValues] entries using [blockShift]. */
        public fun getInstance(
            metaOut: IndexOutput,
            dataOut: IndexOutput,
            numValues: Long,
            blockShift: Int,
        ): DirectMonotonicWriter {
            require(blockShift in MIN_BLOCK_SHIFT..MAX_BLOCK_SHIFT) {
                "blockShift must be in [$MIN_BLOCK_SHIFT-$MAX_BLOCK_SHIFT], got $blockShift"
            }
            require(numValues >= 0L) { "numValues must be >= 0, got $numValues" }
            return DirectMonotonicWriter(metaOut, dataOut, numValues, blockShift)
        }
    }
}

/**
 * Random-access reader over monotonic integer sequences written by [DirectMonotonicWriter],
 * matching Apache Lucene 10.6's `org.apache.lucene.util.packed.DirectMonotonicReader`.
 */
public class DirectMonotonicReader private constructor(
    private val blockShift: Int,
    private val readers: Array<LongValues>,
    private val mins: LongArray,
    private val avgs: FloatArray,
    private val bpvs: ByteArray,
) : LongValues() {
    private val blockMask: Long = (1L shl blockShift) - 1L

    /**
     * In-memory metadata for [DirectMonotonicReader] loaded from the `.meta` input.
     */
    public class Meta internal constructor(numValues: Long, internal val blockShift: Int) {
        internal val numBlocks: Int = run {
            var blocks = numValues ushr blockShift
            if ((blocks shl blockShift) < numValues) blocks += 1L
            blocks.toInt()
        }
        internal val mins: LongArray = LongArray(numBlocks)
        internal val avgs: FloatArray = FloatArray(numBlocks)
        internal val bpvs: ByteArray = ByteArray(numBlocks)
        internal val offsets: LongArray = LongArray(numBlocks)

        internal companion object {
            val SINGLE_ZERO_BLOCK: Meta = Meta(1L, 63)
        }
    }

    override fun get(index: Long): Long {
        val block = (index ushr blockShift).toInt()
        val blockIndex = index and blockMask
        val delta = readers[block].get(blockIndex)
        return mins[block] + f32(avgs[block] * f32(blockIndex.toFloat())).toLong() + delta
    }

    private fun getBounds(index: Long): Pair<Long, Long> {
        val block = (index ushr blockShift).toInt()
        val blockIndex = index and blockMask
        val lowerBound = mins[block] + f32(avgs[block] * f32(blockIndex.toFloat())).toLong()
        val upperBound = lowerBound + (1L shl bpvs[block].toInt()) - 1L
        return if (bpvs[block].toInt() == 64 || upperBound < lowerBound) {
            Long.MIN_VALUE to Long.MAX_VALUE
        } else {
            lowerBound to upperBound
        }
    }

    /**
     * Binary searches `[fromIndex, toIndex)` for [key], returning its index or `-(insertionPoint) - 1`
     * matching Lucene's `DirectMonotonicReader.binarySearch`.
     */
    public fun binarySearch(fromIndex: Long, toIndex: Long, key: Long): Long {
        require(fromIndex >= 0L && fromIndex <= toIndex) {
            "fromIndex=$fromIndex, toIndex=$toIndex"
        }
        var lo = fromIndex
        var hi = toIndex - 1L
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val (lower, upper) = getBounds(mid)
            if (upper < key) {
                lo = mid + 1L
            } else if (lower > key) {
                hi = mid - 1L
            } else {
                val midVal = get(mid)
                when {
                    midVal < key -> lo = mid + 1L
                    midVal > key -> hi = mid - 1L
                    else -> return mid
                }
            }
        }
        return -1L - lo
    }

    public companion object {
        /** Loads [Meta] from [metaIn] for [numValues] encoded with [blockShift]. */
        public fun loadMeta(metaIn: IndexInput, numValues: Long, blockShift: Int): Meta {
            var allZero = true
            val meta = Meta(numValues, blockShift)
            for (i in 0 until meta.numBlocks) {
                val min = metaIn.readLong()
                meta.mins[i] = min
                val avgInt = metaIn.readInt()
                meta.avgs[i] = Float.fromBits(avgInt)
                meta.offsets[i] = metaIn.readLong()
                val bpv = metaIn.readByte()
                meta.bpvs[i] = bpv
                allZero = allZero && min == 0L && avgInt == 0 && bpv == 0.toByte()
            }
            return if (allZero) Meta.SINGLE_ZERO_BLOCK else meta
        }

        /** Opens a [DirectMonotonicReader] over [data] using [meta]. */
        public fun getInstance(meta: Meta, data: RandomAccessInput): DirectMonotonicReader =
            getInstance(meta, data, merging = false)

        /** Opens a [DirectMonotonicReader] over [data] using [meta] and optional merge buffering. */
        public fun getInstance(
            meta: Meta,
            data: RandomAccessInput,
            merging: Boolean,
        ): DirectMonotonicReader {
            val readers = Array<LongValues>(meta.numBlocks) { i ->
                val bpv = meta.bpvs[i].toInt() and 0xFF
                if (bpv == 0) {
                    ZEROES
                } else if (merging && i < meta.numBlocks - 1) {
                    DirectReader.getMergeInstance(data, bpv, meta.offsets[i], 1L shl meta.blockShift)
                } else {
                    DirectReader.getInstance(data, bpv, meta.offsets[i])
                }
            }
            return DirectMonotonicReader(meta.blockShift, readers, meta.mins, meta.avgs, meta.bpvs)
        }
    }
}
