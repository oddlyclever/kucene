package com.oddlyclever.kucene.compat.lucene

import com.oddlyclever.kucene.store.CorruptIndexException
import com.oddlyclever.kucene.store.DataInput
import com.oddlyclever.kucene.store.DataOutput

/**
 * LZ4 block compression in the stream layout Lucene's `org.apache.lucene.util.compress.LZ4` reads and
 * writes, used by stored fields and term vectors.
 *
 * Each sequence is a token (literal length in the high nibble, match length minus 4 in the low nibble),
 * extra length bytes for nibbles of 15, the literals, and a little-endian 16-bit match distance. The
 * compressed stream carries no length of its own: the caller records the decompressed length and passes
 * it back to [decompress].
 *
 * The compressors are ports of Lucene's two match finders ([FastCompressionHashTable] and
 * [HighCompressionHashTable]), so given the same input and table history they produce Lucene's exact
 * bytes; any well-formed stream decodes either way.
 */
public object LZ4 {
    /** Shortest match the format can encode. */
    public const val MIN_MATCH: Int = 4

    /** Largest distance a match may reach back. */
    public const val MAX_DISTANCE: Int = 1 shl 16

    private const val LAST_LITERALS = 5
    private const val MEMORY_USAGE = 14
    private const val HASH_LOG_HC = 15
    private const val HASH_TABLE_SIZE_HC = 1 shl HASH_LOG_HC

    /**
     * Decompresses exactly [decompressedLength] bytes from [input] into [dest] starting at [destOffset],
     * and returns the offset just past the last byte written.
     *
     * Bytes already in [dest] before [destOffset] act as a preset dictionary: matches may reach back into
     * them, as Lucene's stored fields rely on.
     *
     * @throws CorruptIndexException if a match points before the start of [dest] or past the requested
     * length.
     */
    public fun decompress(input: DataInput, decompressedLength: Int, dest: ByteArray, destOffset: Int): Int {
        var dOff = destOffset
        val destEnd = destOffset + decompressedLength
        do {
            val token = input.readByte().toInt() and 0xFF
            var literalLength = token ushr 4
            if (literalLength != 0) {
                if (literalLength == 0x0F) literalLength += readExtraLength(input)
                if (dOff + literalLength > destEnd) throw CorruptIndexException("LZ4 literals overrun the output")
                input.readBytes(dest, dOff, literalLength)
                dOff += literalLength
            }
            if (dOff >= destEnd) break

            val distance = (input.readByte().toInt() and 0xFF) or ((input.readByte().toInt() and 0xFF) shl 8)
            var matchLength = token and 0x0F
            if (matchLength == 0x0F) matchLength += readExtraLength(input)
            matchLength += MIN_MATCH
            val matchStart = dOff - distance
            if (distance == 0 || matchStart < 0 || dOff + matchLength > destEnd) {
                throw CorruptIndexException("Invalid LZ4 match: distance=$distance length=$matchLength at $dOff")
            }
            if (distance >= matchLength) {
                dest.copyInto(dest, dOff, matchStart, matchStart + matchLength)
            } else {
                // Overlapping copy: each byte may depend on one written earlier in this same match.
                for (i in 0 until matchLength) dest[dOff + i] = dest[matchStart + i]
            }
            dOff += matchLength
        } while (dOff < destEnd)
        return dOff
    }

    /**
     * Compresses `src[offset until offset + length]` to [out] with a fresh fast hash table.
     *
     * The [dictionaryLength] bytes just before [offset] form a preset dictionary that matches may reach
     * back into but that is not itself written, matching Lucene's `compressWithDictionary`.
     *
     * @throws IllegalArgumentException if the ranges fall outside [src].
     */
    public fun compress(src: ByteArray, offset: Int, length: Int, out: DataOutput, dictionaryLength: Int = 0) {
        require(offset >= 0 && length >= 0 && offset + length <= src.size) { "Invalid range" }
        require(dictionaryLength in 0..offset) { "Invalid dictionary length" }
        compressWithDictionary(src, offset - dictionaryLength, dictionaryLength, length, out, FastCompressionHashTable())
    }

    /**
     * Compresses `bytes[dictOff + dictLen until dictOff + dictLen + len]`, using the [dictLen] bytes
     * before it as a preset dictionary, exactly as Lucene's `LZ4.compressWithDictionary` does with the
     * same kind of [table]. Reusing one table across calls reproduces Lucene's output byte for byte,
     * because Lucene reuses its tables too.
     */
    public fun compressWithDictionary(bytes: ByteArray, dictOff: Int, dictLen: Int, len: Int, out: DataOutput, table: HashTable) {
        require(dictLen <= MAX_DISTANCE) { "dictLen must not be greater than 64kB, but got $dictLen" }
        require(dictOff >= 0 && dictOff + dictLen + len <= bytes.size) { "Invalid range" }
        val end = dictOff + dictLen + len
        var off = dictOff + dictLen
        var anchor = off
        if (len > LAST_LITERALS + MIN_MATCH) {
            val limit = end - LAST_LITERALS
            val matchLimit = limit - MIN_MATCH
            table.reset(bytes, dictOff, dictLen + len)
            table.initDictionary(dictLen)
            main@ while (off <= limit) {
                var ref: Int
                while (true) {
                    if (off >= matchLimit) break@main
                    ref = table.get(off)
                    if (ref != -1) break
                    ++off
                }
                var matchLen = MIN_MATCH + commonBytes(bytes, ref + MIN_MATCH, off + MIN_MATCH, limit)
                val min = maxOf(off - MAX_DISTANCE + 1, dictOff)
                var r = table.previous(ref)
                while (r >= min) {
                    val rMatchLen = MIN_MATCH + commonBytes(bytes, r + MIN_MATCH, off + MIN_MATCH, limit)
                    if (rMatchLen > matchLen) {
                        ref = r
                        matchLen = rMatchLen
                    }
                    r = table.previous(r)
                }
                writeSequence(out, bytes, anchor, off - anchor, off - ref, matchLen)
                off += matchLen
                anchor = off
            }
        }
        writeLastLiterals(out, bytes, anchor, end - anchor)
    }

    /** Match finder state, reusable across compress calls like Lucene's `LZ4.HashTable`. */
    public sealed class HashTable {
        internal abstract fun reset(bytes: ByteArray, off: Int, len: Int)
        internal abstract fun initDictionary(dictLen: Int)
        internal abstract fun get(off: Int): Int
        internal abstract fun previous(off: Int): Int
    }

    /** Lucene's `FastCompressionHashTable`: one candidate per hash, for speed. */
    public class FastCompressionHashTable : HashTable() {
        private var bytes = ByteArray(0)
        private var base = 0
        private var hashLog = 0
        private var table16: ShortArray? = null
        private var table32: IntArray? = null

        override fun reset(bytes: ByteArray, off: Int, len: Int) {
            this.bytes = bytes
            base = off
            val bitsPerOffset = if (len - LAST_LITERALS < 1 shl 16) 16 else 32
            val bitsPerOffsetLog = 32 - (bitsPerOffset - 1).countLeadingZeroBits()
            hashLog = MEMORY_USAGE + 3 - bitsPerOffsetLog
            val size = 1 shl hashLog
            val currentSize = table16?.size ?: table32?.size ?: 0
            val currentBits = if (table32 != null) 32 else if (table16 != null) 16 else 0
            if (currentSize < size || currentBits < bitsPerOffset) {
                if (bitsPerOffset > 16) {
                    table32 = IntArray(size)
                    table16 = null
                } else {
                    table16 = ShortArray(size)
                    table32 = null
                }
            }
        }

        override fun initDictionary(dictLen: Int) {
            for (i in 0 until dictLen) set(hash(readIntLe(bytes, base + i), hashLog), i)
        }

        override fun get(off: Int): Int {
            val v = readIntLe(bytes, off)
            val h = hash(v, hashLog)
            val ref = base + getAndSet(h, off - base)
            return if (ref < off && off - ref < MAX_DISTANCE && readIntLe(bytes, ref) == v) ref else -1
        }

        override fun previous(off: Int): Int = -1

        private fun set(index: Int, value: Int) {
            val t16 = table16
            if (t16 != null) t16[index] = value.toShort() else table32!![index] = value
        }

        private fun getAndSet(index: Int, value: Int): Int {
            val t16 = table16
            return if (t16 != null) {
                val prev = t16[index].toInt() and 0xFFFF
                t16[index] = value.toShort()
                prev
            } else {
                val t32 = table32!!
                val prev = t32[index]
                t32[index] = value
                prev
            }
        }
    }

    /** Lucene's `HighCompressionHashTable`: hash chains searched up to 256 deep for the longest match. */
    public class HighCompressionHashTable : HashTable() {
        private val hashTable = IntArray(HASH_TABLE_SIZE_HC) { -1 }
        private val chainTable = ShortArray(MAX_DISTANCE) { 0xFFFF.toShort() }
        private var bytes = ByteArray(0)
        private var base = 0
        private var next = 0
        private var end = 0
        private var attempts = 0

        override fun reset(bytes: ByteArray, off: Int, len: Int) {
            if (end - base < chainTable.size) {
                val startOffset = base and MASK
                val endOffset = if (end == 0) 0 else ((end - 1) and MASK) + 1
                if (startOffset < endOffset) {
                    chainTable.fill(0xFFFF.toShort(), startOffset, endOffset)
                } else {
                    chainTable.fill(0xFFFF.toShort(), 0, endOffset)
                    chainTable.fill(0xFFFF.toShort(), startOffset, chainTable.size)
                }
            } else {
                hashTable.fill(-1)
                chainTable.fill(0xFFFF.toShort())
            }
            this.bytes = bytes
            base = off
            next = off
            end = off + len
        }

        override fun initDictionary(dictLen: Int) {
            for (i in 0 until dictLen) addHash(base + i)
            next += dictLen
        }

        override fun get(off: Int): Int {
            while (next < off) addHash(next++)
            val v = readIntLe(bytes, off)
            val h = hash(v, HASH_LOG_HC)
            attempts = 0
            var ref = hashTable[h]
            if (ref >= off) return -1
            val min = maxOf(base, off - MAX_DISTANCE + 1)
            while (ref >= min && attempts < MAX_ATTEMPTS) {
                if (readIntLe(bytes, ref) == v) return ref
                ref -= chainTable[ref and MASK].toInt() and 0xFFFF
                attempts++
            }
            return -1
        }

        private fun addHash(off: Int) {
            val v = readIntLe(bytes, off)
            val h = hash(v, HASH_LOG_HC)
            var delta = off - hashTable[h]
            if (delta <= 0 || delta >= MAX_DISTANCE) delta = MAX_DISTANCE - 1
            chainTable[off and MASK] = delta.toShort()
            hashTable[h] = off
        }

        override fun previous(off: Int): Int {
            val v = readIntLe(bytes, off)
            var ref = off - (chainTable[off and MASK].toInt() and 0xFFFF)
            while (ref >= base && attempts < MAX_ATTEMPTS) {
                if (readIntLe(bytes, ref) == v) return ref
                ref -= chainTable[ref and MASK].toInt() and 0xFFFF
                attempts++
            }
            return -1
        }

        private companion object {
            const val MAX_ATTEMPTS = 256
            const val MASK = MAX_DISTANCE - 1
        }
    }

    private fun commonBytes(b: ByteArray, o1: Int, o2: Int, limit: Int): Int {
        var n = 0
        while (o1 + n < limit && o2 + n < limit && b[o1 + n] == b[o2 + n]) n++
        return n
    }

    private fun writeSequence(out: DataOutput, src: ByteArray, literalStart: Int, literalLength: Int, distance: Int, matchLength: Int) {
        val matchCode = matchLength - MIN_MATCH
        val token = (minOf(literalLength, 0x0F) shl 4) or minOf(matchCode, 0x0F)
        out.writeByte(token.toByte())
        if (literalLength >= 0x0F) writeExtraLength(out, literalLength - 0x0F)
        out.writeBytes(src, literalStart, literalLength)
        out.writeByte(distance.toByte())
        out.writeByte((distance ushr 8).toByte())
        if (matchCode >= 0x0F) writeExtraLength(out, matchCode - 0x0F)
    }

    private fun writeLastLiterals(out: DataOutput, src: ByteArray, literalStart: Int, literalLength: Int) {
        val token = minOf(literalLength, 0x0F) shl 4
        out.writeByte(token.toByte())
        if (literalLength >= 0x0F) writeExtraLength(out, literalLength - 0x0F)
        out.writeBytes(src, literalStart, literalLength)
    }

    private fun writeExtraLength(out: DataOutput, value: Int) {
        var remaining = value
        while (remaining >= 0xFF) {
            out.writeByte(0xFF.toByte())
            remaining -= 0xFF
        }
        out.writeByte(remaining.toByte())
    }

    private fun readExtraLength(input: DataInput): Int {
        var total = 0
        while (true) {
            val b = input.readByte().toInt() and 0xFF
            total += b
            if (b != 0xFF) return total
        }
    }

    private fun readIntLe(src: ByteArray, i: Int): Int =
        (src[i].toInt() and 0xFF) or
            ((src[i + 1].toInt() and 0xFF) shl 8) or
            ((src[i + 2].toInt() and 0xFF) shl 16) or
            ((src[i + 3].toInt() and 0xFF) shl 24)

    private fun hash(i: Int, hashBits: Int): Int = (i * -1640531535) ushr (32 - hashBits)
}
