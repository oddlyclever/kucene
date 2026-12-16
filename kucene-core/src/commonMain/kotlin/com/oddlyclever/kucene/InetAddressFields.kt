package com.oddlyclever.kucene

/**
 * Helpers for indexing and querying 128-bit IPv4 and IPv6 network addresses, matching Apache
 * Lucene's `org.apache.lucene.document.InetAddressPoint`.
 *
 * IPv4 addresses are normalized to RFC 4291 IPv4-mapped IPv6 addresses (`::ffff:a.b.c.d`) so one
 * field uniformly indexes both IPv4 and IPv6 in big-endian unsigned byte order. Because Kucene
 * exposes pure KMP factory objects returning immutable [PackedPointField]s, JVM `java.net.InetAddress`
 * and in-place mutators (`setBytesValue`, `setInetAddressValue`, `setRangeValues`) are omitted.
 */
public object InetAddressPoint {
    /** Number of bytes per encoded address dimension (`16` bytes / 128 bits). */
    public const val BYTES: Int = 16

    private val IPV4_PREFIX: ByteArray = byteArrayOf(0, 0, 0, 0, 0, 0, 0, 0, 0, 0, -1, -1)

    /** Minimum representable 128-bit address (`0:0:0:0:0:0:0:0`). */
    public val MIN_VALUE: ByteArray get() = ByteArray(BYTES)

    /** Maximum representable 128-bit address (`ffff:ffff:ffff:ffff:ffff:ffff:ffff:ffff`). */
    public val MAX_VALUE: ByteArray get() = ByteArray(BYTES) { 0xff.toByte() }

    private fun parseIpv4Quad(s: String): ByteArray? {
        val parts = s.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for (i in 0 until 4) {
            val seg = parts[i]
            if (seg.isEmpty() || seg.length > 3 || seg.any { it !in '0'..'9' }) return null
            val v = seg.toIntOrNull() ?: return null
            if (v !in 0..255) return null
            out[i] = v.toByte()
        }
        return out
    }

    private fun parseHexGroup(group: String): Int? {
        if (group.isEmpty() || group.length > 4) return null
        var v = 0
        for (ch in group) {
            val d = when (ch) {
                in '0'..'9' -> ch - '0'
                in 'a'..'f' -> ch - 'a' + 10
                in 'A'..'F' -> ch - 'A' + 10
                else -> return null
            }
            v = (v shl 4) or d
        }
        return v
    }

    /**
     * Parses an IPv4 dotted-quad (`192.0.2.1`) or IPv6 literal (`2001:db8::1`, `[::1]`, or
     * IPv4-mapped `::ffff:192.0.2.1`) into raw address bytes (`4` bytes for IPv4 or IPv4-mapped,
     * `16` bytes for IPv6, matching `java.net.InetAddress`).
     */
    public fun parse(address: String): ByteArray {
        val rawStr = address.trim().let {
            if (it.startsWith('[') && it.endsWith(']') && it.length >= 2) it.substring(1, it.length - 1) else it
        }
        require(rawStr.isNotEmpty()) { "Invalid IP address: '$address'" }

        if (':' !in rawStr) {
            return parseIpv4Quad(rawStr) ?: throw IllegalArgumentException("Invalid IPv4 address: '$address'")
        }

        val doubleColon = rawStr.indexOf("::")
        if (doubleColon != -1 && rawStr.indexOf("::", doubleColon + 2) != -1) {
            throw IllegalArgumentException("Invalid IPv6 address (multiple ::): '$address'")
        }

        val groups = ArrayList<Int>(8)
        if (doubleColon == -1) {
            val parts = rawStr.split(':')
            var targetCount = 8
            val hasEmbeddedV4 = parts.last().contains('.')
            if (hasEmbeddedV4) targetCount = 7
            if (parts.size != targetCount) {
                throw IllegalArgumentException("Invalid IPv6 address: '$address'")
            }
            for (i in 0 until parts.size - if (hasEmbeddedV4) 1 else 0) {
                groups += parseHexGroup(parts[i]) ?: throw IllegalArgumentException("Invalid IPv6 group '${parts[i]}'")
            }
            if (hasEmbeddedV4) {
                val v4 = parseIpv4Quad(parts.last()) ?: throw IllegalArgumentException("Invalid embedded IPv4 '${parts.last()}'")
                groups += ((v4[0].toInt() and 0xff) shl 8) or (v4[1].toInt() and 0xff)
                groups += ((v4[2].toInt() and 0xff) shl 8) or (v4[3].toInt() and 0xff)
            }
        } else {
            val leftStr = rawStr.substring(0, doubleColon)
            val rightStr = rawStr.substring(doubleColon + 2)
            val leftParts = if (leftStr.isEmpty()) emptyList() else leftStr.split(':')
            val rightParts = if (rightStr.isEmpty()) emptyList() else rightStr.split(':')
            val leftGroups = leftParts.map {
                parseHexGroup(it) ?: throw IllegalArgumentException("Invalid IPv6 group '$it'")
            }
            val rightGroups = ArrayList<Int>()
            val hasEmbeddedV4 = rightParts.isNotEmpty() && rightParts.last().contains('.')
            for (i in 0 until rightParts.size - if (hasEmbeddedV4) 1 else 0) {
                rightGroups += parseHexGroup(rightParts[i]) ?: throw IllegalArgumentException("Invalid IPv6 group '${rightParts[i]}'")
            }
            if (hasEmbeddedV4) {
                val v4 = parseIpv4Quad(rightParts.last()) ?: throw IllegalArgumentException("Invalid embedded IPv4 '${rightParts.last()}'")
                rightGroups += ((v4[0].toInt() and 0xff) shl 8) or (v4[1].toInt() and 0xff)
                rightGroups += ((v4[2].toInt() and 0xff) shl 8) or (v4[3].toInt() and 0xff)
            }
            val zeros = 8 - (leftGroups.size + rightGroups.size)
            require(zeros >= 1) { "Invalid IPv6 address (too many groups): '$address'" }
            groups.addAll(leftGroups)
            repeat(zeros) { groups.add(0) }
            groups.addAll(rightGroups)
        }

        require(groups.size == 8) { "Invalid IPv6 address: '$address'" }
        val out = ByteArray(BYTES)
        for (i in 0 until 8) {
            out[2 * i] = (groups[i] ushr 8).toByte()
            out[2 * i + 1] = groups[i].toByte()
        }
        return if (isIpv4Mapped(out)) out.copyOfRange(12, 16) else out
    }

    private fun isIpv4Mapped(bytes: ByteArray): Boolean =
        bytes.size == BYTES && IPV4_PREFIX.indices.all { bytes[it] == IPV4_PREFIX[it] }

    /** Encodes a parsed IPv4 (`4`-byte) or IPv6 (`16`-byte) address into `16` bytes. */
    public fun encode(rawBytes: ByteArray): ByteArray = when (rawBytes.size) {
        4 -> ByteArray(BYTES).also { mapped ->
            IPV4_PREFIX.copyInto(mapped, 0)
            rawBytes.copyInto(mapped, IPV4_PREFIX.size)
        }
        BYTES -> rawBytes.copyOf()
        else -> throw IllegalArgumentException("Only 4-byte IPv4 and 16-byte IPv6 addresses are supported, got ${rawBytes.size}")
    }

    /** Encodes an IPv4 or IPv6 address string into Lucene's 16-byte binary form. */
    public fun encode(address: String): ByteArray = encode(parse(address))

    /** Decodes a 16-byte encoded address back to its canonical IPv4 or IPv6 string form. */
    public fun decode(encoded: ByteArray): String {
        require(encoded.size == BYTES) { "encoded bytes must be length $BYTES, got ${encoded.size}" }
        if (isIpv4Mapped(encoded)) {
            return (12 until 16).joinToString(".") { (encoded[it].toInt() and 0xff).toString() }
        }
        return (0 until 8).joinToString(":") { i ->
            val group = ((encoded[2 * i].toInt() and 0xff) shl 8) or (encoded[2 * i + 1].toInt() and 0xff)
            group.toString(16)
        }
    }

    /**
     * Returns the 16-byte address comparing immediately greater than [rawOrEncoded], throwing
     * [ArithmeticException] if [rawOrEncoded] is [MAX_VALUE].
     */
    public fun nextUp(rawOrEncoded: ByteArray): ByteArray {
        val out = encode(rawOrEncoded)
        if (out.all { it == 0xff.toByte() }) {
            throw ArithmeticException("Overflow: there is no greater InetAddress than ${decode(out)}")
        }
        for (i in BYTES - 1 downTo 0) {
            val inc = (out[i].toInt() and 0xff) + 1
            out[i] = inc.toByte()
            if ((inc and 0x100) == 0) break
        }
        return out
    }

    /** Returns the canonical string of the address immediately greater than [address]. */
    public fun nextUp(address: String): String = decode(nextUp(parse(address)))

    /**
     * Returns the 16-byte address comparing immediately less than [rawOrEncoded], throwing
     * [ArithmeticException] if [rawOrEncoded] is [MIN_VALUE].
     */
    public fun nextDown(rawOrEncoded: ByteArray): ByteArray {
        val out = encode(rawOrEncoded)
        if (out.all { it == 0.toByte() }) {
            throw ArithmeticException("Underflow: there is no smaller InetAddress than ${decode(out)}")
        }
        for (i in BYTES - 1 downTo 0) {
            val cur = out[i].toInt() and 0xff
            if (cur > 0) {
                out[i] = (cur - 1).toByte()
                break
            } else {
                out[i] = 0xff.toByte()
            }
        }
        return out
    }

    /** Returns the canonical string of the address immediately smaller than [address]. */
    public fun nextDown(address: String): String = decode(nextDown(parse(address)))

    /** Creates an indexable [PackedPointField] for [address] in [name]. */
    public fun field(name: String, address: String): PackedPointField =
        PackedPointField(name, encode(address), BYTES)

    /** Creates an indexable [PackedPointField] for [rawBytes] in [name]. */
    public fun field(name: String, rawBytes: ByteArray): PackedPointField =
        PackedPointField(name, encode(rawBytes), BYTES)

    /** Matches documents holding exact network address [address] in [field]. */
    public fun newExactQuery(field: String, address: String): Query = newExactQuery(field, parse(address))

    /** Matches documents holding exact network address [rawBytes] in [field]. */
    public fun newExactQuery(field: String, rawBytes: ByteArray): Query = newRangeQuery(field, rawBytes, rawBytes)

    /** Matches documents whose address in [field] lies in `[lower, upper]` inclusive. */
    public fun newRangeQuery(field: String, lower: String, upper: String): Query =
        newRangeQuery(field, parse(lower), parse(upper))

    /** Matches documents whose address in [field] lies in `[lower, upper]` inclusive. */
    public fun newRangeQuery(field: String, lower: ByteArray, upper: ByteArray): Query {
        val lo = encode(lower)
        val hi = encode(upper)
        val desc = "InetAddressRange(${decode(lo)}..${decode(hi)})"
        return PointPredicateQuery(field, desc) { packed ->
            packed.size == BYTES && compareUnsigned(packed, lo) >= 0 && compareUnsigned(packed, hi) <= 0
        }
    }

    /** Matches documents whose address in [field] falls within CIDR network `address/prefixLength`. */
    public fun newPrefixQuery(field: String, address: String, prefixLength: Int): Query =
        newPrefixQuery(field, parse(address), prefixLength)

    /** Matches documents whose address in [field] falls within CIDR network `rawBytes/prefixLength`. */
    public fun newPrefixQuery(field: String, rawBytes: ByteArray, prefixLength: Int): Query {
        require(rawBytes.size == 4 || rawBytes.size == BYTES) {
            "Only 4-byte IPv4 and 16-byte IPv6 addresses are supported, got ${rawBytes.size}"
        }
        require(prefixLength in 0..(8 * rawBytes.size)) {
            "illegal prefixLength '$prefixLength'. Must be 0-32 for IPv4 ranges, 0-128 for IPv6 ranges"
        }
        val lower = rawBytes.copyOf()
        val upper = rawBytes.copyOf()
        for (i in prefixLength until 8 * lower.size) {
            val m = 1 shl (7 - (i and 7))
            lower[i shr 3] = (lower[i shr 3].toInt() and m.inv()).toByte()
            upper[i shr 3] = (upper[i shr 3].toInt() or m).toByte()
        }
        return newRangeQuery(field, lower, upper)
    }

    /** Matches documents with an address in [field] equal to any of [addresses]. */
    public fun newSetQuery(field: String, vararg addresses: String): PointInSetQuery =
        PointInSetQuery(field, addresses.map { encode(it) }, BYTES)

    /** Matches documents with an address in [field] equal to any of [addresses]. */
    public fun newSetQuery(field: String, addresses: Collection<String>): PointInSetQuery =
        PointInSetQuery(field, addresses.map { encode(it) }, BYTES)

    internal fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until BYTES) {
            val ai = a[i].toInt() and 0xff
            val bi = b[i].toInt() and 0xff
            if (ai != bi) return ai - bi
        }
        return 0
    }
}

/**
 * Helpers for indexing and querying 1D IPv4/IPv6 address ranges, matching Apache Lucene's
 * `org.apache.lucene.document.InetAddressRange`.
 */
public object InetAddressRange {
    /** Number of bytes per range bound (`16`, matching [InetAddressPoint.BYTES]). */
    public const val BYTES: Int = InetAddressPoint.BYTES

    /** Encodes a `[min, max]` address range into `32` bytes (`min` followed by `max`). */
    public fun encode(min: String, max: String): ByteArray =
        encode(InetAddressPoint.parse(min), InetAddressPoint.parse(max))

    /** Encodes a `[min, max]` address range into `32` bytes (`min` followed by `max`). */
    public fun encode(min: ByteArray, max: ByteArray): ByteArray {
        val minEnc = InetAddressPoint.encode(min)
        val maxEnc = InetAddressPoint.encode(max)
        require(InetAddressPoint.compareUnsigned(minEnc, maxEnc) <= 0) {
            "min value cannot be greater than max value for InetAddressRange field"
        }
        return ByteArray(BYTES * 2).also { out ->
            minEnc.copyInto(out, 0)
            maxEnc.copyInto(out, BYTES)
        }
    }

    /** Creates an indexable [PackedPointField] representing an IP address range in [name]. */
    public fun field(name: String, min: String, max: String): PackedPointField =
        PackedPointField(name, encode(min, max), BYTES)

    /** Creates an indexable [PackedPointField] representing an IP address range in [name]. */
    public fun field(name: String, min: ByteArray, max: ByteArray): PackedPointField =
        PackedPointField(name, encode(min, max), BYTES)

    /** Matches indexed IP ranges intersecting `[min, max]`. */
    public fun newIntersectsQuery(field: String, min: String, max: String): RangeFieldQuery =
        RangeFieldQuery(field, encode(min, max), BYTES, RangeRelation.Intersects)

    /** Matches indexed IP ranges intersecting `[min, max]`. */
    public fun newIntersectsQuery(field: String, min: ByteArray, max: ByteArray): RangeFieldQuery =
        RangeFieldQuery(field, encode(min, max), BYTES, RangeRelation.Intersects)

    /** Matches indexed IP ranges completely within `[min, max]`. */
    public fun newWithinQuery(field: String, min: String, max: String): RangeFieldQuery =
        RangeFieldQuery(field, encode(min, max), BYTES, RangeRelation.Within)

    /** Matches indexed IP ranges completely within `[min, max]`. */
    public fun newWithinQuery(field: String, min: ByteArray, max: ByteArray): RangeFieldQuery =
        RangeFieldQuery(field, encode(min, max), BYTES, RangeRelation.Within)

    /** Matches indexed IP ranges completely containing `[min, max]`. */
    public fun newContainsQuery(field: String, min: String, max: String): RangeFieldQuery =
        RangeFieldQuery(field, encode(min, max), BYTES, RangeRelation.Contains)

    /** Matches indexed IP ranges completely containing `[min, max]`. */
    public fun newContainsQuery(field: String, min: ByteArray, max: ByteArray): RangeFieldQuery =
        RangeFieldQuery(field, encode(min, max), BYTES, RangeRelation.Contains)

    /** Matches indexed IP ranges crossing `[min, max]`. */
    public fun newCrossesQuery(field: String, min: String, max: String): RangeFieldQuery =
        RangeFieldQuery(field, encode(min, max), BYTES, RangeRelation.Crosses)

    /** Matches indexed IP ranges crossing `[min, max]`. */
    public fun newCrossesQuery(field: String, min: ByteArray, max: ByteArray): RangeFieldQuery =
        RangeFieldQuery(field, encode(min, max), BYTES, RangeRelation.Crosses)
}
