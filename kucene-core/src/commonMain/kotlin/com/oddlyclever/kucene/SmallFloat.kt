package com.oddlyclever.kucene

/**
 * Floating-point byte quantization helpers matching Apache Lucene's `SmallFloat`
 * (`intToByte4` / `byte4ToInt`) for BM25 document length norms.
 */
internal object SmallFloat {
    private val MAX_INT4: Int = longToInt4(Int.MAX_VALUE.toLong())
    private val NUM_FREE_VALUES: Int = 255 - MAX_INT4

    internal val LENGTH_TABLE: FloatArray = FloatArray(256) { i ->
        byte4ToInt(i.toByte()).toFloat()
    }

    internal fun longToInt4(i: Long): Int {
        require(i >= 0L) { "Only supports non-negative values, got $i" }
        val numBits = 64 - i.countLeadingZeroBits()
        if (numBits < 4) {
            return i.toInt()
        }
        val shift = numBits - 4
        var encoded = (i ushr shift).toInt()
        encoded = encoded and 0x07
        encoded = encoded or ((shift + 1) shl 3)
        return encoded
    }

    internal fun int4ToLong(i: Int): Long {
        val bits = (i and 0x07).toLong()
        val shift = (i ushr 3) - 1
        return if (shift == -1) {
            bits
        } else {
            (bits or 0x08L) shl shift
        }
    }

    internal fun intToByte4(i: Int): Byte {
        require(i >= 0) { "Only supports non-negative values, got $i" }
        return if (i < NUM_FREE_VALUES) {
            i.toByte()
        } else {
            (NUM_FREE_VALUES + longToInt4((i - NUM_FREE_VALUES).toLong())).toByte()
        }
    }

    internal fun byte4ToInt(b: Byte): Int {
        val i = b.toInt() and 0xFF
        return if (i < NUM_FREE_VALUES) {
            i
        } else {
            (NUM_FREE_VALUES + int4ToLong(i - NUM_FREE_VALUES)).toInt()
        }
    }
}
