package com.oddlyclever.kucene.compat.lucene9

import com.oddlyclever.kucene.compat.lucene.FieldInfo as ApacheFieldInfo
import com.oddlyclever.kucene.compat.lucene.FieldInfos as ApacheFieldInfos
import com.oddlyclever.kucene.compat.lucene.IndexOptions as ApacheIndexOptions
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/** Resettable in-memory [DataOutput] with direct buffer access. */
internal class BufferDataOutput(initialCapacity: Int = 256) : DataOutput() {
    var buffer: ByteArray = ByteArray(initialCapacity.coerceAtLeast(16))
        private set

    var size: Int = 0
        private set

    fun reset() {
        size = 0
    }

    override fun writeByte(b: Byte) {
        ensureCapacity(1)
        buffer[size++] = b
    }

    override fun writeBytes(src: ByteArray, offset: Int, length: Int) {
        require(offset >= 0 && length >= 0 && offset + length <= src.size) {
            "Invalid range: offset=$offset length=$length size=${src.size}"
        }
        if (length == 0) return
        ensureCapacity(length)
        src.copyInto(buffer, destinationOffset = size, startIndex = offset, endIndex = offset + length)
        size += length
    }

    fun copyTo(out: DataOutput) {
        if (size > 0) {
            out.writeBytes(buffer, 0, size)
        }
    }

    fun toByteArray(): ByteArray = buffer.copyOf(size)

    private fun ensureCapacity(extra: Int) {
        val needed = size + extra
        if (needed <= buffer.size) return
        var newCap = buffer.size shl 1
        while (newCap < needed) newCap = newCap shl 1
        buffer = buffer.copyOf(newCap)
    }
}

/** Mutable [DataInput] cursor over a resettable [ByteArray] slice. */
internal class MutableByteArrayDataInput : DataInput() {
    var bytes: ByteArray = EMPTY_BYTES
        private set
    var position: Int = 0
    private var limit: Int = 0

    fun reset(data: ByteArray, offset: Int = 0, length: Int = data.size - offset) {
        bytes = data
        position = offset
        limit = offset + length
    }

    val length: Int get() = limit

    override fun readByte(): Byte = bytes[position++]

    override fun readBytes(dest: ByteArray, offset: Int, length: Int) {
        if (length == 0) return
        bytes.copyInto(dest, destinationOffset = offset, startIndex = position, endIndex = position + length)
        position += length
    }

    override fun skipBytes(numBytes: Long) {
        position += numBytes.toInt()
    }

    companion object {
        val EMPTY_BYTES: ByteArray = ByteArray(0)
    }
}

internal fun ApacheIndexOptions.hasFreqs(): Boolean = this >= ApacheIndexOptions.DocsAndFreqs
internal fun ApacheIndexOptions.hasPositions(): Boolean = this >= ApacheIndexOptions.DocsAndFreqsAndPositions
internal fun ApacheIndexOptions.hasOffsets(): Boolean = this >= ApacheIndexOptions.DocsAndFreqsAndPositionsAndOffsets

internal fun ApacheFieldInfos.hasProx(): Boolean = any { it.indexOptions.hasPositions() }
internal fun ApacheFieldInfos.hasOffsets(): Boolean = any { it.indexOptions.hasOffsets() }
internal fun ApacheFieldInfos.hasPayloads(): Boolean = any { it.storePayloads }

internal fun compareUnsignedBytes(a: ByteArray, aStart: Int, aEnd: Int, b: ByteArray, bStart: Int, bEnd: Int): Int {
    val aLen = aEnd - aStart
    val bLen = bEnd - bStart
    val minLen = minOf(aLen, bLen)
    for (i in 0 until minLen) {
        val diff = (a[aStart + i].toInt() and 0xFF) - (b[bStart + i].toInt() and 0xFF)
        if (diff != 0) return diff
    }
    return aLen - bLen
}

internal fun compareUnsignedLong(a: Long, b: Long): Int =
    (a xor Long.MIN_VALUE).compareTo(b xor Long.MIN_VALUE)
