package com.oddlyclever.kucene.compat.lucene.fst

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput
import com.oddlyclever.kucene.store.EndOfFileException
import com.oddlyclever.kucene.store.IndexInput

/**
 * Bidirectional byte cursor used to traverse Lucene [Fst] byte streams (typically in reverse).
 */
public abstract class BytesReader : DataInput() {
    /** Current byte position in the FST stream. */
    public abstract var position: Long

    /**
     * Advances (or rewinds when [numBytes] is negative) [position] by [numBytes] along the
     * reader's traversal direction.
     */
    public abstract override fun skipBytes(numBytes: Long)
}

/**
 * Backing byte storage abstraction for reading and writing serialized [Fst] node graphs.
 */
public interface FstReader {
    /** Returns a new [BytesReader] reading backwards through the FST node stream. */
    public fun getReverseBytesReader(): BytesReader

    /** Writes the raw serialized FST node bytes to [out]. */
    public fun writeTo(out: DataOutput)
}

internal class ReverseBytesReader(
    private val bytes: ByteArray,
    private var posDelta: Long = 0L,
) : BytesReader() {
    override var position: Long = 0L

    fun setPosDelta(delta: Long) {
        posDelta = delta
    }

    override fun readByte(): Byte = bytes[(position-- - posDelta).toInt()]

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= dest.size) {
            "Invalid dest range: offset=$offset length=$length size=${dest.size}"
        }
        for (i in 0 until length) {
            dest[offset + i] = bytes[(position-- - posDelta).toInt()]
        }
    }

    override fun skipBytes(numBytes: Long) {
        position -= numBytes
    }
}

/**
 * In-memory [FstReader] storing the serialized FST bytes in a single heap [ByteArray].
 */
public class OnHeapFstStore(
    private val bytes: ByteArray,
) : FstReader {
    /** Total serialized FST size in bytes. */
    public val size: Long get() = bytes.size.toLong()

    /** Returns [size] in bytes, matching Lucene's `OnHeapFSTStore.size`. */
    public fun size(): Long = size

    override fun getReverseBytesReader(): BytesReader = ReverseBytesReader(bytes)

    override fun writeTo(out: DataOutput) {
        if (bytes.isNotEmpty()) {
            out.writeBytes(bytes, 0, bytes.size)
        }
    }

    public companion object {
        /** Reads [numBytes] from [input] into an [OnHeapFstStore]. */
        public fun read(input: DataInput, numBytes: Long): OnHeapFstStore {
            require(numBytes in 0L..Int.MAX_VALUE.toLong()) { "Unsupported FST byte size: $numBytes" }
            val n = numBytes.toInt()
            val data = ByteArray(n)
            if (n > 0) {
                input.readBytes(data, 0, n)
            }
            return OnHeapFstStore(data)
        }
    }
}

/**
 * Off-heap [FstReader] backed by a slice `[offset, offset + numBytes)` of an [IndexInput].
 */
public class OffHeapFstStore(
    private val input: IndexInput,
    private val offset: Long,
    public val numBytes: Long,
) : FstReader {
    /** Returns [numBytes] in bytes, matching Lucene's `OffHeapFSTStore.size`. */
    public fun size(): Long = numBytes

    override fun getReverseBytesReader(): BytesReader =
        ReverseIndexInputBytesReader(input.slice("FST", offset, numBytes), numBytes)

    override fun writeTo(out: DataOutput) {
        input.slice("FST", offset, numBytes).use { slice ->
            out.copyBytes(slice, numBytes)
        }
    }

    private class ReverseIndexInputBytesReader(
        private val slice: IndexInput,
        private val numBytes: Long,
    ) : BytesReader() {
        private val buf = ByteArray(256)
        private var bufStart: Long = 0L
        private var bufLen: Int = 0

        override var position: Long = 0L

        override fun readByte(): Byte {
            val pos = position--
            if (pos < 0L || pos >= numBytes) {
                throw EndOfFileException("FST read out of bounds: pos=$pos numBytes=$numBytes")
            }
            if (pos < bufStart || pos >= bufStart + bufLen) {
                refillEndingAt(pos)
            }
            return buf[(pos - bufStart).toInt()]
        }

        override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
            require(offset >= 0 && length >= 0 && offset + length <= dest.size) {
                "Invalid dest range: offset=$offset length=$length size=${dest.size}"
            }
            for (i in 0 until length) {
                dest[offset + i] = readByte()
            }
        }

        override fun skipBytes(numBytes: Long) {
            position -= numBytes
        }

        private fun refillEndingAt(endInclusive: Long) {
            val newStart = maxOf(0L, endInclusive - buf.size + 1L)
            val newLen = (endInclusive - newStart + 1L).toInt()
            slice.seek(newStart)
            slice.readBytes(buf, 0, newLen)
            bufStart = newStart
            bufLen = newLen
        }
    }
}

internal class GrowableFstDataOutput(initialCapacity: Int = 1024) : DataOutput(), FstReader {
    private var buf = ByteArray(initialCapacity.coerceAtLeast(16))
    private var pos = 0

    val size: Long get() = pos.toLong()

    override fun writeByte(b: Byte) {
        ensureCapacity(1)
        buf[pos++] = b
    }

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= src.size) {
            "Invalid range: offset=$offset length=$length size=${src.size}"
        }
        if (length == 0) return
        ensureCapacity(length)
        src.copyInto(buf, destinationOffset = pos, startIndex = offset, endIndex = offset + length)
        pos += length
    }

    override fun getReverseBytesReader(): BytesReader = ReverseBytesReader(buf)

    override fun writeTo(out: DataOutput) {
        if (pos > 0) {
            out.writeBytes(buf, 0, pos)
        }
    }

    private fun ensureCapacity(extra: Int) {
        val needed = pos + extra
        if (needed <= buf.size) return
        var newCap = buf.size * 2
        while (newCap < needed) newCap *= 2
        buf = buf.copyOf(newCap)
    }
}
