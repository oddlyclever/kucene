package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.EndOfFileException
import com.oddlyclever.kucene.store.LongsRef
import kotlin.math.ceil

/**
 * Random-access sequence of 64-bit integers indexed by a 64-bit ordinal (`0 <= index < size`).
 *
 * Ports Apache Lucene's `org.apache.lucene.util.LongValues`.
 */
public abstract class LongValues {
    /** Returns the value stored at [index]. */
    public abstract fun get(index: Long): Long

    public companion object {
        /** Shared [LongValues] instance returning `0L` for every index. */
        public val ZEROES: LongValues = object : LongValues() {
            override fun get(index: Long): Long = 0L
        }
    }
}

/**
 * Factory and helper utilities for fixed-bit-width and compact packed integer arrays.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.PackedInts`.
 */
public object PackedInts {
    /** Binary format version for monotonic arrays without zigzag encoding (`2`). */
    public const val VERSION_MONOTONIC_WITHOUT_ZIGZAG: Int = 2

    /** Earliest supported PackedInts binary format version (`2`). */
    public const val VERSION_START: Int = VERSION_MONOTONIC_WITHOUT_ZIGZAG

    /** Binary format version compatible with Apache Lucene 10.6 `PackedInts`. */
    public const val VERSION_CURRENT: Int = VERSION_MONOTONIC_WITHOUT_ZIGZAG

    /** Codec identifier string written by Lucene `PackedInts` streams. */
    public const val CODEC_NAME: String = "PackedInts"

    /** Acceptable overhead ratio optimizing solely for minimal memory footprint (`0f`). */
    public const val COMPACT: Float = 0f

    /** Balanced default acceptable overhead ratio (`0.25f`). */
    public const val DEFAULT: Float = 0.25f

    /** Higher-throughput acceptable overhead ratio (`0.5f`). */
    public const val FAST: Float = 0.5f

    /** Highest-speed acceptable overhead ratio (`7f`). */
    public const val FASTEST: Float = 7f

    /** Default temporary buffer size for bulk packed copies. */
    public const val DEFAULT_BUFFER_SIZE: Int = 1024

    /** Validates that [version] lies in `[VERSION_START, VERSION_CURRENT]`. */
    public fun checkVersion(version: Int) {
        if (version < VERSION_START) {
            throw IllegalArgumentException(
                "Version is too old, should be at least $VERSION_START (got $version)",
            )
        } else if (version > VERSION_CURRENT) {
            throw IllegalArgumentException(
                "Version is too new, should be at most $VERSION_CURRENT (got $version)",
            )
        }
    }

    /**
     * Wire format used to serialize packed integer sequences, matching Apache Lucene's
     * `PackedInts.Format`.
     */
    public enum class Format(
        /** Numeric wire ID for this format (`0` or `1`). */
        public val id: Int,
    ) {
        /** Compact bit-packed format storing values contiguously without intra-block padding. */
        PACKED(0) {
            override fun byteCount(packedIntsVersion: Int, valueCount: Int, bitsPerValue: Int): Long =
                ceil((valueCount.toDouble() * bitsPerValue) / 8.0).toLong()
        },

        /**
         * Word-aligned format padding unused high bits inside each 64-bit word.
         */
        PACKED_SINGLE_BLOCK(1) {
            override fun longCount(packedIntsVersion: Int, valueCount: Int, bitsPerValue: Int): Int {
                val valuesPerBlock = 64 / bitsPerValue
                return ceil(valueCount.toDouble() / valuesPerBlock).toInt()
            }

            override fun isSupported(bitsPerValue: Int): Boolean =
                bitsPerValue in SINGLE_BLOCK_SUPPORTED

            override fun overheadPerValue(bitsPerValue: Int): Float {
                require(isSupported(bitsPerValue)) { "Unsupported bitsPerValue for PACKED_SINGLE_BLOCK: $bitsPerValue" }
                val valuesPerBlock = 64 / bitsPerValue
                val overhead = 64 % bitsPerValue
                return overhead.toFloat() / valuesPerBlock
            }
        };

        /**
         * Returns the encoded byte length for [valueCount] integers of width [bitsPerValue].
         */
        public open fun byteCount(packedIntsVersion: Int, valueCount: Int, bitsPerValue: Int): Long =
            8L * longCount(packedIntsVersion, valueCount, bitsPerValue)

        /**
         * Returns the number of 64-bit words required to store [valueCount] integers of width
         * [bitsPerValue].
         */
        public open fun longCount(packedIntsVersion: Int, valueCount: Int, bitsPerValue: Int): Int =
            ((byteCount(packedIntsVersion, valueCount, bitsPerValue) + 7L) ushr 3).toInt()

        /** Returns `true` if [bitsPerValue] is valid for this format. */
        public open fun isSupported(bitsPerValue: Int): Boolean = bitsPerValue in 1..64

        /** Returns the average padding bits wasted per value for [bitsPerValue]. */
        public open fun overheadPerValue(bitsPerValue: Int): Float {
            require(isSupported(bitsPerValue)) { "Unsupported bitsPerValue: $bitsPerValue" }
            return 0f
        }

        /** Returns [overheadPerValue]`(bitsPerValue) / bitsPerValue`. */
        public fun overheadRatio(bitsPerValue: Int): Float {
            require(isSupported(bitsPerValue)) { "Unsupported bitsPerValue: $bitsPerValue" }
            return overheadPerValue(bitsPerValue) / bitsPerValue
        }

        public companion object {
            internal val SINGLE_BLOCK_SUPPORTED: Set<Int> =
                setOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 16, 21, 32)

            /** Looks up a [Format] by numeric [id], throwing [IllegalArgumentException] if unknown. */
            public fun byId(id: Int): Format =
                entries.firstOrNull { it.id == id }
                    ?: throw IllegalArgumentException("Unknown format id: $id")
        }
    }

    /**
     * Pairs a [Format] with the selected bit width per value, matching `PackedInts.FormatAndBits`.
     */
    public data class FormatAndBits(
        public val format: Format,
        public val bitsPerValue: Int,
    )

    /**
     * Selects the fastest [FormatAndBits] whose per-value overhead stays within
     * [acceptableOverheadRatio], matching `PackedInts.fastestFormatAndBits`.
     */
    public fun fastestFormatAndBits(
        valueCount: Int,
        bitsPerValue: Int,
        acceptableOverheadRatio: Float,
    ): FormatAndBits {
        var clamped = maxOf(COMPACT, acceptableOverheadRatio)
        clamped = minOf(FASTEST, clamped)
        val acceptableOverheadPerValue = clamped * bitsPerValue
        val maxBitsPerValue = bitsPerValue + acceptableOverheadPerValue.toInt()
        val actualBitsPerValue = when {
            bitsPerValue <= 8 && maxBitsPerValue >= 8 -> 8
            bitsPerValue <= 16 && maxBitsPerValue >= 16 -> 16
            bitsPerValue <= 32 && maxBitsPerValue >= 32 -> 32
            bitsPerValue <= 64 && maxBitsPerValue >= 64 -> 64
            else -> bitsPerValue
        }
        return FormatAndBits(Format.PACKED, actualBitsPerValue)
    }

    /**
     * Bulk decoder unpacking fixed-width integers from `LongArray` or `ByteArray` blocks,
     * matching Apache Lucene's `PackedInts.Decoder`.
     */
    public interface Decoder {
        /** Minimum number of 64-bit word blocks decoded per iteration. */
        public fun longBlockCount(): Int

        /** Number of values stored in [longBlockCount] 64-bit word blocks. */
        public fun longValueCount(): Int

        /** Minimum number of byte blocks decoded per iteration. */
        public fun byteBlockCount(): Int

        /** Number of values stored in [byteBlockCount] byte blocks. */
        public fun byteValueCount(): Int

        /** Decodes `iterations * longValueCount()` values from [blocks] into [values]. */
        public fun decode(blocks: LongArray, blocksOffset: Int, values: LongArray, valuesOffset: Int, iterations: Int)

        /** Decodes `iterations * byteValueCount()` values from byte [blocks] into [values]. */
        public fun decode(blocks: ByteArray, blocksOffset: Int, values: LongArray, valuesOffset: Int, iterations: Int)

        /** Decodes `iterations * longValueCount()` values from [blocks] into `IntArray` [values]. */
        public fun decode(blocks: LongArray, blocksOffset: Int, values: IntArray, valuesOffset: Int, iterations: Int)

        /** Decodes `iterations * byteValueCount()` values from byte [blocks] into `IntArray` [values]. */
        public fun decode(blocks: ByteArray, blocksOffset: Int, values: IntArray, valuesOffset: Int, iterations: Int)
    }

    /**
     * Bulk encoder packing fixed-width integers into `LongArray` or `ByteArray` blocks,
     * matching Apache Lucene's `PackedInts.Encoder`.
     */
    public interface Encoder {
        /** Minimum number of 64-bit word blocks encoded per iteration. */
        public fun longBlockCount(): Int

        /** Number of values stored in [longBlockCount] 64-bit word blocks. */
        public fun longValueCount(): Int

        /** Minimum number of byte blocks encoded per iteration. */
        public fun byteBlockCount(): Int

        /** Number of values stored in [byteBlockCount] byte blocks. */
        public fun byteValueCount(): Int

        /** Encodes `iterations * longValueCount()` values from [values] into word [blocks]. */
        public fun encode(values: LongArray, valuesOffset: Int, blocks: LongArray, blocksOffset: Int, iterations: Int)

        /** Encodes `iterations * byteValueCount()` values from [values] into byte [blocks]. */
        public fun encode(values: LongArray, valuesOffset: Int, blocks: ByteArray, blocksOffset: Int, iterations: Int)

        /** Encodes `iterations * longValueCount()` ints from [values] into word [blocks]. */
        public fun encode(values: IntArray, valuesOffset: Int, blocks: LongArray, blocksOffset: Int, iterations: Int)

        /** Encodes `iterations * byteValueCount()` ints from [values] into byte [blocks]. */
        public fun encode(values: IntArray, valuesOffset: Int, blocks: ByteArray, blocksOffset: Int, iterations: Int)
    }

    /**
     * Sequential pull iterator decoding packed integer streams, matching `PackedInts.ReaderIterator`.
     */
    public interface ReaderIterator {
        /** Reads and returns the next decoded value. */
        public fun next(): Long

        /** Reads at least 1 and up to [count] next values into a reusable [LongsRef]. */
        public fun next(count: Int): LongsRef

        /** Returns bits allocated per stored value. */
        public fun getBitsPerValue(): Int

        /** Returns total value count in the stream. */
        public fun size(): Int

        /** Returns the 0-based ordinal of the most recently returned element (`-1` initially). */
        public fun ord(): Int
    }

    /**
     * Sequential streaming writer for packed integers, matching Apache Lucene's `PackedInts.Writer`.
     */
    public abstract class Writer protected constructor(
        protected val out: DataOutput,
        protected val valueCount: Int,
        protected val bitsPerValue: Int,
    ) {
        init {
            require(bitsPerValue in 1..64) { "bitsPerValue must be in 1..64, got $bitsPerValue" }
            require(valueCount >= 0 || valueCount == -1) { "valueCount must be >= 0 or -1, got $valueCount" }
        }

        /** Format used by this writer. */
        protected abstract fun getFormat(): Format

        /** Appends [v] to the packed stream. */
        public abstract fun add(v: Long)

        /** Returns configured bits per value. */
        public fun bitsPerValue(): Int = bitsPerValue

        /** Flushes buffered values and pads remaining declared values (when `valueCount >= 0`). */
        public abstract fun finish()

        /** Returns the 0-based ordinal of the last value written (`-1` before first [add]). */
        public abstract fun ord(): Int
    }

    /**
     * Read-only fixed-size sequence of packed integers supporting single and bulk reads.
     */
    public abstract class Reader : LongValues() {
        /** Returns the element at 0-based [index]. */
        public abstract fun get(index: Int): Long

        override fun get(index: Long): Long = get(index.toInt())

        /**
         * Reads up to [len] elements starting at [index] into [arr] starting at [off], returning
         * the actual number of elements read.
         */
        public open fun get(index: Int, arr: LongArray, off: Int, len: Int): Int {
            val gets = minOf(len, size() - index)
            for (i in 0 until gets) {
                arr[off + i] = get(index + i)
            }
            return gets
        }

        /** Returns the number of elements in this reader. */
        public abstract fun size(): Int
    }

    /**
     * [Reader] of size [valueCount] whose elements are all `0L`.
     */
    public class NullReader(
        private val valueCount: Int,
    ) : Reader() {
        override fun get(index: Int): Long = 0L

        override fun get(index: Int, arr: LongArray, off: Int, len: Int): Int {
            val gets = minOf(len, valueCount - index)
            arr.fill(0L, off, off + gets)
            return gets
        }

        override fun size(): Int = valueCount

        public companion object {
            private val DEFAULT_ZEROES: NullReader = NullReader(PackedLongValues.DEFAULT_PAGE_SIZE)

            /** Returns a [NullReader] of [valueCount] zeroes (reusing the default page-sized instance). */
            public fun forCount(valueCount: Int): NullReader =
                if (valueCount == PackedLongValues.DEFAULT_PAGE_SIZE) DEFAULT_ZEROES else NullReader(valueCount)
        }
    }

    /**
     * Mutable fixed-size array of integers with uniform [getBitsPerValue] bit width.
     */
    public abstract class Mutable : Reader() {
        /** Returns the fixed number of bits allocated per stored element (`1..64`). */
        public abstract fun getBitsPerValue(): Int

        /** Sets the element at [index] to [value]. */
        public abstract fun set(index: Int, value: Long)

        /**
         * Copies up to [len] values from [arr] starting at [off] into slots starting at [index],
         * returning the number of values written.
         */
        public open fun set(index: Int, arr: LongArray, off: Int, len: Int): Int {
            val sets = minOf(len, size() - index)
            for (i in 0 until sets) {
                set(index + i, arr[off + i])
            }
            return sets
        }

        /** Sets all elements in `[fromIndex, toIndex)` to [value]. */
        public open fun fill(fromIndex: Int, toIndex: Int, value: Long) {
            for (i in fromIndex until toIndex) {
                set(i, value)
            }
        }

        /** Resets all elements in this array to `0L`. */
        public open fun clear() {
            fill(0, size(), 0L)
        }
    }

    internal class Packed64(
        private val valueCount: Int,
        private val bitsPerValue: Int,
    ) : Mutable() {
        private val blocks: LongArray
        private val maskRight: Long =
            if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1L

        init {
            require(bitsPerValue in 1..64) { "bitsPerValue must be in 1..64, got $bitsPerValue" }
            require(valueCount >= 0) { "valueCount must be >= 0, got $valueCount" }
            val numLongs = if (bitsPerValue == 64) {
                valueCount
            } else {
                ((valueCount.toLong() * bitsPerValue + 63L) ushr 6).toInt()
            }
            blocks = LongArray(numLongs)
        }

        override fun getBitsPerValue(): Int = bitsPerValue

        override fun size(): Int = valueCount

        override fun get(index: Int): Long {
            if (bitsPerValue == 64) {
                return blocks[index]
            }
            val majorBitPos = index.toLong() * bitsPerValue
            val elementPos = (majorBitPos ushr 6).toInt()
            val endBits = 64 - (majorBitPos and 63L).toInt() - bitsPerValue
            return if (endBits >= 0) {
                (blocks[elementPos] ushr endBits) and maskRight
            } else {
                val rightBits = -endBits
                ((blocks[elementPos] shl rightBits) or (blocks[elementPos + 1] ushr (64 - rightBits))) and maskRight
            }
        }

        override fun set(index: Int, value: Long) {
            if (bitsPerValue == 64) {
                blocks[index] = value
                return
            }
            val majorBitPos = index.toLong() * bitsPerValue
            val elementPos = (majorBitPos ushr 6).toInt()
            val endBits = 64 - (majorBitPos and 63L).toInt() - bitsPerValue
            if (endBits >= 0) {
                blocks[elementPos] =
                    (blocks[elementPos] and (maskRight shl endBits).inv()) or
                        ((value and maskRight) shl endBits)
            } else {
                val leftBits = bitsPerValue + endBits
                val rightBits = -endBits
                val lowMask = (1L shl leftBits) - 1L
                blocks[elementPos] =
                    (blocks[elementPos] and lowMask.inv()) or ((value ushr rightBits) and lowMask)
                val highMask = (-1L ushr rightBits)
                val shift = 64 - rightBits
                blocks[elementPos + 1] =
                    (blocks[elementPos + 1] and highMask) or ((value and ((1L shl rightBits) - 1L)) shl shift)
            }
        }

        override fun fill(fromIndex: Int, toIndex: Int, value: Long) {
            if (bitsPerValue == 64) {
                blocks.fill(value, fromIndex, toIndex)
            } else {
                super.fill(fromIndex, toIndex, value)
            }
        }
    }

    /** Returns the minimum number of bits (`1..32`) needed to represent non-negative [v]. */
    public fun bitsRequired(v: Int): Int {
        if (v < 0) {
            throw IllegalArgumentException("v must be >= 0 (got $v)")
        }
        return unsignedBitsRequired(v)
    }

    /** Returns the minimum number of bits (`1..64`) needed to represent non-negative [v]. */
    public fun bitsRequired(v: Long): Int {
        if (v < 0L) {
            throw IllegalArgumentException("v must be >= 0 (got $v)")
        }
        return unsignedBitsRequired(v)
    }

    /** Returns the minimum number of bits (`1..32`) needed to represent unsigned 32-bit [bits]. */
    public fun unsignedBitsRequired(bits: Int): Int = maxOf(1, 32 - bits.countLeadingZeroBits())

    /** Returns the minimum number of bits (`1..64`) needed to represent unsigned 64-bit [bits]. */
    public fun unsignedBitsRequired(bits: Long): Int = maxOf(1, 64 - bits.countLeadingZeroBits())

    /** Returns the largest unsigned value representable in [bitsPerValue] bits (`Long.MAX_VALUE` when 64). */
    public fun maxValue(bitsPerValue: Int): Long =
        if (bitsPerValue == 64) Long.MAX_VALUE else (-1L shl bitsPerValue).inv()

    /**
     * Validates that [blockSize] is a power of two in `[minBlockSize, maxBlockSize]` and returns
     * `log2(blockSize)`.
     */
    public fun checkBlockSize(blockSize: Int, minBlockSize: Int, maxBlockSize: Int): Int {
        if (blockSize < minBlockSize || blockSize > maxBlockSize) {
            throw IllegalArgumentException(
                "blockSize must be >= $minBlockSize and <= $maxBlockSize, got $blockSize"
            )
        }
        if ((blockSize and (blockSize - 1)) != 0) {
            throw IllegalArgumentException("blockSize must be a power of two, got $blockSize")
        }
        return blockSize.countTrailingZeroBits()
    }

    /** Returns the number of fixed-size [blockSize] blocks required to hold [size] elements. */
    public fun numBlocks(size: Long, blockSize: Int): Int {
        val count = (size / blockSize) + if (size % blockSize == 0L) 0L else 1L
        if (count > Int.MAX_VALUE) {
            throw IllegalArgumentException("size ($size) / blockSize ($blockSize) overflows Int")
        }
        return count.toInt()
    }

    /** Returns the packed byte count required for [valueCount] elements of [bitsPerValue] bits each. */
    public fun byteCount(valueCount: Int, bitsPerValue: Int): Long =
        (valueCount.toLong() * bitsPerValue + 7L) ushr 3

    /** Creates a [Mutable] holding [valueCount] elements of [bitsPerValue] bits each. */
    public fun getMutable(
        valueCount: Int,
        bitsPerValue: Int,
        acceptableOverheadRatio: Float = DEFAULT,
    ): Mutable {
        val fb = fastestFormatAndBits(valueCount, bitsPerValue, acceptableOverheadRatio)
        return getMutable(valueCount, fb.bitsPerValue, fb.format)
    }

    /** Creates a [Mutable] holding [valueCount] elements using explicit [bitsPerValue] and [format]. */
    public fun getMutable(
        valueCount: Int,
        bitsPerValue: Int,
        format: Format,
    ): Mutable = when (format) {
        Format.PACKED -> Packed64(valueCount, bitsPerValue)
        Format.PACKED_SINGLE_BLOCK -> Packed64SingleBlock(valueCount, bitsPerValue)
    }

    /** Returns a [Decoder] for [format], [version], and [bitsPerValue]. */
    public fun getDecoder(format: Format, version: Int, bitsPerValue: Int): Decoder {
        checkVersion(version)
        return bulkOperationOf(format, bitsPerValue)
    }

    /** Returns an [Encoder] for [format], [version], and [bitsPerValue]. */
    public fun getEncoder(format: Format, version: Int, bitsPerValue: Int): Encoder {
        checkVersion(version)
        return bulkOperationOf(format, bitsPerValue)
    }

    /**
     * Restores a headerless [ReaderIterator] positioned at the start of packed values in [input],
     * matching Lucene's `PackedInts.getReaderIteratorNoHeader`.
     */
    public fun getReaderIteratorNoHeader(
        input: DataInput,
        format: Format,
        version: Int,
        valueCount: Int,
        bitsPerValue: Int,
        mem: Int,
    ): ReaderIterator {
        checkVersion(version)
        return PackedReaderIteratorImpl(format, version, valueCount, bitsPerValue, input, mem)
    }

    /**
     * Creates a headerless [Writer] targeting [out], matching Lucene's
     * `PackedInts.getWriterNoHeader`.
     */
    public fun getWriterNoHeader(
        out: DataOutput,
        format: Format,
        valueCount: Int,
        bitsPerValue: Int,
        mem: Int,
    ): Writer = PackedWriterImpl(format, out, valueCount, bitsPerValue, mem)

    internal fun bulkOperationOf(format: Format, bitsPerValue: Int): BulkOp {
        require(format.isSupported(bitsPerValue)) {
            "Unsupported bitsPerValue=$bitsPerValue for format=$format"
        }
        return when (format) {
            Format.PACKED -> BulkOperationPackedOp(bitsPerValue)
            Format.PACKED_SINGLE_BLOCK -> BulkOperationSingleBlockOp(bitsPerValue)
        }
    }

    internal abstract class BulkOp : Decoder, Encoder {
        fun computeIterations(valueCount: Int, ramBudget: Int): Int {
            val iterations = ramBudget / (byteBlockCount() + 8 * byteValueCount())
            return when {
                iterations == 0 -> 1
                (iterations - 1) * byteValueCount() >= valueCount ->
                    ceil(valueCount.toDouble() / byteValueCount()).toInt().coerceAtLeast(1)
                else -> iterations
            }
        }
    }

    private class Packed64SingleBlock(
        private val valueCount: Int,
        private val bitsPerValue: Int,
    ) : Mutable() {
        private val valuesPerBlock = 64 / bitsPerValue
        private val mask = if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1L
        private val blocks = LongArray(valueCount / valuesPerBlock + if (valueCount % valuesPerBlock == 0) 0 else 1)

        init {
            require(Format.PACKED_SINGLE_BLOCK.isSupported(bitsPerValue)) {
                "Unsupported bitsPerValue for PACKED_SINGLE_BLOCK: $bitsPerValue"
            }
            require(valueCount >= 0) { "valueCount must be >= 0, got $valueCount" }
        }

        override fun getBitsPerValue(): Int = bitsPerValue
        override fun size(): Int = valueCount

        override fun get(index: Int): Long {
            val o = index / valuesPerBlock
            val b = index % valuesPerBlock
            return (blocks[o] ushr (b * bitsPerValue)) and mask
        }

        override fun set(index: Int, value: Long) {
            val o = index / valuesPerBlock
            val b = index % valuesPerBlock
            val shift = b * bitsPerValue
            blocks[o] = (blocks[o] and (mask shl shift).inv()) or ((value and mask) shl shift)
        }

        override fun clear() {
            blocks.fill(0L)
        }
    }

    private class BulkOperationPackedOp(
        private val bitsPerValue: Int,
    ) : BulkOp() {
        private val longBlockCountVal: Int
        private val longValueCountVal: Int
        private val byteBlockCountVal: Int
        private val byteValueCountVal: Int
        private val mask: Long = if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1L
        private val intMask: Int = mask.toInt()

        init {
            var blocks = bitsPerValue
            while ((blocks and 1) == 0) blocks = blocks ushr 1
            longBlockCountVal = blocks
            longValueCountVal = (64 * blocks) / bitsPerValue
            var bBlocks = 8 * blocks
            var bValues = longValueCountVal
            while ((bBlocks and 1) == 0 && (bValues and 1) == 0) {
                bBlocks = bBlocks ushr 1
                bValues = bValues ushr 1
            }
            byteBlockCountVal = bBlocks
            byteValueCountVal = bValues
        }

        override fun longBlockCount(): Int = longBlockCountVal
        override fun longValueCount(): Int = longValueCountVal
        override fun byteBlockCount(): Int = byteBlockCountVal
        override fun byteValueCount(): Int = byteValueCountVal

        override fun decode(blocks: LongArray, blocksOffset: Int, values: LongArray, valuesOffset: Int, iterations: Int) {
            var bOff = blocksOffset
            var vOff = valuesOffset
            var bitsLeft = 64
            for (i in 0 until longValueCountVal * iterations) {
                bitsLeft -= bitsPerValue
                if (bitsLeft < 0) {
                    val left = blocks[bOff++] and ((1L shl (bitsPerValue + bitsLeft)) - 1L)
                    val right = blocks[bOff] ushr (64 + bitsLeft)
                    values[vOff++] = (left shl -bitsLeft) or right
                    bitsLeft += 64
                } else {
                    values[vOff++] = (blocks[bOff] ushr bitsLeft) and mask
                }
            }
        }

        override fun decode(blocks: ByteArray, blocksOffset: Int, values: LongArray, valuesOffset: Int, iterations: Int) {
            var bOff = blocksOffset
            var vOff = valuesOffset
            var nextValue = 0L
            var bitsLeft = bitsPerValue
            for (i in 0 until iterations * byteBlockCountVal) {
                val byteVal = blocks[bOff++].toLong() and 0xFFL
                if (bitsLeft > 8) {
                    bitsLeft -= 8
                    nextValue = nextValue or (byteVal shl bitsLeft)
                } else {
                    var bits = 8 - bitsLeft
                    values[vOff++] = nextValue or (byteVal ushr bits)
                    while (bits >= bitsPerValue) {
                        bits -= bitsPerValue
                        values[vOff++] = (byteVal ushr bits) and mask
                    }
                    bitsLeft = bitsPerValue - bits
                    nextValue = (byteVal and ((1L shl bits) - 1L)) shl bitsLeft
                }
            }
        }

        override fun decode(blocks: LongArray, blocksOffset: Int, values: IntArray, valuesOffset: Int, iterations: Int) {
            if (bitsPerValue > 32) {
                throw UnsupportedOperationException("Cannot decode $bitsPerValue-bits values into an int[]")
            }
            var bOff = blocksOffset
            var vOff = valuesOffset
            var bitsLeft = 64
            for (i in 0 until longValueCountVal * iterations) {
                bitsLeft -= bitsPerValue
                if (bitsLeft < 0) {
                    val left = blocks[bOff++] and ((1L shl (bitsPerValue + bitsLeft)) - 1L)
                    val right = blocks[bOff] ushr (64 + bitsLeft)
                    values[vOff++] = ((left shl -bitsLeft) or right).toInt()
                    bitsLeft += 64
                } else {
                    values[vOff++] = ((blocks[bOff] ushr bitsLeft) and mask).toInt()
                }
            }
        }

        override fun decode(blocks: ByteArray, blocksOffset: Int, values: IntArray, valuesOffset: Int, iterations: Int) {
            if (bitsPerValue > 32) {
                throw UnsupportedOperationException("Cannot decode $bitsPerValue-bits values into an int[]")
            }
            var bOff = blocksOffset
            var vOff = valuesOffset
            var nextValue = 0
            var bitsLeft = bitsPerValue
            for (i in 0 until iterations * byteBlockCountVal) {
                val byteVal = blocks[bOff++].toInt() and 0xFF
                if (bitsLeft > 8) {
                    bitsLeft -= 8
                    nextValue = nextValue or (byteVal shl bitsLeft)
                } else {
                    var bits = 8 - bitsLeft
                    values[vOff++] = nextValue or (byteVal ushr bits)
                    while (bits >= bitsPerValue) {
                        bits -= bitsPerValue
                        values[vOff++] = (byteVal ushr bits) and intMask
                    }
                    bitsLeft = bitsPerValue - bits
                    nextValue = (byteVal and ((1 shl bits) - 1)) shl bitsLeft
                }
            }
        }

        override fun encode(values: LongArray, valuesOffset: Int, blocks: LongArray, blocksOffset: Int, iterations: Int) {
            var vOff = valuesOffset
            var bOff = blocksOffset
            var nextBlock = 0L
            var bitsLeft = 64
            for (i in 0 until longValueCountVal * iterations) {
                bitsLeft -= bitsPerValue
                if (bitsLeft > 0) {
                    nextBlock = nextBlock or (values[vOff++] shl bitsLeft)
                } else if (bitsLeft == 0) {
                    nextBlock = nextBlock or values[vOff++]
                    blocks[bOff++] = nextBlock
                    nextBlock = 0L
                    bitsLeft = 64
                } else {
                    nextBlock = nextBlock or (values[vOff] ushr -bitsLeft)
                    blocks[bOff++] = nextBlock
                    nextBlock = (values[vOff++] and ((1L shl -bitsLeft) - 1L)) shl (64 + bitsLeft)
                    bitsLeft += 64
                }
            }
        }

        override fun encode(values: LongArray, valuesOffset: Int, blocks: ByteArray, blocksOffset: Int, iterations: Int) {
            var vOff = valuesOffset
            var bOff = blocksOffset
            var nextBlock = 0
            var bitsLeft = 8
            for (i in 0 until byteValueCountVal * iterations) {
                val v = values[vOff++]
                if (bitsPerValue < bitsLeft) {
                    nextBlock = nextBlock or (v shl (bitsLeft - bitsPerValue)).toInt()
                    bitsLeft -= bitsPerValue
                } else {
                    var bits = bitsPerValue - bitsLeft
                    blocks[bOff++] = (nextBlock.toLong() or (v ushr bits)).toByte()
                    while (bits >= 8) {
                        bits -= 8
                        blocks[bOff++] = (v ushr bits).toByte()
                    }
                    bitsLeft = 8 - bits
                    nextBlock = ((v and ((1L shl bits) - 1L)) shl bitsLeft).toInt()
                }
            }
        }

        override fun encode(values: IntArray, valuesOffset: Int, blocks: LongArray, blocksOffset: Int, iterations: Int) {
            var vOff = valuesOffset
            var bOff = blocksOffset
            var nextBlock = 0L
            var bitsLeft = 64
            for (i in 0 until longValueCountVal * iterations) {
                bitsLeft -= bitsPerValue
                val v = values[vOff].toLong() and 0xFFFFFFFFL
                if (bitsLeft > 0) {
                    nextBlock = nextBlock or (v shl bitsLeft)
                    vOff++
                } else if (bitsLeft == 0) {
                    nextBlock = nextBlock or v
                    vOff++
                    blocks[bOff++] = nextBlock
                    nextBlock = 0L
                    bitsLeft = 64
                } else {
                    nextBlock = nextBlock or (v ushr -bitsLeft)
                    blocks[bOff++] = nextBlock
                    nextBlock = (v and ((1L shl -bitsLeft) - 1L)) shl (64 + bitsLeft)
                    vOff++
                    bitsLeft += 64
                }
            }
        }

        override fun encode(values: IntArray, valuesOffset: Int, blocks: ByteArray, blocksOffset: Int, iterations: Int) {
            var vOff = valuesOffset
            var bOff = blocksOffset
            var nextBlock = 0
            var bitsLeft = 8
            for (i in 0 until byteValueCountVal * iterations) {
                val v = values[vOff++].toLong() and 0xFFFFFFFFL
                if (bitsPerValue < bitsLeft) {
                    nextBlock = nextBlock or (v shl (bitsLeft - bitsPerValue)).toInt()
                    bitsLeft -= bitsPerValue
                } else {
                    var bits = bitsPerValue - bitsLeft
                    blocks[bOff++] = (nextBlock.toLong() or (v ushr bits)).toByte()
                    while (bits >= 8) {
                        bits -= 8
                        blocks[bOff++] = (v ushr bits).toByte()
                    }
                    bitsLeft = 8 - bits
                    nextBlock = ((v and ((1L shl bits) - 1L)) shl bitsLeft).toInt()
                }
            }
        }
    }

    private class BulkOperationSingleBlockOp(
        private val bitsPerValue: Int,
    ) : BulkOp() {
        private val valueCountVal: Int = 64 / bitsPerValue
        private val mask: Long = (1L shl bitsPerValue) - 1L

        override fun longBlockCount(): Int = 1
        override fun longValueCount(): Int = valueCountVal
        override fun byteBlockCount(): Int = 8
        override fun byteValueCount(): Int = valueCountVal

        private fun readLongBE(blocks: ByteArray, offset: Int): Long =
            ((blocks[offset].toLong() and 0xFFL) shl 56) or
                ((blocks[offset + 1].toLong() and 0xFFL) shl 48) or
                ((blocks[offset + 2].toLong() and 0xFFL) shl 40) or
                ((blocks[offset + 3].toLong() and 0xFFL) shl 32) or
                ((blocks[offset + 4].toLong() and 0xFFL) shl 24) or
                ((blocks[offset + 5].toLong() and 0xFFL) shl 16) or
                ((blocks[offset + 6].toLong() and 0xFFL) shl 8) or
                (blocks[offset + 7].toLong() and 0xFFL)

        private fun writeLongBE(block: Long, blocks: ByteArray, offset: Int): Int {
            for (j in 1..8) {
                blocks[offset + j - 1] = (block ushr (64 - (j shl 3))).toByte()
            }
            return offset + 8
        }

        override fun decode(blocks: LongArray, blocksOffset: Int, values: LongArray, valuesOffset: Int, iterations: Int) {
            var bOff = blocksOffset
            var vOff = valuesOffset
            for (i in 0 until iterations) {
                var block = blocks[bOff++]
                values[vOff++] = block and mask
                for (j in 1 until valueCountVal) {
                    block = block ushr bitsPerValue
                    values[vOff++] = block and mask
                }
            }
        }

        override fun decode(blocks: ByteArray, blocksOffset: Int, values: LongArray, valuesOffset: Int, iterations: Int) {
            var bOff = blocksOffset
            var vOff = valuesOffset
            for (i in 0 until iterations) {
                var block = readLongBE(blocks, bOff)
                bOff += 8
                values[vOff++] = block and mask
                for (j in 1 until valueCountVal) {
                    block = block ushr bitsPerValue
                    values[vOff++] = block and mask
                }
            }
        }

        override fun decode(blocks: LongArray, blocksOffset: Int, values: IntArray, valuesOffset: Int, iterations: Int) {
            if (bitsPerValue > 32) {
                throw UnsupportedOperationException("Cannot decode $bitsPerValue-bits values into an int[]")
            }
            var bOff = blocksOffset
            var vOff = valuesOffset
            for (i in 0 until iterations) {
                var block = blocks[bOff++]
                values[vOff++] = (block and mask).toInt()
                for (j in 1 until valueCountVal) {
                    block = block ushr bitsPerValue
                    values[vOff++] = (block and mask).toInt()
                }
            }
        }

        override fun decode(blocks: ByteArray, blocksOffset: Int, values: IntArray, valuesOffset: Int, iterations: Int) {
            if (bitsPerValue > 32) {
                throw UnsupportedOperationException("Cannot decode $bitsPerValue-bits values into an int[]")
            }
            var bOff = blocksOffset
            var vOff = valuesOffset
            for (i in 0 until iterations) {
                var block = readLongBE(blocks, bOff)
                bOff += 8
                values[vOff++] = (block and mask).toInt()
                for (j in 1 until valueCountVal) {
                    block = block ushr bitsPerValue
                    values[vOff++] = (block and mask).toInt()
                }
            }
        }

        override fun encode(values: LongArray, valuesOffset: Int, blocks: LongArray, blocksOffset: Int, iterations: Int) {
            var vOff = valuesOffset
            var bOff = blocksOffset
            for (i in 0 until iterations) {
                var block = values[vOff++]
                for (j in 1 until valueCountVal) {
                    block = block or (values[vOff++] shl (j * bitsPerValue))
                }
                blocks[bOff++] = block
            }
        }

        override fun encode(values: LongArray, valuesOffset: Int, blocks: ByteArray, blocksOffset: Int, iterations: Int) {
            var vOff = valuesOffset
            var bOff = blocksOffset
            for (i in 0 until iterations) {
                var block = values[vOff++]
                for (j in 1 until valueCountVal) {
                    block = block or (values[vOff++] shl (j * bitsPerValue))
                }
                bOff = writeLongBE(block, blocks, bOff)
            }
        }

        override fun encode(values: IntArray, valuesOffset: Int, blocks: LongArray, blocksOffset: Int, iterations: Int) {
            var vOff = valuesOffset
            var bOff = blocksOffset
            for (i in 0 until iterations) {
                var block = values[vOff++].toLong() and 0xFFFFFFFFL
                for (j in 1 until valueCountVal) {
                    block = block or ((values[vOff++].toLong() and 0xFFFFFFFFL) shl (j * bitsPerValue))
                }
                blocks[bOff++] = block
            }
        }

        override fun encode(values: IntArray, valuesOffset: Int, blocks: ByteArray, blocksOffset: Int, iterations: Int) {
            var vOff = valuesOffset
            var bOff = blocksOffset
            for (i in 0 until iterations) {
                var block = values[vOff++].toLong() and 0xFFFFFFFFL
                for (j in 1 until valueCountVal) {
                    block = block or ((values[vOff++].toLong() and 0xFFFFFFFFL) shl (j * bitsPerValue))
                }
                bOff = writeLongBE(block, blocks, bOff)
            }
        }
    }

    private class PackedReaderIteratorImpl(
        private val format: Format,
        private val packedIntsVersion: Int,
        private val valueCount: Int,
        private val bitsPerValue: Int,
        private val input: DataInput,
        mem: Int,
    ) : ReaderIterator {
        private val bulkOperation = bulkOperationOf(format, bitsPerValue)
        private val iterations = bulkOperation.computeIterations(valueCount, mem)
        private val nextBlocks = ByteArray(iterations * bulkOperation.byteBlockCount())
        private val nextValues = LongsRef(LongArray(iterations * bulkOperation.byteValueCount()), 0, 0).also {
            it.offset = it.longs.size
        }
        private var position = -1

        override fun next(): Long {
            val ref = next(1)
            val result = ref.longs[ref.offset]
            ref.offset++
            ref.length--
            return result
        }

        override fun next(count: Int): LongsRef {
            require(count > 0) { "count must be > 0, got $count" }
            nextValues.offset += nextValues.length
            val remaining = valueCount - position - 1
            if (remaining <= 0) {
                throw EndOfFileException("Read past end of packed ints stream")
            }
            val take = minOf(remaining, count)
            if (nextValues.offset == nextValues.longs.size) {
                val remainingBlocks = format.byteCount(packedIntsVersion, remaining, bitsPerValue)
                val blocksToRead = minOf(remainingBlocks, nextBlocks.size.toLong()).toInt()
                if (blocksToRead > 0) {
                    input.readBytes(nextBlocks, 0, blocksToRead)
                }
                if (blocksToRead < nextBlocks.size) {
                    nextBlocks.fill(0, blocksToRead, nextBlocks.size)
                }
                bulkOperation.decode(nextBlocks, 0, nextValues.longs, 0, iterations)
                nextValues.offset = 0
            }
            nextValues.length = minOf(nextValues.longs.size - nextValues.offset, take)
            position += nextValues.length
            return nextValues
        }

        override fun getBitsPerValue(): Int = bitsPerValue
        override fun size(): Int = valueCount
        override fun ord(): Int = position
    }

    private class PackedWriterImpl(
        private val format: Format,
        out: DataOutput,
        valueCount: Int,
        bitsPerValue: Int,
        mem: Int,
    ) : Writer(out, valueCount, bitsPerValue) {
        private val encoder = bulkOperationOf(format, bitsPerValue)
        private val iterations = encoder.computeIterations(valueCount, mem)
        private val nextBlocks = ByteArray(iterations * encoder.byteBlockCount())
        private val nextValues = LongArray(iterations * encoder.byteValueCount())
        private var off = 0
        private var written = 0
        private var finished = false

        override fun getFormat(): Format = format

        override fun add(v: Long) {
            check(!finished) { "PackedInts.Writer already finished" }
            if (valueCount != -1 && written >= valueCount) {
                throw EndOfFileException("Writing past end of stream")
            }
            nextValues[off++] = v
            if (off == nextValues.size) {
                flush()
            }
            written++
        }

        override fun finish() {
            check(!finished) { "PackedInts.Writer already finished" }
            if (valueCount != -1) {
                while (written < valueCount) {
                    add(0L)
                }
            }
            flush()
            finished = true
        }

        private fun flush() {
            encoder.encode(nextValues, 0, nextBlocks, 0, iterations)
            val blockCount = format.byteCount(VERSION_CURRENT, off, bitsPerValue).toInt()
            if (blockCount > 0) {
                out.writeBytes(nextBlocks, 0, blockCount)
            }
            nextValues.fill(0L)
            off = 0
        }

        override fun ord(): Int = written - 1
    }

    /** Copies [len] elements from `src[srcPos..]` into `dest[destPos..]` in buffered chunks. */
    public fun copy(
        src: Reader,
        srcPos: Int,
        dest: Mutable,
        destPos: Int,
        len: Int,
        mem: Int = DEFAULT_BUFFER_SIZE,
    ) {
        if (len <= 0) return
        val buf = LongArray(minOf(len, maxOf(1, mem)))
        var remaining = len
        var s = srcPos
        var d = destPos
        while (remaining > 0) {
            val read = src.get(s, buf, 0, minOf(remaining, buf.size))
            dest.set(d, buf, 0, read)
            s += read
            d += read
            remaining -= read
        }
    }
}

/**
 * [PackedInts.Mutable] implementation that grows bits per value on demand when larger (or
 * negative) values are written.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.GrowableWriter`.
 */
public class GrowableWriter(
    startBitsPerValue: Int,
    valueCount: Int,
    private val acceptableOverheadRatio: Float = PackedInts.DEFAULT,
) : PackedInts.Mutable() {

    private var current: PackedInts.Mutable =
        PackedInts.getMutable(valueCount, startBitsPerValue, acceptableOverheadRatio)
    private var currentMask: Long = mask(current.getBitsPerValue())

    override fun get(index: Int): Long = current.get(index)

    override fun size(): Int = current.size()

    override fun getBitsPerValue(): Int = current.getBitsPerValue()

    /** Returns the underlying [PackedInts.Mutable] currently backing this writer. */
    public fun getMutable(): PackedInts.Mutable = current

    private fun ensureCapacity(value: Long) {
        if ((value and currentMask) == value) {
            return
        }
        val bitsRequired = PackedInts.unsignedBitsRequired(value)
        val valueCount = size()
        val next = PackedInts.getMutable(valueCount, bitsRequired, acceptableOverheadRatio)
        PackedInts.copy(current, 0, next, 0, valueCount, PackedInts.DEFAULT_BUFFER_SIZE)
        current = next
        currentMask = mask(current.getBitsPerValue())
    }

    override fun set(index: Int, value: Long) {
        ensureCapacity(value)
        current.set(index, value)
    }

    override fun clear() {
        current.clear()
    }

    /** Returns a resized [GrowableWriter] preserving up to `minOf(size(), newSize)` existing elements. */
    public fun resize(newSize: Int): GrowableWriter {
        val next = GrowableWriter(getBitsPerValue(), newSize, acceptableOverheadRatio)
        val limit = minOf(size(), newSize)
        PackedInts.copy(current, 0, next, 0, limit, PackedInts.DEFAULT_BUFFER_SIZE)
        return next
    }

    override fun get(index: Int, arr: LongArray, off: Int, len: Int): Int =
        current.get(index, arr, off, len)

    override fun set(index: Int, arr: LongArray, off: Int, len: Int): Int {
        var max = 0L
        for (i in off until off + len) {
            max = max or arr[i]
        }
        ensureCapacity(max)
        return current.set(index, arr, off, len)
    }

    override fun fill(fromIndex: Int, toIndex: Int, value: Long) {
        ensureCapacity(value)
        current.fill(fromIndex, toIndex, value)
    }

    private companion object {
        private fun mask(bitsPerValue: Int): Long =
            if (bitsPerValue == 64) -1L else PackedInts.maxValue(bitsPerValue)
    }
}

/**
 * Bit-packed wrapper over a [DataOutput] writing unaligned variable-bit-width integers MSB-first.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.PackedDataOutput`.
 */
public class PackedDataOutput(
    private val out: DataOutput,
) {
    private var current: Long = 0L
    private var remainingBits: Int = 8

    /** Writes [value] using its lowest [bitsPerValue] bits (`1..64`). */
    public fun writeLong(value: Long, bitsPerValue: Int) {
        require(bitsPerValue in 1..64) { "bitsPerValue must be in 1..64, got $bitsPerValue" }
        var rem = bitsPerValue
        while (rem > 0) {
            if (remainingBits == 0) {
                out.writeByte(current.toByte())
                current = 0L
                remainingBits = 8
            }
            val bits = minOf(remainingBits, rem)
            val mask = (1L shl bits) - 1L
            current = current or (((value ushr (rem - bits)) and mask) shl (remainingBits - bits))
            rem -= bits
            remainingBits -= bits
        }
    }

    /** Flushes any buffered partial byte (zero-padded in low bits) to the underlying [DataOutput]. */
    public fun flush() {
        if (remainingBits < 8) {
            out.writeByte(current.toByte())
        }
        remainingBits = 8
        current = 0L
    }
}

/**
 * Bit-packed wrapper over a [DataInput] reading unaligned variable-bit-width integers MSB-first.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.PackedDataInput`.
 */
public class PackedDataInput(
    private val input: DataInput,
) {
    private var current: Long = 0L
    private var remainingBits: Int = 0

    /** Reads the next unsigned [bitsPerValue]-bit integer (`1..64`). */
    public fun readLong(bitsPerValue: Int): Long {
        require(bitsPerValue in 1..64) { "bitsPerValue must be in 1..64, got $bitsPerValue" }
        var rem = bitsPerValue
        var r = 0L
        while (rem > 0) {
            if (remainingBits == 0) {
                current = input.readByte().toLong() and 0xFFL
                remainingBits = 8
            }
            val bits = minOf(rem, remainingBits)
            val mask = (1L shl bits) - 1L
            r = (r shl bits) or ((current ushr (remainingBits - bits)) and mask)
            rem -= bits
            remainingBits -= bits
        }
        return r
    }

    /** Discards any remaining bits in the current byte so the next read aligns to a byte boundary. */
    public fun skipToNextByte() {
        remainingBits = 0
    }
}

/**
 * Compressed paged array of 64-bit integers supporting plain packed, per-block delta-packed, and
 * per-block monotonic linear-regression encoding.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.PackedLongValues`,
 * `DeltaPackedLongValues`, and `MonotonicLongValues`.
 */
public open class PackedLongValues internal constructor(
    internal val pageShift: Int,
    internal val pageMask: Int,
    internal val values: Array<PackedInts.Reader>,
    private val size: Long,
) : LongValues() {

    /** Returns the total number of elements stored in this collection. */
    public fun size(): Long = size

    internal open fun decodeBlock(block: Int, dest: LongArray): Int {
        val vals = values[block]
        val blockLen = vals.size()
        var k = 0
        while (k < blockLen) {
            k += vals.get(k, dest, k, blockLen - k)
        }
        return blockLen
    }

    internal open fun get(block: Int, element: Int): Long = values[block].get(element)

    final override fun get(index: Long): Long {
        val block = (index ushr pageShift).toInt()
        val element = (index and pageMask.toLong()).toInt()
        return get(block, element)
    }

    /** Returns a forward iterator yielding every element in index order. */
    public fun iterator(): Iterator = Iterator()

    /** Sequential iterator over a [PackedLongValues] instance. */
    public inner class Iterator internal constructor() {
        private val currentValues: LongArray =
            LongArray(minOf(size, (pageMask + 1).toLong()).toInt())
        private var vOff: Int = 0
        private var pOff: Int = 0
        private var currentCount: Int = 0

        init {
            fillBlock()
        }

        private fun fillBlock() {
            currentCount = if (vOff >= values.size) 0 else decodeBlock(vOff, currentValues)
        }

        /** Returns `true` if another element is available. */
        public fun hasNext(): Boolean = pOff < currentCount

        /** Returns the next element in the sequence. */
        public fun next(): Long {
            val result = currentValues[pOff++]
            if (pOff == currentCount) {
                vOff += 1
                pOff = 0
                fillBlock()
            }
            return result
        }
    }

    /** Append-only builder producing an immutable [PackedLongValues] via [build]. */
    public open class Builder internal constructor(
        pageSize: Int,
        internal val acceptableOverheadRatio: Float,
    ) {
        internal val pageShift: Int = PackedInts.checkBlockSize(pageSize, MIN_PAGE_SIZE, MAX_PAGE_SIZE)
        internal val pageMask: Int = pageSize - 1
        internal var pending: LongArray? = LongArray(pageSize)
        private var size: Long = 0L
        internal var values: Array<PackedInts.Reader?> = arrayOfNulls(16)
        internal var valuesOff: Int = 0
        internal var pendingOff: Int = 0

        /** Returns the number of elements appended so far. */
        public fun size(): Long = size

        /** Appends [l] and returns `this`. */
        public fun add(l: Long): Builder {
            val buf = pending ?: throw IllegalStateException("Cannot be reused after build()")
            packIfFull()
            pending!![pendingOff++] = l
            size += 1L
            return this
        }

        /** Appends [count] copies of [value] in bulk and returns `this`. */
        public fun add(value: Long, count: Int): Builder {
            if (pending == null) throw IllegalStateException("Cannot be reused after build()")
            var rem = count
            while (rem > 0) {
                packIfFull()
                val buf = pending!!
                val toAdd = minOf(rem, buf.size - pendingOff)
                buf.fill(value, pendingOff, pendingOff + toAdd)
                pendingOff += toAdd
                size += toAdd.toLong()
                rem -= toAdd
            }
            return this
        }

        internal fun finish() {
            if (pendingOff > 0) {
                if (values.size == valuesOff) {
                    grow(valuesOff + 1)
                }
                pack()
            }
        }

        /** Builds and returns the compressed [PackedLongValues]; cannot be reused afterwards. */
        public open fun build(): PackedLongValues {
            finish()
            pending = null
            val readers = Array(valuesOff) { values[it]!! }
            return PackedLongValues(pageShift, pageMask, readers, size)
        }

        private fun packIfFull() {
            val buf = pending!!
            if (pendingOff == buf.size) {
                if (values.size == valuesOff) {
                    grow(maxOf(valuesOff + 1, (values.size * 3 + 1) ushr 1))
                }
                pack()
            }
        }

        private fun pack() {
            pack(pending!!, pendingOff, valuesOff, acceptableOverheadRatio)
            pendingOff = 0
            valuesOff += 1
        }

        internal open fun pack(
            blockValues: LongArray,
            numValues: Int,
            block: Int,
            acceptableOverheadRatio: Float,
        ) {
            var min = blockValues[0]
            var max = blockValues[0]
            for (i in 1 until numValues) {
                val v = blockValues[i]
                if (v < min) min = v
                if (v > max) max = v
            }
            if (min == 0L && max == 0L) {
                values[block] = PackedInts.NullReader(numValues)
            } else {
                val bitsRequired = if (min < 0L) 64 else PackedInts.bitsRequired(max)
                val mutable = PackedInts.getMutable(numValues, bitsRequired, acceptableOverheadRatio)
                var i = 0
                while (i < numValues) {
                    i += mutable.set(i, blockValues, i, numValues - i)
                }
                values[block] = mutable
            }
        }

        internal open fun grow(newBlockCount: Int) {
            values = values.copyOf(newBlockCount)
        }
    }

    public companion object {
        /** Default number of values per compressed page (`256`). */
        public const val DEFAULT_PAGE_SIZE: Int = 256
        internal const val MIN_PAGE_SIZE: Int = 64
        internal const val MAX_PAGE_SIZE: Int = 1 shl 20

        /** Creates a builder storing plain bit-packed non-negative/signed longs. */
        public fun packedBuilder(
            pageSize: Int = DEFAULT_PAGE_SIZE,
            acceptableOverheadRatio: Float = PackedInts.COMPACT,
        ): Builder = Builder(pageSize, acceptableOverheadRatio)

        /** Creates a builder subtracting each page's minimum value before packing. */
        public fun deltaPackedBuilder(
            pageSize: Int = DEFAULT_PAGE_SIZE,
            acceptableOverheadRatio: Float = PackedInts.COMPACT,
        ): Builder = DeltaPackedLongValues.DeltaBuilder(pageSize, acceptableOverheadRatio)

        /** Creates a builder encoding monotonically increasing sequences via per-page linear regression. */
        public fun monotonicBuilder(
            pageSize: Int = DEFAULT_PAGE_SIZE,
            acceptableOverheadRatio: Float = PackedInts.COMPACT,
        ): Builder = MonotonicLongValues.MonotonicBuilder(pageSize, acceptableOverheadRatio)
    }
}

private open class DeltaPackedLongValues(
    pageShift: Int,
    pageMask: Int,
    values: Array<PackedInts.Reader>,
    protected val mins: LongArray,
    size: Long,
) : PackedLongValues(pageShift, pageMask, values, size) {

    override fun get(block: Int, element: Int): Long = mins[block] + values[block].get(element)

    override fun decodeBlock(block: Int, dest: LongArray): Int {
        val count = super.decodeBlock(block, dest)
        val min = mins[block]
        for (i in 0 until count) {
            dest[i] += min
        }
        return count
    }

    open class DeltaBuilder(
        pageSize: Int,
        acceptableOverheadRatio: Float,
    ) : Builder(pageSize, acceptableOverheadRatio) {
        protected var mins: LongArray = LongArray(values.size)

        override fun build(): PackedLongValues {
            finish()
            pending = null
            val readers = Array(valuesOff) { values[it]!! }
            return DeltaPackedLongValues(pageShift, pageMask, readers, mins.copyOf(valuesOff), size())
        }

        override fun pack(
            blockValues: LongArray,
            numValues: Int,
            block: Int,
            acceptableOverheadRatio: Float,
        ) {
            var min = blockValues[0]
            for (i in 1 until numValues) {
                if (blockValues[i] < min) min = blockValues[i]
            }
            for (i in 0 until numValues) {
                blockValues[i] -= min
            }
            super.pack(blockValues, numValues, block, acceptableOverheadRatio)
            mins[block] = min
        }

        override fun grow(newBlockCount: Int) {
            super.grow(newBlockCount)
            mins = mins.copyOf(newBlockCount)
        }
    }
}

private class MonotonicLongValues(
    pageShift: Int,
    pageMask: Int,
    values: Array<PackedInts.Reader>,
    mins: LongArray,
    private val averages: FloatArray,
    size: Long,
) : DeltaPackedLongValues(pageShift, pageMask, values, mins, size) {

    override fun get(block: Int, element: Int): Long =
        expected(mins[block], averages[block], element) + values[block].get(element)

    override fun decodeBlock(block: Int, dest: LongArray): Int {
        val count = super.decodeBlock(block, dest)
        val average = averages[block]
        for (i in 0 until count) {
            dest[i] += expected(0L, average, i)
        }
        return count
    }

    class MonotonicBuilder(
        pageSize: Int,
        acceptableOverheadRatio: Float,
    ) : DeltaBuilder(pageSize, acceptableOverheadRatio) {
        private var averages: FloatArray = FloatArray(values.size)

        override fun build(): PackedLongValues {
            finish()
            pending = null
            val readers = Array(valuesOff) { values[it]!! }
            return MonotonicLongValues(
                pageShift,
                pageMask,
                readers,
                mins.copyOf(valuesOff),
                averages.copyOf(valuesOff),
                size(),
            )
        }

        override fun pack(
            blockValues: LongArray,
            numValues: Int,
            block: Int,
            acceptableOverheadRatio: Float,
        ) {
            val average = if (numValues == 1) {
                0f
            } else {
                Float.fromBits(((blockValues[numValues - 1] - blockValues[0]).toFloat() / (numValues - 1)).toBits())
            }
            for (i in 0 until numValues) {
                blockValues[i] -= expected(0L, average, i)
            }
            super.pack(blockValues, numValues, block, acceptableOverheadRatio)
            averages[block] = average
        }

        override fun grow(newBlockCount: Int) {
            super.grow(newBlockCount)
            averages = averages.copyOf(newBlockCount)
        }
    }

    companion object {
        fun expected(origin: Long, average: Float, index: Int): Long =
            origin + Float.fromBits((average * index.toFloat()).toBits()).toLong()
    }
}

/**
 * Base class for random-access writable packed arrays sliced into fixed power-of-two pages to
 * support more than `2^31 - 1` elements.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.AbstractPagedMutable`.
 */
public abstract class AbstractPagedMutable<T : AbstractPagedMutable<T>> protected constructor(
    internal val bitsPerValue: Int,
    private val size: Long,
    pageSize: Int,
) : LongValues() {
    internal val pageShift: Int = PackedInts.checkBlockSize(pageSize, MIN_PAGE_SIZE, MAX_PAGE_SIZE)
    internal val pageMask: Int = pageSize - 1
    internal val subMutables: Array<PackedInts.Mutable?>

    init {
        val numPages = PackedInts.numBlocks(size, pageSize)
        subMutables = arrayOfNulls(numPages)
    }

    protected fun fillPages() {
        val numPages = PackedInts.numBlocks(size, pageSize())
        for (i in 0 until numPages) {
            val valueCount = if (i == numPages - 1) lastPageSize(size) else pageSize()
            subMutables[i] = newMutable(valueCount, bitsPerValue)
        }
    }

    /** Creates the [PackedInts.Mutable] backing page for [valueCount] elements. */
    protected abstract fun newMutable(valueCount: Int, bitsPerValue: Int): PackedInts.Mutable

    /** Creates an unfilled copy of size [newSize]. */
    protected abstract fun newUnfilledCopy(newSize: Long): T

    internal fun pageSize(): Int = pageMask + 1

    /** Returns the total number of elements addressed by this collection. */
    public fun size(): Long = size

    private fun pageIndex(index: Long): Int = (index ushr pageShift).toInt()

    private fun indexInPage(index: Long): Int = (index and pageMask.toLong()).toInt()

    final override fun get(index: Long): Long =
        subMutables[pageIndex(index)]!!.get(indexInPage(index))

    /** Sets the element at 64-bit [index] to [value]. */
    public fun set(index: Long, value: Long) {
        subMutables[pageIndex(index)]!!.set(indexInPage(index), value)
    }

    private fun lastPageSize(totalSize: Long): Int {
        val sz = indexInPage(totalSize)
        return if (sz == 0) pageSize() else sz
    }

    /** Returns a copy resized to [newSize], preserving existing pages/elements up to `min(size, newSize)`. */
    public fun resize(newSize: Long): T {
        val copy = newUnfilledCopy(newSize)
        val numCommonPages = minOf(copy.subMutables.size, subMutables.size)
        val copyBuffer = LongArray(1024)
        for (i in 0 until copy.subMutables.size) {
            val valueCount = if (i == copy.subMutables.size - 1) lastPageSize(newSize) else pageSize()
            val bpv = if (i < numCommonPages) subMutables[i]!!.getBitsPerValue() else bitsPerValue
            copy.subMutables[i] = copy.newMutable(valueCount, bpv)
            if (i < numCommonPages) {
                val oldLen = subMutables[i]!!.size()
                val toCopy = minOf(oldLen, valueCount)
                PackedInts.copy(subMutables[i]!!, 0, copy.subMutables[i]!!, 0, toCopy, copyBuffer.size)
            }
        }
        return copy
    }

    /** Ensures capacity for at least [minSize] elements, returning either `this` or a larger copy. */
    @Suppress("UNCHECKED_CAST")
    public fun grow(minSize: Long): T {
        if (minSize <= size) {
            return this as T
        }
        var extra = minSize ushr 3
        if (extra < 3L) extra = 3L
        return resize(minSize + extra)
    }

    /** Returns a resized instance accommodating at least `size() + 1` elements. */
    public fun grow(): T = grow(size + 1L)

    internal companion object {
        internal const val MIN_PAGE_SIZE: Int = 64
        internal const val MAX_PAGE_SIZE: Int = 1 shl 30
    }
}

/**
 * Fixed-bit-width [AbstractPagedMutable] slicing data into power-of-two pages.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.PagedMutable`.
 */
public class PagedMutable(
    size: Long,
    pageSize: Int,
    bitsPerValue: Int,
    acceptableOverheadRatio: Float = PackedInts.DEFAULT,
    fillPagesNow: Boolean = true,
) : AbstractPagedMutable<PagedMutable>(bitsPerValue, size, pageSize) {

    private val acceptableOverheadRatio: Float = acceptableOverheadRatio

    init {
        if (fillPagesNow) {
            fillPages()
        }
    }

    override fun newMutable(valueCount: Int, bitsPerValue: Int): PackedInts.Mutable =
        PackedInts.getMutable(valueCount, this.bitsPerValue, acceptableOverheadRatio)

    override fun newUnfilledCopy(newSize: Long): PagedMutable =
        PagedMutable(newSize, pageSize(), bitsPerValue, acceptableOverheadRatio, fillPagesNow = false)
}

/**
 * Per-page dynamically-sized [AbstractPagedMutable] backed by [GrowableWriter] pages.
 *
 * Ports Apache Lucene's `org.apache.lucene.util.packed.PagedGrowableWriter`.
 */
public class PagedGrowableWriter(
    size: Long,
    pageSize: Int,
    startBitsPerValue: Int,
    private val acceptableOverheadRatio: Float = PackedInts.DEFAULT,
    fillPagesNow: Boolean = true,
) : AbstractPagedMutable<PagedGrowableWriter>(startBitsPerValue, size, pageSize) {

    init {
        if (fillPagesNow) {
            fillPages()
        }
    }

    override fun newMutable(valueCount: Int, bitsPerValue: Int): PackedInts.Mutable =
        GrowableWriter(bitsPerValue, valueCount, acceptableOverheadRatio)

    override fun newUnfilledCopy(newSize: Long): PagedGrowableWriter =
        PagedGrowableWriter(newSize, pageSize(), bitsPerValue, acceptableOverheadRatio, fillPagesNow = false)
}
