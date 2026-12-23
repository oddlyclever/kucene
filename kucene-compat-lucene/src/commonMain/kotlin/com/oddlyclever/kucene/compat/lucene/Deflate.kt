package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException

/**
 * Raw DEFLATE (RFC 1951) in pure Kotlin, with preset-dictionary support, for the stored fields and term
 * vectors Lucene writes in `BEST_COMPRESSION` mode (`DeflateWithPresetDictCompressionMode`, which uses
 * `java.util.zip.Deflater` with `nowrap`).
 *
 * [inflate] decodes stored, fixed-Huffman and dynamic-Huffman blocks, so it reads anything zlib writes.
 * [deflate] finds LZ77 matches with hash chains over a 32 KiB window (the dictionary included) and
 * emits fixed-Huffman blocks. Its output is valid DEFLATE that zlib and Lucene read, but it is not
 * byte-identical to zlib's and compresses somewhat less well, since zlib builds dynamic Huffman tables.
 */
public object Deflate {
    private const val WINDOW = 32768
    private const val MIN_MATCH = 3
    private const val MAX_MATCH = 258
    private const val MAX_CHAIN = 128
    private const val HASH_BITS = 15

    private val LENGTH_BASE = intArrayOf(3, 4, 5, 6, 7, 8, 9, 10, 11, 13, 15, 17, 19, 23, 27, 31, 35, 43, 51, 59, 67, 83, 99, 115, 131, 163, 195, 227, 258)
    private val LENGTH_EXTRA = intArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 1, 1, 1, 1, 2, 2, 2, 2, 3, 3, 3, 3, 4, 4, 4, 4, 5, 5, 5, 5, 0)
    private val DIST_BASE = intArrayOf(1, 2, 3, 4, 5, 7, 9, 13, 17, 25, 33, 49, 65, 97, 129, 193, 257, 385, 513, 769, 1025, 1537, 2049, 3073, 4097, 6145, 8193, 12289, 16385, 24577)
    private val DIST_EXTRA = intArrayOf(0, 0, 0, 0, 1, 1, 2, 2, 3, 3, 4, 4, 5, 5, 6, 6, 7, 7, 8, 8, 9, 9, 10, 10, 11, 11, 12, 12, 13, 13)
    private val CODE_LENGTH_ORDER = intArrayOf(16, 17, 18, 0, 8, 7, 9, 6, 10, 5, 11, 4, 12, 3, 13, 2, 14, 1, 15)

    // ---------------------------------------------------------------- inflate

    /**
     * Decodes the raw DEFLATE stream `src[offset until offset + length]`, with [dictionary] as the
     * history that back-references may reach into, and returns the decoded bytes.
     *
     * @throws CorruptIndexException if the stream is malformed.
     */
    public fun inflate(src: ByteArray, offset: Int = 0, length: Int = src.size - offset, dictionary: ByteArray = ByteArray(0)): ByteArray {
        val input = BitReader(src, offset, offset + length)
        var out = dictionary.copyOf(maxOf(dictionary.size + 64, dictionary.size + length * 4))
        var n = dictionary.size
        fun ensure(extra: Int) {
            if (n + extra > out.size) out = out.copyOf(maxOf(out.size * 2, n + extra))
        }
        do {
            val last = input.bits(1) == 1
            val type = input.bits(2)
            when (type) {
                0 -> {
                    input.alignToByte()
                    val len = input.bits(16)
                    val nlen = input.bits(16)
                    if (len != (nlen.inv() and 0xFFFF)) throw CorruptIndexException("invalid stored block length")
                    ensure(len)
                    for (i in 0 until len) out[n++] = input.bits(8).toByte()
                }
                1, 2 -> {
                    val (litLen, dist) = if (type == 1) FIXED_TABLES else readDynamicTables(input)
                    while (true) {
                        val sym = litLen.decode(input)
                        if (sym < 256) {
                            ensure(1)
                            out[n++] = sym.toByte()
                        } else if (sym == 256) {
                            break
                        } else {
                            val li = sym - 257
                            if (li >= 29) throw CorruptIndexException("invalid length symbol $sym")
                            val len = LENGTH_BASE[li] + input.bits(LENGTH_EXTRA[li])
                            val di = dist.decode(input)
                            if (di >= 30) throw CorruptIndexException("invalid distance symbol $di")
                            val d = DIST_BASE[di] + input.bits(DIST_EXTRA[di])
                            if (d > n) throw CorruptIndexException("distance $d too far back")
                            ensure(len)
                            for (i in 0 until len) {
                                out[n] = out[n - d]
                                n++
                            }
                        }
                    }
                }
                else -> throw CorruptIndexException("invalid DEFLATE block type")
            }
        } while (!last)
        return out.copyOfRange(dictionary.size, n)
    }

    private class Huffman(lengths: IntArray) {
        val count = IntArray(16)
        val symbols = IntArray(lengths.size)

        init {
            for (l in lengths) count[l]++
            count[0] = 0
            val offs = IntArray(16)
            for (i in 1 until 15) offs[i + 1] = offs[i] + count[i]
            for (s in lengths.indices) if (lengths[s] != 0) symbols[offs[lengths[s]]++] = s
        }

        fun decode(input: BitReader): Int {
            var code = 0
            var first = 0
            var index = 0
            for (len in 1..15) {
                code = code or input.bits(1)
                val c = count[len]
                if (code - c < first) return symbols[index + (code - first)]
                index += c
                first = (first + c) shl 1
                code = code shl 1
            }
            throw CorruptIndexException("invalid Huffman code")
        }
    }

    private val FIXED_TABLES: Pair<Huffman, Huffman> by lazy {
        val lit = IntArray(288) { s -> when { s < 144 -> 8; s < 256 -> 9; s < 280 -> 7; else -> 8 } }
        Huffman(lit) to Huffman(IntArray(30) { 5 })
    }

    private fun readDynamicTables(input: BitReader): Pair<Huffman, Huffman> {
        val hlit = input.bits(5) + 257
        val hdist = input.bits(5) + 1
        val hclen = input.bits(4) + 4
        val clLengths = IntArray(19)
        for (i in 0 until hclen) clLengths[CODE_LENGTH_ORDER[i]] = input.bits(3)
        val cl = Huffman(clLengths)
        val lengths = IntArray(hlit + hdist)
        var i = 0
        while (i < hlit + hdist) {
            when (val sym = cl.decode(input)) {
                in 0..15 -> lengths[i++] = sym
                16 -> {
                    if (i == 0) throw CorruptIndexException("repeat with no previous length")
                    val prev = lengths[i - 1]
                    repeat(3 + input.bits(2)) { lengths[i++] = prev }
                }
                17 -> repeat(3 + input.bits(3)) { lengths[i++] = 0 }
                else -> repeat(11 + input.bits(7)) { lengths[i++] = 0 }
            }
        }
        return Huffman(lengths.copyOfRange(0, hlit)) to Huffman(lengths.copyOfRange(hlit, hlit + hdist))
    }

    private class BitReader(private val src: ByteArray, private var pos: Int, private val end: Int) {
        private var bitBuf = 0L
        private var bitCount = 0

        fun bits(n: Int): Int {
            if (n == 0) return 0
            while (bitCount < n) {
                val b = if (pos < end) src[pos].toInt() and 0xFF else 0 // zlib tolerates reading past the end by a padding byte
                pos++
                bitBuf = bitBuf or (b.toLong() shl bitCount)
                bitCount += 8
            }
            val v = (bitBuf and ((1L shl n) - 1)).toInt()
            bitBuf = bitBuf ushr n
            bitCount -= n
            return v
        }

        fun alignToByte() {
            val drop = bitCount and 7
            bitBuf = bitBuf ushr drop
            bitCount -= drop
        }
    }

    // ---------------------------------------------------------------- deflate

    /**
     * Compresses `src[offset until offset + length]` to a raw DEFLATE stream, letting back-references
     * reach into [dictionary] as zlib's `setDictionary` does.
     */
    public fun deflate(src: ByteArray, offset: Int = 0, length: Int = src.size - offset, dictionary: ByteArray = ByteArray(0)): ByteArray {
        val data = dictionary + src.copyOfRange(offset, offset + length)
        val start = dictionary.size
        val end = data.size
        val out = BitWriter()
        out.write(1, 1) // final block
        out.write(1, 2) // fixed Huffman
        val head = IntArray(1 shl HASH_BITS) { -1 }
        val prev = IntArray(data.size)
        fun hash(i: Int): Int =
            (((data[i].toInt() and 0xFF) shl 10) xor ((data[i + 1].toInt() and 0xFF) shl 5) xor (data[i + 2].toInt() and 0xFF)) and ((1 shl HASH_BITS) - 1)
        fun insert(i: Int) {
            if (i + MIN_MATCH <= end) {
                val h = hash(i)
                prev[i] = head[h]
                head[h] = i
            }
        }
        for (i in maxOf(0, start - WINDOW) until start) insert(i)
        var i = start
        while (i < end) {
            var bestLen = 0
            var bestDist = 0
            if (i + MIN_MATCH <= end) {
                var cand = head[hash(i)]
                var chain = 0
                val maxLen = minOf(MAX_MATCH, end - i)
                while (cand >= 0 && i - cand <= WINDOW && chain < MAX_CHAIN) {
                    var l = 0
                    while (l < maxLen && data[cand + l] == data[i + l]) l++
                    if (l > bestLen) {
                        bestLen = l
                        bestDist = i - cand
                        if (l == maxLen) break
                    }
                    cand = prev[cand]
                    chain++
                }
            }
            if (bestLen >= MIN_MATCH) {
                writeLength(out, bestLen)
                writeDistance(out, bestDist)
                for (k in 0 until bestLen) insert(i + k)
                i += bestLen
            } else {
                writeLiteral(out, data[i].toInt() and 0xFF)
                insert(i)
                i++
            }
        }
        writeLiteral(out, 256)
        return out.toByteArray()
    }

    private fun writeLiteral(out: BitWriter, sym: Int) {
        when {
            sym < 144 -> out.writeCode(0x30 + sym, 8)
            sym < 256 -> out.writeCode(0x190 + sym - 144, 9)
            sym < 280 -> out.writeCode(sym - 256, 7)
            else -> out.writeCode(0xC0 + sym - 280, 8)
        }
    }

    private fun writeLength(out: BitWriter, len: Int) {
        var li = 28
        while (LENGTH_BASE[li] > len) li--
        writeLiteral(out, 257 + li)
        out.write(len - LENGTH_BASE[li], LENGTH_EXTRA[li])
    }

    private fun writeDistance(out: BitWriter, dist: Int) {
        var di = 29
        while (DIST_BASE[di] > dist) di--
        out.writeCode(di, 5)
        out.write(dist - DIST_BASE[di], DIST_EXTRA[di])
    }

    private class BitWriter {
        private var bytes = ByteArray(256)
        private var n = 0
        private var bitBuf = 0L
        private var bitCount = 0

        /** Writes [count] bits of [value], least significant first. */
        fun write(value: Int, count: Int) {
            if (count == 0) return
            bitBuf = bitBuf or ((value.toLong() and ((1L shl count) - 1)) shl bitCount)
            bitCount += count
            while (bitCount >= 8) {
                if (n == bytes.size) bytes = bytes.copyOf(n * 2)
                bytes[n++] = bitBuf.toByte()
                bitBuf = bitBuf ushr 8
                bitCount -= 8
            }
        }

        /** Writes a Huffman code, most significant bit first, as DEFLATE requires. */
        fun writeCode(code: Int, length: Int) {
            var reversed = 0
            for (k in 0 until length) reversed = reversed or (((code ushr k) and 1) shl (length - 1 - k))
            write(reversed, length)
        }

        fun toByteArray(): ByteArray {
            if (bitCount > 0) {
                if (n == bytes.size) bytes = bytes.copyOf(n + 1)
                bytes[n++] = bitBuf.toByte()
                bitBuf = 0
                bitCount = 0
            }
            return bytes.copyOf(n)
        }
    }
}
