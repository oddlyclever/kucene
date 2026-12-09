package com.oddlyclever.kucene.apache.lucene9

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Pure-Kotlin port of Apache Lucene's `LowercaseAsciiCompression` used by `Lucene90BlockTree`
 * suffix compression (`CompressionAlgorithm.LOWERCASE_ASCII`).
 */
internal object LowercaseAsciiCompression {
    private fun isCompressible(b: Int): Boolean {
        val high3Bits = (b + 1) and 0x1F.inv()
        return high3Bits == 0x20 || high3Bits == 0x60
    }

    /**
     * Compresses [input]`[0 until len]` into [out], returning `true` if compressed or `false` if the
     * input is too short or contains too many non-lowercase-ASCII exceptions.
     */
    fun compress(input: ByteArray, len: Int, out: DataOutput): Boolean {
        if (len < 8) return false

        val maxExceptions = len ushr 5
        var previousExceptionIndex = 0
        var numExceptions = 0
        for (i in 0 until len) {
            val b = input[i].toInt() and 0xFF
            if (!isCompressible(b)) {
                while (i - previousExceptionIndex > 0xFF) {
                    numExceptions++
                    previousExceptionIndex += 0xFF
                }
                if (++numExceptions > maxExceptions) {
                    return false
                }
                previousExceptionIndex = i
            }
        }

        val compressedLen = len - (len ushr 2)
        val tmp = ByteArray(len) { i ->
            val b = (input[i].toInt() and 0xFF) + 1
            ((b and 0x1F) or ((b and 0x40) ushr 1)).toByte()
        }

        var o = 0
        for (i in compressedLen until len) {
            val idx = o++
            tmp[idx] = (tmp[idx].toInt() or ((tmp[i].toInt() and 0x30) shl 2)).toByte()
        }
        for (i in compressedLen until len) {
            val idx = o++
            tmp[idx] = (tmp[idx].toInt() or ((tmp[i].toInt() and 0x0C) shl 4)).toByte()
        }
        for (i in compressedLen until len) {
            val idx = o++
            tmp[idx] = (tmp[idx].toInt() or ((tmp[i].toInt() and 0x03) shl 6)).toByte()
        }

        out.writeBytes(tmp, 0, compressedLen)
        out.writeVInt(numExceptions)
        if (numExceptions > 0) {
            previousExceptionIndex = 0
            for (i in 0 until len) {
                val b = input[i].toInt() and 0xFF
                if (!isCompressible(b)) {
                    while (i - previousExceptionIndex > 0xFF) {
                        out.writeByte(0xFF.toByte())
                        previousExceptionIndex += 0xFF
                        out.writeByte(input[previousExceptionIndex])
                    }
                    out.writeByte((i - previousExceptionIndex).toByte())
                    previousExceptionIndex = i
                    out.writeByte(b.toByte())
                }
            }
        }
        return true
    }

    /** Decompresses [len] bytes from [input] into [out]. */
    fun decompress(input: DataInput, out: ByteArray, len: Int) {
        val saved = len ushr 2
        val compressedLen = len - saved
        input.readBytes(out, 0, compressedLen)

        for (i in 0 until saved) {
            val b0 = out[i].toInt() and 0xC0
            val b1 = out[saved + i].toInt() and 0xC0
            val b2 = out[(saved shl 1) + i].toInt() and 0xC0
            out[compressedLen + i] = ((b0 ushr 2) or (b1 ushr 4) or (b2 ushr 6)).toByte()
        }

        for (i in 0 until len) {
            val b = out[i].toInt()
            out[i] = (((b and 0x1F) or 0x20 or ((b and 0x20) shl 1)) - 1).toByte()
        }

        val numExceptions = input.readVInt()
        var idx = 0
        for (e in 0 until numExceptions) {
            idx += input.readByte().toInt() and 0xFF
            out[idx] = input.readByte()
        }
    }
}
