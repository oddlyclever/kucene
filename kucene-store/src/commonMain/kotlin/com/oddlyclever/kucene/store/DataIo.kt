package com.oddlyclever.kucene.store

/**
 * Sequential binary reader matching Apache Lucene's `DataInput` wire encoding
 * (little-endian fixed integers, big-endian `BE*` helpers, unsigned `VInt`/`VLong`,
 * ZigZag `ZInt`/`ZLong`, and length-prefixed UTF-8 strings).
 */
public abstract class DataInput {
    /** Reads a single signed byte. */
    public abstract fun readByte(): Byte

    /** Reads [length] bytes into [dest] starting at [offset]. */
    public abstract fun readBytes(dest: ByteArray, offset: Int = 0, length: Int = dest.size - offset)

    /** Reads a little-endian 16-bit integer. */
    public open fun readShort(): Short {
        val b1 = readByte().toInt() and 0xFF
        val b2 = readByte().toInt() and 0xFF
        return ((b2 shl 8) or b1).toShort()
    }

    /** Reads a little-endian 32-bit integer. */
    public open fun readInt(): Int {
        val b1 = readByte().toInt() and 0xFF
        val b2 = readByte().toInt() and 0xFF
        val b3 = readByte().toInt() and 0xFF
        val b4 = readByte().toInt() and 0xFF
        return (b4 shl 24) or (b3 shl 16) or (b2 shl 8) or b1
    }

    /** Reads a big-endian 32-bit integer (used by Lucene codec headers and footers). */
    public open fun readBEInt(): Int {
        val b1 = readByte().toInt() and 0xFF
        val b2 = readByte().toInt() and 0xFF
        val b3 = readByte().toInt() and 0xFF
        val b4 = readByte().toInt() and 0xFF
        return (b1 shl 24) or (b2 shl 16) or (b3 shl 8) or b4
    }

    /** Reads a little-endian 64-bit integer. */
    public open fun readLong(): Long {
        val lo = readInt().toLong() and 0xFFFFFFFFL
        val hi = readInt().toLong() shl 32
        return lo or hi
    }

    /** Reads a big-endian 64-bit integer. */
    public open fun readBELong(): Long {
        val hi = readBEInt().toLong() shl 32
        val lo = readBEInt().toLong() and 0xFFFFFFFFL
        return hi or lo
    }

    /** Reads an unsigned variable-length 32-bit integer (1–5 bytes). */
    public open fun readVInt(): Int {
        var result = 0
        var shift = 0
        while (shift < 35) {
            val b = readByte().toInt()
            result = result or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        throw CorruptIndexException("Invalid VInt: exceeds 5 bytes")
    }

    /** Reads a ZigZag-encoded variable-length 32-bit integer. */
    public open fun readZInt(): Int {
        val n = readVInt()
        return (n ushr 1) xor -(n and 1)
    }

    /** Reads a non-negative variable-length 64-bit integer (1–9 bytes). */
    public open fun readVLong(): Long {
        var result = 0L
        var shift = 0
        while (shift < 63) {
            val b = readByte().toInt()
            result = result or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) return result
            shift += 7
        }
        throw CorruptIndexException("Invalid VLong: exceeds 9 bytes or negative")
    }

    /** Reads a ZigZag-encoded signed 64-bit integer (supporting all 64-bit [Long] values via up to 10 VLong bytes). */
    public open fun readZLong(): Long {
        var result = 0L
        var shift = 0
        while (shift < 63) {
            val b = readByte().toInt()
            result = result or ((b.toLong() and 0x7FL) shl shift)
            if ((b and 0x80) == 0) return (result ushr 1) xor -(result and 1L)
            shift += 7
        }
        val last = readByte().toInt()
        if ((last and 0xFE) != 0) throw CorruptIndexException("Invalid ZLong: 10th byte exceeds bit 63")
        result = result or ((last.toLong() and 1L) shl 63)
        return (result ushr 1) xor -(result and 1L)
    }

    /** Reads a `VInt`-length-prefixed UTF-8 string. */
    public open fun readString(): String {
        val len = readVInt()
        if (len < 0) throw CorruptIndexException("Negative string length: $len")
        if (len == 0) return ""
        val bytes = ByteArray(len)
        readBytes(bytes, 0, len)
        return bytes.decodeToString()
    }

    /** Reads a `VInt`-counted string map. */
    public open fun readMapOfStrings(): Map<String, String> {
        val count = readVInt()
        if (count < 0) throw CorruptIndexException("Negative map count: $count")
        if (count == 0) return emptyMap()
        val map = LinkedHashMap<String, String>(count)
        repeat(count) {
            val k = readString()
            val v = readString()
            map[k] = v
        }
        return map
    }

    /** Reads a `VInt`-counted string set. */
    public open fun readSetOfStrings(): Set<String> {
        val count = readVInt()
        if (count < 0) throw CorruptIndexException("Negative set count: $count")
        if (count == 0) return emptySet()
        val set = LinkedHashSet<String>(count)
        repeat(count) {
            set.add(readString())
        }
        return set
    }

    /** Advances past [numBytes] bytes. */
    /** Reads [length] little-endian ints into [dst] from [offset], like Lucene's `DataInput.readInts`. */
    public open fun readInts(dst: IntArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= dst.size) { "Invalid range: offset=$offset length=$length size=${dst.size}" }
        for (i in 0 until length) dst[offset + i] = readInt()
    }

    /** Reads [length] little-endian longs into [dst] from [offset], like Lucene's `DataInput.readLongs`. */
    public open fun readLongs(dst: LongArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= dst.size) { "Invalid range: offset=$offset length=$length size=${dst.size}" }
        for (i in 0 until length) dst[offset + i] = readLong()
    }

    /** Reads [length] floats, each stored as its int bits, into [dst] from [offset], like Lucene's `DataInput.readFloats`. */
    public open fun readFloats(dst: FloatArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= dst.size) { "Invalid range: offset=$offset length=$length size=${dst.size}" }
        for (i in 0 until length) dst[offset + i] = Float.fromBits(readInt())
    }

    /**
     * Reads one group of four group-varint ints into [dst] from [offset], like Lucene's `DataInput.readGroupVInt`:
     * a flag byte holding each int's byte count minus one, two bits each, then the ints in little-endian order.
     */
    public open fun readGroupVInt(dst: IntArray, offset: Int) {
        val flag = readByte().toInt() and 0xFF
        dst[offset] = readIntInGroup(flag ushr 6)
        dst[offset + 1] = readIntInGroup((flag ushr 4) and 0x03)
        dst[offset + 2] = readIntInGroup((flag ushr 2) and 0x03)
        dst[offset + 3] = readIntInGroup(flag and 0x03)
    }

    /** Reads [limit] ints written by [DataOutput.writeGroupVInts], like Lucene's `GroupVIntUtil.readGroupVInts`. */
    public fun readGroupVInts(dst: IntArray, limit: Int) {
        var i = 0
        while (i <= limit - 4) {
            readGroupVInt(dst, i)
            i += 4
        }
        while (i < limit) dst[i++] = readVInt()
    }

    private fun readIntInGroup(numBytesMinus1: Int): Int = when (numBytesMinus1) {
        0 -> readByte().toInt() and 0xFF
        1 -> readShort().toInt() and 0xFFFF
        2 -> (readShort().toInt() and 0xFFFF) or ((readByte().toInt() and 0xFF) shl 16)
        else -> readInt()
    }

    public open fun skipBytes(numBytes: Long) {
        require(numBytes >= 0) { "numBytes must be non-negative: $numBytes" }
        var remaining = numBytes
        val scratch = ByteArray(minOf(4096L, numBytes).toInt())
        while (remaining > 0) {
            val chunk = minOf(scratch.size.toLong(), remaining).toInt()
            readBytes(scratch, 0, chunk)
            remaining -= chunk
        }
    }
}

/**
 * Sequential binary writer matching Apache Lucene's `DataOutput` wire encoding.
 */
public abstract class DataOutput {
    /** Writes a single byte [b]. */
    public abstract fun writeByte(b: Byte)

    /** Writes [length] bytes from [src] starting at [offset]. */
    public abstract fun writeBytes(src: ByteArray, offset: Int = 0, length: Int = src.size - offset)

    /** Writes a little-endian 16-bit integer [i]. */
    public open fun writeShort(i: Short) {
        val v = i.toInt()
        writeByte((v and 0xFF).toByte())
        writeByte(((v ushr 8) and 0xFF).toByte())
    }

    /** Writes a little-endian 32-bit integer [i]. */
    public open fun writeInt(i: Int) {
        writeByte((i and 0xFF).toByte())
        writeByte(((i ushr 8) and 0xFF).toByte())
        writeByte(((i ushr 16) and 0xFF).toByte())
        writeByte(((i ushr 24) and 0xFF).toByte())
    }

    /** Writes a big-endian 32-bit integer [i]. */
    public open fun writeBEInt(i: Int) {
        writeByte(((i ushr 24) and 0xFF).toByte())
        writeByte(((i ushr 16) and 0xFF).toByte())
        writeByte(((i ushr 8) and 0xFF).toByte())
        writeByte((i and 0xFF).toByte())
    }

    /** Writes a little-endian 64-bit integer [l]. */
    public open fun writeLong(l: Long) {
        writeInt(l.toInt())
        writeInt((l ushr 32).toInt())
    }

    /** Writes a big-endian 64-bit integer [l]. */
    public open fun writeBELong(l: Long) {
        writeBEInt((l ushr 32).toInt())
        writeBEInt(l.toInt())
    }

    /** Writes an unsigned variable-length 32-bit integer [i]. */
    public open fun writeVInt(i: Int) {
        var v = i
        while ((v and 0x7F.inv()) != 0) {
            writeByte(((v and 0x7F) or 0x80).toByte())
            v = v ushr 7
        }
        writeByte(v.toByte())
    }

    /** Writes a ZigZag-encoded variable-length 32-bit integer [i]. */
    public open fun writeZInt(i: Int) {
        writeVInt((i shl 1) xor (i shr 31))
    }

    /** Writes a non-negative variable-length 64-bit integer [l]. */
    public open fun writeVLong(l: Long) {
        require(l >= 0L) { "Cannot write negative VLong: $l" }
        var v = l
        while ((v and 0x7FL.inv()) != 0L) {
            writeByte(((v and 0x7FL) or 0x80L).toByte())
            v = v ushr 7
        }
        writeByte(v.toByte())
    }

    /** Writes a ZigZag-encoded variable-length 64-bit integer [l] (supporting the full 64-bit range). */
    public open fun writeZLong(l: Long) {
        var v = (l shl 1) xor (l shr 63)
        while ((v and 0x7FL.inv()) != 0L) {
            writeByte(((v and 0x7FL) or 0x80L).toByte())
            v = v ushr 7
        }
        writeByte(v.toByte())
    }

    /** Writes a `VInt`-length-prefixed UTF-8 string [s]. */
    public open fun writeString(s: String) {
        val bytes = s.encodeToByteArray()
        writeVInt(bytes.size)
        if (bytes.isNotEmpty()) {
            writeBytes(bytes, 0, bytes.size)
        }
    }

    /** Writes a `VInt`-counted string map. */
    public open fun writeMapOfStrings(map: Map<String, String>) {
        writeVInt(map.size)
        for ((k, v) in map) {
            writeString(k)
            writeString(v)
        }
    }

    /** Writes a `VInt`-counted string set. */
    public open fun writeSetOfStrings(set: Set<String>) {
        writeVInt(set.size)
        for (s in set) {
            writeString(s)
        }
    }

    /** Copies [numBytes] from [input] into this output. */
    /**
     * Writes the first [limit] of [values] with group-varint encoding, like Lucene's `DataOutput.writeGroupVInts`:
     * each full group of four as a flag byte and the ints' low bytes little-endian, and any tail as vints.
     */
    public open fun writeGroupVInts(values: IntArray, limit: Int) {
        val scratch = ByteArray(17)
        var readPos = 0
        while (limit - readPos >= 4) {
            var writePos = 1
            var flag = 0
            for (k in 0 until 4) {
                val v = values[readPos++]
                val n = 4 - ((v or 1).countLeadingZeroBits() ushr 3)
                flag = flag or ((n - 1) shl (6 - 2 * k))
                for (b in 0 until n) scratch[writePos + b] = (v ushr (8 * b)).toByte()
                writePos += n
            }
            scratch[0] = flag.toByte()
            writeBytes(scratch, 0, writePos)
        }
        while (readPos < limit) writeVInt(values[readPos++])
    }

    public open fun copyBytes(input: DataInput, numBytes: Long) {
        require(numBytes >= 0) { "numBytes must be non-negative: $numBytes" }
        var remaining = numBytes
        val buf = ByteArray(minOf(8192L, numBytes).toInt())
        while (remaining > 0) {
            val chunk = minOf(buf.size.toLong(), remaining).toInt()
            input.readBytes(buf, 0, chunk)
            writeBytes(buf, 0, chunk)
            remaining -= chunk
        }
    }
}

/** In-memory [DataOutput] backed by a growable byte array. */
public class ByteArrayDataOutput(initialCapacity: Int = 256) : DataOutput() {
    private var buf = ByteArray(initialCapacity.coerceAtLeast(16))
    private var pos = 0

    /** Number of bytes written so far. */
    public val size: Int get() = pos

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

    /** Returns a copy of the written bytes. */
    public fun toByteArray(): ByteArray = buf.copyOf(pos)

    private fun ensureCapacity(extra: Int) {
        val needed = pos + extra
        if (needed <= buf.size) return
        var newCap = buf.size * 2
        while (newCap < needed) newCap *= 2
        buf = buf.copyOf(newCap)
    }
}

/**
 * In-memory [DataInput] over a slice of a [ByteArray], like Lucene's `ByteArrayDataInput`. It can be
 * pointed at a new slice with [reset] and reused, which term dictionaries do for every block they
 * decode. With no arguments it starts over an empty array.
 */
public class ByteArrayDataInput(
    data: ByteArray = EMPTY,
    offset: Int = 0,
    length: Int = data.size - offset,
) : DataInput() {
    private var data: ByteArray = data
    private var start = offset
    private var pos = offset
    private var end = offset + length

    init {
        checkSlice(data, offset, length)
    }

    /** Current byte position in the underlying array; setting it moves the read pointer. */
    public var position: Int
        get() = pos
        set(value) {
            require(value in 0..end) { "Invalid position $value (end=$end)" }
            pos = value
        }

    /** Remaining unread bytes in this slice. */
    public val remaining: Int get() = end - pos

    /** Length of the current slice in bytes. */
    public fun length(): Int = end - start

    /** `true` once every byte of the slice has been read. */
    public fun eof(): Boolean = pos == end

    /** Points this input at [length] bytes of [bytes] from [offset], and rewinds to that offset. */
    public fun reset(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size - offset) {
        checkSlice(bytes, offset, length)
        data = bytes
        start = offset
        pos = offset
        end = offset + length
    }

    /** Moves the read pointer back to the start of the current slice. */
    public fun rewind() {
        pos = start
    }

    override fun skipBytes(numBytes: Long) {
        require(numBytes >= 0) { "numBytes must be >= 0, got $numBytes" }
        if (pos + numBytes > end) throw EndOfFileException("Skip past end: pos=$pos skip=$numBytes end=$end")
        pos += numBytes.toInt()
    }

    override fun readByte(): Byte {
        if (pos >= end) throw EndOfFileException("Read past end at $pos")
        return data[pos++]
    }

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= dest.size) {
            "Invalid dest range: offset=$offset length=$length size=${dest.size}"
        }
        if (pos + length > end) throw EndOfFileException("Read past end: pos=$pos len=$length end=$end")
        if (length == 0) return
        data.copyInto(dest, destinationOffset = offset, startIndex = pos, endIndex = pos + length)
        pos += length
    }

    private companion object {
        val EMPTY = ByteArray(0)

        fun checkSlice(bytes: ByteArray, offset: Int, length: Int) {
            require(offset >= 0 && length >= 0 && offset + length <= bytes.size) {
                "Invalid slice: offset=$offset length=$length size=${bytes.size}"
            }
        }
    }
}
