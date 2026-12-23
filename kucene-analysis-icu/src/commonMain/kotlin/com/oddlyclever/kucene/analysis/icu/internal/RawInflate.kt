package com.oddlyclever.kucene.analysis.icu.internal

/**
 * Pure-Kotlin RFC 1951 raw DEFLATE decompressor (`nowrap = true`), supporting stored, fixed
 * Huffman, and dynamic Huffman blocks across all Kotlin Multiplatform targets.
 */
internal object RawInflate {
    private const val MAX_BITS: Int = 15
    private val CL_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)
    private val LEN_BASE = intArrayOf(
        3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31,
        35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258,
    )
    private val LEN_EXTRA = intArrayOf(
        0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2,
        3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0,
    )
    private val DIST_BASE = intArrayOf(
        1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193,
        257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577,
    )
    private val DIST_EXTRA = intArrayOf(
        0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6,
        7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13,
    )

    private val FIXED_LIT_TABLE: HuffmanTable by lazy {
        val lengths = IntArray(288)
        for (i in 0..143) lengths[i] = 8
        for (i in 144..255) lengths[i] = 9
        for (i in 256..279) lengths[i] = 7
        for (i in 280..287) lengths[i] = 8
        buildTable(lengths, 288)
    }

    private val FIXED_DIST_TABLE: HuffmanTable by lazy {
        buildTable(IntArray(32) { 5 }, 32)
    }

    fun inflate(input: ByteArray, initialCapacity: Int = input.size * 3): ByteArray {
        val reader = BitReader(input)
        val out = ByteBuffer(maxOf(16, initialCapacity))
        var isFinal: Int
        do {
            isFinal = reader.readBits(1)
            when (val blockType = reader.readBits(2)) {
                0 -> {
                    reader.alignToByte()
                    val len = reader.readU16()
                    val nlen = reader.readU16()
                    require((len xor 0xFFFF) == nlen) { "Corrupt stored DEFLATE block header" }
                    out.ensure(len)
                    reader.copyBytes(out, len)
                }
                1 -> decodeHuffmanBlock(reader, out, FIXED_LIT_TABLE, FIXED_DIST_TABLE)
                2 -> {
                    val hlit = reader.readBits(5) + 257
                    val hdist = reader.readBits(5) + 1
                    val hclen = reader.readBits(4) + 4
                    val clLengths = IntArray(19)
                    for (i in 0 until hclen) {
                        clLengths[CL_ORDER[i]] = reader.readBits(3)
                    }
                    val clTable = buildTable(clLengths, 19)
                    val total = hlit + hdist
                    val allLengths = IntArray(total)
                    var i = 0
                    while (i < total) {
                        val sym = clTable.decode(reader)
                        when {
                            sym < 16 -> allLengths[i++] = sym
                            sym == 16 -> {
                                require(i > 0) { "Invalid DEFLATE length repeat code 16 at index 0" }
                                val repeat = 3 + reader.readBits(2)
                                val prev = allLengths[i - 1]
                                repeat(repeat) { allLengths[i++] = prev }
                            }
                            sym == 17 -> {
                                val repeat = 3 + reader.readBits(3)
                                i += repeat
                            }
                            sym == 18 -> {
                                val repeat = 11 + reader.readBits(7)
                                i += repeat
                            }
                            else -> error("Invalid DEFLATE code-length symbol: $sym")
                        }
                    }
                    val litTable = buildTable(allLengths, hlit, offset = 0)
                    val distTable = buildTable(allLengths, hdist, offset = hlit)
                    decodeHuffmanBlock(reader, out, litTable, distTable)
                }
                else -> error("Invalid DEFLATE block type: $blockType")
            }
        } while (isFinal == 0)
        return out.toByteArray()
    }

    private fun decodeHuffmanBlock(
        reader: BitReader,
        out: ByteBuffer,
        litTable: HuffmanTable,
        distTable: HuffmanTable,
    ) {
        while (true) {
            val sym = litTable.decode(reader)
            when {
                sym < 256 -> out.writeByte(sym.toByte())
                sym == 256 -> return
                sym <= 285 -> {
                    val idx = sym - 257
                    val length = LEN_BASE[idx] + reader.readBits(LEN_EXTRA[idx])
                    val distSym = distTable.decode(reader)
                    require(distSym in 0 until 30) { "Invalid DEFLATE distance symbol: $distSym" }
                    val distance = DIST_BASE[distSym] + reader.readBits(DIST_EXTRA[distSym])
                    out.copyMatch(distance, length)
                }
                else -> error("Invalid DEFLATE literal/length symbol: $sym")
            }
        }
    }

    private fun buildTable(lengths: IntArray, count: Int, offset: Int = 0): HuffmanTable {
        val blCount = IntArray(MAX_BITS + 1)
        var maxLen = 0
        for (i in 0 until count) {
            val len = lengths[offset + i]
            if (len > 0) {
                blCount[len]++
                if (len > maxLen) maxLen = len
            }
        }
        val offsets = IntArray(MAX_BITS + 1)
        var totalSyms = 0
        for (bits in 1..MAX_BITS) {
            offsets[bits] = totalSyms
            totalSyms += blCount[bits]
        }
        val symbols = IntArray(totalSyms)
        val nextPos = offsets.copyOf()
        for (i in 0 until count) {
            val len = lengths[offset + i]
            if (len > 0) {
                symbols[nextPos[len]++] = i
            }
        }
        return HuffmanTable(blCount, offsets, symbols, maxLen)
    }

    private class HuffmanTable(
        private val counts: IntArray,
        private val offsets: IntArray,
        private val symbols: IntArray,
        private val maxLen: Int,
    ) {
        fun decode(reader: BitReader): Int {
            var code = 0
            var first = 0
            for (len in 1..maxLen) {
                code = code or reader.readBit()
                val cnt = counts[len]
                if (code - cnt < first) {
                    return symbols[offsets[len] + (code - first)]
                }
                first = (first + cnt) shl 1
                code = code shl 1
            }
            error("Invalid Huffman code in DEFLATE stream")
        }
    }

    private class BitReader(private val data: ByteArray) {
        private var pos: Int = 0
        private var bitBuf: Int = 0
        private var bitCount: Int = 0

        fun readBit(): Int {
            if (bitCount == 0) {
                require(pos < data.size) { "Unexpected end of DEFLATE stream" }
                bitBuf = data[pos++].toInt() and 0xFF
                bitCount = 8
            }
            val bit = bitBuf and 1
            bitBuf = bitBuf ushr 1
            bitCount--
            return bit
        }

        fun readBits(n: Int): Int {
            if (n == 0) return 0
            while (bitCount < n) {
                require(pos < data.size) { "Unexpected end of DEFLATE stream" }
                bitBuf = bitBuf or ((data[pos++].toInt() and 0xFF) shl bitCount)
                bitCount += 8
            }
            val value = bitBuf and ((1 shl n) - 1)
            bitBuf = bitBuf ushr n
            bitCount -= n
            return value
        }

        fun alignToByte() {
            pos -= bitCount ushr 3
            bitBuf = 0
            bitCount = 0
        }

        fun readU16(): Int {
            require(pos + 2 <= data.size) { "Unexpected end of stored DEFLATE header" }
            val lo = data[pos++].toInt() and 0xFF
            val hi = data[pos++].toInt() and 0xFF
            return lo or (hi shl 8)
        }

        fun copyBytes(out: ByteBuffer, len: Int) {
            require(pos + len <= data.size) { "Unexpected end of stored DEFLATE payload" }
            out.writeBytes(data, pos, len)
            pos += len
        }
    }

    private class ByteBuffer(initialCapacity: Int) {
        private var buf = ByteArray(initialCapacity)
        private var size = 0

        fun ensure(extra: Int) {
            val needed = size + extra
            if (needed <= buf.size) return
            var nextCap = maxOf(buf.size * 2, needed)
            buf = buf.copyOf(nextCap)
        }

        fun writeByte(b: Byte) {
            ensure(1)
            buf[size++] = b
        }

        fun writeBytes(src: ByteArray, offset: Int, len: Int) {
            ensure(len)
            src.copyInto(buf, destinationOffset = size, startIndex = offset, endIndex = offset + len)
            size += len
        }

        fun copyMatch(distance: Int, length: Int) {
            require(distance in 1..size) { "Invalid LZ77 back-reference distance $distance at size $size" }
            ensure(length)
            var src = size - distance
            for (i in 0 until length) {
                buf[size++] = buf[src++]
            }
        }

        fun toByteArray(): ByteArray = buf.copyOf(size)
    }
}
