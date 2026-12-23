package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.EndOfFileException
import com.oddlyclever.kucene.store.IndexInput

/**
 * Shared base class for fixed-block delta/monotonic packed 64-bit integer stream writers.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.AbstractBlockPackedWriter`.
 */
public abstract class AbstractBlockPackedWriter protected constructor(
    out: DataOutput,
    blockSize: Int,
) {
    /** Destination output stream updated by [reset]. */
    protected lateinit var out: DataOutput

    /** Current block staging buffer of length `blockSize`. */
    protected val values: LongArray

    /** Number of buffered entries pending in [values]. */
    protected var off: Int = 0

    /** Total number of values added via [add] so far. */
    protected var ord: Long = 0L

    /** Whether [finish] has already flushed the trailing block. */
    protected var finished: Boolean = false

    init {
        PackedInts.checkBlockSize(blockSize, MIN_BLOCK_SIZE, MAX_BLOCK_SIZE)
        resetInternal(out)
        values = LongArray(blockSize)
    }

    private fun resetInternal(newOut: DataOutput) {
        this.out = newOut
        off = 0
        ord = 0L
        finished = false
    }

    /** Resets this writer to emit a fresh stream into [out], retaining the configured block size. */
    public fun reset(out: DataOutput) {
        resetInternal(out)
    }

    private fun checkNotFinished() {
        if (finished) {
            throw IllegalStateException("Already finished")
        }
    }

    /** Appends [l] to the packed stream. */
    public open fun add(l: Long) {
        checkNotFinished()
        if (off == values.size) {
            flush()
        }
        values[off++] = l
        ++ord
    }

    /** Flushes any trailing buffered values and marks this writer finished until [reset]. */
    public fun finish() {
        checkNotFinished()
        if (off > 0) {
            flush()
        }
        finished = true
    }

    /** Returns the total number of values written so far. */
    public fun ord(): Long = ord

    /** Encodes and flushes the current buffered prefix `values[0 until off]`. */
    protected abstract fun flush()

    /** Writes `values[0 until off]` packed at [bitsRequired] bits per value (MSB-first byte-aligned). */
    protected fun writeValues(bitsRequired: Int) {
        val bitOut = PackedDataOutput(out)
        for (i in 0 until off) {
            bitOut.writeLong(values[i], bitsRequired)
        }
        bitOut.flush()
    }

    internal companion object {
        internal const val MIN_BLOCK_SIZE: Int = 64
        internal const val MAX_BLOCK_SIZE: Int = 1 shl (30 - 3)
        internal const val MIN_VALUE_EQUALS_0: Int = 1 shl 0
        internal const val BPV_SHIFT: Int = 1

        internal fun writeVLong(out: DataOutput, value: Long) {
            var k = 0
            var v = value
            while ((v and 0x7FL.inv()) != 0L && k++ < 8) {
                out.writeByte(((v and 0x7FL) or 0x80L).toByte())
                v = v ushr 7
            }
            out.writeByte(v.toByte())
        }

        internal fun zigZagEncode(n: Long): Long = (n shl 1) xor (n shr 63)

        internal fun zigZagDecode(n: Long): Long = (n ushr 1) xor -(n and 1L)
    }
}

/**
 * Streaming writer for large sequences of 64-bit integers encoded in fixed-size blocks using minimum
 * delta subtraction and minimal bit-width packing, wire-compatible with Lucene's [BlockPackedWriter].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.BlockPackedWriter`.
 */
public class BlockPackedWriter(
    out: DataOutput,
    blockSize: Int,
) : AbstractBlockPackedWriter(out, blockSize) {

    override fun flush() {
        var min = Long.MAX_VALUE
        var max = Long.MIN_VALUE
        for (i in 0 until off) {
            val v = values[i]
            if (v < min) min = v
            if (v > max) max = v
        }

        val delta = max - min
        val bitsRequired = if (delta == 0L) 0 else PackedInts.unsignedBitsRequired(delta)
        if (bitsRequired == 64) {
            min = 0L
        } else if (min > 0L) {
            min = maxOf(0L, max - PackedInts.maxValue(bitsRequired))
        }

        val token = (bitsRequired shl BPV_SHIFT) or (if (min == 0L) MIN_VALUE_EQUALS_0 else 0)
        out.writeByte(token.toByte())

        if (min != 0L) {
            writeVLong(out, zigZagEncode(min) - 1L)
        }

        if (bitsRequired > 0) {
            if (min != 0L) {
                for (i in 0 until off) {
                    values[i] -= min
                }
            }
            writeValues(bitsRequired)
        }

        off = 0
    }
}

/**
 * Sequential streaming reader and skipper over streams produced by [BlockPackedWriter].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.BlockPackedReaderIterator`.
 */
public class BlockPackedReaderIterator(
    input: DataInput,
    private val packedIntsVersion: Int,
    private val blockSize: Int,
    valueCount: Long,
) {
    private lateinit var input: DataInput
    private var valueCount: Long = 0L
    private val values: LongArray
    private var blocks: ByteArray? = null
    private var off: Int = 0
    private var ord: Long = 0L

    init {
        PackedInts.checkBlockSize(blockSize, AbstractBlockPackedWriter.MIN_BLOCK_SIZE, AbstractBlockPackedWriter.MAX_BLOCK_SIZE)
        this.values = LongArray(blockSize)
        resetInternal(input, valueCount)
    }

    private fun resetInternal(newInput: DataInput, newValueCount: Long) {
        require(newValueCount >= 0L) { "valueCount must be >= 0, got $newValueCount" }
        this.input = newInput
        this.valueCount = newValueCount
        off = blockSize
        ord = 0L
    }

    /** Resets this iterator to read [valueCount] values from [input] using the same [blockSize]. */
    public fun reset(input: DataInput, valueCount: Long) {
        resetInternal(input, valueCount)
    }

    /**
     * Skips [count] values ahead, bypassing compressed full blocks directly via seek/skip without
     * unpacking their elements.
     *
     * @throws EndOfFileException if `ord() + count > valueCount`.
     */
    public fun skip(count: Long) {
        require(count >= 0L) { "count must be >= 0, got $count" }
        if (ord + count > valueCount || ord + count < 0L) {
            throw EndOfFileException("Cannot skip $count values from ord=$ord with valueCount=$valueCount")
        }

        var rem = count
        val skipBuffer = minOf(rem, (blockSize - off).toLong()).toInt()
        off += skipBuffer
        ord += skipBuffer.toLong()
        rem -= skipBuffer.toLong()
        if (rem == 0L) {
            return
        }

        while (rem >= blockSize) {
            val token = input.readByte().toInt() and 0xFF
            val bitsPerValue = token ushr AbstractBlockPackedWriter.BPV_SHIFT
            if (bitsPerValue > 64) {
                throw CorruptIndexException("Corrupted bitsPerValue: $bitsPerValue")
            }
            if ((token and AbstractBlockPackedWriter.MIN_VALUE_EQUALS_0) == 0) {
                readVLong(input)
            }
            val blockBytes = PackedInts.byteCount(blockSize, bitsPerValue)
            skipBytes(blockBytes)
            ord += blockSize.toLong()
            rem -= blockSize.toLong()
        }
        if (rem == 0L) {
            return
        }

        refill()
        ord += rem
        off += rem.toInt()
    }

    private fun skipBytes(count: Long) {
        val current = input
        if (current is IndexInput) {
            current.seek(current.filePointer + count)
        } else {
            current.skipBytes(count)
        }
    }

    /**
     * Reads and returns the next 64-bit integer value.
     *
     * @throws EndOfFileException when all values have been read.
     */
    public fun next(): Long {
        if (ord == valueCount) {
            throw EndOfFileException("Reached end of packed stream at ord=$ord")
        }
        if (off == blockSize) {
            refill()
        }
        val value = values[off++]
        ++ord
        return value
    }

    /**
     * Reads between `1` and [count] values (bounded by remaining elements in the current block and
     * overall stream) and returns them as a `LongArray`.
     *
     * @throws EndOfFileException when all values have been read.
     */
    public fun next(count: Int): LongArray {
        require(count > 0) { "count must be > 0, got $count" }
        if (ord == valueCount) {
            throw EndOfFileException("Reached end of packed stream at ord=$ord")
        }
        if (off == blockSize) {
            refill()
        }
        val toRead = minOf(count.toLong(), minOf((blockSize - off).toLong(), valueCount - ord)).toInt()
        val result = values.copyOfRange(off, off + toRead)
        off += toRead
        ord += toRead.toLong()
        return result
    }

    private fun refill() {
        val token = input.readByte().toInt() and 0xFF
        val minEquals0 = (token and AbstractBlockPackedWriter.MIN_VALUE_EQUALS_0) != 0
        val bitsPerValue = token ushr AbstractBlockPackedWriter.BPV_SHIFT
        if (bitsPerValue > 64) {
            throw CorruptIndexException("Corrupted bitsPerValue: $bitsPerValue")
        }
        val minValue = if (minEquals0) 0L else AbstractBlockPackedWriter.zigZagDecode(1L + readVLong(input))
        val count = minOf(valueCount - ord, blockSize.toLong()).toInt()
        if (bitsPerValue == 0) {
            values.fill(minValue, 0, count)
        } else {
            val blockBytes = PackedInts.byteCount(count, bitsPerValue).toInt()
            var buf = blocks
            if (buf == null || buf.size < blockBytes) {
                buf = ByteArray(maxOf(blockBytes, blockSize))
                blocks = buf
            }
            input.readBytes(buf, 0, blockBytes)
            decodePackedBlock(buf, blockBytes, values, count, bitsPerValue)
            if (minValue != 0L) {
                for (i in 0 until count) {
                    values[i] += minValue
                }
            }
        }
        off = 0
    }

    /** Returns the 0-based ordinal of the next value to be read. */
    public fun ord(): Long = ord

    internal companion object {
        internal fun readVLong(input: DataInput): Long {
            var l = 0L
            var shift = 0
            while (shift < 56) {
                val b = input.readByte()
                l = l or ((b.toLong() and 0x7FL) shl shift)
                if (b >= 0) {
                    return l
                }
                shift += 7
            }
            return l or ((input.readByte().toLong() and 0xFFL) shl 56)
        }

        internal fun decodePackedBlock(
            bytes: ByteArray,
            byteLen: Int,
            dest: LongArray,
            count: Int,
            bitsPerValue: Int,
        ) {
            val reader = ByteArraySliceDataInput(bytes, byteLen)
            val bitIn = PackedDataInput(reader)
            for (i in 0 until count) {
                dest[i] = bitIn.readLong(bitsPerValue)
            }
        }
    }
}

private class ByteArraySliceDataInput(
    private val bytes: ByteArray,
    private val limit: Int,
) : DataInput() {
    private var pos: Int = 0

    override fun readByte(): Byte {
        if (pos >= limit) {
            throw EndOfFileException("Unexpected EOF at $pos/$limit")
        }
        return bytes[pos++]
    }

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        if (pos + length > limit) {
            throw EndOfFileException("Unexpected EOF at $pos+$length/$limit")
        }
        bytes.copyInto(dest, destinationOffset = offset, startIndex = pos, endIndex = pos + length)
        pos += length
    }
}

/**
 * Streaming writer for monotonically increasing non-negative 64-bit integer sequences using
 * per-block linear regression deltas, wire-compatible with Lucene's [MonotonicBlockPackedWriter].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.MonotonicBlockPackedWriter`.
 */
public class MonotonicBlockPackedWriter(
    out: DataOutput,
    blockSize: Int,
) : AbstractBlockPackedWriter(out, blockSize) {

    override fun add(l: Long) {
        require(l >= 0L) { "MonotonicBlockPackedWriter requires non-negative values, got $l" }
        super.add(l)
    }

    override fun flush() {
        val avg = if (off == 1) {
            0f
        } else {
            Float.fromBits(((values[off - 1] - values[0]).toFloat() / (off - 1)).toBits())
        }
        var min = values[0]
        for (i in 1 until off) {
            val actual = values[i]
            val exp = MonotonicBlockPackedReader.expected(min, avg, i)
            if (exp > actual) {
                min -= (exp - actual)
            }
        }

        var maxDelta = 0L
        for (i in 0 until off) {
            values[i] = values[i] - MonotonicBlockPackedReader.expected(min, avg, i)
            if (values[i] > maxDelta) {
                maxDelta = values[i]
            }
        }

        out.writeZLong(min)
        out.writeInt(avg.toBits())
        if (maxDelta == 0L) {
            out.writeVInt(0)
        } else {
            val bitsRequired = PackedInts.bitsRequired(maxDelta)
            out.writeVInt(bitsRequired)
            writeValues(bitsRequired)
        }

        off = 0
    }
}

/**
 * Random-access reader over streams produced by [MonotonicBlockPackedWriter].
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.MonotonicBlockPackedReader`.
 */
public class MonotonicBlockPackedReader private constructor(
    input: IndexInput,
    @Suppress("UNUSED_PARAMETER") packedIntsVersion: Int,
    blockSize: Int,
    private val valueCount: Long,
) : LongValues() {

    private val blockShift: Int = PackedInts.checkBlockSize(
        blockSize,
        AbstractBlockPackedWriter.MIN_BLOCK_SIZE,
        AbstractBlockPackedWriter.MAX_BLOCK_SIZE,
    )
    private val blockMask: Int = blockSize - 1
    private val minValues: LongArray
    private val averages: FloatArray
    private val subReaders: Array<LongValues>

    init {
        val numBlocks = PackedInts.numBlocks(valueCount, blockSize)
        minValues = LongArray(numBlocks)
        averages = FloatArray(numBlocks)
        subReaders = Array(numBlocks) { i ->
            minValues[i] = input.readZLong()
            averages[i] = Float.fromBits(input.readInt())
            val bitsPerValue = input.readVInt()
            if (bitsPerValue < 0 || bitsPerValue > 64) {
                throw CorruptIndexException("Corrupted bitsPerValue: $bitsPerValue")
            }
            if (bitsPerValue == 0) {
                ZEROES
            } else {
                val size = minOf(blockSize.toLong(), valueCount - i.toLong() * blockSize).toInt()
                val byteCount = PackedInts.byteCount(size, bitsPerValue).toInt()
                val blockBytes = ByteArray(byteCount)
                input.readBytes(blockBytes, 0, byteCount)
                ByteArrayPackedReader(blockBytes, bitsPerValue)
            }
        }
    }

    override fun get(index: Long): Long {
        val block = (index ushr blockShift).toInt()
        val idx = (index and blockMask.toLong()).toInt()
        return expected(minValues[block], averages[block], idx) + subReaders[block].get(idx.toLong())
    }

    /** Returns the total number of elements addressable by this reader. */
    public fun size(): Long = valueCount

    private class ByteArrayPackedReader(
        private val blocks: ByteArray,
        private val bitsPerValue: Int,
    ) : LongValues() {
        private val maskRight: Long =
            if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1L
        private val bpvMinusBlockSize: Int = bitsPerValue - 8

        override fun get(index: Long): Long {
            if (bitsPerValue == 64) {
                val off = (index * 8L).toInt()
                return ((blocks[off].toLong() and 0xFFL) shl 56) or
                    ((blocks[off + 1].toLong() and 0xFFL) shl 48) or
                    ((blocks[off + 2].toLong() and 0xFFL) shl 40) or
                    ((blocks[off + 3].toLong() and 0xFFL) shl 32) or
                    ((blocks[off + 4].toLong() and 0xFFL) shl 24) or
                    ((blocks[off + 5].toLong() and 0xFFL) shl 16) or
                    ((blocks[off + 6].toLong() and 0xFFL) shl 8) or
                    (blocks[off + 7].toLong() and 0xFFL)
            }
            val majorBitPos = index * bitsPerValue
            var blockOffset = (majorBitPos ushr 3).toInt()
            var endBits = (majorBitPos and 7L) + bpvMinusBlockSize
            if (endBits <= 0L) {
                return ((blocks[blockOffset].toLong() and 0xFFL) ushr (-endBits).toInt()) and maskRight
            }
            var value = ((blocks[blockOffset++].toLong() and 0xFFL) shl endBits.toInt()) and maskRight
            while (endBits > 8L) {
                endBits -= 8L
                value = value or ((blocks[blockOffset++].toLong() and 0xFFL) shl endBits.toInt())
            }
            return value or ((blocks[blockOffset].toLong() and 0xFFL) ushr (8 - endBits.toInt()))
        }
    }

    public companion object {
        internal fun expected(origin: Long, average: Float, index: Int): Long =
            origin + Float.fromBits((average * index.toFloat()).toBits()).toLong()

        /**
         * Reads a monotonic block-packed stream of [valueCount] elements with [blockSize] from
         * [input] into memory and returns a random-access [MonotonicBlockPackedReader].
         */
        public fun of(
            input: IndexInput,
            packedIntsVersion: Int,
            blockSize: Int,
            valueCount: Long,
        ): MonotonicBlockPackedReader =
            MonotonicBlockPackedReader(input, packedIntsVersion, blockSize, valueCount)
    }
}
