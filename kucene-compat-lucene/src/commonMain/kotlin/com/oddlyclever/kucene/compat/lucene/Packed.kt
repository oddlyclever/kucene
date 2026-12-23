package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.IndexOutput

/**
 * Fixed-width integer packing, byte-compatible with Lucene's `DirectWriter` and `DirectReader`: values
 * are packed as one continuous little-endian bit stream, `bitsPerValue` bits each, followed by enough
 * zero padding that a reader can always load a whole word around the last value.
 */
public object DirectPacked {
    /** Widths a direct-packed stream may use. */
    public val SUPPORTED_BITS_PER_VALUE: IntArray = intArrayOf(1, 2, 4, 8, 12, 16, 20, 24, 28, 32, 40, 48, 56, 64)

    /** Smallest supported width that holds every value up to [maxValue], read as unsigned. */
    public fun unsignedBitsRequired(maxValue: Long): Int {
        val bits = maxOf(1, 64 - maxValue.countLeadingZeroBits())
        return SUPPORTED_BITS_PER_VALUE.first { it >= bits }
    }

    /**
     * Writes [values] packed at [bitsPerValue] bits each, plus padding.
     *
     * @throws IllegalArgumentException if [bitsPerValue] is not supported.
     */
    public fun write(out: DataOutput, values: LongArray, bitsPerValue: Int) {
        require(bitsPerValue in SUPPORTED_BITS_PER_VALUE) { "Unsupported bitsPerValue $bitsPerValue" }
        val byteCount = ((values.size.toLong() * bitsPerValue + 7) / 8).toInt()
        val bytes = ByteArray(byteCount + 8)
        val mask = if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1
        for (i in values.indices) {
            val bit = i.toLong() * bitsPerValue
            var byteIndex = (bit ushr 3).toInt()
            val shift = (bit and 7).toInt()
            val v = values[i] and mask
            // Spread the value's bits across the bytes it covers, lowest bits first.
            var remaining = bitsPerValue + shift
            var word = v shl shift
            var carry = if (shift == 0) 0L else v ushr (64 - shift)
            var produced = 0
            while (remaining > 0) {
                val b = if (produced < 8) (word ushr (produced * 8)) and 0xFF else (carry ushr ((produced - 8) * 8)) and 0xFF
                bytes[byteIndex] = (bytes[byteIndex].toInt() or b.toInt()).toByte()
                byteIndex++
                produced++
                remaining -= 8
            }
        }
        out.writeBytes(bytes, 0, byteCount)
        repeat(paddingBytesNeeded(bitsPerValue)) { out.writeByte(0) }
    }

    /** Bytes [write] produces for [count] values at [bitsPerValue], padding included. */
    public fun bytesRequired(count: Long, bitsPerValue: Int): Long = (count * bitsPerValue + 7) / 8 + paddingBytesNeeded(bitsPerValue)

    /** Reads value [index] of a packed stream starting at [offset] in [input]. */
    public fun get(input: IndexInput, offset: Long, bitsPerValue: Int, index: Long): Long {
        val bit = index * bitsPerValue
        input.seek(offset + (bit ushr 3))
        val shift = (bit and 7).toInt()
        val totalBits = shift + bitsPerValue
        val byteCount = (totalBits + 7) / 8
        var raw = 0L
        for (k in 0 until byteCount) raw = raw or ((input.readByte().toLong() and 0xFF) shl (8 * k))
        val v = raw ushr shift
        return if (bitsPerValue == 64) v else v and ((1L shl bitsPerValue) - 1)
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

/**
 * Monotonic sequences packed in blocks, byte-compatible with Lucene's `DirectMonotonicWriter` and
 * `DirectMonotonicReader`.
 *
 * Each block of `2^blockShift` values is stored as deviations from a straight line: the metadata holds
 * the block's minimum, average increment and data offset and the deviations' width, and the data file
 * holds the deviations [DirectPacked].
 */
public object DirectMonotonic {
    /** Metadata of one packed sequence, as [readMeta] loads it. */
    public class Meta internal constructor(
        internal val blockShift: Int,
        internal val mins: LongArray,
        internal val avgs: FloatArray,
        internal val offsets: LongArray,
        internal val bitsPerValue: ByteArray,
    )

    /**
     * Writes the non-decreasing [values]: block metadata to [meta] and packed deviations to [data].
     *
     * @throws IllegalArgumentException if the values decrease or [blockShift] is outside 2..22.
     */
    public fun write(meta: DataOutput, data: IndexOutput, values: LongArray, blockShift: Int) {
        require(blockShift in 2..22) { "blockShift must be in [2-22], got $blockShift" }
        for (i in 1 until values.size) require(values[i] >= values[i - 1]) { "Values do not come in order: ${values[i - 1]}, ${values[i]}" }
        val base = data.filePointer
        val blockSize = 1 shl blockShift
        var start = 0
        while (start < values.size) {
            val end = minOf(values.size, start + blockSize)
            val buffer = values.copyOfRange(start, end)
            val n = buffer.size
            val avgInc = f32((buffer[n - 1] - buffer[0]).toDouble() / maxOf(1, n - 1))
            var min = Long.MAX_VALUE
            for (i in 0 until n) {
                buffer[i] -= f32(avgInc * f32(i.toFloat())).toLong()
                min = minOf(min, buffer[i])
            }
            var maxDelta = 0L
            for (i in 0 until n) {
                buffer[i] -= min
                maxDelta = maxDelta or buffer[i]
            }
            meta.writeLong(min)
            meta.writeInt(avgInc.toRawBits())
            meta.writeLong(data.filePointer - base)
            if (maxDelta == 0L) {
                meta.writeByte(0)
            } else {
                val bits = DirectPacked.unsignedBitsRequired(maxDelta)
                DirectPacked.write(data, buffer, bits)
                meta.writeByte(bits.toByte())
            }
            start = end
        }
    }

    /** Reads the metadata of a sequence of [numValues] values written with [blockShift]. */
    public fun readMeta(meta: DataInput, numValues: Long, blockShift: Int): Meta {
        val numBlocks = if (numValues == 0L) 0 else (((numValues - 1) ushr blockShift) + 1).toInt()
        val mins = LongArray(numBlocks)
        val avgs = FloatArray(numBlocks)
        val offsets = LongArray(numBlocks)
        val bits = ByteArray(numBlocks)
        for (b in 0 until numBlocks) {
            mins[b] = meta.readLong()
            avgs[b] = Float.fromBits(meta.readInt())
            offsets[b] = meta.readLong()
            bits[b] = meta.readByte()
        }
        return Meta(blockShift, mins, avgs, offsets, bits)
    }

    /** Returns value [index] of a sequence whose packed data starts at [dataOffset] in [data]. */
    public fun get(meta: Meta, data: IndexInput, dataOffset: Long, index: Long): Long {
        val block = (index ushr meta.blockShift).toInt()
        val inBlock = index and ((1L shl meta.blockShift) - 1)
        val bits = meta.bitsPerValue[block].toInt()
        val delta = if (bits == 0) 0L else DirectPacked.get(data, dataOffset + meta.offsets[block], bits, inBlock)
        return meta.mins[block] + f32(meta.avgs[block] * f32(inBlock.toFloat())).toLong() + delta
    }
}

/**
 * Group-varint encoding, byte-compatible with Lucene's `DataOutput.writeGroupVInts`: each group of four
 * ints is a flag byte (2 bits per int giving its byte length minus one) followed by the ints' bytes,
 * little-endian; a remainder of fewer than four ints is written as plain VInts.
 */
public object GroupVInt {
    /** Writes `values[0 until limit]`. */
    public fun write(out: DataOutput, values: IntArray, limit: Int) {
        var pos = 0
        val scratch = ByteArray(17)
        while (limit - pos >= 4) {
            var w = 1
            var flag = 0
            for (k in 0 until 4) {
                val v = values[pos + k]
                val n = numBytes(v)
                flag = flag or ((n - 1) shl (6 - 2 * k))
                for (b in 0 until n) scratch[w++] = (v ushr (8 * b)).toByte()
            }
            scratch[0] = flag.toByte()
            out.writeBytes(scratch, 0, w)
            pos += 4
        }
        while (pos < limit) out.writeVInt(values[pos++])
    }

    /** Reads [limit] ints into a new array. */
    public fun read(input: DataInput, limit: Int): IntArray = IntArray(limit).also { read(input, it, limit) }

    /** Reads [limit] ints into `dest[0 until limit]`. */
    public fun read(input: DataInput, dest: IntArray, limit: Int) {
        var pos = 0
        while (limit - pos >= 4) {
            val flag = input.readByte().toInt() and 0xFF
            for (k in 0 until 4) {
                val n = ((flag ushr (6 - 2 * k)) and 3) + 1
                var v = 0
                for (b in 0 until n) v = v or ((input.readByte().toInt() and 0xFF) shl (8 * b))
                dest[pos + k] = v
            }
            pos += 4
        }
        while (pos < limit) dest[pos++] = input.readVInt()
    }

    private fun numBytes(v: Int): Int = maxOf(1, 4 - (v.countLeadingZeroBits() ushr 3))
}
