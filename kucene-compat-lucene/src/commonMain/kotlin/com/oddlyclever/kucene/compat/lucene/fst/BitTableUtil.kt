package com.oddlyclever.kucene.compat.lucene.fst

/**
 * Bit-table helpers for direct-addressing [Fst.Arc] nodes, matching Lucene's `BitTableUtil`.
 */
internal object BitTableUtil {
    fun isBitSet(bitIndex: Int, reader: BytesReader): Boolean {
        require(bitIndex >= 0) { "bitIndex=$bitIndex" }
        reader.skipBytes((bitIndex shr 3).toLong())
        return (readUnsignedByte(reader) and (1L shl (bitIndex and 7))) != 0L
    }

    fun countBits(bitTableBytes: Int, reader: BytesReader): Int {
        require(bitTableBytes >= 0) { "bitTableBytes=$bitTableBytes" }
        var bitCount = 0
        repeat(bitTableBytes shr 3) {
            bitCount += reader.readLong().countOneBits()
        }
        val numRemainingBytes = bitTableBytes and 7
        if (numRemainingBytes != 0) {
            bitCount += readUpTo8Bytes(numRemainingBytes, reader).countOneBits()
        }
        return bitCount
    }

    fun countBitsUpTo(bitIndex: Int, reader: BytesReader): Int {
        require(bitIndex >= 0) { "bitIndex=$bitIndex" }
        var bitCount = 0
        repeat(bitIndex shr 6) {
            bitCount += reader.readLong().countOneBits()
        }
        val remainingBits = bitIndex and 63
        if (remainingBits != 0) {
            val numRemainingBytes = (remainingBits + 7) shr 3
            val mask = (1L shl bitIndex) - 1L
            bitCount += (readUpTo8Bytes(numRemainingBytes, reader) and mask).countOneBits()
        }
        return bitCount
    }

    fun nextBitSet(bitIndex: Int, bitTableBytes: Int, reader: BytesReader): Int {
        require(bitIndex >= -1 && bitIndex < bitTableBytes * 8) {
            "bitIndex=$bitIndex bitTableBytes=$bitTableBytes"
        }
        // Integer division rounds toward zero so bitIndex = -1 maps to byteIndex = 0.
        var byteIndex = bitIndex / 8
        val mask = -1 shl ((bitIndex + 1) and 7)
        var i: Int
        if (mask == -1 && bitIndex != -1) {
            reader.skipBytes((byteIndex + 1).toLong())
            i = 0
        } else {
            reader.skipBytes(byteIndex.toLong())
            i = (reader.readByte().toInt() and 0xFF) and mask
        }
        while (i == 0) {
            if (++byteIndex == bitTableBytes) {
                return -1
            }
            i = reader.readByte().toInt() and 0xFF
        }
        return i.countTrailingZeroBits() + (byteIndex shl 3)
    }

    fun previousBitSet(bitIndex: Int, reader: BytesReader): Int {
        require(bitIndex >= 0) { "bitIndex=$bitIndex" }
        var byteIndex = bitIndex shr 3
        reader.skipBytes(byteIndex.toLong())
        val mask = (1 shl (bitIndex and 7)) - 1
        var i = (reader.readByte().toInt() and 0xFF) and mask
        while (i == 0) {
            if (byteIndex-- == 0) {
                return -1
            }
            reader.skipBytes(-2L)
            i = reader.readByte().toInt() and 0xFF
        }
        return 31 - i.countLeadingZeroBits() + (byteIndex shl 3)
    }

    private fun readUnsignedByte(reader: BytesReader): Long = reader.readByte().toLong() and 0xFFL

    private fun readUpTo8Bytes(numBytes: Int, reader: BytesReader): Long {
        var remaining = numBytes
        var l = readUnsignedByte(reader)
        var shift = 0
        while (--remaining != 0) {
            shift += 8
            l = l or (readUnsignedByte(reader) shl shift)
        }
        return l
    }
}
