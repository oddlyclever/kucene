package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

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
    /** Binary format version compatible with Apache Lucene 10.6 `PackedInts`. */
    public const val VERSION_CURRENT: Int = 2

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

    /** Returns the minimum number of bits (`1..64`) needed to represent non-negative [v]. */
    public fun bitsRequired(v: Long): Int {
        if (v < 0L) {
            throw IllegalArgumentException("v must be >= 0 (got $v)")
        }
        return unsignedBitsRequired(v)
    }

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
        @Suppress("UNUSED_PARAMETER") acceptableOverheadRatio: Float = DEFAULT,
    ): Mutable = Packed64(valueCount, bitsPerValue)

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
