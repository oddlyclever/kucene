package com.oddlyclever.kucene.store.compress

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Compresses byte sequences predominantly in the `[0x1F, 0x3F)` or `[0x5F, 0x7F)` ASCII ranges
 * (digits, lowercase letters, `.`, `-`, `_`) by packing 4 bytes into 3 plus sparse exception deltas,
 * byte-identical to Apache Lucene's `org.apache.lucene.util.compress.LowercaseAsciiCompression`.
 */
public object LowercaseAsciiCompression {
    private fun isCompressible(b: Int): Boolean {
        val high3Bits = (b + 1) and 0x1F.inv()
        return high3Bits == 0x20 || high3Bits == 0x60
    }

    /**
     * Attempts to compress `input[0 until len]` using scratch buffer [tmp] into [out].
     *
     * Returns `false` (writing nothing) if [len] `< 8` or exceptions exceed `len ushr 5`.
     */
    public fun compress(
        input: ByteArray,
        len: Int,
        tmp: ByteArray,
        out: DataOutput,
    ): Boolean {
        if (len < 8) {
            return false
        }

        val maxExceptions = len ushr 5
        var previousExceptionIndex = 0
        var numExceptions = 0
        for (i in 0 until len) {
            val b = input[i].toInt() and 0xFF
            if (!isCompressible(b)) {
                while (i - previousExceptionIndex > 0xFF) {
                    ++numExceptions
                    previousExceptionIndex += 0xFF
                }
                if (++numExceptions > maxExceptions) {
                    return false
                }
                previousExceptionIndex = i
            }
        }

        val compressedLen = len - (len ushr 2)
        for (i in 0 until len) {
            val b = (input[i].toInt() and 0xFF) + 1
            tmp[i] = ((b and 0x1F) or ((b and 0x40) ushr 1)).toByte()
        }

        var o = 0
        for (i in compressedLen until len) {
            val cur = tmp[o].toInt() and 0xFF
            tmp[o] = (cur or ((tmp[i].toInt() and 0x30) shl 2)).toByte()
            o++
        }
        for (i in compressedLen until len) {
            val cur = tmp[o].toInt() and 0xFF
            tmp[o] = (cur or ((tmp[i].toInt() and 0x0C) shl 4)).toByte()
            o++
        }
        for (i in compressedLen until len) {
            val cur = tmp[o].toInt() and 0xFF
            tmp[o] = (cur or ((tmp[i].toInt() and 0x03) shl 6)).toByte()
            o++
        }

        out.writeBytes(tmp, 0, compressedLen)

        out.writeVInt(numExceptions)
        if (numExceptions > 0) {
            previousExceptionIndex = 0
            var numExceptions2 = 0
            for (i in 0 until len) {
                val b = input[i].toInt() and 0xFF
                if (!isCompressible(b)) {
                    while (i - previousExceptionIndex > 0xFF) {
                        out.writeByte(0xFF.toByte())
                        previousExceptionIndex += 0xFF
                        out.writeByte(input[previousExceptionIndex])
                        numExceptions2++
                    }
                    out.writeByte((i - previousExceptionIndex).toByte())
                    previousExceptionIndex = i
                    out.writeByte(b.toByte())
                    numExceptions2++
                }
            }
            check(numExceptions == numExceptions2) {
                "$numExceptions <> $numExceptions2"
            }
        }

        return true
    }

    /**
     * Decompresses [len] original bytes encoded with [compress] from [input] into `out[0 until len]`.
     */
    public fun decompress(
        input: DataInput,
        out: ByteArray,
        len: Int,
    ) {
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
        for (exception in 0 until numExceptions) {
            idx += input.readByte().toInt() and 0xFF
            out[idx] = input.readByte()
        }
    }
}
