package com.oddlyclever.kucene.compat.lucene10.codecs.lucene8x

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.IndexInput
import com.oddlyclever.kucene.store.RandomAccessInput

/** A random-access sequence of longs, like Lucene's `LongValues`. */
public fun interface LegacyLongValues {
    /** The value at [index]. */
    public fun get(index: Long): Long

    public companion object {
        /** Every value zero, like Lucene's `LongValues.ZEROES`. */
        public val ZEROES: LegacyLongValues = LegacyLongValues { 0L }
    }
}

/**
 * Lucene's `LegacyDirectReader`: values packed most-significant-bit first by Lucene 8.x's `DirectWriter`, read
 * from a [RandomAccessInput] whose fixed-width reads are big-endian (see [EndiannessReverserUtil.wrap]).
 */
public object LegacyDirectReader {
    /**
     * Reads values of [bitsPerValue] bits starting at byte [offset] of [slice].
     *
     * @throws IllegalArgumentException if [bitsPerValue] is not one Lucene 8's `DirectWriter` writes.
     */
    public fun getInstance(slice: RandomAccessInput, bitsPerValue: Int, offset: Long = 0L): LegacyLongValues = when (bitsPerValue) {
        1 -> LegacyLongValues { i -> ((slice.readByte(offset + (i ushr 3)).toInt() ushr (7 - (i and 7).toInt())) and 0x1).toLong() }
        2 -> LegacyLongValues { i -> ((slice.readByte(offset + (i ushr 2)).toInt() ushr ((3 - (i and 3).toInt()) shl 1)) and 0x3).toLong() }
        4 -> LegacyLongValues { i -> ((slice.readByte(offset + (i ushr 1)).toInt() ushr (((i + 1) and 1).toInt() shl 2)) and 0xF).toLong() }
        8 -> LegacyLongValues { i -> slice.readByte(offset + i).toLong() and 0xFF }
        12 -> LegacyLongValues { i ->
            val o = (i * 12) ushr 3
            ((slice.readShort(offset + o).toInt() ushr (((i + 1) and 1).toInt() shl 2)) and 0xFFF).toLong()
        }
        16 -> LegacyLongValues { i -> slice.readShort(offset + (i shl 1)).toLong() and 0xFFFF }
        20 -> LegacyLongValues { i ->
            val o = (i * 20) ushr 3
            val v = slice.readInt(offset + o) ushr 8
            ((v ushr (((i + 1) and 1).toInt() shl 2)) and 0xFFFFF).toLong()
        }
        24 -> LegacyLongValues { i -> (slice.readInt(offset + i * 3) ushr 8).toLong() }
        28 -> LegacyLongValues { i ->
            val o = (i * 28) ushr 3
            (slice.readInt(offset + o) ushr (((i + 1) and 1).toInt() shl 2)).toLong() and 0xFFFFFFFL
        }
        32 -> LegacyLongValues { i -> slice.readInt(offset + (i shl 2)).toLong() and 0xFFFFFFFFL }
        40 -> LegacyLongValues { i -> slice.readLong(offset + i * 5) ushr 24 }
        48 -> LegacyLongValues { i -> slice.readLong(offset + i * 6) ushr 16 }
        56 -> LegacyLongValues { i -> slice.readLong(offset + i * 7) ushr 8 }
        64 -> LegacyLongValues { i -> slice.readLong(offset + (i shl 3)) }
        else -> throw IllegalArgumentException("unsupported bitsPerValue: $bitsPerValue")
    }
}

/**
 * Lucene's `LegacyDirectMonotonicReader`: a monotonic sequence stored per block as a minimum, an average slope
 * and [LegacyDirectReader]-packed deltas.
 */
public class LegacyDirectMonotonicReader private constructor(
    private val blockShift: Int,
    private val readers: Array<LegacyLongValues>,
    private val mins: LongArray,
    private val avgs: FloatArray,
    private val bpvs: ByteArray,
) : LegacyLongValues {
    /** Per-block metadata, read once from the meta file by [loadMeta]. */
    public class Meta internal constructor(numValues: Long, internal val blockShift: Int) {
        internal val numBlocks: Int = run {
            var n = numValues ushr blockShift
            if ((n shl blockShift) < numValues) n += 1
            n.toInt()
        }
        internal val mins = LongArray(numBlocks)
        internal val avgs = FloatArray(numBlocks)
        internal val bpvs = ByteArray(numBlocks)
        internal val offsets = LongArray(numBlocks)
    }

    override fun get(index: Long): Long {
        val block = (index ushr blockShift).toInt()
        val blockIndex = index and ((1L shl blockShift) - 1)
        return mins[block] + (avgs[block] * blockIndex).toLong() + readers[block].get(blockIndex)
    }

    /**
     * Index of [key] in `[fromIndex, toIndex)`, or `-1 - insertionPoint` when absent, like Lucene's
     * `LegacyDirectMonotonicReader.binarySearch`.
     */
    public fun binarySearch(fromIndex: Long, toIndex: Long, key: Long): Long {
        require(fromIndex in 0..toIndex) { "fromIndex=$fromIndex,toIndex=$toIndex" }
        var lo = fromIndex
        var hi = toIndex - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val block = (mid ushr blockShift).toInt()
            val blockIndex = mid and ((1L shl blockShift) - 1)
            val lower = mins[block] + (avgs[block] * blockIndex).toLong()
            val upper = lower + (1L shl bpvs[block].toInt()) - 1
            val overflow = bpvs[block].toInt() == 64 || upper < lower
            if (!overflow && upper < key) {
                lo = mid + 1
            } else if (!overflow && lower > key) {
                hi = mid - 1
            } else {
                val v = get(mid)
                if (v < key) lo = mid + 1 else if (v > key) hi = mid - 1 else return mid
            }
        }
        return -1 - lo
    }

    public companion object {
        /** Reads the block metadata of [numValues] values from [metaIn], whose fixed-width reads are big-endian. */
        public fun loadMeta(metaIn: DataInput, numValues: Long, blockShift: Int): Meta {
            val meta = Meta(numValues, blockShift)
            for (i in 0 until meta.numBlocks) {
                meta.mins[i] = metaIn.readLong()
                meta.avgs[i] = Float.fromBits(metaIn.readInt())
                meta.offsets[i] = metaIn.readLong()
                meta.bpvs[i] = metaIn.readByte()
            }
            return meta
        }

        /** A reader over [data] for the sequence [meta] describes. */
        public fun getInstance(meta: Meta, data: RandomAccessInput): LegacyDirectMonotonicReader {
            val readers = Array(meta.numBlocks) { i ->
                if (meta.bpvs[i].toInt() == 0) LegacyLongValues.ZEROES else LegacyDirectReader.getInstance(data, meta.bpvs[i].toInt(), meta.offsets[i])
            }
            return LegacyDirectMonotonicReader(meta.blockShift, readers, meta.mins, meta.avgs, meta.bpvs)
        }
    }
}

/**
 * Lucene 8's `PackedInts` readers without a header (`LegacyPackedInts.getReaderNoHeader` and
 * `PackedInts.getReaderIteratorNoHeader`): [PACKED] values most-significant-bit first in big-endian longs, or
 * [PACKED_SINGLE_BLOCK] values least-significant first, never spanning two longs.
 */
public object LegacyPackedInts {
    /** `PackedInts.Format.PACKED`'s id. */
    public const val PACKED: Int = 0

    /** `PackedInts.Format.PACKED_SINGLE_BLOCK`'s id. */
    public const val PACKED_SINGLE_BLOCK: Int = 1

    /** `PackedInts.VERSION_START`: packed data padded to whole longs. */
    public const val VERSION_START: Int = 0

    /** `PackedInts.VERSION_CURRENT` (`VERSION_MONOTONIC_WITHOUT_ZIGZAG`). */
    public const val VERSION_CURRENT: Int = 2

    private val SINGLE_BLOCK_BPV = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 12, 16, 21, 32)

    /**
     * Reads [valueCount] values of [bitsPerValue] bits in [format], written with packed-ints [version].
     *
     * @throws CorruptIndexException if the version, format or bits per value is not one Lucene 8 writes.
     */
    public fun readNoHeader(input: DataInput, format: Int, version: Int, valueCount: Int, bitsPerValue: Int): LongArray {
        if (version < VERSION_START || version > VERSION_CURRENT) throw CorruptIndexException("Unsupported packed ints version: $version")
        if (bitsPerValue !in 0..64) throw CorruptIndexException("Unsupported number of bits per value: $bitsPerValue")
        if (bitsPerValue == 0) return LongArray(valueCount)
        return when (format) {
            PACKED -> {
                val totalBits = valueCount.toLong() * bitsPerValue
                val byteCount = if (version == VERSION_START) 8 * ((totalBits + 63) / 64) else (totalBits + 7) / 8
                val bytes = ByteArray(byteCount.toInt()).also { input.readBytes(it, 0, it.size) }
                unpackMsbFirst(bytes, valueCount, bitsPerValue)
            }
            PACKED_SINGLE_BLOCK -> {
                if (bitsPerValue !in SINGLE_BLOCK_BPV) throw CorruptIndexException("Unsupported number of bits per value: $bitsPerValue")
                val perBlock = 64 / bitsPerValue
                val blocks = LongArray((valueCount + perBlock - 1) / perBlock) { input.readLong() }
                val mask = if (bitsPerValue == 64) -1L else (1L shl bitsPerValue) - 1
                LongArray(valueCount) { i -> (blocks[i / perBlock] ushr ((i % perBlock) * bitsPerValue)) and mask }
            }
            else -> throw CorruptIndexException("Unknown packed ints format: $format")
        }
    }

    /** Values of [bitsPerValue] bits read most-significant-bit first from [bytes]. */
    public fun unpackMsbFirst(bytes: ByteArray, valueCount: Int, bitsPerValue: Int): LongArray {
        val out = LongArray(valueCount)
        var bitPos = 0L
        for (i in 0 until valueCount) {
            var v = 0L
            var remaining = bitsPerValue
            while (remaining > 0) {
                val byteIndex = (bitPos ushr 3).toInt()
                val bitInByte = (bitPos and 7).toInt()
                val available = 8 - bitInByte
                val take = minOf(available, remaining)
                val b = bytes[byteIndex].toInt() and 0xFF
                val bits = (b ushr (available - take)) and ((1 shl take) - 1)
                v = (v shl take) or bits.toLong()
                remaining -= take
                bitPos += take
            }
            out[i] = v
        }
        return out
    }
}

/** Big-endian random access over [input] from byte 0, for the legacy readers above. */
internal fun IndexInput.legacyRandomAccess(offset: Long, length: Long): RandomAccessInput = randomAccessSlice(offset, length)
