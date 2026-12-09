package com.oddlyclever.kucene.store

/**
 * Pure-Kotlin IEEE 802.3 CRC-32 checksum matching `java.util.zip.CRC32` and Apache Lucene
 * `CodecUtil` footers.
 */
public class Crc32 {
    private var crc: Int = -1

    /** Current unsigned 32-bit CRC value in `[0, 0xFFFFFFFF]`. */
    public val value: Long get() = (crc xor -1).toLong() and 0xFFFFFFFFL

    /** Resets the checksum to its initial state (`0`). */
    public fun reset() {
        crc = -1
    }

    /** Updates the checksum with single byte [b]. */
    public fun update(b: Byte) {
        val idx = (crc xor b.toInt()) and 0xFF
        crc = (crc ushr 8) xor TABLE[idx]
    }

    /** Updates the checksum with [length] bytes from [src] starting at [offset]. */
    public fun update(src: ByteArray, offset: Int = 0, length: Int = src.size - offset) {
        require(offset >= 0 && length >= 0 && offset + length <= src.size) {
            "Invalid range: offset=$offset length=$length size=${src.size}"
        }
        var c = crc
        val end = offset + length
        for (i in offset until end) {
            val idx = (c xor src[i].toInt()) and 0xFF
            c = (c ushr 8) xor TABLE[idx]
        }
        crc = c
    }

    public companion object {
        private val TABLE: IntArray = IntArray(256) { i ->
            var c = i
            repeat(8) {
                c = if ((c and 1) != 0) (c ushr 1) xor 0xEDB88320.toInt() else (c ushr 1)
            }
            c
        }

        /** Computes the CRC-32 checksum over [length] bytes of [src] starting at [offset]. */
        public fun compute(src: ByteArray, offset: Int = 0, length: Int = src.size - offset): Long {
            val c = Crc32()
            c.update(src, offset, length)
            return c.value
        }
    }
}
