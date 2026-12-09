package com.oddlyclever.kucene.apache.lucene9

import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * Codec for Lucene 9.9+ GroupVInt blocks (4 unsigned 32-bit values per group plus VInt tail).
 */
internal object GroupVInt9 {
    /** Writes [limit] unsigned 32-bit integers from [values] using GroupVInt + VInt tail. */
    fun writeGroupVInts(out: DataOutput, values: LongArray, limit: Int) {
        var pos = 0
        val scratch = ByteArray(17)
        while (limit - pos >= 4) {
            var w = 1
            var flag = 0
            for (k in 0 until 4) {
                val v = values[pos + k].toInt()
                val n = numBytes(v)
                flag = flag or ((n - 1) shl (6 - 2 * k))
                for (b in 0 until n) {
                    scratch[w++] = (v ushr (8 * b)).toByte()
                }
            }
            scratch[0] = flag.toByte()
            out.writeBytes(scratch, 0, w)
            pos += 4
        }
        while (pos < limit) {
            out.writeVInt(values[pos++].toInt())
        }
    }

    /** Reads [limit] unsigned 32-bit integers into [values] using GroupVInt + VInt tail. */
    fun readGroupVInts(input: DataInput, values: LongArray, limit: Int) {
        var pos = 0
        while (limit - pos >= 4) {
            val flag = input.readByte().toInt() and 0xFF
            for (k in 0 until 4) {
                val n = ((flag ushr (6 - 2 * k)) and 3) + 1
                var v = 0
                for (b in 0 until n) {
                    v = v or ((input.readByte().toInt() and 0xFF) shl (8 * b))
                }
                values[pos + k] = v.toLong() and 0xFFFFFFFFL
            }
            pos += 4
        }
        while (pos < limit) {
            values[pos++] = input.readVInt().toLong() and 0xFFFFFFFFL
        }
    }

    private fun numBytes(v: Int): Int = maxOf(1, 4 - (v.countLeadingZeroBits() ushr 3))
}
