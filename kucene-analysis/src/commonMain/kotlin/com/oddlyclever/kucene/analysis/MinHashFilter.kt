package com.oddlyclever.kucene.analysis

import com.oddlyclever.kucene.Token

/**
 * Generates locality-sensitive min-hash signature tokens over an incoming token stream (typically
 * produced by a [ShingleFilter]), matching Apache Lucene's `MinHashFilter`.
 *
 * Each token's term is UTF-16LE encoded and hashed with 128-bit MurmurHash3 (`MurmurHash3_x64_128`),
 * then combined with [hashCount] cached integer hashes and bucketed into [bucketCount] buckets,
 * retaining up to [hashSetSize] smallest unsigned 128-bit hashes per bucket. Each emitted hash is
 * formatted as an 8-UTF-16-char token at position `0` with offsets `[0, lastEndOffset]`.
 *
 * @property hashCount number of independent hash functions (default `1`).
 * @property bucketCount number of hash buckets per hash function (default `512`).
 * @property hashSetSize number of minimum hashes retained per bucket (default `1`).
 * @property withRotation whether empty buckets copy the nearest clockwise non-empty bucket hash
 *   when [hashSetSize] is `1` (default `true`).
 * @throws IllegalArgumentException if [hashCount], [bucketCount], or [hashSetSize] is <= `0`.
 */
public class MinHashFilter(
    public val hashCount: Int = DEFAULT_HASH_COUNT,
    public val bucketCount: Int = DEFAULT_BUCKET_COUNT,
    public val hashSetSize: Int = DEFAULT_HASH_SET_SIZE,
    public val withRotation: Boolean = true,
) : TokenFilter {
    init {
        require(hashCount > 0) { "hashCount must be greater than zero" }
        require(bucketCount > 0) { "bucketCount must be greater than zero" }
        require(hashSetSize > 0) { "hashSetSize must be greater than zero" }
    }

    private val bucketSize: Long = run {
        val base = (1L shl 32) / bucketCount
        if ((1L shl 32) % bucketCount != 0L) base + 1L else base
    }

    private data class LongPair(
        val val1: Long,
        val val2: Long,
    ) : Comparable<LongPair> {
        override fun compareTo(other: LongPair): Int {
            val c2 = val2.toULong().compareTo(other.val2.toULong())
            if (c2 != 0) return c2
            return val1.toULong().compareTo(other.val1.toULong())
        }
    }

    private class FixedSizeSortedSet(private val capacity: Int) {
        private val items = ArrayList<LongPair>(minOf(capacity, 16))

        val isEmpty: Boolean get() = items.isEmpty()
        fun first(): LongPair = items[0]
        fun elements(): List<LongPair> = items

        fun add(item: LongPair): Boolean {
            if (items.size >= capacity && item >= items.last()) {
                return false
            }
            var lo = 0
            var hi = items.size - 1
            while (lo <= hi) {
                val mid = (lo + hi) ushr 1
                val cmp = items[mid].compareTo(item)
                when {
                    cmp == 0 -> return false
                    cmp < 0 -> lo = mid + 1
                    else -> hi = mid - 1
                }
            }
            if (items.size >= capacity) {
                items.removeAt(items.lastIndex)
            }
            items.add(lo, item)
            return true
        }
    }

    override fun filter(tokens: List<Token>): List<Token> {
        if (tokens.isEmpty()) return emptyList()

        val sets = Array(hashCount) { Array(bucketCount) { FixedSizeSortedSet(hashSetSize) } }
        var endOffset = 0

        for (token in tokens) {
            val bytes = encodeUtf16Le(token.term)
            val hash = murmurhash3X64128(bytes, 0, bytes.size, 0)
            for (i in 0 until hashCount) {
                val rehashed = combineOrdered(hash, getIntHash(i))
                val bucket = ((rehashed.val2 ushr 32) / bucketSize).toInt()
                sets[i][bucket].add(rehashed)
            }
            endOffset = token.endOffset
        }

        if (withRotation && hashSetSize == 1) {
            for (h in 0 until hashCount) {
                val row = sets[h]
                for (b in 0 until bucketCount) {
                    if (row[b].isEmpty) {
                        for (offset in 1 until bucketCount) {
                            val src = row[(b + offset) % bucketCount]
                            if (!src.isEmpty) {
                                row[b].add(src.first())
                                break
                            }
                        }
                    }
                }
            }
        }

        val out = ArrayList<Token>()
        val sb = StringBuilder(8)
        for (h in 0 until hashCount) {
            val row = sets[h]
            for (b in 0 until bucketCount) {
                for (hash in row[b].elements()) {
                    sb.setLength(0)
                    if (hashCount > 1) {
                        sb.append(int0(h))
                        sb.append(int1(h))
                    }
                    val high = hash.val2
                    sb.append(long0(high))
                    sb.append(long1(high))
                    sb.append(long2(high))
                    sb.append(long3(high))
                    val low = hash.val1
                    sb.append(long0(low))
                    sb.append(long1(low))
                    if (hashCount == 1) {
                        sb.append(long2(low))
                        sb.append(long3(low))
                    }
                    out.add(
                        Token(
                            term = sb.toString(),
                            position = 0,
                            startOffset = 0,
                            endOffset = endOffset,
                            positionLength = 1,
                        ),
                    )
                }
            }
        }
        return out
    }

    private companion object {
        const val HASH_CACHE_SIZE = 512

        const val C1: Long = -8663945395140668459L // 0x87c37b91114253d5u
        const val C2: Long = 0x4cf5ad432745937fL
        const val FMIX_C1: Long = -49064778989728563L // 0xff51afd7ed558ccdu
        const val FMIX_C2: Long = -4265267296055464877L // 0xc4ceb9fe1a85ec53u

        val cachedIntHashes: Array<LongPair> = Array(HASH_CACHE_SIZE) { i ->
            murmurhash3X64128(bigEndianIntBytes(i), 0, 4, 0)
        }

        fun getIntHash(i: Int): LongPair =
            if (i < HASH_CACHE_SIZE) {
                cachedIntHashes[i]
            } else {
                murmurhash3X64128(bigEndianIntBytes(i), 0, 4, 0)
            }

        fun bigEndianIntBytes(v: Int): ByteArray = byteArrayOf(
            (v ushr 24).toByte(),
            (v ushr 16).toByte(),
            (v ushr 8).toByte(),
            v.toByte(),
        )

        fun encodeUtf16Le(s: String): ByteArray {
            val out = ByteArray(s.length * 2)
            for (i in s.indices) {
                val code = s[i].code
                out[i * 2] = (code and 0xFF).toByte()
                out[i * 2 + 1] = ((code ushr 8) and 0xFF).toByte()
            }
            return out
        }

        fun combineOrdered(first: LongPair, second: LongPair): LongPair =
            LongPair(
                val1 = first.val1 * 37L + second.val1,
                val2 = first.val2 * 37L + second.val2,
            )

        fun long0(x: Long): Char = Char(((x ushr 48) and 0xFFFFL).toInt())
        fun long1(x: Long): Char = Char(((x ushr 32) and 0xFFFFL).toInt())
        fun long2(x: Long): Char = Char(((x ushr 16) and 0xFFFFL).toInt())
        fun long3(x: Long): Char = Char((x and 0xFFFFL).toInt())
        fun int0(x: Int): Char = Char((x ushr 16) and 0xFFFF)
        fun int1(x: Int): Char = Char(x and 0xFFFF)

        fun getLongLittleEndian(buf: ByteArray, offset: Int): Long =
            (buf[offset + 7].toLong() shl 56) or
                ((buf[offset + 6].toLong() and 0xffL) shl 48) or
                ((buf[offset + 5].toLong() and 0xffL) shl 40) or
                ((buf[offset + 4].toLong() and 0xffL) shl 32) or
                ((buf[offset + 3].toLong() and 0xffL) shl 24) or
                ((buf[offset + 2].toLong() and 0xffL) shl 16) or
                ((buf[offset + 1].toLong() and 0xffL) shl 8) or
                (buf[offset].toLong() and 0xffL)

        fun fmix64(v: Long): Long {
            var k = v
            k = k xor (k ushr 33)
            k *= FMIX_C1
            k = k xor (k ushr 33)
            k *= FMIX_C2
            k = k xor (k ushr 33)
            return k
        }

        fun murmurhash3X64128(key: ByteArray, offset: Int, len: Int, seed: Int): LongPair {
            var h1 = seed.toLong() and 0x00000000FFFFFFFFL
            var h2 = seed.toLong() and 0x00000000FFFFFFFFL

            val roundedEnd = offset + (len and 0x7FFFFFF0)
            var i = offset
            while (i < roundedEnd) {
                var k1 = getLongLittleEndian(key, i)
                var k2 = getLongLittleEndian(key, i + 8)
                k1 *= C1
                k1 = k1.rotateLeft(31)
                k1 *= C2
                h1 = h1 xor k1
                h1 = h1.rotateLeft(27)
                h1 += h2
                h1 = h1 * 5L + 0x52dce729L
                k2 *= C2
                k2 = k2.rotateLeft(33)
                k2 *= C1
                h2 = h2 xor k2
                h2 = h2.rotateLeft(31)
                h2 += h1
                h2 = h2 * 5L + 0x38495ab5L
                i += 16
            }

            val tail = len and 15
            var k1 = 0L
            var k2 = 0L
            if (tail > 8) {
                if (tail >= 15) k2 = (key[roundedEnd + 14].toLong() and 0xffL) shl 48
                if (tail >= 14) k2 = k2 or ((key[roundedEnd + 13].toLong() and 0xffL) shl 40)
                if (tail >= 13) k2 = k2 or ((key[roundedEnd + 12].toLong() and 0xffL) shl 32)
                if (tail >= 12) k2 = k2 or ((key[roundedEnd + 11].toLong() and 0xffL) shl 24)
                if (tail >= 11) k2 = k2 or ((key[roundedEnd + 10].toLong() and 0xffL) shl 16)
                if (tail >= 10) k2 = k2 or ((key[roundedEnd + 9].toLong() and 0xffL) shl 8)
                k2 = k2 or (key[roundedEnd + 8].toLong() and 0xffL)
                k2 *= C2
                k2 = k2.rotateLeft(33)
                k2 *= C1
                h2 = h2 xor k2
            }
            if (tail > 0) {
                if (tail >= 8) k1 = key[roundedEnd + 7].toLong() shl 56
                if (tail >= 7) k1 = k1 or ((key[roundedEnd + 6].toLong() and 0xffL) shl 48)
                if (tail >= 6) k1 = k1 or ((key[roundedEnd + 5].toLong() and 0xffL) shl 40)
                if (tail >= 5) k1 = k1 or ((key[roundedEnd + 4].toLong() and 0xffL) shl 32)
                if (tail >= 4) k1 = k1 or ((key[roundedEnd + 3].toLong() and 0xffL) shl 24)
                if (tail >= 3) k1 = k1 or ((key[roundedEnd + 2].toLong() and 0xffL) shl 16)
                if (tail >= 2) k1 = k1 or ((key[roundedEnd + 1].toLong() and 0xffL) shl 8)
                k1 = k1 or (key[roundedEnd].toLong() and 0xffL)
                k1 *= C1
                k1 = k1.rotateLeft(31)
                k1 *= C2
                h1 = h1 xor k1
            }

            h1 = h1 xor len.toLong()
            h2 = h2 xor len.toLong()

            h1 += h2
            h2 += h1

            h1 = fmix64(h1)
            h2 = fmix64(h2)

            h1 += h2
            h2 += h1

            return LongPair(h1, h2)
        }

        /** Default number of hash functions (`1`). */
        public const val DEFAULT_HASH_COUNT: Int = 1

        /** Default number of buckets per hash function (`512`). */
        public const val DEFAULT_BUCKET_COUNT: Int = 512

        /** Default number of hashes retained per bucket (`1`). */
        public const val DEFAULT_HASH_SET_SIZE: Int = 1
    }
}
